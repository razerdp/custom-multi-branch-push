# Changelog

All notable changes to this project are documented here.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project uses semantic versioning.

## [1.3.2] - 2026-12-16

### Changed

- Clean branches is now the default push mode: the dialog opens with **Clean
  branches (one MR per ticket)** ticked. Unticking it for a single push still uses
  regular or squash-rebuilt push mode. Settings | Tools | Custom Push gains **Use
  Clean branches (one MR per ticket) by default** (on by default; older settings
  files without the flag migrate implicitly to on).

### Fixed

- GitLab merge-request titles no longer fall back to the source branch name on
  multi-commit pushes. When `merge_request.create` / `mr.create` is requested and
  no explicit `merge_request.title` / `mr.title` option is present, each target
  branch now adds `merge_request.title=<newest selected commit subject>` (the
  branch's own tip commit in a normal multi-branch push; the newest selected
  original commit for Clean branches and generated commits). Explicit title
  presets or free-form Other options are preserved and win. The title candidate is
  passed per push command, so different target branches in one push get different
  titles, and it is not added when no MR creation was requested.

### Tests

- Added tests for title injection with dedicated and free-form create options,
  explicit title precedence including `mr.*` aliases, subject normalization,
  Clean branch options and per-branch candidate titles in generated push commands.
- Added settings tests that Clean branches defaults to on, survives XML
  serialization, is copied by deepCopy and marks settings dirty when toggled.

## [1.3.1] - 2026-12-16

### Added

- A native-macro-style placeholder picker in **Settings | Tools | Custom Push**:
  the Branch name template and Default branch name fields have a `+` button that
  opens a list of the six placeholders (`{user}`, `{author}`, `{baseBranch}`,
  `{group}`, `{shortHash}`, `{date}`) with a description and example for each.
  Choosing one inserts it at the caret or replaces the selected range; the live
  Auto branch preview updates immediately.

### Changed

- Renamed the table toolbar actions to **Mark selected for squash** and **Clear
  squash marks**, with tooltips explaining that they only toggle per-row marks.
  Generated commits are still prepared only when PUSH is pressed and confirmed in
  the preview; the local branch remains untouched.

### Tests

- Added placeholder-catalogue and insertion tests: all six tokens render in
  order, insertion at the caret, replacement of a selection, clamped positions
  and rejection of unknown tokens.

## [1.3.0] - 2026-12-16

### Added

- Per-row Squash checkboxes plus a master **Squash commits** checkbox that
  auto-ticks every row. The toolbar can tick or untick several selected rows at
  once. Inside one target branch, consecutive ticked commits (oldest first) are
  folded into one generated commit while unticked commits stay separate.
- Editable author for generated commits: the Author column shows
  `Name <email>` for every selected commit and can be edited per row. Invalid
  author text on a selected row blocks PUSH until fixed.
- Squash and author edits work in both push modes:
  - **Clean branches** rebuilds every ticket from the remote base as before and
    now applies the Squash ticks and author edits to the generated commits.
  - A **regular push** rebuilds only the target branches whose selected rows have
    a Squash tick or an author edit. Those branches push their generated tip,
    while all other branches keep their original commits and refspecs. The
    regular push options (MR target, presets, hooks, tags, force-with-lease) are
    used unchanged. A preview lists the generated tips before anything is pushed.
- Squashed runs preserve the newest ticked commit's author identity and author
  date, including an author edit made on that newest row; edits on older ticked
  rows are not used because those commits are folded away. Full messages are
  decoded strictly with each commit's declared `encoding` header (UTF-8 when
  absent), joined oldest to newest with a blank line between them and written as
  UTF-8. Unsupported or undecodable messages fail the group with a clear error
  instead of producing corrupted text. Unticked commits keep their own author,
  message and author date, with only name/email replaced when edited.

### Changed

- Regular-push ancestor warnings are suppressed only for rebuilt branches; groups
  still pushing original commits keep the warning. When commits are generated,
  free-form Other options are limited to `-o` / `--push-option` values so they
  cannot add another refspec beside the generated tip.
- Generated commits, including squashed intermediates, are referenced by the
  temporary anchor while they are built and cleaned up on cancellation, preview
  cancel, HEAD change, preparation errors and after the push. Local branches,
  the index and the working tree stay untouched.

