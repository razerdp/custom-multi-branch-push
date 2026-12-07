# Custom Multi-Branch Push

A PyCharm / IntelliJ IDEA plugin that makes Git pushes commit-aware: choose which
local commits to push, assign each commit (or group) to a different remote branch,
browse the changed files of each commit, and push everything in one flow.

The plugin is designed for teams that keep several tickets on one local branch but
need each ticket to land on its own remote branch, so a merge request does not pull
in commits from other tickets.

- Plugin ID: `com.custompush.multibranch`
- Version: **1.2.0**
- Vendor: **razerdp**
- License: **MIT**
- Source: https://github.com/razerdp/custom-multi-branch-push
- Issues: https://github.com/razerdp/custom-multi-branch-push/issues
- Compatible with: 2025.2 (build 252) through 2026.3 (build 263.*)

> This is an independent plugin. It is not affiliated with or endorsed by JetBrains.

## Screenshots

### Commit list and changed-files tree

![Main dialog with the changed-files tree](docs/screenshots/01-main-tree.png)

### Native diff opened from the tree

![Native diff viewer opened from a changed file](docs/screenshots/04-native-diff.png)

### Push options and Stacked MRs

![Push options, the Stacked MRs toggle and the MR chain preview](docs/screenshots/02-options.png)

### Settings

![Custom Push settings page with Auto branch naming](docs/screenshots/03-settings.png)

## Features

- Lists unpushed commits of the current branch relative to its upstream
  (`HEAD --not --remotes` is used when no upstream is configured).
- Table with checkbox, short hash, subject, author, date and target branch.
- Assign a target branch per commit, or apply one target to a multi-row selection.
- Group selected commits by target branch and run one `git push` per branch with a
  full-OID refspec (`<sha>:refs/heads/<branch>`).
- Push different commit groups to different remote branches in one operation.
- **Stacked MRs** — push the groups oldest to newest and chain their merge request
  targets: the oldest group targets the base branch, each next group targets the
  previous group's branch. Every MR then shows only its own group's diff, while
  each branch keeps its full ancestry. No worktree, rebase or commit rewriting is
  used. The dialog previews the chain (`branch -> MR target`) before pushing.
- Each stacked MR gets its own `merge_request.target`; a global target option is
  overridden while every other push option is preserved. The result summary lists
  the MR target next to each branch.
- A failed or skipped branch keeps its MR target, successful branches are never
  rolled back, and the remaining branches are reported (or continue when
  continue-on-error is enabled).
- Warns when a group is not a contiguous stack segment (interleaved groups or
  unselected commits in between), because that group's MR cannot isolate its
  commits without rewriting history.
- Changed-files tree for the focused commit: directories show cumulative file counts,
  files use native IntelliJ VCS status colours/icons (added, renamed, copied, modified, deleted).
- Double-click a file, press **Ctrl+D**, or use **Show Diff** to open the native
  IntelliJ diff viewer; no diff is computed automatically when selecting a commit.
- Summary line with total files and added/renamed/copied/modified/deleted counts; the
  categories come from the same status model as the tree, so renamed files are never
  folded into added or modified.
- **Auto branch naming** — deterministic regex grouping, no AI or network:
  one regex per line, first capture group is the group key, first matching pattern wins.
  Defaults cover `#ticket` and `JIRA-123`; both can be edited or removed.
- Branch templates support `{user}`, `{author}`, `{baseBranch}`, `{group}`,
  `{shortHash}` and `{date}`, and are legalized as Git refs (spaces, `..`, `@{`,
  `.lock`, leading/trailing dots, overlong names, etc.).
- Within one group, `{author}` and `{shortHash}` use the newest commit, so every
  commit in the group shares the same generated branch.
- Configure a default branch name and the unmatched-commit behavior: keep the current
  target, use the default branch, or create one branch per unmatched commit.
- Use **Auto assign** in the dialog, or enable auto-fill when the dialog opens. Targets
  manually edited in that dialog are never overwritten by Auto assign.
- Repository lookup and snapshot loading run on background tasks, so the IntelliJ 2025.3
  “synchronous repository update in EDT” warning is avoided.
- GitLab-style push options (`-o merge_request.*`, `-o ci.skip`, etc.), plus tags,
  Git hooks and force-with-lease.
- Option presets and defaults are stored in IDE settings
  (`Settings | Tools | Custom Push`), not in a project-local file.
- Branch suggestions are merged from remote and local refs and can be filtered by
  typing (`formal`, `hotfix`, `feature/...`).
- `Refresh` button, plus automatic refresh when HEAD changes; selected commits and
  target branches are preserved by full commit hash.
- Explicit warning when Git will include ancestor commits that were not assigned to
  the target branch. The plugin never claims that a push contains only the ticked
  commits.

