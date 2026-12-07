package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PushCoordinatorTest {

    private fun command(branch: String) = PushCommand(branch, "abc:refs/heads/$branch", 1)

    @Test
    fun runsAllCommandsInOrder() {
        val calls = mutableListOf<String>()
        val coordinator = PushCoordinator(false) { cmd, _ ->
            calls += cmd.branch
            PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
        }
        val results = coordinator.execute(listOf(command("a"), command("b"), command("c")))
        assertEquals(listOf("a", "b", "c"), calls)
        assertEquals(listOf(PushStatus.SUCCESS, PushStatus.SUCCESS, PushStatus.SUCCESS), results.map { it.status })
    }

    @Test
    fun firstFailureStopsAndMarksRestSkipped() {
        val calls = mutableListOf<String>()
        val coordinator = PushCoordinator(false) { cmd, _ ->
            calls += cmd.branch
            if (cmd.branch == "b") {
                PushAttemptResult(PushStatus.FAILED, 1, "rejected")
            } else {
                PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
            }
        }
        val results = coordinator.execute(listOf(command("a"), command("b"), command("c")))
        assertEquals(listOf("a", "b"), calls)
        assertEquals(
            listOf(PushStatus.SUCCESS, PushStatus.FAILED, PushStatus.SKIPPED),
            results.map { it.status },
        )
        assertEquals("rejected", results[1].details)
        assertEquals(1, results[1].exitCode)
    }

    @Test
    fun continueOnErrorRunsRemainingBranches() {
        val calls = mutableListOf<String>()
        val coordinator = PushCoordinator(true) { cmd, _ ->
            calls += cmd.branch
            if (cmd.branch == "a") {
                PushAttemptResult(PushStatus.FAILED, 128, "nff")
            } else {
                PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
            }
        }
        val results = coordinator.execute(listOf(command("a"), command("b")))
        assertEquals(listOf("a", "b"), calls)
        assertEquals(listOf(PushStatus.FAILED, PushStatus.SUCCESS), results.map { it.status })
    }

    @Test
    fun cancellationBeforeFirstMarksEverythingCancelled() {
        val coordinator = PushCoordinator(false) { _, _ ->
            PushAttemptResult(PushStatus.SUCCESS, 0, "should not run")
        }
        val results = coordinator.execute(listOf(command("a"), command("b"))) { true }
        assertEquals(listOf(PushStatus.CANCELLED, PushStatus.CANCELLED), results.map { it.status })
    }

    @Test
    fun cancellationAfterOneSuccessMarksRestCancelledAndKeepsSuccess() {
        var checks = 0
        val coordinator = PushCoordinator(false) { _, _ ->
            PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
        }
        val results = coordinator.execute(listOf(command("a"), command("b"), command("c"))) {
            checks++
            checks > 1
        }
        assertEquals(
            listOf(PushStatus.SUCCESS, PushStatus.CANCELLED, PushStatus.CANCELLED),
            results.map { it.status },
        )
    }

    @Test
    fun runnerCancelledMarksRestCancelled() {
        val coordinator = PushCoordinator(false) { _, _ ->
            PushAttemptResult(PushStatus.CANCELLED, null, "stopped")
        }
        val results = coordinator.execute(listOf(command("a"), command("b")))
        assertEquals(listOf(PushStatus.CANCELLED, PushStatus.CANCELLED), results.map { it.status })
    }

    @Test
    fun successfulBranchesAreNeverRolledBack() {
        val coordinator = PushCoordinator(false) { cmd, _ ->
            if (cmd.branch == "a") {
                PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
            } else {
                PushAttemptResult(PushStatus.FAILED, 1, "fail")
            }
        }
        val results = coordinator.execute(listOf(command("a"), command("b")))
        assertEquals(PushStatus.SUCCESS, results[0].status)
        assertEquals(PushStatus.FAILED, results[1].status)
        assertTrue(results.all { it.command.refspec.startsWith("abc:refs/heads/") })
    }

    @Test
    fun stackedCommandsKeepTheirTargetsWhenAMiddleBranchFailsAndContinues() {
        val commands = listOf("feature/1", "feature/2", "feature/3").mapIndexed { index, branch ->
            PushCommand(
                branch = branch,
                refspec = "abc:refs/heads/$branch",
                commitCount = 1,
                options = PushOptions(pushOptionValues = listOf("merge_request.target=${if (index == 0) "main" else "feature/$index"}")),
                mergeRequestTarget = if (index == 0) "main" else "feature/$index",
            )
        }
        val seen = mutableListOf<String>()
        val coordinator = PushCoordinator(continueOnError = true) { command, _ ->
            seen += command.branch
            if (command.branch == "feature/2") {
                PushAttemptResult(PushStatus.FAILED, 1, "rejected")
            } else {
                PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
            }
        }

        val results = coordinator.execute(commands)

        assertEquals(listOf("feature/1", "feature/2", "feature/3"), seen)
        assertEquals(
            listOf(PushStatus.SUCCESS, PushStatus.FAILED, PushStatus.SUCCESS),
            results.map { it.status },
        )
        // The failed branch keeps its branch and MR target; earlier successes are not rolled back.
        assertEquals("feature/2", results[1].command.branch)
        assertEquals("feature/1", results[1].command.mergeRequestTarget)
        assertEquals("rejected", results[1].details)
        assertEquals(listOf("main", "feature/1", "feature/2"), results.map { it.command.mergeRequestTarget })
    }

    @Test
    fun runnerExceptionBecomesFailure() {
        val coordinator = PushCoordinator(false) { _, _ ->
            throw IllegalStateException("boom")
        }
        val results = coordinator.execute(listOf(command("a"), command("b")))
        assertEquals(PushStatus.FAILED, results[0].status)
        assertEquals("boom", results[0].details)
        assertEquals(PushStatus.SKIPPED, results[1].status)
    }
}
