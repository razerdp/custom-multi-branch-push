package com.custompush.git

import com.intellij.openapi.project.Project
import git4idea.config.GitExecutable
import git4idea.config.GitExecutableManager
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Result of one direct `git` invocation.
 *
 * [stdout] is decoded as UTF-8 for convenience; [stdoutBytes] is kept for binary
 * detection and exact content previews. [outputLimitExceeded] is set when either
 * stream grew past the configured cap; the process is terminated and [stderr]
 * carries a readable explanation. [outputReadFailed] means a reader did not finish
 * successfully, so an empty byte array must not be mistaken for valid empty output.
 */
data class GitCliResult(
    val exitCode: Int,
    val stdout: String,
    val stdoutBytes: ByteArray,
    val stderr: String,
    val timedOut: Boolean,
    val startFailed: Boolean = false,
    val outputLimitExceeded: Boolean = false,
    val outputReadFailed: Boolean = false,
)

/**
 * Runs read-only Git commands as a direct child process.
 *
 * This deliberately does NOT use Git4Idea's [git4idea.commands.GitLineHandler]:
 * its authentication preparation unconditionally asks the IDE built-in server
 * for an askpass port. Inside a modal DialogWrapper that wait can never finish
 * (and on EDT it logs "Should not wait for built-in server on EDT"), so the
 * read task never reaches `git show`. A plain process has no IDE authentication
 * dependency, and the hard timeout guarantees the UI can never stay in
 * "Loading..." forever.
 *
 * The Git executable still comes from Git4Idea's settings, so the user's
 * configured Git path is respected. Push keeps using GitLineHandler because it
 * needs the IDE credential helpers.
 *
 * Both output streams are read through a hard byte cap. A command that exceeds
 * the cap is terminated instead of exhausting the IDE heap.
 */
