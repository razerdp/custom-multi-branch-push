package com.custompush.ui

import com.custompush.core.PushCommandResult
import com.custompush.core.PushPlan
import com.custompush.core.PushStatus
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JTextArea

/**
 * Modal summary for partial pushes: every branch is listed with its real status,
 * so a failed or skipped branch is never presented as a success.
 */
class PushResultDialog(
    project: Project,
    plan: PushPlan,
    results: List<PushCommandResult>,
) : DialogWrapper(project) {

    private val textArea = JTextArea(buildText(plan, results)).apply {
        isEditable = false
        lineWrap = false
        font = JBUI.Fonts.label()
        border = JBUI.Borders.empty(8)
    }

    init {
        title = "Push Results"
        setOKButtonText("CLOSE")
        init()
        setSize(760, 420)
    }

    override fun createCenterPanel(): JComponent {
        val scroll = JBScrollPane(textArea)
        scroll.preferredSize = Dimension(720, 340)
        return scroll
    }

    private companion object {
        fun buildText(plan: PushPlan, results: List<PushCommandResult>): String {
            val groups = plan.groups.associateBy { it.branch }
            val successes = results.count { it.status == PushStatus.SUCCESS }
            val builder = StringBuilder()
            builder.append("Remote: ").append(plan.remote).append('\n')
            builder.append("Pushed ").append(successes).append(" of ")
                .append(results.size).append(" branch(es).\n")
            val chain = results.mapNotNull { result ->
                result.command.mergeRequestTarget?.let { target -> "${result.command.branch} -> $target" }
            }
            if (chain.isNotEmpty()) {
                builder.append("Stacked MR targets: ").append(chain.joinToString("; ")).append('\n')
            }
            builder.append('\n')
            for (result in results) {
                val group = groups[result.command.branch]
                val tip = group?.tip?.shortHash ?: "-"
                builder.append(result.command.branch)
                    .append("  [").append(statusText(result.status)).append("]")
                    .append("  tip ").append(tip)
                    .append("  ").append(result.command.commitCount).append(" selected commit(s)")
                result.command.mergeRequestTarget?.let { target ->
                    builder.append("  MR target: ").append(target)
                }
                builder.append('\n')
                if (result.command.refspec != group?.refspec) {
                    builder.append("  refspec: ").append(result.command.refspec).append('\n')
                }
                if (result.exitCode != null) {
                    builder.append("  exit code: ").append(result.exitCode).append('\n')
                }
                if (result.details.isNotBlank()) {
                    builder.append("  ").append(result.details.trim().replace("\n", "\n  ")).append('\n')
                }
                builder.append('\n')
            }
            return builder.toString()
        }

        fun statusText(status: PushStatus): String = when (status) {
            PushStatus.SUCCESS -> "PUSHED"
            PushStatus.FAILED -> "FAILED"
            PushStatus.SKIPPED -> "SKIPPED"
            PushStatus.CANCELLED -> "CANCELLED"
        }
    }
}
