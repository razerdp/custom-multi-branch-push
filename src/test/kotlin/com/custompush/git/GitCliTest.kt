package com.custompush.git

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Regression test for the modal-dialog hang: read-only Git commands must finish
 * from a background thread within a hard deadline without Git4Idea's
 * authentication/built-in-server path.
 */
class GitCliTest {

    private lateinit var tempDir: Path

    @Before
    fun setUp() {
        Assume.assumeTrue("git executable is not available", gitAvailable())
        tempDir = Files.createTempDirectory("custompush-cli")
        runGit(tempDir, "init", "-b", "master", tempDir.toString())
        runGit(tempDir, "config", "user.name", "Custom Push Test")
        runGit(tempDir, "config", "user.email", "test@example.com")
        Files.writeString(tempDir.resolve("hello.txt"), "hello\n", StandardCharsets.UTF_8)
        runGit(tempDir, "add", ".")
        runGit(tempDir, "commit", "-m", "initial")
    }

    @After
    fun tearDown() {
        if (!::tempDir.isInitialized) return
        Files.walk(tempDir).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }

    @Test
    fun readsCommitFilesFromBackgroundThreadWithinDeadline() {
        val cli = GitCli(null, "git")
        val started = System.nanoTime()
        val result = CompletableFuture.supplyAsync {
            cli.run(tempDir, listOf("show", "--name-status", "--format=", "HEAD"), 10_000)
        }.get(10, TimeUnit.SECONDS)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        assertFalse("git command timed out", result.timedOut)
        assertEquals("git show failed: ${result.stderr}", 0, result.exitCode)
        assertTrue("background read took ${elapsedMs}ms", elapsedMs < 10_000)
        val files = GitOutputParser.parseNameStatus(result.stdout)
        assertEquals(1, files.size)
        assertEquals("hello.txt", files.single().path)
    }

    @Test
    fun readsUnicodeFileFromCommitOnBackgroundThread() {
        Files.writeString(tempDir.resolve("中文文件.txt"), "内容\n", StandardCharsets.UTF_8)
        runGit(tempDir, "add", ".")
        runGit(tempDir, "commit", "-m", "unicode file")
        val cli = GitCli(null, "git")
        val result = CompletableFuture.supplyAsync {
            cli.run(tempDir, listOf("show", "--name-status", "--format=", "HEAD"), 10_000)
        }.get(10, TimeUnit.SECONDS)
        assertEquals(0, result.exitCode)
        val files = GitOutputParser.parseNameStatus(result.stdout)
        assertTrue(files.any { it.path == "中文文件.txt" })
        val content = cli.run(tempDir, listOf("show", "HEAD:中文文件.txt"), 10_000)
        assertEquals(0, content.exitCode)
        assertTrue(content.stdout.contains("内容"))
    }

    @Test
    fun diffTreeHandlesRootCommitAndNamesStatus() {
        val cli = GitCli(null, "git")
        val root = cli.run(tempDir, listOf("rev-list", "--max-parents=0", "HEAD"), 10_000)
            .stdout.trim()
        val result = cli.run(
            tempDir,
            listOf("diff-tree", "--root", "--no-commit-id", "--name-status", "-r", "-M", "-C", "-z", root),
            10_000,
        )
        assertEquals(0, result.exitCode)
        val files = GitOutputParser.parseNameStatus(result.stdout)
        assertTrue(files.any { it.path == "hello.txt" && it.status == 'A' })
    }

    @Test
    fun readsRevParseAndFileContent() {
        val cli = GitCli(null, "git")
        val head = cli.run(tempDir, listOf("rev-parse", "HEAD"), 10_000)
        assertEquals(0, head.exitCode)
        assertTrue(head.stdout.trim().matches(Regex("[0-9a-f]{40,64}")))

        val content = cli.run(tempDir, listOf("show", "HEAD:hello.txt"), 10_000)
        assertEquals(0, content.exitCode)
        assertTrue(content.stdout.contains("hello"))
    }

    private fun runGit(directory: Path, vararg args: String) {
        val process = ProcessBuilder(listOf("git") + args)
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        val code = process.waitFor()
        assertEquals("git ${args.joinToString(" ")} failed ($code): $output", 0, code)
    }

    private fun gitAvailable(): Boolean = runCatching {
        ProcessBuilder("git", "--version").redirectErrorStream(true).start().waitFor() == 0
    }.getOrDefault(false)
}
