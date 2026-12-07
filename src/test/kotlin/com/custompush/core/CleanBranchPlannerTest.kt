package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanBranchPlannerTest {

    private fun commit(hash: String, subject: String) =
        CommitInfo(hash, hash, "Test", "test@example.com", 0, subject)

    /**
     * Newest-first history with two commits per ticket, interleaved:
     * c1 #111, c2 #222, c3 #111, c4 #333, c5 #222, c6 #333.
     */
    private fun interleavedPlan(): Pair<PushPlan, List<CommitInfo>> {
        val oldestFirst = listOf(
            commit("c1", "#111 spec"),
            commit("c2", "#222 spec"),
            commit("c3", "#111 fix"),
            commit("c4", "#333 spec"),
            commit("c5", "#222 ui"),
            commit("c6", "#333 fix"),
        )
        val newestFirst = oldestFirst.reversed()
        val targets = mapOf(
            "c1" to "feature/111", "c3" to "feature/111",
            "c2" to "feature/222", "c5" to "feature/222",
            "c4" to "feature/333", "c6" to "feature/333",
        )
        val plan = PushPlanBuilder.build(
            newestFirst,
            newestFirst.map { it.hash }.toSet(),
            targets,
            "origin",
            "master",
        )
        assertTrue(plan.errors.toString(), plan.errors.isEmpty())
        return plan to newestFirst
    }

    @Test
    fun groupsByTargetInPlanOrder() {
        val (pushPlan, _) = interleavedPlan()

        val plan = CleanBranchPlanner.build(pushPlan, "master")

        assertEquals("origin", plan.remote)
        assertEquals("master", plan.baseBranch)
        assertEquals(listOf("feature/111", "feature/222", "feature/333"), plan.groups.map { it.branch })
        assertTrue(plan.warnings.isEmpty())
        assertTrue(plan.errors.isEmpty())

        val group111 = plan.groups[0]
        assertEquals(2, group111.commitCount)
        assertEquals(listOf("c1", "c3"), group111.commitsOldestFirst.map { it.hash })

        val group222 = plan.groups[1]
        assertEquals(2, group222.commitCount)
        assertEquals(listOf("c2", "c5"), group222.commitsOldestFirst.map { it.hash })

        val group333 = plan.groups[2]
        assertEquals(2, group333.commitCount)
        assertEquals(listOf("c4", "c6"), group333.commitsOldestFirst.map { it.hash })
    }

    @Test
    fun sameTicketCommitsStayInOneGroup() {
        val newestFirst = listOf(commit("b", "#111 fix"), commit("a", "#111 spec"))
        val pushPlan = PushPlanBuilder.build(
            newestFirst,
            setOf("a", "b"),
            mapOf("a" to "feature/111", "b" to "feature/111"),
            "origin",
            "master",
        )

        val plan = CleanBranchPlanner.build(pushPlan, "master")

        assertEquals(1, plan.groups.size)
        val group = plan.groups.single()
        assertEquals("feature/111", group.branch)
        assertEquals(2, group.commitCount)
        assertEquals(listOf("a", "b"), group.commitsOldestFirst.map { it.hash })
    }

    @Test
    fun errorsWhenTargetEqualsTheBaseBranch() {
        val (pushPlan, _) = interleavedPlan()

        val plan = CleanBranchPlanner.build(pushPlan, "feature/222")

        assertEquals(
            listOf(
                "Clean branch target 'feature/222' equals the base branch; " +
                    "choose a ticket branch instead.",
            ),
            plan.errors,
        )
        assertTrue(plan.warnings.isEmpty())
        assertEquals(3, plan.groups.size)
    }

    @Test
    fun noErrorWhenNoTargetEqualsTheBaseBranch() {
        val (pushPlan, _) = interleavedPlan()

        val plan = CleanBranchPlanner.build(pushPlan, "release/1.0")

        assertTrue(plan.errors.isEmpty())
        assertTrue(plan.warnings.isEmpty())
    }
}
