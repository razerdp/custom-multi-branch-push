package com.custompush.ui

import com.custompush.core.ChangeStatus
import com.custompush.core.ChangeTree
import com.custompush.core.ChangeTreeNode
import com.custompush.core.CommitFileChange
import com.custompush.core.CommitFileTreeBuilder
import com.custompush.core.CommitInfo
import com.custompush.git.CommitFiles
import com.custompush.git.GitGateway
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.FileStatus
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.tree.TreeUtil
import git4idea.repo.GitRepository
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.FlowLayout
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.KeyStroke
import javax.swing.SwingConstants
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreeSelectionModel

/**
 * Right side of the push dialog: changed files of the focused commit as a
 * directory tree. No diff content is loaded here. Double-click, Ctrl+D or the
 * toolbar opens the native IntelliJ diff viewer on demand.
 */
class CommitChangeTreePanel(
    private val project: Project,
    private val repository: GitRepository,
    private val gateway: GitGateway,
) {
    private val opener = FileDiffOpener(project, repository, gateway)
    private val generation = RequestGeneration()
    private val cache = HashMap<String, CommitFiles>()
    private var currentCommit: CommitInfo? = null

    private val headerLabel = JBLabel("")
    private val messageLabel = JBLabel("", SwingConstants.CENTER)
    private val cards = JPanel(CardLayout())
    private val tree = Tree(DefaultTreeModel(DefaultMutableTreeNode())).apply {
        isRootVisible = false
        showsRootHandles = true
        rowHeight = 22
        selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        cellRenderer = ChangeTreeRenderer()
    }
    private val showDiffButton = JButton("Show Diff", AllIcons.Actions.Diff).apply {
        isFocusable = false
        toolTipText = "Show the selected file in the native diff viewer"
        isEnabled = false
        addActionListener { showSelectedDiff() }
    }
    private val expandButton = JButton(AllIcons.Actions.Expandall).apply {
        isFocusable = false
        toolTipText = "Expand All"
        addActionListener { TreeUtil.expandAll(tree) }
    }
    private val collapseButton = JButton(AllIcons.Actions.Collapseall).apply {
        isFocusable = false
        toolTipText = "Collapse All"
        addActionListener { TreeUtil.collapseAll(tree, 0) }
    }

    val component: JComponent

    init {
        messageLabel.border = JBUI.Borders.empty(12)
        cards.add(JBScrollPane(tree), CARD_TREE)
        cards.add(messageLabel, CARD_MESSAGE)
        showMessage("No commit selected.")

        val toolbar = JPanel(FlowLayout(FlowLayout.LEFT, 2, 0)).apply {
            add(showDiffButton)
            add(expandButton)
            add(collapseButton)
        }
        val top = JPanel(BorderLayout(0, 4)).apply {
            add(toolbar, BorderLayout.NORTH)
            add(headerLabel, BorderLayout.CENTER)
            border = JBUI.Borders.emptyBottom(4)
        }
        component = JPanel(BorderLayout(0, 2)).apply {
            add(top, BorderLayout.NORTH)
            add(cards, BorderLayout.CENTER)
        }

        tree.selectionModel.addTreeSelectionListener {
            showDiffButton.isEnabled = selectedFile() != null
        }
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) {
                    val path = tree.getPathForLocation(e.x, e.y) ?: return
                    tree.selectionPath = path
                    if (selectedFile() != null) showSelectedDiff()
                }
            }

            override fun mousePressed(e: MouseEvent) = maybeShowPopup(e)
            override fun mouseReleased(e: MouseEvent) = maybeShowPopup(e)

            private fun maybeShowPopup(e: MouseEvent) {
                if (!e.isPopupTrigger) return
                val path = tree.getPathForLocation(e.x, e.y) ?: return
                tree.selectionPath = path
                val popup = JPopupMenu()
                popup.add(JMenuItem("Show Diff").apply {
                    isEnabled = selectedFile() != null
                    addActionListener { showSelectedDiff() }
                })
                popup.show(tree, e.x, e.y)
            }
        })
        tree.inputMap.put(
            KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK),
            "showSelectedDiff",
        )
        tree.actionMap.put("showSelectedDiff", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent?) = showSelectedDiff()
        })
    }

    /** Selects the commit whose changed files should be shown. */
    fun setCommit(commit: CommitInfo?) {
        currentCommit = commit
        showDiffButton.isEnabled = false
        val token = generation.next()
        if (commit == null) {
            headerLabel.text = ""
            showMessage("No commit selected.")
            return
        }

        val cached = cache[commit.hash]
        if (cached != null) {
            render(commit, cached, token)
            return
        }

        headerLabel.text = "<html><b>Files in ${escape(commit.shortHash)}</b> &nbsp; Loading changed files...</html>"
        showMessage("Loading changed files...")
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = runCatching { gateway.readCommitFiles(repository, commit) }
            ApplicationManager.getApplication().invokeLater({
                if (!generation.isCurrent(token) || currentCommit?.hash != commit.hash) return@invokeLater
                val files = result.getOrNull()
                if (files == null) {
                    headerLabel.text = "<html><b>Files in ${escape(commit.shortHash)}</b></html>"
                    showMessage("Cannot load changed files: ${result.exceptionOrNull()?.message ?: "unknown error"}")
                    return@invokeLater
                }
                cache[commit.hash] = files
                render(commit, files, token)
            }, ModalityState.any())
        }
    }

    private fun render(commit: CommitInfo, files: CommitFiles, token: Int) {
        if (!generation.isCurrent(token) || currentCommit?.hash != commit.hash) return
        if (files.files.isEmpty()) {
            headerLabel.text = "<html><b>Files in ${escape(commit.shortHash)}</b> &nbsp; No file changes</html>"
            showMessage(files.message ?: "No file changes.")
            return
        }
        val treeData = CommitFileTreeBuilder.build(files.files)
        headerLabel.text = summaryHtml(commit, treeData)
        setTreeModel(treeData)
        showCard(CARD_TREE)
    }

    private fun setTreeModel(treeData: ChangeTree) {
        val root = DefaultMutableTreeNode()
        fun addNode(node: ChangeTreeNode, parent: DefaultMutableTreeNode) {
            val child = DefaultMutableTreeNode(node)
            parent.add(child)
            node.children.forEach { addNode(it, child) }
        }
        treeData.roots.forEach { addNode(it, root) }
        tree.model = DefaultTreeModel(root)
        TreeUtil.expandAll(tree)
        tree.selectionModel.clearSelection()
        showDiffButton.isEnabled = false
    }

    private fun summaryHtml(commit: CommitInfo, tree: ChangeTree): String {
        val summary = tree.summary
        val total = "${summary.total} file${if (summary.total == 1) "" else "s"}"
        val categories = mutableListOf<String>()
        if (summary.added > 0) categories += colored("${summary.added} added", FileStatus.ADDED)
        if (summary.renamed > 0) categories += colored("${summary.renamed} renamed", FileStatus.MODIFIED)
        if (summary.copied > 0) categories += colored("${summary.copied} copied", FileStatus.MODIFIED)
        if (summary.modified > 0) categories += colored("${summary.modified} modified", FileStatus.MODIFIED)
        if (summary.deleted > 0) categories += colored("${summary.deleted} deleted", FileStatus.DELETED)
        val detail = if (categories.isEmpty()) "" else " · " + categories.joinToString(" / ")
        return "<html><b>Files in ${escape(commit.shortHash)}</b> &nbsp; $total$detail</html>"
    }

    private fun colored(text: String, status: FileStatus): String {
        val hex = String.format("%06X", (status.color?.rgb ?: 0) and 0xFFFFFF)
        return "<font color=\"#$hex\">${escape(text)}</font>"
    }

    private fun selectedFile(): CommitFileChange? {
        val node = tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode ?: return null
        val data = node.userObject as? ChangeTreeNode ?: return null
        return if (data.directory) null else data.change
    }

    private fun showSelectedDiff() {
        val commit = currentCommit ?: return
        val change = selectedFile() ?: return
        opener.open(commit, change)
    }

    private fun showMessage(text: String) {
        messageLabel.text = "<html><body style='width: 260px'>${escape(text)}</body></html>"
        showCard(CARD_MESSAGE)
    }

    private fun showCard(card: String) {
        (cards.layout as CardLayout).show(cards, card)
    }

    private inner class ChangeTreeRenderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(
            tree: javax.swing.JTree,
            value: Any?,
            selected: Boolean,
            expanded: Boolean,
            leaf: Boolean,
            row: Int,
            hasFocus: Boolean,
        ) {
            val node = (value as? DefaultMutableTreeNode)?.userObject as? ChangeTreeNode ?: return
            if (node.directory) {
                icon = AllIcons.Nodes.Folder
                append(node.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                append(
                    "  ${node.fileCount} file${if (node.fileCount == 1) "" else "s"}",
                    SimpleTextAttributes.GRAYED_ATTRIBUTES,
                )
                toolTipText = node.path
            } else {
                val change = node.change ?: return
                val status = ChangeStatusMapping.fileStatus(change)
                icon = ChangeStatusMapping.icon(change)
                append(
                    node.name,
                    SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, status.color),
                )
                val suffix = buildString {
                    if (change.oldPath != null) append("  from ${change.oldPath}")
                    if (change.status != 'M' && change.status != 'A' && change.status != 'D') {
                        append("  ${ChangeStatus.label(change.status)}")
                    }
                }
                if (suffix.isNotEmpty()) append(suffix, SimpleTextAttributes.GRAYED_ATTRIBUTES)
                toolTipText = "${ChangeStatus.label(change.status)}: " +
                    (change.oldPath?.let { "$it -> ${change.path}" } ?: change.path)
            }
        }
    }

    private companion object {
        const val CARD_TREE = "tree"
        const val CARD_MESSAGE = "message"

        fun escape(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
