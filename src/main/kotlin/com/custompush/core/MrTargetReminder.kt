package com.custompush.core

/**
 * Detects when the selected GitLab merge-request target differs from the
 * current branch's upstream branch, so the dialog can show a friendly
 * Continue/Cancel reminder before the push.
 *
 * The reminder is advisory only: it never blocks the push and it is skipped
 * when no `merge_request.target` (or its `mr.target` alias) is present.
 */
object MrTargetReminder {

    private const val TARGET_KEY = "merge_request.target"
    private const val TARGET_ALIAS = "mr.target"
    private const val PUSH_OPTION = "--push-option"
    private const val SHORT_PUSH_OPTION = "-o"

    /** A selected target branch that differs from the branch the local branch tracks. */
    data class Mismatch(val target: String, val upstream: String)

    /**
     * Returns the effective merge-request target from the selected push options.
     *
     * Dedicated `-o` values are emitted before the free-form arguments, so a
     * target in "Other options" wins when both are present, matching the final
     * `git push` argv order. The empty value is ignored.
     */
    fun targetBranch(options: PushOptions): String? {
        var target: String? = null
        for (value in options.pushOptionValues) {
            targetInOption(value)?.let { target = it }
        }
        walkPushOptionValues(options.otherArgs) { value ->
            targetInOption(value)?.let { target = it }
        }
        return target
    }

    /**
     * The branch selected by a `merge_request.target=…` / `mr.target=…` push
     * option value, or null when [option] is a different push option.
     */
    fun targetInOption(option: String): String? = valueOf(option)

    /** The canonical GitLab push option for [target], as sent by `-o`. */
    fun optionFor(target: String): String = "$TARGET_KEY=${target.trim()}"

    /**
     * Returns the mismatch to warn about, or null when the push has no target,
     * the local branch has no upstream, or both names refer to the same branch.
     *
     * [upstream] may be a full upstream name such as `origin/master`; the
     * remote prefix and `refs/heads/` are stripped before the comparison.
     */
    fun mismatch(options: PushOptions, upstream: String?, remoteName: String? = null): Mismatch? {
        val target = targetBranch(options) ?: return null
        val upstreamName = upstream?.trim().orEmpty().takeIf { it.isNotEmpty() } ?: return null
        val normalizedUpstream = normalizeBranch(upstreamName, remoteName)
        val normalizedTarget = normalizeBranch(target, remoteName)
        return if (normalizedTarget == normalizedUpstream) null else Mismatch(target, normalizedUpstream)
    }

    /** [mismatch] unless the user opted out with "Don't ask again". */
    fun check(
        options: PushOptions,
        upstream: String?,
        remoteName: String? = null,
        dontAsk: Boolean = false,
    ): Mismatch? = if (dontAsk) null else mismatch(options, upstream, remoteName)

    /** Strips `refs/heads/` and the remote prefix so `origin/master` == `master`. */
    fun normalizeBranch(value: String, remoteName: String? = null): String {
        var normalized = value.trim()
        if (normalized.startsWith("refs/heads/")) {
            normalized = normalized.removePrefix("refs/heads/")
        }
        if (!remoteName.isNullOrBlank() && normalized.startsWith("$remoteName/")) {
            normalized = normalized.removePrefix("$remoteName/")
        }
        return normalized
    }

    private fun valueOf(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.contains('=')) return null
        val key = trimmed.substringBefore('=').trim().lowercase()
        if (key != TARGET_KEY && key != TARGET_ALIAS) return null
        return trimmed.substringAfter('=').trim().takeIf { it.isNotEmpty() }
    }

    /**
     * Walks parsed free-form arguments and reports every push-option value in
     * `-o value`, `--push-option value`, `--push-option=value`, `-o=value` and
     * the attached `-ovalue` form.
     */
    private inline fun walkPushOptionValues(args: List<String>, consume: (String) -> Unit) {
        var index = 0
        while (index < args.size) {
            val arg = args[index].trim()
            when {
                arg == SHORT_PUSH_OPTION || arg == PUSH_OPTION -> {
                    args.getOrNull(index + 1)?.let(consume)
                    index += 2
                }
                arg.startsWith("$PUSH_OPTION=") -> {
                    consume(arg.removePrefix("$PUSH_OPTION="))
                    index += 1
                }
                arg.startsWith("$SHORT_PUSH_OPTION=") -> {
                    consume(arg.removePrefix("$SHORT_PUSH_OPTION="))
                    index += 1
                }
                arg.startsWith(SHORT_PUSH_OPTION) && arg.length > SHORT_PUSH_OPTION.length -> {
                    consume(arg.removePrefix(SHORT_PUSH_OPTION))
                    index += 1
                }
                else -> index += 1
            }
        }
    }
}
