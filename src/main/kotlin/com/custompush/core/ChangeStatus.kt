package com.custompush.core

/** Category used for the file-tree summary and status colours. */
enum class ChangeCategory { ADDED, RENAMED, COPIED, MODIFIED, DELETED }

/**
 * Maps the letter produced by `git diff-tree --name-status` to a stable category.
 * A: added; R: renamed; C: copied; D: deleted; M/T/U/X: modified.
 *
 * The 2025.2 FileStatus API has no separate rename/copy status, so the tree
 * still paints R/C files with the MODIFIED colour, but the summary keeps them
 * as their own categories.
 */
object ChangeStatus {
    fun category(code: Char): ChangeCategory = when (code) {
        'A' -> ChangeCategory.ADDED
        'R' -> ChangeCategory.RENAMED
        'C' -> ChangeCategory.COPIED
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
