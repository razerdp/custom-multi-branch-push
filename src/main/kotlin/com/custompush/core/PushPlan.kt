package com.custompush.core

/**
 * One target branch to push to.
 *
 * @param tip newest selected commit of this group; the refspec points at it
 * @param tipIndex index of the tip in the newest-first commit list
 * @param selectedCommits commits selected for this branch, newest first
 * @param pushedRangeCommits all commits from the tip to the oldest listed commit;
 *        Git sends these (and earlier history) when the branch is pushed
 * @param extraCommits pushedRangeCommits that are not part of selectedCommits
 */
data class PushGroup(
    val branch: String,
    val tip: CommitInfo,
    val tipIndex: Int,
    val selectedCommits: List<CommitInfo>,
    val pushedRangeCommits: List<CommitInfo>,
    val extraCommits: List<CommitInfo>,
) {
    val refspec: String
        get() = "${tip.hash}:refs/heads/$branch"

    val commitCount: Int
        get() = selectedCommits.size
}

/**
 * Pure plan and its validation problems.
 */
data class PushPlan(
    val remote: String,
    val groups: List<PushGroup>,
    val warnings: List<String>,
    val errors: List<String>,
) {
    val isPushable: Boolean
        get() = errors.isEmpty() && groups.isNotEmpty()
}
