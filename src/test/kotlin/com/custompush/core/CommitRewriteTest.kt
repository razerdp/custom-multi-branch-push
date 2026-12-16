package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitRewriteTest {

    private fun commit(hash: String, subject: String = "subject $hash") =
        CommitInfo(hash, hash, "Author $hash", "$hash@example.com", 0, subject)

    // ---- AuthorText -------------------------------------------------------

    @Test
    fun authorTextAcceptsNameAndEmailWithSurroundingWhitespace() {
        assertEquals(GitAuthor("Alice Zhang", "alice@example.com"), AuthorText.parse("  Alice Zhang <alice@example.com>  "))
        assertEquals(GitAuthor("张三", "zs@example.com"), AuthorText.parse("张三 <zs@example.com>"))
        assertEquals("Alice <alice@example.com>", AuthorText.format(GitAuthor("Alice", "alice@example.com")))
        assertNull(AuthorText.validate("Alice <alice@example.com>"))
    }

    @Test
    fun authorTextRejectsMissingOrMalformedParts() {
        listOf(
            "",
            "   ",
            "Alice",
            "<alice@example.com>",
            "Alice <>",
            "Alice <alice@example.com> extra",
            "Alice Bob <alice@example.com",
            "Alice <alice @example.com>",
            "Alice <alice@example.com>\nBob <bob@example.com>",
            "A<B <alice@example.com>",
        ).forEach { raw ->
            assertNull("must reject '$raw'", AuthorText.parse(raw))
            assertNotNull("must explain '$raw'", AuthorText.validate(raw))
        }
    }

    // ---- Squash units -----------------------------------------------------

    @Test
    fun allTickedCommitsBecomeOneCombinedUnitInOldestFirstOrder() {
        val a = commit("a")
        val b = commit("b")
        val c = commit("c")
        val group = CleanBranchGroup(
            branch = "feature/111",
            commitsOldestFirst = listOf(a, b, c),
            squashHashes = setOf("a", "b", "c"),
        )

        val units = group.rewriteUnits()

        assertEquals(1, units.size)
        assertTrue(units.single().isCombinedRun)
        assertEquals(listOf("a", "b", "c"), units.single().commits.map { it.hash })
        assertEquals("c", units.single().newest.hash)
        assertEquals(3, group.commitCount)
        assertEquals(1, group.generatedCommitCount)
    }

    @Test
    fun contiguousTickedRunIsCombinedWhileUntickedRowsStaySeparate() {
        val a = commit("a")
        val b = commit("b")
        val c = commit("c")
        val d = commit("d")
        val group = CleanBranchGroup(
            branch = "feature/111",
            commitsOldestFirst = listOf(a, b, c, d),
            squashHashes = setOf("b", "c"),
        )

        val units = group.rewriteUnits()

        assertEquals(listOf(listOf("a"), listOf("b", "c"), listOf("d")), units.map { unit -> unit.commits.map { it.hash } })
        assertEquals(listOf(false, true, false), units.map { it.isCombinedRun })
        assertEquals(3, group.generatedCommitCount)
    }

    @Test
    fun ticksSeparatedByAnUntickedCommitStaySingleUnits() {
        val a = commit("a")
        val b = commit("b")
        val c = commit("c")
        val group = CleanBranchGroup(
            branch = "feature/111",
            commitsOldestFirst = listOf(a, b, c),
            squashHashes = setOf("a", "c"),
        )

        val units = group.rewriteUnits()

        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), units.map { unit -> unit.commits.map { it.hash } })
        assertTrue("non-contiguous ticks must not silently reorder or combine", units.none { it.isCombinedRun })
        assertEquals(3, group.generatedCommitCount)
    }

    @Test
    fun singleTickedCommitIsOneUnitButNotACombinedRun() {
        val a = commit("a")
        val group = CleanBranchGroup("feature/111", listOf(a), squashHashes = setOf("a"))

        val units = group.rewriteUnits()

        assertEquals(1, units.size)
        assertFalse(units.single().isCombinedRun)
        assertTrue(units.single().squashed)
        assertEquals(1, group.generatedCommitCount)
    }

    @Test
    fun emptyGroupHasNoUnits() {
        val group = CleanBranchGroup("feature/111", emptyList(), squashHashes = setOf("missing"))
        assertTrue(group.rewriteUnits().isEmpty())
        assertEquals(0, group.generatedCommitCount)
    }

    // ---- Rebuild planning -------------------------------------------------

    private fun interleavedPlan(): PushPlan {
        val oldestFirst = listOf(
            commit("c1", "#111 spec"),
            commit("c2", "#222 spec"),
            commit("c3", "#111 fix"),
            commit("c4", "#222 ui"),
        )
        val newestFirst = oldestFirst.reversed()
        return PushPlanBuilder.build(
            newestFirst,
            newestFirst.map { it.hash }.toSet(),
            mapOf("c1" to "feature/111", "c3" to "feature/111", "c2" to "feature/222", "c4" to "feature/222"),
            "origin",
            "master",
        )
    }

    @Test
    fun rebuildPlannerSelectsOnlyBranchesWithSquashOrAuthorEdits() {
        val plan = interleavedPlan()

        assertTrue(RebuildPlanner.branchesToRebuild(plan, RewriteChoices()).isEmpty())
        assertEquals(
            setOf("feature/111"),
            RebuildPlanner.branchesToRebuild(plan, RewriteChoices(squashHashes = setOf("c1"))),
        )
        assertEquals(
            setOf("feature/222"),
            RebuildPlanner.branchesToRebuild(
                plan,
                RewriteChoices(authorOverrides = mapOf("c4" to GitAuthor("New", "new@example.com"))),
            ),
        )
        assertEquals(
            setOf("feature/111", "feature/222"),
            RebuildPlanner.branchesToRebuild(
                plan,
                RewriteChoices(
                    squashHashes = setOf("c3"),
                    authorOverrides = mapOf("c2" to GitAuthor("New", "new@example.com")),
                ),
            ),
        )
        assertTrue(
            "edits of commits that are not part of the plan must not rebuild anything",
            RebuildPlanner.branchesToRebuild(
                plan,
                RewriteChoices(squashHashes = setOf("not-selected"), authorOverrides = mapOf("other" to GitAuthor("A", "a@b"))),
            ).isEmpty(),
        )
    }

    @Test
    fun cleanPlannerCarriesSquashAndAuthorChoicesOnlyForSelectedCommits() {
        val plan = interleavedPlan()
        val override = GitAuthor("Alice Edited", "alice.edited@example.com")

        val clean = CleanBranchPlanner.build(
            plan,
            "master",
            squashHashes = setOf("c1", "c3", "not-selected"),
            authorOverrides = mapOf("c3" to override, "not-selected" to override),
        )

        val group111 = clean.groups.first { it.branch == "feature/111" }
        val group222 = clean.groups.first { it.branch == "feature/222" }
        assertEquals(setOf("c1", "c3"), group111.squashHashes)
        assertEquals(mapOf("c3" to override), group111.authorOverrides)
        assertEquals(listOf("c1", "c3"), group111.commitsOldestFirst.map { it.hash })
        assertEquals(1, group111.generatedCommitCount)

        assertTrue(group222.squashHashes.isEmpty())
        assertTrue(group222.authorOverrides.isEmpty())
        assertEquals(2, group222.generatedCommitCount)
    }

    @Test
    fun regularModeRebuildPlanCanBeRestrictedToBranchesAndAllowsBaseAsTarget() {
        val plan = interleavedPlan()

        val regular = CleanBranchPlanner.build(
            plan,
            "feature/111",
            squashHashes = setOf("c1"),
            onlyBranches = setOf("feature/111"),
            forbidBaseTarget = false,
        )

        assertEquals(listOf("feature/111"), regular.groups.map { it.branch })
        assertTrue("regular squash pushes to the base branch are not refused", regular.errors.isEmpty())

        val clean = CleanBranchPlanner.build(plan, "feature/111", onlyBranches = setOf("feature/111"))
        assertTrue(clean.errors.any { it.contains("equals the base branch") })
    }

    @Test
    fun pushPlanSuppressesAncestorWarningsOnlyForRebuiltBranches() {
        val commits = listOf(commit("c"), commit("b"), commit("a"))
        val selected = commits.map { it.hash }.toSet()
        val targets = mapOf("a" to "feature/a", "b" to "feature/b", "c" to "feature/a")
        val raw = PushPlanBuilder.build(commits, selected, targets, "origin", "master")
        assertEquals(2, raw.warnings.size)

        val rebuiltA = PushPlanBuilder.build(
            commits, selected, targets, "origin", "master", rebuiltBranches = setOf("feature/a"),
        )
        assertEquals(1, rebuiltA.warnings.size)
        assertTrue(rebuiltA.warnings.single().contains("feature/b"))
        assertFalse(rebuiltA.warnings.single().contains("feature/a"))

        val rebuiltAll = PushPlanBuilder.build(
            commits, selected, targets, "origin", "master", rebuiltBranches = setOf("feature/a", "feature/b"),
        )
        assertTrue(rebuiltAll.warnings.isEmpty())
        assertEquals(raw.groups, rebuiltAll.groups)
    }

    @Test
    fun generatedPushArgsAllowPushOptionsButRejectPositionalRefspecs() {
        val ok = PushOptions(
            pushTags = true,
            runHooks = true,
            forceWithLease = true,
            pushOptionValues = listOf("merge_request.create"),
            otherArgs = listOf("-o", "ci.skip", "--push-option=draft", "-oVALUE"),
        )
        assertNull(CleanPushOptions.validateGeneratedPushArgs(ok))

        val positional = ok.copy(otherArgs = listOf("origin", "refs/heads/feature/x"))
        val problem = CleanPushOptions.validateGeneratedPushArgs(positional)
        assertNotNull(problem)
        assertTrue(problem!!.contains("not allowed"))

        assertNotNull(CleanPushOptions.validateGeneratedPushArgs(ok.copy(otherArgs = listOf("-o"))))
        assertNotNull(CleanPushOptions.validateGeneratedPushArgs(ok.copy(otherArgs = listOf("--push-option="))))

        val cleanProblem = CleanPushOptions.validateCleanOptions(positional.copy(pushTags = false))
        assertTrue(cleanProblem!!.contains("in clean mode"))
    }
}
