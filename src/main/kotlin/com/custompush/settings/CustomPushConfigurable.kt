package com.custompush.settings

import com.custompush.core.AutoBranchConfig
import com.custompush.core.AutoBranchIdentity
import com.custompush.core.AutoBranchNaming
import com.custompush.core.BranchTemplatePlaceholder
import com.custompush.core.BranchTemplatePlaceholders
import com.custompush.core.NoMatchBehavior
import com.intellij.icons.AllIcons
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.fields.ExtendableTextComponent
import com.intellij.ui.components.fields.ExtendableTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.AbstractCellEditor
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.event.DocumentEvent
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
        private val cleanDefaultCheck = JBCheckBox("Use Clean branches (one MR per ticket) by default").apply {
            toolTipText = "Open the push dialog with Clean branches ticked. You can still untick it for an " +
                "individual push. Clean branches need an upstream, a fetched remote base and Git 2.40+."
        }
        private val rememberOptionsCheck = JBCheckBox("Remember last used push options")
        private val warnTargetCheck = JBCheckBox(
            "Warn when the merge request target differs from the current branch upstream",
        )
        private val autoNamingCheck = JBCheckBox("Enable automatic branch naming")
        private val autoOnOpenCheck = JBCheckBox("Auto assign when the push dialog opens")
        private val groupPatternsArea = JBTextArea(5, 60)
        private val branchTemplateField = ExtendableTextField()
        private val defaultBranchField = ExtendableTextField()
        private val noMatchCombo = JComboBox(NoMatchBehavior.entries.toTypedArray())
        private val autoPreview = JBLabel("")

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
            scroll.preferredSize = Dimension(640, 120)
            scroll.maximumSize = Dimension(Int.MAX_VALUE, 120)

            groupPatternsArea.lineWrap = true
            groupPatternsArea.wrapStyleWord = true
            val patternsScroll = JBScrollPane(groupPatternsArea)
            patternsScroll.preferredSize = Dimension(640, 70)
            patternsScroll.maximumSize = Dimension(Int.MAX_VALUE, 70)
            defaultBranchField.emptyText.text = "Empty = the current upstream/default target"
            branchTemplateField.emptyText.text = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE
            installPlaceholderPicker(branchTemplateField)
            installPlaceholderPicker(defaultBranchField)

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
                .addComponent(cleanDefaultCheck)
                .addComponent(rememberOptionsCheck)
                .addComponent(warnTargetCheck)
                .addSeparator(JBUI.scale(12))
                .addComponent(JBLabel("Auto branch naming"))
                .addComponent(autoNamingCheck)
                .addComponent(autoOnOpenCheck)
                .addComponent(JBLabel("Group patterns (one regex per line; the first capture group is the group key):"))
                .addComponent(patternsScroll)
                .addComponent(JBLabel("Branch name template (click + in the field to insert a placeholder):"))
                .addComponent(branchTemplateField)
                .addComponent(JBLabel("Default branch name (same placeholders; empty keeps the current default):"))
                .addComponent(defaultBranchField)
                .addComponent(JBLabel("When no pattern matches:"))
                .addComponent(noMatchCombo)
                .addComponent(
                    JBLabel(
                        "Placeholders: {user}, {author}, {baseBranch}, {group}, {shortHash}, {date}. " +
                            "Click + in either field to insert one at the caret. " +
                            "The first matching pattern wins; invalid patterns are ignored.",
                    ),
                )
                .addComponent(autoPreview)
                .panel

            autoNamingCheck.addActionListener { updateAutoControls() }
            autoOnOpenCheck.addActionListener { updatePreview() }
            noMatchCombo.addActionListener { updatePreview() }
            groupPatternsArea.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = updatePreview()
            })
            branchTemplateField.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = updatePreview()
            })
            defaultBranchField.document.addDocumentListener(object : DocumentAdapter() {
                override fun textChanged(e: DocumentEvent) = updatePreview()
            })
        }

        fun reset(state: CustomPushSettings.State) {
            presetModel.setRows(state.presets)
            tagsCheck.isSelected = state.pushTagsByDefault
            hooksCheck.isSelected = state.runGitHooksByDefault
            continueCheck.isSelected = state.continueOnError
            cleanDefaultCheck.isSelected = state.cleanBranchesByDefault
            rememberOptionsCheck.isSelected = state.rememberLastUsedOptions
            warnTargetCheck.isSelected = !state.dontAskMrTargetMismatch
            autoNamingCheck.isSelected = state.autoBranchNamingEnabled
            autoOnOpenCheck.isSelected = state.autoAssignOnOpen
            groupPatternsArea.text = state.groupPatterns
            branchTemplateField.text = state.branchNameTemplate
            defaultBranchField.text = state.defaultBranchName
            noMatchCombo.selectedItem = NoMatchBehavior.fromName(state.noMatchBehavior)
            updateAutoControls()
        }

        fun toState(): CustomPushSettings.State {
            val saved = CustomPushSettings.getInstance().state
            return CustomPushSettings.State().also { state ->
                state.pushTagsByDefault = tagsCheck.isSelected
                state.runGitHooksByDefault = hooksCheck.isSelected
                state.continueOnError = continueCheck.isSelected
                state.cleanBranchesByDefault = cleanDefaultCheck.isSelected
                state.rememberLastUsedOptions = rememberOptionsCheck.isSelected
                state.dontAskMrTargetMismatch = !warnTargetCheck.isSelected
                state.autoBranchNamingEnabled = autoNamingCheck.isSelected
                state.autoAssignOnOpen = autoOnOpenCheck.isSelected
                state.groupPatterns = groupPatternsArea.text
                state.branchNameTemplate = branchTemplateField.text
                state.defaultBranchName = defaultBranchField.text
                state.noMatchBehavior = (noMatchCombo.selectedItem as? NoMatchBehavior ?: NoMatchBehavior.KEEP).name
                // The settings page does not edit the remembered selection; keep
                // it exactly as saved so Apply cannot erase the dialog history.
                state.lastOtherOptions = saved.lastOtherOptions
                state.lastUsedOptionsPresent = saved.lastUsedOptionsPresent
                state.lastUsedPushTags = saved.lastUsedPushTags
                state.lastUsedRunGitHooks = saved.lastUsedRunGitHooks
                state.lastUsedForceWithLease = saved.lastUsedForceWithLease
                state.lastUsedPushOptionValues = saved.lastUsedPushOptionValues.toMutableList()
                state.lastUsedOtherOptions = saved.lastUsedOtherOptions
                // Keep the migration version: applying the settings page must not
                // re-add presets the user intentionally removed.
                state.settingsVersion = saved.settingsVersion
                state.presets = presetModel.toPresets()
            }
        }

        private fun installPlaceholderPicker(field: ExtendableTextField) {
            field.toolTipText = "Type placeholders directly, or click + to insert one at the caret."
            field.addExtension(
                ExtendableTextComponent.Extension.create(
                    AllIcons.General.Add,
                    "Insert placeholder",
                    Runnable { showPlaceholderPopup(field) },
                ),
            )
        }

        private fun showPlaceholderPopup(field: ExtendableTextField) {
            if (!field.isEnabled) return
            // Capture the caret/selection before the popup takes focus.
            val selectionStart = field.selectionStart
            val selectionEnd = field.selectionEnd
            val popup = JBPopupFactory.getInstance()
                .createPopupChooserBuilder(BranchTemplatePlaceholders.ALL)
                .setTitle("Insert placeholder")
                .setRenderer(PlaceholderRenderer())
                .setMovable(false)
                .setResizable(false)
                .setCancelKeyEnabled(true)
                .setItemChosenCallback { chosen ->
                    insertPlaceholder(field, chosen, selectionStart, selectionEnd)
                }
                .createPopup()
            popup.showUnderneathOf(field)
        }

        private fun insertPlaceholder(
            field: ExtendableTextField,
            placeholder: BranchTemplatePlaceholder,
            selectionStart: Int,
            selectionEnd: Int,
        ) {
            if (!field.isEnabled) return
            val insertion = BranchTemplatePlaceholders.insert(
                text = field.text,
                selectionStart = selectionStart,
                selectionEnd = selectionEnd,
                token = placeholder.token,
            )
            field.text = insertion.text
            field.caretPosition = insertion.caret
            field.requestFocusInWindow()
        }

        private fun updateAutoControls() {
            val enabled = autoNamingCheck.isSelected
            autoOnOpenCheck.isEnabled = enabled
            groupPatternsArea.isEnabled = enabled
            branchTemplateField.isEnabled = enabled
            defaultBranchField.isEnabled = enabled
            noMatchCombo.isEnabled = enabled
            updatePreview()
        }

        private fun updatePreview() {
            val config = AutoBranchConfig(
                enabled = autoNamingCheck.isSelected,
                patternsText = groupPatternsArea.text,
                branchTemplate = branchTemplateField.text,
                defaultBranchName = defaultBranchField.text,
                noMatchBehavior = noMatchCombo.selectedItem as? NoMatchBehavior ?: NoMatchBehavior.KEEP,
            )
            val preview = AutoBranchNaming.preview(
                config = config,
                identity = AutoBranchIdentity("demo_user", "demo@example.com"),
            )
            val invalid = AutoBranchNaming.compilePatterns(config.patternsText).invalidLines
            val suffix = if (invalid.isEmpty()) {
                ""
            } else {
                "<br><font color='#B35C00'>Ignored invalid pattern(s): " +
                    invalid.joinToString("; ") { escapeHtml(it) } + "</font>"
            }
            autoPreview.text = "<html>Preview: <b>${escapeHtml(preview)}</b>$suffix</html>"
        }

        private fun escapeHtml(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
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

    /** Native-looking list row: placeholder token, explanation and an example. */
    private class PlaceholderRenderer : ColoredListCellRenderer<BranchTemplatePlaceholder>() {
        override fun customizeCellRenderer(
            list: JList<out BranchTemplatePlaceholder>,
            value: BranchTemplatePlaceholder,
            index: Int,
            selected: Boolean,
            hasFocus: Boolean,
        ) {
            append(value.token, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
            append("  -  ${value.description}", SimpleTextAttributes.REGULAR_ATTRIBUTES)
            append("  e.g. ${value.example}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            toolTipText = "${value.token}: ${value.description} (e.g. ${value.example})"
        }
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
