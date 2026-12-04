package com.custompush.action

import com.custompush.core.PushCommand
import com.custompush.core.PushCommandResult
import com.custompush.core.PushCoordinator
import com.custompush.core.PushPlan
import com.custompush.core.PushStatus
import com.custompush.git.CustomPushException
import com.custompush.git.GitGateway
import com.custompush.git.GitSnapshot
import com.custompush.git.IntelliJGitPushRunner
import com.custompush.settings.CustomPushSettings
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
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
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

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repository = resolveRepository(project, e) ?: return
        openDialog(project, repository)
    }

    /** Opens the dialog for the first repository of the project (programmatic entry point). */
    fun openForProject(project: Project) {
        val repository = GitRepositoryManager.getInstance(project).repositories.firstOrNull() ?: return
        openDialog(project, repository)
    }

    private fun openDialog(project: Project, repository: GitRepository) {
        val gateway = GitGateway(project)
        val snapshot = try {
            ProgressManager.getInstance().runProcessWithProgressSynchronously(
                ThrowableComputable<GitSnapshot, RuntimeException> {
                    gateway.loadSnapshot(repository)
                },
                "Loading unpushed commits",
                false,
                project,
            )
        } catch (ex: CustomPushException) {
            Messages.showErrorDialog(project, ex.message ?: "Cannot read the Git repository.", "Custom Push")
            return
        } catch (ex: Exception) {
            Messages.showErrorDialog(project, ex.message ?: ex.toString(), "Custom Push")
            return
        }

        val settings = CustomPushSettings.getInstance()
        val dialog = CustomPushDialog(project, repository, snapshot, settings, gateway)
        if (!dialog.showAndGet()) return
        val request = dialog.pushRequest ?: return
        startPush(project, repository, snapshot, request, settings)
    }

    private fun resolveRepository(project: Project, e: AnActionEvent): GitRepository? {
        val manager = GitRepositoryManager.getInstance(project)
        val repositories = manager.repositories
        if (repositories.isEmpty()) {
            Messages.showErrorDialog(project, "No Git repository found in this project.", "Custom Push")
            return null
        }
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
            ?: e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.firstOrNull()
        val fromFile = file?.let { manager.getRepositoryForFile(it) }
        if (fromFile != null) return fromFile
        if (repositories.size == 1) return repositories.first()
        return RepositoryChooserDialog(project, repositories).choose()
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
            Messages.showErrorDialog(
                project,
                "Remote '${request.plan.remote}' is no longer configured for '${snapshot.repositoryName}'.",
                "Custom Push",
            )
            return
        }
        val commands = request.plan.groups.map {
            PushCommand(branch = it.branch, refspec = it.refspec, commitCount = it.commitCount)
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
