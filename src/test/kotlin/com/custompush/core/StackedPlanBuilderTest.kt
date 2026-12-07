package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StackedPlanBuilderTest {

    private fun commit(hash: String, subject: String = "subject $hash"): CommitInfo =
        CommitInfo(hash, hash.take(7), "Author", "author@example.com", 0, subject)

    /** Newest-first commit chain: e is HEAD, a is the oldest unpushed commit. */
    private val chain = listOf(
        commit("e"),
        commit("d"),
        commit("c"),
        commit("b"),
        commit("a"),
    )

    private fun plan(targets: Map<String, String>, selected: Set<String> = targets.keys): PushPlan =
        PushPlanBuilder.build(chain, selected, targets, "origin", "master")

    private fun oneCommitPerBranchPlan(): PushPlan = plan(
        mapOf(
            "e" to "feature/5",
            "d" to "feature/4",
            "c" to "feature/3",
            "b" to "feature/2",
            "a" to "feature/1",
        ),
    )

    @Test
    fun ordersGroupsOldestFirstAndChainsEveryTarget() {
        val stacked = StackedPlanBuilder.build(oneCommitPerBranchPlan(), chain, "master")

        assertEquals("master", stacked.baseBranch)
        assertEquals(
            listOf("feature/1", "feature/2", "feature/3", "feature/4", "feature/5"),
            stacked.groupsOldestFirst.map { it.group.branch },
        )
        assertEquals(
            listOf("master", "feature/1", "feature/2", "feature/3", "feature/4"),
            stacked.groupsOldestFirst.map { it.mergeRequestTarget },
        )
        assertTrue(stacked.warnings.isEmpty())
        assertTrue(stacked.isStackable)
    }

    @Test
    fun orderFollowsCommitAncestryNotAlphabeticalBranchNames() {
        // Branch names deliberately sort opposite to commit order.
        val stacked = StackedPlanBuilder.build(
            plan(
                mapOf(
                    "e" to "aaa-newest",
                    "d" to "mmm",
                    "c" to "zzz-oldest",
                ),
            ),
            chain,
            "main",
        )
        assertEquals(
            listOf("zzz-oldest", "mmm", "aaa-newest"),
            stacked.groupsOldestFirst.map { it.group.branch },
        )
        assertEquals(
            listOf("main", "zzz-oldest", "mmm"),
            stacked.groupsOldestFirst.map { it.mergeRequestTarget },
        )
    }

    @Test
    fun eachGroupPushedRangeStillContainsItsAncestors() {
        val stacked = StackedPlanBuilder.build(oneCommitPerBranchPlan(), chain, "master")
        val byBranch = stacked.groupsOldestFirst.associateBy { it.group.branch }

        assertEquals(listOf("a"), byBranch.getValue("feature/1").group.selectedCommits.map { it.hash })
        assertEquals(
            listOf("b", "a"),
            byBranch.getValue("feature/2").group.pushedRangeCommits.map { it.hash },
        )
        // b is the group's own commit; a is the ancestor Git must send too.
        assertEquals(listOf("a"), byBranch.getValue("feature/2").group.extraCommits.map { it.hash })
        assertEquals(
            listOf("e", "d", "c", "b", "a"),
            byBranch.getValue("feature/5").group.pushedRangeCommits.map { it.hash },
        )
        // Branches are pushed as-is: no rebase, no rewritten tips.
        assertEquals("e", byBranch.getValue("feature/5").group.tip.hash)
        assertEquals("e:refs/heads/feature/5", byBranch.getValue("feature/5").group.refspec)
    }

    @Test
    fun singleGroupTargetsTheBaseBranch() {
        val stacked = StackedPlanBuilder.build(
            plan(mapOf("e" to "feature/one", "d" to "feature/one", "c" to "feature/one", "b" to "feature/one", "a" to "feature/one")),
            chain,
            "main",
        )
        assertEquals(listOf("feature/one"), stacked.groupsOldestFirst.map { it.group.branch })
        assertEquals("main", stacked.groupsOldestFirst.single().mergeRequestTarget)
        assertEquals(5, stacked.groupsOldestFirst.single().group.commitCount)
        assertTrue(stacked.warnings.isEmpty())
    }

    @Test
    fun emptySelectionIsNotStackable() {
        val stacked = StackedPlanBuilder.build(plan(emptyMap(), emptySet()), chain, "master")
        assertFalse(stacked.isStackable)
        assertTrue(stacked.groupsOldestFirst.isEmpty())
        assertTrue(stacked.warnings.isEmpty())
    }

    @Test
    fun perGroupOptionsOverrideTheGlobalMergeTarget() {
        val base = PushOptions(
            pushTags = true,
            runHooks = false,
            forceWithLease = true,
            pushOptionValues = listOf(
                "merge_request.create",
                "merge_request.target=master",
                "ci.skip",
                "merge_request.target=hotfix",
            ),
            otherArgs = listOf(
                "-o", "merge_request.target=develop",
                "--push-option=merge_request.target=formal",
                "-o=merge_request.target=old",
                "--push-option=ci.skip",
            ),
        )

        val groupOptions = StackedPlanBuilder.optionsForGroup(base, "feature/previous")

        assertEquals(
            listOf("merge_request.create", "ci.skip", "merge_request.target=feature/previous"),
            groupOptions.pushOptionValues,
        )
        assertEquals(listOf("--push-option=ci.skip"), groupOptions.otherArgs)
        // Non-target options are preserved exactly.
        assertTrue(groupOptions.pushTags)
        assertFalse(groupOptions.runHooks)
        assertTrue(groupOptions.forceWithLease)

        val argv = groupOptions.toArgv("origin", "abc:refs/heads/feature/next")
        val targets = argv.filter { it.startsWith("merge_request.target=") }
        assertEquals(listOf("merge_request.target=feature/previous"), targets)
        assertTrue(argv.contains("merge_request.create"))
        assertTrue(argv.contains("ci.skip"))
        assertFalse(argv.any { it.contains("merge_request.target=master") })
        assertFalse(argv.any { it.contains("merge_request.target=hotfix") })
        assertFalse(argv.any { it.contains("merge_request.target=develop") })
        assertFalse(argv.any { it.contains("merge_request.target=formal") })
        assertFalse(argv.any { it.contains("merge_request.target=old") })
    }

    @Test
    fun targetKeyMatchingIgnoresCase() {
        val base = PushOptions(
            pushOptionValues = listOf("Merge_Request.Target=master", "merge_request.create"),
        )
        val groupOptions = StackedPlanBuilder.optionsForGroup(base, "feature/x")
        assertEquals(
            listOf("merge_request.create", "merge_request.target=feature/x"),
            groupOptions.pushOptionValues,
        )
    }

    @Test
    fun globalMergeTargetIsDetectedInPresetsAndFreeFormOptions() {
        assertFalse(StackedPlanBuilder.hasGlobalMergeTarget(PushOptions()))
        assertTrue(
            StackedPlanBuilder.hasGlobalMergeTarget(
                PushOptions(pushOptionValues = listOf("merge_request.target=master")),
            ),
        )
        assertTrue(
            StackedPlanBuilder.hasGlobalMergeTarget(
                PushOptions(otherArgs = listOf("-o", "merge_request.target=develop")),
            ),
        )
        assertTrue(
            StackedPlanBuilder.hasGlobalMergeTarget(
                PushOptions(otherArgs = listOf("--push-option=merge_request.target=develop")),
            ),
        )
        assertFalse(
            StackedPlanBuilder.hasGlobalMergeTarget(
                PushOptions(otherArgs = listOf("--push-option=ci.skip")),
            ),
        )
    }

    @Test
    fun interleavedGroupCommitsProduceANonContiguousWarning() {
        val interleaved = plan(
            mapOf(
                "e" to "feature/x",
                "d" to "feature/y",
                "c" to "feature/x",
                "b" to "feature/y",
                "a" to "feature/x",
            ),
        )
        val stacked = StackedPlanBuilder.build(interleaved, chain, "master")

        assertEquals(
            listOf("feature/y", "feature/x"),
            stacked.groupsOldestFirst.map { it.group.branch },
        )
        assertEquals(2, stacked.warnings.size)
        assertTrue(stacked.warnings.all { it.contains("not a contiguous stack segment") })
        assertTrue(stacked.warnings.any { it.contains("would appear in the MR diff") })
        assertTrue(stacked.warnings.any { it.contains("would not appear in this MR") })
    }

    @Test
    fun unselectedCommitInsideTheStackProducesAWarning() {
        val partial = plan(
            mapOf("e" to "feature/top", "d" to "feature/top", "a" to "feature/base"),
            selected = setOf("e", "d", "a"),
        )
        val stacked = StackedPlanBuilder.build(partial, chain, "main")

        assertEquals(
            listOf("feature/base", "feature/top"),
            stacked.groupsOldestFirst.map { it.group.branch },
        )
        // c and b are unselected but remain ancestors of the top branch.
        assertEquals(1, stacked.warnings.size)
        val warning = stacked.warnings.single()
        assertTrue(warning.contains("feature/top"))
        assertTrue(warning.contains("2 commit(s) not assigned to this group"))
    }

    @Test
    fun oldestGroupOnTheBaseBranchIsWarned() {
        val stacked = StackedPlanBuilder.build(
            plan(mapOf("e" to "feature/new", "d" to "feature/new", "c" to "feature/new", "b" to "master", "a" to "master")),
            chain,
            "master",
        )
        assertEquals(listOf("master", "feature/new"), stacked.groupsOldestFirst.map { it.group.branch })
        assertTrue(stacked.warnings.any { it.contains("same source and target") })
    }

    @Test
    fun commandsCarryStackOrderPerGroupOptionsAndTargets() {
        val stacked = StackedPlanBuilder.build(oneCommitPerBranchPlan(), chain, "master")
        val base = PushOptions(pushOptionValues = listOf("merge_request.create", "merge_request.target=master"))

        val commands = stacked.toCommands(base)

        assertEquals(
            listOf("feature/1", "feature/2", "feature/3", "feature/4", "feature/5"),
            commands.map { it.branch },
        )
        assertEquals(
            listOf("master", "feature/1", "feature/2", "feature/3", "feature/4"),
            commands.map { it.mergeRequestTarget },
        )
        assertEquals(
            listOf(
                "a:refs/heads/feature/1", "b:refs/heads/feature/2", "c:refs/heads/feature/3",
                "d:refs/heads/feature/4", "e:refs/heads/feature/5",
            ),
            commands.map { it.refspec },
        )
        assertEquals(listOf(1, 1, 1, 1, 1), commands.map { it.commitCount })
        commands.forEach { command ->
            val options = command.options
            assertTrue(options != null)
            assertEquals(
                listOf("merge_request.create", "merge_request.target=${command.mergeRequestTarget}"),
                options!!.pushOptionValues,
            )
        }
    }
}
