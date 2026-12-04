package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchNameTest {

    @Test
    fun acceptsNormalBranchNames() {
        listOf(
            "feature/foo",
            "release/1.0",
            "bugfix/JIRA-123",
            "a_b-c.d",
            "功能/测试",
            "分支",
        ).forEach { name ->
            assertNull("expected valid: $name", BranchName.validate(name))
        }
    }

    @Test
    fun rejectsInvalidBranchNames() {
        listOf(
            "",
            "-x",
            "a..b",
            "a b",
            "a:b",
            "a@{b",
            "@",
            "HEAD",
            "/a",
            "a/",
            "a//b",
            "a.",
            ".a",
            "a\\b",
            "a^b",
            "a?b",
            "a*b",
            "a[b",
            "a~b",
            "a\u0001b",
            "a.lock",
            "dir/a.lock",
        ).forEach { name ->
            assertNotNull("expected invalid: [$name]", BranchName.validate(name))
        }
    }

    @Test
    fun normalizesPrefixesAndWhitespace() {
        assertEquals("feature/x", BranchName.normalize("  refs/heads/feature/x  ", "origin"))
        assertEquals("feature/x", BranchName.normalize("refs/remotes/origin/feature/x", "origin"))
        assertEquals("feature/x", BranchName.normalize("origin/feature/x", "origin"))
        assertEquals("功能/测试", BranchName.normalize("  功能/测试  ", "origin"))
        assertEquals("other/feature", BranchName.normalize("other/feature", "origin"))
        assertEquals("origin", BranchName.normalize("origin", "origin"))
    }

    @Test
    fun normalizesAndValidatesTogether() {
        val (normalized, problem) = BranchName.normalizeAndValidate(
            "refs/heads/origin/feature/x",
            "origin",
        )
        assertEquals("feature/x", normalized)
        assertNull(problem)

        val (invalidName, invalidProblem) = BranchName.normalizeAndValidate("refs/heads/", "origin")
        assertEquals("", invalidName)
        assertNotNull(invalidProblem)
    }

    @Test
    fun rejectsLeadingDashAfterTrimming() {
        assertNotNull(BranchName.validate(BranchName.normalize(" -oops ", "origin")))
    }

    @Test
    fun acceptsNamesWithDotsInsideAComponent() {
        assertNull(BranchName.validate("release/1.0.0"))
        assertTrue(BranchName.validate("release/1.0.") != null)
    }
}
