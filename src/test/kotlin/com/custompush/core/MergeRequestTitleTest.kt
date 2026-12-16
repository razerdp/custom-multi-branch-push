package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeRequestTitleTest {

    @Test
    fun withoutCreateRequestNoTitleOptionIsAdded() {
        val options = PushOptions(pushOptionValues = listOf("ci.skip"))

        val effective = MergeRequestTitle.applyDefault(options, "#224632 生成 OpenSpec 主 spec")

        assertEquals(options, effective)
        assertFalse(MergeRequestTitle.requestsCreate(options))
    }

    @Test
    fun createRequestAddsCanonicalTitleFromSubjectAfterExistingOptions() {
        val options = PushOptions(
            pushOptionValues = listOf("merge_request.create", "ci.skip"),
            otherArgs = listOf("--no-thin"),
        )

        val effective = MergeRequestTitle.applyDefault(options, "  #224632 生成 OpenSpec 主 spec: shared-skin-loading-badge  ")

        assertEquals(
            listOf(
                "merge_request.create",
                "ci.skip",
                "merge_request.title=#224632 生成 OpenSpec 主 spec: shared-skin-loading-badge",
            ),
            effective.pushOptionValues,
        )
        assertEquals(listOf("--no-thin"), effective.otherArgs)
        val argv = effective.toArgv("origin", "abc:refs/heads/feature/x")
        val titleIndex = argv.indexOf("merge_request.title=#224632 生成 OpenSpec 主 spec: shared-skin-loading-badge")
        assertTrue(titleIndex > 0)
        assertEquals("-o", argv[titleIndex - 1])
    }

    @Test
    fun createAliasAndTitleNormalizationWorkForEverySubjectShape() {
        val options = PushOptions(pushOptionValues = listOf("mr.create"), otherArgs = listOf("-o", "ci.skip"))

        assertEquals(
            "merge_request.title=Only the first non-blank line",
            MergeRequestTitle.applyDefault(options, "\n  Only the first non-blank line  \nsecond line").pushOptionValues.last(),
        )
        assertEquals(options, MergeRequestTitle.applyDefault(options, "   \n  "))
        assertEquals(options, MergeRequestTitle.applyDefault(options, null))
    }

    @Test
    fun createRequestInFreeFormOtherOptionsIsDetected() {
        val forms = listOf(
            listOf("-o", "merge_request.create"),
            listOf("--push-option", "merge_request.create"),
            listOf("--push-option=merge_request.create"),
            listOf("-omerge_request.create"),
            listOf("-o", "mr.create"),
        )
        forms.forEach { args ->
            val options = PushOptions(otherArgs = args)
            assertTrue(args.toString(), MergeRequestTitle.requestsCreate(options))
            val effective = MergeRequestTitle.applyDefault(options, "Commit title")
            assertTrue(args.toString(), effective.pushOptionValues.contains("merge_request.title=Commit title"))
        }
    }

    @Test
    fun explicitTitleInDedicatedOptionsWinsIncludingAlias() {
        listOf("merge_request.title=My custom title", "mr.title=My custom title").forEach { explicit ->
            val options = PushOptions(pushOptionValues = listOf("merge_request.create", explicit))

            assertTrue(MergeRequestTitle.hasExplicitTitle(options))
            assertEquals(options, MergeRequestTitle.applyDefault(options, "Commit title"))
        }
    }

    @Test
    fun explicitTitleInFreeFormOtherOptionsWinsForAllPushOptionForms() {
        val titleForms = listOf(
            listOf("-o", "merge_request.title=My custom title"),
            listOf("--push-option", "mr.title=Another title"),
            listOf("--push-option=merge_request.title=Quoted title with spaces"),
            listOf("-omerge_request.title=Attached title"),
        )
        titleForms.forEach { args ->
            val options = PushOptions(
                pushOptionValues = listOf("merge_request.create"),
                otherArgs = args,
            )
            assertTrue(args.toString(), MergeRequestTitle.hasExplicitTitle(options))
            assertEquals(args.toString(), options, MergeRequestTitle.applyDefault(options, "Commit title"))
        }
    }

    @Test
    fun cleanOptionsAlwaysCreateAndKeepAnExplicitTitle() {
        val base = PushOptions(pushOptionValues = listOf("merge_request.theme=dark"))
        val clean = CleanPushOptions.forCleanBranch(base, "master")

        val auto = MergeRequestTitle.applyDefault(clean, "#111 clean subject")
        assertEquals(
            listOf(
                "merge_request.theme=dark",
                "merge_request.create",
                "merge_request.squash",
                "merge_request.target=master",
                "merge_request.title=#111 clean subject",
            ),
            auto.pushOptionValues,
        )

        val explicit = PushOptions(
            otherArgs = listOf("-o", "merge_request.title=Manual title"),
        )
        val cleanExplicit = CleanPushOptions.forCleanBranch(explicit, "master")
        assertTrue(MergeRequestTitle.requestsCreate(cleanExplicit))
        assertTrue(MergeRequestTitle.hasExplicitTitle(cleanExplicit))
        assertEquals(cleanExplicit, MergeRequestTitle.applyDefault(cleanExplicit, "#111 clean subject"))
    }
}
