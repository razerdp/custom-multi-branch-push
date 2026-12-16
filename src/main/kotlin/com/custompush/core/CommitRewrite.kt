package com.custompush.core

/** Git author identity written into a generated commit. */
data class GitAuthor(
    val name: String,
    val email: String,
) {
    val display: String
        get() = AuthorText.format(this)
}

/**
 * Parses and formats the single-line author text used by the commit table.
 * The accepted form is `Name <email>`; both parts are required.
 */
object AuthorText {
    private val PATTERN = Regex("^\\s*([^<>\\r\\n]+?)\\s*<([^<>\\s]+)>\\s*$")

    fun format(name: String, email: String): String = "$name <$email>"

    fun format(author: GitAuthor): String = format(author.name, author.email)

    /** Returns the parsed author, or null when the text is not `Name <email>`. */
    fun parse(raw: String): GitAuthor? {
        val match = PATTERN.matchEntire(raw.trim()) ?: return null
        val name = match.groupValues[1].trim()
        val email = match.groupValues[2].trim()
        if (name.isEmpty() || email.isEmpty()) return null
        if (name.any { it.code < 0x20 || it.code == 0x7F }) return null
        if (email.any { it.code <= 0x20 || it.code == 0x7F }) return null
        return GitAuthor(name, email)
    }

    /** Human readable problem, or null when [raw] is a valid author. */
    fun validate(raw: String): String? =
        if (parse(raw) != null) null else "Author must be written as 'Name <email>'"
}

/**
 * Per-commit choices made in the push dialog that require generated commits
 * instead of pushing the original commits unchanged.
 */
data class RewriteChoices(
    val squashHashes: Set<String> = emptySet(),
    val authorOverrides: Map<String, GitAuthor> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = squashHashes.isEmpty() && authorOverrides.isEmpty()

    fun affects(commitHash: String): Boolean =
        commitHash in squashHashes || commitHash in authorOverrides
}

/**
 * Decides which target branches of a regular push need generated commits.
 *
 * Clean branches rebuild every group anyway; this planner is for the regular
 * push mode, where only groups containing a squash tick or an author edit are
 * rebuilt and all other groups keep pushing their original commits.
 */
object RebuildPlanner {
    fun branchesToRebuild(plan: PushPlan, choices: RewriteChoices): Set<String> {
        if (choices.isEmpty) return emptySet()
        return plan.groups
            .filter { group -> group.selectedCommits.any { choices.affects(it.hash) } }
            .map { it.branch }
            .toSet()
    }
}
