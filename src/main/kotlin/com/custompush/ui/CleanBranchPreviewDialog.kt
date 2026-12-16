package com.custompush.ui

import com.custompush.core.CleanBranchPlan
import com.custompush.git.CleanBase
import com.custompush.git.CleanGroupStatus
import com.custompush.git.PreparedCleanGroup
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.JTextArea
import javax.swing.ToolTipManager
import javax.swing.table.DefaultTableCellRenderer

/**
 * Read-only preview of the prepared clean branches.
 *
 * The dialog never pushes anything: PUSH CLEAN BRANCHES only approves the
 * prepared groups, and the caller performs the pushes in the background. Only
 * groups with a clean tip ([CleanGroupStatus.READY]) can be pushed; the button
 * is disabled when no group is ready.
 */
class CleanBranchPreviewDialog(
    project: Project,
    private val plan: CleanBranchPlan,
    private val base: CleanBase,
    private val prepared: List<PreparedCleanGroup>,
    /** True for a regular push whose squash/author-edited groups were rebuilt. */
    private val rewrittenMode: Boolean = false,
    /**
     * Regular branches in the same request that push their original commits and
     * need no preparation. They can still be pushed when every generated group
     * conflicts, so the confirmation button must stay enabled for them.
     */
    private val unmodifiedBranchCount: Int = 0,
) : DialogWrapper(project) {

    private val model = CleanPreviewTableModel(prepared)
    private val table = PreviewTable(model)
    private val readyCount = prepared.count { it.status == CleanGroupStatus.READY }
    private val anyReady = readyCount > 0
    private val originalOnly = rewrittenMode && !anyReady && unmodifiedBranchCount > 0
    private val canConfirm = anyReady || originalOnly

    init {
        title = if (rewrittenMode) "Generated Commit Preview" else "Clean Branch Preview"
        setOKButtonText(
            when {
                originalOnly -> "PUSH ORIGINAL BRANCHES ONLY"
                rewrittenMode -> "PUSH GENERATED COMMITS"
                else -> "PUSH CLEAN BRANCHES"
            },
        )
        setCancelButtonText("CANCEL")
        init()
        setSize(1080, 600)
        setOKActionEnabled(canConfirm)
    }

    override fun createCenterPanel(): JComponent {
        configureTable()
        val main = JPanel(BorderLayout(0, 8))
        main.border = JBUI.Borders.empty(10)
        main.add(createHeader(), BorderLayout.NORTH)
        main.add(JBScrollPane(table), BorderLayout.CENTER)
        main.add(createMessagePanel(), BorderLayout.SOUTH)
        return main
    }

    private fun createHeader(): JComponent {
        val text = if (rewrittenMode) {
            "<html><b>Base:</b> ${escapeHtml(base.displayRef)} @ ${escapeHtml(shortCommit(base.commit))}" +
                " &nbsp;&middot;&nbsp; <b>Mode:</b> regular push with generated commits (squash / author edits)" +
                "<br>Only the listed branches use generated tips; other selected branches still push their original commits." +
                "<br>Conflict/error groups are not pushed. The local branch and its original commits stay unchanged." +
                "<br>Push options are used as selected in the dialog. Base is the local remote-tracking ref.</html>"
        } else {
            "<html><b>Base:</b> ${escapeHtml(base.displayRef)} @ ${escapeHtml(shortCommit(base.commit))}" +
                " &nbsp;&middot;&nbsp; <b>MR target:</b> ${escapeHtml(plan.baseBranch)}" +
                " &nbsp;&middot;&nbsp; <b>Squash:</b> on" +
                "<br>Only Ready groups are pushed. Conflict/error groups are kept out of the push." +
                "<br>Base is the local remote-tracking ref; fetch before pushing if the remote may have moved.</html>"
        }
        val header = JBLabel(text)
        header.border = JBUI.Borders.empty(0, 2, 4, 2)
        return header
    }

    private fun configureTable() {
        table.setShowGrid(false)
        table.rowHeight = 24
        table.fillsViewportHeight = true
        table.autoResizeMode = JTable.AUTO_RESIZE_ALL_COLUMNS
        table.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION)
        table.columnModel.getColumn(CleanPreviewTableModel.COL_INDEX).apply {
            preferredWidth = 36
            minWidth = 30
            maxWidth = 48
        }
        table.columnModel.getColumn(CleanPreviewTableModel.COL_BRANCH).preferredWidth = 360
        table.columnModel.getColumn(CleanPreviewTableModel.COL_TIP).preferredWidth = 140
        table.columnModel.getColumn(CleanPreviewTableModel.COL_COMMITS).preferredWidth = 80
        table.columnModel.getColumn(CleanPreviewTableModel.COL_STATUS).apply {
            preferredWidth = 110
            cellRenderer = StatusCellRenderer(model)
        }
    }

    private fun createMessagePanel(): JComponent {
        val status = JBLabel(statusText()).apply {
            border = JBUI.Borders.empty(0, 2)
            foreground = when {
                !canConfirm -> UIUtil.getErrorForeground()
                !anyReady || !prepared.all { it.status == CleanGroupStatus.READY } ->
                    JBColor(0xB35C00, 0xE0A040)
                else -> UIUtil.getLabelForeground()
            }
        }
        val textArea = JTextArea(buildMessageText()).apply {
            isEditable = false
            lineWrap = false
            rows = 5
            font = JBUI.Fonts.label()
            border = JBUI.Borders.empty(6)
        }
        val scroll = JBScrollPane(textArea)
        scroll.preferredSize = Dimension(100, 118)
        val panel = JPanel(BorderLayout(0, 4))
        panel.add(status, BorderLayout.NORTH)
        panel.add(scroll, BorderLayout.CENTER)
        return panel
    }

    private fun statusText(): String {
        val unit = if (rewrittenMode) "generated commit group(s)" else "clean branch(es)"
        return when {
            prepared.isEmpty() -> if (originalOnly) {
                "No generated group is ready. $unmodifiedBranchCount unchanged branch(es) will push their original commits."
            } else {
                "No groups were prepared. Nothing is pushed."
            }
            !anyReady && originalOnly ->
                "No $unit is ready; conflict/error groups are not pushed. " +
                    "$unmodifiedBranchCount unchanged branch(es) will still push their original commits."
            !anyReady -> "No $unit ready to push. Cancel and resolve the reported problems."
            readyCount == prepared.size -> "$readyCount of ${prepared.size} $unit ready. Only Ready groups are pushed."
            else -> "$readyCount of ${prepared.size} $unit ready. " +
                "Conflict/error groups are listed below and are not pushed."
        }
    }

    private fun buildMessageText(): String {
        if (prepared.isEmpty()) {
            return "No clean branch groups were prepared."
        }
        if (prepared.all { it.status == CleanGroupStatus.READY }) {
            if (rewrittenMode) {
                return "All generated commit groups are ready. Each listed branch starts from ${base.displayRef} " +
                    "and contains only its ticket's generated commits. Branches not listed here still push their " +
                    "original commits with the push options selected in the dialog."
            }
            return "All clean branches are ready. Each branch starts from ${base.displayRef} " +
                "and contains only its ticket commits. MR creation, target and squash are requested " +
                "through push options; GitLab applies them."
        }
        val failures = prepared
            .filter { it.status != CleanGroupStatus.READY }
            .joinToString("\n") { entry ->
                val message = entry.message.ifBlank { "No details reported." }
                "${entry.group.branch}: ${CleanPreviewTableModel.statusText(entry.status)} - $message"
            }
        if (rewrittenMode && unmodifiedBranchCount > 0) {
            return if (failures.isBlank()) {
                "$unmodifiedBranchCount unchanged branch(es) push their original commits with the regular push options."
            } else {
                "$failures\n$unmodifiedBranchCount unchanged branch(es) still push their original commits with the regular push options."
            }
        }
        return failures
    }

    /** Row tooltip: the status cell renderer still shows the red problem colour. */
    private class PreviewTable(model: CleanPreviewTableModel) : JBTable(model) {
        init {
            ToolTipManager.sharedInstance().registerComponent(this)
        }

        override fun getToolTipText(event: MouseEvent): String? {
            val row = rowAtPoint(event.point)
            if (row < 0) return null
            return (model as? CleanPreviewTableModel)?.tooltipAt(convertRowIndexToModel(row))
        }
    }

    private class StatusCellRenderer(
        private val model: CleanPreviewTableModel,
    ) : DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(
            table: JTable?,
            value: Any?,
            isSelected: Boolean,
            hasFocus: Boolean,
            row: Int,
            column: Int,
        ): JComponent {
            val label = super.getTableCellRendererComponent(
                table,
                value,
                isSelected,
                hasFocus,
                row,
                column,
            ) as JLabel
            if (table == null || isSelected) return label
            val modelRow = table.convertRowIndexToModel(row)
            label.foreground = if (CleanPreviewTableModel.isErrorStatus(
                    model.preparedGroupAt(modelRow).status,
                )
            ) {
                UIUtil.getErrorForeground()
            } else {
                UIUtil.getLabelForeground()
            }
            return label
        }
    }

    private companion object {
        fun shortCommit(commit: String): String = commit.take(12)

        fun escapeHtml(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
