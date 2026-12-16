package com.custompush.git

import com.custompush.core.MergeRequestTitle
import com.custompush.core.PushAttemptResult
import com.custompush.core.PushCommand
import com.custompush.core.PushOptions
import com.custompush.core.PushRunner
import com.custompush.core.PushStatus
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import git4idea.commands.Git
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import git4idea.commands.GitStandardProgressAnalyzer
import git4idea.repo.GitRemote
import git4idea.repo.GitRepository

/**
 * Executes one `git push` per branch through Git4Idea. Authentication uses the
 * remote's push URLs, exactly like the platform push action.
 */
class IntelliJGitPushRunner(
    private val project: Project,
    private val repository: GitRepository,
    private val remote: GitRemote,
    private val options: PushOptions,
    private val indicator: ProgressIndicator,
) : PushRunner {

    override fun run(command: PushCommand, isCancelled: () -> Boolean): PushAttemptResult {
        if (isCancelled()) {
            return PushAttemptResult(PushStatus.CANCELLED, null, "Cancelled before the branch was pushed.")
        }
        val argv = try {
            MergeRequestTitle.applyDefault(options, command.mergeRequestTitle)
                .toArgv(remote.name, command.refspec)
        } catch (e: IllegalArgumentException) {
            return PushAttemptResult(PushStatus.FAILED, null, e.message ?: "Invalid push arguments.")
        }

        val handler = GitLineHandler(project, repository.root, GitCommand.PUSH)
        handler.setUrls(remote.pushUrls.ifEmpty { remote.urls })
        handler.setSilent(false)
        handler.setStdoutSuppressed(false)
        handler.addParameters(argv)
        handler.addLineListener(GitStandardProgressAnalyzer.createListener(indicator))
        indicator.text = "Pushing ${command.branch}"
        indicator.text2 = "${command.commitCount} commit(s)"

        val result = try {
            Git.getInstance().runCommand(handler)
        } catch (e: ProcessCanceledException) {
            return PushAttemptResult(PushStatus.CANCELLED, null, "Git push was cancelled.")
        } catch (t: Throwable) {
            return PushAttemptResult(PushStatus.FAILED, null, t.message ?: t.toString())
        }

        // GitCommandResult.cancelled() existed in 2025.2 but was removed in 2026.3.
        // Checking the task's indicator keeps the plugin binary compatible with both.
        if (result.success()) {
            return PushAttemptResult(PushStatus.SUCCESS, result.exitCode, result.outputAsJoinedString)
        }
        if (isCancelled()) {
            return PushAttemptResult(PushStatus.CANCELLED, result.exitCode, "Git push was cancelled.")
        }

        val details = buildString {
            append("git push exited with code ").append(result.exitCode)
            val error = result.errorOutputAsJoinedString.trim()
            if (error.isNotEmpty()) append('\n').append(error)
            val output = result.outputAsJoinedString.trim()
            if (output.isNotEmpty()) append('\n').append(output)
        }
        return PushAttemptResult(PushStatus.FAILED, result.exitCode, details)
    }
}
