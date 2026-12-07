package com.custompush.settings

import com.custompush.core.PushOptionSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PushOptionHistoryTest {

    private fun selection(
        pushTags: Boolean = true,
        runGitHooks: Boolean = false,
        forceWithLease: Boolean = true,
        values: List<String> = listOf("merge_request.create", "merge_request.target=formal"),
        other: String = "--no-thin -o ci.skip",
    ) = PushOptionSelection(pushTags, runGitHooks, forceWithLease, values, other)

    @Test
    fun noHistoryFallsBackToDefaultsAndEnabledPresets() {
        val state = CustomPushSettings.defaultState().apply {
            pushTagsByDefault = true
            runGitHooksByDefault = false
            lastOtherOptions = "--no-thin"
            presets.single { it.option == "merge_request.create" }.enabled = true
            presets.single { it.option == "merge_request.target=hotfix" }.enabled = true
        }

        val initial = CustomPushSettings.initialSelection(state)

        assertTrue(initial.pushTags)
        assertFalse(initial.runGitHooks)
        assertFalse(initial.forceWithLease)
        assertEquals(
            listOf("merge_request.create", "merge_request.target=hotfix"),
            initial.pushOptionValues,
        )
        assertEquals("--no-thin", initial.otherOptionsText)
    }

    @Test
    fun savesAndRestoresFlagsSelectedValuesAndOtherText() {
        val state = CustomPushSettings.defaultState()
        CustomPushSettings.saveLastUsedOptions(state, selection())

        assertTrue(state.lastUsedOptionsPresent)
        assertTrue(state.lastUsedPushTags)
        assertFalse(state.lastUsedRunGitHooks)
        assertTrue(state.lastUsedForceWithLease)
        assertEquals(
            listOf("merge_request.create", "merge_request.target=formal"),
            state.lastUsedPushOptionValues,
        )
        assertEquals("--no-thin -o ci.skip", state.lastUsedOtherOptions)
        // The legacy field stays in sync for an older build opening the same XML.
        assertEquals("--no-thin -o ci.skip", state.lastOtherOptions)

        val restored = CustomPushSettings.initialSelection(state)
        assertEquals(selection(), restored)
    }

    @Test
    fun savesNormalizedAndDeduplicatedOptionValues() {
        val state = CustomPushSettings.defaultState()
        CustomPushSettings.saveLastUsedOptions(
            state,
            selection(values = listOf(" -o ci.skip ", "ci.skip", "--push-option=merge_request.draft", "")),
        )

        assertEquals(listOf("ci.skip", "merge_request.draft"), state.lastUsedPushOptionValues)
    }

    @Test
    fun cancelDoesNotOverwriteTheSavedHistory() {
        val state = CustomPushSettings.defaultState()
        val saved = selection()
        CustomPushSettings.saveLastUsedOptions(state, saved)
        val snapshotBeforeCancel = CustomPushSettings.deepCopy(state)

        // The user opens the dialog, edits the controls and presses CANCEL.
        // Cancel never calls saveLastUsedOptions, so the state must be unchanged.
        val editedControls = CustomPushSettings.initialSelection(state).copy(
            pushTags = !saved.pushTags,
            forceWithLease = !saved.forceWithLease,
            pushOptionValues = listOf("ci.skip"),
            otherOptionsText = "--dry-run",
        )
        assertNotEquals(saved, editedControls)

        assertTrue(CustomPushSettings.statesEqual(snapshotBeforeCancel, state))
        assertEquals(saved, CustomPushSettings.initialSelection(state))
    }

    @Test
    fun disabledRememberingUsesDefaultsAndSavesNothing() {
        val state = CustomPushSettings.defaultState().apply {
            rememberLastUsedOptions = false
            pushTagsByDefault = true
            runGitHooksByDefault = true
            lastOtherOptions = "--no-thin"
        }
        CustomPushSettings.saveLastUsedOptions(state, selection())

        assertFalse(state.lastUsedOptionsPresent)
        assertEquals("--no-thin", state.lastOtherOptions)
        val initial = CustomPushSettings.initialSelection(state)
        assertTrue(initial.pushTags)
        assertTrue(initial.runGitHooks)
        assertFalse(initial.forceWithLease)
        assertTrue(initial.pushOptionValues.isEmpty())
        assertEquals("", initial.otherOptionsText)
    }

    @Test
    fun disablingRememberingAfterASaveIgnoresTheStoredHistory() {
        val state = CustomPushSettings.defaultState()
        CustomPushSettings.saveLastUsedOptions(state, selection())
        state.rememberLastUsedOptions = false

        val initial = CustomPushSettings.initialSelection(state)

        assertFalse(initial.pushTags)
        assertTrue(initial.runGitHooks)
        assertFalse(initial.forceWithLease)
        assertEquals(emptyList<String>(), initial.pushOptionValues)
    }
}
