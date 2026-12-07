package com.custompush.ui

import com.custompush.core.BranchName
import com.custompush.core.CommitInfo
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.table.AbstractTableModel

/** What changed when a refreshed snapshot was merged into the table. */
data class RefreshOutcome(
    val missingSelected: List<CommitInfo>,
    val newCommits: Int,
)

/**
 * Table model for the commit list: a checkbox, commit metadata and an editable
 * target branch stored as free text (so invalid input can be shown and fixed).
 */
class CommitTableModel(
    commits: List<CommitInfo>,
    defaultTarget: String,
    private val remoteName: String,
) : AbstractTableModel() {

    private var defaultTarget: String = defaultTarget

    class Row(
        val commit: CommitInfo,
        var selected: Boolean,
        var targetRaw: String,
    ) {
        val dateText: String = formatDate(commit.timestampSeconds)
    }

    var rows: List<Row> = commits.map { Row(it, selected = true, targetRaw = defaultTarget) }
        private set

    /** Commit hashes whose target was changed by the user in this dialog. */
    private val manuallyEditedHashes = mutableSetOf<String>()

    /** Called after any user-visible change so the dialog can refresh its summary. */
    var onChange: (() -> Unit)? = null

    override fun getRowCount(): Int = rows.size
    override fun getColumnCount(): Int = COLUMN_NAMES.size
    override fun getColumnName(column: Int): String = COLUMN_NAMES[column]

    override fun getColumnClass(columnIndex: Int): Class<*> =
        if (columnIndex == COL_CHECK) java.lang.Boolean::class.java else String::class.java

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean =
        columnIndex == COL_TARGET

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val row = rows[rowIndex]
        return when (columnIndex) {
            COL_CHECK -> row.selected
            COL_HASH -> row.commit.shortHash
            COL_SUBJECT -> row.commit.subject
            COL_AUTHOR -> row.commit.authorName
            COL_DATE -> row.dateText
            COL_TARGET -> row.targetRaw
            else -> ""
        }
    }

    override fun setValueAt(value: Any?, rowIndex: Int, columnIndex: Int) {
        val row = rows[rowIndex]
        when (columnIndex) {
            COL_CHECK -> row.selected = value as? Boolean ?: false
            COL_TARGET -> {
                row.targetRaw = value?.toString() ?: ""
                manuallyEditedHashes += row.commit.hash
            }
        }
        fireTableRowsUpdated(rowIndex, rowIndex)
        onChange?.invoke()
    }

    fun toggleSelected(rowIndex: Int) {
        if (rowIndex !in rows.indices) return
        rows[rowIndex].selected = !rows[rowIndex].selected
        fireTableRowsUpdated(rowIndex, rowIndex)
        onChange?.invoke()
    }

    fun setAllSelected(selected: Boolean) {
        rows.forEach { it.selected = selected }
        fireTableDataChanged()
        onChange?.invoke()
    }

    fun setTarget(rowIndexes: Collection<Int>, target: String, manual: Boolean = true) {
        val valid = rowIndexes.filter { it in rows.indices }
        if (valid.isEmpty()) return
        for (index in valid) {
            rows[index].targetRaw = target
            if (manual) manuallyEditedHashes += rows[index].commit.hash
        }
        fireTableRowsUpdated(valid.min(), valid.max())
        onChange?.invoke()
    }

    /**
     * Applies auto-generated targets without overwriting a row the user edited
     * in this dialog. Rows absent from [targets] keep their current target.
     */
    fun applyAutoTargets(targets: Map<String, String>) {
        val changed = mutableListOf<Int>()
        rows.forEachIndexed { index, row ->
            if (row.commit.hash in manuallyEditedHashes) return@forEachIndexed
            val target = targets[row.commit.hash] ?: return@forEachIndexed
            if (row.targetRaw != target) {
                row.targetRaw = target
                changed += index
            }
        }
        if (changed.isNotEmpty()) {
            fireTableRowsUpdated(changed.min(), changed.max())
            onChange?.invoke()
        }
    }

    fun manuallyEditedHashes(): Set<String> = manuallyEditedHashes.toSet()

    fun selectedRowIndexes(): List<Int> = rows.indices.filter { rows[it].selected }
    fun selectedHashes(): Set<String> = selectedRowIndexes().map { rows[it].commit.hash }.toSet()
    fun targetByHash(): Map<String, String> = rows.associate { it.commit.hash to it.targetRaw }
    fun commitAt(rowIndex: Int): CommitInfo? = rows.getOrNull(rowIndex)?.commit
    fun setDefaultTarget(target: String) {
        defaultTarget = target
    }

    /**
     * Replaces the commit list after a refresh. Existing rows keep their selected
     * flag and target by hash; commits that are new in the refreshed list default
     * to unselected (so a refresh can never silently add them to a push plan).
     * If the table was opened empty, the first successful refresh selects all.
     */
    fun replaceCommits(
        newCommits: List<CommitInfo>,
        previousSelected: Set<String>,
        previousTargets: Map<String, String>,
    ): RefreshOutcome {
        val wasEmpty = rows.isEmpty()
        val oldByHash = rows.associateBy { it.commit.hash }
        val newHashes = newCommits.map { it.hash }.toSet()
        val missing = (previousSelected - newHashes).mapNotNull { oldByHash[it]?.commit }
        val selectAllBecauseFirstLoad = wasEmpty && previousSelected.isEmpty()
        rows = newCommits.map { commit ->
            val selected = if (selectAllBecauseFirstLoad) true else previousSelected.contains(commit.hash)
            Row(commit, selected, previousTargets[commit.hash] ?: defaultTarget)
        }
        manuallyEditedHashes.retainAll(newHashes)
        fireTableDataChanged()
        onChange?.invoke()
        return RefreshOutcome(missing, newCommits.size)
    }

    /** Row index (model) to a validation message for every invalid target of a selected row. */
    fun invalidRows(): List<Pair<Int, String>> = selectedRowIndexes().mapNotNull { index ->
        val normalized = BranchName.normalize(rows[index].targetRaw, remoteName)
        val problem = BranchName.validate(normalized)
        if (problem == null) null else index to problem
    }

    private companion object {
        const val COL_CHECK = 0
        const val COL_HASH = 1
        const val COL_SUBJECT = 2
        const val COL_AUTHOR = 3
        const val COL_DATE = 4
        const val COL_TARGET = 5

        val COLUMN_NAMES = arrayOf("\u2713", "Hash", "Subject", "Author", "Date", "Target branch")
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun formatDate(seconds: Long): String = runCatching {
            Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).format(DATE_FORMAT)
        }.getOrDefault("")
    }
}
