package com.custompush.ui

import com.custompush.core.AuthorText
import com.custompush.core.AutoBranchConfig
import com.custompush.core.AutoBranchNaming
import com.custompush.core.BackgroundHeadCheck
import com.custompush.core.BranchName
import com.custompush.core.CleanBranchPlan
import com.custompush.core.CleanBranchPlanner
import com.custompush.core.CleanPushOptions
import com.custompush.core.NoMatchBehavior
import com.custompush.core.MrTargetReminder
import com.custompush.core.PushOptionSelection
import com.custompush.core.PushOptions
import com.custompush.core.PushPlan
import com.custompush.core.PushPlanBuilder
import com.custompush.core.RebuildPlanner
import com.custompush.core.RewriteChoices
import com.custompush.git.CleanBase
import com.custompush.git.CleanBranchCreator
import com.custompush.git.GitGateway
import com.custompush.git.LiveHeadState
import com.custompush.git.GitSnapshot
import com.custompush.git.PreparedCleanGroup
import com.custompush.settings.CustomPushSettings
import com.intellij.ide.ui.laf.darcula.ui.DarculaComboBoxUI
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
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
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTable
import java.util.concurrent.Executor
import javax.swing.ListSelectionModel
import javax.swing.table.DefaultTableCellRenderer

/** Everything needed to start the background push after the dialog closes. */
data class PushRequest(
    val plan: PushPlan,
    val options: PushOptions,
    val cleanRequest: CleanPushRequest? = null,
    /** Regular push whose squash/author-edited groups were rebuilt for this run. */
    val rewrittenRequest: CleanPushRequest? = null,
)

/**
 * One choice of the single-select MR-target dropdown. A null [value] is the
 * "None" entry, which emits no `merge_request.target` push option.
 */
private data class MrTargetChoice(val value: String?) {
    override fun toString(): String = value ?: "None"
}

/**
 * Prepared generated commits, their base and the options confirmed in the
 * preview. Used by clean mode for every group and by regular mode for the
 * branches rebuilt because of a squash tick or an author edit.
 */
