package com.custompush.action

import com.custompush.core.CleanBranchPushRunner
import com.custompush.core.CleanPushOptions
import com.custompush.core.PushCommand
import com.custompush.core.PushCommandResult
import com.custompush.core.PushCoordinator
import com.custompush.core.PushPlan
import com.custompush.core.PushStatus
import com.custompush.git.CleanGroupStatus
import com.custompush.git.CustomPushException
import com.custompush.git.GeneratedPushCommands
import com.custompush.git.GitGateway
import com.custompush.git.GitSnapshot
import com.custompush.git.IntelliJGitPushRunner
import com.custompush.settings.CustomPushSettings
import com.custompush.ui.CleanPushRequest
import com.custompush.ui.CustomPushDialog
import com.custompush.ui.PushRequest
import com.custompush.ui.PushResultDialog
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import git4idea.repo.GitRemote
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryManager
import java.awt.Dimension
import javax.swing.JComponent

/**
 * VCS > Git > Custom Push...
 *
 * Resolves one repository, loads its unpushed commits, opens the dialog and then
 * executes the plan in a background task, one `git push` per target branch.
 */
class CustomPushAction : AnAction() {

    @Volatile
    private var preparing = false

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && !preparing
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (preparing) return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
            ?: e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.firstOrNull()
        preparing = true
        resolveRepositoryAsync(project, file)
    }

    /** Opens the dialog for the first repository of the project (programmatic entry point). */
    fun openForProject(project: Project) {
        if (preparing) return
        preparing = true
        resolveRepositoryAsync(project, null)
    }

    /**
     * Repository lookup runs on a background task because the platform warns
     * when a synchronous VCS repository update happens on the EDT (2025.3+).
     */
    private fun resolveRepositoryAsync(project: Project, file: VirtualFile?) {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            project,
            "Finding Git repository",
            false,
        ) {
            override fun run(indicator: ProgressIndicator) {
                if (indicator.isCanceled) {
                    preparing = false
                    return
                }
                val manager = GitRepositoryManager.getInstance(project)
                val repositories = manager.repositories
                if (repositories.isEmpty()) {
                    reportError(project, "No Git repository found in this project.")
                    return
                }
                val fromFile = file?.let { manager.getRepositoryForFile(it) }
                if (fromFile != null) {
                    loadSnapshotAndOpen(project, fromFile)
                    return
                }
                if (repositories.size == 1) {
                    loadSnapshotAndOpen(project, repositories.first())
                    return
                }
                ApplicationManager.getApplication().invokeLater({
                    if (project.isDisposed) {
                        preparing = false
                        return@invokeLater
                    }
                    val chosen = RepositoryChooserDialog(project, repositories).choose()
                    if (chosen == null) {
                        preparing = false
                        return@invokeLater
                    }
                    loadSnapshotAndOpen(project, chosen)
                }, ModalityState.any())
            }

            override fun onCancel() {
                preparing = false
            }
        })
    }

    private fun loadSnapshotAndOpen(project: Project, repository: GitRepository) {
        val gateway = GitGateway(project)
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            project,
            "Loading unpushed commits",
            false,
        ) {
            override fun run(indicator: ProgressIndicator) {
                if (indicator.isCanceled) {
                    preparing = false
                    return
                }
                val snapshot = try {
                    gateway.loadSnapshot(repository)
                } catch (ex: CustomPushException) {
                    reportError(project, ex.message ?: "Cannot read the Git repository.")
                    return
                } catch (ex: Exception) {
                    reportError(project, ex.message ?: ex.toString())
                    return
                }
                if (indicator.isCanceled) {
                    preparing = false
                    return
                }
                ApplicationManager.getApplication().invokeLater({
                    if (project.isDisposed) {
                        preparing = false
                        return@invokeLater
                    }
                    openDialog(project, repository, gateway, snapshot)
                }, ModalityState.any())
            }

            override fun onCancel() {
                preparing = false
            }
        })
    }

    private fun reportError(project: Project, message: String) {
        ApplicationManager.getApplication().invokeLater({
            preparing = false
            if (!project.isDisposed) {
                Messages.showErrorDialog(project, message, "Custom Push")
            }
        }, ModalityState.any())
    }

    private fun openDialog(
        project: Project,
        repository: GitRepository,
        gateway: GitGateway,
        snapshot: GitSnapshot,
    ) {
        val settings = CustomPushSettings.getInstance()
        val dialog = CustomPushDialog(project, repository, snapshot, settings, gateway)
        val accepted = try {
            dialog.showAndGet()
        } finally {
            preparing = false
        }
        if (!accepted) return
        val request = dialog.pushRequest ?: return
        startPush(project, repository, snapshot, request, settings)
    }

    private fun startPush(
        project: Project,
        repository: GitRepository,
        snapshot: GitSnapshot,
        request: PushRequest,
        settings: CustomPushSettings,
    ) {
        val remote = repository.remotes.firstOrNull { it.name == request.plan.remote }
        if (remote == null) {
            releasePreparedAnchors(request)
            Messages.showErrorDialog(
                project,
                "Remote '${request.plan.remote}' is no longer configured for '${snapshot.repositoryName}'.",
                "Custom Push",
            )
            return
        }
        val clean = request.cleanRequest
        if (clean != null) {
            startCleanPush(project, repository, remote, request, settings, clean)
            return
        }
        val rewritten = request.rewrittenRequest
        if (rewritten != null) {
            startRewrittenNormalPush(project, repository, remote, request, settings, rewritten)
            return
        }
        val commands = request.plan.groups.map {
            PushCommand(
                branch = it.branch,
                refspec = it.refspec,
                commitCount = it.commitCount,
                mergeRequestTitle = it.tip.subject,
            )
        }
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Pushing commits", true) {
            override fun run(indicator: ProgressIndicator) {
                val runner = IntelliJGitPushRunner(project, repository, remote, request.options, indicator)
                val coordinator = PushCoordinator(settings.state.continueOnError, runner)
                val results = coordinator.execute(commands) { indicator.isCanceled }
                // Remote-tracking refs of successful pushes are updated by git; do not fetch.
                runCatching { repository.update() }
                ApplicationManager.getApplication().invokeLater {
                    showResults(project, request.plan, results)
                }
            }
        })
    }

    /**
     * Pushes the prepared clean groups serially, then removes the temporary
     * anchor refs. A group that was not prepared carries a preparation error and
     * fails without running git; the coordinator keeps its usual stop/continue
     * behaviour. Anchors are removed regardless of cancellation or failure.
     */
    private fun startCleanPush(
        project: Project,
        repository: GitRepository,
        remote: GitRemote,
        request: PushRequest,
        settings: CustomPushSettings,
        clean: CleanPushRequest,
    ) {
        val cleanOptions = try {
            CleanPushOptions.forCleanBranch(request.options, clean.plan.baseBranch)
        } catch (ex: IllegalArgumentException) {
            ApplicationManager.getApplication().executeOnPooledThread {
                runCatching { clean.creator.deleteAllAnchorRefs(clean.plan.groups.map { it.branch }) }
            }
            Messages.showErrorDialog(project, ex.message ?: "Invalid clean push options.", "Custom Push")
            return
        }
        val allCommands = clean.preparedGroups.map { prepared ->
            PushCommand(
                branch = prepared.group.branch,
                refspec = (prepared.cleanTip ?: "0".repeat(40)) + ":refs/heads/" + prepared.group.branch,
                commitCount = prepared.group.commitCount,
                mergeRequestTarget = clean.plan.baseBranch,
                cleanTip = prepared.cleanTip,
                preparationError = if (prepared.status == CleanGroupStatus.READY) {
                    null
                } else {
                    prepared.message.ifBlank { "Clean branch was not prepared (${prepared.status})." }
                },
                mergeRequestTitle = prepared.group.commitsOldestFirst.lastOrNull()?.subject,
            )
        }
        // A conflict is already known before the push. Keep it out of the serial
        // push list so it cannot stop the other, independent tickets; its group is
        // still reported as FAILED in the combined result.
        val commands = allCommands.filter { it.preparationError == null }
        val branches = clean.preparedGroups.map { it.group.branch }
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Pushing clean branches", true) {
            override fun run(indicator: ProgressIndicator) {
                val pushedResults = try {
                    if (commands.isEmpty()) {
                        emptyList()
                    } else {
                        val pushRunner = IntelliJGitPushRunner(project, repository, remote, cleanOptions, indicator)
                        val runner = CleanBranchPushRunner(pushRunner)
                        val coordinator = PushCoordinator(settings.state.continueOnError, runner)
                        coordinator.execute(commands) { indicator.isCanceled }
                    }
                } finally {
                    runCatching { clean.creator.deleteAllAnchorRefs(branches) }
                    runCatching { repository.update() }
                }
                val pushedByBranch = pushedResults.associateBy { it.command.branch }
                val results = allCommands.map { command ->
                    pushedByBranch[command.branch] ?: PushCommandResult(
                        command = command,
                        status = PushStatus.FAILED,
                        exitCode = null,
                        details = command.preparationError
                            ?: "Clean branch was not prepared and was not pushed.",
                    )
                }
                ApplicationManager.getApplication().invokeLater {
                    showResults(project, request.plan, results)
                }
            }

            override fun onCancel() {
                // The task can be cancelled before run() starts; clean the anchors.
                ApplicationManager.getApplication().executeOnPooledThread {
                    runCatching { clean.creator.deleteAllAnchorRefs(branches) }
                }
            }
        })
    }

    /** Best-effort cleanup when a prepared request cannot be started at all. */
    private fun releasePreparedAnchors(request: PushRequest) {
        val prepared = listOfNotNull(request.cleanRequest, request.rewrittenRequest)
        if (prepared.isEmpty()) return
        ApplicationManager.getApplication().executeOnPooledThread {
            prepared.forEach { entry ->
                runCatching { entry.creator.deleteAllAnchorRefs(entry.plan.groups.map { it.branch }) }
            }
        }
    }

    /**
     * Regular push with generated commits for the branches whose selected rows
     * had a Squash tick or an author edit. Those branches push their generated
     * tip; every other branch keeps its original commit and refspec. The user's
     * regular push options are used unchanged. A group that could not be
     * prepared (for example a merge conflict) is reported FAILED without
     * stopping the other branches, like a clean push. Temporary anchors are
     * removed in every exit path.
     */
    private fun startRewrittenNormalPush(
        project: Project,
        repository: GitRepository,
        remote: GitRemote,
        request: PushRequest,
        settings: CustomPushSettings,
        rewritten: CleanPushRequest,
    ) {
        val allCommands = GeneratedPushCommands.build(request.plan, rewritten.preparedGroups)
        val commands = GeneratedPushCommands.pushable(allCommands)
        val branches = rewritten.preparedGroups.map { it.group.branch }
        ProgressManager.getInstance().run(object : Task.Backgroundable(project, "Pushing commits", true) {
            override fun run(indicator: ProgressIndicator) {
                val pushedResults = try {
                    if (commands.isEmpty()) {
                        emptyList()
                    } else {
                        val pushRunner = IntelliJGitPushRunner(project, repository, remote, request.options, indicator)
                        val runner = CleanBranchPushRunner(pushRunner)
                        val coordinator = PushCoordinator(settings.state.continueOnError, runner)
                        coordinator.execute(commands) { indicator.isCanceled }
                    }
                } finally {
                    runCatching { rewritten.creator.deleteAllAnchorRefs(branches) }
                    runCatching { repository.update() }
                }
                val pushedByBranch = pushedResults.associateBy { it.command.branch }
                val results = allCommands.map { command ->
                    pushedByBranch[command.branch] ?: PushCommandResult(
                        command = command,
                        status = PushStatus.FAILED,
                        exitCode = null,
                        details = command.preparationError
                            ?: "Generated commits were not prepared and were not pushed.",
                    )
                }
                ApplicationManager.getApplication().invokeLater {
                    showResults(project, request.plan, results)
                }
            }

            override fun onCancel() {
                ApplicationManager.getApplication().executeOnPooledThread {
                    runCatching { rewritten.creator.deleteAllAnchorRefs(branches) }
                }
            }
        })
    }

    private fun showResults(project: Project, plan: PushPlan, results: List<PushCommandResult>) {
        val failures = results.filter { it.status != PushStatus.SUCCESS }
        val successes = results.filter { it.status == PushStatus.SUCCESS }
        val group = NotificationGroupManager.getInstance().getNotificationGroup("Custom Push")
        if (failures.isEmpty()) {
            val branches = successes.joinToString(", ") { it.command.branch }
            group.createNotification(
                "Custom Push",
                "Pushed ${successes.size} branch(es): $branches",
                NotificationType.INFORMATION,
            ).notify(project)
            return
        }

        val failedNames = results.filter { it.status == PushStatus.FAILED }.joinToString(", ") { it.command.branch }
        val skippedNames = results.filter { it.status == PushStatus.SKIPPED }.joinToString(", ") { it.command.branch }
        val cancelledNames = results.filter { it.status == PushStatus.CANCELLED }.joinToString(", ") { it.command.branch }
        val summary = buildString {
            append("Pushed ").append(successes.size).append(" of ").append(results.size).append(" branch(es).")
            if (failedNames.isNotEmpty()) append(" Failed: ").append(failedNames).append('.')
            if (skippedNames.isNotEmpty()) append(" Skipped: ").append(skippedNames).append('.')
            if (cancelledNames.isNotEmpty()) append(" Cancelled: ").append(cancelledNames).append('.')
        }
        group.createNotification("Custom Push", summary, NotificationType.ERROR).notify(project)
        PushResultDialog(project, plan, results).show()
    }
}

/** Fallback chooser when no file/repository is selected and several repositories exist. */
private class RepositoryChooserDialog(
    project: Project,
    private val repositories: List<GitRepository>,
) : DialogWrapper(project) {

    private val list = JBList(repositories.map { it.root.presentableUrl })

    init {
        title = "Select Git Repository"
        init()
        setSize(640, 320)
        list.selectedIndex = 0
    }

    override fun createCenterPanel(): JComponent {
        val scroll = JBScrollPane(list)
        scroll.preferredSize = Dimension(600, 220)
        return scroll
    }

    fun choose(): GitRepository? {
        if (!showAndGet()) return null
        return repositories.getOrNull(list.selectedIndex.coerceAtLeast(0))
    }
}
