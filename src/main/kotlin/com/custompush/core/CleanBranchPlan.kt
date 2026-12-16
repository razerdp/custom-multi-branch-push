package com.custompush.core

/**
 * One clean branch to build: all selected commits of one target branch,
 * replayable on top of the remote base branch.
 *
 * @param branch remote branch the clean chain will be pushed to
 * @param commitsOldestFirst selected commits of that target, oldest first; the
 *        clean chain applies them in exactly this order
 * @param squashHashes original commit hashes whose row has Squash ticked
 * @param authorOverrides edited authors by original commit hash; commits without
 *        an entry keep their original author
 */
data class CleanBranchGroup(
    val branch: String,
    val commitsOldestFirst: List<CommitInfo>,
    val squashHashes: Set<String> = emptySet(),
    val authorOverrides: Map<String, GitAuthor> = emptyMap(),
) {
    val commitCount: Int
        get() = commitsOldestFirst.size

    /** How many commits this group produces after squash runs are applied. */
    val generatedCommitCount: Int
        get() = rewriteUnits().size

    /**
     * Splits the ticket's commits into the generated commits they produce:
     * every contiguous run of ticked commits becomes one squashed unit; every
     * unticked commit stays a single unit in its original order.
     */
    fun rewriteUnits(): List<RewriteUnit> {
        val units = mutableListOf<RewriteUnit>()
        val run = mutableListOf<CommitInfo>()
        fun flushRun() {
            if (run.isNotEmpty()) {
                units += RewriteUnit(run.toList(), squashed = true)
                run.clear()
            }
        }
        for (commit in commitsOldestFirst) {
            if (commit.hash in squashHashes) {
                run += commit
            } else {
                flushRun()
                units += RewriteUnit(listOf(commit), squashed = false)
            }
        }
        flushRun()
        return units
    }
}

/**
 * One generated commit produced from one or more original commits.
 *
 * @param commits original commits, oldest first; for a squashed unit they are
 *        folded into one generated commit
 * @param squashed true when the original commits had their Squash box ticked;
 *        a single ticked commit stays one commit but is still rebuilt
 */
data class RewriteUnit(
    val commits: List<CommitInfo>,
    val squashed: Boolean,
) {
    val newest: CommitInfo
        get() = commits.last()

    val isCombinedRun: Boolean
        get() = squashed && commits.size > 1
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
 * fix commit becomes two clean commits on one clean branch, or one squashed
 * commit when both rows are ticked for squash.
 */
object CleanBranchPlanner {

    fun build(
        plan: PushPlan,
        baseBranch: String,
        squashHashes: Set<String> = emptySet(),
        authorOverrides: Map<String, GitAuthor> = emptyMap(),
        /** Optional restriction used by regular pushes that rebuild only some branches. */
        onlyBranches: Set<String>? = null,
        /** Clean mode refuses to push to the base itself; regular mode may allow it. */
        forbidBaseTarget: Boolean = true,
    ): CleanBranchPlan {
        val groups = plan.groups
            .filter { onlyBranches == null || it.branch in onlyBranches }
            .map { group ->
                val hashes = group.selectedCommits.map { it.hash }.toSet()
                CleanBranchGroup(
                    branch = group.branch,
                    commitsOldestFirst = group.selectedCommits.reversed(),
                    squashHashes = squashHashes.intersect(hashes),
                    authorOverrides = authorOverrides.filterKeys { it in hashes },
                )
            }
        // Pushing a clean tip to the base branch itself would fast-forward the
        // base and there would be no source branch for an MR. Refuse it before
        // any object is created.
        val errors = if (!forbidBaseTarget) {
            emptyList()
        } else {
            groups
                .filter { it.branch == baseBranch }
                .map {
                    "Clean branch target '${it.branch}' equals the base branch; " +
                        "choose a ticket branch instead."
                }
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
