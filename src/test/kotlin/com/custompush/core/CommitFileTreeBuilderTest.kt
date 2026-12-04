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
        assertEquals(3, tree.summary.modified)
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
        assertEquals(ChangeCategory.MODIFIED, ChangeStatus.category(file.change!!.status))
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
