package com.custompush.core

import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.regex.Pattern

/** What to do with commits whose subject matches no grouping pattern. */
enum class NoMatchBehavior(val label: String) {
    KEEP("Keep the current target"),
    DEFAULT("Use the default branch name"),
    PER_COMMIT("Create one branch per unmatched commit"),
    ;

    override fun toString(): String = label

    companion object {
        fun fromName(value: String?): NoMatchBehavior =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: KEEP
    }
}

/** Git identity used for the `{user}` placeholder. */
data class AutoBranchIdentity(
    val userName: String?,
    val userEmail: String?,
)

/** All deterministic auto-branch-naming settings. */
data class AutoBranchConfig(
    val enabled: Boolean = true,
    val patternsText: String = AutoBranchNaming.DEFAULT_GROUP_PATTERNS,
    val branchTemplate: String = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE,
    val defaultBranchName: String = "",
    val noMatchBehavior: NoMatchBehavior = NoMatchBehavior.KEEP,
)

/** Result of applying auto naming to a commit list. */
data class AutoAssignResult(
    val targetsByHash: Map<String, String>,
    val matchedGroups: List<String>,
    val matchedCommitCount: Int,
    val unmatchedCommitCount: Int,
    val invalidPatterns: List<String>,
    val resolvedUser: String,
)

/**
 * Deterministic ticket/Jira/custom grouping and branch-name rendering.
 * No network, AI or IDE APIs are used.
 */
object AutoBranchNaming {
    const val DEFAULT_GROUP_PATTERNS: String =
        "#([A-Za-z0-9][A-Za-z0-9_-]*)\n\\b([A-Z][A-Z0-9]+-\\d+)\\b"
    const val DEFAULT_BRANCH_TEMPLATE: String = "{user}_{baseBranch}_{group}"
    const val MAX_BRANCH_LENGTH: Int = 100
    const val MAX_BRANCH_BYTES: Int = 240
    const val FALLBACK_PREFIX: String = "custom_push_"

    private val INVALID_REF_CHARS = Regex("[\\s/\\\\~^:?*\\[\\]\\u0000-\\u001F\\u007F]")
    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")

    data class CompiledPatterns(
        val regexes: List<Regex>,
        val invalidLines: List<String>,
    )

    fun compilePatterns(patternsText: String): CompiledPatterns {
        val regexes = mutableListOf<Regex>()
        val invalid = mutableListOf<String>()
        for (line in patternsText.lineSequence()) {
            val raw = line.trim()
            if (raw.isEmpty()) continue
            val pattern = runCatching { Pattern.compile(raw) }.getOrNull()
            if (pattern == null || pattern.matcher("").groupCount() < 1) {
                invalid += raw
                continue
            }
            regexes += Regex(raw)
        }
        return CompiledPatterns(regexes, invalid)
    }

    /** Returns the first non-blank captured group key, or null. */
    fun extractGroupKey(subject: String, patterns: CompiledPatterns): String? {
        for (regex in patterns.regexes) {
            val key = regex.find(subject)
                ?.groupValues
                ?.getOrNull(1)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (key != null) return key
        }
        return null
    }

    fun resolveUser(identity: AutoBranchIdentity): String {
        val name = identity.userName?.trim().orEmpty()
        if (name.isNotEmpty() && name.all { it.code < 128 }) return name
        val emailPrefix = identity.userEmail?.substringBefore('@')?.trim().orEmpty()
        return emailPrefix.ifEmpty { "user" }
    }

    /**
     * Applies patterns and the branch template to commits (newest first).
     * Multiple commits with the same key share one target branch.
     */
    fun assign(
        commits: List<CommitInfo>,
        identity: AutoBranchIdentity,
        baseBranch: String,
        fallbackTargetBranch: String,
        config: AutoBranchConfig,
        date: LocalDate = LocalDate.now(),
    ): AutoAssignResult {
        if (!config.enabled) {
            return AutoAssignResult(emptyMap(), emptyList(), 0, commits.size, emptyList(), resolveUser(identity))
        }
        val patterns = compilePatterns(config.patternsText)
        val user = resolveUser(identity)
        val dateText = DATE_FORMAT.format(date)
        val grouped = LinkedHashMap<String, MutableList<CommitInfo>>()
        val unmatched = mutableListOf<CommitInfo>()
        for (commit in commits) {
            val key = extractGroupKey(commit.subject, patterns)
            if (key == null) unmatched += commit else grouped.getOrPut(key) { mutableListOf() }.add(commit)
        }

        val targets = linkedMapOf<String, String>()
        val matchedGroups = mutableListOf<String>()
        for ((key, group) in grouped) {
            val representative = group.first()
            val branch = renderBranch(
                template = config.branchTemplate,
                user = user,
                author = representative.authorName,
                baseBranch = baseBranch,
                group = key,
                shortHash = representative.shortHash,
                dateText = dateText,
            ) ?: defaultBranch(
                config = config,
                user = user,
                author = representative.authorName,
                baseBranch = baseBranch,
                shortHash = representative.shortHash,
                fallbackTargetBranch = fallbackTargetBranch,
                dateText = dateText,
            )
            if (branch.isNotEmpty()) {
                group.forEach { targets[it.hash] = branch }
                matchedGroups += key
            }
        }

        val unmatchedCount = unmatched.size
        when {
            unmatched.isEmpty() -> Unit
            config.noMatchBehavior == NoMatchBehavior.KEEP -> Unit
            config.noMatchBehavior == NoMatchBehavior.DEFAULT -> {
                val representative = unmatched.first()
                val branch = defaultBranch(
                    config = config,
                    user = user,
                    author = representative.authorName,
                    baseBranch = baseBranch,
                    shortHash = representative.shortHash,
                    fallbackTargetBranch = fallbackTargetBranch,
                    dateText = dateText,
                )
                if (branch.isNotEmpty()) unmatched.forEach { targets[it.hash] = branch }
            }
            config.noMatchBehavior == NoMatchBehavior.PER_COMMIT -> {
                for (commit in unmatched) {
                    val branch = renderBranch(
                        template = config.branchTemplate,
                        user = user,
                        author = commit.authorName,
                        baseBranch = baseBranch,
                        group = commit.shortHash,
                        shortHash = commit.shortHash,
                        dateText = dateText,
                    ) ?: fallbackName(commit.shortHash)
                    targets[commit.hash] = branch
                }
            }
        }

        return AutoAssignResult(
            targetsByHash = targets,
            matchedGroups = matchedGroups,
            matchedCommitCount = grouped.values.sumOf { it.size },
            unmatchedCommitCount = unmatchedCount,
            invalidPatterns = patterns.invalidLines,
            resolvedUser = user,
        )
    }

