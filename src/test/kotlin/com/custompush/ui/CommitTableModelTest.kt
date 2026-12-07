package com.custompush.ui

import com.custompush.core.CommitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JTable
import javax.swing.ListSelectionModel

class CommitTableModelTest {

    @Test
    fun invalidTargetsOnlyBlockPushWhenTheRowIsSelected() {
        val model = CommitTableModel(
            listOf(commit("a"), commit("b")),
            defaultTarget = "master",
            remoteName = "origin",
        )
        model.toggleSelected(0) // unselected row 0
        model.setTarget(listOf(0), "a..b")

        assertTrue("an unselected invalid row must not block the push", model.invalidRows().isEmpty())

        model.toggleSelected(0)
        val invalid = model.invalidRows()
        assertEquals(1, invalid.size)
        assertEquals(0, invalid.single().first)
    }

    @Test
    fun selectedHashesAndTargetsReflectTheTable() {
        val model = CommitTableModel(
            listOf(commit("a"), commit("b")),
            defaultTarget = "master",
            remoteName = "origin",
        )
        model.toggleSelected(0)
        model.setTarget(listOf(1), "origin/feature/x")

        assertEquals(setOf("b"), model.selectedHashes())
        // The table stores what the user typed; PushPlanBuilder normalizes it.
        assertEquals("origin/feature/x", model.targetByHash()["b"])
        assertFalse(model.selectedRowIndexes().contains(0))
    }

    @Test
    fun refreshPreservesSelectionAndTargetsByHashAndReportsMissingSelected() {
        val model = CommitTableModel(
            listOf(commit("a"), commit("b"), commit("c")),
            defaultTarget = "master",
            remoteName = "origin",
        )
        model.toggleSelected(0) // a unselected
        model.setTarget(listOf(1), "formal")
        val previousSelected = model.selectedHashes()
        val previousTargets = model.targetByHash()

        val outcome = model.replaceCommits(
            listOf(commit("b"), commit("d")),
            previousSelected,
            previousTargets,
        )

        assertEquals(setOf("b"), model.selectedHashes())
        assertEquals("formal", model.targetByHash()["b"])
        assertFalse("new commit must not be auto-selected", model.selectedHashes().contains("d"))
        assertEquals("master", model.targetByHash()["d"])
        assertEquals(listOf("c"), outcome.missingSelected.map { it.hash })
        assertEquals(2, outcome.newCommits)
    }

    @Test
    fun firstRefreshOfAnEmptyTableSelectsAllButLaterRefreshesDoNot() {
        val empty = CommitTableModel(emptyList(), "master", "origin")
        val first = empty.replaceCommits(listOf(commit("a")), emptySet(), emptyMap())
        assertEquals(setOf("a"), empty.selectedHashes())
        assertTrue(first.missingSelected.isEmpty())

        empty.toggleSelected(0)
        val later = empty.replaceCommits(
            listOf(commit("a"), commit("b")),
            empty.selectedHashes(),
            empty.targetByHash(),
        )
        assertTrue("refresh must not silently select new commits", empty.selectedHashes().isEmpty())
        assertTrue(later.missingSelected.isEmpty())
    }

    @Test
    fun autoAssignDoesNotOverwriteManuallyEditedRows() {
        val model = CommitTableModel(
            listOf(commit("a"), commit("b"), commit("c")),
            defaultTarget = "master",
            remoteName = "origin",
        )
        model.setTarget(listOf(0), "manual/a")
        model.applyAutoTargets(
            mapOf(
                "a" to "auto_a",
                "b" to "auto_b",
                "c" to "auto_c",
            ),
        )

        assertEquals("manual/a", model.targetByHash()["a"])
        assertEquals("auto_b", model.targetByHash()["b"])
        assertEquals("auto_c", model.targetByHash()["c"])
        assertEquals(setOf("a"), model.manuallyEditedHashes())
    }

    @Test
    fun manualTargetsSurviveRefreshAndRemainProtectedFromAutoAssign() {
        val model = CommitTableModel(
            listOf(commit("a"), commit("b")),
            defaultTarget = "master",
            remoteName = "origin",
        )
        model.setTarget(listOf(0), "manual/a")
        model.replaceCommits(
            listOf(commit("a"), commit("c")),
            model.selectedHashes(),
            model.targetByHash(),
        )
        assertEquals(setOf("a"), model.manuallyEditedHashes())

        model.applyAutoTargets(mapOf("a" to "auto_a", "c" to "auto_c"))
        assertEquals("manual/a", model.targetByHash()["a"])
        assertEquals("auto_c", model.targetByHash()["c"])
    }

    @Test
    fun leadSelectionIndexSelectsTheFocusedRow() {
        val model = CommitTableModel(
            listOf(commit("a"), commit("b"), commit("c")),
            defaultTarget = "master",
            remoteName = "origin",
        )
        val table = JTable(model)
        table.selectionModel.selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        table.setRowSelectionInterval(0, 2)
        table.selectionModel.leadSelectionIndex = 2

        val lead = table.selectionModel.leadSelectionIndex
        assertEquals("c", model.commitAt(table.convertRowIndexToModel(lead))?.hash)
    }

    private fun commit(hash: String): CommitInfo = CommitInfo(
        hash = hash,
        shortHash = hash.take(7),
        authorName = "Test",
        authorEmail = "test@example.com",
        timestampSeconds = 0,
        subject = "subject $hash",
    )
}
