package com.custompush.settings

import com.custompush.core.PushOptionSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushOptionHistoryTest {

    private fun selection(
        pushTags: Boolean = true,
        runGitHooks: Boolean = false,
        forceWithLease: Boolean = true,
        values: List<String> = listOf("merge_request.create"),
        other: String = "--no-thin -o ci.skip",
        target: String? = "formal",
    ) = PushOptionSelection(pushTags, runGitHooks, forceWithLease, values, other, target)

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
        assertEquals(listOf("merge_request.create"), initial.pushOptionValues)
        assertEquals("hotfix", initial.mrTarget)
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
        assertEquals(listOf("merge_request.create"), CustomPushSettings.initialSelection(state).pushOptionValues)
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
            selection(
                values = listOf(" -o ci.skip ", "ci.skip", "--push-option=merge_request.draft", ""),
                target = null,
            ),
        )

        assertEquals(listOf("ci.skip", "merge_request.draft"), state.lastUsedPushOptionValues)
        assertNull(CustomPushSettings.initialSelection(state).mrTarget)
    }

    @Test
    fun targetOptionsComeFromPresetsAndAreDeduplicated() {
        val state = CustomPushSettings.defaultState().apply {
            presets.add(CustomPushSettings.PushOptionPreset("Target release", "mr.target=release/1.0"))
            presets.add(CustomPushSettings.PushOptionPreset("Duplicate formal", "merge_request.target=formal"))
        }

        assertEquals(
            listOf("master", "hotfix", "formal", "release/1.0"),
            CustomPushSettings.targetOptions(state),
        )
    }

    @Test
    fun legacyMultipleTargetsBecomeOneSingleSelection() {
        val state = CustomPushSettings.defaultState().apply {
            lastUsedOptionsPresent = true
            lastUsedPushOptionValues = mutableListOf(
                "merge_request.create",
                "merge_request.target=hotfix",
                "merge_request.target=formal",
            )
        }

        val initial = CustomPushSettings.initialSelection(state)

        assertEquals("formal", initial.mrTarget)
        assertEquals(listOf("merge_request.create"), initial.pushOptionValues)
        assertEquals(
            listOf("merge_request.create", "merge_request.target=formal"),
            initial.toPushOptionValues(),
        )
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
            mrTarget = "hotfix",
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
        assertNull(initial.mrTarget)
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
        assertNull(initial.mrTarget)
    }
}
