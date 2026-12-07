package com.custompush.ui

import com.custompush.core.AutoBranchConfig
import com.custompush.core.AutoBranchNaming
import com.custompush.core.BackgroundHeadCheck
import com.custompush.core.BranchName
import com.custompush.core.NoMatchBehavior
import com.custompush.core.PushOptions
import com.custompush.core.PushPlan
import com.custompush.core.PushPlanBuilder
import com.custompush.core.StackedPlanBuilder
import com.custompush.core.StackedPushPlan
import com.custompush.git.GitGateway
import com.custompush.git.LiveHeadState
import com.custompush.git.GitSnapshot
import com.custompush.settings.CustomPushSettings
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.ui.DocumentAdapter
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import git4idea.repo.GitRepository
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.GridLayout
import java.awt.Insets
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import java.util.concurrent.Executor
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent
import javax.swing.table.DefaultTableCellRenderer

/** Everything needed to start the background push after the dialog closes. */
data class PushRequest(
    val plan: PushPlan,
    val options: PushOptions,
    val stackedPlan: StackedPushPlan? = null,
)

/**
 * Native-style "Push Commits" dialog.
 *
 * The dialog never performs network work itself: it validates the selection,
 * checks that HEAD did not move, asks for confirmation when Git's ancestor rule
 * will send extra commits, stores the last used free-form options and closes.
 * The caller then runs the plan in a background task.
 */
