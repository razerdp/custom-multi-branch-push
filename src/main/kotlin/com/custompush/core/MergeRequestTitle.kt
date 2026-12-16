package com.custompush.core

/**
 * Supplies an explicit `merge_request.title` when a push asks GitLab to create
 * a merge request, unless the user already configured a title.
 *
 * GitLab's default title is the commit title only for a single-commit MR. With
 * several commits (for example a regular push whose branch carries ancestor
 * commits) it falls back to the source branch name unless the first commit has
 * a multi-line message. Sending the branch's representative commit subject as
 * `merge_request.title` makes the title deterministic per target branch.
 */
object MergeRequestTitle {
    private const val CREATE_KEY = "merge_request.create"
    private const val CREATE_ALIAS = "mr.create"
    private const val TITLE_KEY = "merge_request.title"
    private const val TITLE_ALIAS = "mr.title"

    private const val PUSH_OPTION = "--push-option"
    private const val SHORT_PUSH_OPTION = "-o"

    /**
     * Returns [options] with one canonical `merge_request.title=<subject>` push
     * option when MR creation is requested and no explicit title exists.
     *
     * The subject is normalized to its first non-blank line. Explicit titles in
     * the dedicated push options or in free-form Other options always win.
     */
    fun applyDefault(options: PushOptions, subject: String?): PushOptions {
        if (!requestsCreate(options) || hasExplicitTitle(options)) return options
        val title = normalizeSubject(subject) ?: return options
        return options.copy(pushOptionValues = options.pushOptionValues + "$TITLE_KEY=$title")
    }

    /** True when any push option asks GitLab to create a merge request. */
    fun requestsCreate(options: PushOptions): Boolean {
        for (raw in options.pushOptionValues) {
            if (isCreateOption(normalizeValue(raw))) return true
        }
        var found = false
        walkPushOptionValues(options.otherArgs) { value ->
            if (isCreateOption(value)) found = true
        }
        return found
    }

    /** True when the user already supplied `merge_request.title` or `mr.title`. */
    fun hasExplicitTitle(options: PushOptions): Boolean {
        for (raw in options.pushOptionValues) {
            if (isTitleOption(normalizeValue(raw))) return true
        }
        var found = false
        walkPushOptionValues(options.otherArgs) { value ->
            if (isTitleOption(value)) found = true
        }
        return found
    }

    private fun normalizeSubject(subject: String?): String? =
        subject?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }

    private fun normalizeValue(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("$SHORT_PUSH_OPTION ") -> trimmed.substring(3).trim()
            trimmed.startsWith("$PUSH_OPTION ") -> trimmed.substring(PUSH_OPTION.length).trim()
            trimmed.startsWith("$PUSH_OPTION=") -> trimmed.substring(PUSH_OPTION.length + 1).trim()
            trimmed.startsWith("$SHORT_PUSH_OPTION=") -> trimmed.substring(SHORT_PUSH_OPTION.length + 1).trim()
            trimmed.startsWith(SHORT_PUSH_OPTION) && trimmed.length > SHORT_PUSH_OPTION.length &&
                !trimmed.startsWith("$SHORT_PUSH_OPTION=") -> trimmed.substring(SHORT_PUSH_OPTION.length).trim()
            else -> trimmed
        }
    }

    private fun keyOf(value: String): String =
        value.trim().substringBefore('=').trim().lowercase()

    private fun isCreateOption(value: String): Boolean {
        val key = keyOf(value)
        return key == CREATE_KEY || key == CREATE_ALIAS
    }

    private fun isTitleOption(value: String): Boolean {
        val key = keyOf(value)
        return key == TITLE_KEY || key == TITLE_ALIAS
    }

    private fun walkPushOptionValues(args: List<String>, consume: (String) -> Unit) {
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
