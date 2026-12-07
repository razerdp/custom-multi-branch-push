package com.custompush.action

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * Static guard for the 2025.3 EDT warning: actionPerformed must hand repository
 * lookup to a background task instead of calling VcsRepositoryManager on the EDT.
 * The platform trace itself needs an IDE 2025.3 integration run.
 */
class CustomPushActionEdtGuardTest {

    @Test
    fun actionPerformedDoesNotResolveRepositorySynchronously() {
        val source = Files.readString(Path.of("src/main/kotlin/com/custompush/action/CustomPushAction.kt"))
        val actionBody = source
            .substringAfter("override fun actionPerformed")
            .substringBefore("private fun resolveRepositoryAsync")

        assertFalse(actionBody.contains("GitRepositoryManager"))
        assertFalse(actionBody.contains("getRepositoryForFile"))
        assertFalse(actionBody.contains("runProcessWithProgressSynchronously"))
        assertTrue(source.contains("Task.Backgroundable"))
        assertTrue(source.contains("getRepositoryForFile(it)"))
        assertTrue(source.contains("Loading unpushed commits"))
    }
}