class GitCli(
    private val project: Project? = null,
    private val executablePathOverride: String? = null,
    private val maxStdoutBytes: Long = DEFAULT_MAX_OUTPUT_BYTES,
    private val maxStderrBytes: Long = DEFAULT_MAX_OUTPUT_BYTES,
) {
    init {
        require(maxStdoutBytes >= 0) { "maxStdoutBytes must not be negative" }
        require(maxStderrBytes >= 0) { "maxStderrBytes must not be negative" }
    }

    /**
     * Runs `git` in [workDir].
     *
     * [env] is applied over the inherited environment. When it is non-empty the
     * inherited commit identity variables are removed first, so commands such as
     * `git commit-tree` use the caller supplied [env] for the author and the
     * current user's Git identity for the committer, never a stale IDE or CI
     * environment. An empty [env] keeps the previous inherited behavior.
     */
    fun run(
        workDir: Path,
        args: List<String>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        env: Map<String, String> = emptyMap(),
        stdin: ByteArray? = null,
    ): GitCliResult {
        val command = try {
            buildCommand(workDir, args)
        } catch (t: Throwable) {
            return GitCliResult(-1, "", ByteArray(0), t.message ?: t.toString(), timedOut = false, startFailed = true)
        }

        val process = try {
            ProcessBuilder(command)
                .redirectErrorStream(false)
                .apply {
                    // Never let an inherited IDE environment redirect the
                    // command to a different repository.
                    environment().remove("GIT_DIR")
                    environment().remove("GIT_WORK_TREE")
                    environment()["GIT_TERMINAL_PROMPT"] = "0"
                    environment()["GIT_PAGER"] = "cat"
                    environment()["GIT_EDITOR"] = "true"
                    environment()["GIT_OPTIONAL_LOCKS"] = "0"
                    if (env.isNotEmpty()) {
                        val environmentVariables = environment()
                        for (name in COMMIT_IDENTITY_ENV_VARS) {
                            environmentVariables.remove(name)
                        }
                        environmentVariables.putAll(env)
                    }
                }
                .start()
        } catch (t: Throwable) {
            return GitCliResult(-1, "", ByteArray(0), t.message ?: t.toString(), timedOut = false, startFailed = true)
        }

        val startedAt = System.nanoTime()
        val deadlineNanos = startedAt + timeoutMs * 1_000_000L
        val stdoutFuture = CompletableFuture.supplyAsync({
            readLimited(process.inputStream, maxStdoutBytes, "stdout").also { read ->
                if (read is StreamRead.LimitExceeded) terminateProcessTree(process)
            }
        }, ioExecutor)
        val stderrFuture = CompletableFuture.supplyAsync({
            readLimited(process.errorStream, maxStderrBytes, "stderr").also { read ->
                if (read is StreamRead.LimitExceeded) terminateProcessTree(process)
            }
        }, ioExecutor)

        // Always close stdin: a command such as `git commit-tree` with an empty
        // message otherwise waits forever for EOF. The optional bytes are used
        // for exact commit messages.
        runCatching {
            process.outputStream.use { stream ->
                if (stdin != null && stdin.isNotEmpty()) {
                    stream.write(stdin)
                }
            }
        }

        val finished = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (t: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) {
            terminateProcessTree(process)
        }

        val drainMs = if (finished) {
            ((deadlineNanos - System.nanoTime()) / 1_000_000L).coerceAtLeast(100L)
        } else {
            READER_DRAIN_AFTER_KILL_MS
        }
        val stdoutRead = awaitReader(stdoutFuture, drainMs, "stdout")
        val stderrRead = awaitReader(stderrFuture, drainMs, "stderr")

        val exceeded = listOfNotNull(
            stdoutRead as? StreamRead.LimitExceeded,
            stderrRead as? StreamRead.LimitExceeded,
        )
        if (exceeded.isNotEmpty()) {
            return GitCliResult(
                exitCode = -1,
                stdout = "",
                stdoutBytes = ByteArray(0),
                stderr = outputLimitMessage(exceeded),
                timedOut = false,
                outputLimitExceeded = true,
            )
        }

        if (!finished) {
            return GitCliResult(
                exitCode = -1,
                stdout = "",
                stdoutBytes = ByteArray(0),
                stderr = "git command timed out after ${timeoutMs} ms",
                timedOut = true,
            )
        }

        val failures = listOfNotNull(
            stdoutRead as? StreamRead.Failure,
            stderrRead as? StreamRead.Failure,
        )
        if (failures.isNotEmpty()) {
            val detail = failures.joinToString("; ") { it.message }
            return GitCliResult(
                exitCode = -1,
                stdout = "",
                stdoutBytes = ByteArray(0),
                stderr = "Git output could not be read: $detail",
                timedOut = false,
                outputReadFailed = true,
            )
        }

        val stdoutBytes = (stdoutRead as? StreamRead.Data)?.bytes ?: ByteArray(0)
        val stderrBytes = (stderrRead as? StreamRead.Data)?.bytes ?: ByteArray(0)
        return GitCliResult(
            exitCode = runCatching { process.exitValue() }.getOrDefault(-1),
            stdout = String(stdoutBytes, StandardCharsets.UTF_8),
            stdoutBytes = stdoutBytes,
            stderr = String(stderrBytes, StandardCharsets.UTF_8),
            timedOut = false,
        )
    }

    private fun awaitReader(
        future: CompletableFuture<StreamRead>,
        timeoutMs: Long,
        stream: String,
    ): StreamRead = try {
        future.get(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
    } catch (t: Throwable) {
        if (t is InterruptedException) Thread.currentThread().interrupt()
        StreamRead.Failure("$stream reader did not finish (${t.message ?: t.javaClass.simpleName})")
    }

    private fun terminateProcessTree(process: Process) {
        runCatching { process.descendants().forEach { it.destroyForcibly() } }
        runCatching { process.destroyForcibly() }
        runCatching { process.waitFor(2, TimeUnit.SECONDS) }
    }

    private fun buildCommand(workDir: Path, args: List<String>): List<String> {
        val override = executablePathOverride
        if (override != null) {
            return listOf(override) + gitArguments(workDir.toAbsolutePath().toString(), args)
        }

        val executable = GitExecutableManager.getInstance().getExecutable(project)
        val rootArg = executable.convertFilePath(workDir.toAbsolutePath())
        val fullArgs = gitArguments(rootArg, args)
        return if (executable is GitExecutable.Wsl) {
            executable.createBundledCommandLine(requireNotNull(project), *fullArgs.toTypedArray())
                .getCommandLineList(null)
        } else {
            listOf(executable.exePath) + fullArgs
        }
    }

    private fun gitArguments(rootArg: String, args: List<String>): List<String> =
        listOf(
            "-C", rootArg,
            "-c", "core.quotepath=false",
            "-c", "log.showSignature=false",
        ) + args

    private fun readLimited(input: InputStream, limit: Long, stream: String): StreamRead {
        val buffer = ByteArray(READ_CHUNK_BYTES)
        val output = ByteArrayOutputStream()
        var total = 0L
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) return StreamRead.LimitExceeded(stream, limit)
                output.write(buffer, 0, read)
            }
            return StreamRead.Data(output.toByteArray())
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            return StreamRead.Failure(t.message ?: t.toString())
        } finally {
            runCatching { input.close() }
        }
    }

    private fun outputLimitMessage(exceeded: List<StreamRead.LimitExceeded>): String {
        val details = exceeded.joinToString(", ") { "${it.stream} > ${formatLimit(it.limit)}" }
        return "Git output limit exceeded ($details); process terminated."
    }

    private fun formatLimit(limit: Long): String =
        if (limit >= 1024 * 1024 && limit % (1024 * 1024) == 0L) {
            "${limit / (1024 * 1024)} MiB"
        } else {
            "$limit bytes"
        }

    private sealed class StreamRead {
        data class Data(val bytes: ByteArray) : StreamRead()
        data class LimitExceeded(val stream: String, val limit: Long) : StreamRead()
        data class Failure(val message: String) : StreamRead()
    }

    companion object {
        /** Object id of the empty Git tree, useful for tree building. */
        const val EMPTY_TREE_OID: String = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"

        const val DEFAULT_TIMEOUT_MS: Long = 15_000L
        const val HEAD_TIMEOUT_MS: Long = 5_000L
        const val LIST_TIMEOUT_MS: Long = 10_000L
        const val FILE_TIMEOUT_MS: Long = 30_000L
        const val MAX_PREVIEW_BYTES: Int = 2_000_000
        const val DEFAULT_MAX_OUTPUT_BYTES: Long = 64L * 1024 * 1024
        private const val READ_CHUNK_BYTES = 8 * 1024
        private const val READER_DRAIN_AFTER_KILL_MS = 1_000L
        private val COMMIT_IDENTITY_ENV_VARS = listOf(
            "GIT_AUTHOR_NAME",
            "GIT_AUTHOR_EMAIL",
            "GIT_AUTHOR_DATE",
            "GIT_COMMITTER_NAME",
            "GIT_COMMITTER_EMAIL",
            "GIT_COMMITTER_DATE",
        )
        private val ioExecutor: ExecutorService = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "custom-push-git-io").apply { isDaemon = true }
        }
    }
}
