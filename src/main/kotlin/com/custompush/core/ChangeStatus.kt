package com.custompush.core

/** Category used for the file-tree summary and status colours. */
enum class ChangeCategory { ADDED, MODIFIED, DELETED }

/**
 * Maps the letter produced by `git diff-tree --name-status` to a stable category.
 * A: added; D: deleted; M/T/R/C/U/X: modified (the platform has no separate
 * rename/move status in the 2025.2 FileStatus API).
 */
object ChangeStatus {
    fun category(code: Char): ChangeCategory = when (code) {
        'A' -> ChangeCategory.ADDED
        'D' -> ChangeCategory.DELETED
        else -> ChangeCategory.MODIFIED
    }

    fun label(code: Char): String = when (code) {
        'A' -> "Added"
        'D' -> "Deleted"
        'M' -> "Modified"
        'T' -> "Type changed"
        'R' -> "Renamed"
        'C' -> "Copied"
        'U' -> "Unmerged"
        'X' -> "Unknown"
        else -> "Changed"
    }

    fun isFileStatusLetter(code: Char): Boolean = code in "AMDTCRUX"
}
