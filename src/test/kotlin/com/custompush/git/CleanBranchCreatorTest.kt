package com.custompush.git

import com.custompush.core.CleanBranchPlan
import com.custompush.core.CleanBranchPlanner
import com.custompush.core.CleanPushOptions
import com.custompush.core.CommitInfo
import com.custompush.core.GitAuthor
import com.custompush.core.PushAttemptResult
import com.custompush.core.PushCommand
import com.custompush.core.PushCommandResult
import com.custompush.core.PushCoordinator
import com.custompush.core.PushOptions
import com.custompush.core.PushPlanBuilder
import com.custompush.core.PushStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

/**
 * Real Git integration test for clean branches: a temporary bare remote plus a
 * work repository, exactly like [GitPushIntegrationTest]. Clean commits are
 * built with merge-tree/commit-tree and pushed with the rewritten options.
 */
class CleanBranchCreatorTest {

    private lateinit var tempDir: Path
    private lateinit var bareRepo: Path
    private lateinit var workRepo: Path
    private lateinit var baseSha: String
    private lateinit var creator: CleanBranchCreator

    @Before
    fun setUp() {
        Assume.assumeTrue("git executable is not available", gitVersionWorks())
        tempDir = Files.createTempDirectory("custom-push-clean")
        bareRepo = tempDir.resolve("remote.git")
        workRepo = tempDir.resolve("work")

        runGit(tempDir, "init", "--bare", bareRepo.toString())
        runGit(tempDir, "--git-dir=$bareRepo", "config", "receive.advertisePushOptions", "true")
        runGit(tempDir, "init", "-b", "master", workRepo.toString())
        runGit(workRepo, "config", "user.name", "Custom Push Test")
        runGit(workRepo, "config", "user.email", "test@example.com")
        runGit(workRepo, "config", "core.autocrlf", "false")
        writeFile(workRepo.resolve("base.txt"), "base\n")
        writeFile(workRepo.resolve("shared.txt"), "line1\nline2\nline3\n")
        writeFile(workRepo.resolve("conflict.txt"), "line\n")
        runGit(workRepo, "add", ".")
        runGit(workRepo, "commit", "-m", "base")
        runGit(workRepo, "remote", "add", "origin", bareRepo.toUri().toString())
        runGit(workRepo, "push", "-u", "origin", "master")
        baseSha = runGit(workRepo, "rev-parse", "HEAD")

        creator = CleanBranchCreator(GitCli(executablePathOverride = "git"), workRepo, "origin")
    }