## Requirements

- PyCharm 2025.2+ or IntelliJ IDEA 2025.2+ with Git4Idea enabled.
- Git installed and configured; the IDE Git executable setting is respected.
- JDK 21+ only for building from source.

## Installation

1. Download `custom-multi-branch-push-1.2.0.zip` from the release.
2. In the IDE: **Settings | Plugins | ⚙ | Install Plugin from Disk...**
3. Select the ZIP and restart the IDE.

Once the listing is approved, the plugin will also be available from the
JetBrains Marketplace.

## Usage

1. Open **VCS | Git | Custom Push...**.
2. The dialog lists unpushed commits. All commits are selected by default.
3. Tick the commits to push. Click a row to load its changed-files tree.
4. Set the target branch for each row, or select multiple rows and use
   **Set target for selected...**. **Use default target** resets to the upstream
   branch name.
5. Choose push options if needed:
   - **Push tags** — push all tags.
   - **Run Git hooks** — when unchecked, adds `--no-verify`.
   - **Force with lease** — force-with-lease for the selected refspecs.
   - Preset push options, including `Target hotfix` and `Target formal`.
   - **Other options** — free-form Git push arguments.
6. Optional: tick **Stacked MRs** to chain the merge request targets. The summary
   line then shows the oldest-to-newest chain, the base branch and each
   `branch -> MR target`; a global `merge_request.target` option is overridden.
7. Click **PUSH**. The plugin validates the selection, checks the live HEAD,
   confirms if ancestor commits will be included (or if the stacked chain has a
   non-contiguous group), then pushes each target branch sequentially in the
   background.
8. A notification reports success. If a branch fails or is skipped, a result dialog
   lists the status of every branch with its tip, commit count, MR target, exit
   code and error output.

### HEAD changes while the dialog is open

If HEAD moves after the dialog opens, pressing PUSH does not push the stale plan.
The plugin refreshes the commit list and changed-files tree, keeps selections/targets by commit
hash, leaves new commits unchecked, and asks you to review and press PUSH again.
Commits that no longer exist are reported inline and removed from the plan.

### Ancestor commits

Git cannot push a commit without its ancestors. If commit B descends from A and the
target branch does not already contain A, pushing B also sends A. The plugin warns
before pushing and lists the extra commits. To isolate arbitrary interleaved
commits, use a rebase/cherry-pick workflow; the plugin does not rewrite history.

### Stacked merge requests

**Stacked MRs** solves the common "several tickets on one local branch" case without
rewriting history:

