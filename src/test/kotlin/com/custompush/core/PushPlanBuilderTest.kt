package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushPlanBuilderTest {

    private fun commit(hash: String, subject: String = "subject $hash"): CommitInfo =
        CommitInfo(hash, hash.take(7), "Author", "author@example.com", 0, subject)

    @Test
    fun emptySelectionProducesErrorAndNoGroups() {
        val plan = PushPlanBuilder.build(
            listOf(commit("a")),
            emptySet(),
            emptyMap(),
            "origin",
            "master",
        )
        assertFalse(plan.isPushable)
        assertTrue(plan.groups.isEmpty())
        assertTrue(plan.errors.any { it.contains("at least one") })
    }

    @Test
    fun allSelectedGoesToDefaultBranch() {
        val c = commit("c")
        val b = commit("b")
        val a = commit("a")
        val plan = PushPlanBuilder.build(
            listOf(c, b, a),
            setOf("a", "b", "c"),
            emptyMap(),
            "origin",
            "main",
        )
        assertTrue(plan.errors.isEmpty())
        assertEquals(1, plan.groups.size)
        val group = plan.groups.single()
        assertEquals("main", group.branch)
        assertEquals("c", group.tip.hash)
        assertEquals(0, group.tipIndex)
        assertEquals(listOf("c", "b", "a"), group.selectedCommits.map { it.hash })
        assertTrue(group.extraCommits.isEmpty())
        assertTrue(plan.warnings.isEmpty())
    }

    @Test
    fun groupsByTargetAndSortsBranchNames() {
        val c = commit("c")
        val b = commit("b")
        val a = commit("a")
        val plan = PushPlanBuilder.build(
            listOf(c, b, a),
            setOf("a", "b", "c"),
            mapOf(
                "a" to "feature/z",
                "b" to "feature/a",
                "c" to "feature/z",
            ),
            "origin",
            "master",
        )
        assertEquals(listOf("feature/a", "feature/z"), plan.groups.map { it.branch })

        val groupZ = plan.groups.first { it.branch == "feature/z" }
        assertEquals("c", groupZ.tip.hash)
        assertEquals(0, groupZ.tipIndex)
        assertEquals(listOf("c", "a"), groupZ.selectedCommits.map { it.hash })
        assertEquals(listOf("c", "b", "a"), groupZ.pushedRangeCommits.map { it.hash })
        assertEquals(listOf("b"), groupZ.extraCommits.map { it.hash })

        val groupA = plan.groups.first { it.branch == "feature/a" }
        assertEquals("b", groupA.tip.hash)
        assertEquals(1, groupA.tipIndex)
        assertEquals(listOf("b", "a"), groupA.pushedRangeCommits.map { it.hash })
        assertEquals(listOf("a"), groupA.extraCommits.map { it.hash })
        assertEquals("b:refs/heads/feature/a", groupA.refspec)
    }

    @Test
    fun warnsAboutCommitsAssignedToAnotherGroup() {
        val c = commit("c")
        val b = commit("b")
        val a = commit("a")
        val plan = PushPlanBuilder.build(
            listOf(c, b, a),
            setOf("a", "b", "c"),
            mapOf(
                "a" to "feature/a",
                "b" to "feature/b",
                "c" to "feature/a",
            ),
            "origin",
            "master",
        )
        assertEquals(2, plan.warnings.size)
        val warningForA = plan.warnings.first { it.contains("feature/a") }
        assertTrue(warningForA.contains("b"))
        val warningForB = plan.warnings.first { it.contains("feature/b") }
        assertTrue(warningForB.contains("a"))
    }

    @Test
    fun normalizesTargetNames() {
        val a = commit("a")
        val plan = PushPlanBuilder.build(
            listOf(a),
            setOf("a"),
            mapOf("a" to "  origin/feature/x  "),
            "origin",
            "master",
        )
        assertEquals("feature/x", plan.groups.single().branch)
        assertEquals("a:refs/heads/feature/x", plan.groups.single().refspec)
    }

    @Test
    fun invalidTargetIsAnError() {
        val a = commit("a")
        val plan = PushPlanBuilder.build(
            listOf(a),
            setOf("a"),
            mapOf("a" to "a..b"),
            "origin",
            "master",
        )
        assertFalse(plan.isPushable)
        assertTrue(plan.groups.isEmpty())
        assertTrue(plan.errors.any { it.contains("invalid target branch") })
    }

    @Test
    fun missingAndBlankTargetsAreErrors() {
        val a = commit("a")
        val missing = PushPlanBuilder.build(
            listOf(a),
            setOf("a"),
            emptyMap(),
            "origin",
            "",
        )
        assertTrue(missing.errors.any { it.contains("no target branch") })

        val blank = PushPlanBuilder.build(
            listOf(a),
            setOf("a"),
            mapOf("a" to "   "),
            "origin",
            "master",
        )
        assertTrue(blank.errors.any { it.contains("no target branch") })
    }

    @Test
    fun selectedHashNotInCommitListIsIgnored() {
        val a = commit("a")
        val plan = PushPlanBuilder.build(
            listOf(a),
            setOf("a", "missing"),
            mapOf("a" to "master"),
            "origin",
            "master",
        )
        assertEquals(1, plan.groups.size)
        assertEquals(listOf("a"), plan.groups.single().selectedCommits.map { it.hash })
    }
}
