package com.custompush.settings

import com.custompush.core.AutoBranchNaming
import com.custompush.core.NoMatchBehavior
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/**
 * Application level settings, persisted to `custom-push.xml` in the IDE config
 * directory. The state bean is public with mutable properties for XmlSerializer.
 */
@State(name = "CustomPushSettings", storages = [Storage("custom-push.xml")])
class CustomPushSettings : PersistentStateComponent<CustomPushSettings.State> {

    /** Public no-arg bean because XmlSerializer needs to instantiate it. */
    class State() {
        var pushTagsByDefault: Boolean = false
        var runGitHooksByDefault: Boolean = true
        var continueOnError: Boolean = false
        var lastOtherOptions: String = ""
        var presets: MutableList<PushOptionPreset> = mutableListOf()

        var autoBranchNamingEnabled: Boolean = true
        var autoAssignOnOpen: Boolean = true
        var groupPatterns: String = AutoBranchNaming.DEFAULT_GROUP_PATTERNS
        var branchNameTemplate: String = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE
        var defaultBranchName: String = ""
        var noMatchBehavior: String = NoMatchBehavior.KEEP.name

        /** 0 in the 1.0.0 XML, 2 after preset migration, 3 after auto-naming fields. */
        var settingsVersion: Int = 0
    }

    /** One selectable `-o value` preset shown in the dialog. */
    class PushOptionPreset() {
        var enabled: Boolean = false
        var name: String = ""
        var option: String = ""

        constructor(name: String, option: String, enabled: Boolean = false) : this() {
            this.name = name
            this.option = option
            this.enabled = enabled
        }
    }

    private var myState: State = defaultState()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        val loaded = deepCopy(state)
        if (loaded.settingsVersion < 2) {
            appendMissingDefaultPresets(loaded)
        }
        if (loaded.settingsVersion < 3) {
            if (loaded.groupPatterns.isBlank()) {
                loaded.groupPatterns = AutoBranchNaming.DEFAULT_GROUP_PATTERNS
            }
            if (loaded.branchNameTemplate.isBlank()) {
                loaded.branchNameTemplate = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE
            }
        }
        if (loaded.settingsVersion < CURRENT_SETTINGS_VERSION) {
            loaded.settingsVersion = CURRENT_SETTINGS_VERSION
        }
        myState = loaded
    }

    companion object {
        const val CURRENT_SETTINGS_VERSION: Int = 3

        fun getInstance(): CustomPushSettings =
            ApplicationManager.getApplication().getService(CustomPushSettings::class.java)

        fun defaultPresets(): MutableList<PushOptionPreset> = mutableListOf(
            PushOptionPreset("Create merge request", "merge_request.create"),
            PushOptionPreset("Draft merge request", "merge_request.draft"),
            PushOptionPreset("Target master", "merge_request.target=master"),
            PushOptionPreset("Target hotfix", "merge_request.target=hotfix"),
            PushOptionPreset("Target formal", "merge_request.target=formal"),
            PushOptionPreset("Remove source branch", "merge_request.remove_source_branch"),
            PushOptionPreset("Squash commits", "merge_request.squash"),
            PushOptionPreset("Merge when pipeline succeeds", "merge_request.merge_when_pipeline_succeeds"),
            PushOptionPreset("Skip CI", "ci.skip"),
        )

        fun defaultState(): State = State().also {
            it.pushTagsByDefault = false
            it.runGitHooksByDefault = true
            it.continueOnError = false
            it.lastOtherOptions = ""
            it.autoBranchNamingEnabled = true
            it.autoAssignOnOpen = true
            it.groupPatterns = AutoBranchNaming.DEFAULT_GROUP_PATTERNS
            it.branchNameTemplate = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE
            it.defaultBranchName = ""
            it.noMatchBehavior = NoMatchBehavior.KEEP.name
            it.settingsVersion = CURRENT_SETTINGS_VERSION
            it.presets = defaultPresets()
        }

        /**
         * Appends default presets that are missing from an existing settings
         * file. Existing entries (including a user's enabled flag and names) are
         * never overwritten or duplicated.
         */
        fun appendMissingDefaultPresets(state: State) {
            val existingOptions = state.presets
                .map { normalizeOption(it.option) }
                .filter { it.isNotEmpty() }
                .toMutableSet()
            for (default in defaultPresets()) {
                val value = normalizeOption(default.option)
                if (value.isNotEmpty() && existingOptions.add(value)) {
                    state.presets.add(PushOptionPreset(default.name, default.option, default.enabled))
                }
            }
        }

        fun statesEqual(first: State, second: State): Boolean =
            first.pushTagsByDefault == second.pushTagsByDefault &&
                first.runGitHooksByDefault == second.runGitHooksByDefault &&
                first.continueOnError == second.continueOnError &&
                first.lastOtherOptions == second.lastOtherOptions &&
                first.autoBranchNamingEnabled == second.autoBranchNamingEnabled &&
                first.autoAssignOnOpen == second.autoAssignOnOpen &&
                first.groupPatterns == second.groupPatterns &&
                first.branchNameTemplate == second.branchNameTemplate &&
                first.defaultBranchName == second.defaultBranchName &&
                first.noMatchBehavior == second.noMatchBehavior &&
                first.presets.size == second.presets.size &&
                first.presets.indices.all { index ->
                    val a = first.presets[index]
                    val b = second.presets[index]
                    a.enabled == b.enabled && a.name == b.name && a.option == b.option
                }

        fun deepCopy(source: State): State = State().also { copy ->
            copy.pushTagsByDefault = source.pushTagsByDefault
            copy.runGitHooksByDefault = source.runGitHooksByDefault
            copy.continueOnError = source.continueOnError
            copy.lastOtherOptions = source.lastOtherOptions
            copy.autoBranchNamingEnabled = source.autoBranchNamingEnabled
            copy.autoAssignOnOpen = source.autoAssignOnOpen
            copy.groupPatterns = source.groupPatterns
            copy.branchNameTemplate = source.branchNameTemplate
            copy.defaultBranchName = source.defaultBranchName
            copy.noMatchBehavior = source.noMatchBehavior
            copy.settingsVersion = source.settingsVersion
            copy.presets = source.presets.map {
                PushOptionPreset(it.name, it.option, it.enabled)
            }.toMutableList()
        }

        /**
         * Accepts `-o value`, `--push-option=value` or a bare value and returns
         * only the push option value used by `git push -o`.
         */
        fun normalizeOption(raw: String): String {
            val trimmed = raw.trim()
            return when {
                trimmed == "-o" -> ""
                trimmed.startsWith("-o ") -> trimmed.substring(3).trim()
                trimmed.startsWith("-o\t") -> trimmed.substring(3).trim()
                trimmed.startsWith("--push-option=") -> trimmed.removePrefix("--push-option=").trim()
                trimmed.startsWith("--push-option ") -> trimmed.removePrefix("--push-option ").trim()
                else -> trimmed
            }
        }
    }
}
