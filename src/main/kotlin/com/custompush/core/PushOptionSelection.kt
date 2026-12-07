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
    val pushOptionValues: List<String> = emptyList(),
    val otherOptionsText: String = "",
)