class CustomPushDialog(
    private val project: Project,
    private val repository: GitRepository,
    initialSnapshot: GitSnapshot,
    private val settings: CustomPushSettings,
    private val gateway: GitGateway,
) : DialogWrapper(project) {

    private var snapshot: GitSnapshot = initialSnapshot
    private val branchEditor = BranchComboEditor(initialSnapshot.knownTargetBranches)
    private val tableModel = CommitTableModel(
        initialSnapshot.commits,
        initialSnapshot.defaultTargetBranch,
        initialSnapshot.defaultRemote,
    )
    private val table = JBTable(tableModel)
    private val changeTreePanel by lazy { CommitChangeTreePanel(project, repository, gateway) }
    private val summaryLabel = JBLabel("")
    private val statusLabel = JBLabel("")
    private lateinit var headerLabel: JBLabel
    private val refreshButton = JButton("Refresh").apply {
        isFocusable = false
        addActionListener { refreshSnapshot() }
    }
    private var refreshing = false
    private var headCheckInProgress = false
    private val headCheck = BackgroundHeadCheck<LiveHeadState>(
        executor = Executor { runnable -> ApplicationManager.getApplication().executeOnPooledThread(runnable) },
        uiDispatch = { runnable -> ApplicationManager.getApplication().invokeLater(runnable, ModalityState.any()) },
        readHead = { gateway.readHeadState(repository) },
    )
    private val tagsCheck = JBCheckBox("Push tags").apply {
        isSelected = settings.state.pushTagsByDefault
    }
    private val hooksCheck = JBCheckBox("Run Git hooks").apply {
        isSelected = settings.state.runGitHooksByDefault
    }
    private val forceCheck = JBCheckBox("Force with lease")
    private val stackedCheck = JBCheckBox("Stacked MRs").apply {
        toolTipText = "Chain MR targets: oldest -> base branch, then each new group -> previous group branch"
        addActionListener { updateSummary() }
    }
    private val otherOptionsField = JBTextField(settings.state.lastOtherOptions)
    private val presetChecks: List<Pair<String, JBCheckBox>> = settings.state.presets.mapNotNull { preset ->
        val value = CustomPushSettings.normalizeOption(preset.option)
        if (value.isEmpty()) {
            null
        } else {
            value to JBCheckBox("-o $value").apply {
                isSelected = preset.enabled
                toolTipText = preset.name
            }
        }
    }

    var pushRequest: PushRequest? = null
        private set

    init {
        title = "Push Commits to ${snapshot.repositoryName}"
        init()
        setOKButtonText("PUSH")
        setCancelButtonText("CANCEL")
        setOKActionEnabled(snapshot.commits.isNotEmpty())
        setSize(1200, 720)
        tableModel.onChange = { updateSummary() }
        presetChecks.forEach { (_, check) -> check.addActionListener { updateSummary() } }
        otherOptionsField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = updateSummary()
        })
        updateHeader()
        updateSummary()
        if (snapshot.commits.isNotEmpty()) {
            table.setRowSelectionInterval(0, 0)
            if (settings.state.autoBranchNamingEnabled && settings.state.autoAssignOnOpen) {
                autoAssignTargets()
            }
        } else {
            changeTreePanel.setCommit(null)
        }
    }

    override fun createCenterPanel(): JComponent {
        configureTable()
        val main = JPanel(BorderLayout())
        main.add(createHeader(), BorderLayout.NORTH)
        main.add(createBody(), BorderLayout.CENTER)
        main.add(createOptionsPanel(), BorderLayout.SOUTH)
        return main
    }

    override fun doOKAction() {
        if (headCheckInProgress) return
        if (refreshing) {
            setStatus("Please wait for the commit list refresh to finish.", warning = false)
            return
        }
        if (table.isEditing) {
            table.cellEditor?.stopCellEditing()
        }

        val selected = tableModel.selectedRowIndexes()
        if (selected.isEmpty()) {
            showError("Select at least one commit to push.")
            return
        }
        val invalid = tableModel.invalidRows().filter { it.first in selected }
        if (invalid.isNotEmpty()) {
            val details = invalid.take(6).joinToString("\n") { (index, problem) ->
                "${tableModel.rows[index].commit.shortHash}: $problem"
            }
            showError("Fix the target branch names first:\n$details")
            return
        }

        val plan = PushPlanBuilder.build(
            snapshot.commits,
            tableModel.selectedHashes(),
            tableModel.targetByHash(),
            snapshot.defaultRemote,
            snapshot.defaultTargetBranch,
        )
        if (!plan.isPushable) {
            showError(plan.errors.joinToString("\n").ifBlank { "Select at least one commit to push." })
            return
        }

        val options = buildOptions(showError = true) ?: return
        val stackedPlan = if (stackedCheck.isSelected) {
            StackedPlanBuilder.build(plan, snapshot.commits, snapshot.defaultTargetBranch)
        } else {
            null
        }

        if (stackedPlan != null) {
            if (stackedPlan.warnings.isNotEmpty()) {
                val message = buildString {
                    append("Stacked MRs chain the merge request targets: the oldest group targets the base branch, ")
                    append("then each group targets the previous group's branch.\n\n")
                    append("Git still pushes every ancestor with each branch; only the chained MR targets ")
                    append("isolate what each merge request shows.\n\n")
                    stackedPlan.warnings.forEach { append("- ").append(it).append('\n') }
                    append("\nContinue with the push?")
                }
                val answer = Messages.showYesNoDialog(
                    project,
                    message,
                    "Stacked MR Warning",
                    Messages.getWarningIcon(),
                )
                if (answer != Messages.YES) return
            }
        } else if (plan.warnings.isNotEmpty()) {
            val message = buildString {
                append("Git cannot push only a subset of a branch's history: pushing a commit also sends all of its ancestors.\n\n")
                plan.warnings.forEach { append("- ").append(it).append('\n') }
                append("\nThe affected branches will contain those extra commits. ")
                append("To isolate arbitrary interleaved commits, use a rebase/cherry-pick workflow, ")
                append("or enable Stacked MRs to chain each merge request target to the previous branch.\n\n")
                append("Continue with the push?")
            }
            val answer = Messages.showYesNoDialog(
                project,
                message,
                "Git Ancestor Warning",
                Messages.getWarningIcon(),
            )
            if (answer != Messages.YES) return
        }

        startHeadCheck(plan, options, stackedPlan)
    }

    private fun buildOptions(showError: Boolean): PushOptions? = try {
        PushOptions.fromUi(
            pushTags = tagsCheck.isSelected,
            runHooks = hooksCheck.isSelected,
            forceWithLease = forceCheck.isSelected,
            pushOptionValues = presetChecks.filter { it.second.isSelected }.map { it.first },
            otherOptionsText = otherOptionsField.text,
        )
    } catch (ex: IllegalArgumentException) {
        if (showError) showError(ex.message ?: "Invalid push options.")
        null
    }

    private fun startHeadCheck(plan: PushPlan, options: PushOptions, stackedPlan: StackedPushPlan?) {
        headCheckInProgress = true
        refreshButton.isEnabled = false
        setOKActionEnabled(false)
        setStatus("Checking HEAD...", warning = false)
        val expected = LiveHeadState(snapshot.currentBranch, snapshot.headOid)
        headCheck.start { live ->
            if (isDisposed) return@start
            headCheckInProgress = false
            if (live == null) {
                refreshButton.isEnabled = true
                setStatus("Cannot read HEAD for the current branch.", warning = true)
                setOKActionEnabled(tableModel.rows.isNotEmpty())
                showError("Cannot read HEAD for the current branch. Check the Git repository and try again.")
                return@start
            }
            if (live.branch != expected.branch || live.oid != expected.oid) {
                refreshSnapshot(fromPush = true)
                return@start
            }
            if (refreshing) {
                setStatus("Please wait for the commit list refresh to finish.", warning = false)
                return@start
            }

            // The user can still edit the dialog while Git checks HEAD. Never
            // push a request that differs from the one the user confirmed.
            val currentPlan = PushPlanBuilder.build(
                snapshot.commits,
                tableModel.selectedHashes(),
                tableModel.targetByHash(),
                snapshot.defaultRemote,
                snapshot.defaultTargetBranch,
            )
            val currentOptions = buildOptions(showError = false)
            val currentStacked = if (stackedCheck.isSelected) {
                StackedPlanBuilder.build(currentPlan, snapshot.commits, snapshot.defaultTargetBranch)
            } else {
                null
            }
            if (currentPlan != plan || currentOptions != options || currentStacked != stackedPlan) {
                refreshButton.isEnabled = true
                setOKActionEnabled(tableModel.rows.isNotEmpty())
                setStatus("The dialog changed while HEAD was being checked. Review the list and press PUSH again.", warning = true)
                return@start
            }

            setStatus("", warning = false)
            setOKActionEnabled(tableModel.rows.isNotEmpty())
            pushRequest = PushRequest(plan, options, stackedPlan)
            super.doOKAction()
        }
    }

    private fun configureTable() {
        table.setShowGrid(false)
        table.rowHeight = 24
        table.fillsViewportHeight = true
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION)
        table.autoResizeMode = JTable.AUTO_RESIZE_ALL_COLUMNS
        updateEmptyText()
        table.columnModel.getColumn(1).preferredWidth = 70
        table.columnModel.getColumn(2).preferredWidth = 230
        table.columnModel.getColumn(3).preferredWidth = 95
        table.columnModel.getColumn(4).preferredWidth = 115
        table.columnModel.getColumn(5).apply {
            preferredWidth = 235
            minWidth = 180
        }
        table.columnModel.getColumn(0).apply {
            preferredWidth = 28
            minWidth = 28
            maxWidth = 28
        }

        branchEditor.setBranches(snapshot.knownTargetBranches)
        table.columnModel.getColumn(5).cellEditor = branchEditor
        table.columnModel.getColumn(5).cellRenderer = TargetCellRenderer()

        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                val viewRow = table.rowAtPoint(event.point)
                val viewColumn = table.columnAtPoint(event.point)
                if (viewRow < 0 || viewColumn < 0) return
                val modelColumn = table.convertColumnIndexToModel(viewColumn)
                val modelRow = table.convertRowIndexToModel(viewRow)
                when (modelColumn) {
                    0 -> {
                        tableModel.toggleSelected(modelRow)
                        if (!table.isRowSelected(viewRow)) {
                            table.addRowSelectionInterval(viewRow, viewRow)
                        }
                    }
                    5 -> if (!table.isEditing) table.editCellAt(viewRow, viewColumn)
                }
            }
        })

        table.selectionModel.addListSelectionListener { event ->
            if (!event.valueIsAdjusting) onCommitSelected()
        }
    }

    private fun createHeader(): JComponent {
        headerLabel = JBLabel("")
        headerLabel.border = JBUI.Borders.empty(8, 10)
        val right = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0))
        refreshButton.toolTipText = "Reload the unpushed commits and their changes"
        right.add(refreshButton)
        val panel = JPanel(BorderLayout())
        panel.add(headerLabel, BorderLayout.WEST)
        panel.add(right, BorderLayout.EAST)
        panel.border = JBUI.Borders.customLine(JBColor.border(), 0, 0, 1, 0)
        return panel
    }

    private fun updateHeader() {
        if (!::headerLabel.isInitialized) return
        val upstream = snapshot.upstreamLocalName
            ?: "${snapshot.defaultRemote}/${snapshot.defaultTargetBranch}"
        headerLabel.text = "<html><b>${escapeHtml(snapshot.currentBranch)}</b> &rarr; ${escapeHtml(upstream)}" +
            " &nbsp;&nbsp; ${snapshot.commits.size} unpushed commit(s)</html>"
    }

    private fun updateEmptyText() {
        table.emptyText.setText(
            if (tableModel.rows.isEmpty()) "No unpushed commits on ${snapshot.currentBranch}" else ""
        )
    }

    private fun createBody(): JComponent {
        val splitter = JBSplitter(false, 0.62f)
        splitter.firstComponent = createTablePanel()
        splitter.secondComponent = changeTreePanel.component
        return splitter
    }

    private fun createTablePanel(): JComponent {
        val toolbar = JPanel(FlowLayout(FlowLayout.LEFT, 4, 3))
        toolbar.add(toolButton("Select all") { tableModel.setAllSelected(true) })
        toolbar.add(toolButton("Select none") { tableModel.setAllSelected(false) })
        toolbar.add(toolButton("Set target for selected...") { setTargetForSelected() })
        toolbar.add(toolButton("Use default target") { useDefaultTargetForSelected() })
        toolbar.add(toolButton("Auto assign") { autoAssignTargets() }.apply {
            isEnabled = settings.state.autoBranchNamingEnabled
            toolTipText = "Group commits by the configured patterns and fill target branches"
        })

        val panel = JPanel(BorderLayout())
        panel.add(toolbar, BorderLayout.NORTH)
        panel.add(JBScrollPane(table), BorderLayout.CENTER)
        return panel
    }

    private fun createOptionsPanel(): JComponent {
        val root = JPanel(GridBagLayout())
        root.border = JBUI.Borders.empty(10, 10, 6, 10)

        val flags = JPanel(FlowLayout(FlowLayout.LEFT, 12, 0))
        flags.add(tagsCheck)
        flags.add(hooksCheck)
        flags.add(forceCheck)
        flags.add(stackedCheck)

        val presetGrid = JPanel(GridLayout(0, 3, 12, 4))
        presetChecks.forEach { presetGrid.add(it.second) }

        val gbc = GridBagConstraints()
        gbc.gridx = 0
        gbc.gridy = 0
        gbc.gridwidth = 2
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.anchor = GridBagConstraints.NORTHWEST
        gbc.insets = Insets(0, 0, 6, 0)
        root.add(flags, gbc)

        // The label is anchored to the top of the checkbox grid, not centered
        // vertically across its three rows (the old BorderLayout.WEST bug).
        gbc.gridy = 1
        gbc.gridwidth = 1
        gbc.weightx = 0.0
        gbc.fill = GridBagConstraints.NONE
        gbc.anchor = GridBagConstraints.NORTHWEST
        gbc.insets = Insets(3, 0, 0, 12)
        root.add(JBLabel("Push options:"), gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.insets = Insets(0, 0, 0, 0)
        root.add(presetGrid, gbc)

        gbc.gridx = 0
        gbc.gridy = 2
        gbc.weightx = 0.0
        gbc.fill = GridBagConstraints.NONE
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(7, 0, 0, 12)
        root.add(JBLabel("Other options:"), gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.insets = Insets(7, 0, 0, 0)
        root.add(otherOptionsField, gbc)

        gbc.gridx = 0
        gbc.gridy = 3
        gbc.gridwidth = 2
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(6, 0, 0, 0)
        root.add(statusLabel, gbc)

        gbc.gridy = 4
        gbc.insets = Insets(3, 0, 0, 0)
        root.add(summaryLabel, gbc)
        return root
    }

    private fun setStatus(message: String, warning: Boolean) {
        statusLabel.text = message
        statusLabel.foreground = if (warning) JBColor(0xB35C00, 0xE0A040) else UIUtil.getLabelForeground()
        statusLabel.toolTipText = message.ifBlank { null }
    }

    private fun toolButton(text: String, action: () -> Unit): JButton =
        JButton(text).apply {
            isFocusable = false
            addActionListener { action() }
        }

    private fun autoAssignTargets() {
        if (!settings.state.autoBranchNamingEnabled) return
        val config = autoBranchConfig()
        val result = AutoBranchNaming.assign(
            commits = snapshot.commits,
            identity = snapshot.identity,
            baseBranch = snapshot.currentBranch,
            fallbackTargetBranch = snapshot.defaultTargetBranch,
            config = config,
        )
        tableModel.applyAutoTargets(result.targetsByHash)
        val skippedManual = tableModel.manuallyEditedHashes().count { it in result.targetsByHash }
        val summary = buildString {
            append("Auto assign: ").append(result.matchedGroups.size).append(" group(s)")
            if (result.invalidPatterns.isNotEmpty()) {
                append(", ignored ").append(result.invalidPatterns.size).append(" invalid pattern(s)")
            }
            if (result.unmatchedCommitCount > 0) {
                append(", ").append(result.unmatchedCommitCount).append(" unmatched")
            }
            if (skippedManual > 0) {
                append(", kept ").append(skippedManual).append(" manual target(s)")
            }
        }
        setStatus(summary, warning = result.invalidPatterns.isNotEmpty() || skippedManual > 0)
    }

    private fun setTargetForSelected() {
        val selectedRows = selectedModelRows()
        if (selectedRows.isEmpty()) {
            Messages.showInfoMessage(project, "Select one or more commit rows first.", "Custom Push")
            return
        }
        val initial = tableModel.rows[selectedRows.first()].targetRaw
        val target = Messages.showInputDialog(
            project,
            "Target remote branch for ${selectedRows.size} selected commit(s):",
            "Set Target Branch",
            Messages.getQuestionIcon(),
            initial,
            null,
        )
        if (target != null) tableModel.setTarget(selectedRows, target)
    }

    private fun useDefaultTargetForSelected() {
        val selectedRows = selectedModelRows()
        if (selectedRows.isEmpty()) {
            Messages.showInfoMessage(project, "Select one or more commit rows first.", "Custom Push")
            return
        }
        val representative = tableModel.commitAt(selectedRows.first()) ?: return
        val branch = AutoBranchNaming.defaultBranchFor(
            config = autoBranchConfig(),
            identity = snapshot.identity,
            baseBranch = snapshot.currentBranch,
            fallbackTargetBranch = snapshot.defaultTargetBranch,
            commit = representative,
        )
        tableModel.setTarget(selectedRows, branch)
    }

    private fun autoBranchConfig(): AutoBranchConfig = AutoBranchConfig(
        enabled = true,
        patternsText = settings.state.groupPatterns,
        branchTemplate = settings.state.branchNameTemplate,
        defaultBranchName = settings.state.defaultBranchName,
        noMatchBehavior = NoMatchBehavior.fromName(settings.state.noMatchBehavior),
    )

    private fun selectedModelRows(): List<Int> =
        table.selectedRows.map { table.convertRowIndexToModel(it) }

    private fun onCommitSelected() {
        // When several rows are selected, the right panel follows the lead
        // (focused) row rather than an arbitrary selected row.
        val viewRow = table.selectionModel.leadSelectionIndex
        val commit = if (viewRow >= 0) tableModel.commitAt(table.convertRowIndexToModel(viewRow)) else null
        changeTreePanel.setCommit(commit)
    }

    /**
     * Reloads HEAD, the unpushed commit list, remote/local branches and the diff
     * without closing the dialog. Selections/targets are restored by commit hash.
     * When called because HEAD moved during PUSH, the user must review the new
     * list and press PUSH again; nothing outdated is pushed.
     */
    private fun refreshSnapshot(fromPush: Boolean = false) {
        if (refreshing) return
        refreshing = true
        val previousSelected = tableModel.selectedHashes()
        val previousTargets = tableModel.targetByHash()
        val selectedViewRow = table.selectionModel.leadSelectionIndex
        val previousCurrentHash = if (selectedViewRow >= 0) {
            tableModel.commitAt(table.convertRowIndexToModel(selectedViewRow))?.hash
        } else {
            null
        }
        refreshButton.isEnabled = false
        setOKActionEnabled(false)
        setStatus(if (fromPush) "HEAD changed, refreshing commit list..." else "Refreshing commit list...", warning = false)

        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { gateway.loadSnapshot(repository) }
            ApplicationManager.getApplication().invokeLater({
                if (isDisposed) return@invokeLater
                refreshing = false
                refreshButton.isEnabled = true
                val refreshed = result.getOrNull()
                if (refreshed == null) {
                    setStatus(
                        "Refresh failed: ${result.exceptionOrNull()?.message ?: "unknown error"}",
                        warning = true,
                    )
                    setOKActionEnabled(tableModel.rows.isNotEmpty() && !refreshing)
                    return@invokeLater
                }
                applyRefreshedSnapshot(refreshed, previousSelected, previousTargets, previousCurrentHash, fromPush)
            }, ModalityState.any())
        }
    }

    private fun applyRefreshedSnapshot(
        refreshed: GitSnapshot,
        previousSelected: Set<String>,
        previousTargets: Map<String, String>,
        previousCurrentHash: String?,
        fromPush: Boolean,
    ) {
        snapshot = refreshed
        tableModel.setDefaultTarget(refreshed.defaultTargetBranch)
        val outcome = tableModel.replaceCommits(refreshed.commits, previousSelected, previousTargets)
        branchEditor.setBranches(refreshed.knownTargetBranches)
        updateHeader()
        updateEmptyText()
        updateSummary()
        setOKActionEnabled(tableModel.rows.isNotEmpty())

        val keepHash = previousCurrentHash?.takeIf { hash -> refreshed.commits.any { it.hash == hash } }
            ?: refreshed.commits.firstOrNull()?.hash
        val index = if (keepHash == null) -1 else tableModel.rows.indexOfFirst { it.commit.hash == keepHash }
        if (index >= 0) {
            table.setRowSelectionInterval(index, index)
            changeTreePanel.setCommit(tableModel.commitAt(index))
        } else {
            table.clearSelection()
            changeTreePanel.setCommit(null)
        }

        when {
            outcome.missingSelected.isNotEmpty() -> {
                val missing = outcome.missingSelected.take(4).joinToString(", ") { it.shortHash }
                val prefix = if (fromPush) "HEAD changed; commit list refreshed. " else ""
                setStatus(
                    "${prefix}Warning: selected commit(s) $missing are no longer in " +
                        "${snapshot.currentBranch}; removed from the plan.",
                    warning = true,
                )
            }
            fromPush -> setStatus(
                "HEAD changed; commit list refreshed. Review the new list and press PUSH again.",
                warning = true,
            )
            else -> setStatus(
                "Refreshed: ${refreshed.commits.size} unpushed commit(s).",
                warning = false,
            )
        }
    }

    private fun updateSummary() {
        if (snapshot.commits.isEmpty()) {
            summaryLabel.text = "<html>No unpushed commits on ${escapeHtml(snapshot.currentBranch)}.</html>"
            summaryLabel.foreground = UIUtil.getLabelForeground()
            summaryLabel.toolTipText = null
            return
        }
        val selected = tableModel.selectedRowIndexes()
        val plan = PushPlanBuilder.build(
            snapshot.commits,
            tableModel.selectedHashes(),
            tableModel.targetByHash(),
            snapshot.defaultRemote,
            snapshot.defaultTargetBranch,
        )
        if (stackedCheck.isSelected && plan.isPushable) {
            val stack = StackedPlanBuilder.build(plan, snapshot.commits, snapshot.defaultTargetBranch)
            val overriddenTarget = buildOptions(showError = false)
                ?.let { StackedPlanBuilder.hasGlobalMergeTarget(it) } == true
            val hasIssues = plan.errors.isNotEmpty() || stack.warnings.isNotEmpty() || overriddenTarget
            val html = buildString {
                append("<html>Stacked MRs (oldest &rarr; newest) &middot; base: ")
                append(escapeHtml(stack.baseBranch))
                stack.groupsOldestFirst.forEachIndexed { index, stacked ->
                    append("<br>").append(index + 1).append(". ")
                    append(escapeHtml(stacked.group.branch))
                    append(" &rarr; MR target: ")
                    append(escapeHtml(stacked.mergeRequestTarget))
                    append(" (").append(stacked.group.commitCount).append(" commit(s))")
                }
                append("<br>Branches still contain their ancestors; only the chained MR targets isolate MR diffs.")
                if (overriddenTarget) {
                    append("<br>Warning: global merge_request.target options are overridden by the stack targets.")
                }
                stack.warnings.forEach { append("<br>Warning: ").append(escapeHtml(it)) }
                plan.errors.take(3).forEach { append("<br>").append(escapeHtml(it)) }
                append("</html>")
            }
            summaryLabel.text = html
            summaryLabel.foreground = if (hasIssues) UIUtil.getErrorForeground() else UIUtil.getLabelForeground()
            summaryLabel.toolTipText = (plan.errors + stack.warnings +
                if (overriddenTarget) listOf("Global merge_request.target is overridden by Stacked MRs.") else emptyList())
                .joinToString("\n").ifBlank { null }
            return
        }
        val hasIssues = plan.errors.isNotEmpty() || plan.warnings.isNotEmpty()
        val html = buildString {
            append("<html>")
            append(selected.size).append(" of ").append(snapshot.commits.size).append(" commit(s) selected")
            if (plan.groups.isNotEmpty()) {
                append(" &middot; target: ")
                append(escapeHtml(plan.groups.joinToString(", ") { it.branch }))
            }
            plan.errors.take(3).forEach { append("<br>").append(escapeHtml(it)) }
            if (plan.errors.size > 3) {
                append("<br>").append(plan.errors.size - 3).append(" more error(s)")
            }
            plan.warnings.forEach { append("<br>Warning: ").append(escapeHtml(it)) }
            append("</html>")
        }
        summaryLabel.text = html
        summaryLabel.foreground = if (hasIssues) UIUtil.getErrorForeground() else UIUtil.getLabelForeground()
        summaryLabel.toolTipText = (plan.errors + plan.warnings).joinToString("\n").ifBlank { null }
    }

    private fun showError(message: String) {
        Messages.showErrorDialog(project, message, "Custom Push")
    }

    private inner class TargetCellRenderer : DefaultTableCellRenderer() {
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
            val normalColor = label.foreground
            val raw = value?.toString() ?: ""
            val normalized = BranchName.normalize(raw, snapshot.defaultRemote)
            val problem = BranchName.validate(normalized)
            if (problem != null) {
                label.foreground = UIUtil.getErrorForeground()
                label.toolTipText = problem
            } else {
                label.foreground = normalColor
                label.toolTipText = raw
            }
            return label
        }
    }

    private companion object {
        fun escapeHtml(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
