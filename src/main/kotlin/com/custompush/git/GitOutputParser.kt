package com.custompush.git

import com.custompush.core.ChangeStatus
import com.custompush.core.CommitFileChange
import com.custompush.core.CommitInfo
import java.nio.charset.StandardCharsets

/** Pure parsers for the machine formats used by GitGateway. */
object GitOutputParser {

    fun parseCommits(stdout: String): List<CommitInfo> = stdout.lineSequence().mapNotNull { parseCommitLine(it) }.toList()

    private fun parseCommitLine(line: String): CommitInfo? {
        val parts = line.split('\u001F', limit = 6)
        if (parts.size != 6) return null
        val hash = parts[0].trim()
        val shortHash = parts[1].trim()
        if (hash.isEmpty() || shortHash.isEmpty()) return null
        val timestamp = parts[4].trim().toLongOrNull() ?: return null
        return CommitInfo(
            hash = hash,
            shortHash = shortHash,
            authorName = parts[2],
            authorEmail = parts[3],
            timestampSeconds = timestamp,
            subject = parts[5],
        )
    }

    /**
     * Parses `git diff-tree --name-status` output.
     *
     * Production commands pass `-z`, which emits NUL-separated records and keeps
     * non-ASCII or whitespace paths unquoted; the line form is still accepted for
     * compatibility with callers and tests that do not use `-z`.
     */
    fun parseNameStatus(stdout: String): List<CommitFileChange> =
        if (stdout.indexOf('\u0000') >= 0) {
            parseNameStatusZ(stdout)
        } else {
            stdout.lineSequence().mapNotNull { parseFileLine(it) }.distinct().toList()
        }

    /**
     * Parses `git diff-tree --raw -z --no-abbrev` bytes.
     *
     * Each path is decoded on its own; a GB18030 path therefore cannot force an
     * unrelated UTF-8 path through the wrong decoder. Blob ids are retained so
     * the diff viewer can read content without passing a display name back to Git.
     */
    fun parseRawNameStatus(bytes: ByteArray, context: String): List<CommitFileChange> {
        val tokens = nulTokens(bytes)
        val files = mutableListOf<CommitFileChange>()
        var index = 0
        while (index < tokens.size) {
            val token = tokens[index]
            if (token.isEmpty() || token[0] != ':'.code.toByte()) {
                index++
                continue
            }
            val meta = String(token, StandardCharsets.US_ASCII)
            val parts = meta.split(' ')
            if (parts.size < 5) {
                index++
                continue
            }
            val oldOid = oidOrNull(parts[2])
            val newOid = oidOrNull(parts[3])
            val status = parts[4].firstOrNull()
            if (status == null || !ChangeStatus.isFileStatusLetter(status)) {
                index++
                continue
            }
            if (status == 'R' || status == 'C') {
                val oldPathBytes = tokens.getOrNull(index + 1) ?: break
                val newPathBytes = tokens.getOrNull(index + 2) ?: break
                val oldPath = decodePath(oldPathBytes, "$context (old path)", files.size)
                val newPath = decodePath(newPathBytes, "$context (new path)", files.size)
                files += CommitFileChange(
                    path = newPath,
                    oldPath = oldPath,
                    status = status,
                    oldOid = oldOid,
                    newOid = newOid,
                )
                index += 3
            } else {
                val pathBytes = tokens.getOrNull(index + 1) ?: break
                val path = decodePath(pathBytes, "$context (path)", files.size)
                files += CommitFileChange(
                    path = path,
                    oldPath = null,
                    status = status,
                    oldOid = oldOid,
                    newOid = newOid,
                )
                index += 2
            }
        }
        return files.distinct()
    }

    private fun nulTokens(bytes: ByteArray): List<ByteArray> {
        val tokens = mutableListOf<ByteArray>()
        var start = 0
        for (i in bytes.indices) {
            if (bytes[i] == 0.toByte()) {
                if (i > start) tokens += bytes.copyOfRange(start, i)
                start = i + 1
            }
        }
        if (start < bytes.size) tokens += bytes.copyOfRange(start, bytes.size)
        return tokens
    }

    private fun decodePath(bytes: ByteArray, context: String, index: Int): String =
        when (val decoded = GitTextDecoder.decode(bytes, context)) {
            is DecodedText.Text -> decoded.text
            is DecodedText.Unavailable -> "<undecodable path ${index + 1}>"
        }

    private fun oidOrNull(value: String): String? =
        value.takeIf { it.isNotBlank() && it.any { ch -> ch != '0' } }

    private fun parseNameStatusZ(stdout: String): List<CommitFileChange> {
        val tokens = stdout.split('\u0000')
        val files = mutableListOf<CommitFileChange>()
        var index = 0
        while (index < tokens.size) {
            val statusToken = tokens[index]
            if (statusToken.isEmpty()) {
                index++
                continue
            }
            val status = statusToken[0]
            if (status != 'A' && status != 'M' && status != 'D' && status != 'T' &&
                status != 'R' && status != 'C' && status != 'U' && status != 'X'
            ) {
                index++
                continue
            }
            if (status == 'R' || status == 'C') {
                val oldPath = tokens.getOrNull(index + 1) ?: break
                val newPath = tokens.getOrNull(index + 2) ?: break
                if (newPath.isNotEmpty()) {
                    files += CommitFileChange(path = newPath, oldPath = oldPath, status = status)
                }
                index += 3
            } else {
                val path = tokens.getOrNull(index + 1) ?: break
                if (path.isNotEmpty()) {
                    files += CommitFileChange(path = path, oldPath = null, status = status)
                }
                index += 2
            }
        }
        return files.distinct()
    }

    private fun parseFileLine(line: String): CommitFileChange? {
        val trimmed = line.trimEnd('\r')
        if (trimmed.isBlank()) return null
        val parts = trimmed.split('\t')
        if (parts.size < 2) return null
        val status = parts[0].firstOrNull() ?: return null
        return when (status) {
            'R', 'C' -> if (parts.size >= 3) {
                CommitFileChange(path = parts[2], oldPath = parts[1], status = status)
            } else {
                null
            }
            'A', 'M', 'D', 'T', 'U', 'X' -> CommitFileChange(path = parts[1], oldPath = null, status = status)
            else -> null
        }
    }
}
