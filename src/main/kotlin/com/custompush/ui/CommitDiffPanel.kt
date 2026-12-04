package com.custompush.ui

import com.custompush.core.CommitFileChange
import com.custompush.core.CommitInfo
import com.custompush.git.FileContentResult
import com.custompush.git.GitGateway
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.DiffRequestPanel
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.FileTypes
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import git4idea.repo.GitRepository
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.SwingConstants

/**
 * Right side of the dialog: the changed files of the selected commit on top and
 * an embedded platform diff viewer below.
 *
 * Git reads happen on a pooled thread; a generation token discards results that
 * belong to a commit/file the user has already moved away from. Swing and
 * [DiffRequestPanel.setRequest] are only touched on EDT.
 */
class CommitDiffPanel(
    private val project: Project,
    parentDisposable: Disposable,
    private val repository: GitRepository,
    private val gateway: GitGateway,
) {
    private val fileModel = DefaultListModel<CommitFileChange>()
    private val fileList = JBList(fileModel)
    private val messageLabel = JBLabel("", SwingConstants.CENTER)
    private val cards = JPanel(CardLayout())
    private val diffPanel: DiffRequestPanel =
        DiffManager.getInstance().createRequestPanel(project, parentDisposable, null)

    private var commitToken = 0
    private var diffToken = 0
    private var currentCommit: CommitInfo? = null

    val component: JComponent

    init {
        fileList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        fileList.cellRenderer = FileCellRenderer()
        fileList.addListSelectionListener { event ->
            if (!event.valueIsAdjusting) requestDiffForSelection()
        }

        cards.add(diffPanel.component, CARD_DIFF)
        cards.add(messageLabel, CARD_MESSAGE)
        messageLabel.border = JBUI.Borders.empty(12)

        val splitter = JBSplitter(true, 0.30f)
        splitter.firstComponent = JBScrollPane(fileList)
        splitter.secondComponent = cards
        component = splitter
        showMessage("Select a commit to see its changes.")
    }

    fun setCommit(commit: CommitInfo?) {
        currentCommit = commit
        commitToken += 1
        diffToken += 1
        val token = commitToken
        fileModel.clear()

        if (commit == null) {
            showMessage("No commit selected.")
            return
        }
        showMessage("Loading changes of ${commit.shortHash} ...")

        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { gateway.readCommitFiles(repository, commit) }
            // ModalityState.any() is essential: this dialog is modal, and the
            // default non-modal invokeLater is deferred until the dialog closes.
            ApplicationManager.getApplication().invokeLater({
                if (token != commitToken || currentCommit?.hash != commit.hash) return@invokeLater
                val files = result.getOrNull()
                if (files == null) {
                    showMessage("Cannot load changes: ${result.exceptionOrNull()?.message ?: "unknown error"}")
                    return@invokeLater
                }
                fileModel.clear()
                files.files.forEach { fileModel.addElement(it) }
                if (files.files.isEmpty()) {
                    showMessage(files.message ?: "No file changes.")
                } else {
                    // Force a selection event even when the previous index was already 0.
                    fileList.selectedIndex = -1
                    fileList.selectedIndex = 0
                    if (fileList.selectedValue == null) requestDiff(files.files.first(), token)
                }
            }, ModalityState.any())
        }
    }

    fun dispose() {
        diffPanel.dispose()
    }

    private fun requestDiffForSelection() {
        val commit = currentCommit ?: return
        val change = fileList.selectedValue ?: return
        requestDiff(change, commitToken, commit)
    }

    private fun requestDiff(
        change: CommitFileChange,
        token: Int,
        commit: CommitInfo? = currentCommit,
    ) {
        if (commit == null) return
        val myDiffToken = ++diffToken
        showMessage("Loading diff of ${change.path} ...")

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
                if (myDiffToken != diffToken || token != commitToken) return@invokeLater
                if (currentCommit?.hash != commit.hash) return@invokeLater

                val unavailable = (oldContent as? FileContentResult.Unavailable)
                    ?: (newContent as? FileContentResult.Unavailable)
                if (unavailable != null) {
                    showMessage(unavailable.message)
                    return@invokeLater
                }
                showDiff(
                    change,
                    commit.shortHash,
                    (oldContent as FileContentResult.Text).text,
                    (newContent as FileContentResult.Text).text,
                )
            }, ModalityState.any())
        }
    }

    private fun showDiff(change: CommitFileChange, shortHash: String, oldText: String, newText: String) {
        val fileName = change.path.substringAfterLast('/').ifEmpty { change.path }
        val fileType: FileType = runCatching {
            val detected = FileTypeManager.getInstance().getFileTypeByFileName(fileName)
            if (detected == FileTypes.UNKNOWN) PlainTextFileType.INSTANCE else detected
        }.getOrDefault(PlainTextFileType.INSTANCE)

        val factory = DiffContentFactory.getInstance()
        val left = if (change.status == 'A') {
            factory.createEmpty()
        } else {
            factory.create(project, oldText, fileType)
        }
        val right = if (change.status == 'D') {
            factory.createEmpty()
        } else {
            factory.create(project, newText, fileType)
        }
        val title = "${change.path} ($shortHash^..$shortHash)"
        diffPanel.setRequest(SimpleDiffRequest(title, left, right, "before", "after"))
        (cards.layout as CardLayout).show(cards, CARD_DIFF)
    }

    private fun showMessage(message: String) {
        messageLabel.text = "<html><body style='width: 260px'>${escapeHtml(message)}</body></html>"
        (cards.layout as CardLayout).show(cards, CARD_MESSAGE)
    }

    private class FileCellRenderer : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(
            list: JList<*>?,
            value: Any?,
            index: Int,
            isSelected: Boolean,
            cellHasFocus: Boolean,
        ): Component {
            val label = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus) as JLabel
            val change = value as? CommitFileChange
            if (change != null) {
                val old = change.oldPath?.let { " (from $it)" }.orEmpty()
                label.text = "${change.statusLabel}: ${change.path}$old"
                label.border = JBUI.Borders.empty(2, 4)
                toolTipText = "${change.statusLabel}: ${change.oldPath ?: ""} -> ${change.path}"
            }
            return label
        }
    }

    private companion object {
        const val CARD_DIFF = "diff"
        const val CARD_MESSAGE = "message"

        fun escapeHtml(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
