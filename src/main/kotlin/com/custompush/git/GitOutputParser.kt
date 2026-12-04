package com.custompush.git

import com.custompush.core.CommitFileChange
import com.custompush.core.CommitInfo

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

    fun parseNameStatus(stdout: String): List<CommitFileChange> = stdout.lineSequence()
        .mapNotNull { parseFileLine(it) }
        .distinct()
        .toList()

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
