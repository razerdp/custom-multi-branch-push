package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A clean group that was not prepared must fail without running git, so the
 * coordinator reports it like a real push failure and keeps its serial
 * stop/continueOnError behaviour.
 */
class CleanBranchPushRunnerTest {

    private fun command(
        preparationError: String? = null,
        cleanTip: String? = "abc1234def5678",
    ) = PushCommand(
        branch = "feature/111",
        refspec = (cleanTip ?: "0".repeat(40)) + ":refs/heads/feature/111",
        commitCount = 2,
        mergeRequestTarget = "master",
        cleanTip = cleanTip,
        preparationError = preparationError,
    )

    @Test
    fun preparationErrorFailsWithoutCallingTheDelegate() {
        var called = false
        val runner = CleanBranchPushRunner { _, _ ->
            called = true
            PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
        }

        val result = runner.run(command(preparationError = "Merge conflict while applying abc1234"), { false })

        assertEquals(PushStatus.FAILED, result.status)
        assertNull(result.exitCode)
        assertEquals("Merge conflict while applying abc1234", result.details)
        assertFalse("the delegate must not run for a group without a clean tip", called)
    }

    @Test
    fun readyGroupDelegatesWithTheSameCommand() {
        val seen = mutableListOf<PushCommand>()
        val runner = CleanBranchPushRunner { pushCommand, _ ->
            seen += pushCommand
            PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
        }
        val expected = command()

        val result = runner.run(expected, { false })

        assertEquals(PushStatus.SUCCESS, result.status)
        assertEquals(listOf(expected), seen)
    }

    @Test
    fun delegateFailurePropagates() {
        val runner = CleanBranchPushRunner { _, _ ->
            PushAttemptResult(PushStatus.FAILED, 128, "non-fast-forward")
        }

        val result = runner.run(command(), { false })

        assertEquals(PushStatus.FAILED, result.status)
        assertEquals(128, result.exitCode)
        assertEquals("non-fast-forward", result.details)
    }

    @Test
    fun cancellationReachesTheDelegate() {
        var cancelled = false
        val runner = CleanBranchPushRunner { _, isCancelled ->
            cancelled = isCancelled()
            PushAttemptResult(PushStatus.CANCELLED, null, "cancelled")
        }

        val result = runner.run(command(), { true })

        assertEquals(PushStatus.CANCELLED, result.status)
        assertTrue(cancelled)
    }
}
