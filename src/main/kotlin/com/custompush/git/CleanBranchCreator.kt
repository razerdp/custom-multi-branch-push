package com.custompush.git

import com.custompush.core.CleanBranchGroup
import com.custompush.core.CommitInfo
import com.custompush.core.GitAuthor
import com.custompush.core.RewriteUnit
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.UUID

/** The commit a clean branch chain starts from. */
data class CleanBase(
    /** Human readable ref that was resolved, for example `origin/master`. */
    val displayRef: String,
    val commit: String,
)

/** Outcome of preparing one clean branch. */
enum class CleanGroupStatus { READY, CONFLICT, ERROR, CANCELLED }

/**
 * Result of replaying one [CleanBranchGroup] on top of the base commit.
 *
 * [cleanCommitHashes] lists the commits created before the group stopped, so a
 * conflict in the second commit still reports the first one. [cleanTip] is set
 * only for [CleanGroupStatus.READY].
 */
data class PreparedCleanGroup(
    val group: CleanBranchGroup,
    val status: CleanGroupStatus,
    val cleanTip: String? = null,
    val cleanCommitHashes: List<String> = emptyList(),
    val conflictPaths: List<String> = emptyList(),
    val message: String = "",
)

/**
 * Builds clean commit chains without touching the original branch.
 *
 * Every selected commit is replayed on top of the remote base commit with a
 * `git merge-tree` three-way merge (base = the original commit's first parent)
 * and stored with `git commit-tree`. No checkout, worktree, index or working
 * tree command is ever used, so the repository state and the original commits
 * stay untouched.
 *
 * Merge commits are rejected: a merge's first-parent delta can contain commits
 * from another ticket, which would break the one-ticket guarantee. Root commits
 * cannot be replayed because the three-way merge needs a parent tree.
 *
 * Each creator instance is one preparation run. Its anchor refs include a random
 * run id (`refs/custom-push/clean/<runId>/<branch>`), so a canceled preview or a
 * parallel dialog can never delete another run's objects. Callers delete the
 * anchors after the pushes finish.
 */
