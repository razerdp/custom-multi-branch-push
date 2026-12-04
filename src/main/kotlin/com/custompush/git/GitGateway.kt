package com.custompush.git

import com.custompush.core.CommitFileChange
import com.custompush.core.CommitInfo
import com.intellij.openapi.project.Project
import git4idea.repo.GitRemote
import git4idea.repo.GitRepository
import java.nio.charset.StandardCharsets
import java.nio.file.Path

class CustomPushException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Result of reading the changed files of one commit. */
data class CommitFiles(
    val files: List<CommitFileChange>,
    val message: String?,
)

/** Text that may be shown in the diff viewer, or a clear reason why it cannot. */
sealed class FileContentResult {
    data class Text(val text: String) : FileContentResult()
    data class Unavailable(val message: String) : FileContentResult()
}

/**
 * Git adapter.
 *
 * Read-only commands use [GitCli] (a direct child process with a hard timeout).
 * They must not use Git4Idea's GitLineHandler: its authentication preparation
 * waits for the IDE built-in server, which never completes while a modal
 * DialogWrapper holds the dialog open. Push still uses GitLineHandler because it
 * needs IDE credential handling and runs after the dialog closes.
 */
class GitGateway(private val project: Project) {

    private val cli = GitCli(project)

    fun loadSnapshot(repository: GitRepository): GitSnapshot {
        val branch = readCurrentBranch(repository)
            ?: throw CustomPushException("Checkout a local branch before using Custom Push.")
        // Always ask git for HEAD. repository.currentRevision can lag behind a
        // just-finished commit (observed as a false "HEAD has changed" error).
        val headOid = readHeadOid(repository)
            ?: throw CustomPushException("Cannot read HEAD for the current branch.")

        val remotes = repository.remotes.sortedBy { it.name }
        if (remotes.isEmpty()) {
            throw CustomPushException("No Git remote is configured for this repository.")
        }

        val liveUpstream = readUpstream(repository, remotes)
        val trackInfo = repository.getBranchTrackInfo(branch)
        val defaultRemote = liveUpstream?.remote
            ?: trackInfo?.remote?.name
            ?: remotes.firstOrNull { it.name == GitRemote.ORIGIN }?.name
            ?: remotes.first().name
        val upstreamLocalName = liveUpstream?.fullName
            ?: trackInfo?.remoteBranch?.nameForLocalOperations
        val upstreamBranchName = liveUpstream?.branch
            ?: trackInfo?.remoteBranch?.nameForRemoteOperations
        val defaultTargetBranch = upstreamBranchName ?: branch

        val branchesByRemote = readRemoteBranches(repository)
        val localBranchNames = readLocalBranches(repository)
        val commits = loadCommits(repository, upstreamLocalName, branch)

        return GitSnapshot(
            repositoryName = repository.root.name,
            repositoryRootPath = repository.root.path,
            currentBranch = branch,
            headOid = headOid,
            upstreamLocalName = upstreamLocalName,
            upstreamBranchName = upstreamBranchName,
            defaultRemote = defaultRemote,
            remoteNames = remotes.map { it.name },
            branchesByRemote = branchesByRemote,
            localBranchNames = localBranchNames,
            defaultTargetBranch = defaultTargetBranch,
            commits = commits,
        )
    }

    private fun loadCommits(
        repository: GitRepository,
        upstreamLocalName: String?,
        branch: String,
    ): List<CommitInfo> {
        val args = mutableListOf(
            "log",
            "--no-color",
            "--date=unix",
            "--format=%H%x1f%h%x1f%an%x1f%ae%x1f%at%x1f%s",
            "--max-count=500",
        )
        if (upstreamLocalName != null) {
            // Do not silently broaden a configured upstream range.
            args += "$upstreamLocalName..HEAD"
        } else {
            args += listOf("HEAD", "--not", "--remotes")
        }
        val range = if (upstreamLocalName != null) "$upstreamLocalName..HEAD" else "HEAD --not --remotes"
        val result = runRequired(repository, args, GitCli.LIST_TIMEOUT_MS, "git log $range on '$branch'")
        return GitOutputParser.parseCommits(result.stdout)
    }

