package com.custompush.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.JComboBox
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.SwingUtilities

class BranchComboEditorTest {

    private fun onEdt(block: () -> Unit) = SwingUtilities.invokeAndWait(block)

    private fun drainEdt() = SwingUtilities.invokeAndWait { }

    private fun comboItems(combo: JComboBox<*>): List<String> =
        (0 until combo.itemCount).map { combo.getItemAt(it).toString() }

    /**
     * Regression: typing/removing text in the editable combo used to call
     * refilter synchronously from the DocumentListener. Replacing the combo
     * model there made BasicComboBoxUI call editor.setText during a document
     * notification, throwing `IllegalStateException: Attempt to mutate in
     * notification` in the IDE log (BranchComboEditor.refilter).
     */
    @Test
    fun editingTextFiltersTheModelAsynchronouslyWithoutMutatingDuringNotification() {
        val editor = BranchComboEditor(listOf("master", "formal", "feature/alignment", "feature/apple"))

        lateinit var combo: JComboBox<*>
        onEdt {
            combo = editor.getTableCellEditorComponent(JTable(), "", true, 0, 0) as JComboBox<*>
            val field = combo.editor.editorComponent as JTextField

            // Document notifications must only schedule filtering; no exception
            // may escape from setText/remove/insert on this same EDT turn.
            field.text = "feat"
            field.document.remove(field.document.length - 1, 1) // "fea"
            field.document.insertString(3, "t", null) // "feat"
            assertEquals("feat", field.text)
        }
        drainEdt()
        onEdt {
            val field = combo.editor.editorComponent as JTextField
            assertEquals("feat", field.text)
            assertEquals("feat", editor.cellEditorValue)
            val items = comboItems(combo)
            assertTrue(items.toString(), items.contains("feature/alignment"))
            assertTrue(items.toString(), items.contains("feature/apple"))
            assertFalse(items.toString(), items.contains("master"))
            assertFalse(items.toString(), items.contains("formal"))
        }
    }

    @Test
    fun pendingFilterIsSkippedAfterEditingStopsOrANewSessionStarts() {
        val editor = BranchComboEditor(listOf("master", "formal", "feature/alignment"))

        lateinit var first: JComboBox<*>
        onEdt {
            first = editor.getTableCellEditorComponent(JTable(), "master", true, 0, 0) as JComboBox<*>
            val field = first.editor.editorComponent as JTextField
            field.text = "fo" // queues a filter for this session
            editor.cancelCellEditing() // invalidates the queued runnable
        }
        drainEdt()
        onEdt {
            // The queued filter must not touch the model after cancellation.
            assertEquals(listOf("feature/alignment", "formal", "master"), comboItems(first))
            val second = editor.getTableCellEditorComponent(JTable(), "formal", true, 1, 0) as JComboBox<*>
            val field = second.editor.editorComponent as JTextField
            assertEquals("formal", field.text)
            assertEquals("formal", editor.cellEditorValue)
        }
    }
}
