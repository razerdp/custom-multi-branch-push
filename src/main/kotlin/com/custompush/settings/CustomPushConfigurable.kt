package com.custompush.settings

import com.intellij.openapi.options.Configurable
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.AbstractCellEditor
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.table.AbstractTableModel
import javax.swing.table.TableCellEditor

/**
 * Settings > Tools > Custom Push.
 *
 * The panel edits a copy of the state; [apply] replaces the service state with a
 * deep copy, so canceling the settings dialog cannot mutate saved settings.
 */
class CustomPushConfigurable : Configurable {
    private var panel: SettingsPanel? = null

    override fun getDisplayName(): String = "Custom Push"

    override fun createComponent(): JComponent {
        val newPanel = SettingsPanel()
        panel = newPanel
        newPanel.reset(CustomPushSettings.getInstance().state)
        return newPanel.component
    }

    override fun isModified(): Boolean = panel?.let {
        val saved = CustomPushSettings.getInstance().state
        !CustomPushSettings.statesEqual(it.toState(), saved)
    } ?: false

    override fun apply() {
        panel?.let { CustomPushSettings.getInstance().loadState(it.toState()) }
    }

    override fun reset() {
        panel?.reset(CustomPushSettings.getInstance().state)
    }

    override fun disposeUIResources() {
        panel = null
    }

    private class SettingsPanel {
        private val presetModel = PresetTableModel()
        private val table = JBTable(presetModel)
        private val tagsCheck = JBCheckBox("Push tags by default")
        private val hooksCheck = JBCheckBox("Run Git hooks by default")
        private val continueCheck = JBCheckBox("Continue pushing remaining branches after a failure")

        val component: JComponent

        init {
            table.rowHeight = 24
            table.setShowGrid(false)
            table.fillsViewportHeight = true
            table.columnModel.getColumn(0).preferredWidth = 70
            table.columnModel.getColumn(1).preferredWidth = 220
            table.columnModel.getColumn(2).preferredWidth = 340
            table.columnModel.getColumn(0).cellEditor = BooleanCellEditor()

            val scroll = JBScrollPane(table)
            scroll.preferredSize = Dimension(640, 180)

            val buttons = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
                add(JButton("Add").apply {
                    addActionListener {
                        presetModel.addRow()
                        val row = presetModel.rowCount - 1
                        table.setRowSelectionInterval(row, row)
                        table.editCellAt(row, 2)
                    }
                })
                add(JButton("Remove").apply {
                    addActionListener {
                        val row = table.selectedRow
                        if (row >= 0) presetModel.removeRow(row)
                    }
                })
                add(JButton("Restore Defaults").apply {
                    addActionListener {
                        presetModel.setRows(CustomPushSettings.defaultPresets())
                    }
                })
            }

            component = FormBuilder.createFormBuilder()
                .addComponent(JBLabel("Push option presets (the Option column accepts a bare value or '-o value'):"))
                .addComponent(scroll)
                .addComponent(buttons)
                .addSeparator(JBUI.scale(8))
                .addComponent(tagsCheck)
                .addComponent(hooksCheck)
                .addComponent(continueCheck)
                .panel
        }

        fun reset(state: CustomPushSettings.State) {
            presetModel.setRows(state.presets)
            tagsCheck.isSelected = state.pushTagsByDefault
            hooksCheck.isSelected = state.runGitHooksByDefault
            continueCheck.isSelected = state.continueOnError
        }

        fun toState(): CustomPushSettings.State = CustomPushSettings.State().also { state ->
            state.pushTagsByDefault = tagsCheck.isSelected
            state.runGitHooksByDefault = hooksCheck.isSelected
            state.continueOnError = continueCheck.isSelected
            state.lastOtherOptions = CustomPushSettings.getInstance().state.lastOtherOptions
            // Keep the migration version: applying the settings page must not
            // re-add presets the user intentionally removed.
            state.settingsVersion = CustomPushSettings.getInstance().state.settingsVersion
            state.presets = presetModel.toPresets()
        }
    }

    private class PresetTableModel : AbstractTableModel() {
        private val columns = arrayOf("Enabled", "Name", "Option")
        private val rows = mutableListOf<CustomPushSettings.PushOptionPreset>()

        override fun getRowCount(): Int = rows.size
        override fun getColumnCount(): Int = columns.size
        override fun getColumnName(column: Int): String = columns[column]

        override fun getColumnClass(columnIndex: Int): Class<*> =
            if (columnIndex == 0) java.lang.Boolean::class.java else String::class.java

        override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = true

        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any = when (columnIndex) {
            0 -> rows[rowIndex].enabled
            1 -> rows[rowIndex].name
            else -> rows[rowIndex].option
        }

        override fun setValueAt(value: Any?, rowIndex: Int, columnIndex: Int) {
            val row = rows[rowIndex]
            when (columnIndex) {
                0 -> row.enabled = value as? Boolean ?: false
                1 -> row.name = value?.toString() ?: ""
                2 -> row.option = CustomPushSettings.normalizeOption(value?.toString() ?: "")
            }
            fireTableRowsUpdated(rowIndex, rowIndex)
        }

        fun setRows(source: List<CustomPushSettings.PushOptionPreset>) {
            rows.clear()
            rows.addAll(source.map {
                CustomPushSettings.PushOptionPreset(it.name, it.option, it.enabled)
            })
            fireTableDataChanged()
        }

        fun addRow() {
            rows.add(CustomPushSettings.PushOptionPreset("New option", "", false))
            fireTableRowsInserted(rows.size - 1, rows.size - 1)
        }

        fun removeRow(index: Int) {
            if (index !in rows.indices) return
            rows.removeAt(index)
            fireTableRowsDeleted(index, index)
        }

        fun toPresets(): MutableList<CustomPushSettings.PushOptionPreset> =
            rows.map {
                CustomPushSettings.PushOptionPreset(
                    name = it.name,
                    option = CustomPushSettings.normalizeOption(it.option),
                    enabled = it.enabled,
                )
            }.toMutableList()
    }

    /** A one-click checkbox editor for the Enabled column. */
    private class BooleanCellEditor : AbstractCellEditor(), TableCellEditor {
        private val checkBox = JBCheckBox()
        private var current = false

        init {
            checkBox.addActionListener {
                current = checkBox.isSelected
                fireEditingStopped()
            }
        }

        override fun getTableCellEditorComponent(
            table: JTable?,
            value: Any?,
            isSelected: Boolean,
            row: Int,
            column: Int,
        ): Component {
            current = value as? Boolean ?: false
            checkBox.isSelected = current
            return checkBox
        }

        override fun getCellEditorValue(): Any = current
    }
}
