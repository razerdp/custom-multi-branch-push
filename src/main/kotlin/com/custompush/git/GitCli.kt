package com.custompush.git

import com.intellij.openapi.project.Project
import git4idea.config.GitExecutable
import git4idea.config.GitExecutableManager
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Result of one direct `git` invocation.
 *
 * [stdout] is decoded as UTF-8 for convenience; [stdoutBytes] is kept for binary
 * detection and exact content previews.
 */
data class GitCliResult(
    val exitCode: Int,
    val stdout: String,
    val stdoutBytes: ByteArray,
    val stderr: String,
    val timedOut: Boolean,
    val startFailed: Boolean = false,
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
 */
class GitCli(
    private val project: Project? = null,
    private val executablePathOverride: String? = null,
) {
    fun run(workDir: Path, args: List<String>, timeoutMs: Long = DEFAULT_TIMEOUT_MS): GitCliResult {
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
                }
                .start()
        } catch (t: Throwable) {
            return GitCliResult(-1, "", ByteArray(0), t.message ?: t.toString(), timedOut = false, startFailed = true)
        }

        val stdoutFuture = CompletableFuture.supplyAsync {
            runCatching { process.inputStream.use { it.readBytes() } }.getOrDefault(ByteArray(0))
        }
        val stderrFuture = CompletableFuture.supplyAsync {
            runCatching { process.errorStream.use { it.readBytes() } }.getOrDefault(ByteArray(0))
        }

        val finished = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (t: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!finished) {
            runCatching { process.destroyForcibly() }
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
            return GitCliResult(
                exitCode = -1,
                stdout = "",
                stdoutBytes = ByteArray(0),
                stderr = "git command timed out after ${timeoutMs} ms",
                timedOut = true,
            )
        }

        val stdoutBytes = runCatching { stdoutFuture.get(5, TimeUnit.SECONDS) }.getOrDefault(ByteArray(0))
        val stderrBytes = runCatching { stderrFuture.get(5, TimeUnit.SECONDS) }.getOrDefault(ByteArray(0))
        return GitCliResult(
            exitCode = runCatching { process.exitValue() }.getOrDefault(-1),
            stdout = String(stdoutBytes, StandardCharsets.UTF_8),
            stdoutBytes = stdoutBytes,
            stderr = String(stderrBytes, StandardCharsets.UTF_8),
            timedOut = false,
        )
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

    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 15_000L
        const val HEAD_TIMEOUT_MS: Long = 5_000L
        const val LIST_TIMEOUT_MS: Long = 10_000L
        const val FILE_TIMEOUT_MS: Long = 30_000L
        const val MAX_PREVIEW_BYTES: Int = 2_000_000
    }
}
