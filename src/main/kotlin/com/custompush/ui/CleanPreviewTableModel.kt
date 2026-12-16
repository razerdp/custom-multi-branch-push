package com.custompush.ui

import com.custompush.git.CleanGroupStatus
import com.custompush.git.PreparedCleanGroup
import javax.swing.table.AbstractTableModel

/**
 * Read-only table model of the clean branch preview.
 *
 * Kept free of IntelliJ types so it can be unit tested like the commit table
 * model. Row [tooltipAt] text feeds the table's row tooltip.
 */
class CleanPreviewTableModel(
    private val prepared: List<PreparedCleanGroup>,
) : AbstractTableModel() {

    override fun getRowCount(): Int = prepared.size

    override fun getColumnCount(): Int = COLUMN_NAMES.size

    override fun getColumnName(column: Int): String = COLUMN_NAMES[column]

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean = false

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val entry = prepared[rowIndex]
        return when (columnIndex) {
            COL_INDEX -> rowIndex + 1
            COL_BRANCH -> entry.group.branch
            COL_TIP -> shortTip(entry) ?: NO_TIP
            COL_COMMITS -> {
                val group = entry.group
                val generated = group.generatedCommitCount
                if (generated != group.commitCount) "${group.commitCount} \u2192 $generated" else group.commitCount
            }
            COL_STATUS -> statusText(entry.status)
            else -> ""
        }
    }

    fun preparedGroupAt(rowIndex: Int): PreparedCleanGroup = prepared[rowIndex]

    /** Full clean tip of a row, or null when the group was not prepared. */
    fun tipAt(rowIndex: Int): String? = prepared[rowIndex].cleanTip

    /** One tooltip for every cell of a row: status, message, paths and clean SHA. */
    fun tooltipAt(rowIndex: Int): String {
        val entry = prepared[rowIndex]
        return buildString {
            append(entry.group.branch).append(": ").append(statusText(entry.status))
            if (entry.message.isNotBlank()) append('\n').append(entry.message)
            if (entry.conflictPaths.isNotEmpty()) {
                append('\n').append("Conflicting paths: ")
                val shown = if (entry.conflictPaths.size > MAX_TOOLTIP_PATHS) {
                    entry.conflictPaths.take(MAX_TOOLTIP_PATHS).joinToString(", ") +
                        " and ${entry.conflictPaths.size - MAX_TOOLTIP_PATHS} more"
                } else {
                    entry.conflictPaths.joinToString(", ")
                }
                append(shown)
            }
            entry.cleanTip?.let { append('\n').append("Generated tip: ").append(it) }
            append('\n').append("Selected commits: ").append(entry.group.commitCount)
            append('\n').append("Generated commits: ").append(entry.group.generatedCommitCount)
            if (entry.group.squashHashes.isNotEmpty()) {
                append('\n').append("Squash-ticked commits: ").append(entry.group.squashHashes.size)
            }
            if (entry.group.authorOverrides.isNotEmpty()) {
                append('\n').append("Edited authors: ").append(entry.group.authorOverrides.size)
            }
        }
    }

    companion object {
        const val COL_INDEX = 0
        const val COL_BRANCH = 1
        const val COL_TIP = 2
        const val COL_COMMITS = 3
        const val COL_STATUS = 4

        const val NO_TIP = "-"
        private const val MAX_TOOLTIP_PATHS = 6

        private val COLUMN_NAMES = arrayOf("#", "Target branch", "Generated tip", "Commits", "Status")

        fun shortSha(hash: String): String = hash.take(12)

        fun shortTip(entry: PreparedCleanGroup): String? = entry.cleanTip?.let { shortSha(it) }

        fun statusText(status: CleanGroupStatus): String = when (status) {
            CleanGroupStatus.READY -> "Ready"
            CleanGroupStatus.CONFLICT -> "Conflict"
            CleanGroupStatus.ERROR -> "Error"
            CleanGroupStatus.CANCELLED -> "Cancelled"
        }

        fun isErrorStatus(status: CleanGroupStatus): Boolean =
            status == CleanGroupStatus.CONFLICT || status == CleanGroupStatus.ERROR
    }
}