class CleanBranchCreator(
    private val cli: GitCli,
    private val repositoryRoot: Path,
    private val remote: String,
    private val commitTimeoutMs: Long = 120_000,
) {
    private val runId: String = UUID.randomUUID().toString()

    private data class AuthorInfo(
        val name: String,
        val email: String,
        val date: String,
        val messageBytes: ByteArray,
        /** Optional `encoding` header of the original commit; null means Git's UTF-8 default. */
        val messageEncoding: String? = null,
    )

    private data class CommitMetadata(
        val parents: List<String>,
        val author: AuthorInfo,
    )

    private sealed class MetadataRead {
        data class Found(val metadata: CommitMetadata) : MetadataRead()
        data class Failed(val message: String) : MetadataRead()
    }

    /**
     * Resolves the remote-tracking base branch (`refs/remotes/<remote>/<base>`).
     *
     * A local branch of the same name is deliberately not used as a fallback:
     * the clean chain must start from the remote base that the MR will target,
     * otherwise local commits that are not part of this ticket could leak into
     * the clean diff. The caller should fetch when the ref is missing.
     */
    fun resolveBase(baseBranch: String): CleanBase {
        val remoteRef = "refs/remotes/$remote/$baseBranch"
        val remoteCommit = revParseCommit(remoteRef)
        if (remoteCommit != null) {
            return CleanBase(displayRef = "$remote/$baseBranch", commit = remoteCommit)
        }
        throw CustomPushException(
            "Cannot resolve the remote clean branch base '$remote/$baseBranch'. " +
                "Fetch the remote branch and try again.",
        )
    }

    /**
     * Replays [group] oldest first on top of [baseCommit].
     *
     * Contiguous runs of commits whose Squash box is ticked are folded into one
     * generated commit: each original commit still goes through `merge-tree`
     * against its first parent, intermediate ticked commits are stored only as
     * temporary objects, and the single final commit gets the newest commit's
     * tree as its content, the tip from before the run as its parent, the
     * newest author (or an author edit in the run) and all run messages joined
     * oldest to newest. Unticked commits keep their own generated commit.
     *
     * Edited authors replace only the author name/email; the original author
     * date and message bytes are preserved unless the unit is a squashed run.
     *
     * [isCancelled] is checked before every original commit; a cancelled group
     * keeps the generated commits completed so far in
     * [PreparedCleanGroup.cleanCommitHashes] but has no tip. [onCommit] is
     * called with a 1-based index for every original commit processed.
     */
    fun prepareGroup(
        group: CleanBranchGroup,
        baseCommit: String,
        isCancelled: () -> Boolean = { false },
        onCommit: (index: Int, total: Int, original: CommitInfo) -> Unit = { _, _, _ -> },
    ): PreparedCleanGroup {
        val total = group.commitCount
        var tip = baseCommit
        val newHashes = mutableListOf<String>()
        var processed = 0

        for (unit in group.rewriteUnits()) {
            if (isCancelled()) {
                return cancelled(group, newHashes)
            }

            val unitStartTip = tip
            var workTip = unitStartTip
            var lastTree: String? = null
            val unitMetadata = mutableListOf<AuthorInfo>()

            for (commit in unit.commits) {
                if (isCancelled()) {
                    return cancelled(group, newHashes)
                }

                val metadata = when (val read = readMetadata(commit.hash)) {
                    is MetadataRead.Found -> read.metadata
                    is MetadataRead.Failed -> return error(group, newHashes, read.message)
                }
                if (metadata.parents.size > 1) {
                    return error(
                        group,
                        newHashes,
                        "Merge commit ${commit.shortHash} (${commit.subject}) is not supported when commits are " +
                            "rebuilt (clean branches or squash); generated commits require non-merge commits.",
                    )
                }
                val parent = metadata.parents.firstOrNull()
                    ?: return error(
                        group,
                        newHashes,
                        "Commit ${commit.shortHash} has no parent; rebuilding commits for clean branches or " +
                            "squash requires commits based on a base branch.",
                    )

                val merge = cli.run(
                    repositoryRoot,
                    listOf(
                        "merge-tree",
                        "--write-tree",
                        "--no-messages",
                        "--name-only",
                        "-z",
                        "--merge-base=$parent",
                        workTip,
                        commit.hash,
                    ),
                    commitTimeoutMs,
                )
                if (merge.startFailed || merge.timedOut || merge.outputLimitExceeded || merge.outputReadFailed) {
                    return error(group, newHashes, mergeTreeFailure(merge, commit))
                }
                val tree: String
                when (merge.exitCode) {
                    0 -> {
                        tree = String(merge.stdoutBytes, StandardCharsets.UTF_8)
                            .substringBefore('\u0000')
                            .trim()
                        if (tree.isEmpty()) {
                            return error(
                                group,
                                newHashes,
                                "git merge-tree for ${commit.shortHash} did not return a tree OID.",
                            )
                        }
                    }
                    1 -> {
                        val tokens = String(merge.stdoutBytes, StandardCharsets.UTF_8).split('\u0000')
                        val paths = tokens.drop(1).filter { it.isNotEmpty() }
                        return PreparedCleanGroup(
                            group = group,
                            status = CleanGroupStatus.CONFLICT,
                            cleanCommitHashes = newHashes.toList(),
                            conflictPaths = paths,
                            message = conflictMessage(commit, paths),
                        )
                    }
                    else -> return error(group, newHashes, mergeTreeFailure(merge, commit))
                }

                if (unit.isCombinedRun) {
                    // Temporary commit: it exists only so the next commit in the
                    // run can merge against the tree accumulated so far. It is
                    // never reported as a generated commit; its anchor is
                    // replaced by the final squashed commit below.
                    val temporary = createCommit(tree, workTip, commit, metadata.author)
                    if (temporary.oid == null) {
                        return error(group, newHashes, temporary.failure ?: "git commit-tree failed.")
                    }
                    workTip = temporary.oid
                    // Keep the intermediate tip referenced while the rest of the
                    // run is built so a concurrent gc cannot prune it. It is
                    // replaced by the final squashed commit's anchor below.
                    val temporaryAnchor = anchorRef(group.branch)
                    val protect = cli.run(
                        repositoryRoot,
                        listOf("update-ref", "--no-deref", temporaryAnchor, workTip),
                        commitTimeoutMs,
                    )
                    if (isCommandFailure(protect)) {
                        return error(
                            group,
                            newHashes,
                            "Could not update the clean branch anchor '$temporaryAnchor': ${failureDetail(protect)}",
                        )
                    }
                } else {
                    val author = withOverride(metadata.author, group.authorOverrides[commit.hash])
                    val creation = createCommit(tree, workTip, commit, author)
                    if (creation.oid == null) {
                        return error(group, newHashes, creation.failure ?: "git commit-tree failed.")
                    }
                    workTip = creation.oid
                }
                lastTree = tree
                unitMetadata += metadata.author
            }

            val unitTip: String
            if (unit.isCombinedRun) {
                val newestCommit = unit.newest
                val newestAuthor = unitMetadata.last()
                val override = resolveSquashedAuthor(group, unit)
                val combinedMessages = when (val combined = combineMessages(unit.commits, unitMetadata)) {
                    is CombinedMessages.Found -> combined.bytes
                    is CombinedMessages.Failed -> return error(group, newHashes, combined.message)
                }
                val squashedAuthor = newestAuthor.copy(
                    name = override?.name ?: newestAuthor.name,
                    email = override?.email ?: newestAuthor.email,
                    messageBytes = combinedMessages,
                )
                val creation = createCommit(
                    tree = requireNotNull(lastTree),
                    parent = unitStartTip,
                    commit = newestCommit,
                    author = squashedAuthor,
                )
                if (creation.oid == null) {
                    return error(group, newHashes, creation.failure ?: "git commit-tree failed.")
                }
                unitTip = creation.oid
            } else {
                unitTip = workTip
            }

            newHashes += unitTip
            tip = unitTip
            val anchor = anchorRef(group.branch)
            val update = cli.run(
                repositoryRoot,
                listOf("update-ref", "--no-deref", anchor, tip),
                commitTimeoutMs,
            )
            if (isCommandFailure(update)) {
                return error(
                    group,
                    newHashes,
                    "Could not update the clean branch anchor '$anchor': ${failureDetail(update)}",
                )
            }
            for (commit in unit.commits) {
                processed += 1
                onCommit(processed, total, commit)
            }
        }

        return PreparedCleanGroup(
            group = group,
            status = CleanGroupStatus.READY,
            cleanTip = tip,
            cleanCommitHashes = newHashes.toList(),
        )
    }

    private fun cancelled(group: CleanBranchGroup, hashes: List<String>): PreparedCleanGroup =
        PreparedCleanGroup(
            group = group,
            status = CleanGroupStatus.CANCELLED,
            cleanCommitHashes = hashes.toList(),
            message = "Cancelled before the clean branch was complete.",
        )

    private fun withOverride(author: AuthorInfo, override: GitAuthor?): AuthorInfo =
        if (override == null) author else author.copy(name = override.name, email = override.email)

    /**
     * A squashed run has one resulting commit and one resulting author: the
     * newest ticked commit. Only that row's author edit applies; edits on older
     * ticked rows are edits of commits that are folded away and have no commit
     * of their own to carry them. With no edit the newest commit's original
     * author is kept.
     */
    private fun resolveSquashedAuthor(group: CleanBranchGroup, unit: RewriteUnit): GitAuthor? =
        group.authorOverrides[unit.newest.hash]

    private sealed class CombinedMessages {
        class Found(val bytes: ByteArray) : CombinedMessages()
        class Failed(val message: String) : CombinedMessages()
    }

    /**
     * Joins the messages of a squashed run oldest to newest, with a blank line
     * between messages and one trailing newline.
     *
     * A commit message is decoded strictly with the charset declared by its
     * `encoding` header (UTF-8 when absent), then the combined message is
     * written as UTF-8. Raw bytes from differently encoded commits are never
     * concatenated. Undecodable or unsupported input fails with the offending
     * commit instead of producing replacement characters.
     */
    private fun combineMessages(commits: List<CommitInfo>, authors: List<AuthorInfo>): CombinedMessages {
        val text = StringBuilder()
        for ((index, commit) in commits.withIndex()) {
            val author = authors.getOrNull(index) ?: continue
            val charsetName = author.messageEncoding?.takeIf { it.isNotBlank() } ?: "UTF-8"
            val charset = try {
                Charset.forName(charsetName)
            } catch (t: Throwable) {
                return CombinedMessages.Failed(
                    "Cannot decode the message of ${commit.shortHash}: unsupported message encoding '$charsetName'.",
                )
            }
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val decoded = try {
                decoder.decode(ByteBuffer.wrap(author.messageBytes)).toString()
            } catch (e: CharacterCodingException) {
                return CombinedMessages.Failed(
                    "Cannot decode the message of ${commit.shortHash} using encoding '$charsetName'; " +
                        "the squashed commit was not built to avoid corrupting its message.",
                )
            }
            val trimmed = decoded.trimEnd('\r', '\n')
            if (trimmed.isEmpty()) continue
            if (text.isNotEmpty()) text.append("\n\n")
            text.append(trimmed)
        }
        val bytes = if (text.isEmpty()) ByteArray(0) else (text.toString() + "\n").toByteArray(StandardCharsets.UTF_8)
        return CombinedMessages.Found(bytes)
    }

    /** Ref that keeps the latest clean commit of [branch] alive until the push. */
    fun anchorRef(branch: String): String = "refs/custom-push/clean/$runId/$branch"

    /** Best-effort delete of one anchor ref; a failure is not reported. */
    fun deleteAnchorRef(branch: String) {
        runCatching {
            cli.run(
                repositoryRoot,
                listOf("update-ref", "-d", "--no-deref", anchorRef(branch)),
                commitTimeoutMs,
            )
        }
    }

    /** Best-effort delete of the anchor refs of several branches. */
    fun deleteAllAnchorRefs(branches: Collection<String>) {
        branches.forEach { deleteAnchorRef(it) }
    }

    private fun error(
        group: CleanBranchGroup,
        hashes: List<String>,
        message: String,
    ): PreparedCleanGroup = PreparedCleanGroup(
        group = group,
        status = CleanGroupStatus.ERROR,
        cleanCommitHashes = hashes.toList(),
        message = message,
    )

    private data class CommitCreation(
        val oid: String?,
        val failure: String?,
    )

    private fun createCommit(
        tree: String,
        parent: String,
        commit: CommitInfo,
        author: AuthorInfo,
    ): CommitCreation = try {
        val result = cli.run(
            repositoryRoot,
            listOf("commit-tree", tree, "-p", parent, "-F", "-"),
            commitTimeoutMs,
            mapOf(
                "GIT_AUTHOR_NAME" to author.name,
                "GIT_AUTHOR_EMAIL" to author.email,
                "GIT_AUTHOR_DATE" to author.date,
            ),
            stdin = author.messageBytes,
        )
        if (isCommandFailure(result)) {
            CommitCreation(
                null,
                "git commit-tree for ${commit.shortHash} failed: ${failureDetail(result)}",
            )
        } else {
            val oid = result.stdout.lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (oid == null) {
                CommitCreation(null, "git commit-tree for ${commit.shortHash} did not return a commit id.")
            } else {
                CommitCreation(oid, null)
            }
        }
    } catch (t: Throwable) {
        CommitCreation(
            null,
            "Cannot create the clean commit for ${commit.shortHash}: ${t.message ?: t}",
        )
    }

    private fun mergeTreeFailure(result: GitCliResult, commit: CommitInfo): String {
        val message = failureMessage("git merge-tree for ${commit.shortHash}", result)
        val output = (result.stderr + "\n" + result.stdout).lowercase()
        val unsupported = "unknown option" in output || "write-tree" in output || "usage" in output
        return if (unsupported) {
            "$message Git 2.40 or newer is required for clean branches."
        } else {
            message
        }
    }

    private fun conflictMessage(commit: CommitInfo, paths: List<String>): String {
        val listed = if (paths.size > MAX_CONFLICT_PATHS) {
            paths.take(MAX_CONFLICT_PATHS).joinToString(", ") +
                " and ${paths.size - MAX_CONFLICT_PATHS} more"
        } else {
            paths.joinToString(", ")
        }
        val shown = listed.ifEmpty { "(no paths reported)" }
        return "Merge conflict while applying ${commit.shortHash} (${commit.subject}): $shown"
    }

    /**
     * Reads the raw commit object, not `git show` pretty output: parents,
     * author identity/date and the exact message bytes are all preserved.
     */
    private fun readMetadata(hash: String): MetadataRead {
        val result = cli.run(
            repositoryRoot,
            listOf("cat-file", "commit", hash),
            commitTimeoutMs,
        )
        if (isCommandFailure(result)) {
            return MetadataRead.Failed(
                "Cannot read commit $hash: ${failureDetail(result)}",
            )
        }
        val bytes = result.stdoutBytes
        var headerEnd = -1
        for (index in 0 until bytes.size - 1) {
            if (bytes[index] == '\n'.code.toByte() && bytes[index + 1] == '\n'.code.toByte()) {
                headerEnd = index
                break
            }
        }
        if (headerEnd < 0) {
            return MetadataRead.Failed("Cannot parse commit $hash: no header terminator.")
        }
        val headers = String(bytes, 0, headerEnd, StandardCharsets.UTF_8)
        val lines = headers.lineSequence().toList()
        val parents = lines.filter { it.startsWith("parent ") }
            .map { it.removePrefix("parent ").trim() }
            .filter { it.isNotEmpty() }
        val messageEncoding = lines.firstOrNull { it.startsWith("encoding ") }
            ?.removePrefix("encoding ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val authorLine = lines.firstOrNull { it.startsWith("author ") }
            ?: return MetadataRead.Failed("Cannot parse commit $hash: no author header.")
        val authorValue = authorLine.removePrefix("author ")
        val open = authorValue.lastIndexOf(" <")
        val close = if (open >= 0) authorValue.indexOf("> ", open + 2) else -1
        if (open < 0 || close < 0) {
            return MetadataRead.Failed("Cannot parse commit $hash: malformed author header.")
        }
        val name = authorValue.substring(0, open)
        val email = authorValue.substring(open + 2, close)
        val date = authorValue.substring(close + 2).trim()
        if (date.isEmpty()) {
            return MetadataRead.Failed("Cannot parse commit $hash: missing author date.")
        }
        val messageBytes = bytes.copyOfRange(headerEnd + 2, bytes.size)
        return MetadataRead.Found(
            CommitMetadata(
                parents = parents,
                author = AuthorInfo(
                    name = name,
                    email = email,
                    date = date,
                    messageBytes = messageBytes,
                    messageEncoding = messageEncoding,
                ),
            ),
        )
    }

    private fun revParseCommit(ref: String): String? {
        val result = cli.run(
            repositoryRoot,
            listOf("rev-parse", "--verify", "--quiet", "$ref^{commit}"),
            commitTimeoutMs,
        )
        if (isCommandFailure(result)) return null
        return result.stdout.trim().takeIf { it.isNotEmpty() }
    }

    private fun isCommandFailure(result: GitCliResult): Boolean =
        result.startFailed || result.timedOut || result.outputLimitExceeded ||
            result.outputReadFailed || result.exitCode != 0

    private fun failureMessage(action: String, result: GitCliResult): String = when {
        result.startFailed ->
            "$action could not start: ${result.stderr.trim().ifBlank { "unknown error" }}"
        result.timedOut -> "$action timed out after $commitTimeoutMs ms."
        result.outputLimitExceeded -> "$action output exceeded the limit: ${result.stderr.trim()}"
        result.outputReadFailed -> "$action output could not be read: ${result.stderr.trim()}"
        else -> "$action failed (exit ${result.exitCode}): ${failureDetail(result)}"
    }

    private fun failureDetail(result: GitCliResult): String =
        result.stderr.trim().ifBlank { result.stdout.trim() }.ifBlank { "no output" }

    private companion object {
        const val MAX_CONFLICT_PATHS = 6
    }
}
