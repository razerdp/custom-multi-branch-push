# Changelog

All notable changes to this project are documented here.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project uses semantic versioning.

## [1.2.0] - 2026-12-07

### Added

- **Stacked MRs** toggle. Selected groups are pushed oldest to newest: the oldest
  group's merge request targets the base branch, and each next group's merge
  request targets the previous group's branch. Each MR then shows only its own
  group's diff while the branch keeps its ancestors. No worktree, rebase,
  cherry-pick or commit rewriting is used.
- The dialog previews the whole chain (`branch -> MR target`, commit counts, base
  branch) before pushing and warns when a global `merge_request.target` option is
  overridden by the stack targets.
- Each stacked push carries its own push options: `merge_request.target` is
  replaced with the previous branch, every other option (including
  `merge_request.create`, `merge_request.draft`, `ci.skip`) is preserved.
- The result summary lists each branch with its MR target. A failed or skipped
  branch keeps its target, successful branches are never rolled back, and the
  remaining branches continue when continue-on-error is enabled.
- Non-contiguous groups are reported before pushing: if the commits between two
  stack tips are not exactly one group's commits (interleaved groups or
  unselected commits in between), the MR cannot isolate that group without
  rewriting history.
- The commit list is read with `git log --topo-order`, so stack ordering follows
  commit ancestry even when commit timestamps are skewed.

### Preserved

- 1.1.0 auto branch naming, automatic target assignment and settings migration.
- 1.1.0 asynchronous repository lookup and snapshot loading.
- 1.0.5 async HEAD validation, bounded Git output and strict text decoding.
- Per-commit targets, multi-branch pushes, tags, hooks, force-with-lease and
  GitLab push options for non-stacked pushes.

### Tests

- 123 unit/integration tests. New coverage: 5 commits / 5 branches ordering and
  MR targets, ancestor retention, per-group target override with other options
  preserved, failed middle branch with continue-on-error and target retention,
  non-contiguous warnings, and a real Git test proving no worktree or extra local
  branch is created.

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
