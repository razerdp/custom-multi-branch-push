package com.custompush.settings

import com.custompush.core.AutoBranchNaming
import com.custompush.core.MrTargetReminder
import com.custompush.core.NoMatchBehavior
import com.custompush.core.PushOptionSelection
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

        /** Push dialog opens with Clean branches (one MR per ticket) ticked. */
        var cleanBranchesByDefault: Boolean = true
        var lastOtherOptions: String = ""
        var presets: MutableList<PushOptionPreset> = mutableListOf()

        var autoBranchNamingEnabled: Boolean = true
        var autoAssignOnOpen: Boolean = true
        var groupPatterns: String = AutoBranchNaming.DEFAULT_GROUP_PATTERNS
        var branchNameTemplate: String = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE
        var defaultBranchName: String = ""
        var noMatchBehavior: String = NoMatchBehavior.KEEP.name

        /** When false the dialog always starts from the defaults/presets and saves nothing. */
        var rememberLastUsedOptions: Boolean = true

        /** True once a complete selection was saved by PUSH; absent in migrated files. */
        var lastUsedOptionsPresent: Boolean = false
        var lastUsedPushTags: Boolean = false
        var lastUsedRunGitHooks: Boolean = true
        var lastUsedForceWithLease: Boolean = false
        var lastUsedPushOptionValues: MutableList<String> = mutableListOf()
        var lastUsedOtherOptions: String = ""

        /** Set by the reminder's "Don't ask again" checkbox; false keeps warning. */
        var dontAskMrTargetMismatch: Boolean = false

        /** 0 in 1.0.0, 2 after preset migration, 3 after auto-naming, 4 after remembered options. */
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
        if (loaded.settingsVersion < 4) {
            // 1.2.1 and older never stored a complete last-used selection. Keep
            // remembering enabled but start from the existing defaults/presets
            // instead of inventing a history entry.
            loaded.rememberLastUsedOptions = true
            loaded.lastUsedOptionsPresent = false
            loaded.lastUsedPushTags = false
            loaded.lastUsedRunGitHooks = true
            loaded.lastUsedForceWithLease = false
            loaded.lastUsedPushOptionValues = mutableListOf()
            loaded.lastUsedOtherOptions = ""
            loaded.dontAskMrTargetMismatch = false
        }
        if (loaded.settingsVersion < CURRENT_SETTINGS_VERSION) {
            loaded.settingsVersion = CURRENT_SETTINGS_VERSION
        }
        myState = loaded
    }

    companion object {
        const val CURRENT_SETTINGS_VERSION: Int = 4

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
            it.cleanBranchesByDefault = true
            it.lastOtherOptions = ""
            it.autoBranchNamingEnabled = true
            it.autoAssignOnOpen = true
            it.groupPatterns = AutoBranchNaming.DEFAULT_GROUP_PATTERNS
            it.branchNameTemplate = AutoBranchNaming.DEFAULT_BRANCH_TEMPLATE
            it.defaultBranchName = ""
            it.noMatchBehavior = NoMatchBehavior.KEEP.name
            it.rememberLastUsedOptions = true
            it.lastUsedOptionsPresent = false
            it.lastUsedPushTags = false
            it.lastUsedRunGitHooks = true
            it.lastUsedForceWithLease = false
            it.lastUsedPushOptionValues = mutableListOf()
            it.lastUsedOtherOptions = ""
            it.dontAskMrTargetMismatch = false
            it.settingsVersion = CURRENT_SETTINGS_VERSION
            it.presets = defaultPresets()
        }

        /**
         * The selection the dialog should open with.
         *
         * A complete saved selection is restored only while remembering is
         * enabled. Otherwise the pre-1.2.2 behavior is used: tag/hook defaults,
         * enabled presets and the last free-form text.
         */
        fun initialSelection(state: State): PushOptionSelection {
            if (state.rememberLastUsedOptions && state.lastUsedOptionsPresent) {
                return splitMrTarget(
                    PushOptionSelection(
                        pushTags = state.lastUsedPushTags,
                        runGitHooks = state.lastUsedRunGitHooks,
                        forceWithLease = state.lastUsedForceWithLease,
                        pushOptionValues = normalizeOptionList(state.lastUsedPushOptionValues),
                        otherOptionsText = state.lastUsedOtherOptions,
                    ),
                )
            }
            return splitMrTarget(
                PushOptionSelection(
                    pushTags = state.pushTagsByDefault,
                    runGitHooks = state.runGitHooksByDefault,
                    forceWithLease = false,
                    pushOptionValues = normalizeOptionList(
                        state.presets.filter { it.enabled }.map { it.option },
                    ),
                    otherOptionsText = if (state.rememberLastUsedOptions) state.lastOtherOptions else "",
                ),
            )
        }

        /**
         * Target values configured by the presets, in preset order and without
         * duplicates. The dropdown uses these as its choices; one target is
         * selected independently of the preset's enabled checkbox.
         */
        fun targetOptions(state: State): List<String> {
            val values = LinkedHashSet<String>()
            for (preset in state.presets) {
                val value = normalizeOption(preset.option)
                if (value.isEmpty()) continue
                MrTargetReminder.targetInOption(value)?.let { values.add(it) }
            }
            return values.toList()
        }

        /**
         * Older settings can contain a target among the selected preset values.
         * Move it into [PushOptionSelection.mrTarget]; if several target values
         * are present, the last one wins (matching the last `-o` on the argv).
         */
        private fun splitMrTarget(selection: PushOptionSelection): PushOptionSelection {
            var target = selection.mrTarget
            val otherValues = mutableListOf<String>()
            for (value in selection.pushOptionValues) {
                val parsed = MrTargetReminder.targetInOption(value)
                if (parsed != null) target = parsed else otherValues += value
            }
            return selection.copy(pushOptionValues = otherValues, mrTarget = target)
        }

        /**
         * Stores the selection confirmed by PUSH. Cancel never calls this, so a
         * discarded dialog leaves the saved history untouched. When remembering
         * is disabled nothing is written.
         */
        fun saveLastUsedOptions(state: State, selection: PushOptionSelection) {
            if (!state.rememberLastUsedOptions) return
            state.lastUsedOptionsPresent = true
            state.lastUsedPushTags = selection.pushTags
            state.lastUsedRunGitHooks = selection.runGitHooks
            state.lastUsedForceWithLease = selection.forceWithLease
            val values = normalizeOptionList(selection.pushOptionValues)
                .filter { MrTargetReminder.targetInOption(it) == null }
                .toMutableList()
            selection.resolvedMrTarget()?.let { values += MrTargetReminder.optionFor(it) }
            state.lastUsedPushOptionValues = values
            state.lastUsedOtherOptions = selection.otherOptionsText
            // Keep the legacy field in sync so an older plugin build still sees
            // the free-form text after a downgrade.
            state.lastOtherOptions = selection.otherOptionsText
        }

        /** Trims, normalizes and de-duplicates push-option values, preserving order. */
        fun normalizeOptionList(values: Iterable<String>): List<String> {
            val seen = LinkedHashSet<String>()
            for (raw in values) {
                val value = normalizeOption(raw)
                if (value.isNotEmpty()) seen.add(value)
            }
            return seen.toList()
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
                first.cleanBranchesByDefault == second.cleanBranchesByDefault &&
                first.lastOtherOptions == second.lastOtherOptions &&
                first.autoBranchNamingEnabled == second.autoBranchNamingEnabled &&
                first.autoAssignOnOpen == second.autoAssignOnOpen &&
                first.groupPatterns == second.groupPatterns &&
                first.branchNameTemplate == second.branchNameTemplate &&
                first.defaultBranchName == second.defaultBranchName &&
                first.noMatchBehavior == second.noMatchBehavior &&
                first.rememberLastUsedOptions == second.rememberLastUsedOptions &&
                first.lastUsedOptionsPresent == second.lastUsedOptionsPresent &&
                first.lastUsedPushTags == second.lastUsedPushTags &&
                first.lastUsedRunGitHooks == second.lastUsedRunGitHooks &&
                first.lastUsedForceWithLease == second.lastUsedForceWithLease &&
                first.lastUsedPushOptionValues == second.lastUsedPushOptionValues &&
                first.lastUsedOtherOptions == second.lastUsedOtherOptions &&
                first.dontAskMrTargetMismatch == second.dontAskMrTargetMismatch &&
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
            copy.cleanBranchesByDefault = source.cleanBranchesByDefault
            copy.lastOtherOptions = source.lastOtherOptions
            copy.autoBranchNamingEnabled = source.autoBranchNamingEnabled
            copy.autoAssignOnOpen = source.autoAssignOnOpen
            copy.groupPatterns = source.groupPatterns
            copy.branchNameTemplate = source.branchNameTemplate
            copy.defaultBranchName = source.defaultBranchName
            copy.noMatchBehavior = source.noMatchBehavior
            copy.rememberLastUsedOptions = source.rememberLastUsedOptions
            copy.lastUsedOptionsPresent = source.lastUsedOptionsPresent
            copy.lastUsedPushTags = source.lastUsedPushTags
            copy.lastUsedRunGitHooks = source.lastUsedRunGitHooks
            copy.lastUsedForceWithLease = source.lastUsedForceWithLease
            copy.lastUsedPushOptionValues = source.lastUsedPushOptionValues.toMutableList()
            copy.lastUsedOtherOptions = source.lastUsedOtherOptions
            copy.dontAskMrTargetMismatch = source.dontAskMrTargetMismatch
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
