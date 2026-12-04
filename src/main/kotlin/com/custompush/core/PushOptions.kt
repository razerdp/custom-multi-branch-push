package com.custompush.core

import com.intellij.util.execution.ParametersListUtil

/**
 * User selected push options.
 *
 * [otherArgs] contains already parsed free-form tokens from the "Other options"
 * field; [fromUi] performs that parsing with the platform command-line parser
 * (`ParametersListUtil`), which is a plain utility and does not need an IDE
 * application, so it is safe in this otherwise platform free package.
 */
data class PushOptions(
    val pushTags: Boolean = false,
    val runHooks: Boolean = true,
    val forceWithLease: Boolean = false,
    val pushOptionValues: List<String> = emptyList(),
    val otherArgs: List<String> = emptyList(),
) {
    /**
     * Builds the exact argv passed to `git push` (without the leading `push`).
     *
     * The refspec must be `<full-sha>:refs/heads/<branch>` and the branch part
     * must be a valid branch name.
     */
    fun toArgv(remote: String, refspec: String): List<String> {
        require(remote.isNotBlank()) { "Remote name must not be empty" }
        val branch = branchFromRefspec(refspec)
        val invalid = BranchName.validate(branch)
        require(invalid == null) { "Invalid target branch '$branch': $invalid" }
        validateOtherOptions()?.let { problem -> throw IllegalArgumentException(problem) }

        val argv = mutableListOf<String>()
        if (pushTags) argv += "--tags"
        if (!runHooks) argv += "--no-verify"
        if (forceWithLease) argv += "--force-with-lease"
        for (value in pushOptionValues) {
            val normalized = value.trim()
            if (normalized.isNotEmpty()) {
                argv += "-o"
                argv += normalized
            }
        }
        argv += otherArgs
        argv += remote
        argv += refspec
        return argv
    }

    /**
     * The plugin already controls these Git flags with dedicated checkboxes and
     * refspecs. Allowing them in the free-form field would bypass the per-commit
     * selection (for example `--all` would push every local branch).
     */
    fun validateOtherOptions(): String? {
        val forbidden = otherArgs.firstOrNull { arg ->
            arg in FORBIDDEN_OTHER_ARGS || arg.startsWith("--force-with-lease")
        }
        return if (forbidden == null) null
        else "'$forbidden' is not allowed in Other options; use the push dialog checkboxes instead."
    }

    companion object {
        private val FORBIDDEN_OTHER_ARGS = setOf("--all", "--mirror", "--delete", "--prune", "--force")

        fun fromUi(
            pushTags: Boolean,
            runHooks: Boolean,
            forceWithLease: Boolean,
            pushOptionValues: List<String>,
            otherOptionsText: String,
        ): PushOptions {
            val options = PushOptions(
                pushTags = pushTags,
                runHooks = runHooks,
                forceWithLease = forceWithLease,
                pushOptionValues = pushOptionValues,
                otherArgs = ParametersListUtil.parse(otherOptionsText),
            )
            options.validateOtherOptions()?.let { throw IllegalArgumentException(it) }
            return options
        }

        private fun branchFromRefspec(refspec: String): String {
            val separator = refspec.indexOf(':')
            require(separator > 0) { "Refspec must look like <sha>:refs/heads/<branch>" }
            val source = refspec.substring(0, separator)
            require(source.isNotBlank()) { "Refspec source commit is empty" }
            val target = refspec.substring(separator + 1)
            require(target.startsWith("refs/heads/")) {
                "Refspec target must start with refs/heads/ but was '$target'"
            }
            return target.removePrefix("refs/heads/")
        }
    }
}
