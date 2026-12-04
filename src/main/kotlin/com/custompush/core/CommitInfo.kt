package com.custompush.core

/**
 * Immutable description of one local Git commit.
 *
 * Kept free of IntelliJ types so the planning/execution core can be unit tested
 * without starting an IDE application.
 */
data class CommitInfo(
    val hash: String,
    val shortHash: String,
    val authorName: String,
    val authorEmail: String,
    val timestampSeconds: Long,
    val subject: String,
)

/**
 * One changed file inside a commit.
 *
 * @param path new path (the only path for non-rename entries)
 * @param oldPath non-null only for renames/copies
 * @param status one of A, M, D, R, C, T
 */
data class CommitFileChange(
    val path: String,
    val oldPath: String?,
    val status: Char,
) {
    val statusLabel: String
        get() = when (status) {
            'A' -> "Added"
            'M' -> "Modified"
            'D' -> "Deleted"
            'R' -> "Renamed"
            'C' -> "Copied"
            'T' -> "Type changed"
            else -> status.toString()
        }
}
