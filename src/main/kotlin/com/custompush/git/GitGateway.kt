package com.custompush.git

import com.custompush.core.AutoBranchIdentity
import com.custompush.core.CommitFileChange
import com.custompush.core.CommitInfo
import com.intellij.openapi.project.Project
import git4idea.config.GitExecutableManager
import git4idea.repo.GitRemote
import git4idea.repo.GitRepository
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.Path

class CustomPushException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Result of reading the changed files of one commit. */
data class CommitFiles(
    val files: List<CommitFileChange>,
    val message: String?,
)

/** Live HEAD position used for the final push check. */
data class LiveHeadState(
    val branch: String?,
    val oid: String,
)

/** Text that may be shown in the diff viewer, or a clear reason why it cannot. */
sealed class FileContentResult {
    data class Text(
        val text: String,
        val charset: Charset = StandardCharsets.UTF_8,
    ) : FileContentResult()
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
        val identity = readGitIdentity(repository)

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
            identity = identity,
        )
    }

    fun readGitIdentity(repository: GitRepository): AutoBranchIdentity {
        val root = repositoryRoot(repository)
        return AutoBranchIdentity(
            userName = readGitConfig(root, "user.name"),
            userEmail = readGitConfig(root, "user.email"),
        )
    }

    private fun readGitConfig(root: Path, key: String): String? {
        val result = cli.run(root, listOf("config", "--get", key), GitCli.HEAD_TIMEOUT_MS)
        if (result.startFailed || result.timedOut || result.outputReadFailed || result.exitCode != 0) {
            return null
        }
        return result.stdout.trim().takeIf { it.isNotEmpty() }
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
            "--topo-order",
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

    /** Reads the symbolic branch and OID together, for a stale-plan check. */
    fun readHeadState(repository: GitRepository): LiveHeadState? {
        val oid = readHeadOid(repository) ?: return null
        return LiveHeadState(readCurrentBranch(repository), oid)
    }

    fun readHeadOid(repository: GitRepository): String? {
        val result = cli.run(
            repositoryRoot(repository),
            listOf("rev-parse", "HEAD"),
            GitCli.HEAD_TIMEOUT_MS,
        )
        if (result.startFailed || result.timedOut || result.outputReadFailed || result.exitCode != 0) return null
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
        if (!symbolic.startFailed && !symbolic.timedOut && !symbolic.outputReadFailed && symbolic.exitCode == 0) {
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
        if (result.startFailed || result.timedOut || result.outputReadFailed || result.exitCode != 0) return null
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
                "--raw",
                "-z",
                "--no-abbrev",
                "-r",
                "-M",
                "-C",
                commit.hash,
            ),
            GitCli.LIST_TIMEOUT_MS,
            "git diff-tree --raw ${commit.shortHash}",
        )
        val files = GitOutputParser.parseRawNameStatus(
            result.stdoutBytes,
            "Changed-file list for ${commit.shortHash}",
        )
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
    ): FileContentResult = readObjectContent(
        repository = repository,
        rev = "$rev:$path",
        label = "$rev:$path",
        missingAsEmpty = missingAsEmpty,
    )

    /**
     * Reads a blob by object id, so a display path that was decoded with a
     * fallback charset can never make the diff open a different file.
     */
    fun readFileContentByOid(repository: GitRepository, oid: String): FileContentResult =
        readObjectContent(
            repository = repository,
            rev = oid,
            label = "blob $oid",
            missingAsEmpty = false,
        )

    private fun readObjectContent(
        repository: GitRepository,
        rev: String,
        label: String,
        missingAsEmpty: Boolean,
    ): FileContentResult {
        val root = repositoryRoot(repository)
        val sizeResult = cli.run(
            root,
            listOf("cat-file", "-s", rev),
            GitCli.HEAD_TIMEOUT_MS,
        )
        if (sizeResult.startFailed || sizeResult.timedOut || sizeResult.outputLimitExceeded || sizeResult.outputReadFailed) {
            return FileContentResult.Unavailable(
                "Cannot read $label: ${sizeResult.stderr.trim().ifEmpty { "git did not start or timed out" }}"
            )
        }
        if (sizeResult.exitCode != 0) {
            if (missingAsEmpty) return FileContentResult.Text("")
            val why = sizeResult.stderr.trim().ifEmpty { "not found" }
            return FileContentResult.Unavailable("Cannot read $label: $why")
        }
        val size = sizeResult.stdout.trim().toLongOrNull()
        if (size != null && size > GitCli.MAX_PREVIEW_BYTES) {
            return FileContentResult.Unavailable("File is larger than 2 MB and is not previewed.")
        }

        val result = cli.run(
            root,
            listOf("show", "--no-color", rev),
            GitCli.FILE_TIMEOUT_MS,
        )
        if (result.startFailed || result.timedOut || result.outputLimitExceeded || result.outputReadFailed) {
            return FileContentResult.Unavailable(
                "Cannot read $label: ${result.stderr.trim().ifEmpty { "git did not start or timed out" }}"
            )
        }
        if (result.exitCode != 0) {
            if (missingAsEmpty) return FileContentResult.Text("")
            val why = result.stderr.trim().ifEmpty { "not found" }
            return FileContentResult.Unavailable("Cannot read $label: $why")
        }
        if (result.stdoutBytes.size > GitCli.MAX_PREVIEW_BYTES) {
            return FileContentResult.Unavailable("File is larger than 2 MB and is not previewed.")
        }
        return when (
            val decoded = GitTextDecoder.decode(result.stdoutBytes, "File $label")
        ) {
            is DecodedText.Text -> FileContentResult.Text(decoded.text, decoded.charset)
            is DecodedText.Unavailable -> FileContentResult.Unavailable(decoded.message)
        }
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
        if (result.outputLimitExceeded || result.outputReadFailed) {
            throw CustomPushException("$what failed: ${result.stderr.trim()}")
        }
        if (result.exitCode != 0) {
            throw CustomPushException(
                "$what failed (exit ${result.exitCode}): " +
                    result.stderr.trim().ifBlank { result.stdout.trim().ifBlank { "no error output" } },
            )
        }
        return result
    }

    // Clean branch building. The creator only creates objects and temporary
    // anchor refs; it never checks out, stages or rewrites the original branch.

    /** Clean mode needs a local Git executable; WSL/remote env and paths are not supported yet. */
    fun isLocalGit(): Boolean = GitExecutableManager.getInstance().getExecutable(project).isLocal

    /**
     * One creator instance is one preparation run. Reuse it for resolveBase,
     * prepareGroup and cleanup so the run owns its anchor refs.
     */
    fun newCleanBranchCreator(repository: GitRepository, remoteName: String): CleanBranchCreator =
        CleanBranchCreator(cli, Path.of(repository.root.path), remoteName)

    private fun repositoryRoot(repository: GitRepository): Path = Path.of(repository.root.path)
}
