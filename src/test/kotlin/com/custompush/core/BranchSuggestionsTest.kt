package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchSuggestionsTest {

    @Test
    fun mergesRemoteLocalAndFallbackWithoutDuplicates() {
        val merged = BranchSuggestions.merge(
            remote = listOf("master", "formal", "origin/HEAD", "hotfix", "master"),
            local = listOf("hotfix", "local-only"),
            fallback = "master",
        )
        assertEquals(listOf("formal", "hotfix", "local-only", "master"), merged)
    }

    @Test
    fun filtersFormalAndHotfixCaseInsensitively() {
        val all = listOf("aifix_1", "formal", "feature/x", "hotfix", "master", "origin/formal")
        assertEquals(listOf("formal", "origin/formal"), BranchSuggestions.filter(all, "FORM"))
        assertEquals(listOf("hotfix"), BranchSuggestions.filter(all, "hot"))
        assertTrue(BranchSuggestions.filter(all, "zzz").isEmpty())
    }

    @Test
    fun prefixMatchesComeBeforeSubstringMatches() {
        val all = listOf("my/feature", "feature", "feature/new")
        assertEquals(listOf("feature", "feature/new", "my/feature"), BranchSuggestions.filter(all, "feat"))
    }

    @Test
    fun blankFilterReturnsAll() {
        val all = listOf("formal", "hotfix")
        assertEquals(all, BranchSuggestions.filter(all, "   "))
    }
}
