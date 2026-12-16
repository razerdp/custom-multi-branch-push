package com.custompush.core

/** One placeholder offered by the branch-template chooser. */
data class BranchTemplatePlaceholder(
    val token: String,
    val description: String,
    val example: String,
)

/**
 * Catalogue and insertion helper for the placeholders understood by
 * [AutoBranchNaming.renderBranch]. The settings page offers the same list in
 * its placeholder picker so the UI can never drift from the renderer.
 */
object BranchTemplatePlaceholders {
    const val USER = "{user}"
    const val AUTHOR = "{author}"
    const val BASE_BRANCH = "{baseBranch}"
    const val GROUP = "{group}"
    const val SHORT_HASH = "{shortHash}"
    const val DATE = "{date}"

    val ALL: List<BranchTemplatePlaceholder> = listOf(
        BranchTemplatePlaceholder(
            token = USER,
            description = "Current Git user name (email prefix, then user)",
            example = "demo_user",
        ),
        BranchTemplatePlaceholder(
            token = AUTHOR,
            description = "Author of the newest commit in the group",
            example = "Demo Maintainer",
        ),
        BranchTemplatePlaceholder(
            token = BASE_BRANCH,
            description = "Current local branch name",
            example = "master",
        ),
        BranchTemplatePlaceholder(
            token = GROUP,
            description = "Ticket key from the first matching pattern (\"default\" for default branch)",
            example = "222591",
        ),
        BranchTemplatePlaceholder(
            token = SHORT_HASH,
            description = "Short hash of the newest commit in the group",
            example = "a1b2c3d",
        ),
        BranchTemplatePlaceholder(
            token = DATE,
            description = "Today's date as yyyyMMdd",
            example = "20261216",
        ),
    )

    data class Insertion(
        val text: String,
        val caret: Int,
    )

    /**
     * Inserts [token] at the caret or replaces the selected range. Positions
     * outside the text are clamped, and the returned caret sits right after
     * the inserted token.
     */
    fun insert(text: String, selectionStart: Int, selectionEnd: Int, token: String): Insertion {
        require(ALL.any { it.token == token }) { "Unknown branch template placeholder '$token'" }
        val start = minOf(selectionStart.coerceIn(0, text.length), selectionEnd.coerceIn(0, text.length))
        val end = maxOf(selectionStart.coerceIn(0, text.length), selectionEnd.coerceIn(0, text.length))
        val updated = text.substring(0, start) + token + text.substring(end)
        return Insertion(updated, start + token.length)
    }
}
