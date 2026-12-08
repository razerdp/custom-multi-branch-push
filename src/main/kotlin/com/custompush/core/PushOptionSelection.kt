package com.custompush.core

/**
 * The push options as edited in the dialog before [PushOptions.fromUi] parses
 * the free-form text.
 *
 * Kept separate from [PushOptions] so the settings service can remember exactly
 * what the user saw (checkbox states, selected preset values and the raw
 * "Other options" text) without re-parsing the command line.
 */
data class PushOptionSelection(
    val pushTags: Boolean = false,
    val runGitHooks: Boolean = true,
    val forceWithLease: Boolean = false,
    /**
     * Non-target `-o` values. The merge-request target is kept separately in
     * [mrTarget] so the dialog can present it as one single-select control.
     */
    val pushOptionValues: List<String> = emptyList(),
    val otherOptionsText: String = "",
    /** The selected `merge_request.target` branch, or null for "None". */
    val mrTarget: String? = null,
) {
    /**
     * The effective target, preferring [mrTarget] over a target left in the
     * legacy [pushOptionValues] list (for settings written by earlier builds).
     */
    fun resolvedMrTarget(): String? {
        mrTarget?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return pushOptionValues.asReversed().firstNotNullOfOrNull { MrTargetReminder.targetInOption(it) }
    }

    /**
     * The exact list passed to `PushOptions.fromUi`: every non-target value in
     * order, then one canonical `merge_request.target=<branch>` when selected.
     */
    fun toPushOptionValues(): List<String> {
        val values = pushOptionValues.filter { MrTargetReminder.targetInOption(it) == null }
        val target = resolvedMrTarget() ?: return values
        return values + MrTargetReminder.optionFor(target)
    }
}
