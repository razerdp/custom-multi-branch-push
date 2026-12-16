package com.custompush.git

import com.custompush.core.CleanBranchGroup
import com.custompush.core.CommitInfo
import com.custompush.core.PushPlanBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneratedPushCommandsTest {

    private fun commit(hash: String) = CommitInfo(hash, hash.take(7), "Test", "test@example.com", 0, "subject $hash")

    private fun plan(): com.custompush.core.PushPlan {
        val a = commit("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        val b = commit("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
        val c = commit("cccccccccccccccccccccccccccccccccccccccc")
        return PushPlanBuilder.build(
            listOf(c, b, a),
            setOf(a.hash, b.hash, c.hash),
            mapOf(a.hash to "feature/a", c.hash to "feature/a", b.hash to "feature/b"),
            "origin",
            "master",
        )
    }

    @Test
    fun mixedPushUsesGeneratedTipOnlyForPreparedBranchesAndKeepsPlanOrder() {
        val plan = plan()
        val tipA = "1111111111111111111111111111111111111111"
        val groupA = CleanBranchGroup(
            branch = "feature/a",
            commitsOldestFirst = listOf(plan.groups[0].selectedCommits.last(), plan.groups[0].selectedCommits.first()),
            squashHashes = setOf(plan.groups[0].selectedCommits.first().hash, plan.groups[0].selectedCommits.last().hash),
        )
        val prepared = listOf(PreparedCleanGroup(group = groupA, status = CleanGroupStatus.READY, cleanTip = tipA, cleanCommitHashes = listOf(tipA)))

        val commands = GeneratedPushCommands.build(plan, prepared)

        assertEquals(listOf("feature/a", "feature/b"), commands.map { it.branch })
        val generated = commands[0]
        assertEquals("$tipA:refs/heads/feature/a", generated.refspec)
        assertEquals(tipA, generated.cleanTip)
        assertNull(generated.preparationError)
        assertEquals(plan.groups[0].commitCount, generated.commitCount)
        assertEquals(plan.groups[0].tip.subject, generated.mergeRequestTitle)

        val original = commands[1]
        assertEquals(plan.groups[1].refspec, original.refspec)
        assertEquals(plan.groups[1].tip.hash, original.refspec.substringBefore(':'))
        assertNull("an unticked branch must not be reported as generated", original.cleanTip)
        assertNull(original.preparationError)
        assertEquals(plan.groups[1].tip.subject, original.mergeRequestTitle)
        assertEquals(listOf(generated, original), GeneratedPushCommands.pushable(commands))
    }

    @Test
    fun conflictGroupIsFailedAndExcludedWithoutTouchingOriginalGroups() {
        val plan = plan()
        val groupA = CleanBranchGroup(
            branch = "feature/a",
            commitsOldestFirst = plan.groups[0].selectedCommits.reversed(),
            squashHashes = setOf(plan.groups[0].selectedCommits.first().hash),
        )
        val prepared = listOf(
            PreparedCleanGroup(
                group = groupA,
                status = CleanGroupStatus.CONFLICT,
                cleanTip = null,
                conflictPaths = listOf("src/a.kt"),
                message = "Merge conflict while applying ccc: src/a.kt",
            ),
        )

        val commands = GeneratedPushCommands.build(plan, prepared)

        assertEquals(2, commands.size)
        val conflict = commands[0]
        assertEquals("feature/a", conflict.branch)
        assertNull(conflict.cleanTip)
        assertEquals("0".repeat(40) + ":refs/heads/feature/a", conflict.refspec)
        assertNotNull(conflict.preparationError)
        assertTrue(conflict.preparationError!!.contains("src/a.kt"))

        val runnable = GeneratedPushCommands.pushable(commands)
        assertEquals(listOf("feature/b"), runnable.map { it.branch })
        assertEquals(plan.groups[1].refspec, runnable.single().refspec)
    }

    @Test
    fun unexpectedPreparedBranchNotInPlanIsIgnored() {
        val plan = plan()
        val stale = PreparedCleanGroup(
            group = CleanBranchGroup("feature/not-in-plan", listOf(commit("dddddddddddddddddddddddddddddddddddddddd"))),
            status = CleanGroupStatus.READY,
            cleanTip = "2222222222222222222222222222222222222222",
        )

        val commands = GeneratedPushCommands.build(plan, listOf(stale))

        assertEquals(plan.groups.map { it.branch }, commands.map { it.branch })
        assertEquals(plan.groups.map { it.refspec }, commands.map { it.refspec })
        assertTrue(commands.all { it.cleanTip == null })
    }
}