    fun readHeadOid(repository: GitRepository): String? {
        val result = cli.run(
            repositoryRoot(repository),
            listOf("rev-parse", "HEAD"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        if (result.startFailed || result.timedOut || result.exitCode != 0) return null
        return result.stdout.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
    }

    private fun readCurrentBranch(repository: GitRepository): String? {
        val symbolic = cli.run(
            repositoryRoot(repository),
            listOf("symbolic-ref", "--short", "HEAD"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        if (!symbolic.startFailed && !symbolic.timedOut && symbolic.exitCode == 0) {
            val name = symbolic.stdout.trim()
            if (name.isNotEmpty()) return name
        }
        val abbrev = cli.run(
            repositoryRoot(repository),
            listOf("rev-parse", "--abbrev-ref", "HEAD"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        if (abbrev.startFailed || abbrev.timedOut || abbrev.exitCode != 0) return null
        val name = abbrev.stdout.trim()
        return name.takeIf { it.isNotEmpty() && it != "HEAD" }
    }

    private fun readUpstream(repository: GitRepository, remotes: List<GitRemote>): LiveUpstream? {
        val result = cli.run(
            repositoryRoot(repository),
            listOf("rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        if (result.startFailed || result.timedOut || result.exitCode != 0) return null
        val fullName = result.stdout.trim().takeIf { it.isNotEmpty() } ?: return null
        val remote = remotes.filter { fullName.startsWith("${it.name}/") }
            .maxByOrNull { it.name.length } ?: return null
        val branch = fullName.removePrefix("${remote.name}/")
        if (branch.isBlank()) return null
        return LiveUpstream(remote.name, branch, fullName)
    }

    private data class LiveUpstream(val remote: String, val branch: String, val fullName: String)

    fun readCommitFiles(repository: GitRepository, commit: CommitInfo): CommitFiles {
        val result = runRequired(
            repository,
            listOf(
                "diff-tree",
                "--root",
                "--no-commit-id",
                "--name-status",
                "-r",
                "-M",
                "-C",
                "-z",
                commit.hash,
            ),
            GitCli.LIST_TIMEOUT_MS,
            "git diff-tree --name-status ${commit.shortHash}",
        )
        val files = GitOutputParser.parseNameStatus(result.stdout)
        val message = if (files.isEmpty()) {
            "No file changes are shown for ${commit.shortHash}. Merge commits often have no diff here."
        } else {
            null
        }
        return CommitFiles(files, message)
    }

    /**
     * Reads `<rev>:<path>` as text. [rev] may be `<sha>` or `<sha>^`.
     */
    fun readFileContent(
        repository: GitRepository,
        rev: String,
        path: String,
        missingAsEmpty: Boolean = false,
    ): FileContentResult {
        val root = repositoryRoot(repository)
        val sizeResult = cli.run(
            root,
            listOf("cat-file", "-s", "$rev:$path"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        if (sizeResult.startFailed || sizeResult.timedOut) {
            return FileContentResult.Unavailable(
                "Cannot read $rev:$path: ${sizeResult.stderr.trim().ifEmpty { "git did not start or timed out" }}"
            )
        }
        if (sizeResult.exitCode != 0) {
            if (missingAsEmpty) return FileContentResult.Text("")
            val why = sizeResult.stderr.trim().ifEmpty { "not found" }
            return FileContentResult.Unavailable("Cannot read $rev:$path: $why")
        }
        val size = sizeResult.stdout.trim().toLongOrNull()
        if (size != null && size > GitCli.MAX_PREVIEW_BYTES) {
            return FileContentResult.Unavailable("File is larger than 2 MB and is not previewed.")
        }

        val result = cli.run(
            root,
            listOf("show", "--no-color", "$rev:$path"),
            GitCli.FILE_TIMEOUT_MS,
        )
        if (result.startFailed || result.timedOut) {
            return FileContentResult.Unavailable(
                "Cannot read $rev:$path: ${result.stderr.trim().ifEmpty { "git did not start or timed out" }}"
            )
        }
        if (result.exitCode != 0) {
            if (missingAsEmpty) return FileContentResult.Text("")
            val why = result.stderr.trim().ifEmpty { "not found" }
            return FileContentResult.Unavailable("Cannot read $rev:$path: $why")
        }
        if (result.stdoutBytes.size > GitCli.MAX_PREVIEW_BYTES) {
            return FileContentResult.Unavailable("File is larger than 2 MB and is not previewed.")
        }
        if (result.stdoutBytes.any { it == 0.toByte() }) {
            return FileContentResult.Unavailable("File looks binary and is not previewed.")
        }
        return FileContentResult.Text(String(result.stdoutBytes, StandardCharsets.UTF_8))
    }

    private fun readRemoteBranches(repository: GitRepository): Map<String, List<String>> {
        val result = cli.run(
            repositoryRoot(repository),
            listOf("for-each-ref", "--format=%(refname:short)", "refs/remotes"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        val found = mutableMapOf<String, MutableSet<String>>()
        if (!result.startFailed && !result.timedOut && result.exitCode == 0) {
            for (line in result.stdout.lineSequence()) {
                val shortName = line.trim()
                if (shortName.isEmpty() || shortName.endsWith("/HEAD")) continue
                val remote = repository.remotes.firstOrNull { shortName.startsWith("${it.name}/") } ?: continue
                val branch = shortName.removePrefix("${remote.name}/")
                if (branch.isNotBlank()) {
                    found.getOrPut(remote.name) { mutableSetOf() }.add(branch)
                }
            }
        }
        // Merge the (possibly cached) GitRepository view as a fallback.
        repository.branches.remoteBranches.forEach { remoteBranch ->
            found.getOrPut(remoteBranch.remote.name) { mutableSetOf() }
                .add(remoteBranch.nameForRemoteOperations)
        }
        return found.mapValues { (_, names) -> names.filter { it.isNotBlank() && it != "HEAD" }.sorted() }
            .toSortedMap()
    }

    private fun readLocalBranches(repository: GitRepository): List<String> {
        val result = cli.run(
            repositoryRoot(repository),
            listOf("for-each-ref", "--format=%(refname:short)", "refs/heads"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        val names = mutableSetOf<String>()
        if (!result.startFailed && !result.timedOut && result.exitCode == 0) {
            result.stdout.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { names.add(it) }
        }
        repository.branches.localBranches.forEach { names.add(it.name) }
        return names.sorted()
    }

    private fun runRequired(
        repository: GitRepository,
        args: List<String>,
        timeoutMs: Long,
        what: String,
    ): GitCliResult {
        val result = cli.run(repositoryRoot(repository), args, timeoutMs)
        if (result.startFailed) {
            throw CustomPushException("$what could not start: ${result.stderr.trim().ifBlank { "unknown error" }}")
        }
        if (result.timedOut) {
            throw CustomPushException("$what timed out after $timeoutMs ms.")
        }
        if (result.exitCode != 0) {
            throw CustomPushException(
                "$what failed (exit ${result.exitCode}): " +
                    result.stderr.trim().ifBlank { result.stdout.trim().ifBlank { "no error output" } },
            )
        }
        return result
    }

    private fun repositoryRoot(repository: GitRepository): Path = Path.of(repository.root.path)
}
