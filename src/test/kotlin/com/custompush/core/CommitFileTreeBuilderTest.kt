package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitFileTreeBuilderTest {

    private fun change(path: String, status: Char, oldPath: String? = null) =
        CommitFileChange(path = path, oldPath = oldPath, status = status)

    @Test
    fun buildsDirectoryCountsAndDirectoryFirstOrdering() {
        val tree = CommitFileTreeBuilder.build(
            listOf(
                change("src/main/A.kt", 'A'),
                change("src/main/ui/B.kt", 'M'),
                change("src/test/C.kt", 'D'),
                change("README.md", 'M'),
                change("docs/new.md", 'R', "docs/old.md"),
                change("assets/中文 文件.txt", 'A'),
            ),
        )

        assertEquals(listOf("assets", "docs", "src", "README.md"), tree.roots.map { it.name })
        assertEquals(6, tree.summary.total)
        assertEquals(2, tree.summary.added)
        assertEquals(1, tree.summary.renamed)
        assertEquals(0, tree.summary.copied)
        assertEquals(2, tree.summary.modified)
        assertEquals(1, tree.summary.deleted)

        val src = tree.roots.first { it.name == "src" }
        assertTrue(src.directory)
        assertEquals(3, src.fileCount)
        assertEquals(listOf("main", "test"), src.children.map { it.name })
        assertEquals(2, src.children.first { it.name == "main" }.fileCount)
        assertEquals(1, src.children.first { it.name == "main" }.children.first { it.name == "ui" }.fileCount)
        assertEquals(1, src.children.first { it.name == "test" }.fileCount)
    }

    @Test
    fun keepsRenamedFileAsNewPathWithOldPath() {
        val tree = CommitFileTreeBuilder.build(
            listOf(change("docs/new.md", 'R', oldPath = "docs/old.md")),
        )
        val docs = tree.roots.single()
        val file = docs.children.single()
        assertEquals("new.md", file.name)
        assertEquals("docs/old.md", file.change?.oldPath)
        assertEquals(ChangeCategory.RENAMED, ChangeStatus.category(file.change!!.status))
    }

    @Test
    fun summaryCountsRenamedSeparatelyFromAddedAndModified() {
        val tree = CommitFileTreeBuilder.build(
            listOf(
                change("new.txt", 'A'),
                change("renamed.txt", 'R', "old.txt"),
                change("edited.txt", 'M'),
                change("gone.txt", 'D'),
            ),
        )
        assertEquals(1, tree.summary.added)
        assertEquals(1, tree.summary.renamed)
        assertEquals(0, tree.summary.copied)
        assertEquals(1, tree.summary.modified)
        assertEquals(1, tree.summary.deleted)
        assertEquals("4 files · 1 added / 1 renamed / 1 modified / 1 deleted", tree.summary.summaryText())
    }

    @Test
    fun summaryCountsCopiedSeparatelyFromAddedAndModified() {
        val tree = CommitFileTreeBuilder.build(
            listOf(
                change("source.txt", 'C', "original.txt"),
                change("new.txt", 'A'),
            ),
        )
        assertEquals(1, tree.summary.added)
        assertEquals(0, tree.summary.renamed)
        assertEquals(1, tree.summary.copied)
        assertEquals(0, tree.summary.modified)
        assertEquals("2 files · 1 added / 1 copied", tree.summary.summaryText())
    }

    @Test
    fun summaryTotalMatchesTreeLeavesAndCategorySumForMixedStatuses() {
        val tree = CommitFileTreeBuilder.build(
            listOf(
                change("src/new.kt", 'A'),
                change("src/renamed.kt", 'R', "src/old.kt"),
                change("src/copied.kt", 'C', "src/original.kt"),
                change("src/edited.kt", 'M'),
                change("src/gone.kt", 'D'),
            ),
        )
        fun leafCount(node: ChangeTreeNode): Int =
            if (!node.directory) 1 else node.children.sumOf { leafCount(it) }
        val leaves = tree.roots.sumOf { leafCount(it) }
        val categorySum = tree.summary.added + tree.summary.renamed + tree.summary.copied +
            tree.summary.modified + tree.summary.deleted
        assertEquals(5, leaves)
        assertEquals(tree.summary.total, leaves)
        assertEquals(tree.summary.total, categorySum)
        assertEquals(
            "5 files · 1 added / 1 renamed / 1 copied / 1 modified / 1 deleted",
            tree.summary.summaryText(),
        )
    }

    @Test
    fun summaryOmitsZeroCategoriesAndSingularizesOneFile() {
        val tree = CommitFileTreeBuilder.build(listOf(change("one.txt", 'A')))
        assertEquals("1 file · 1 added", tree.summary.summaryText())
    }

    @Test
    fun keepsCaseDifferentDirectoriesSeparate() {
        val tree = CommitFileTreeBuilder.build(
            listOf(change("src/Foo/a.kt", 'A'), change("src/foo/b.kt", 'M')),
        )
        val src = tree.roots.single()
        assertEquals(2, src.fileCount)
        assertEquals(listOf("Foo", "foo"), src.children.map { it.name })
        assertEquals(1, src.children[0].fileCount)
        assertEquals(1, src.children[1].fileCount)
    }

    @Test
    fun rootLevelFilesAreSortedAfterDirectories() {
        val tree = CommitFileTreeBuilder.build(
            listOf(change("b.txt", 'M'), change("a.txt", 'A'), change("z/inside.txt", 'D')),
        )
        assertEquals(listOf("z", "a.txt", "b.txt"), tree.roots.map { it.name })
    }
}