    fun preview(
        config: AutoBranchConfig,
        identity: AutoBranchIdentity = AutoBranchIdentity("demo_user", "demo@example.com"),
        baseBranch: String = "master",
        group: String = "DEMO-123",
        author: String = "Demo Maintainer",
        shortHash: String = "a1b2c3d",
        date: LocalDate = LocalDate.of(2026, 12, 7),
    ): String {
        val user = resolveUser(identity)
        val dateText = DATE_FORMAT.format(date)
        return renderBranch(
            template = config.branchTemplate,
            user = user,
            author = author,
            baseBranch = baseBranch,
            group = group,
            shortHash = shortHash,
            dateText = dateText,
        ) ?: defaultBranch(
            config = config,
            user = user,
            author = author,
            baseBranch = baseBranch,
            shortHash = shortHash,
            fallbackTargetBranch = baseBranch,
            dateText = dateText,
        ).ifEmpty { fallbackName(shortHash) }
    }

    /** Renders and legalizes a branch name, or null when the template is blank/empty after sanitizing. */
    fun renderBranch(
        template: String,
        user: String,
        author: String,
        baseBranch: String,
        group: String,
        shortHash: String,
        dateText: String,
    ): String? {
        if (template.isBlank()) return null
        val replaced = template
            .replace(BranchTemplatePlaceholders.USER, user)
            .replace(BranchTemplatePlaceholders.AUTHOR, author)
            .replace(BranchTemplatePlaceholders.BASE_BRANCH, baseBranch)
            .replace(BranchTemplatePlaceholders.GROUP, group)
            .replace(BranchTemplatePlaceholders.SHORT_HASH, shortHash)
            .replace(BranchTemplatePlaceholders.DATE, dateText)
        val legal = legalize(replaced)
        return legal.ifEmpty { null }
    }

    private fun defaultBranch(
        config: AutoBranchConfig,
        user: String,
        author: String,
        baseBranch: String,
        shortHash: String,
        fallbackTargetBranch: String,
        dateText: String,
    ): String {
        val template = config.defaultBranchName.trim().ifEmpty { fallbackTargetBranch }
        val rendered = if (template.isBlank()) {
            ""
        } else {
            renderBranch(
                template = template,
                user = user,
                author = author,
                baseBranch = baseBranch,
                group = "default",
                shortHash = shortHash,
                dateText = dateText,
            ).orEmpty()
        }
        return rendered.ifEmpty {
            legalize(fallbackTargetBranch).ifEmpty { fallbackName(shortHash) }
        }
    }

    /** Resolves the configured default branch for one representative commit. */
    fun defaultBranchFor(
        config: AutoBranchConfig,
        identity: AutoBranchIdentity,
        baseBranch: String,
        fallbackTargetBranch: String,
        commit: CommitInfo,
        date: LocalDate = LocalDate.now(),
    ): String {
        val user = resolveUser(identity)
        return defaultBranch(
            config = config,
            user = user,
            author = commit.authorName,
            baseBranch = baseBranch,
            shortHash = commit.shortHash,
            fallbackTargetBranch = fallbackTargetBranch,
            dateText = DATE_FORMAT.format(date),
        )
    }

    fun fallbackName(shortHash: String): String = FALLBACK_PREFIX + legalize(shortHash).ifEmpty { "commit" }

    /** Turns arbitrary text into a single Git branch component. */
    fun legalize(raw: String): String {
        var value = raw.trim()
        if (value.isEmpty()) return ""
        value = INVALID_REF_CHARS.replace(value, "_")
        while (value.contains("..")) value = value.replace("..", "_")
        value = value.replace("@{", "_")
        value = value.trimStart('.', '-')
        value = value.trimEnd('.', '-')
        if (value.endsWith(".lock")) value = value.dropLast(5) + "_lock"
        if (value == "@") value = "_"
        if (value.isEmpty()) return ""
        if (value.length > MAX_BRANCH_LENGTH || value.toByteArray(StandardCharsets.UTF_8).size > MAX_BRANCH_BYTES) {
            value = truncateUtf8(value)
            value = value.trimEnd('.', '-')
            if (value.endsWith(".lock")) value = value.dropLast(5) + "_lock"
        }
        return value
    }

    private fun truncateUtf8(value: String): String {
        val builder = StringBuilder()
        var bytes = 0
        var index = 0
        while (index < value.length && builder.length < MAX_BRANCH_LENGTH) {
            val codePoint = value.codePointAt(index)
            val part = String(Character.toChars(codePoint))
            val partBytes = part.toByteArray(StandardCharsets.UTF_8).size
            if (bytes + partBytes > MAX_BRANCH_BYTES) break
            builder.append(part)
            bytes += partBytes
            index += Character.charCount(codePoint)
        }
        return builder.toString()
    }
}
