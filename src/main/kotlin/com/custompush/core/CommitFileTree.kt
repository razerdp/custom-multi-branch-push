package com.custompush.core

import java.util.TreeMap

/** One node in the changed-file tree (a directory or a file). */
data class ChangeTreeNode(
    val name: String,
    val path: String,
    val directory: Boolean,
    val change: CommitFileChange?,
    val children: List<ChangeTreeNode>,
    val fileCount: Int,
)

data class ChangeSummary(
    val total: Int,
    val added: Int,
    val renamed: Int,
    val copied: Int,
    val modified: Int,
    val deleted: Int,
) {
    /** E.g. "5 files · 1 added / 1 renamed / 2 modified / 1 deleted"; zero categories are omitted. */
    fun summaryText(): String {
        val categories = mutableListOf<String>()
        if (added > 0) categories += "$added added"
        if (renamed > 0) categories += "$renamed renamed"
        if (copied > 0) categories += "$copied copied"
        if (modified > 0) categories += "$modified modified"
        if (deleted > 0) categories += "$deleted deleted"
        val totalText = "$total file${if (total == 1) "" else "s"}"
        return if (categories.isEmpty()) totalText else "$totalText · " + categories.joinToString(" / ")
    }
}

data class ChangeTree(
    val roots: List<ChangeTreeNode>,
    val summary: ChangeSummary,
)

/**
 * Builds the directory tree for the changed files of one commit.
 * Directories come first, then files, case-insensitively sorted; every directory
 * stores the cumulative number of descendant files.
 */
object CommitFileTreeBuilder {
    fun build(files: List<CommitFileChange>): ChangeTree {
        val root = DirBuilder("", "")
        files.forEach { root.add(it) }
        val roots = root.buildChildren()
        var added = 0
        var renamed = 0
        var copied = 0
        var deleted = 0
        var modified = 0
        files.forEach {
            when (ChangeStatus.category(it.status)) {
                ChangeCategory.ADDED -> added++
                ChangeCategory.RENAMED -> renamed++
                ChangeCategory.COPIED -> copied++
                ChangeCategory.DELETED -> deleted++
                ChangeCategory.MODIFIED -> modified++
            }
        }
        return ChangeTree(roots, ChangeSummary(files.size, added, renamed, copied, modified, deleted))
    }

    private class DirBuilder(val name: String, val path: String) {
        // Keep directory keys case-sensitive: Git can track src/Foo and src/foo
        // as different directories. Display order is case-insensitive later.
        val directories = TreeMap<String, DirBuilder>()
        val files = mutableListOf<CommitFileChange>()

        fun add(change: CommitFileChange) {
            val parts = change.path.split('/', '\\').filter { it.isNotEmpty() }
            if (parts.isEmpty()) return
            var current = this
            for (i in 0 until parts.size - 1) {
                val part = parts[i]
                val childPath = if (current.path.isEmpty()) part else "${current.path}/$part"
                current = current.directories.getOrPut(part) { DirBuilder(part, childPath) }
            }
            current.files += change
        }

        fun buildChildren(): List<ChangeTreeNode> {
            val dirNodes = directories.values
                .map { it.build() }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            val fileNodes = files
                .distinctBy { it.path to it.oldPath }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.path.substringAfterLast('/') })
                .map { change ->
                    val name = change.path.substringAfterLast('/').ifEmpty { change.path }
                    ChangeTreeNode(
                        name = name,
                        path = change.path,
                        directory = false,
                        change = change,
                        children = emptyList(),
                        fileCount = 1,
                    )
                }
            val children = dirNodes + fileNodes
            return children
        }

        fun build(): ChangeTreeNode {
            val children = buildChildren()
            return ChangeTreeNode(
                name = name,
                path = path,
                directory = true,
                change = null,
                children = children,
                fileCount = children.sumOf { it.fileCount },
            )
        }
    }
}
