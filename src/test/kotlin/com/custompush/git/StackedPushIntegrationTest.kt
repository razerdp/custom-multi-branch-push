package com.custompush.git

import com.custompush.core.CommitInfo
import com.custompush.core.PushAttemptResult
import com.custompush.core.PushCoordinator
import com.custompush.core.PushOptions
import com.custompush.core.PushPlanBuilder
import com.custompush.core.PushStatus
import com.custompush.core.StackedPlanBuilder
import com.custompush.core.StackedPushPlan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import kotlin.io.path.name

/**
 * Real-Git test for stacked pushes: five commits, five branches, one bare
 * remote. It verifies the push order, that every branch keeps its ancestors,
 * that a failed middle branch is reported without rolling anything back, and
 * that no worktree, temporary checkout or extra local branch is created.
 *
 * The local bare remote does not advertise Git's push-options capability, so
 * the pushes run with their refspecs only; per-group `merge_request.target`
 * argv is covered by StackedPlanBuilderTest.
 */
class StackedPushIntegrationTest {

    private lateinit var tempDir: Path
    private lateinit var bareRepo: Path
    private lateinit var workRepo: Path
    private lateinit var baseSha: String

    @Before
    fun setUp() {
        Assume.assumeTrue("git executable is not available", gitVersionWorks())
        tempDir = Files.createTempDirectory("custom-push-stacked")
        bareRepo = tempDir.resolve("remote.git")
        workRepo = tempDir.resolve("work")

        runGit(tempDir, "init", "--bare", bareRepo.toString())
        runGit(tempDir, "init", "-b", "master", workRepo.toString())
        runGit(workRepo, "config", "user.name", "Custom Push Test")
        runGit(workRepo, "config", "user.email", "test@example.com")
        writeFile(workRepo.resolve("base.txt"), "base")
        runGit(workRepo, "add", ".")
        runGit(workRepo, "commit", "-m", "base")
        runGit(workRepo, "remote", "add", "origin", bareRepo.toUri().toString())
        runGit(workRepo, "push", "-u", "origin", "master")
        baseSha = runGit(workRepo, "rev-parse", "HEAD")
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
    fun fiveCommitStackPushesOldestFirstKeepsAncestryAndCreatesNoWorktree() {
        val commits = createCommits(5) // oldest first
        val plan = planFor(commits)
        val stacked = StackedPlanBuilder.build(plan, commits.reversed().map { commitInfo(it) }, "master")

        assertEquals(
            listOf("feature/1", "feature/2", "feature/3", "feature/4", "feature/5"),
            stacked.groupsOldestFirst.map { it.group.branch },
        )
        assertEquals(
            listOf("master", "feature/1", "feature/2", "feature/3", "feature/4"),
            stacked.groupsOldestFirst.map { it.mergeRequestTarget },
        )

        val results = pushStacked(stacked, continueOnError = false)

        assertEquals(List(5) { PushStatus.SUCCESS }, results.map { it.status })
        assertEquals(
            listOf("master", "feature/1", "feature/2", "feature/3", "feature/4"),
            results.map { it.command.mergeRequestTarget },
        )
        commits.forEachIndexed { index, sha ->
            assertEquals(
                "remote branch ${index + 1} must point at its own tip",
                sha,
                remoteRev("refs/heads/feature/${index + 1}"),
            )
        }
        // Each branch contains all older commits; stacking changes only the MR target.
        for (index in 1 until commits.size) {
            assertEquals(
                "feature/${index + 1} must contain every older commit",
                commits.take(index).size,
                commits.take(index).count { isAncestor(it, "refs/heads/feature/${index + 1}") },
            )
        }
        assertEquals(baseSha, remoteRev("refs/heads/master"))
        assertLocalRepositoryUntouched(commits.last())
    }

    @Test
    fun failedMiddleBranchKeepsItsTargetAndDoesNotStopOrRollBackTheRest() {
        val commits = createCommits(5)
        // Move remote feature/3 to an unrelated child of base so pushing commit 3
        // there is a non-fast-forward rejection.
        val tree = runGit(workRepo, "rev-parse", "HEAD^{tree}")
        val unrelated = runGit(workRepo, "commit-tree", tree, "-p", baseSha, "-m", "unrelated remote commit")
        runGit(workRepo, "push", "origin", "$unrelated:refs/heads/feature/3")

        val plan = planFor(commits)
        val stacked = StackedPlanBuilder.build(plan, commits.reversed().map { commitInfo(it) }, "master")

        val results = pushStacked(stacked, continueOnError = true)

        assertEquals(
            listOf(
                PushStatus.SUCCESS,
                PushStatus.SUCCESS,
                PushStatus.FAILED,
                PushStatus.SUCCESS,
                PushStatus.SUCCESS,
            ),
            results.map { it.status },
        )
        val failed = results[2]
        assertEquals("feature/3", failed.command.branch)
        assertEquals("feature/2", failed.command.mergeRequestTarget)
        assertTrue(
            "expected a rejection, got: ${failed.details}",
            failed.details.contains("rejected", ignoreCase = true),
        )

        // Successful branches are not rolled back and later branches are still pushed.
        assertEquals(commits[0], remoteRev("refs/heads/feature/1"))
        assertEquals(commits[1], remoteRev("refs/heads/feature/2"))
        assertEquals(unrelated, remoteRev("refs/heads/feature/3"))
        assertEquals(commits[3], remoteRev("refs/heads/feature/4"))
        assertEquals(commits[4], remoteRev("refs/heads/feature/5"))
        assertEquals(baseSha, remoteRev("refs/heads/master"))
        assertLocalRepositoryUntouched(commits.last())
    }

    private fun createCommits(count: Int): List<String> = (1..count).map { index ->
        writeFile(workRepo.resolve("changes.txt"), "change $index")
        runGit(workRepo, "add", ".")
        runGit(workRepo, "commit", "-m", "DEMO-$index: commit $index")
        runGit(workRepo, "rev-parse", "HEAD")
    }

    private fun planFor(commitsOldestFirst: List<String>) =
        PushPlanBuilder.build(
            commitsOldestFirst.reversed().map { commitInfo(it) },
            commitsOldestFirst.toSet(),
            commitsOldestFirst.mapIndexed { index, sha -> sha to "feature/${index + 1}" }.toMap(),
            "origin",
            "master",
        )

    private fun commitInfo(hash: String): CommitInfo {
        val subject = runGit(workRepo, "show", "-s", "--format=%s", hash)
        return CommitInfo(hash, hash.take(7), "Test", "test@example.com", 0, subject)
    }

    /**
     * Runs one `git push` per command in stack order. Push options are omitted
     * because Git's file transport does not support them; the refspec and the
     * command metadata (branch, target, commit count) are the production ones.
     */
    private fun pushStacked(stacked: StackedPushPlan, continueOnError: Boolean) =
        PushCoordinator(continueOnError) { command, _ ->
            val (code, output) = runGitProcess(
                workRepo,
                listOf("push", "origin", command.refspec),
            )
            PushAttemptResult(
                status = if (code == 0) PushStatus.SUCCESS else PushStatus.FAILED,
                exitCode = code,
                details = output,
            )
        }.execute(stacked.toCommands(PushOptions()))

    private fun assertLocalRepositoryUntouched(expectedHead: String) {
        assertEquals(expectedHead, runGit(workRepo, "rev-parse", "HEAD"))
        assertEquals("", runGit(workRepo, "status", "--porcelain"))
        assertEquals(
            listOf("master"),
            runGit(workRepo, "for-each-ref", "--format=%(refname:short)", "refs/heads")
                .lines().filter { it.isNotBlank() },
        )
        val worktrees = runGit(workRepo, "worktree", "list", "--porcelain")
            .lines().filter { it.startsWith("worktree ") }
        assertEquals(1, worktrees.size)
        assertEquals(
            workRepo.toRealPath(),
            Path.of(worktrees.single().removePrefix("worktree ")).toRealPath(),
        )

        // No temporary checkout or clean branch directory was created next to the repo.
        val allowed = setOf("remote.git", "work")
        val entries = Files.list(tempDir).use { stream -> stream.map { it.name }.toList() }
        assertTrue("unexpected temp entries: $entries", entries.all { it in allowed })
    }

    private fun remoteRev(ref: String): String = runGit(tempDir, "--git-dir=$bareRepo", "rev-parse", ref)

    private fun isAncestor(ancestor: String, descendantRef: String): Boolean =
        runGitExit(tempDir, "--git-dir=$bareRepo", "merge-base", "--is-ancestor", ancestor, descendantRef) == 0

    private fun runGit(directory: Path, vararg args: String): String {
        val (code, output) = runGitProcess(directory, args.toList())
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