### Fixed

- Editing the target branch no longer logs `IllegalStateException: Attempt to
  mutate in notification` in the IDE. `BranchComboEditor` used to replace the
  combo model synchronously from its `DocumentListener`; filtering is now
  coalesced to a later EDT turn, preserves the typed text and caret, and ignores
  stale callbacks after editing stops (`idea.log` entries blamed on
  `BranchComboEditor.refilter` in 1.0.4 through 1.2.4).

### Tests

- Added tests for author parsing/validation, squash unit planning, regular-mode
  rebuild classification, generated push argument validation, real Git squash
  and partial-squash commits (trees, parents, authors, dates, messages, anchors
  and conflicts) and the Swing branch editor regression.

## [1.2.4] - 2026-12-08

### Changed

- Signed build only: the code, settings, UI and screenshots are identical to 1.2.3,
  with no feature or behaviour changes. 1.2.3 was published to the Marketplace as an
  unsigned package, so the IDE could not verify its author; 1.2.4 is signed with the
  same certificate as the earlier releases, so the author and the archive integrity
  can be verified.
- Version 1.2.4; plugin manifest, README, change notes and Marketplace upload guide
  updated. The 1.2.3 package, tag and screenshots are unchanged.

## [1.2.3] - 2026-12-08

### Changed

- The MR target is a single-choice dropdown (`None` plus the configured
  `merge_request.target=...` presets) instead of several ticked target options, so
  one push cannot request multiple targets. The remaining push options are still
  checkboxes. A target saved by an earlier version among the options is restored
  into the dropdown.
- The push option block is laid out in aligned rows: the Push tags / Run Git hooks /
  Force with lease / Clean branches toggles on one row, the MR target row, a
  three-column grid for the remaining push options, then Other options and the
  status line. Spacing and column widths are consistent, and the block follows the
  IDE light/dark theme.
- In clean mode the MR target dropdown is disabled, because a clean branch is always
  pushed to the upstream base branch.
- Version 1.2.3; README, plugin description/change notes, Marketplace description,
  upload guide and the 02-options screenshot updated. The 1.2.2 package and tags are
  unchanged.

### Tests

- Added and updated tests for the single-target selection model, target extraction
  from presets and remembered options, legacy option normalization, and clean-mode
  target handling.

## [1.2.2] - 2026-12-07

### Added

- The push dialog remembers the last confirmed push options: Push tags, Run Git
  hooks, Force with lease, the selected preset push-option values and the free-form
  “Other options” text. PUSH saves the selection; CANCEL and closing the dialog do
  not overwrite it. A selection saved by an earlier run is restored when the dialog
  opens; a file without history falls back to the existing defaults and enabled
  presets.
- A settings toggle, **Remember last used push options**, is on by default. When it
  is off, the dialog starts from the defaults/presets and saves nothing; the stored
  history is kept, so re-enabling restores it.
- A localized MR target/upstream reminder: when the selected
  `merge_request.target` differs from the current branch's upstream (for example
  target `formal` versus upstream `origin/master`), the dialog shows a friendly
  Continue/Cancel confirmation before pushing. The reminder is advisory, is skipped
  when no target is selected, and offers **Don't ask again**, which is persisted.
  A settings checkbox re-enables the warning.
- English and Chinese resource bundles for the reminder, selected by the IDE locale:
  title, message and buttons are localized.
- Clean mode uses the same remembered options. Its MR target is always the upstream
  base, so the target reminder is not shown in clean mode.

### Changed

- Settings migration version 4: settings written by 1.2.1 and older migrate with
  remembering enabled and no complete history, preserving the previous defaults and
  the legacy free-form “Other options” prefill.
- Version 1.2.2; README, plugin description/change notes, Marketplace description,
  upload guide and screenshots updated. The 1.2.1 clean package and tags are
  unchanged.

### Tests

- Added tests for saving/restoring every remembered field, CANCEL leaving history
  untouched, no-history defaults, disabling remembering, settings migration, XML
  serialization, selected/other option normalization, target extraction from every
  `-o`/`--push-option` form, equal/missing/mismatched targets, “Don't ask again”,
  clean-mode target handling, and the EN/ZH resource keys.

## [1.2.1] - 2026-12-07

### Changed

