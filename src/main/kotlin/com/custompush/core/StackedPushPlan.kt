package com.custompush.core

import java.util.Locale

/**
 * One MR in stack order. The branch is pushed to its own remote branch; its MR
 * target is the previous branch (or the base branch for the oldest group).
 */
data class StackedPushGroup(
    val group: PushGroup,
    val mergeRequestTarget: String,
)

/**
 * Stacked MR plan: groups are ordered oldest-to-newest, and each group's merge
 * request targets the previous group's branch (the oldest targets [baseBranch]).
 */
data class StackedPushPlan(
    val baseBranch: String,
    val groupsOldestFirst: List<StackedPushGroup>,
    val warnings: List<String>,
) {
    val isStackable: Boolean
        get() = groupsOldestFirst.isNotEmpty()

    /**
     * Push commands in stack order. Every command carries its own options so a
     * global `merge_request.target` cannot leak into a stacked MR, and so a
     * failure keeps the branch's MR target in the result summary.
     */
    fun toCommands(baseOptions: PushOptions): List<PushCommand> =
        groupsOldestFirst.map { stacked ->
            PushCommand(
                branch = stacked.group.branch,
                refspec = stacked.group.refspec,
                commitCount = stacked.group.commitCount,
                options = StackedPlanBuilder.optionsForGroup(baseOptions, stacked.mergeRequestTarget),
                mergeRequestTarget = stacked.mergeRequestTarget,
            )
        }
}

/**
 * Builds a stacked-MR plan from an existing push plan and the commit chain.
 *
 * Git still sends every ancestor when a branch is pushed. Stacking only makes
 * each MR's target the previous branch, so the MR diff is the group's commits
 * while the branch keeps its ancestry. No worktree, rebase or cherry-pick is
 * used, and no commit is rewritten.
 *
 * Ordering uses the index in the unpushed commit list (`git log --topo-order`,
 * newest first), so a larger index always means an older commit. Ordering by
 * index is therefore ordering by commit ancestry, not by branch name or date.
 */
object StackedPlanBuilder {

    fun build(
        plan: PushPlan,
        commitsNewestFirst: List<CommitInfo>,
        baseBranch: String,
    ): StackedPushPlan {
        val ordered = plan.groups.sortedByDescending { it.tipIndex }
        val warnings = mutableListOf<String>()
        if (ordered.isNotEmpty() && ordered.first().branch == baseBranch) {
            warnings += "The oldest group targets the base branch '$baseBranch', so its merge request " +
                "would have the same source and target. Assign a feature branch to the oldest commits."
        }
        addCoverageWarnings(ordered, commitsNewestFirst, baseBranch, warnings)
        val groups = ordered.mapIndexed { index, group ->
            val target = if (index == 0) baseBranch else ordered[index - 1].branch
            StackedPushGroup(group, target)
        }
        return StackedPushPlan(baseBranch, groups, warnings)
    }

    /**
     * A stacked MR can only show its own group when the commits between the
     * previous stack tip (exclusive) and this tip (inclusive) are exactly the
     * group's commits. Anything else is a non-contiguous group: the branch is
     * still pushed, but its MR diff cannot isolate the group without rewriting
     * history.
     */
    private fun addCoverageWarnings(
        ordered: List<PushGroup>,
        commitsNewestFirst: List<CommitInfo>,
        baseBranch: String,
        warnings: MutableList<String>,
    ) {
        for ((index, group) in ordered.withIndex()) {
            val target = if (index == 0) baseBranch else ordered[index - 1].branch
            val upperBound = if (index == 0) commitsNewestFirst.size else ordered[index - 1].tipIndex
            val mrRange = commitsNewestFirst.subList(
                group.tipIndex.coerceIn(0, commitsNewestFirst.size),
                upperBound.coerceIn(0, commitsNewestFirst.size),
            )
            val rangeHashes = mrRange.mapTo(LinkedHashSet()) { it.hash }
            val groupHashes = group.selectedCommits.mapTo(LinkedHashSet()) { it.hash }

            val extraInMr = mrRange.filter { it.hash !in groupHashes }
            val belowPrevious = group.selectedCommits.filter { it.hash !in rangeHashes }
            if (extraInMr.isEmpty() && belowPrevious.isEmpty()) continue

            val parts = mutableListOf<String>()
            if (extraInMr.isNotEmpty()) {
                parts += "${extraInMr.size} commit(s) not assigned to this group would appear in the MR diff: " +
                    summarize(extraInMr)
            }
            if (belowPrevious.isNotEmpty()) {
                parts += "${belowPrevious.size} selected commit(s) are older than the previous stack branch " +
                    "and would not appear in this MR: " + summarize(belowPrevious)
            }
            warnings += "Group '${group.branch}' (MR target '$target') is not a contiguous stack segment; " +
                parts.joinToString("; ") +
                ". Stacked MRs do not rewrite history, so this group cannot be isolated."
        }
    }

    private fun summarize(commits: List<CommitInfo>): String =
        commits.take(4).joinToString(", ") { "${it.shortHash} ${it.subject}" } +
            if (commits.size > 4) " and ${commits.size - 4} more" else ""

    /** Per-group options: the stack target overrides any global merge_request.target. */
    fun optionsForGroup(base: PushOptions, mergeRequestTarget: String): PushOptions {
        val values = base.pushOptionValues
            .filterNot { isMergeTargetOption(it) }
            .toMutableList()
        values += "merge_request.target=$mergeRequestTarget"
        return base.copy(
            pushOptionValues = values,
            otherArgs = withoutGlobalMergeTarget(base.otherArgs),
        )
    }

    fun hasGlobalMergeTarget(options: PushOptions): Boolean =
        options.pushOptionValues.any { isMergeTargetOption(it) } ||
            options.otherArgs.any { it.contains(MERGE_TARGET_PREFIX, ignoreCase = true) }

    private fun isMergeTargetOption(value: String): Boolean =
        value.trim().lowercase(Locale.ROOT).startsWith(MERGE_TARGET_PREFIX)

    /**
     * Drops free-form `-o merge_request.target=...`, `--push-option=...` and
     * `-o=...` entries. Other options keep their exact order and spelling.
     */
    private fun withoutGlobalMergeTarget(args: List<String>): List<String> {
        val result = mutableListOf<String>()
        var index = 0
        while (index < args.size) {
            val arg = args[index]
            val trimmed = arg.trim()
            if ((arg == "-o" || arg == "--push-option") &&
                args.getOrNull(index + 1)?.let { isMergeTargetOption(it) } == true
            ) {
                index += 2
                continue
            }
            val lower = trimmed.lowercase(Locale.ROOT)
            if (lower.startsWith("--push-option=$MERGE_TARGET_PREFIX") ||
                lower.startsWith("-o=$MERGE_TARGET_PREFIX")
            ) {
                index++
                continue
            }
            result += arg
            index++
        }
        return result
    }

    private const val MERGE_TARGET_PREFIX = "merge_request.target="
}
