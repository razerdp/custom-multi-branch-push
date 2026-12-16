package com.custompush.ui

import com.custompush.core.BranchSuggestions
import java.awt.Component
import javax.swing.AbstractCellEditor
import javax.swing.DefaultComboBoxModel
import javax.swing.JComboBox
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.TableCellEditor

/**
 * Editable target-branch cell editor.
 *
 * The combo contains all remote + local branches; typing filters the popup
 * (case-insensitive substring, prefix matches first), so `formal` and `hotfix`
 * are reachable among hundreds of branches. The typed text is always accepted
 * as a free-form new branch name.
 *
 * Filtering is coalesced onto a later EDT turn. Replacing the combo model
 * makes the UI reconfigure its editor (`setText`), which mutates the document;
 * doing that synchronously inside a `DocumentListener` throws
 * `IllegalStateException: Attempt to mutate in notification` in the IDE.
 */
class BranchComboEditor(initialBranches: List<String>) : AbstractCellEditor(), TableCellEditor {

    private val combo = JComboBox<String>()
    private var allBranches: List<String> = initialBranches.distinct().sorted()
    private var updating = false
    private val editorField: JTextField

    /** Identifies one cell-editing session; stale queued filtering is ignored. */
    private var editSession = 0
    private var pendingSession = -1
    private var refilterPending = false

    init {
        combo.isEditable = true
        combo.maximumRowCount = 14
        combo.prototypeDisplayValue = "feature/example-branch-name"
        editorField = combo.editor.editorComponent as JTextField
        editorField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = scheduleRefilter()
            override fun removeUpdate(e: DocumentEvent) = scheduleRefilter()
            override fun changedUpdate(e: DocumentEvent) = scheduleRefilter()
        })
        combo.addActionListener {
            if (!updating) stopCellEditing()
        }
    }

    fun setBranches(branches: List<String>) {
        allBranches = branches.distinct().sorted()
        if (combo.isPopupVisible) scheduleRefilter()
    }

    override fun getTableCellEditorComponent(
        table: JTable?,
        value: Any?,
        isSelected: Boolean,
        row: Int,
        column: Int,
    ): Component {
        editSession += 1
        pendingSession = editSession
        refilterPending = false
        updating = true
        try {
            combo.model = DefaultComboBoxModel(allBranches.toTypedArray())
            val text = value?.toString() ?: ""
            combo.selectedItem = text
            combo.editor.item = text
        } finally {
            updating = false
        }
        return combo
    }

    override fun getCellEditorValue(): Any = editorField.text

    override fun stopCellEditing(): Boolean {
        val stopped = super.stopCellEditing()
        if (stopped) invalidatePendingRefilter()
        return stopped
    }

    override fun cancelCellEditing() {
        super.cancelCellEditing()
        invalidatePendingRefilter()
    }

    private fun invalidatePendingRefilter() {
        editSession += 1
        pendingSession = editSession
        refilterPending = false
        if (combo.isPopupVisible) combo.hidePopup()
    }

    /**
     * Called from the document listener. It never touches the document or the
     * combo model synchronously; at most one runnable per editing session is
     * queued and it reads the latest text when it runs.
     */
    private fun scheduleRefilter() {
        if (updating) return
        val session = editSession
        if (refilterPending && pendingSession == session) return
        pendingSession = session
        refilterPending = true
        SwingUtilities.invokeLater { runScheduledRefilter(session) }
    }

    private fun runScheduledRefilter(session: Int) {
        if (session != editSession || !refilterPending) return
        refilterPending = false
        refilter(session)
    }

    private fun refilter(session: Int) {
        if (updating || session != editSession) return
        val text = editorField.text
        val caret = editorField.caretPosition
        val filtered = BranchSuggestions.filter(allBranches, text)
        updating = true
        try {
            combo.model = DefaultComboBoxModel(filtered.toTypedArray())
            // Replacing the model makes the combo reconfigure its editor and
            // may reset the text/caret; restore exactly what the user typed.
            combo.editor.item = text
            editorField.caretPosition = caret.coerceIn(0, text.length)
        } finally {
            updating = false
        }
        if (text.isNotEmpty() && !combo.isPopupVisible && editorField.hasFocus() && editorField.isShowing) {
            SwingUtilities.invokeLater {
                if (session == editSession && editorField.hasFocus() && !combo.isPopupVisible) {
                    combo.showPopup()
                }
            }
        }
    }
}
