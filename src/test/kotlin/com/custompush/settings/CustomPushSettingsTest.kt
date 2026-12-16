package com.custompush.settings

import com.intellij.util.xmlb.XmlSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomPushSettingsTest {

    @Test
    fun defaultsAreUseful() {
        val state = CustomPushSettings.defaultState()
        assertFalse(state.pushTagsByDefault)
        assertTrue(state.runGitHooksByDefault)
        assertFalse(state.continueOnError)
        assertTrue("Clean branches is the default push mode", state.cleanBranchesByDefault)
        assertEquals("", state.lastOtherOptions)
        assertEquals(9, state.presets.size)
        assertTrue(state.presets.all { !it.enabled })
        assertEquals(CustomPushSettings.CURRENT_SETTINGS_VERSION, state.settingsVersion)
        assertTrue(state.autoBranchNamingEnabled)
        assertTrue(state.autoAssignOnOpen)
        assertEquals(com.custompush.core.AutoBranchNaming.DEFAULT_GROUP_PATTERNS, state.groupPatterns)
        assertEquals(com.custompush.core.AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE, state.branchNameTemplate)
        assertEquals("", state.defaultBranchName)
        assertEquals("KEEP", state.noMatchBehavior)
        assertTrue(state.rememberLastUsedOptions)
        assertFalse(state.lastUsedOptionsPresent)
        assertFalse(state.lastUsedPushTags)
        assertTrue(state.lastUsedRunGitHooks)
        assertFalse(state.lastUsedForceWithLease)
        assertTrue(state.lastUsedPushOptionValues.isEmpty())
        assertEquals("", state.lastUsedOtherOptions)
        assertFalse(state.dontAskMrTargetMismatch)
        assertEquals(
            listOf(
                "merge_request.create",
                "merge_request.draft",
                "merge_request.target=master",
                "merge_request.target=hotfix",
                "merge_request.target=formal",
                "merge_request.remove_source_branch",
                "merge_request.squash",
                "merge_request.merge_when_pipeline_succeeds",
                "ci.skip",
            ),
            state.presets.map { it.option },
        )
    }

    @Test
    fun migratesOldSettingsByAppendingMissingDefaults() {
        val old = oldState()
        val settings = CustomPushSettings()
        settings.loadState(old)

        val state = settings.state
        assertEquals(4, CustomPushSettings.CURRENT_SETTINGS_VERSION)
        assertEquals(CustomPushSettings.CURRENT_SETTINGS_VERSION, state.settingsVersion)
        assertTrue("older settings without the flag default to Clean branches", state.cleanBranchesByDefault)
        assertTrue("1.2.1 migration keeps remembering on", state.rememberLastUsedOptions)
        assertFalse("1.2.1 must not invent a last-used history", state.lastUsedOptionsPresent)
        assertFalse(state.dontAskMrTargetMismatch)
        assertEquals(9, state.presets.size)
        val create = state.presets.single { it.option == "merge_request.create" }
        assertEquals("Create MR", create.name)
        assertTrue("existing enabled flag must be preserved", create.enabled)
        val hotfix = state.presets.single { it.option == "merge_request.target=hotfix" }
        val formal = state.presets.single { it.option == "merge_request.target=formal" }
        assertFalse(hotfix.enabled)
        assertFalse(formal.enabled)
    }

    @Test
    fun migrationIsIdempotentAndDoesNotReAddRemovedPresets() {
        val settings = CustomPushSettings()
        settings.loadState(oldState())
        assertEquals(9, settings.state.presets.size)

        // Loading the already-migrated state must not duplicate anything.
        settings.loadState(settings.state)
        assertEquals(9, settings.state.presets.size)

        // A user who deletes a default after migration must not get it back.
        settings.state.presets.removeAll { it.option == "merge_request.target=hotfix" }
        settings.loadState(settings.state)
        assertTrue(settings.state.presets.none { it.option == "merge_request.target=hotfix" })
    }

    @Test
    fun migrationKeepsUserDuplicatesAndDoesNotAddAnotherCopy() {
        val old = oldState()
        old.presets.add(CustomPushSettings.PushOptionPreset("Second skip CI", "ci.skip", false))
        val settings = CustomPushSettings()
        settings.loadState(old)

        assertEquals(10, settings.state.presets.size)
        assertEquals(2, settings.state.presets.count { it.option == "ci.skip" })
        assertEquals(1, settings.state.presets.count { it.option == "merge_request.target=hotfix" })
        assertEquals(1, settings.state.presets.count { it.option == "merge_request.target=formal" })
    }

    private fun oldState(): CustomPushSettings.State = CustomPushSettings.State().apply {
        settingsVersion = 0
        presets = mutableListOf(
            CustomPushSettings.PushOptionPreset("Create MR", "merge_request.create", true),
            CustomPushSettings.PushOptionPreset("Draft merge request", "merge_request.draft", false),
            CustomPushSettings.PushOptionPreset("Target master", "merge_request.target=master", true),
            CustomPushSettings.PushOptionPreset("Remove source branch", "merge_request.remove_source_branch", true),
            CustomPushSettings.PushOptionPreset("Squash commits", "merge_request.squash", false),
            CustomPushSettings.PushOptionPreset(
                "Merge when pipeline succeeds",
                "merge_request.merge_when_pipeline_succeeds",
                true,
            ),
            CustomPushSettings.PushOptionPreset("Skip CI", "ci.skip", false),
        )
    }

    @Test
    fun xmlSerializerRoundTripsFlagsAndPresets() {
        val state = CustomPushSettings.State().apply {
            pushTagsByDefault = true
            runGitHooksByDefault = false
            continueOnError = true
            cleanBranchesByDefault = false
            lastOtherOptions = "-o ci.skip --no-thin"
            autoBranchNamingEnabled = false
            autoAssignOnOpen = false
            groupPatterns = "([A-Z]+-\\d+)"
            branchNameTemplate = "{author}_{group}"
            defaultBranchName = "{user}_main_default"
            noMatchBehavior = "DEFAULT"
            rememberLastUsedOptions = false
            lastUsedOptionsPresent = true
            lastUsedPushTags = true
            lastUsedRunGitHooks = false
            lastUsedForceWithLease = true
            lastUsedPushOptionValues = mutableListOf("merge_request.create", "ci.skip")
            lastUsedOtherOptions = "--no-thin"
            dontAskMrTargetMismatch = true
            presets = mutableListOf(
                CustomPushSettings.PushOptionPreset("Create MR", "merge_request.create", true),
                CustomPushSettings.PushOptionPreset("Skip CI", "ci.skip", false),
            )
        }

        val element = XmlSerializer.serialize(state)
        val restored = XmlSerializer.deserialize(element, CustomPushSettings.State::class.java)

        assertTrue(restored.pushTagsByDefault)
        assertFalse(restored.runGitHooksByDefault)
        assertTrue(restored.continueOnError)
        assertFalse(restored.cleanBranchesByDefault)
        assertEquals("-o ci.skip --no-thin", restored.lastOtherOptions)
        assertFalse(restored.autoBranchNamingEnabled)
        assertFalse(restored.autoAssignOnOpen)
        assertEquals("([A-Z]+-\\d+)", restored.groupPatterns)
        assertEquals("{author}_{group}", restored.branchNameTemplate)
        assertEquals("{user}_main_default", restored.defaultBranchName)
        assertEquals("DEFAULT", restored.noMatchBehavior)
        assertFalse(restored.rememberLastUsedOptions)
        assertTrue(restored.lastUsedOptionsPresent)
        assertTrue(restored.lastUsedPushTags)
        assertFalse(restored.lastUsedRunGitHooks)
        assertTrue(restored.lastUsedForceWithLease)
        assertEquals(listOf("merge_request.create", "ci.skip"), restored.lastUsedPushOptionValues)
        assertEquals("--no-thin", restored.lastUsedOtherOptions)
        assertTrue(restored.dontAskMrTargetMismatch)
        assertEquals(2, restored.presets.size)
        assertEquals("Create MR", restored.presets[0].name)
        assertEquals("merge_request.create", restored.presets[0].option)
        assertTrue(restored.presets[0].enabled)
        assertEquals("Skip CI", restored.presets[1].name)
        assertEquals("ci.skip", restored.presets[1].option)
        assertFalse(restored.presets[1].enabled)
    }

    @Test
    fun deepCopyDoesNotSharePresetInstances() {
        val source = CustomPushSettings.defaultState().apply {
            pushTagsByDefault = true
            lastOtherOptions = "one"
            presets[0].enabled = true
        }
        val copy = CustomPushSettings.deepCopy(source)

        assertTrue(CustomPushSettings.statesEqual(source, copy))
        assertNotSame(source.presets[0], copy.presets[0])

        copy.presets[0].enabled = false
        copy.presets[1].name = "changed"
        copy.lastOtherOptions = "two"
        copy.groupPatterns = "([A-Z]+)"
        copy.defaultBranchName = "changed-default"

        assertTrue(source.presets[0].enabled)
        assertFalse(source.presets[1].name == "changed")
        assertEquals("one", source.lastOtherOptions)
        assertEquals(com.custompush.core.AutoBranchNaming.DEFAULT_GROUP_PATTERNS, source.groupPatterns)
        assertEquals("", source.defaultBranchName)
    }

    @Test
    fun normalizesOptionStrings() {
        assertEquals("merge_request.create", CustomPushSettings.normalizeOption("-o merge_request.create"))
        assertEquals("ci.skip", CustomPushSettings.normalizeOption("  ci.skip  "))
        assertEquals("merge_request.target=master", CustomPushSettings.normalizeOption("--push-option=merge_request.target=master"))
        assertEquals("", CustomPushSettings.normalizeOption("-o"))
        assertEquals("a=b", CustomPushSettings.normalizeOption("-o   a=b"))
    }

    @Test
    fun loadedStateIsADeepCopy() {
        val settings = CustomPushSettings()
        val incoming = CustomPushSettings.State().apply {
            pushTagsByDefault = true
            presets = mutableListOf(CustomPushSettings.PushOptionPreset("x", "ci.skip", true))
        }
        settings.loadState(incoming)
        incoming.presets[0].option = "changed"

        assertEquals("ci.skip", settings.state.presets[0].option)
        assertTrue(settings.state.pushTagsByDefault)
    }

    @Test
    fun stateEqualityComparesPresetContent() {
        val first = CustomPushSettings.defaultState()
        val second = CustomPushSettings.deepCopy(first)
        assertTrue(CustomPushSettings.statesEqual(first, second))

        second.presets[0].name = "different"
        assertFalse(CustomPushSettings.statesEqual(first, second))

        second.presets[0].name = first.presets[0].name
        second.branchNameTemplate = "{group}"
        assertFalse(CustomPushSettings.statesEqual(first, second))

        second.branchNameTemplate = first.branchNameTemplate
        second.cleanBranchesByDefault = false
        assertFalse("changing the default Clean branches flag must mark settings dirty", CustomPushSettings.statesEqual(first, second))
    }

    @Test
    fun migrationFromVersion3KeepsOldFreeFormTextButStartsWithoutFullHistory() {
        val old = CustomPushSettings.defaultState().apply {
            settingsVersion = 3
            lastOtherOptions = "--no-thin"
            rememberLastUsedOptions = false
            lastUsedOptionsPresent = true
            lastUsedPushTags = true
            dontAskMrTargetMismatch = true
        }
        val settings = CustomPushSettings()
        settings.loadState(old)

        assertEquals(4, settings.state.settingsVersion)
        assertTrue(settings.state.rememberLastUsedOptions)
        assertFalse(settings.state.lastUsedOptionsPresent)
        assertFalse(settings.state.lastUsedPushTags)
        assertFalse(settings.state.dontAskMrTargetMismatch)
        // The legacy free-form field keeps prefilling "Other options".
        assertEquals("--no-thin", settings.state.lastOtherOptions)
    }

    @Test
    fun deepCopyCopiesRememberedOptionsAndDoNotAskFlag() {
        val source = CustomPushSettings.defaultState().apply {
            rememberLastUsedOptions = false
            lastUsedOptionsPresent = true
            lastUsedPushTags = true
            lastUsedRunGitHooks = false
            lastUsedForceWithLease = true
            lastUsedPushOptionValues = mutableListOf("ci.skip")
            lastUsedOtherOptions = "--no-thin"
            dontAskMrTargetMismatch = true
        }
        val copy = CustomPushSettings.deepCopy(source)

        assertTrue(CustomPushSettings.statesEqual(source, copy))
        assertNotSame(source.lastUsedPushOptionValues, copy.lastUsedPushOptionValues)
        copy.lastUsedPushOptionValues.add("merge_request.create")
        copy.lastUsedOtherOptions = "changed"
        copy.dontAskMrTargetMismatch = false

        assertEquals(listOf("ci.skip"), source.lastUsedPushOptionValues)
        assertEquals("--no-thin", source.lastUsedOtherOptions)
        assertTrue(source.dontAskMrTargetMismatch)
    }

    @Test
    fun migrationFillsAutoNamingDefaultsForOldVersion() {
        val old = oldState().apply {
            settingsVersion = 2
            groupPatterns = ""
            branchNameTemplate = ""
        }
        val settings = CustomPushSettings()
        settings.loadState(old)

        assertEquals(CustomPushSettings.CURRENT_SETTINGS_VERSION, settings.state.settingsVersion)
        assertEquals(com.custompush.core.AutoBranchNaming.DEFAULT_GROUP_PATTERNS, settings.state.groupPatterns)
        assertEquals(com.custompush.core.AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE, settings.state.branchNameTemplate)
    }
}
