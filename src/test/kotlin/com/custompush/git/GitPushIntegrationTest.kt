package com.custompush.git

import com.custompush.core.CommitInfo
import com.custompush.core.PushGroup
import com.custompush.core.PushOptions
import com.custompush.core.PushPlanBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

/**
 * Real Git integration test: builds a temporary bare remote and a work repo,
 * executes the exact argv produced by the production builder and inspects the
 * remote branch tips.
 */
class GitPushIntegrationTest {

    private lateinit var tempDir: Path
    private lateinit var bareRepo: Path
    private lateinit var workRepo: Path
    private lateinit var baseSha: String

    @Before
    fun setUp() {
        Assume.assumeTrue("git executable is not available", gitVersionWorks())
        tempDir = Files.createTempDirectory("custom-push-it")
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
    fun separateBranchesReceiveTheirTipCommitsAndAncestorRuleIsDocumented() {
        val a = createCommit("commit A")
        val b = createCommit("commit B")
        val localHead = runGit(workRepo, "rev-parse", "HEAD")
        val localStatus = runGit(workRepo, "status", "--porcelain")

        val plan = PushPlanBuilder.build(
            listOf(commitInfo(b), commitInfo(a)),
            setOf(a, b),
            mapOf(a to "feature/a", b to "feature/b"),
            "origin",
            "master",
        )
        assertEquals(listOf("feature/a", "feature/b"), plan.groups.map { it.branch })

        val groupA = plan.groups.first { it.branch == "feature/a" }
        val groupB = plan.groups.first { it.branch == "feature/b" }
        assertEquals(a, groupA.tip.hash)
        assertEquals(b, groupB.tip.hash)
        assertEquals("$a:refs/heads/feature/a", groupA.refspec)
        assertEquals("$b:refs/heads/feature/b", groupB.refspec)

        val options = PushOptions()
        pushGroup(groupA, options)
        pushGroup(groupB, options)

        assertEquals(a, remoteRev("refs/heads/feature/a"))
        assertEquals(b, remoteRev("refs/heads/feature/b"))
        assertEquals(baseSha, remoteRev("refs/heads/master"))

        // Pushing B to feature/b also sends A (its ancestor), which is the Git constraint
        // the dialog warns about.
        assertTrue("feature/b must contain commit A", isAncestor(a, "refs/heads/feature/b"))

        assertEquals(localHead, runGit(workRepo, "rev-parse", "HEAD"))
        assertEquals(localStatus, runGit(workRepo, "status", "--porcelain"))
    }

    @Test
    fun twoCommitsCanBeGroupedIntoOneBranch() {
        val a = createCommit("commit A")
        val b = createCommit("commit B")
        val localHead = runGit(workRepo, "rev-parse", "HEAD")
        val localStatus = runGit(workRepo, "status", "--porcelain")

        val plan = PushPlanBuilder.build(
            listOf(commitInfo(b), commitInfo(a)),
            setOf(a, b),
            mapOf(a to "feature/combined", b to "feature/combined"),
            "origin",
            "master",
        )
        assertEquals(1, plan.groups.size)
        val group = plan.groups.single()
        assertEquals(b, group.tip.hash)
        assertEquals(2, group.commitCount)
        assertEquals("$b:refs/heads/feature/combined", group.refspec)
        assertTrue(group.extraCommits.isEmpty())
        assertTrue(plan.warnings.isEmpty())

        pushGroup(group, PushOptions())
        assertEquals(b, remoteRev("refs/heads/feature/combined"))
        assertTrue(isAncestor(a, "refs/heads/feature/combined"))
        assertEquals(localHead, runGit(workRepo, "rev-parse", "HEAD"))
        assertEquals(localStatus, runGit(workRepo, "status", "--porcelain"))
    }

    @Test
    fun nonFastForwardRejectedAndForceWithLeaseWorksAfterFetch() {
        val x = createCommit("commit X")
        runGit(workRepo, "push", "origin", "$x:refs/heads/feature/nff")

        // Another clone moves the remote branch to Y, which is not an ancestor of a new local Z.
        val other = tempDir.resolve("other")
        runGit(tempDir, "clone", bareRepo.toString(), other.toString())
        runGit(other, "config", "user.name", "Other User")
        runGit(other, "config", "user.email", "other@example.com")
        runGit(other, "checkout", "-b", "feature/nff", "origin/feature/nff")
        writeFile(other.resolve("other.txt"), "Y")
        runGit(other, "add", ".")
        runGit(other, "commit", "-m", "commit Y")
        val y = runGit(other, "rev-parse", "HEAD")
        runGit(other, "push", "origin", "HEAD:refs/heads/feature/nff")
        assertEquals(y, remoteRev("refs/heads/feature/nff"))

        // Z descends from X but not from Y, so the push is a non-fast-forward.
        val tree = runGit(workRepo, "rev-parse", "$x^{tree}")
        val z = runGit(workRepo, "commit-tree", tree, "-p", x, "-m", "commit Z")

        val localHead = runGit(workRepo, "rev-parse", "HEAD")
        val localStatus = runGit(workRepo, "status", "--porcelain")

        val plan = PushPlanBuilder.build(
            listOf(commitInfo(z)),
            setOf(z),
            mapOf(z to "feature/nff"),
            "origin",
            "master",
        )
        val group = plan.groups.single()
        assertEquals("$z:refs/heads/feature/nff", group.refspec)

        val (failedCode, failedOutput) = pushGroupRaw(group, PushOptions())
        assertNotEquals("non-fast-forward push must fail: $failedOutput", 0, failedCode)
        assertTrue(
            "expected a rejection message, got: $failedOutput",
            failedOutput.contains("rejected", ignoreCase = true) ||
                failedOutput.contains("non-fast-forward", ignoreCase = true),
        )
        assertEquals(y, remoteRev("refs/heads/feature/nff"))

        // Make the remote-tracking ref current, which is what --force-with-lease needs.
        runGit(workRepo, "fetch", "origin")
        assertEquals(y, runGit(workRepo, "rev-parse", "refs/remotes/origin/feature/nff"))

        val (forceCode, forceOutput) = pushGroupRaw(group, PushOptions(forceWithLease = true))
        assertEquals("force-with-lease push failed: $forceOutput", 0, forceCode)
        assertEquals(z, remoteRev("refs/heads/feature/nff"))

        assertEquals(localHead, runGit(workRepo, "rev-parse", "HEAD"))
        assertEquals(localStatus, runGit(workRepo, "status", "--porcelain"))
    }

    private fun createCommit(message: String): String {
        writeFile(workRepo.resolve("changes.txt"), message)
        runGit(workRepo, "add", ".")
        runGit(workRepo, "commit", "-m", message)
        return runGit(workRepo, "rev-parse", "HEAD")
    }

    private fun commitInfo(hash: String): CommitInfo {
        val subject = runGit(workRepo, "show", "-s", "--format=%s", hash)
        return CommitInfo(hash, hash.take(7), "Test", "test@example.com", 0, subject)
    }

    private fun pushGroup(group: PushGroup, options: PushOptions) {
        val (code, output) = pushGroupRaw(group, options)
        assertEquals("git push failed for ${group.branch}: $output", 0, code)
    }

    private fun pushGroupRaw(group: PushGroup, options: PushOptions): Pair<Int, String> {
        val argv = options.toArgv("origin", group.refspec)
        val process = ProcessBuilder(listOf("git", "push") + argv)
            .directory(workRepo.toFile())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        val code = process.waitFor()
        return code to output
    }

    private fun remoteRev(ref: String): String =
        runGit(tempDir, "--git-dir=$bareRepo", "rev-parse", ref)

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