data class CleanPushRequest(
    val plan: CleanBranchPlan,
    val base: CleanBase,
    val preparedGroups: List<PreparedCleanGroup>,
    val options: PushOptions,
    /** The preparation run that owns the temporary anchor refs. */
    val creator: CleanBranchCreator,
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
    private var cleanPrepareInProgress = false
    private val headCheck = BackgroundHeadCheck<LiveHeadState>(
        executor = Executor { runnable -> ApplicationManager.getApplication().executeOnPooledThread(runnable) },
        uiDispatch = { runnable -> ApplicationManager.getApplication().invokeLater(runnable, ModalityState.any()) },
        readHead = { gateway.readHeadState(repository) },
    )
    private val initialSelection = CustomPushSettings.initialSelection(settings.state)
    private val targetChoices = CustomPushSettings.targetOptions(settings.state).toMutableList()
    private val mrTargetLabel = JBLabel("MR target:")
    private val mrTargetCombo = JComboBox<MrTargetChoice>().apply {
        addItem(MrTargetChoice(null))
        val remembered = initialSelection.mrTarget
        if (remembered != null && remembered !in targetChoices) targetChoices.add(remembered)
        targetChoices.forEach { addItem(MrTargetChoice(it)) }
        selectedItem = MrTargetChoice(remembered)
        maximumRowCount = 12
        // A non-editable JComboBox is painted with the platform's combo fill,
        // which is one step lighter than the flat JBTextField below it. Reuse
        // the current theme's text-field colour and drop the arrow's own fill
        // so the selector reads as the same kind of input in light and dark.
        background = JBColor.namedColor("TextField.background", UIUtil.getTextFieldBackground())
        (ui as? DarculaComboBoxUI)?.setPaintArrowButton(false)
    }
    private val tagsCheck = JBCheckBox("Push tags").apply {
        isSelected = initialSelection.pushTags
    }
    private val hooksCheck = JBCheckBox("Run Git hooks").apply {
        isSelected = initialSelection.runGitHooks
    }
    private val forceCheck = JBCheckBox("Force with lease").apply {
        isSelected = initialSelection.forceWithLease
    }
    private val cleanCheck = JBCheckBox("Clean branches (one MR per ticket)").apply {
        isSelected = settings.state.cleanBranchesByDefault
        toolTipText = "Rebuild each ticket's commits from the base branch, preview the clean SHA, then push. " +
            "Other tickets' commits are not included. On by default; change it in Settings | Tools | Custom Push " +
            "or untick it for this push."
        addActionListener {
            updateSummary()
            updateMrTargetEnabled()
        }
    }
    private var syncingSquashAll = false
    private val squashAllCheck = JBCheckBox("Squash commits").apply {
        toolTipText = "Auto-tick the Squash box of every row. Inside one target branch, consecutive ticked " +
            "commits (oldest first) become one generated commit; 2+ ticked commits are squashed. " +
            "Untick individual rows to keep them separate. A squashed commit takes its author and author " +
            "date from the newest ticked commit (edit that row's Author to change it); older ticked rows' " +
            "author edits are not used because those commits are folded away. Ticked commits are rebuilt " +
            "for this push only; the local branch and its original commits stay unchanged."
        addActionListener {
            if (!syncingSquashAll) tableModel.setAllSquash(isSelected)
        }
    }
    private val otherOptionsField = JBTextField(initialSelection.otherOptionsText)
    private val presetChecks: List<Pair<String, JBCheckBox>> = buildPresetChecks()

    var pushRequest: PushRequest? = null
        private set

    init {
        title = "Push Commits to ${snapshot.repositoryName}"
        init()
        setOKButtonText("PUSH")
        setCancelButtonText("CANCEL")
        setOKActionEnabled(snapshot.commits.isNotEmpty())
        setSize(1320, 760)
        tableModel.onChange = {
            syncSquashAllCheck()
            updateSummary()
        }
        updateHeader()
        syncSquashAllCheck()
        updateSummary()
        updateMrTargetEnabled()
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
        if (headCheckInProgress || cleanPrepareInProgress) return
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
        val invalidAuthors = tableModel.invalidAuthors()
        if (invalidAuthors.isNotEmpty()) {
            val details = invalidAuthors.take(6).joinToString("\n") { (index, problem) ->
                "${tableModel.rows[index].commit.shortHash}: $problem"
            }
            showError("Fix the author fields first (format: Name <email>):\n$details")
            return
        }

        val plan = rawPlan()
        if (!plan.isPushable) {
            showError(plan.errors.joinToString("\n").ifBlank { "Select at least one commit to push." })
            return
        }

        val options = buildOptions(showError = true) ?: return
        val choices = tableModel.rewriteChoices()

        // Clean branches replay the selected commits from the base, so the
        // ancestor warning of a regular push does not apply. Clean mode always
        // rewrites the MR target to the upstream base, so the target reminder
        // is not relevant there.
        if (cleanCheck.isSelected) {
            rememberOptions()
            prepareCleanBranches(plan, options, choices)
            return
        }

        val rebuiltBranches = RebuildPlanner.branchesToRebuild(plan, choices)
        if (rebuiltBranches.isNotEmpty()) {
            CleanPushOptions.validateGeneratedPushArgs(options)?.let { problem ->
                showError(problem)
                return
            }
        }
        val displayPlan = if (rebuiltBranches.isEmpty()) {
            plan
        } else {
            rawPlan(rebuiltBranches)
        }

        if (!confirmMrTarget(options)) return
        rememberOptions()

        if (!confirmAncestorWarning(displayPlan)) return

        if (rebuiltBranches.isNotEmpty()) {
            prepareRewrittenBranches(plan, options, choices, rebuiltBranches)
        } else {
            startHeadCheck(plan, options, expectedChoices = choices)
        }
    }

    /** The plan built from the current table state, with original commit tips. */
    private fun rawPlan(rebuiltBranches: Set<String> = emptySet()): PushPlan = PushPlanBuilder.build(
        snapshot.commits,
        tableModel.selectedHashes(),
        tableModel.targetByHash(),
        snapshot.defaultRemote,
        snapshot.defaultTargetBranch,
        rebuiltBranches,
    )

    /** Confirms Git's ancestor rule for the branches that still push original commits. */
    private fun confirmAncestorWarning(plan: PushPlan): Boolean {
        if (plan.warnings.isEmpty()) return true
        val message = buildString {
            append("Git cannot push only a subset of a branch's history: pushing a commit also sends all of its ancestors.\n\n")
            plan.warnings.forEach { append("- ").append(it).append('\n') }
            append("\nThe affected branches will contain those extra commits. ")
            append("To isolate arbitrary interleaved commits, tick 'Clean branches (one MR per ticket)' ")
            append("to rebuild each ticket from the base without ancestor commits, or use a rebase/cherry-pick workflow.\n\n")
            append("Continue with the push?")
        }
        val answer = Messages.showYesNoDialog(
            project,
            message,
            "Git Ancestor Warning",
            Messages.getWarningIcon(),
        )
        return answer == Messages.YES
    }

    private fun buildOptions(showError: Boolean): PushOptions? = try {
        PushOptions.fromUi(
            pushTags = tagsCheck.isSelected,
            runHooks = hooksCheck.isSelected,
            forceWithLease = forceCheck.isSelected,
            pushOptionValues = selectedPushOptionValues(),
            otherOptionsText = otherOptionsField.text,
        )
    } catch (ex: IllegalArgumentException) {
        if (showError) showError(ex.message ?: "Invalid push options.")
        null
    }

    private fun selectedPresetValues(): List<String> =
        presetChecks.filter { it.second.isSelected }.map { it.first }

    private fun selectedMrTarget(): String? =
        (mrTargetCombo.selectedItem as? MrTargetChoice)?.value

    private fun selectedPushOptionValues(): List<String> =
        PushOptionSelection(
            pushOptionValues = selectedPresetValues(),
            mrTarget = selectedMrTarget(),
        ).toPushOptionValues()

    /**
     * The exact controls the user sees, before the free-form text is parsed.
     * The single-select target is kept apart from the checked preset values.
     */
    private fun currentSelection(): PushOptionSelection = PushOptionSelection(
        pushTags = tagsCheck.isSelected,
        runGitHooks = hooksCheck.isSelected,
        forceWithLease = forceCheck.isSelected,
        pushOptionValues = selectedPresetValues(),
        otherOptionsText = otherOptionsField.text,
        mrTarget = selectedMrTarget(),
    )

    /**
     * Clean mode always rewrites the MR target to the upstream base, so the
     * selector is disabled there and its value is ignored by the clean push.
     */
    private fun updateMrTargetEnabled() {
        val enabled = !cleanCheck.isSelected
        mrTargetCombo.isEnabled = enabled
        mrTargetLabel.isEnabled = enabled
        mrTargetCombo.toolTipText = if (enabled) {
            "Optional push option: -o merge_request.target=<branch>. None omits it."
        } else {
            "Clean branches always target the upstream base; this selector is ignored."
        }
    }

    /**
     * Saves the confirmed selection for the next dialog. Only PUSH calls this;
     * CANCEL and closing the dialog leave the saved history untouched.
     */
    private fun rememberOptions() {
        CustomPushSettings.saveLastUsedOptions(settings.state, currentSelection())
    }

    /**
     * Friendly advisory when the selected `merge_request.target` differs from
     * the current branch's upstream. Continue pushes, Cancel aborts. No target,
     * no upstream or a matching target skips the reminder, and "Don't ask again"
     * is remembered in the settings.
     */
    private fun confirmMrTarget(options: PushOptions): Boolean {
        val mismatch = MrTargetReminder.check(
            options = options,
            upstream = snapshot.upstreamBranchName ?: snapshot.upstreamLocalName,
            remoteName = snapshot.defaultRemote,
            dontAsk = settings.state.dontAskMrTargetMismatch,
        ) ?: return true

        val upstreamDisplay = snapshot.upstreamLocalName
            ?: "${snapshot.defaultRemote}/${snapshot.upstreamBranchName}"
        val doNotAsk = DoNotAskSettingsOption(
            { settings.state.dontAskMrTargetMismatch },
            { settings.state.dontAskMrTargetMismatch = true },
            CustomPushBundle.message("mr.target.mismatch.doNotAsk"),
        )
        return MessageDialogBuilder.yesNo(
            CustomPushBundle.message("mr.target.mismatch.title"),
            CustomPushBundle.message(
                "mr.target.mismatch.message",
                mismatch.target,
                snapshot.currentBranch,
                upstreamDisplay,
            ),
        )
            .yesText(CustomPushBundle.message("mr.target.mismatch.continue"))
            .noText(CustomPushBundle.message("mr.target.mismatch.cancel"))
            .icon(Messages.getWarningIcon())
            .doNotAsk(doNotAsk)
            .ask(project)
    }

    private fun buildPresetChecks(): List<Pair<String, JBCheckBox>> {
        val selectedValues = initialSelection.pushOptionValues.toSet()
        val checks = LinkedHashMap<String, JBCheckBox>()
        for (preset in settings.state.presets) {
            val value = CustomPushSettings.normalizeOption(preset.option)
            // Merge-request targets are one single-select dropdown, not checkboxes.
            if (value.isEmpty() || MrTargetReminder.targetInOption(value) != null) continue
            checks.getOrPut(value) {
                JBCheckBox("-o $value").apply {
                    isSelected = value in selectedValues
                    toolTipText = preset.name
                }
            }
        }
        // A remembered value can outlive its preset. Keep it visible and
        // selected instead of silently dropping it from the next push.
        for (value in initialSelection.pushOptionValues) {
            if (MrTargetReminder.targetInOption(value) != null) continue
            checks.getOrPut(value) {
                JBCheckBox("-o $value").apply {
                    isSelected = true
                    toolTipText = "Remembered push option"
                }
            }
        }
        return checks.map { (value, check) -> value to check }
    }

    private fun canStartPreparation(): Boolean {
        if (cleanPrepareInProgress || headCheckInProgress) return false
        if (refreshing) {
            setStatus("Please wait for the commit list refresh to finish.", warning = false)
            return false
        }
        return true
    }

    /**
     * Resolves the clean base and replays every group on top of it in one
     * background task. The original branch is never checked out or modified;
     * anchors are removed as soon as the run stops without a preview.
     */
    private fun prepareCleanBranches(plan: PushPlan, options: PushOptions, choices: RewriteChoices) {
        if (!canStartPreparation()) return
        if (snapshot.upstreamBranchName == null) {
            // Without an upstream, defaultTargetBranch falls back to the current
            // branch; replaying the selected commits on top of that tip would
            // duplicate them. Require an explicit remote base instead.
            showError(
                "Clean branches need an upstream branch to use as the base (for example origin/master). " +
                    "Configure the current branch's upstream and try again.",
            )
            return
        }
        if (!gateway.isLocalGit()) {
            showError(
                "Clean branches currently require a local Git executable. " +
                    "WSL and remote Git interpreters are not supported for this operation.",
            )
            return
        }
        CleanPushOptions.validateCleanOptions(options)?.let { problem ->
            showError(problem)
            return
        }
        val cleanPlan = CleanBranchPlanner.build(
            plan,
            snapshot.defaultTargetBranch,
            squashHashes = choices.squashHashes,
            authorOverrides = choices.authorOverrides,
        )
        if (cleanPlan.errors.isNotEmpty()) {
            showError(cleanPlan.errors.joinToString("\n"))
            return
        }
        if (cleanPlan.groups.isEmpty()) {
            showError("Select at least one commit to push.")
            return
        }
        startPreparation(plan, options, cleanPlan, choices, rewritten = false)
    }

    /**
     * Regular push with a few groups rebuilt: branches whose selected commits
     * include a Squash tick or an author edit are replayed from the remote base
     * so they can be pushed as generated commits. Groups without edits keep
     * pushing their original commits with the user's regular push options.
     */
    private fun prepareRewrittenBranches(
        plan: PushPlan,
        options: PushOptions,
        choices: RewriteChoices,
        branches: Set<String>,
    ) {
        if (!canStartPreparation()) return
        if (snapshot.upstreamBranchName == null) {
            showError(
                "Squash and author edits rebuild the affected commits from an upstream base branch " +
                    "(for example origin/master). Configure the current branch's upstream and try again.",
            )
            return
        }
        if (!gateway.isLocalGit()) {
            showError(
                "Squash and author edits currently require a local Git executable. " +
                    "WSL and remote Git interpreters are not supported for this operation.",
            )
            return
        }
        val rebuildPlan = CleanBranchPlanner.build(
            plan,
            snapshot.defaultTargetBranch,
            squashHashes = choices.squashHashes,
            authorOverrides = choices.authorOverrides,
            onlyBranches = branches,
            forbidBaseTarget = false,
        )
        if (rebuildPlan.errors.isNotEmpty()) {
            showError(rebuildPlan.errors.joinToString("\n"))
            return
        }
        if (rebuildPlan.groups.isEmpty()) {
            showError("Select at least one commit to push.")
            return
        }
        startPreparation(plan, options, rebuildPlan, choices, rewritten = true)
    }

    /**
     * Runs one background preparation for [rebuildPlan]. All groups are replayed
     * on top of the resolved remote base in [CleanBranchCreator]; the preview
     * then decides whether the anchors are kept for the push or deleted.
     */
    private fun startPreparation(
        pushPlan: PushPlan,
        options: PushOptions,
        rebuildPlan: CleanBranchPlan,
        choices: RewriteChoices,
        rewritten: Boolean,
    ) {
        cleanPrepareInProgress = true
        refreshButton.isEnabled = false
        setOKActionEnabled(false)
        val what = if (rewritten) "generated commits" else "clean branches"
        setStatus("Preparing $what...", warning = false)
        val creator = gateway.newCleanBranchCreator(repository, snapshot.defaultRemote)

        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, "Preparing $what", true) {
                private var resolvedBase: CleanBase? = null
                private val prepared = mutableListOf<PreparedCleanGroup>()
                private var cancelledDuringRun = false

                override fun run(indicator: ProgressIndicator) {
                    try {
                        indicator.text = "Resolving base branch..."
                        val base = creator.resolveBase(rebuildPlan.baseBranch)
                        resolvedBase = base
                        for (group in rebuildPlan.groups) {
                            if (indicator.isCanceled) {
                                cancelledDuringRun = true
                                cleanupCleanAnchors(creator, rebuildPlan)
                                return
                            }
                            indicator.text = "Preparing ${group.branch}"
                            indicator.text2 = "0/${group.commitCount}"
                            val result = creator.prepareGroup(
                                group = group,
                                baseCommit = base.commit,
                                isCancelled = { indicator.isCanceled },
                                onCommit = { index, total, commit ->
                                    indicator.text = "Preparing ${group.branch}"
                                    indicator.text2 = "$index/$total ${commit.shortHash} ${commit.subject}"
                                },
                            )
                            prepared += result
                            if (indicator.isCanceled) {
                                cancelledDuringRun = true
                                cleanupCleanAnchors(creator, rebuildPlan)
                                return
                            }
                        }
                    } catch (ex: Exception) {
                        cleanupCleanAnchors(creator, rebuildPlan)
                        throw ex
                    }
                }

                override fun onSuccess() {
                    if (isDisposed) {
                        cleanupCleanAnchorsAsync(creator, rebuildPlan)
                        return
                    }
                    finishPreparation()
                    if (cancelledDuringRun) {
                        setStatus("Preparation cancelled.", warning = false)
                        cleanupCleanAnchorsAsync(creator, rebuildPlan)
                        return
                    }
                    val base = resolvedBase
                    if (base == null) {
                        setStatus("Base branch was not resolved.", warning = true)
                        showError("Base branch was not resolved. Fetch the remote branch and try again.")
                        return
                    }
                    showPreparedPreview(
                        pushPlan, options, rebuildPlan, base, prepared.toList(), creator, choices, rewritten,
                    )
                }

                override fun onCancel() {
                    if (isDisposed) {
                        cleanupCleanAnchorsAsync(creator, rebuildPlan)
                        return
                    }
                    finishPreparation()
                    setStatus("Preparation cancelled.", warning = false)
                    cleanupCleanAnchorsAsync(creator, rebuildPlan)
                }

                override fun onThrowable(error: Throwable) {
                    if (isDisposed) {
                        cleanupCleanAnchorsAsync(creator, rebuildPlan)
                        return
                    }
                    finishPreparation()
                    val message = error.message ?: error.toString()
                    setStatus("Preparation failed: $message", warning = true)
                    cleanupCleanAnchorsAsync(creator, rebuildPlan)
                    showError("Cannot prepare ${if (rewritten) "generated commits" else "clean branches"}: $message")
                }

                private fun finishPreparation() {
                    cleanPrepareInProgress = false
                    refreshButton.isEnabled = true
                    setOKActionEnabled(tableModel.rows.isNotEmpty())
                }
            },
        )
    }

    private fun showPreparedPreview(
        plan: PushPlan,
        options: PushOptions,
        rebuildPlan: CleanBranchPlan,
        base: CleanBase,
        prepared: List<PreparedCleanGroup>,
        creator: CleanBranchCreator,
        choices: RewriteChoices,
        rewritten: Boolean,
    ) {
        if (isDisposed) {
            cleanupCleanAnchorsAsync(creator, rebuildPlan)
            return
        }
        val rebuiltBranches = rebuildPlan.groups.map { it.branch }.toSet()
        val unmodifiedBranchCount = if (rewritten) {
            plan.groups.count { it.branch !in rebuiltBranches }
        } else {
            0
        }
        val accepted = CleanBranchPreviewDialog(
            project, rebuildPlan, base, prepared, rewrittenMode = rewritten,
            unmodifiedBranchCount = unmodifiedBranchCount,
        ).showAndGet()
        if (!accepted) {
            cleanupCleanAnchorsAsync(creator, rebuildPlan)
            refreshButton.isEnabled = true
            setOKActionEnabled(tableModel.rows.isNotEmpty())
            setStatus(
                if (rewritten) "Generated commit preview cancelled." else "Clean branch preview cancelled.",
                warning = false,
            )
            return
        }
        val request = CleanPushRequest(rebuildPlan, base, prepared, options, creator)
        if (rewritten) {
            startHeadCheck(plan, options, rewrittenRequest = request, expectedChoices = choices)
        } else {
            startHeadCheck(plan, options, cleanRequest = request, expectedChoices = choices)
        }
    }

    /** Best-effort removal of the temporary anchors; safe to call twice. */
    private fun cleanupCleanAnchors(creator: CleanBranchCreator, plan: CleanBranchPlan) {
        runCatching { creator.deleteAllAnchorRefs(plan.groups.map { it.branch }) }
    }

    private fun cleanupCleanAnchorsAsync(creator: CleanBranchCreator, plan: CleanBranchPlan) {
        ApplicationManager.getApplication().executeOnPooledThread { cleanupCleanAnchors(creator, plan) }
    }

    private fun cleanupPreparedRequests(cleanRequest: CleanPushRequest?, rewrittenRequest: CleanPushRequest?) {
        cleanRequest?.let { cleanupCleanAnchorsAsync(it.creator, it.plan) }
        rewrittenRequest?.let { cleanupCleanAnchorsAsync(it.creator, it.plan) }
    }

    private fun startHeadCheck(
        plan: PushPlan,
        options: PushOptions,
        cleanRequest: CleanPushRequest? = null,
        rewrittenRequest: CleanPushRequest? = null,
        expectedChoices: RewriteChoices = RewriteChoices(),
    ) {
        headCheckInProgress = true
        refreshButton.isEnabled = false
        setOKActionEnabled(false)
        setStatus("Checking HEAD...", warning = false)
        val expected = LiveHeadState(snapshot.currentBranch, snapshot.headOid)
        headCheck.start { live ->
            if (isDisposed) {
                cleanupPreparedRequests(cleanRequest, rewrittenRequest)
                return@start
            }
            headCheckInProgress = false
            if (live == null) {
                cleanupPreparedRequests(cleanRequest, rewrittenRequest)
                refreshButton.isEnabled = true
                setStatus("Cannot read HEAD for the current branch.", warning = true)
                setOKActionEnabled(tableModel.rows.isNotEmpty())
                showError("Cannot read HEAD for the current branch. Check the Git repository and try again.")
                return@start
            }
            if (live.branch != expected.branch || live.oid != expected.oid) {
                cleanupPreparedRequests(cleanRequest, rewrittenRequest)
                refreshSnapshot(fromPush = true)
                return@start
            }
            if (refreshing) {
                cleanupPreparedRequests(cleanRequest, rewrittenRequest)
                setStatus("Please wait for the commit list refresh to finish.", warning = false)
                return@start
            }

            // The user can still edit the dialog while Git checks HEAD. Never
            // push a request that differs from the one the user confirmed.
            // An in-progress cell edit or an invalid author is not represented
            // by rewriteChoices() (an invalid edit parses as "no override"), so
            // check both explicitly instead of trusting plan equality alone.
            val editingNow = table.isEditing
            val invalidAuthorsNow = tableModel.invalidAuthors()
            val currentPlan = rawPlan()
            val currentOptions = buildOptions(showError = false)
            val cleanSelectionChanged = cleanCheck.isSelected != (cleanRequest != null)
            val currentChoices = tableModel.rewriteChoices()
            if (editingNow || invalidAuthorsNow.isNotEmpty() || currentPlan != plan ||
                currentOptions != options || cleanSelectionChanged || currentChoices != expectedChoices
            ) {
                cleanupPreparedRequests(cleanRequest, rewrittenRequest)
                refreshButton.isEnabled = true
                setOKActionEnabled(tableModel.rows.isNotEmpty())
                val message = if (editingNow) {
                    "Finish editing the cell, then review the list and press PUSH again."
                } else if (invalidAuthorsNow.isNotEmpty()) {
                    "An author is invalid (use Name <email>). Fix it and press PUSH again."
                } else {
                    "The dialog changed while HEAD was being checked. Review the list and press PUSH again."
                }
                setStatus(message, warning = true)
                return@start
            }

            setStatus("", warning = false)
            setOKActionEnabled(tableModel.rows.isNotEmpty())
            pushRequest = PushRequest(plan, options, cleanRequest, rewrittenRequest)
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
        table.columnModel.getColumn(CommitTableModel.COL_CHECK).apply {
            preferredWidth = 28
            minWidth = 28
            maxWidth = 28
        }
        table.columnModel.getColumn(CommitTableModel.COL_HASH).preferredWidth = 70
        table.columnModel.getColumn(CommitTableModel.COL_SUBJECT).preferredWidth = 230
        table.columnModel.getColumn(CommitTableModel.COL_AUTHOR).apply {
            preferredWidth = 210
            minWidth = 150
            cellRenderer = AuthorCellRenderer()
        }
        table.columnModel.getColumn(CommitTableModel.COL_DATE).preferredWidth = 120
        table.columnModel.getColumn(CommitTableModel.COL_TARGET).apply {
            preferredWidth = 235
            minWidth = 180
        }
        table.columnModel.getColumn(CommitTableModel.COL_SQUASH).apply {
            preferredWidth = 62
            minWidth = 58
            maxWidth = 72
        }

        branchEditor.setBranches(snapshot.knownTargetBranches)
        table.columnModel.getColumn(CommitTableModel.COL_TARGET).cellEditor = branchEditor
        table.columnModel.getColumn(CommitTableModel.COL_TARGET).cellRenderer = TargetCellRenderer()

        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                val viewRow = table.rowAtPoint(event.point)
                val viewColumn = table.columnAtPoint(event.point)
                if (viewRow < 0 || viewColumn < 0) return
                val modelColumn = table.convertColumnIndexToModel(viewColumn)
                val modelRow = table.convertRowIndexToModel(viewRow)
                when (modelColumn) {
                    CommitTableModel.COL_CHECK -> {
                        tableModel.toggleSelected(modelRow)
                        if (!table.isRowSelected(viewRow)) {
                            table.addRowSelectionInterval(viewRow, viewRow)
                        }
                    }
                    CommitTableModel.COL_SQUASH -> {
                        tableModel.toggleSquash(modelRow)
                        if (!table.isRowSelected(viewRow)) {
                            table.addRowSelectionInterval(viewRow, viewRow)
                        }
                    }
                    CommitTableModel.COL_TARGET, CommitTableModel.COL_AUTHOR ->
                        if (!table.isEditing) table.editCellAt(viewRow, viewColumn)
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
        toolbar.add(toolButton("Mark selected for squash") { setSquashForSelected(true) }.apply {
            toolTipText = "Tick the Squash box of every selected row. This only marks rows; commits are " +
                "squashed when you press PUSH and confirm the generated preview."
        })
        toolbar.add(toolButton("Clear squash marks") { setSquashForSelected(false) }.apply {
            toolTipText = "Untick the Squash box of every selected row. Marked rows are not combined."
        })

        val panel = JPanel(BorderLayout())
        panel.add(toolbar, BorderLayout.NORTH)
        panel.add(JBScrollPane(table), BorderLayout.CENTER)
        return panel
    }

    private fun createOptionsPanel(): JComponent {
        val root = JPanel(GridBagLayout())
        root.border = JBUI.Borders.empty(10, 10, 8, 10)

        val flags = JPanel(FlowLayout(FlowLayout.LEFT, 16, 0))
        flags.add(tagsCheck)
        flags.add(hooksCheck)
        flags.add(forceCheck)
        flags.add(cleanCheck)
        flags.add(squashAllCheck)

        // Six non-target presets by default: an even two-row, three-column grid
        // with equal cells and consistent leading edges.
        val presetGrid = JPanel(GridLayout(0, 3, 16, 6))
        presetChecks.forEach { presetGrid.add(it.second) }
        mrTargetCombo.preferredSize = Dimension(JBUI.scale(220), mrTargetCombo.preferredSize.height)

        val gbc = GridBagConstraints()

        // Top toggles.
        gbc.gridx = 0
        gbc.gridy = 0
        gbc.gridwidth = 2
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(0, 0, 10, 0)
        root.add(flags, gbc)

        // MR target: one dropdown, left-aligned with the checkbox grid below.
        gbc.gridy = 1
        gbc.gridwidth = 1
        gbc.gridx = 0
        gbc.weightx = 0.0
        gbc.fill = GridBagConstraints.NONE
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(0, 0, 8, 12)
        root.add(mrTargetLabel, gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.NONE
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(0, 0, 8, 0)
        root.add(mrTargetCombo, gbc)

        // Non-target push options.
        gbc.gridx = 0
        gbc.gridy = 2
        gbc.weightx = 0.0
        gbc.fill = GridBagConstraints.NONE
        gbc.anchor = GridBagConstraints.NORTHWEST
        gbc.insets = Insets(2, 0, 8, 12)
        root.add(JBLabel("Push options:"), gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(0, 0, 8, 0)
        root.add(presetGrid, gbc)

        // Free-form options.
        gbc.gridx = 0
        gbc.gridy = 3
        gbc.weightx = 0.0
        gbc.fill = GridBagConstraints.NONE
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(0, 0, 8, 12)
        root.add(JBLabel("Other options:"), gbc)

        gbc.gridx = 1
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(0, 0, 8, 0)
        root.add(otherOptionsField, gbc)

        gbc.gridx = 0
        gbc.gridy = 4
        gbc.gridwidth = 2
        gbc.weightx = 1.0
        gbc.fill = GridBagConstraints.HORIZONTAL
        gbc.anchor = GridBagConstraints.WEST
        gbc.insets = Insets(4, 0, 0, 0)
        root.add(statusLabel, gbc)

        gbc.gridy = 5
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

    /** Master Squash box: checked only when every row is ticked (empty table: unchecked). */
    private fun syncSquashAllCheck() {
        val allTicked = tableModel.rows.isNotEmpty() && tableModel.rows.all { it.squash }
        syncingSquashAll = true
        try {
            squashAllCheck.isSelected = allTicked
            squashAllCheck.isEnabled = tableModel.rows.isNotEmpty()
        } finally {
            syncingSquashAll = false
        }
    }

    /** Multi-select support for the per-row Squash boxes. */
    private fun setSquashForSelected(squash: Boolean) {
        val selectedRows = selectedModelRows()
        if (selectedRows.isEmpty()) {
            Messages.showInfoMessage(project, "Select one or more commit rows first.", "Custom Push")
            return
        }
        if (table.isEditing) table.cellEditor?.stopCellEditing()
        tableModel.setSquash(selectedRows, squash)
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
        val previousSquash = tableModel.squashByHash()
        val previousAuthors = tableModel.authorByHash()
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
                applyRefreshedSnapshot(
                    refreshed, previousSelected, previousTargets, previousSquash, previousAuthors,
                    previousCurrentHash, fromPush,
                )
            }, ModalityState.any())
        }
    }

    private fun applyRefreshedSnapshot(
        refreshed: GitSnapshot,
        previousSelected: Set<String>,
        previousTargets: Map<String, String>,
        previousSquash: Map<String, Boolean>,
        previousAuthors: Map<String, String>,
        previousCurrentHash: String?,
        fromPush: Boolean,
    ) {
        snapshot = refreshed
        tableModel.setDefaultTarget(refreshed.defaultTargetBranch)
        val outcome = tableModel.replaceCommits(
            refreshed.commits, previousSelected, previousTargets, previousSquash, previousAuthors,
        )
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
        val choices = tableModel.rewriteChoices()
        val rawPlan = rawPlan()
        if (cleanCheck.isSelected) {
            updateCleanSummary(rawPlan, choices)
            return
        }
        val rebuiltBranches = RebuildPlanner.branchesToRebuild(rawPlan, choices)
        val plan = if (rebuiltBranches.isEmpty()) rawPlan else rawPlan(rebuiltBranches)
        val authorIssues = tableModel.invalidAuthors().map { (index, problem) ->
            "${tableModel.rows[index].commit.shortHash}: $problem"
        }
        val hasIssues = plan.errors.isNotEmpty() || plan.warnings.isNotEmpty() || authorIssues.isNotEmpty()
        val html = buildString {
            append("<html>")
            append(selected.size).append(" of ").append(snapshot.commits.size).append(" commit(s) selected")
            if (plan.groups.isNotEmpty()) {
                append(" &middot; target: ")
                append(escapeHtml(plan.groups.joinToString(", ") { it.branch }))
            }
            if (choices.squashHashes.isNotEmpty()) {
                append(" &middot; squash: ").append(choices.squashHashes.size).append(" ticked")
            }
            if (choices.authorOverrides.isNotEmpty()) {
                append(" &middot; author edits: ").append(choices.authorOverrides.size)
            }
            if (rebuiltBranches.isNotEmpty()) {
                append(" &middot; rebuilt for this push: ")
                append(escapeHtml(rebuiltBranches.sorted().joinToString(", ")))
            }
            plan.errors.take(3).forEach { append("<br>").append(escapeHtml(it)) }
            if (plan.errors.size > 3) {
                append("<br>").append(plan.errors.size - 3).append(" more error(s)")
            }
            authorIssues.take(3).forEach { append("<br>").append(escapeHtml(it)) }
            plan.warnings.forEach { append("<br>Warning: ").append(escapeHtml(it)) }
            append("</html>")
        }
        summaryLabel.text = html
        summaryLabel.foreground = if (hasIssues) UIUtil.getErrorForeground() else UIUtil.getLabelForeground()
        summaryLabel.toolTipText = (plan.errors + authorIssues + plan.warnings).joinToString("\n").ifBlank { null }
    }

    private fun updateCleanSummary(plan: PushPlan, choices: RewriteChoices) {
        val cleanPlan = CleanBranchPlanner.build(
            plan,
            snapshot.defaultTargetBranch,
            squashHashes = choices.squashHashes,
            authorOverrides = choices.authorOverrides,
        )
        val authorIssues = tableModel.invalidAuthors().map { (index, problem) ->
            "${tableModel.rows[index].commit.shortHash}: $problem"
        }
        val issues = plan.errors + cleanPlan.errors + cleanPlan.warnings + authorIssues
        val baseLabel = if (snapshot.upstreamBranchName == null) {
            "needs an upstream branch"
        } else {
            "${snapshot.defaultRemote}/${snapshot.defaultTargetBranch}"
        }
        val html = buildString {
            append("<html><b>Clean branches</b> &middot; base: ").append(escapeHtml(baseLabel))
            append(" &middot; MR target: ").append(escapeHtml(cleanPlan.baseBranch))
            append(" &middot; squash: on")
            if (choices.squashHashes.isNotEmpty()) {
                append(" &middot; squash ticks: ").append(choices.squashHashes.size)
            }
            if (choices.authorOverrides.isNotEmpty()) {
                append(" &middot; author edits: ").append(choices.authorOverrides.size)
            }
            cleanPlan.groups.forEachIndexed { index, group ->
                append("<br>").append(index + 1).append(". ").append(escapeHtml(group.branch))
                    .append(" &#8212; ")
                if (group.generatedCommitCount != group.commitCount) {
                    append(group.commitCount).append(" commit(s) &#8594; ")
                        .append(group.generatedCommitCount).append(" generated commit(s)")
                } else {
                    append(group.commitCount).append(" commit(s)")
                }
            }
            if (cleanPlan.groups.isEmpty()) {
                append("<br>No target branch will be pushed.")
            }
            append("<br>Each clean branch is rebuilt from the base and contains only that ticket's commits.")
            plan.errors.forEach { append("<br>").append(escapeHtml(it)) }
            cleanPlan.errors.forEach { append("<br>").append(escapeHtml(it)) }
            cleanPlan.warnings.forEach { append("<br>Warning: ").append(escapeHtml(it)) }
            authorIssues.forEach { append("<br>").append(escapeHtml(it)) }
            append("</html>")
        }
        summaryLabel.text = html
        summaryLabel.foreground = if (issues.isNotEmpty()) UIUtil.getErrorForeground() else UIUtil.getLabelForeground()
        summaryLabel.toolTipText = issues.joinToString("\n").ifBlank { null }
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

    /** Author cells are editable as `Name <email>`; invalid text is shown in red. */
    private inner class AuthorCellRenderer : DefaultTableCellRenderer() {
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
            val model = table?.model as? CommitTableModel
            val modelRow = if (table != null && row >= 0) table.convertRowIndexToModel(row) else -1
            val problem = if (model != null && modelRow in model.rows.indices) {
                model.rows[modelRow].authorProblem()
            } else {
                AuthorText.validate(raw)
            }
            if (problem != null) {
                label.foreground = UIUtil.getErrorForeground()
                label.toolTipText = problem
            } else {
                label.foreground = normalColor
                label.toolTipText = "$raw — click to edit (Name <email>). Editing rebuilds " +
                    "this ticket's generated commits for this push. For a squashed run only the newest " +
                    "ticked commit's author is used."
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
