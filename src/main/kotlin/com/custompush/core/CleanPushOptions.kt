package com.custompush.core

/**
 * Push option rewriting and validation for clean branch pushes.
 *
 * A clean branch always targets the remote base branch and always asks GitLab
 * for a merge request, so the MR target can never inherit the previous target
 * branch of the ticket. Squash is requested as well, keeping one reviewable
 * MR per ticket.
 *
 * Clean mode only accepts the dedicated checkboxes for tags, hooks and
 * force-with-lease; the free-form field is limited to `-o` / `--push-option`
 * values. This keeps the actual push restricted to the approved clean refspec.
 */
object CleanPushOptions {
    private const val TARGET_KEY = "merge_request.target"
    private const val TARGET_PROJECT_KEY = "merge_request.target_project"
    private const val CREATE_KEY = "merge_request.create"
    private const val SQUASH_KEY = "merge_request.squash"

    private const val PUSH_OPTION = "--push-option"
    private const val SHORT_PUSH_OPTION = "-o"

    /** GitLab accepts `mr.*` as an alias of `merge_request.*`. */
    private val OWNED_KEYS = setOf(
        TARGET_KEY,
        "mr.target",
        TARGET_PROJECT_KEY,
        "mr.target_project",
        CREATE_KEY,
        "mr.create",
        SQUASH_KEY,
        "mr.squash",
    )

    /**
     * Returns [base] with every owned MR option removed and canonical
     * `merge_request.create`, `merge_request.squash` and
     * `merge_request.target=<baseBranch>` options in place. All other options
     * keep their order.
     *
     * @throws IllegalArgumentException when free-form arguments are not plain
     *         push options; clean mode must not expand or alter the pushed refs.
     */
    fun forCleanBranch(base: PushOptions, baseBranch: String): PushOptions {
        validateCleanOptions(base)?.let { throw IllegalArgumentException(it) }
        val values = base.pushOptionValues
            .filterNot { isOwnedOption(it) }
            .toMutableList()
        values += CREATE_KEY
        values += SQUASH_KEY
        values += "$TARGET_KEY=$baseBranch"
        return base.copy(
            pushOptionValues = values,
            otherArgs = withoutOwnedArgs(base.otherArgs),
        )
    }

    /** True when any push option (dedicated list or free-form args) sets an MR target. */
    fun hasTargetOption(options: PushOptions): Boolean =
        options.pushOptionValues.any { isTargetOption(it) } ||
            otherArgsContainTarget(options.otherArgs)

    /**
     * Clean mode uses the dedicated Push tags / Run Git hooks / Force with lease
     * checkboxes. Tags are refused because they can publish the original ticket
     * history outside the approved clean refspec; free-form args must be push
     * options only (no `--dry-run`, `-f`, `--tags`, positional refs, ...).
     */
    fun validateCleanOptions(options: PushOptions): String? {
        if (options.pushTags) {
            return "Clean branches do not push tags. Untick 'Push tags' and try again."
        }
        return validateCleanArgs(options.otherArgs)
    }

    /**
     * Regular pushes that generate squash/author commits keep the user's own
     * options (MR target, tags, hooks, lease, ...), but free-form arguments are
     * still limited to push options so they cannot add another refspec and push
     * the original commits beside the generated ones.
     */
    fun validateGeneratedPushArgs(options: PushOptions): String? =
        validatePushOptionOnlyArgs(options.otherArgs, "when commits are generated")

    private fun validateCleanArgs(args: List<String>): String? =
        validatePushOptionOnlyArgs(args, "in clean mode")

