package com.custompush.ui

import com.custompush.core.CommitFileChange
import com.custompush.core.CommitInfo
import com.custompush.git.FileContentResult
import com.custompush.git.GitGateway
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.FileTypes
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import git4idea.repo.GitRepository

/** Opens the native IntelliJ diff viewer for one changed file of a commit. */
class FileDiffOpener(
    private val project: Project,
    private val repository: GitRepository,
    private val gateway: GitGateway,
) {
    fun open(commit: CommitInfo, change: CommitFileChange) {
        ApplicationManager.getApplication().executeOnPooledThread {
            val oldContent = if (change.status == 'A') {
                FileContentResult.Text("")
            } else {
                gateway.readFileContent(
                    repository,
                    "${commit.hash}^",
                    change.oldPath ?: change.path,
                    missingAsEmpty = true,
                )
            }
            val newContent = if (change.status == 'D') {
                FileContentResult.Text("")
            } else {
                gateway.readFileContent(repository, commit.hash, change.path)
            }
            ApplicationManager.getApplication().invokeLater({
                val unavailable = (oldContent as? FileContentResult.Unavailable)
                    ?: (newContent as? FileContentResult.Unavailable)
                if (unavailable != null) {
                    Messages.showInfoMessage(project, unavailable.message, "Show Diff")
                    return@invokeLater
                }
                showDiff(
                    commit,
                    change,
                    (oldContent as FileContentResult.Text).text,
                    (newContent as FileContentResult.Text).text,
                )
            }, ModalityState.any())
        }
    }

    private fun showDiff(
        commit: CommitInfo,
        change: CommitFileChange,
        oldText: String,
        newText: String,
    ) {
        val fileName = change.path.substringAfterLast('/').ifEmpty { change.path }
        val fileType: FileType = runCatching {
            val detected = FileTypeManager.getInstance().getFileTypeByFileName(fileName)
            if (detected == FileTypes.UNKNOWN) PlainTextFileType.INSTANCE else detected
        }.getOrDefault(PlainTextFileType.INSTANCE)

        val factory = DiffContentFactory.getInstance()
        val left = if (change.status == 'A') factory.createEmpty() else factory.create(project, oldText, fileType)
        val right = if (change.status == 'D') factory.createEmpty() else factory.create(project, newText, fileType)
        val title = "${change.path} (${commit.shortHash}^..${commit.shortHash})"
        val request = SimpleDiffRequest(title, left, right, "before", "after")
        DiffManager.getInstance().showDiff(project, request, DiffDialogHints.MODAL)
    }
}
