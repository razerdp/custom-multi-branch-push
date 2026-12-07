package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AutoBranchNamingTest {

    private val date = LocalDate.of(2026, 12, 7)

    private fun commit(
        hash: String,
        subject: String,
        author: String = "Alice",
        shortHash: String = hash.take(7),
    ) = CommitInfo(
        hash = hash,
        shortHash = shortHash,
        authorName = author,
        authorEmail = "alice@example.com",
        timestampSeconds = 0,
        subject = subject,
    )

    private fun config(
        patterns: String = AutoBranchNaming.DEFAULT_GROUP_PATTERNS,
        template: String = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE,
        defaultBranch: String = "",
        noMatch: NoMatchBehavior = NoMatchBehavior.KEEP,
    ) = AutoBranchConfig(
        enabled = true,
        patternsText = patterns,
        branchTemplate = template,
        defaultBranchName = defaultBranch,
        noMatchBehavior = noMatch,
    )

    private fun identity(name: String? = "demo_user", email: String? = "dev@example.com") =
        AutoBranchIdentity(name, email)

    @Test
    fun extractsTicketJiraAndCustomKeysInPatternOrder() {
        val patterns = AutoBranchNaming.compilePatterns(
            "#([A-Za-z0-9][A-Za-z0-9_-]*)\n\\b([A-Z][A-Z0-9]+-\\d+)\\b\n(feat|fix)",
        )
        assertEquals("223641", AutoBranchNaming.extractGroupKey("fix #223641 login", patterns))
        assertEquals("ABC-123", AutoBranchNaming.extractGroupKey("ABC-123: fix login", patterns))
        assertEquals("fix", AutoBranchNaming.extractGroupKey("fix: login", patterns))
        assertNull(AutoBranchNaming.extractGroupKey("chore: cleanup", patterns))
    }

    @Test
    fun firstPatternWinsAndBlankCaptureFallsThrough() {
        val patterns = AutoBranchNaming.compilePatterns("#([A-Za-z0-9]*)\n\\b([A-Z][A-Z0-9]+-\\d+)\\b")
        assertEquals("ABC-1", AutoBranchNaming.extractGroupKey("# ABC-1", patterns))
        assertEquals("42", AutoBranchNaming.extractGroupKey("#42 ABC-1", patterns))
    }

    @Test
    fun invalidRegexAndRegexWithoutCaptureGroupAreIgnored() {
        val compiled = AutoBranchNaming.compilePatterns("([bad\n#\\w+\n#([A-Za-z0-9]+)")
        assertEquals(listOf("([bad", "#\\w+"), compiled.invalidLines)
        assertEquals(1, compiled.regexes.size)
        assertEquals("42", AutoBranchNaming.extractGroupKey("ticket #42", compiled))
    }

    @Test
    fun groupsNonContiguousCommitsAndKeepsTheAncestorWarning() {
        val commits = listOf(
            commit("a", "#1 first"),
            commit("b", "#2 second"),
            commit("c", "#1 third"),
        )
        val result = AutoBranchNaming.assign(
            commits = commits,
            identity = identity(),
            baseBranch = "master",
            fallbackTargetBranch = "master",
            config = config(),
            date = date,
        )

        assertEquals("demo_user_master_1", result.targetsByHash["a"])
        assertEquals("demo_user_master_2", result.targetsByHash["b"])
        assertEquals("demo_user_master_1", result.targetsByHash["c"])
        assertEquals(2, result.matchedGroups.size)
        assertEquals(3, result.matchedCommitCount)
        assertEquals(0, result.unmatchedCommitCount)

        val plan = PushPlanBuilder.build(
            commitsNewestFirst = commits,
            selectedHashes = commits.map { it.hash }.toSet(),
            targetByHash = result.targetsByHash,
            remoteName = "origin",
            defaultBranch = "master",
        )
        val group1 = plan.groups.single { it.branch == "demo_user_master_1" }
        assertEquals(listOf("a", "c"), group1.selectedCommits.map { it.hash })
        assertEquals(listOf("b"), group1.extraCommits.map { it.hash })
        assertTrue(plan.warnings.any { it.contains("demo_user_master_1") && it.contains('b'.toString()) })
    }

    @Test
    fun noMatchKeepLeavesTargetsUntouched() {
        val result = AutoBranchNaming.assign(
            listOf(commit("a", "chore: cleanup")),
            identity(),
            "master",
            "master",
            config(noMatch = NoMatchBehavior.KEEP),
            date,
        )
        assertTrue(result.targetsByHash.isEmpty())
        assertEquals(1, result.unmatchedCommitCount)
    }

    @Test
    fun noMatchDefaultUsesTheConfiguredDefaultBranch() {
        val result = AutoBranchNaming.assign(
            listOf(commit("a", "chore: cleanup")),
            identity(),
            "master",
            "master",
            config(noMatch = NoMatchBehavior.DEFAULT, defaultBranch = "{user}_{baseBranch}_default"),
            date,
        )
        assertEquals("demo_user_master_default", result.targetsByHash["a"])
    }

    @Test
    fun noMatchPerCommitUsesTheShortHash() {
        val commits = listOf(commit("abc1234", "chore: one"), commit("def5678", "chore: two"))
        val result = AutoBranchNaming.assign(
            commits,
            identity(),
            "master",
            "master",
            config(noMatch = NoMatchBehavior.PER_COMMIT),
            date,
        )
        assertEquals("demo_user_master_abc1234", result.targetsByHash["abc1234"])
        assertEquals("demo_user_master_def5678", result.targetsByHash["def5678"])
    }

    @Test
    fun supportsAllPlaceholders() {
        val result = AutoBranchNaming.assign(
            listOf(commit("abcdef1", "ticket #ABC-1", author = "Bob")),
            AutoBranchIdentity("Alice", "alice@example.com"),
            "master",
            "master",
            config(template = "{user}_{author}_{baseBranch}_{group}_{shortHash}_{date}"),
            date,
        )
        assertEquals("Alice_Bob_master_ABC-1_abcdef1_20261207", result.targetsByHash["abcdef1"])
    }

    @Test
    fun userFallsBackToEmailPrefixAndThenUser() {
        assertEquals("dev", AutoBranchNaming.resolveUser(AutoBranchIdentity(null, "dev@example.com")))
        assertEquals("dev", AutoBranchNaming.resolveUser(AutoBranchIdentity("中文用户", "dev@example.com")))
        assertEquals("user", AutoBranchNaming.resolveUser(AutoBranchIdentity(null, null)))
        assertEquals("Alice", AutoBranchNaming.resolveUser(AutoBranchIdentity("Alice", "dev@example.com")))
    }

    @Test
    fun legalizesGitRefCharactersAndLength() {
        assertEquals("a_b", AutoBranchNaming.legalize("a b"))
        assertEquals("a_b", AutoBranchNaming.legalize("a/b"))
        assertEquals("a_b", AutoBranchNaming.legalize("a..b"))
        assertEquals("a_b", AutoBranchNaming.legalize("a@{b"))
        assertEquals("a_lock", AutoBranchNaming.legalize("a.lock"))
        assertEquals("a", AutoBranchNaming.legalize(".a."))
        assertEquals("_", AutoBranchNaming.legalize("@"))
        val long = AutoBranchNaming.legalize("x".repeat(300))
        assertEquals(100, long.length)
        val chinese = AutoBranchNaming.legalize("功能/分支..测试")
        assertTrue(chinese.isNotEmpty())
        assertTrue(chinese.toByteArray(Charsets.UTF_8).size <= 240)
    }

    @Test
    fun emptyTemplateFallsBackToDefaultThenCustomBranch() {
        val result = AutoBranchNaming.assign(
            listOf(commit("abcdef1", "#42 ticket")),
            identity(),
            "master",
            "master",
            config(template = "", defaultBranch = "release_default"),
            date,
        )
        assertEquals("release_default", result.targetsByHash["abcdef1"])

        val fallback = AutoBranchNaming.assign(
            listOf(commit("abcdef1", "#42 ticket")),
            identity(),
            "master",
            "master",
            config(template = "", defaultBranch = ""),
            date,
        )
        assertEquals("master", fallback.targetsByHash["abcdef1"])
    }

    @Test
    fun supportsChineseAndCaseSensitiveGroupKeys() {
        val result = AutoBranchNaming.assign(
            listOf(commit("a", "#中文-1 修复"), commit("b", "#AbC 修复")),
            identity("fg", "fg@example.com"),
            "master",
            "master",
            config(patterns = "#([\\p{L}0-9_-]+)"),
            date,
        )
        assertEquals("fg_master_中文-1", result.targetsByHash["a"])
        assertEquals("fg_master_AbC", result.targetsByHash["b"])
    }

    @Test
    fun defaultBranchForUsesTheConfiguredDefaultOrUpstreamFallback() {
        val configured = AutoBranchNaming.defaultBranchFor(
            config = config(defaultBranch = "{user}_{baseBranch}_default"),
            identity = identity(),
            baseBranch = "master",
            fallbackTargetBranch = "master",
            commit = commit("abcdef1", "chore"),
            date = date,
        )
        assertEquals("demo_user_master_default", configured)

        val fallback = AutoBranchNaming.defaultBranchFor(
            config = config(defaultBranch = ""),
            identity = identity(),
            baseBranch = "master",
            fallbackTargetBranch = "release",
            commit = commit("abcdef1", "chore"),
            date = date,
        )
        assertEquals("release", fallback)
    }

    @Test
    fun previewUsesSampleValues() {
        assertEquals(
            "demo_user_master_DEMO-123",
            AutoBranchNaming.preview(config(), date = date),
        )
    }
}
