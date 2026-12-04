package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PushOptionsTest {

    @Test
    fun buildsExactArgvInStableOrder() {
        val options = PushOptions(
            pushTags = true,
            runHooks = false,
            forceWithLease = true,
            pushOptionValues = listOf("merge_request.create", "merge_request.target=master"),
            otherArgs = listOf("--no-thin", "-c", "core.quotePath=false"),
        )
        val argv = options.toArgv("origin", "0123abc:refs/heads/feature/x")
        assertEquals(
            listOf(
                "--tags",
                "--no-verify",
                "--force-with-lease",
                "-o",
                "merge_request.create",
                "-o",
                "merge_request.target=master",
                "--no-thin",
                "-c",
                "core.quotePath=false",
                "origin",
                "0123abc:refs/heads/feature/x",
            ),
            argv,
        )
    }

    @Test
    fun defaultOptionsHaveNoFlags() {
        val argv = PushOptions().toArgv("origin", "abc:refs/heads/master")
        assertEquals(listOf("origin", "abc:refs/heads/master"), argv)
    }

    @Test
    fun keepsPushOptionValuesWithEqualsAsSingleArguments() {
        val argv = PushOptions(
            pushOptionValues = listOf("merge_request.target=release/1.0", "ci.skip"),
        ).toArgv("origin", "abc:refs/heads/master")
        assertEquals(
            listOf("-o", "merge_request.target=release/1.0", "-o", "ci.skip", "origin", "abc:refs/heads/master"),
            argv,
        )
    }

    @Test
    fun parsesQuotedOtherOptions() {
        val options = PushOptions.fromUi(
            pushTags = false,
            runHooks = true,
            forceWithLease = false,
            pushOptionValues = emptyList(),
            otherOptionsText = "--push-option=\"merge_request.title=a b\"   --no-thin",
        )
        assertEquals(listOf("--push-option=merge_request.title=a b", "--no-thin"), options.otherArgs)
    }

    @Test
    fun parsesEmptyOtherOptions() {
        val options = PushOptions.fromUi(false, true, false, emptyList(), "   ")
        assertTrue(options.otherArgs.isEmpty())
    }

    @Test
    fun rejectsInvalidBranchInRefspec() {
        val options = PushOptions()
        assertThrows(IllegalArgumentException::class.java) {
            options.toArgv("origin", "abc:refs/heads/a..b")
        }
        assertThrows(IllegalArgumentException::class.java) {
            options.toArgv("origin", "abc:refs/heads/a b")
        }
        assertThrows(IllegalArgumentException::class.java) {
            options.toArgv("origin", "abc:refs/heads/")
        }
    }

    @Test
    fun rejectsGitFlagsThatWouldBypassTheSelectedRefspecs() {
        listOf("--all", "--mirror", "--delete", "--prune", "--force", "--force-with-lease").forEach { flag ->
            val options = PushOptions(otherArgs = listOf(flag))
            assertThrows("expected '$flag' to be rejected", IllegalArgumentException::class.java) {
                options.toArgv("origin", "abc:refs/heads/master")
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            PushOptions.fromUi(
                pushTags = false,
                runHooks = true,
                forceWithLease = false,
                pushOptionValues = emptyList(),
                otherOptionsText = "--all",
            )
        }
    }

    @Test
    fun rejectsMalformedRefspec() {
        val options = PushOptions()
        assertThrows(IllegalArgumentException::class.java) {
            options.toArgv("origin", "not-a-refspec")
        }
        assertThrows(IllegalArgumentException::class.java) {
            options.toArgv("origin", "abc:refs/tags/v1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            options.toArgv(" ", "abc:refs/heads/master")
        }
    }
}
