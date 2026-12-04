package com.custompush.core

/**
 * Pure helpers for remote branch names.
 *
 * The validation follows `git check-ref-format` (plus the `--branch` restriction
 * that a name must not start with a dash), because every name is later used as
 * `refs/heads/<name>` in a push refspec.
 */
object BranchName {
    // 92 is the backslash character; written this way to keep the source readable.
    private val FORBIDDEN_CHARACTERS = setOf(' ', '~', '^', ':', '?', '*', '[', 92.toChar())

    /**
     * Trims a user supplied branch name and removes the optional `refs/heads/`,
     * `refs/remotes/` and `<remote>/` prefixes.
     */
    fun normalize(raw: String, remote: String? = null): String {
        var name = raw.trim()
        when {
            name.startsWith("refs/heads/") -> name = name.removePrefix("refs/heads/")
            name.startsWith("refs/remotes/") -> name = name.removePrefix("refs/remotes/")
        }
        val remotePrefix = remote?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        if (remotePrefix != null && name.startsWith("$remotePrefix/")) {
            name = name.removePrefix("$remotePrefix/")
        }
        return name
    }

    /**
     * Returns a human readable problem, or null when the name is a valid branch name.
     */
    fun validate(name: String): String? {
        if (name.isEmpty()) return "Branch name must not be empty"
        if (name.startsWith("-")) return "Branch name must not start with '-'"
        if (name == "@") return "Branch name must not be '@'"
        if (name == "HEAD") return "Branch name must not be 'HEAD'"
        if (name.startsWith("/")) return "Branch name must not start with '/'"
        if (name.endsWith("/")) return "Branch name must not end with '/'"
        if (name.contains("//")) return "Branch name must not contain '//'"
        if (name.contains("..")) return "Branch name must not contain '..'"
        if (name.contains("@{")) return "Branch name must not contain '@{'"
        if (name.endsWith(".")) return "Branch name must not end with '.'"
        if (name.endsWith(".lock")) return "Branch name must not end with '.lock'"
        if (name.any { it.code < 0x20 || it.code == 0x7F }) return "Branch name must not contain control characters"
        val forbidden = name.firstOrNull { it in FORBIDDEN_CHARACTERS }
        if (forbidden != null) return "Branch name must not contain '$forbidden'"
        for (component in name.split('/')) {
            if (component.isEmpty()) return "Branch name must not contain an empty path component"
            if (component.startsWith(".")) return "Branch name component must not start with '.'"
            if (component.endsWith(".")) return "Branch name component must not end with '.'"
            if (component.endsWith(".lock")) return "Branch name component must not end with '.lock'"
        }
        return null
    }

    /** Normalizes and validates in one call. */
    fun normalizeAndValidate(raw: String, remote: String? = null): Pair<String, String?> {
        val normalized = normalize(raw, remote)
        return normalized to validate(normalized)
    }
}