1. Assign each commit group its own target branch (Auto assign can do this).
2. Enable **Stacked MRs** and add the usual `merge_request.create` option.
3. The groups are pushed oldest to newest. The oldest MR targets the base branch
   (the current branch's upstream, for example `main`/`master`); each next MR
   targets the previous group's branch.

```
base (main) <- feature/1 <- feature/2 <- feature/3
```

Every branch still contains the commits below it, because Git cannot do otherwise.
The chained MR targets are what isolate each MR's diff: `feature/2 -> feature/1`
shows only group 2, even though the `feature/2` branch also contains group 1. The
plugin never creates a worktree, never rebases, and never changes a commit.

If the commits of a group are interleaved with another group, or an unselected
commit sits between two stack tips, the MR cannot isolate that group. The dialog
lists the affected commits and asks for confirmation; it does not rewrite history.

## Settings

**Settings | Tools | Custom Push** (application level):

- Editable table of push-option presets: **Enabled**, **Name**, **Option**.
  - Option accepts `-o merge_request.create` or the bare value
    `merge_request.create`.
- **Add**, **Remove**, **Restore Defaults**.
- Defaults:
  - **Push tags by default**
  - **Run Git hooks by default**
  - **Continue pushing remaining branches after a failure**
- Default presets include:

  ```
  merge_request.create
  merge_request.draft
  merge_request.target=master
  merge_request.target=hotfix
  merge_request.target=formal
  merge_request.remove_source_branch
  merge_request.squash
  merge_request.merge_when_pipeline_succeeds
  ci.skip
  ```

- Settings are stored in the IDE config directory as `custom-push.xml`.
- Existing 1.0.x settings are migrated: missing default presets are appended
  without overwriting or duplicating user entries.
- The dialog never writes preset definitions; it only remembers the last free-form
  “Other options” text.

## Compatibility

- Since build **252** (2025.2) through **263.\*** (2026.3).
- Depends on `com.intellij.modules.platform`, `com.intellij.modules.vcs` and
  `Git4Idea`.
- Verified with IntelliJ Plugin Verifier against IDEA Community 252 and
  PyCharm 263.
- Read-only Git operations run as a direct Git process with a timeout; pushes use
  Git4Idea’s push command so the IDE’s credential handling and progress UI are used.

## Known limitations

- One repository and the current checked-out branch per operation. Use a repository
  chooser when the project has multiple repositories; detached HEAD is rejected.
- The remote is the current branch’s tracking remote (or `origin` / the first
  remote); there is no remote switcher.
- Without **Stacked MRs**, push options (including `merge_request.target`) apply to
  every target branch in the operation. With Stacked MRs, only
  `merge_request.target` is replaced per group; every other option still applies to
  the whole operation.
- Stacked MRs do not create clean branches or rewrite commits. Each branch keeps its
  ancestors; only the MR targets isolate the diffs. A group whose commits are
  interleaved with another group cannot be isolated this way and is reported before
  pushing. Clean branch isolation is not part of 1.2.0.
- No automatic fetch. Remote-tracking refs can be stale; force-with-lease may fail
  until you fetch.
- Multi-branch pushes are sequential and non-atomic. Successful branches are not
  rolled back; failures/skips are reported per branch.
- Binary files (NUL bytes) and files larger than 2 MB are not previewed. Text is
  decoded strictly as UTF-8 first, then with platform and GB18030 fallbacks; if it still
  cannot be decoded reliably, the dialog shows a clear message instead of replacing
  characters.
- No automatic commit or push, no changes to global Git configuration, no history
  rewriting.
- Push options in **Other options** are validated to prevent `--all`, `--mirror`,
  `--delete`, `--prune`, `--force` and `--force-with-lease` from bypassing the
  per-commit refspec selection. Use the dedicated checkboxes for force pushes.
- Merge commits usually have no changed-file list.
- Auto branch naming is deterministic regex/template logic. It does not use AI and does
  not guarantee that a group can be pushed independently: if commits from the same group
  are separated by commits from another group, Git will still carry the intervening
  commits to the target branch. The dialog warns about this; it never rewrites history.
- When no pattern matches, "keep the current target" leaves rows exactly as configured.
  Regexes are matched against the commit subject, not the full commit message.
- WSL and remote Git interpreters are supported through the IDE Git executable
  abstraction, but have not been tested as extensively as local Git on Windows.

## Build from source

Requirements: JDK 21, network access to the Gradle and IntelliJ Platform
repositories.

```bat
gradlew.bat clean test build buildPlugin
```

The unsigned ZIP is written to:

```
build/distributions/custom-multi-branch-push-1.2.0.zip
```

Signing is optional for local installation and is configured through environment
variables so no key material is committed:

```bat
set CUSTOM_PUSH_SIGNING_DIR=C:\path\outside\the\repo
set CUSTOM_PUSH_SIGNING_PASSWORD=***
gradlew.bat signPlugin
```

The signing directory must contain `private.pem` and `cert.pem` (the certificate
chain). Never commit these files. The signed archive is written next to the
unsigned ZIP with a `-signed` suffix.

## Development and testing

Run the complete suite with:

```bat
gradlew.bat test
```

The suite contains 123 unit/integration tests. It covers commit grouping, refspec
and push-argument generation, branch-name validation, settings serialization and
migration, branch filtering, refresh/selection preservation, stacked-MR ordering
and per-group target options, and real `git push` operations against a temporary
bare repository (including a failed middle branch and a check that no worktree or
extra local branch is created). Read-only Git commands are also exercised from a
background thread with a hard deadline. No real project data is used by the tests.

## Privacy

- The plugin performs local Git reads and the push you explicitly request.
- It does not send telemetry.
- It does not store Git credentials; pushes go through the IDE’s Git integration.
- Push-option presets are stored locally in the IDE settings.

## License

MIT. See [LICENSE](LICENSE) or the [repository license](https://github.com/razerdp/custom-multi-branch-push/blob/main/LICENSE).

---

## 中文说明

### 简介

Custom Multi-Branch Push 是一个 PyCharm / IntelliJ IDEA 插件：列出当前分支尚未推送的
提交，勾选提交并为每个提交（或一组提交）指定不同的目标远端分支，一次操作把多组提交推到
多个分支。适合“多个工单混在本地同一分支，但每个工单要单独提 MR”的场景。

- 插件 ID：`com.custompush.multibranch`
- 版本：1.2.0
- 许可证：MIT
- 源码：`https://github.com/razerdp/custom-multi-branch-push`
- 兼容：2025.2（build 252）到 2026.3（build 263.*）

### 功能

- 提交列表：勾选、短 hash、标题、作者、日期、目标分支。
- 逐提交指定目标分支；也可多选后批量设置。
- 按目标分支分组，每个分支一次 `git push`，refspec 为
  `<完整提交SHA>:refs/heads/<目标分支>`。
- **Stacked MRs（堆叠 MR）**：按提交从旧到新推送，最旧的组 MR 指向基线分支，
  之后每个组的 MR 指向前一个组的分支。每个 MR 只显示自己组的 diff，分支本身仍保留
  全部祖先提交；不创建 worktree、不 rebase、不改写提交。
- 每个 stacked MR 使用自己的 `merge_request.target`，覆盖全局 target，其它 push
  options 保持不变；结果窗口逐分支显示 MR target。
- 失败/跳过的分支保留 MR target，已成功分支不回滚；开启“失败后继续”时继续推送剩余
  分支并逐条报告。
- 组内提交与其它组交错（或中间夹着未勾选提交）时会提前警告：这种情况无法在不改写历史
  的前提下隔离该组。
- 右侧显示当前焦点提交的变更文件树（目录累计文件数、原生 VCS 状态颜色/图标）。
- 摘要中的 added / renamed / copied / modified / deleted 与文件树使用同一状态模型，重命名不会计入 added 或 modified。
- **自动分支名**：纯本地、无 AI/网络。每行一个正则，首个捕获组作为分组 key，第一个匹配的规则生效；
  默认内置 `#单号` 与 `JIRA-123` 两条模板规则，可删改。
- 分支模板支持 `{user}`、`{author}`、`{baseBranch}`、`{group}`、`{shortHash}`、`{date}`，
  并自动合法化为 Git ref（空格、`..`、`@{`、`.lock`、首尾点、超长等）。
- 同一组内 `{author}`、`{shortHash}` 取最新提交，因此同组提交共享同一个生成分支。
- 可单独配置默认分支名，以及无匹配提交的处理：保持当前目标 / 使用默认分支 / 每个提交单独分支。
- 弹窗内提供 **Auto assign**；也可设置打开弹窗时自动填。自动填不会覆盖本次手动改过的目标。
- 仓库解析与提交快照加载在后台任务中执行，避免 IntelliJ 2025.3 的
  “synchronous repository update in EDT” 告警。
- 双击文件、Ctrl+D 或 Show Diff 打开原生 IntelliJ diff；选中提交时不再自动计算 diff。
- 支持 `Push tags`、`Run Git hooks`、`Force with lease`。
- 支持 GitLab push options（`merge_request.create`、`merge_request.target=hotfix`
  等），预设和默认值保存在 IDE 设置的 `custom-push.xml`，不写项目本地文件。
- 目标分支下拉合并远端/本地分支，支持输入过滤；内置 `Target hotfix`、
  `Target formal` 预设。
- `Refresh` 按钮；HEAD 变化时自动刷新并按 commit hash 保留已选和目标分支。
- 推送前提示 Git 祖先规则：如果目标分支会带上未勾选的祖先提交，会明确列出并让你确认；
  也可以开启 Stacked MRs 改为链式 MR target。

### 安装

`Settings | Plugins | ⚙ | Install Plugin from Disk...`，选择 ZIP 后重启 IDE。

### 构建

需要 JDK 21：

```bat
gradlew.bat clean test build buildPlugin
```

产物：`build/distributions/custom-multi-branch-push-1.2.0.zip`。

### 已知限制

- 一次只操作一个仓库、当前检出的分支和当前分支跟踪的远端。
- 不自动 fetch；`Force with lease` 可能需要先更新远端跟踪引用。
- 多分支推送按顺序执行，非原子；成功分支不回滚，失败/跳过会逐条报告。
- 二进制（含 NUL）或超过 2 MB 的文件不显示文本 diff；非 UTF-8 文本会依次尝试平台编码/GB18030，仍无法可靠解码时显示明确提示，不会静默替换字符。
- Git 不能只推送中间某个提交而跳过祖先；插件会警告，不会自动改写历史。
- 不使用 Stacked MRs 时，push options（含 `merge_request.target`）会应用到本次操作的
  所有目标分支；使用 Stacked MRs 时只按组替换 `merge_request.target`，其它选项仍作用于
  整个操作。
- Stacked MRs 不创建 clean branch、不改写提交；分支仍包含祖先，只靠 MR target 隔离
  diff。组内提交交错时无法隔离，会在推送前提示。1.2.0 不包含 clean branch 功能。
- 不自动提交、不自动推送、不修改全局 Git 配置。
- 自动分组是确定性的正则/模板逻辑，不使用 AI；同组提交中间夹着其它组提交时，Git 仍会把中间
  提交带到目标分支，弹窗会警告，但不会改写历史。
- 无匹配时选择“保持当前目标”不会改动任何行；正则匹配的是 commit subject，不是完整提交信息。

### 许可

MIT，详见 [LICENSE](LICENSE)。
