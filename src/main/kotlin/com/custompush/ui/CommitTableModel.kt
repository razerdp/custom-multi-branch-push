package com.custompush.ui

import com.custompush.core.AuthorText
import com.custompush.core.BranchName
import com.custompush.core.CommitInfo
import com.custompush.core.GitAuthor
import com.custompush.core.RewriteChoices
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
 * Table model for the commit list: a push checkbox, commit metadata, an editable
 * target branch and author stored as free text (so invalid input can be shown
 * and fixed), and a per-commit Squash checkbox.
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
        var squash: Boolean = false,
        var authorRaw: String = AuthorText.format(commit.authorName, commit.authorEmail),
    ) {
        val dateText: String = formatDate(commit.timestampSeconds)
        val originalAuthor: GitAuthor = GitAuthor(commit.authorName, commit.authorEmail)
        val originalAuthorText: String = AuthorText.format(commit.authorName, commit.authorEmail)

        /** Parsed author edit, or null when the text is not `Name <email>`. */
        fun parsedAuthor(): GitAuthor? = AuthorText.parse(authorRaw)

        /** Only an actual change from the commit's original identity is an override. */
        fun authorOverride(): GitAuthor? = parsedAuthor()?.takeIf { it != originalAuthor }

        /**
         * Untouched original text never blocks a push, even for an unusual
         * historical author header; only an edited value must use the format.
         */
        fun authorProblem(): String? {
            val trimmed = authorRaw.trim()
            if (trimmed == originalAuthorText) return null
            return AuthorText.validate(trimmed)
        }
    }

    var rows: List<Row> = commits.map { commitFor(it, selected = true, target = defaultTarget) }
        private set

    /** Commit hashes whose target was changed by the user in this dialog. */
    private val manuallyEditedHashes = mutableSetOf<String>()

    /** Called after any user-visible change so the dialog can refresh its summary. */
    var onChange: (() -> Unit)? = null

    override fun getRowCount(): Int = rows.size
    override fun getColumnCount(): Int = COLUMN_NAMES.size
    override fun getColumnName(column: Int): String = COLUMN_NAMES[column]

    override fun getColumnClass(columnIndex: Int): Class<*> = when (columnIndex) {
        COL_CHECK, COL_SQUASH -> java.lang.Boolean::class.java
        else -> String::class.java
    }

    override fun isCellEditable(rowIndex: Int, columnIndex: Int): Boolean =
        columnIndex == COL_TARGET || columnIndex == COL_AUTHOR

    override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
        val row = rows[rowIndex]
        return when (columnIndex) {
            COL_CHECK -> row.selected
            COL_HASH -> row.commit.shortHash
            COL_SUBJECT -> row.commit.subject
            COL_AUTHOR -> row.authorRaw
            COL_DATE -> row.dateText
            COL_TARGET -> row.targetRaw
            COL_SQUASH -> row.squash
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
            COL_AUTHOR -> {
                row.authorRaw = value?.toString() ?: ""
            }
            COL_SQUASH -> {
                row.squash = value as? Boolean ?: false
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

    fun toggleSquash(rowIndex: Int) {
        if (rowIndex !in rows.indices) return
        setSquash(listOf(rowIndex), !rows[rowIndex].squash)
    }

    /** Per-row Squash checkbox: used by single clicks and multi-row selection. */
    fun setSquash(rowIndexes: Collection<Int>, squash: Boolean) {
        val valid = rowIndexes.filter { it in rows.indices }
        if (valid.isEmpty()) return
        for (index in valid) rows[index].squash = squash
        fireTableRowsUpdated(valid.min(), valid.max())
        onChange?.invoke()
    }

    fun setAllSquash(squash: Boolean) {
        rows.forEach { it.squash = squash }
        fireTableDataChanged()
        onChange?.invoke()
    }

    fun setAuthor(rowIndex: Int, authorText: String) {
        if (rowIndex !in rows.indices) return
        rows[rowIndex].authorRaw = authorText
        fireTableRowsUpdated(rowIndex, rowIndex)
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
    fun squashHashes(): Set<String> = rows.filter { it.squash }.map { it.commit.hash }.toSet()
    fun squashByHash(): Map<String, Boolean> = rows.associate { it.commit.hash to it.squash }
    fun authorByHash(): Map<String, String> = rows.associate { it.commit.hash to it.authorRaw }
    fun authorOverrides(): Map<String, GitAuthor> = rows.mapNotNull { row ->
        row.authorOverride()?.let { row.commit.hash to it }
    }.toMap()

    /**
     * Squash ticks and author edits that affect the current push. Unselected
     * rows keep their boxes/text for later, but never take part in the plan.
     */
    fun rewriteChoices(): RewriteChoices {
        val selected = selectedHashes()
        return RewriteChoices(
            squashHashes = squashHashes().intersect(selected),
            authorOverrides = authorOverrides().filterKeys { it in selected },
        )
    }
    fun commitAt(rowIndex: Int): CommitInfo? = rows.getOrNull(rowIndex)?.commit
    fun setDefaultTarget(target: String) {
        defaultTarget = target
    }

    /**
     * Replaces the commit list after a refresh. Existing rows keep their selected
     * flag, target, squash tick and author text by hash; commits that are new in
     * the refreshed list default to unselected (so a refresh can never silently
     * add them to a push plan) and to no squash / original author.
     * If the table was opened empty, the first successful refresh selects all.
     */
    fun replaceCommits(
        newCommits: List<CommitInfo>,
        previousSelected: Set<String>,
        previousTargets: Map<String, String>,
        previousSquash: Map<String, Boolean> = emptyMap(),
        previousAuthors: Map<String, String> = emptyMap(),
    ): RefreshOutcome {
        val wasEmpty = rows.isEmpty()
        val oldByHash = rows.associateBy { it.commit.hash }
        val newHashes = newCommits.map { it.hash }.toSet()
        val missing = (previousSelected - newHashes).mapNotNull { oldByHash[it]?.commit }
        val selectAllBecauseFirstLoad = wasEmpty && previousSelected.isEmpty()
        rows = newCommits.map { commit ->
            val selected = if (selectAllBecauseFirstLoad) true else previousSelected.contains(commit.hash)
            Row(
                commit = commit,
                selected = selected,
                targetRaw = previousTargets[commit.hash] ?: defaultTarget,
                squash = previousSquash[commit.hash] ?: false,
                authorRaw = previousAuthors[commit.hash]
                    ?: AuthorText.format(commit.authorName, commit.authorEmail),
            )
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

    /** Row index (model) to a validation message for every invalid author of a selected row. */
    fun invalidAuthors(): List<Pair<Int, String>> = selectedRowIndexes().mapNotNull { index ->
        rows[index].authorProblem()?.let { index to it }
    }

    private fun commitFor(commit: CommitInfo, selected: Boolean, target: String): Row =
        Row(commit = commit, selected = selected, targetRaw = target)

    companion object {
        const val COL_CHECK = 0
        const val COL_HASH = 1
        const val COL_SUBJECT = 2
        const val COL_AUTHOR = 3
        const val COL_DATE = 4
        const val COL_TARGET = 5
        const val COL_SQUASH = 6

        val COLUMN_NAMES = arrayOf("\u2713", "Hash", "Subject", "Author", "Date", "Target branch", "Squash")
        private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun formatDate(seconds: Long): String = runCatching {
            Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).format(DATE_FORMAT)
        }.getOrDefault("")
    }
}