    private fun validatePushOptionOnlyArgs(args: List<String>, context: String): String? {
        var index = 0
        while (index < args.size) {
            val arg = args[index].trim()
            when {
                arg == SHORT_PUSH_OPTION || arg == PUSH_OPTION -> {
                    val next = args.getOrNull(index + 1)
                    if (next == null || next.isBlank()) {
                        return "'$arg' must be followed by a push option value $context."
                    }
                    index += 2
                }
                arg.startsWith("$PUSH_OPTION=") || arg.startsWith("$SHORT_PUSH_OPTION=") -> {
                    if (arg.substringAfter('=').isBlank()) {
                        return "'$arg' must contain a push option value $context."
                    }
                    index += 1
                }
                arg.startsWith(SHORT_PUSH_OPTION) && arg.length > SHORT_PUSH_OPTION.length &&
                    !arg.startsWith("$SHORT_PUSH_OPTION=") -> {
                    // Git accepts -oVALUE as an attached push option.
                    index += 1
                }
                else -> return "'$arg' is not allowed $context. " +
                    "Use the checkboxes or a -o/--push-option value."
            }
        }
        return null
    }

    /** True when [value] is one of the MR keys clean mode owns. */
    private fun isOwnedOption(value: String): Boolean =
        keyOf(value) in OWNED_KEYS

    /** True when [value] targets a merge request (including the mr.* alias). */
    private fun isTargetOption(value: String): Boolean {
        val key = keyOf(value)
        return key == TARGET_KEY || key == "mr.target" ||
            key == TARGET_PROJECT_KEY || key == "mr.target_project"
    }

    private fun keyOf(value: String): String =
        value.trim().substringBefore('=').trim().lowercase()

    /**
     * Removes owned options from free-form args while keeping the relative
     * order of everything else. Handles `-o value` / `--push-option value`
     * pairs, `-o=value` / `--push-option=value`, and the attached `-ovalue`
     * form.
     */
    private fun withoutOwnedArgs(args: List<String>): List<String> {
        val result = mutableListOf<String>()
        var index = 0
        while (index < args.size) {
            val arg = args[index]
            val trimmed = arg.trim()
            when {
                trimmed == SHORT_PUSH_OPTION || trimmed == PUSH_OPTION -> {
                    val next = args.getOrNull(index + 1)
                    if (next != null && isOwnedOption(next)) {
                        index += 2
                    } else if (next != null) {
                        result += arg
                        result += next
                        index += 2
                    } else {
                        result += arg
                        index += 1
                    }
                }
                trimmed.startsWith("$PUSH_OPTION=") -> {
                    if (!isOwnedOption(trimmed.removePrefix("$PUSH_OPTION="))) result += arg
                    index += 1
                }
                trimmed.startsWith("$SHORT_PUSH_OPTION=") -> {
                    if (!isOwnedOption(trimmed.removePrefix("$SHORT_PUSH_OPTION="))) result += arg
                    index += 1
                }
                trimmed.startsWith(SHORT_PUSH_OPTION) && trimmed.length > SHORT_PUSH_OPTION.length -> {
                    if (!isOwnedOption(trimmed.removePrefix(SHORT_PUSH_OPTION))) result += arg
                    index += 1
                }
                else -> {
                    result += arg
                    index += 1
                }
            }
        }
        return result
    }

    private fun otherArgsContainTarget(args: List<String>): Boolean {
        var index = 0
        while (index < args.size) {
            val arg = args[index].trim()
            when {
                arg == SHORT_PUSH_OPTION || arg == PUSH_OPTION -> {
                    val next = args.getOrNull(index + 1)
                    if (next != null && isTargetOption(next)) return true
                    index += 2
                }
                arg.startsWith("$PUSH_OPTION=") -> {
                    if (isTargetOption(arg.removePrefix("$PUSH_OPTION="))) return true
                    index += 1
                }
                arg.startsWith("$SHORT_PUSH_OPTION=") -> {
                    if (isTargetOption(arg.removePrefix("$SHORT_PUSH_OPTION="))) return true
                    index += 1
                }
                arg.startsWith(SHORT_PUSH_OPTION) && arg.length > SHORT_PUSH_OPTION.length -> {
                    if (isTargetOption(arg.removePrefix(SHORT_PUSH_OPTION))) return true
                    index += 1
                }
                else -> index += 1
            }
        }
        return false
    }
}
