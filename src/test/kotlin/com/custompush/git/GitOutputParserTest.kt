package com.custompush.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitOutputParserTest {

    @Test
    fun parsesLogLinesWithUnitSeparators() {
        val stdout = "abc\u001Fabc1234\u001FAlice\u001Fa@example.com\u001F1700000000\u001Ffix: 中文标题\n" +
            "def\u001Fdef5678\u001FBob\u001Fb@example.com\u001F1700000100\u001Fsecond\n"
        val commits = GitOutputParser.parseCommits(stdout)
        assertEquals(2, commits.size)
        assertEquals("abc", commits[0].hash)
        assertEquals("abc1234", commits[0].shortHash)
        assertEquals("Alice", commits[0].authorName)
        assertEquals("fix: 中文标题", commits[0].subject)
        assertEquals(1700000000L, commits[0].timestampSeconds)
    }

    @Test
    fun ignoresMalformedLogLines() {
        val stdout = "not-a-line\n" +
            "abc\u001Fabc1234\u001FAlice\u001Fa@example.com\u001Fnot-a-number\u001Fsubject\n"
        assertTrue(GitOutputParser.parseCommits(stdout).isEmpty())
    }

    @Test
    fun parsesModifiedAddedDeletedAndRenamedEntries() {
        val stdout = "M\tclient/game/ui.py\n" +
            "A\t新文件.py\n" +
            "D\told/deleted.py\n" +
            "R100\told/path.py\tnew/path.py\n" +
            "C075\tcopy/from.py\tcopy/to.py\n"
        val files = GitOutputParser.parseNameStatus(stdout)
        assertEquals(5, files.size)
        assertEquals('M', files[0].status)
        assertEquals("client/game/ui.py", files[0].path)
        assertEquals("新文件.py", files[1].path)
        assertEquals('D', files[2].status)
        assertEquals('R', files[3].status)
        assertEquals("old/path.py", files[3].oldPath)
        assertEquals("new/path.py", files[3].path)
        assertEquals('C', files[4].status)
    }

    @Test
    fun preservesSpacesAndChineseCharactersInPaths() {
        val stdout = "A" + '\t' + "docs/中文 文件.txt" + '\n' +
            "M" + '\t' + "src/main/with space.kt" + '\n'
        val files = GitOutputParser.parseNameStatus(stdout)
        assertEquals("docs/中文 文件.txt", files[0].path)
        assertEquals("src/main/with space.kt", files[1].path)
    }

    @Test
    fun parsesNulSeparatedRecordsWithRenameAndUnicodePaths() {
        val nul = 0.toChar()
        val stdout = "A" + nul + "docs/中文 文件.txt" + nul +
            "M" + nul + "src/main/with space.kt" + nul +
            "R100" + nul + "old/path.py" + nul + "new/path.py" + nul +
            "C075" + nul + "copy/from.py" + nul + "copy/to.py" + nul
        val files = GitOutputParser.parseNameStatus(stdout)
        assertEquals(4, files.size)
        assertEquals("docs/中文 文件.txt", files[0].path)
        assertEquals("src/main/with space.kt", files[1].path)
        assertEquals("old/path.py", files[2].oldPath)
        assertEquals("new/path.py", files[2].path)
        assertEquals('R', files[2].status)
        assertEquals("copy/to.py", files[3].path)
        assertEquals('C', files[3].status)
    }

    @Test
    fun nulSeparatedPathsMayContainTabsAndNewlines() {
        val weirdPath = "weird" + 9.toChar() + "name" + 10.toChar() + ".txt"
        val stdout = "A" + 0.toChar() + weirdPath + 0.toChar()
        val files = GitOutputParser.parseNameStatus(stdout)
        assertEquals(weirdPath, files.single().path)
    }

    @Test
    fun ignoresBlankAndUnknownLines() {
        val stdout = "\n" + "X\ttypechange.py\n" + "garbage\n"
        val files = GitOutputParser.parseNameStatus(stdout)
        assertEquals(1, files.size)
        assertEquals('X', files.single().status)
    }
}
