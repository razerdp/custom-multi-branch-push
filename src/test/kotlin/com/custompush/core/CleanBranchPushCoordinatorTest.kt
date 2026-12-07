package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Serial clean-group push semantics on top of [PushCoordinator]: a failed
 * clean group never rolls back an already pushed one, and continueOnError
 * decides whether later groups still run.
 */
class CleanBranchPushCoordinatorTest {

    private fun command(branch: String) = PushCommand(branch, "abc:refs/heads/$branch", 1)

    private val groups = listOf(command("feature/111"), command("feature/222"), command("feature/333"))

    @Test
    fun failedCleanGroupKeepsEarlierSuccessAndSkipsLaterGroups() {
        val pushed = mutableListOf<String>()
        val coordinator = PushCoordinator(false) { cmd, _ ->
            pushed += cmd.branch
            if (cmd.branch == "feature/222") {
                PushAttemptResult(PushStatus.FAILED, 1, "non-fast-forward")
            } else {
                PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
            }
        }

        val results = coordinator.execute(groups)

        assertEquals(listOf("feature/111", "feature/222"), pushed)
        assertEquals(
            listOf(PushStatus.SUCCESS, PushStatus.FAILED, PushStatus.SKIPPED),
            results.map { it.status },
        )
        assertEquals(PushStatus.SUCCESS, results[0].status)
        assertEquals("Skipped because an earlier branch failed.", results[2].details)
    }

    @Test
    fun continueOnErrorPushesLaterCleanGroups() {
        val pushed = mutableListOf<String>()
        val coordinator = PushCoordinator(true) { cmd, _ ->
            pushed += cmd.branch
            if (cmd.branch == "feature/111") {
                PushAttemptResult(PushStatus.FAILED, 1, "rejected")
            } else {
                PushAttemptResult(PushStatus.SUCCESS, 0, "ok")
            }
        }

        val results = coordinator.execute(groups)

        assertEquals(listOf("feature/111", "feature/222", "feature/333"), pushed)
        assertEquals(
            listOf(PushStatus.FAILED, PushStatus.SUCCESS, PushStatus.SUCCESS),
            results.map { it.status },
        )
    }
}
