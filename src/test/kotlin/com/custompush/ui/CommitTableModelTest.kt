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

    @Test
    fun authorColumnIsEditableAndPrefilledWithNameAndEmail() {
        val model = CommitTableModel(listOf(commit("a")), "master", "origin")

        assertEquals("Test <test@example.com>", model.getValueAt(0, CommitTableModel.COL_AUTHOR))
        assertTrue(model.isCellEditable(0, CommitTableModel.COL_AUTHOR))
        assertTrue(model.isCellEditable(0, CommitTableModel.COL_TARGET))
        assertFalse("Squash is toggled by click handlers, not an inline text editor", model.isCellEditable(0, CommitTableModel.COL_SQUASH))
        assertEquals(java.lang.Boolean::class.java, model.getColumnClass(CommitTableModel.COL_SQUASH))
        assertEquals("Squash", model.getColumnName(CommitTableModel.COL_SQUASH))

        model.setAuthor(0, "New Name <new@example.com>")

        assertEquals("New Name <new@example.com>", model.getValueAt(0, CommitTableModel.COL_AUTHOR))
        assertTrue(model.invalidAuthors().isEmpty())
        assertEquals(
            mapOf("a" to com.custompush.core.GitAuthor("New Name", "new@example.com")),
            model.authorOverrides(),
        )
        assertTrue(model.rewriteChoices().authorOverrides.containsKey("a"))
    }

    @Test
    fun unchangedOrInvalidAuthorDoesNotBecomeAnOverride() {
        val model = CommitTableModel(listOf(commit("a"), commit("b")), "master", "origin")

        // Re-setting the original text (even with extra spaces) is not an edit.
        model.setAuthor(0, "  Test <test@example.com>  ")
        assertTrue(model.authorOverrides().isEmpty())

        // Invalid author blocks only while its row is selected and has no override.
        model.toggleSelected(1) // unselect b
        model.setAuthor(1, "Broken Author")
        assertTrue("unselected invalid author must not block the push", model.invalidAuthors().isEmpty())
        assertTrue(model.authorOverrides().isEmpty())
        assertTrue(model.rewriteChoices().authorOverrides.isEmpty())

        model.toggleSelected(1)
        val invalid = model.invalidAuthors()
        assertEquals(1, invalid.size)
        assertEquals(1, invalid.single().first)
        assertTrue(invalid.single().second.contains("Name <email>"))
    }

    @Test
    fun squashDoesNotTurnUnselectedRowsIntoRewriteChoices() {
        val model = CommitTableModel(listOf(commit("a"), commit("b")), "master", "origin")
        var changes = 0
        model.onChange = { changes++ }

        model.setAllSquash(true)
        assertEquals(setOf("a", "b"), model.squashHashes())
        assertEquals(setOf("a", "b"), model.rewriteChoices().squashHashes)
        assertTrue(model.getValueAt(0, CommitTableModel.COL_SQUASH) as Boolean)
        assertTrue(changes > 0)

        model.toggleSelected(0) // a no longer pushed
        assertEquals(setOf("b"), model.rewriteChoices().squashHashes)
        assertTrue("tick is kept on the row for later", model.squashHashes().contains("a"))

        // Multi-row selection toggle.
        model.setSquash(listOf(0), false)
        assertEquals(setOf("b"), model.squashHashes())
        model.setSquash(listOf(0, 1), true)
        assertEquals(setOf("a", "b"), model.squashHashes())
        model.setAllSquash(false)
        assertTrue(model.squashHashes().isEmpty())
    }

    @Test
    fun refreshPreservesSquashTicksAndAuthorTextByHash() {
        val original = listOf(commit("a"), commit("b"))
        val model = CommitTableModel(original, "master", "origin")
        model.setSquash(listOf(0), true)
        model.setAuthor(0, "Edited <edited@example.com>")
        model.setTarget(listOf(0), "feature/a")

        val outcome = model.replaceCommits(
            listOf(commit("a"), commit("c")),
            model.selectedHashes(),
            model.targetByHash(),
            model.squashByHash(),
            model.authorByHash(),
        )

        assertTrue(model.getValueAt(0, CommitTableModel.COL_SQUASH) as Boolean)
        assertEquals("Edited <edited@example.com>", model.getValueAt(0, CommitTableModel.COL_AUTHOR))
        assertEquals("feature/a", model.targetByHash()["a"])
        // New commit c starts unticked with its own original author, unselected.
        val cIndex = model.rows.indexOfFirst { it.commit.hash == "c" }
        assertFalse(model.getValueAt(cIndex, CommitTableModel.COL_SQUASH) as Boolean)
        assertEquals("Test <test@example.com>", model.getValueAt(cIndex, CommitTableModel.COL_AUTHOR))
        assertFalse(model.getValueAt(cIndex, CommitTableModel.COL_CHECK) as Boolean)
        assertEquals(listOf("b"), outcome.missingSelected.map { it.hash })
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
