package com.custompush.git

import com.custompush.core.PushCommand
import com.custompush.core.PushPlan

/**
 * Builds the per-branch commands of a regular push that also contains rebuilt
 * groups (squash / author edits).
 *
 * Every branch of the original [PushPlan] keeps its plan order. A branch with a
 * prepared generated group pushes that group's generated tip instead of the
 * original commit; every other branch keeps its original refspec and tip. A
 * group that was not prepared ready becomes a FAILED result without running
 * git and is kept out of the serial command list so it cannot block the other
 * branches (the same rule as clean pushes).
 */
object GeneratedPushCommands {
    private val ZERO_OID: String = "0".repeat(40)

    fun build(plan: PushPlan, preparedGroups: List<PreparedCleanGroup>): List<PushCommand> {
        val preparedByBranch = preparedGroups.associateBy { it.group.branch }
        return plan.groups.map { group ->
            val prepared = preparedByBranch[group.branch]
            if (prepared == null) {
                PushCommand(
                    branch = group.branch,
                    refspec = group.refspec,
                    commitCount = group.commitCount,
                    mergeRequestTitle = group.tip.subject,
                )
            } else {
                PushCommand(
                    branch = group.branch,
                    refspec = (prepared.cleanTip ?: ZERO_OID) + ":refs/heads/" + group.branch,
                    commitCount = group.commitCount,
                    cleanTip = prepared.cleanTip,
                    preparationError = if (prepared.status == CleanGroupStatus.READY) {
                        null
                    } else {
                        prepared.message.ifBlank { "Generated commits were not prepared (${prepared.status})." }
                    },
                    mergeRequestTitle = group.tip.subject,
                )
            }
        }
    }

    /** Commands that may run git; unprepared groups are reported separately. */
    fun pushable(commands: List<PushCommand>): List<PushCommand> = commands.filter { it.preparationError == null }
}
