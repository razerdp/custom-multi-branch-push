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
 */
class BranchComboEditor(initialBranches: List<String>) : AbstractCellEditor(), TableCellEditor {

    private val combo = JComboBox<String>()
    private var allBranches: List<String> = initialBranches.distinct().sorted()
    private var updating = false
    private val editorField: JTextField

    init {
        combo.isEditable = true
        combo.maximumRowCount = 14
        combo.prototypeDisplayValue = "feature/example-branch-name"
        editorField = combo.editor.editorComponent as JTextField
        editorField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = refilter()
            override fun removeUpdate(e: DocumentEvent) = refilter()
            override fun changedUpdate(e: DocumentEvent) = refilter()
        })
        combo.addActionListener {
            if (!updating) stopCellEditing()
        }
    }

    fun setBranches(branches: List<String>) {
        allBranches = branches.distinct().sorted()
        if (combo.isPopupVisible) refilter()
    }

    override fun getTableCellEditorComponent(
        table: JTable?,
        value: Any?,
        isSelected: Boolean,
        row: Int,
        column: Int,
    ): Component {
        updating = true
        combo.model = DefaultComboBoxModel(allBranches.toTypedArray())
        val text = value?.toString() ?: ""
        combo.selectedItem = text
        combo.editor.item = text
        updating = false
        return combo
    }

    override fun getCellEditorValue(): Any = editorField.text

    private fun refilter() {
        if (updating) return
        val text = editorField.text
        val caret = editorField.caretPosition
        val filtered = BranchSuggestions.filter(allBranches, text)
        updating = true
        combo.model = DefaultComboBoxModel(filtered.toTypedArray())
        combo.editor.item = text
        editorField.caretPosition = caret.coerceIn(0, text.length)
        updating = false
        if (text.isNotEmpty() && !combo.isPopupVisible && editorField.hasFocus()) {
            SwingUtilities.invokeLater {
                if (editorField.hasFocus() && !combo.isPopupVisible) combo.showPopup()
            }
        }
    }
}
