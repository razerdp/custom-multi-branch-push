package com.custompush.core

/**
 * One clean branch to build: all selected commits of one target branch,
 * replayable on top of the remote base branch.
 *
 * @param branch remote branch the clean chain will be pushed to
 * @param commitsOldestFirst selected commits of that target, oldest first; the
 *        clean chain applies them in exactly this order
 */
data class CleanBranchGroup(
    val branch: String,
    val commitsOldestFirst: List<CommitInfo>,
) {
    val commitCount: Int
        get() = commitsOldestFirst.size
}

/**
 * Pure plan for one clean push run.
 *
 * @param remote remote name used for the base lookup and the pushes
 * @param baseBranch remote branch the clean chains are based on
 * @param groups one group per target branch, in the regular push-plan order
 */
data class CleanBranchPlan(
    val remote: String,
    val baseBranch: String,
    val groups: List<CleanBranchGroup>,
    val warnings: List<String>,
    val errors: List<String>,
)

/**
 * Turns a regular [PushPlan] into clean branch groups.
 *
 * Groups follow [PushPlan.groups] exactly (one per target branch), so commits
 * that share a target branch stay together: a ticket with a spec commit and a
 * fix commit becomes two clean commits on one clean branch.
 */
object CleanBranchPlanner {

    fun build(plan: PushPlan, baseBranch: String): CleanBranchPlan {
        val groups = plan.groups.map { group ->
            CleanBranchGroup(
                branch = group.branch,
                commitsOldestFirst = group.selectedCommits.reversed(),
            )
        }
        // Pushing a clean tip to the base branch itself would fast-forward the
        // base and there would be no source branch for an MR. Refuse it before
        // any object is created.
        val errors = groups
            .filter { it.branch == baseBranch }
            .map {
                "Clean branch target '${it.branch}' equals the base branch; " +
                    "choose a ticket branch instead."
            }
        return CleanBranchPlan(
            remote = plan.remote,
            baseBranch = baseBranch,
            groups = groups,
            warnings = emptyList(),
            errors = errors,
        )
    }
}
