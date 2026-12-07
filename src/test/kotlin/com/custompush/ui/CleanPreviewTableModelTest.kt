package com.custompush.ui

import com.custompush.core.CleanBranchGroup
import com.custompush.core.CommitInfo
import com.custompush.git.CleanGroupStatus
import com.custompush.git.PreparedCleanGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanPreviewTableModelTest {

    private fun commit(branch: String, index: Int) = CommitInfo(
        hash = "$branch-$index-0123456789abcdef",
        shortHash = "$branch-$index",
        authorName = "Test",
        authorEmail = "test@example.com",
        timestampSeconds = 0,
        subject = "commit $index",
    )

    private fun group(branch: String, count: Int = 1) = CleanBranchGroup(
        branch = branch,
        commitsOldestFirst = (1..count).map { commit(branch, it) },
    )

    @Test
    fun readyGroupShowsShortShaStatusAndCommitCount() {
        val model = CleanPreviewTableModel(
            listOf(
                PreparedCleanGroup(
                    group = group("feature/111", count = 2),
                    status = CleanGroupStatus.READY,
                    cleanTip = "0123456789abcdef0123456789abcdef01234567",
                ),
            ),
        )

        assertEquals(1, model.rowCount)
        assertEquals(5, model.columnCount)
        assertEquals(1, model.getValueAt(0, CleanPreviewTableModel.COL_INDEX))
        assertEquals("feature/111", model.getValueAt(0, CleanPreviewTableModel.COL_BRANCH))
        assertEquals("0123456789ab", model.getValueAt(0, CleanPreviewTableModel.COL_TIP))
        assertEquals(2, model.getValueAt(0, CleanPreviewTableModel.COL_COMMITS))
        assertEquals("Ready", model.getValueAt(0, CleanPreviewTableModel.COL_STATUS))
        assertEquals("0123456789abcdef0123456789abcdef01234567", model.tipAt(0))
    }

    @Test
    fun conflictGroupHasNoTipAndListsPathsInItsTooltip() {
        val model = CleanPreviewTableModel(
            listOf(
                PreparedCleanGroup(
                    group = group("feature/222"),
                    status = CleanGroupStatus.CONFLICT,
                    conflictPaths = listOf("src/a.kt", "src/b.kt"),
                    message = "Merge conflict while applying abc1234",
                ),
            ),
        )

        assertEquals("-", model.getValueAt(0, CleanPreviewTableModel.COL_TIP))
        assertEquals("Conflict", model.getValueAt(0, CleanPreviewTableModel.COL_STATUS))
        assertNull(model.tipAt(0))
        val tooltip = model.tooltipAt(0)
        assertTrue(tooltip.startsWith("feature/222: Conflict"))
        assertTrue(tooltip.contains("Merge conflict while applying abc1234"))
        assertTrue(tooltip.contains("src/a.kt, src/b.kt"))
    }

    @Test
    fun statusTextAndErrorColoursFollowTheGroupStatus() {
        assertEquals("Ready", CleanPreviewTableModel.statusText(CleanGroupStatus.READY))
        assertEquals("Conflict", CleanPreviewTableModel.statusText(CleanGroupStatus.CONFLICT))
        assertEquals("Error", CleanPreviewTableModel.statusText(CleanGroupStatus.ERROR))
        assertEquals("Cancelled", CleanPreviewTableModel.statusText(CleanGroupStatus.CANCELLED))
        assertTrue(CleanPreviewTableModel.isErrorStatus(CleanGroupStatus.CONFLICT))
        assertTrue(CleanPreviewTableModel.isErrorStatus(CleanGroupStatus.ERROR))
        assertTrue(!CleanPreviewTableModel.isErrorStatus(CleanGroupStatus.READY))
        assertTrue(!CleanPreviewTableModel.isErrorStatus(CleanGroupStatus.CANCELLED))
    }

    @Test
    fun mixedRowsKeepTheirOwnStatusAndShortTip() {
        val model = CleanPreviewTableModel(
            listOf(
                PreparedCleanGroup(
                    group = group("feature/111", count = 2),
                    status = CleanGroupStatus.READY,
                    cleanTip = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                ),
                PreparedCleanGroup(
                    group = group("feature/222"),
                    status = CleanGroupStatus.ERROR,
                    message = "git commit-tree failed",
                ),
                PreparedCleanGroup(
                    group = group("feature/333"),
                    status = CleanGroupStatus.CANCELLED,
                    message = "Cancelled before the clean branch was complete.",
                ),
            ),
        )

        assertEquals(3, model.rowCount)
        assertEquals("aaaaaaaaaaaa", model.getValueAt(0, CleanPreviewTableModel.COL_TIP))
        assertEquals("-", model.getValueAt(1, CleanPreviewTableModel.COL_TIP))
        assertEquals("Error", model.getValueAt(1, CleanPreviewTableModel.COL_STATUS))
        assertEquals("Cancelled", model.getValueAt(2, CleanPreviewTableModel.COL_STATUS))
        assertEquals("feature/333", model.getValueAt(2, CleanPreviewTableModel.COL_BRANCH))
        assertEquals(3, model.getValueAt(2, CleanPreviewTableModel.COL_INDEX))
    }
}
