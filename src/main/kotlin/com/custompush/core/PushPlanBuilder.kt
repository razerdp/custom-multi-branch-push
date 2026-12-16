package com.custompush.core

/**
 * Turns table selections into an ordered list of one-push-per-branch groups.
 *
 * This is where the hard Git truth is handled: if the tip of a group has
 * ancestors in the unpushed range that were not assigned to that group, those
 * commits will be sent to the branch as well, because Git cannot push a commit
 * without its ancestors. The plan reports those extra commits as warnings.
 */
object PushPlanBuilder {
    private const val MAX_WARNING_COMMITS = 6

    fun build(
        commitsNewestFirst: List<CommitInfo>,
        selectedHashes: Set<String>,
        targetByHash: Map<String, String>,
        remoteName: String,
        defaultBranch: String,
        /**
         * Branches that will be pushed from generated commits instead of the
         * original tip. Their ancestor warnings do not apply: the generated
         * chain starts at the base and contains only its own ticket commits.
         */
        rebuiltBranches: Set<String> = emptySet(),
    ): PushPlan {
        val errors = mutableListOf<String>()
        if (selectedHashes.isEmpty()) {
            errors += "Select at least one commit to push."
        }

        val indexedSelection = commitsNewestFirst.withIndex().filter { it.value.hash in selectedHashes }
        val targetByValidHash = LinkedHashMap<String, String>()

        for ((_, commit) in indexedSelection) {
            val rawTarget = targetByHash[commit.hash] ?: defaultBranch
            val raw = rawTarget.trim()
            if (raw.isEmpty()) {
                errors += "Commit ${commit.shortHash} has no target branch."
                continue
            }
            val normalized = BranchName.normalize(raw, remoteName)
            val problem = BranchName.validate(normalized)
            if (problem != null) {
                errors += "Commit ${commit.shortHash}: invalid target branch '$raw' ($problem)."
                continue
            }
            targetByValidHash[commit.hash] = normalized
        }

        val groups = indexedSelection
            .filter { targetByValidHash.containsKey(it.value.hash) }
            .groupBy { targetByValidHash.getValue(it.value.hash) }
            .toSortedMap()
            .map { (branch, entries) ->
                val sortedEntries = entries.sortedBy { it.index }
                val tipEntry = sortedEntries.first()
                val pushedRange = commitsNewestFirst.subList(tipEntry.index, commitsNewestFirst.size)
                val groupHashes = sortedEntries.map { it.value.hash }.toSet()
                PushGroup(
                    branch = branch,
                    tip = tipEntry.value,
                    tipIndex = tipEntry.index,
                    selectedCommits = sortedEntries.map { it.value },
                    pushedRangeCommits = pushedRange,
                    extraCommits = pushedRange.filter { it.hash !in groupHashes },
                )
            }

        val warnings = groups.filter { it.extraCommits.isNotEmpty() && it.branch !in rebuiltBranches }.map { group ->
            buildString {
                append("Branch '")
                append(group.branch)
                append("' will also receive ")
                append(group.extraCommits.size)
                append(" commit(s) that are not assigned to it: ")
                append(group.extraCommits.take(MAX_WARNING_COMMITS).joinToString(", ") {
                    "${it.shortHash} ${it.subject}"
                })
                if (group.extraCommits.size > MAX_WARNING_COMMITS) {
                    append(" and ")
                    append(group.extraCommits.size - MAX_WARNING_COMMITS)
                    append(" more")
                }
                append('.')
            }
        }

        return PushPlan(remoteName, groups, warnings, errors)
    }
}