- Re-released the clean branch feature as 1.2.1 and removed the stacked-MR
  implementation from `main`. The `v1.2.0` tag remains a historical stacked
  release; `v1.2.1` is the clean branch release. No stacked MR target or stacked
  code remains.
- Clean mode keeps the 1.2.0 clean guarantees: one branch/MR per ticket, remote
  base only, merge-tree/commit-tree replay preserving author/date/message,
  preview before push, conflict groups reported but not pushed, serial pushes,
  and temporary anchor refs scoped to one run.
- Clean mode accepts only `-o`/`--push-option` free-form arguments, refuses tags,
  and rejects merge/root commits. Git 2.40+ is required.

### Preserved

- 1.1.0, 1.0.5 and 1.0.4 behavior and release artifacts are unchanged.
- The clean 1.2.0 package is preserved locally as a separate artifact; only the
  version/tag for the public clean release is 1.2.1.

## [1.2.0] - 2026-12-07

### Added

- Clean branches: prepare one clean branch per ticket from the base branch, so a
  merge request contains only that ticket's commits. Each selected commit is
  replayed with `git merge-tree --write-tree` (three-way merge against the
  commit's first parent) and stored with `git commit-tree`; the original author,
  date and full message are preserved and the current user stays the committer.
- A clean preview lists every group with its base, target branch, clean SHA,
  commit count and Ready/Conflict status before anything is pushed. Conflict
  groups are reported with their paths and are never pushed.
- Clean pushes are serial per ticket, target the base branch, request a merge
  request and squash, and use a temporary anchor ref that is deleted after the
  push. No checkout, worktree, index or history rewrite is used; the original
  branch and its commits stay untouched.
- Per-group push status for clean pushes; a failed group does not roll back an
  earlier successful clean push and `Continue pushing remaining branches after a
  failure` still controls later groups.
- Clean mode validates its free-form arguments: only `-o`/`--push-option` values are
  accepted, tags are refused, and the canonical MR target/squash/create options are
  enforced. Temporary anchor refs are unique per run.
- Merge commits and root commits are rejected in clean mode because a merge's
  first-parent delta can contain another ticket's commits.

### Changed

- The clean branch implementation replaces the earlier stacked-MR experiment.
  Stacked MRs cannot isolate tickets under a squash-merge workflow because
  pushing any commit still sends its ancestors.

### Requirements

- Clean branches require Git 2.40 or newer (`git merge-tree --write-tree`).

## [1.1.0] - 2026-12-07

### Added

- Deterministic auto branch naming: one regex per line, first capture group is the
  group key, first matching pattern wins. Defaults cover `#ticket` and `JIRA-123`;
  users can edit, add or remove rules.
- Branch templates with `{user}`, `{author}`, `{baseBranch}`, `{group}`,
  `{shortHash}` and `{date}` placeholders. `{user}` falls back from Git
  `user.name` to the email prefix and then `user`.
- Git-ref legalization for spaces, slashes, `..`, `@{`, `.lock`, leading/trailing
  dots, invalid characters and overlong names, with default-branch and
  `custom_push_<shortHash>` fallbacks.
- Configurable default branch name and unmatched-commit behavior: keep target,
  use the default branch, or create one branch per unmatched commit.
- Auto assign button and optional auto-fill on dialog open. Manually edited target
  rows are preserved across Auto assign and refresh.
- Settings migration to version 3; existing presets and 1.0.x settings are kept.

### Fixed

- Repository lookup for the action now runs on a background task instead of the
  EDT, fixing the IntelliJ 2025.3 "Do not call synchronous repository update in
  EDT" warning. A static regression guard covers the action call shape.
- The dialog loads snapshots off the EDT while showing progress.

### Preserved

- Per-commit target branches, multi-branch pushes, push options, tags, hooks,
  force-with-lease, async HEAD validation, bounded Git output and strict text
  decoding from 1.0.5.

## [1.0.5] - 2026-12-07

### Fixed

- HEAD validation on PUSH now runs on a background thread. PUSH is disabled while
  the check is in progress, duplicate clicks are ignored, failures show a clear
  error, and a moved HEAD refreshes the commit list instead of pushing a stale plan.
- Git stdout and stderr are read through a configurable hard cap (64 MiB per stream
  by default). Oversized output terminates the Git process and returns a readable
  error instead of growing the IDE heap without limit.
- File content is decoded strictly: UTF-8 first, then the platform charset and
  GB18030. Binary content (NUL bytes) or bytes that cannot be decoded reliably are
  reported with a clear message instead of being silently replaced with U+FFFD.
- Changed-file lists use the same strict decoding path (NUL-separated `-z` records
  remain supported).

### Tests

- Added executor-based tests proving the slow HEAD check never runs on the EDT and
  does not block the caller, plus limit tests for stdout/stderr and decoding tests
  for UTF-8, GB18030, Western text, binary and invalid bytes.

## [1.0.4] - 2026-12-04

### Fixed

- The changed-files summary now counts renamed and copied files as their own
  categories. Rename/copy entries previously shared the modified category, so the
  summary could not be reconciled with the tree's "Renamed" / "Copied" labels.
  Both the tree and the summary now use one status model, and the category counts
  add up to the displayed file total.
- Added regression tests covering R and C categories, renamed/copied counts, and
  the total/leaf count invariant.

### Changed

- Regenerated the main-window screenshot with the corrected summary and a selected
  file so the Show Diff action is visibly enabled.

## [1.0.3] - 2026-12-04

### Changed

- Replaced the embedded diff preview with a changed-files tree for the focused
  commit. Directories show cumulative file counts; file nodes use native
  IntelliJ VCS status colours/icons.
- Added a summary line with total files and added/modified/deleted counts.
- Added a right-side toolbar: Show Diff, Expand All, Collapse All.
- Double-click a file, press Ctrl+D, or use Show Diff to open the native IntelliJ
  diff viewer. No diff content is loaded automatically when selecting a commit.
- File lists are loaded asynchronously with a modality-safe callback, cached by
  commit hash, and guarded by generation tokens so stale results cannot replace a
  newer selection.
- Multi-row commit selection now follows the focused (lead) row for the right panel.

### Fixed

- The changed-files list is read with `git diff-tree --root --name-status -r -M -C`,
  including root commits and rename/copy detection.

### Preserved

- Per-commit target branches, multi-branch pushes, push options, tags, hooks,
  force-with-lease, settings persistence and migration, refresh and HEAD-change
  handling.

## [1.0.2] - 2026-12-04

First public release on the JetBrains Marketplace.

### Added

- Per-commit target branch selection: tick commits and assign each commit (or a
  bulk selection) to a different remote branch.
- Push multiple commit groups to multiple branches in one operation.
- Commit file list and text diff inside the push dialog, using the IDE diff viewer.
- GitLab-style push options (`-o merge_request.*`, `-o ci.skip`, and free-form
  options) stored in IDE settings.
- Settings page under **Settings | Tools | Custom Push** with editable option
  presets, tag/hook defaults, and continue-on-error behavior.
- Branch filter in the target-branch editor, including local and remote branches
  such as `formal` and `hotfix`.
- `Target hotfix` and `Target formal` option presets.
- `Refresh` button and automatic refresh when HEAD changes; selections and target
  branches are preserved by commit hash.
- Migration of existing 1.0.x settings that do not contain the new presets or the
  settings version field.
- Original light/dark plugin icons.

### Fixed

- The diff panel could remain on “Loading changes…” inside the modal dialog.
  Background completion callbacks now use `ModalityState.any()`.
- Read-only Git commands no longer depend on Git4Idea’s authentication/built-in
  server preparation; they run as a direct Git process with a hard timeout.
- The snapshot HEAD is read live instead of from a possibly stale repository cache,
  preventing false “HEAD has changed” errors.
- The push-options section is aligned with `GridBagLayout` and no longer overlaps
  at different dialog sizes.
- The target-branch column is wide enough for common branch names.

## [1.0.1] - 2026-12-04

### Added

- Refresh support and HEAD-change recovery.
- Branch filtering and the `formal` / `hotfix` presets.
- Settings migration for existing installations.
- Improved option layout and target-column width.

### Fixed

- Diff loading in the modal dialog.
- Stale HEAD detection.
- Removed use of `GitCommandResult.cancelled()`, which is absent in 2026.3.

## [1.0.0] - 2026-12-03

### Added

- Initial implementation: unpushed commit list, per-commit target branches,
  multi-branch sequential push, diff preview, push options, and settings.
