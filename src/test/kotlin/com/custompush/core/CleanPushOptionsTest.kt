package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CleanPushOptionsTest {

    @Test
    fun overridesPresetTargetAndEnsuresCanonicalCreateAndSquash() {
        val base = PushOptions(
            pushOptionValues = listOf("merge_request.create", "merge_request.target=develop", "ci.skip"),
        )

        val result = CleanPushOptions.forCleanBranch(base, "master")

        assertEquals(
            listOf(
                "ci.skip",
                "merge_request.create",
                "merge_request.squash",
                "merge_request.target=master",
            ),
            result.pushOptionValues,
        )
        assertTrue(result.otherArgs.isEmpty())

        val argv = result.toArgv("origin", "abc:refs/heads/feature/111")
        assertTrue(argv.contains("merge_request.target=master"))
        assertTrue(argv.contains("merge_request.create"))
        assertTrue(argv.contains("merge_request.squash"))
        assertTrue(argv.contains("-o"))
    }

    @Test
    fun removesOwnedOptionsFromOtherArgsInEveryFormAndKeepsPushOptionPairs() {
        val base = PushOptions(
            otherArgs = listOf(
                "--push-option=merge_request.target=release/1",
                "-o",
                "merge_request.target=develop",
                "--push-option",
                "ci.skip",
                "-o=merge_request.target=old",
                "-omerge_request.target=attached",
                "--push-option=merge_request.title=My MR",
            ),
        )

        val result = CleanPushOptions.forCleanBranch(base, "master")

        assertEquals(
            listOf("--push-option", "ci.skip", "--push-option=merge_request.title=My MR"),
            result.otherArgs,
        )
        assertEquals(
            listOf("merge_request.create", "merge_request.squash", "merge_request.target=master"),
            result.pushOptionValues,
        )
        assertTrue(CleanPushOptions.hasTargetOption(base))
        assertTrue(CleanPushOptions.hasTargetOption(result))
    }

    @Test
    fun keepsNonTargetPushOptionPairs() {
        val base = PushOptions(otherArgs = listOf("-o", "ci.skip", "--push-option", "merge_request.title=T"))

        val result = CleanPushOptions.forCleanBranch(base, "master")

        assertEquals(listOf("-o", "ci.skip", "--push-option", "merge_request.title=T"), result.otherArgs)
    }

    @Test
    fun removesSquashFalseAndAliasFormsThenAddsCanonicalOptions() {
        val base = PushOptions(
            pushOptionValues = listOf(
                "merge_request.squash=false",
                "mr.create",
                "mr.target=other",
                "merge_request.create",
            ),
        )

        val result = CleanPushOptions.forCleanBranch(base, "master")

        assertEquals(
            listOf("merge_request.create", "merge_request.squash", "merge_request.target=master"),
            result.pushOptionValues,
        )
        assertEquals(1, result.pushOptionValues.count { it.startsWith("merge_request.squash") })
        assertEquals(1, result.pushOptionValues.count { it.startsWith("merge_request.create") })
        assertEquals(1, result.pushOptionValues.count { it.startsWith("merge_request.target=") })
    }

    @Test
    fun cleanModeKeepsTheRememberedFlagsAndUsesTheBaseAsTarget() {
        val base = PushOptions(
            pushTags = false,
            runHooks = false,
            forceWithLease = true,
            pushOptionValues = listOf("merge_request.create", "merge_request.target=formal", "ci.skip"),
        )

        val clean = CleanPushOptions.forCleanBranch(base, "master")

        assertFalse(clean.pushTags)
        assertFalse("Run Git hooks must keep the remembered setting", clean.runHooks)
        assertTrue(clean.forceWithLease)
        assertTrue(clean.otherArgs.isEmpty())
        assertEquals(
            listOf("ci.skip", "merge_request.create", "merge_request.squash", "merge_request.target=master"),
            clean.pushOptionValues,
        )
        assertEquals(null, MrTargetReminder.mismatch(clean, "origin/master", "origin"))
    }

    @Test
    fun singleSelectTargetIsStillOverriddenByTheCleanBase() {
        val selection = PushOptionSelection(
            pushOptionValues = listOf("ci.skip"),
            mrTarget = "formal",
        )
        val base = PushOptions(pushOptionValues = selection.toPushOptionValues())

        val clean = CleanPushOptions.forCleanBranch(base, "master")

        assertEquals(
            listOf("ci.skip", "merge_request.create", "merge_request.squash", "merge_request.target=master"),
            clean.pushOptionValues,
        )
    }

    @Test
    fun refusesTagsAndRefExpandingFreeFormArgsInCleanMode() {
        val tagged = PushOptions(pushTags = true)
        try {
            CleanPushOptions.forCleanBranch(tagged, "master")
            fail("tags must be refused in clean mode")
        } catch (ex: IllegalArgumentException) {
            assertTrue(ex.message.orEmpty().contains("tags"))
        }

        for (args in listOf(
            listOf("--dry-run"),
            listOf("-f"),
            listOf("--tags"),
            listOf("--no-verify"),
            listOf("HEAD:refs/heads/other"),
        )) {
            try {
                CleanPushOptions.forCleanBranch(PushOptions(otherArgs = args), "master")
                fail("$args must be refused in clean mode")
            } catch (ex: IllegalArgumentException) {
                assertTrue(ex.message.orEmpty().contains("not allowed"))
            }
        }
    }

    @Test
    fun preservesHooksAndForceCheckboxesButNotTags() {
        val base = PushOptions(
            pushTags = false,
            runHooks = false,
            forceWithLease = true,
            pushOptionValues = listOf("ci.skip"),
        )

        val result = CleanPushOptions.forCleanBranch(base, "master")

        assertFalse(result.pushTags)
        assertFalse(result.runHooks)
        assertTrue(result.forceWithLease)
        assertEquals(
            listOf("ci.skip", "merge_request.create", "merge_request.squash", "merge_request.target=master"),
            result.pushOptionValues,
        )
    }

    @Test
    fun hasTargetOptionDetectsAllFormsAndAliases() {
        assertFalse(CleanPushOptions.hasTargetOption(PushOptions()))
        assertFalse(
            CleanPushOptions.hasTargetOption(
                PushOptions(otherArgs = listOf("-o", "merge_request.title=Title")),
            ),
        )
        for (options in listOf(
            PushOptions(pushOptionValues = listOf("merge_request.target=develop")),
            PushOptions(pushOptionValues = listOf("mr.target=develop")),
            PushOptions(otherArgs = listOf("-o", "merge_request.target=develop")),
            PushOptions(otherArgs = listOf("--push-option", "merge_request.target=develop")),
            PushOptions(otherArgs = listOf("--push-option=merge_request.target=develop")),
            PushOptions(otherArgs = listOf("-o=merge_request.target=develop")),
            PushOptions(otherArgs = listOf("-omerge_request.target=develop")),
            PushOptions(otherArgs = listOf("-o", "mr.target=develop")),
        )) {
            assertTrue(options.toString(), CleanPushOptions.hasTargetOption(options))
        }
    }
}