    @After
    fun tearDown() {
        if (!::tempDir.isInitialized) return
        Files.walk(tempDir).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { path ->
                runCatching { Files.deleteIfExists(path) }
            }
        }
    }

    @Test
    fun resolveBaseRequiresTheRemoteTrackingRef() {
        runGit(workRepo, "update-ref", "-d", "refs/remotes/origin/master")
        val error = try {
            creator.resolveBase("master")
            null
        } catch (ex: CustomPushException) {
            ex
        }
        assertNotNull("a missing origin/master must not fall back to the local master", error)
        assertTrue(error!!.message.orEmpty().contains("origin/master"))
        assertTrue(error.message.orEmpty().contains("Fetch"))
    }

    @Test
    fun cleanTipsContainOnlyTheirTicketCommits() {
        val c1 = commitFile("t111-spec.txt", "111 spec\n", "#111 spec")
        val c2 = commitFile("t222-spec.txt", "222 spec\n", "#222 spec")
        val c3 = commitFile("t111-fix.txt", "111 fix\n", "#111 fix")
        val c4 = commitFile("t333-spec.txt", "333 spec\n", "#333 spec")
        val c5 = commitFile("t222-ui.txt", "222 ui\n", "#222 ui")
        val c6 = commitFile("t333-fix.txt", "333 fix\n", "#333 fix")

        val beforeHead = runGit(workRepo, "rev-parse", "HEAD")
        val beforeStatus = runGit(workRepo, "status", "--porcelain")
        val beforeWorktrees = runGit(workRepo, "worktree", "list")

        val plan = cleanPlan(
            newestFirst = listOf(c6, c5, c4, c3, c2, c1),
            targets = mapOf(
                c1 to "feature/111", c3 to "feature/111",
                c2 to "feature/222", c5 to "feature/222",
                c4 to "feature/333", c6 to "feature/333",
            ),
        )
        val base = creator.resolveBase("master")
        assertEquals("origin/master", base.displayRef)
        assertEquals(baseSha, base.commit)
        assertEquals(listOf("feature/111", "feature/222", "feature/333"), plan.groups.map { it.branch })

        val expectedSubjects = mapOf(
            "feature/111" to listOf("#111 spec", "#111 fix"),
            "feature/222" to listOf("#222 spec", "#222 ui"),
            "feature/333" to listOf("#333 spec", "#333 fix"),
        )
        val expectedFiles = mapOf(
            "feature/111" to listOf("t111-fix.txt", "t111-spec.txt"),
            "feature/222" to listOf("t222-spec.txt", "t222-ui.txt"),
            "feature/333" to listOf("t333-fix.txt", "t333-spec.txt"),
        )

        val prepared = plan.groups.map { group -> creator.prepareGroup(group, base.commit) }
        for (result in prepared) {
            assertEquals(result.message, CleanGroupStatus.READY, result.status)
            assertNotNull(result.message, result.cleanTip)
            assertEquals(result.group.commitCount, result.cleanCommitHashes.size)
        }

        for (result in prepared) {
            val tip = requireNotNull(result.cleanTip)
            assertEquals(
                result.group.commitCount.toString(),
                runGit(workRepo, "rev-list", "--count", "${base.commit}..$tip"),
            )
            val subjects = runGit(workRepo, "log", "--reverse", "--format=%s", "${base.commit}..$tip")
                .lines()
                .filter { it.isNotBlank() }
            assertEquals(expectedSubjects.getValue(result.group.branch), subjects)
            val files = runGit(workRepo, "diff", "--name-only", base.commit, tip)
                .lines()
                .filter { it.isNotBlank() }
                .sorted()
            assertEquals(expectedFiles.getValue(result.group.branch), files)
        }

        assertEquals(beforeHead, runGit(workRepo, "rev-parse", "HEAD"))
        assertEquals(beforeStatus, runGit(workRepo, "status", "--porcelain"))
        assertEquals(beforeWorktrees, runGit(workRepo, "worktree", "list"))
        assertFalse(Files.exists(workRepo.resolve(".git").resolve("worktrees")))
    }

    @Test
    fun sevenCommitsAcrossThreeTicketsStayOnTheirOwnCleanBranches() {
        val c1 = commitFile("seven-111-a.txt", "111 a\n", "#111 spec")
        val c2 = commitFile("seven-222-a.txt", "222 a\n", "#222 spec")
        val c3 = commitFile("seven-111-b.txt", "111 b\n", "#111 fix")
        val c4 = commitFile("seven-333-a.txt", "333 a\n", "#333 spec")
        val c5 = commitFile("seven-222-b.txt", "222 b\n", "#222 fix")
        val c6 = commitFile("seven-111-c.txt", "111 c\n", "#111 test")
        val c7 = commitFile("seven-333-b.txt", "333 b\n", "#333 fix")

        val plan = cleanPlan(
            newestFirst = listOf(c7, c6, c5, c4, c3, c2, c1),
            targets = mapOf(
                c1 to "feature/111", c3 to "feature/111", c6 to "feature/111",
                c2 to "feature/222", c5 to "feature/222",
                c4 to "feature/333", c7 to "feature/333",
            ),
        )
        assertEquals(3, plan.groups.size)
        val base = creator.resolveBase("master").commit
        val prepared = plan.groups.associate { group ->
            group.branch to creator.prepareGroup(group, base)
        }
        val expected = mapOf(
            "feature/111" to (3 to listOf("#111 spec", "#111 fix", "#111 test")),
            "feature/222" to (2 to listOf("#222 spec", "#222 fix")),
            "feature/333" to (2 to listOf("#333 spec", "#333 fix")),
        )
        for ((branch, expectedGroup) in expected) {
            val result = requireNotNull(prepared[branch])
            assertEquals("$branch should be READY: ${result.message}", CleanGroupStatus.READY, result.status)
            val tip = requireNotNull(result.cleanTip)
            assertEquals(result.group.commitCount.toString(), runGit(workRepo, "rev-list", "--count", "$base..$tip"))
            assertEquals(
                expectedGroup.second,
                runGit(workRepo, "log", "--reverse", "--format=%s", "$base..$tip")
                    .lines()
                    .filter { it.isNotBlank() },
            )
            val files = runGit(workRepo, "diff", "--name-only", base, tip)
                .lines()
                .filter { it.isNotBlank() }
                .sorted()
            assertEquals(expectedGroup.first, files.size)
            assertTrue("unexpected files for $branch: $files", files.all { it.startsWith("seven-${branch.substringAfter('/')}-") })
        }
    }

    @Test
    fun sameTicketCommitsBecomeTwoCleanCommitsOnOneBranch() {
        val c1 = commitFile("same-1.txt", "one\n", "#111 part 1")
        val c2 = commitFile("same-2.txt", "two\n", "#111 part 2")
        val beforeHead = runGit(workRepo, "rev-parse", "HEAD")

        val plan = cleanPlan(listOf(c2, c1), mapOf(c1 to "feature/111", c2 to "feature/111"))
        assertEquals(1, plan.groups.size)
        val group = plan.groups.single()
        assertEquals(2, group.commitCount)

        val progress = mutableListOf<String>()
        val prepared = creator.prepareGroup(group, creator.resolveBase("master").commit) { index, total, original ->
            progress += "$index/$total ${original.shortHash}"
        }

        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)
        assertEquals(2, prepared.cleanCommitHashes.size)
        assertEquals(group.commitCount, prepared.cleanCommitHashes.size)
        assertEquals(listOf("1/2 ${shortSha(c1)}", "2/2 ${shortSha(c2)}"), progress)
        assertEquals(
            listOf("#111 part 1", "#111 part 2"),
            runGit(workRepo, "log", "--reverse", "--format=%s", "$baseSha..$tip")
                .lines()
                .filter { it.isNotBlank() },
        )
        assertEquals(beforeHead, runGit(workRepo, "rev-parse", "HEAD"))
    }

    @Test
    fun overlappingFilesKeepOnlyTheGroupsOwnLines() {
        val c1 = commitContent("shared.txt", "line1\nline2\n222\n", "#222 edit line3")
        val c2 = commitContent("shared.txt", "111\nline2\n222\n", "#111 edit line1")

        val plan = cleanPlan(
            newestFirst = listOf(c2, c1),
            targets = mapOf(c1 to "feature/222", c2 to "feature/111"),
        )
        val base = creator.resolveBase("master").commit
        val group111 = plan.groups.first { it.branch == "feature/111" }
        val group222 = plan.groups.first { it.branch == "feature/222" }

        val prepared111 = creator.prepareGroup(group111, base)
        val prepared222 = creator.prepareGroup(group222, base)
        assertEquals(prepared111.message, CleanGroupStatus.READY, prepared111.status)
        assertEquals(prepared222.message, CleanGroupStatus.READY, prepared222.status)

        val content111 = runGit(workRepo, "show", "${requireNotNull(prepared111.cleanTip)}:shared.txt")
        assertEquals("111\nline2\nline3", content111)
        assertFalse(content111.contains("222"))

        val content222 = runGit(workRepo, "show", "${requireNotNull(prepared222.cleanTip)}:shared.txt")
        assertEquals("line1\nline2\n222", content222)
        assertFalse(content222.contains("111"))
    }

    @Test
    fun conflictStopsTheGroupAndLeavesTheOriginalBranchAlone() {
        val c1 = commitContent("conflict.txt", "222\n", "#222 change")
        val c2 = commitContent("conflict.txt", "111\n", "#111 change")
        val beforeHead = runGit(workRepo, "rev-parse", "HEAD")
        val beforeStatus = runGit(workRepo, "status", "--porcelain")

        val plan = cleanPlan(
            newestFirst = listOf(c2, c1),
            targets = mapOf(c1 to "feature/222", c2 to "feature/111"),
        )
        val group = plan.groups.first { it.branch == "feature/111" }

        val prepared = creator.prepareGroup(group, creator.resolveBase("master").commit)

        assertEquals(CleanGroupStatus.CONFLICT, prepared.status)
        assertEquals(listOf("conflict.txt"), prepared.conflictPaths)
        assertNull(prepared.cleanTip)
        assertTrue(prepared.cleanCommitHashes.isEmpty())
        assertTrue(prepared.message, prepared.message.contains("#111"))
        assertTrue(prepared.message, prepared.message.contains("conflict.txt"))
        assertNotEquals(
            0,
            runGitExit(workRepo, "rev-parse", "--verify", "--quiet", creator.anchorRef(group.branch)),
        )
        assertEquals(beforeHead, runGit(workRepo, "rev-parse", "HEAD"))
        assertEquals(beforeStatus, runGit(workRepo, "status", "--porcelain"))
    }

    @Test
    fun cleanCommitKeepsAuthorAndMessageButUsesTheCurrentCommitter() {
        writeFile(workRepo.resolve("t111-authored.txt"), "authored\n")
        runGit(workRepo, "add", ".")
        runGitWithEnv(
            workRepo,
            mapOf(
                "GIT_AUTHOR_NAME" to "Original Author",
                "GIT_AUTHOR_EMAIL" to "orig@example.com",
                "GIT_AUTHOR_DATE" to "2026-01-02T03:04:05+08:00",
            ),
            "commit", "-m", "#111 authored\n\nBody line 1\nBody line 2",
        )
        val original = runGit(workRepo, "rev-parse", "HEAD")

        val plan = cleanPlan(listOf(original), mapOf(original to "feature/111"))
        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)
        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)

        assertEquals(
            runGitRaw(workRepo, "show", "-s", "--no-color", "--format=%an%x00%ae%x00%aI%x00%B", original),
            runGitRaw(workRepo, "show", "-s", "--no-color", "--format=%an%x00%ae%x00%aI%x00%B", tip),
        )
        assertEquals("Original Author", runGit(workRepo, "show", "-s", "--format=%an", tip))
        assertEquals("orig@example.com", runGit(workRepo, "show", "-s", "--format=%ae", tip))
        assertEquals("2026-01-02T03:04:05+08:00", runGit(workRepo, "show", "-s", "--format=%aI", tip))
        val body = runGitRaw(workRepo, "show", "-s", "--format=%B", tip)
        assertTrue(body, body.contains("Body line 1\nBody line 2"))

        assertEquals("Custom Push Test", runGit(workRepo, "show", "-s", "--format=%cn", tip))
        assertEquals("test@example.com", runGit(workRepo, "show", "-s", "--format=%ce", tip))
        assertNotEquals("Original Author", runGit(workRepo, "show", "-s", "--format=%cn", tip))
    }

    @Test
    fun mergeCommitsAreRejectedBeforeAnyCleanObjectIsCreated() {
        val c1 = commitFile("merge-a.txt", "a\n", "#111 a")
        val c2 = commitFile("merge-b.txt", "b\n", "#222 b")
        val tree = runGit(workRepo, "rev-parse", "$c2^{tree}")
        val merge = runGit(workRepo, "commit-tree", tree, "-p", c1, "-p", c2, "-m", "#111 merge side")
        val plan = cleanPlan(listOf(merge), mapOf(merge to "feature/111"))

        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)

        assertEquals(CleanGroupStatus.ERROR, prepared.status)
        assertTrue(prepared.message, prepared.message.contains("Merge commit"))
        assertNull(prepared.cleanTip)
        assertTrue(prepared.cleanCommitHashes.isEmpty())
        assertNotEquals(
            0,
            runGitExit(workRepo, "rev-parse", "--verify", "--quiet", creator.anchorRef("feature/111")),
        )
    }

    @Test
    fun emptyCommitMessageIsReplayedWithoutBlocking() {
        runGit(workRepo, "commit", "--allow-empty", "--allow-empty-message", "-m", "")
        val empty = runGit(workRepo, "rev-parse", "HEAD")
        val plan = cleanPlan(listOf(empty), mapOf(empty to "feature/111"))

        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)

        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)
        assertEquals(
            runGitRaw(workRepo, "show", "-s", "--format=%B", empty),
            runGitRaw(workRepo, "show", "-s", "--format=%B", tip),
        )
    }

    @Test
    fun anchorRefTracksTheCleanTipAndIsDeleted() {
        val c1 = commitFile("anchor.txt", "anchor\n", "#111 anchor")
        val plan = cleanPlan(listOf(c1), mapOf(c1 to "feature/111"))
        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)
        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)

        val ref = creator.anchorRef("feature/111")
        assertTrue(ref, ref.startsWith("refs/custom-push/clean/"))
        assertTrue(ref, ref.endsWith("/feature/111"))
        assertEquals(tip, runGit(workRepo, "rev-parse", "--verify", ref))

        // Each run owns a different anchor namespace; a cancelled preview can
        // never delete a retry's anchor.
        val otherRun = CleanBranchCreator(GitCli(executablePathOverride = "git"), workRepo, "origin")
        assertNotEquals(ref, otherRun.anchorRef("feature/111"))

        creator.deleteAllAnchorRefs(listOf("feature/111"))
        assertNotEquals(0, runGitExit(workRepo, "rev-parse", "--verify", "--quiet", ref))
        assertTrue(runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push").isBlank())

        // Best effort: deleting a missing anchor is not an error.
        creator.deleteAnchorRef("feature/111")
        assertTrue(runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push").isBlank())
    }

    @Test
    fun serialPushStopsAfterFailureAndContinueOnErrorPushesLaterTickets() {
        val c1 = commitFile("serial-111.txt", "111\n", "#111 serial")
        val c2 = commitFile("serial-222.txt", "222\n", "#222 serial")
        val c3 = commitFile("serial-333.txt", "333\n", "#333 serial")
        val plan = cleanPlan(
            newestFirst = listOf(c3, c2, c1),
            targets = mapOf(
                c1 to "feature/111",
                c2 to "feature/222",
                c3 to "feature/333",
            ),
        )
        val base = creator.resolveBase("master").commit
        val prepared = plan.groups.associate { group ->
            group.branch to creator.prepareGroup(group, base)
        }
        val options = CleanPushOptions.forCleanBranch(PushOptions(), "master")
        val commands = plan.groups.map { group ->
            val preparedGroup = requireNotNull(prepared[group.branch])
            val tip = requireNotNull(preparedGroup.cleanTip)
            PushCommand(
                branch = group.branch,
                refspec = "$tip:refs/heads/${group.branch}",
                commitCount = group.commitCount,
            )
        }

        // feature/222 already points at a different child of the base, so the
        // clean tip is not a fast-forward and only that push fails.
        val divergentTree = runGit(workRepo, "rev-parse", "$c2^{tree}")
        val divergent = runGit(workRepo, "commit-tree", divergentTree, "-p", base, "-m", "divergent 222")
        runGit(workRepo, "push", "origin", "$divergent:refs/heads/feature/222")

        fun run(continueOnError: Boolean): List<PushCommandResult> {
            val coordinator = PushCoordinator(continueOnError) { command, _ ->
                val (code, output) = pushRaw(options.toArgv("origin", command.refspec))
                if (code == 0) {
                    PushAttemptResult(PushStatus.SUCCESS, code, output)
                } else {
                    PushAttemptResult(PushStatus.FAILED, code, output)
                }
            }
            return coordinator.execute(commands)
        }

        val stopped = run(false)
        assertEquals(
            listOf(PushStatus.SUCCESS, PushStatus.FAILED, PushStatus.SKIPPED),
            stopped.map { it.status },
        )
        assertEquals(
            requireNotNull(prepared["feature/111"]).cleanTip,
            remoteRev("refs/heads/feature/111"),
        )
        assertEquals(divergent, remoteRev("refs/heads/feature/222"))
        assertNotEquals(
            0,
            runGitExit(tempDir, "--git-dir=$bareRepo", "rev-parse", "--verify", "--quiet", "refs/heads/feature/333"),
        )

        val continued = run(true)
        assertEquals(
            listOf(PushStatus.SUCCESS, PushStatus.FAILED, PushStatus.SUCCESS),
            continued.map { it.status },
        )
        assertEquals(
            requireNotNull(prepared["feature/111"]).cleanTip,
            remoteRev("refs/heads/feature/111"),
        )
        assertEquals(divergent, remoteRev("refs/heads/feature/222"))
        assertEquals(
            requireNotNull(prepared["feature/333"]).cleanTip,
            remoteRev("refs/heads/feature/333"),
        )
    }

    @Test
    fun cleanTipsPushToTheRemoteWithMergeRequestOptions() {
        val c1 = commitFile("push-111.txt", "111\n", "#111 push")
        val c2 = commitFile("push-222.txt", "222\n", "#222 push")
        val plan = cleanPlan(
            newestFirst = listOf(c2, c1),
            targets = mapOf(c1 to "feature/111", c2 to "feature/222"),
        )
        val base = creator.resolveBase("master").commit
        val prepared111 = creator.prepareGroup(plan.groups.first { it.branch == "feature/111" }, base)
        val prepared222 = creator.prepareGroup(plan.groups.first { it.branch == "feature/222" }, base)
        assertEquals(prepared111.message, CleanGroupStatus.READY, prepared111.status)
        assertEquals(prepared222.message, CleanGroupStatus.READY, prepared222.status)
        val tip111 = requireNotNull(prepared111.cleanTip)
        val tip222 = requireNotNull(prepared222.cleanTip)
        assertEquals(tip111, runGit(workRepo, "rev-parse", creator.anchorRef("feature/111")))
        assertEquals(tip222, runGit(workRepo, "rev-parse", creator.anchorRef("feature/222")))

        val options = CleanPushOptions.forCleanBranch(PushOptions(), "master")
        val argv111 = options.toArgv("origin", "$tip111:refs/heads/feature/111")
        assertTrue(argv111.contains("merge_request.target=master"))
        assertTrue(argv111.contains("merge_request.create"))
        assertTrue(argv111.contains("merge_request.squash"))
        push(argv111)
        push(options.toArgv("origin", "$tip222:refs/heads/feature/222"))

        assertEquals(tip111, remoteRev("refs/heads/feature/111"))
        assertEquals(tip222, remoteRev("refs/heads/feature/222"))
        assertEquals(listOf("push-111.txt"), remoteDiffNames("master", "refs/heads/feature/111"))
        assertEquals(listOf("push-222.txt"), remoteDiffNames("master", "refs/heads/feature/222"))
    }

    @Test
    fun anchorRefsAreRemovedAfterTheSimulatedPush() {
        val c1 = commitFile("cleanup-1.txt", "1\n", "#111 cleanup")
        val c2 = commitFile("cleanup-2.txt", "2\n", "#222 cleanup")
        val plan = cleanPlan(
            newestFirst = listOf(c2, c1),
            targets = mapOf(c1 to "feature/111", c2 to "feature/222"),
        )
        val base = creator.resolveBase("master").commit
        val prepared = plan.groups.map { group -> creator.prepareGroup(group, base) }
        val options = CleanPushOptions.forCleanBranch(PushOptions(), "master")
        for (result in prepared) {
            assertEquals(result.message, CleanGroupStatus.READY, result.status)
            push(options.toArgv("origin", "${requireNotNull(result.cleanTip)}:refs/heads/${result.group.branch}"))
        }
        assertEquals(
            listOf(creator.anchorRef("feature/111"), creator.anchorRef("feature/222")).sorted(),
            runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push")
                .lines()
                .filter { it.isNotBlank() }
                .sorted(),
        )

        creator.deleteAllAnchorRefs(prepared.map { it.group.branch })

        assertTrue(runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push").isBlank())
    }

    @Test
    fun squashCombinesAllTickedTicketCommitsIntoOneWithNewestAuthorAndJoinedMessages() {
        val c1 = commitFileAs("t111-a.txt", "a\n", "#111 spec", "first body 中文", "Alice", "alice@example.com", "1700000100 +0000")
        val c2 = commitFileAs("t222-b.txt", "b\n", "#222 other", null, "Bob", "bob@example.com", "1700000200 +0000")
        val c3 = commitFileAs("t111-c.txt", "c\n", "#111 fix", null, "Carol", "carol@example.com", "1700000300 +0000")
        val c4 = commitFileAs("t111-d.txt", "d\n", "#111 final", null, "Dave", "dave@example.com", "1700000400 +0000")
        val beforeHead = runGit(workRepo, "rev-parse", "HEAD")
        val beforeStatus = runGit(workRepo, "status", "--porcelain")

        val plan = cleanPlan(
            newestFirst = listOf(c4, c3, c2, c1),
            targets = mapOf(c1 to "feature/111", c3 to "feature/111", c4 to "feature/111", c2 to "feature/222"),
            squashHashes = setOf(c1, c3, c4),
        )
        val group111 = plan.groups.first { it.branch == "feature/111" }
        assertEquals(listOf(c1, c3, c4), group111.commitsOldestFirst.map { it.hash })
        assertEquals(3, group111.commitCount)
        assertEquals(1, group111.generatedCommitCount)
        assertEquals(1, plan.groups.first { it.branch == "feature/222" }.generatedCommitCount)

        val base = creator.resolveBase("master")
        val prepared = creator.prepareGroup(group111, base.commit)

        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)
        assertEquals(1, prepared.cleanCommitHashes.size)
        assertEquals("1", runGit(workRepo, "rev-list", "--count", "${base.commit}..$tip"))
        assertEquals(base.commit, runGit(workRepo, "rev-parse", "$tip^"))
        assertEquals(listOf("t111-a.txt", "t111-c.txt", "t111-d.txt"), runGit(workRepo, "diff", "--name-only", base.commit, tip).lines().filter { it.isNotBlank() }.sorted())

        // Author name/email/date come from the newest commit in the run.
        assertEquals("Dave|dave@example.com|1700000400", runGit(workRepo, "show", "-s", "--format=%an|%ae|%at", tip))
        // Full messages are joined oldest to newest with blank lines, exact bytes (UTF-8 preserved).
        val expectedMessage = "#111 spec\n\nfirst body 中文\n\n#111 fix\n\n#111 final"
        assertEquals(expectedMessage, runGit(workRepo, "show", "-s", "--format=%B", tip))

        // Only the final squashed commit is anchored; temporary ticked commits are not reported.
        val anchors = runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push")
            .lines().filter { it.isNotBlank() }
        assertEquals(listOf(creator.anchorRef("feature/111")), anchors)
        assertEquals(tip, runGit(workRepo, "rev-parse", creator.anchorRef("feature/111")))
        assertEquals(beforeHead, runGit(workRepo, "rev-parse", "HEAD"))
        assertEquals(beforeStatus, runGit(workRepo, "status", "--porcelain"))

        // A regular (non-clean) push of the generated tip works with regular options and no extra commit.
        val options = PushOptions(pushOptionValues = listOf("merge_request.create"))
        push(options.toArgv("origin", "$tip:refs/heads/feature/111"))
        assertEquals(tip, remoteRev("refs/heads/feature/111"))
        assertEquals(1, remoteRev("refs/heads/feature/111").let { runGit(workRepo, "rev-list", "--count", "${base.commit}..$it").toInt() })
        assertEquals(listOf("t111-a.txt", "t111-c.txt", "t111-d.txt"), remoteDiffNames(base.commit, remoteRev("refs/heads/feature/111")))

        creator.deleteAllAnchorRefs(listOf("feature/111"))
        assertTrue(runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push").isBlank())
    }

    @Test
    fun partialSquashKeepsUntickedCommitsSeparateAndAppliesAuthorEdits() {
        val a = commitFileAs("part-a.txt", "a\n", "#111 a", null, "Alice", "alice@example.com", "1700000500 +0000")
        val b = commitFileAs("part-b.txt", "b\n", "#111 b", null, "Bob", "bob@example.com", "1700000600 +0000")
        val c = commitFileAs("part-c.txt", "c\n", "#111 c", null, "Carol", "carol@example.com", "1700000700 +0000")
        val d = commitFileAs("part-d.txt", "d\n", "#111 d", null, "Dave", "dave@example.com", "1700000800 +0000")
        val beforeHead = runGit(workRepo, "rev-parse", "HEAD")

        val aliceNew = GitAuthor("Alice New", "alice.new@example.com")
        val bobNew = GitAuthor("Bob New", "bob.new@example.com")
        val carolNew = GitAuthor("Carol New", "carol.new@example.com")
        val daveNew = GitAuthor("Dave New", "dave.new@example.com")
        val plan = cleanPlan(
            newestFirst = listOf(d, c, b, a),
            targets = mapOf(a to "feature/111", b to "feature/111", c to "feature/111", d to "feature/111"),
            squashHashes = setOf(b, c),
            authorOverrides = mapOf(a to aliceNew, b to bobNew, c to carolNew, d to daveNew),
        )
        val group = plan.groups.single()
        assertEquals(listOf(a, b, c, d), group.commitsOldestFirst.map { it.hash })
        assertEquals(3, group.generatedCommitCount)

        val prepared = creator.prepareGroup(group, creator.resolveBase("master").commit)

        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)
        assertEquals("3", runGit(workRepo, "rev-list", "--count", "$baseSha..$tip"))
        assertEquals(3, prepared.cleanCommitHashes.size)
        val generatedA = prepared.cleanCommitHashes[0]
        val generatedBc = prepared.cleanCommitHashes[1]
        val generatedD = prepared.cleanCommitHashes[2]
        assertEquals(generatedBc, runGit(workRepo, "rev-parse", "$tip^"))
        assertEquals(generatedA, runGit(workRepo, "rev-parse", "$tip~2"))
        assertEquals(baseSha, runGit(workRepo, "rev-parse", "$generatedA^"))
        assertEquals(generatedA, runGit(workRepo, "rev-parse", "$generatedBc^"))
        assertEquals(generatedBc, runGit(workRepo, "rev-parse", "$generatedD^"))
        // tip~2 = a, tip~1 = merged b+c, tip = d
        assertEquals("Alice New|alice.new@example.com|1700000500", runGit(workRepo, "show", "-s", "--format=%an|%ae|%at", "$tip~2"))
        // b+c is squashed: only the newest ticked commit (c) supplies the author; b's edit is not used.
        assertEquals("Carol New|carol.new@example.com|1700000700", runGit(workRepo, "show", "-s", "--format=%an|%ae|%at", "$tip~1"))
        assertEquals("Dave New|dave.new@example.com|1700000800", runGit(workRepo, "show", "-s", "--format=%an|%ae|%at", tip))
        assertEquals("#111 a", runGit(workRepo, "show", "-s", "--format=%B", "$tip~2"))
        assertEquals("#111 b\n\n#111 c", runGit(workRepo, "show", "-s", "--format=%B", "$tip~1"))
        assertEquals("#111 d", runGit(workRepo, "show", "-s", "--format=%B", tip))
        assertEquals(listOf("part-a.txt"), runGit(workRepo, "diff", "--name-only", baseSha, "$tip~2").lines().filter { it.isNotBlank() })
        assertEquals(listOf("part-a.txt", "part-b.txt", "part-c.txt"), runGit(workRepo, "diff", "--name-only", baseSha, "$tip~1").lines().filter { it.isNotBlank() }.sorted())
        assertEquals(listOf("part-a.txt", "part-b.txt", "part-c.txt", "part-d.txt"), runGit(workRepo, "diff", "--name-only", baseSha, tip).lines().filter { it.isNotBlank() }.sorted())
        assertEquals(beforeHead, runGit(workRepo, "rev-parse", "HEAD"))
    }

    @Test
    fun newestAuthorEditInASquashedRunWinsOverOlderEdits() {
        val a = commitFileAs("win-a.txt", "a\n", "#111 a", null, "Alice", "alice@example.com", "1700000900 +0000")
        val b = commitFileAs("win-b.txt", "b\n", "#111 b", null, "Bob", "bob@example.com", "1700001000 +0000")
        val oldestEdit = GitAuthor("Oldest Edit", "oldest@example.com")
        val newestEdit = GitAuthor("Newest Edit", "newest@example.com")
        val plan = cleanPlan(
            newestFirst = listOf(b, a),
            targets = mapOf(a to "feature/111", b to "feature/111"),
            squashHashes = setOf(a, b),
            authorOverrides = mapOf(a to oldestEdit, b to newestEdit),
        )

        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)

        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)
        assertEquals("Newest Edit|newest@example.com|1700001000", runGit(workRepo, "show", "-s", "--format=%an|%ae|%at", tip))
        assertEquals(1, prepared.cleanCommitHashes.size)
    }

    @Test
    fun olderTickedAuthorEditIsIgnoredWhenTheNewestTickedRowIsNotEdited() {
        val a = commitFileAs("ignore-a.txt", "a\n", "#111 a", null, "Alice", "alice@example.com", "1700001010 +0000")
        val b = commitFileAs("ignore-b.txt", "b\n", "#111 b", null, "Bob", "bob@example.com", "1700001020 +0000")
        val olderEdit = GitAuthor("Older Edit", "older@example.com")
        val plan = cleanPlan(
            newestFirst = listOf(b, a),
            targets = mapOf(a to "feature/111", b to "feature/111"),
            squashHashes = setOf(a, b),
            authorOverrides = mapOf(a to olderEdit),
        )

        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)

        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)
        // The older commit is folded away; only the newest ticked commit's author is used.
        assertEquals("Bob|bob@example.com|1700001020", runGit(workRepo, "show", "-s", "--format=%an|%ae|%at", tip))
    }

    @Test
    fun squashedMessagesAreDecodedUsingTheirEncodingHeaderAndWrittenAsUtf8() {
        val utf8 = commitFileAs("enc-utf8.txt", "u\n", "#111 中文一", null, "Alice", "alice@example.com", "1700001400 +0000")
        // ISO-8859-1 bytes for "#111 café fix\n"; Git stores the encoding header and raw Latin-1 bytes.
        val latin1 = commitFileWithMessageBytes(
            file = "enc-latin1.txt",
            content = "l\n",
            messageBytes = byteArrayOf(0x23, 0x31, 0x31, 0x31, 0x20, 0x63, 0x61, 0x66, 0xe9.toByte(), 0x20, 0x66, 0x69, 0x78, 0x0a),
            encoding = "ISO-8859-1",
            authorName = "Bob",
            authorEmail = "bob@example.com",
            date = "1700001500 +0000",
        )
        assertTrue("Git must have stored the declared encoding header", runGit(workRepo, "cat-file", "commit", latin1).contains("encoding ISO-8859-1"))

        val plan = cleanPlan(
            newestFirst = listOf(latin1, utf8),
            targets = mapOf(utf8 to "feature/111", latin1 to "feature/111"),
            squashHashes = setOf(utf8, latin1),
        )
        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)

        assertEquals(prepared.message, CleanGroupStatus.READY, prepared.status)
        val tip = requireNotNull(prepared.cleanTip)
        assertEquals("#111 中文一\n\n#111 café fix", runGit(workRepo, "show", "-s", "--format=%B", tip))
        val raw = runGit(workRepo, "cat-file", "commit", tip)
        assertFalse("the combined UTF-8 commit must not inherit an encoding header", raw.contains("encoding "))
        assertTrue(raw.contains("café"))
    }

    @Test
    fun undecodableSquashedMessageFailsTheGroupWithoutBuildingCorruptText() {
        val good = commitFileAs("bad-good.txt", "g\n", "#111 good", null, "Alice", "alice@example.com", "1700001600 +0000")
        // Git's porcelain re-encodes invalid input, so write a raw loose commit
        // object: no encoding header (Git default UTF-8) and a lone 0xE9 byte.
        writeFile(workRepo.resolve("bad-message.txt"), "b\n")
        runGit(workRepo, "add", ".")
        val tree = runGit(workRepo, "write-tree")
        val bad = writeRawCommitObject(
            tree = tree,
            parent = good,
            authorName = "Bob",
            authorEmail = "bob@example.com",
            timestamp = 1700001700,
            messageBytes = byteArrayOf(0x23, 0x31, 0x31, 0x31, 0x20, 0x62, 0xe9.toByte(), 0x0a),
            encoding = null,
        )
        assertTrue("raw message must contain the invalid byte", runGitRaw(workRepo, "cat-file", "commit", bad).isNotEmpty())
        val plan = cleanPlan(
            newestFirst = listOf(bad, good),
            targets = mapOf(good to "feature/111", bad to "feature/111"),
            squashHashes = setOf(good, bad),
        )

        val prepared = creator.prepareGroup(plan.groups.single(), creator.resolveBase("master").commit)

        assertEquals(prepared.message, CleanGroupStatus.ERROR, prepared.status)
        assertNull(prepared.cleanTip)
        assertTrue(prepared.message, prepared.message.contains("Cannot decode the message of ${shortSha(bad)}"))
        assertTrue(prepared.message, prepared.message.contains("UTF-8"))
        assertTrue(prepared.cleanCommitHashes.isEmpty())
        // The temporary anchor created for the earlier ticked commit is owned by
        // this preparation run and removed by the caller's cleanup.
        creator.deleteAllAnchorRefs(listOf("feature/111"))
        assertTrue(runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push").isBlank())
    }

    @Test
    fun squashedRunReportsConflictWithoutAnchoringTheFinalCommit() {
        // Base conflict.txt is "line\n". Another ticket changes it to "222\n";
        // the ticket's first commit adds an unrelated file (replays cleanly, so
        // a temporary commit is created), then its second ticked commit changes
        // conflict.txt from the other ticket's value to "111\n", which conflicts
        // with the base when replayed onto the accumulated temporary tree.
        val other = commitFileAs("conflict.txt", "222\n", "#222 change", null, "Other", "other@example.com", "1700001100 +0000")
        val a = commitFileAs("other-111.txt", "a\n", "#111 first", null, "Alice", "alice@example.com", "1700001200 +0000")
        val b = commitFileAs("conflict.txt", "111\n", "#111 second", null, "Bob", "bob@example.com", "1700001300 +0000")

        val plan = cleanPlan(
            newestFirst = listOf(b, a, other),
            targets = mapOf(a to "feature/111", b to "feature/111", other to "feature/222"),
            squashHashes = setOf(a, b),
        )
        val group = plan.groups.first { it.branch == "feature/111" }
        assertEquals(1, group.generatedCommitCount)

        val prepared = creator.prepareGroup(group, creator.resolveBase("master").commit)

        assertEquals(CleanGroupStatus.CONFLICT, prepared.status)
        assertNull(prepared.cleanTip)
        assertEquals(listOf("conflict.txt"), prepared.conflictPaths)
        assertTrue("no generated final commit exists for a conflicting run", prepared.cleanCommitHashes.isEmpty())
        assertTrue(prepared.message, prepared.message.contains("#111 second"))
        creator.deleteAllAnchorRefs(listOf("feature/111"))
        assertTrue(runGit(workRepo, "for-each-ref", "--format=%(refname)", "refs/custom-push").isBlank())
    }

    private fun cleanPlan(
        newestFirst: List<String>,
        targets: Map<String, String>,
        baseBranch: String = "master",
        squashHashes: Set<String> = emptySet(),
        authorOverrides: Map<String, GitAuthor> = emptyMap(),
    ): CleanBranchPlan {
        val commits = newestFirst.map { commitInfo(it) }
        val pushPlan = PushPlanBuilder.build(
            commits,
            commits.map { it.hash }.toSet(),
            targets,
            "origin",
            "master",
        )
        assertTrue("push plan errors: ${pushPlan.errors}", pushPlan.errors.isEmpty())
        return CleanBranchPlanner.build(pushPlan, baseBranch, squashHashes, authorOverrides)
    }

    private fun commitFile(file: String, content: String, message: String): String {
        writeFile(workRepo.resolve(file), content)
        runGit(workRepo, "add", ".")
        runGit(workRepo, "commit", "-m", message)
        return runGit(workRepo, "rev-parse", "HEAD")
    }

    private fun commitFileAs(
        file: String,
        content: String,
        subject: String,
        body: String?,
        authorName: String,
        authorEmail: String,
        date: String,
    ): String {
        writeFile(workRepo.resolve(file), content)
        runGit(workRepo, "add", ".")
        val args = mutableListOf("commit", "-m", subject)
        if (body != null) {
            args += listOf("-m", body)
        }
        runGitWithEnv(
            workRepo,
            mapOf(
                "GIT_AUTHOR_NAME" to authorName,
                "GIT_AUTHOR_EMAIL" to authorEmail,
                "GIT_AUTHOR_DATE" to date,
                "GIT_COMMITTER_DATE" to date,
            ),
            *args.toTypedArray(),
        )
        return runGit(workRepo, "rev-parse", "HEAD")
    }

    /** Writes a raw loose commit object without Git's message re-encoding. */
    private fun writeRawCommitObject(
        tree: String,
        parent: String,
        authorName: String,
        authorEmail: String,
        timestamp: Long,
        messageBytes: ByteArray,
        encoding: String?,
    ): String {
        val header = buildString {
            append("tree ").append(tree).append('\n')
            append("parent ").append(parent).append('\n')
            append("author ").append(authorName).append(" <").append(authorEmail).append("> ")
                .append(timestamp).append(" +0000\n")
            append("committer ").append(authorName).append(" <").append(authorEmail).append("> ")
                .append(timestamp).append(" +0000\n")
            if (encoding != null) append("encoding ").append(encoding).append('\n')
            append('\n')
        }.toByteArray(StandardCharsets.UTF_8)
        val raw = header + messageBytes
        val process = ProcessBuilder("git", "hash-object", "-w", "-t", "commit", "--stdin")
            .directory(workRepo.toFile())
            .redirectErrorStream(true)
            .start()
        process.outputStream.use { it.write(raw) }
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText().trim()
        val code = process.waitFor()
        assertEquals("git hash-object failed ($code): $output", 0, code)
        return output.lines().last().trim()
    }

    /**
     * Writes exact message bytes through `git commit -F`. With [encoding] the
     * commit carries that `encoding` header; without it Git stores raw bytes
     * with no header (default UTF-8 interpretation).
     */
    private fun commitFileWithMessageBytes(
        file: String,
        content: String,
        messageBytes: ByteArray,
        encoding: String?,
        authorName: String,
        authorEmail: String,
        date: String,
    ): String {
        writeFile(workRepo.resolve(file), content)
        runGit(workRepo, "add", ".")
        val messageFile = tempDir.resolve("message-${System.nanoTime()}.txt")
        Files.write(messageFile, messageBytes)
        // Git may print a non-UTF-8 warning while still committing the exact bytes.
        val env = mapOf(
            "GIT_AUTHOR_NAME" to authorName,
            "GIT_AUTHOR_EMAIL" to authorEmail,
            "GIT_AUTHOR_DATE" to date,
            "GIT_COMMITTER_DATE" to date,
        )
        val args = mutableListOf("git")
        if (encoding != null) args += listOf("-c", "i18n.commitEncoding=$encoding")
        args += listOf("commit", "--allow-empty", "-F", messageFile.toString())
        val process = ProcessBuilder(args)
            .directory(workRepo.toFile())
            .redirectErrorStream(true)
            .apply { environment().putAll(env) }
            .start()
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        val code = process.waitFor()
        assertEquals("git commit -F failed ($code): $output", 0, code)
        return runGit(workRepo, "rev-parse", "HEAD")
    }

    private fun commitContent(file: String, content: String, message: String): String =
        commitFile(file, content, message)

    private fun commitInfo(hash: String): CommitInfo {
        val subject = runGit(workRepo, "show", "-s", "--format=%s", hash)
        return CommitInfo(hash, shortSha(hash), "Test", "test@example.com", 0, subject)
    }

    private fun shortSha(hash: String): String = hash.take(7)

    private fun push(argv: List<String>) {
        val (code, output) = pushRaw(argv)
        assertEquals("git push failed: $output", 0, code)
    }

    private fun pushRaw(argv: List<String>): Pair<Int, String> {
        val process = ProcessBuilder(listOf("git", "push") + argv)
            .directory(workRepo.toFile())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        return process.waitFor() to output
    }

    private fun remoteRev(ref: String): String =
        runGit(tempDir, "--git-dir=$bareRepo", "rev-parse", ref)

    private fun remoteDiffNames(from: String, to: String): List<String> =
        runGit(tempDir, "--git-dir=$bareRepo", "diff", "--name-only", "$from..$to")
            .lines()
            .filter { it.isNotBlank() }
            .sorted()

    private fun runGit(directory: Path, vararg args: String): String {
        val (code, output) = runGitProcess(directory, args.toList())
        assertEquals("git ${args.joinToString(" ")} failed ($code): $output", 0, code)
        return output.trim()
    }

    private fun runGitRaw(directory: Path, vararg args: String): String {
        val (code, output) = runGitProcess(directory, args.toList())
        assertEquals("git ${args.joinToString(" ")} failed ($code): $output", 0, code)
        return output
    }

    private fun runGitWithEnv(directory: Path, env: Map<String, String>, vararg args: String): String {
        val builder = ProcessBuilder(listOf("git") + args)
            .directory(directory.toFile())
            .redirectErrorStream(true)
        builder.environment().putAll(env)
        val process = builder.start()
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        val code = process.waitFor()
        assertEquals("git ${args.joinToString(" ")} failed ($code): $output", 0, code)
        return output.trim()
    }

    private fun runGitExit(directory: Path, vararg args: String): Int =
        runGitProcess(directory, args.toList()).first

    private fun runGitProcess(directory: Path, args: List<String>): Pair<Int, String> {
        val process = ProcessBuilder(listOf("git") + args)
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        val code = process.waitFor()
        return code to output
    }

    private fun writeFile(path: Path, text: String) {
        Files.writeString(path, text, StandardCharsets.UTF_8)
    }

    private fun gitVersionWorks(): Boolean = runCatching {
        val process = ProcessBuilder("git", "--version")
            .redirectErrorStream(true)
            .start()
        process.inputStream.readBytes()
        process.waitFor() == 0
    }.getOrDefault(false)
}
