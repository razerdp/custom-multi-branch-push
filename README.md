# Custom Multi-Branch Push

A PyCharm / IntelliJ IDEA plugin that makes Git pushes commit-aware: choose which
local commits to push, assign each commit (or group) to a different remote branch,
browse the changed files of each commit, and push everything in one flow.

The plugin is designed for teams that keep several tickets on one local branch but
need each ticket to land on its own remote branch, so a merge request does not pull
in commits from other tickets.

- Plugin ID: `com.custompush.multibranch`
- Version: **1.2.4**
- Vendor: **razerdp**
- License: **MIT**
- Source: https://github.com/razerdp/custom-multi-branch-push
- Issues: https://github.com/razerdp/custom-multi-branch-push/issues
- Compatible with: 2025.2 (build 252) through 2026.3 (build 263.*)

> This is an independent plugin. It is not affiliated with or endorsed by JetBrains.

## Screenshots

### Clean branches

![Main dialog with clean branches enabled](docs/screenshots/01-clean-mode.png)

### Push options, restored from the last PUSH

![Push options restored from the last confirmed push](docs/screenshots/02-options.png)

### Settings

![Custom Push settings page with remembered options and target warning](docs/screenshots/03-settings.png)

### Native diff opened from the tree

![Native diff viewer opened from a changed file](docs/screenshots/04-native-diff.png)

### Merge request target reminder

![Localized reminder when the MR target differs from the upstream branch](docs/screenshots/05-target-reminder.png)

## Features

- Lists unpushed commits of the current branch relative to its upstream
  (`HEAD --not --remotes` is used when no upstream is configured).
- Table with checkbox, short hash, subject, author, date and target branch.
- Assign a target branch per commit, or apply one target to a multi-row selection.
- Group selected commits by target branch and run one `git push` per branch with a
  full-OID refspec (`<sha>:refs/heads/<branch>`).
- Push different commit groups to different remote branches in one operation.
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
  Git hooks and force-with-lease. The MR target is a single-choice dropdown (`None`
  plus the configured target presets) while the other push options stay checkboxes;
  the option block is arranged in aligned rows and follows the IDE theme.
- **Remembered push options** — PUSH saves tags, Git hooks, force-with-lease, the
  selected presets and the free-form “Other options” text; the next dialog restores
  them. CANCEL does not overwrite the saved selection. A settings toggle
  (“Remember last used push options”, on by default) can disable both restoring and
  saving, and a file without history falls back to the existing defaults/presets.
- **MR target reminder** — when the selected `merge_request.target` differs from the
  current branch's upstream (for example target `formal`, upstream `origin/master`),
  a friendly Continue/Cancel dialog explains the mismatch before pushing. It is
  advisory, skipped when no target is selected, and can be turned off with
  “Don't ask again”. Text is localized in English and Chinese from the IDE locale.
- Option presets and defaults are stored in IDE settings
  (`Settings | Tools | Custom Push`), not in a project-local file.
- Branch suggestions are merged from remote and local refs and can be filtered by
  typing (`formal`, `hotfix`, `feature/...`).
- `Refresh` button, plus automatic refresh when HEAD changes; selected commits and
  target branches are preserved by full commit hash.
- **Clean branches** — rebuild each ticket's selected commits on top of the base
  branch with three-way merges, preview the clean SHA and commit count, and push one
  clean branch/MR per ticket. No checkout, worktree or history rewrite; the original
  branch and its commits stay untouched. Conflict groups are reported with their
  paths and are never pushed. Clean pushes target the base branch and request squash.
- Explicit warning when a normal push will include ancestor commits that were not
  assigned to the target branch. The plugin never claims that a normal push contains
  only the ticked commits; use clean branches to isolate a ticket.

## Requirements

- PyCharm 2025.2+ or IntelliJ IDEA 2025.2+ with Git4Idea enabled.
- Git installed and configured; the IDE Git executable setting is respected.
  Clean branches need Git 2.40+ (`git merge-tree --write-tree`).
- JDK 21+ only for building from source.

## Installation

1. Download `custom-multi-branch-push-1.2.4.zip` from the release.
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
   - The **MR target** dropdown selects one target (`None`, `Target hotfix`,
     `Target formal` or a target preset you add); the remaining preset push options
     stay checkboxes.
   - **Other options** — free-form Git push arguments.
   The controls reopen with the options of the last confirmed PUSH. CANCEL keeps the
   previous saved selection. If a `merge_request.target` differs from the current
   upstream, a Continue/Cancel reminder is shown before anything is pushed.
6. Optional: tick **Clean branches (one MR per ticket)**. PUSH prepares a clean
   commit chain for each ticket from the base branch and opens a preview with the
   base, target branch, clean SHA and commit count. Review it and confirm to push
   the ready groups; conflict groups are listed with their paths and are not pushed.
   In clean mode the MR target dropdown is disabled because the target is the
   upstream base branch.
7. Without clean branches, PUSH confirms if ancestor commits will be included, then
   pushes each target branch sequentially in the background.
8. A notification reports success. If a branch fails or is skipped, a result dialog
   lists the status of every branch with its tip, commit count, exit code and error
   output.

### HEAD changes while the dialog is open

If HEAD moves after the dialog opens, pressing PUSH does not push the stale plan.
The plugin refreshes the commit list and changed-files tree, keeps selections/targets by commit
hash, leaves new commits unchecked, and asks you to review and press PUSH again.
Commits that no longer exist are reported inline and removed from the plan.

### Ancestor commits

Git cannot push a commit without its ancestors. If commit B descends from A and the
target branch does not already contain A, a normal push of B also sends A. The plugin
warns before pushing and lists the extra commits.

To isolate arbitrary interleaved commits without rewriting history, use **Clean
branches**: each ticket's commits are replayed from the remote base branch into new
commits, so the pushed branch contains only that ticket's changes. Clean branches
need Git 2.40+ for `git merge-tree --write-tree`, an upstream branch, and a fetched
remote-tracking ref (`origin/<base>`). The plugin still never checks out, creates a
worktree, stages files or rewrites the original branch.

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
  - **Remember last used push options** (default on) — restores the complete
    selection on the next PUSH and saves the selection only when PUSH is confirmed.
    When off, the dialog always starts from the defaults/presets and nothing is
    saved. Toggling it off keeps the stored history, so turning it back on restores
    the last confirmed selection.
  - **Warn when the merge request target differs from the current branch upstream**
    (default on) — the dialog-level “Don't ask again” checkbox turns this off and
    is persisted; re-enable it here.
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
  without overwriting or duplicating user entries. Settings written before 1.2.2
  migrate to version 4 with remembering enabled and no complete history, so the
  first 1.2.2 dialog uses the existing defaults/presets (the legacy free-form text
  still prefills “Other options”).
- The dialog never writes preset definitions. PUSH updates the remembered selection
  (flags, selected preset values and the free-form text); CANCEL and closing the
  dialog leave it untouched.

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
- Push options apply to every target branch in the operation. Use separate
  operations if each branch needs a different `merge_request.target`.
- No automatic fetch. Remote-tracking refs can be stale; force-with-lease may fail
  until you fetch.
- Multi-branch pushes and clean-branch pushes are sequential and non-atomic.
  Successful branches are not rolled back; failures/skips are reported per branch.
- Clean branches replay each selected commit with a three-way merge against its
  first parent. If a ticket depends on another ticket's changes, the affected group
  stops with a conflict and is not pushed; resolve the dependency and retry. Merge
  commits and root commits are not supported: a merge's first-parent delta can carry
  another ticket's commits, so clean mode rejects them instead of claiming isolation.
- Clean mode uses Git's normal three-way merge. Repository-configured merge drivers and
  `.gitattributes` are honored by Git; review the clean branch diff before relying on
  the merge.
- Clean branch preparation creates objects and temporary anchor refs only. The refs
  are removed after the push, on cancellation and when HEAD changes; no working-tree
  file, index entry or original commit is modified. A very large repository can make
  the per-commit merge slower than a plain push.
- Clean branches need an upstream branch so the remote base is unambiguous. If the
  current branch has no upstream, configure one (for example `origin/master`) and
  try again.
- Clean branches currently require a local Git executable; WSL and remote Git
  interpreters are not supported for this operation in 1.2.x.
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
- Auto branch naming is deterministic regex/template logic. It does not use AI and
  does not guarantee that a normal push can isolate a group: if commits from the same
  group are separated by commits from another group, Git will still carry the
  intervening commits to the target branch. The dialog warns about this; use clean
  branches to isolate the ticket without rewriting history.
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
build/distributions/custom-multi-branch-push-1.2.4.zip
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

The suite contains 161 unit/integration tests. It covers commit grouping, refspec
and push-argument generation, clean-branch planning and option rewriting,
merge-tree/commit-tree chains, conflict handling, author/message preservation,
anchor-ref cleanup, branch-name validation, settings serialization/migration,
remembered push options (PUSH save, CANCEL no overwrite, defaults without history,
selected/other values), MR target detection and the EN/ZH reminder resources,
clean-mode target handling, branch filtering, refresh/selection preservation, and
real `git push` runs against temporary bare repositories. Read-only Git commands
are also exercised from a background thread with a hard deadline. No real project
data is used by the tests.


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
- 版本：1.2.4
- 许可证：MIT
- 源码：`https://github.com/razerdp/custom-multi-branch-push`
- 兼容：2025.2（build 252）到 2026.3（build 263.*）

### 功能

- 提交列表：勾选、短 hash、标题、作者、日期、目标分支。
- 逐提交指定目标分支；也可多选后批量设置。
- 按目标分支分组，每个分支一次 `git push`，refspec 为
  `<完整提交SHA>:refs/heads/<目标分支>`。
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
- **记住上次推送选项**：PUSH 时保存 tags、Git hooks、force-with-lease、勾选的预设和
  “Other options” 文本，下次打开自动恢复；CANCEL 不会覆盖已保存的选择。设置页可关闭
  “Remember last used push options”（默认开启），无历史时回退到现有默认值/预设。
- **MR 目标分支提醒**：当所选 `merge_request.target` 与当前分支 upstream 不一致时
  （例如 target 为 `formal`、upstream 为 `origin/master`），推送前会弹出友好的
  继续/取消确认；只是提醒，不硬性拦截；没有 target 时跳过；可勾选“不再询问”，
  默认仍然提醒。标题、正文和按钮随 IDE 语言显示中文/英文。
- 支持 GitLab push options（`merge_request.create`、`merge_request.target=hotfix`
  等），预设和默认值保存在 IDE 设置的 `custom-push.xml`，不写项目本地文件。
  MR target 改为单选下拉（`None` 加已配置的目标预设），其余 push options 仍为勾选；
  选项区按行对齐排版，外观跟随 IDE 明暗主题；clean 模式下 target 固定为 upstream
  base，下拉禁用。
- 目标分支下拉合并远端/本地分支，支持输入过滤；内置 `Target hotfix`、
  `Target formal` 预设。
- `Refresh` 按钮；HEAD 变化时自动刷新并按 commit hash 保留已选和目标分支。
- **Clean branch（单号独立 MR）**：从 base 分支用三方合并重建每个单号选中的提交，
  推送前预览 base、目标分支、clean SHA 和提交数；某组冲突会停住并列出冲突文件，不会推送。
  clean 分支目标为 base 分支、请求 squash，只含该单号自己的提交；不 checkout、不建
  worktree、不改写原分支，原分支和提交保持不变。
- 普通推送前提示 Git 祖先规则：如果目标分支会带上未勾选的祖先提交，会明确列出并让你确认。

### 安装

`Settings | Plugins | ⚙ | Install Plugin from Disk...`，选择 ZIP 后重启 IDE。

### Clean branch 用法

1. 勾选要推送的提交，按自动分组或手动设置目标分支。
2. 勾选 **Clean branches (one MR per ticket)** 后点 **PUSH**。
3. 在预览里核对每组的 base、目标分支、clean SHA 和提交数；确认后只推送 Ready 的组。
4. 冲突组会列出冲突文件且不推送；解决依赖后重试。clean 分支需要 Git 2.40+
   （`git merge-tree --write-tree`）。

### 构建

需要 JDK 21：

```bat
gradlew.bat clean test build buildPlugin
```

产物：`build/distributions/custom-multi-branch-push-1.2.4.zip`。

### 已知限制

- 一次只操作一个仓库、当前检出的分支和当前分支跟踪的远端。
- 不自动 fetch；`Force with lease` 可能需要先更新远端跟踪引用。
- 多分支推送按顺序执行，非原子；成功分支不回滚，失败/跳过会逐条报告。
- 二进制（含 NUL）或超过 2 MB 的文件不显示文本 diff；非 UTF-8 文本会依次尝试平台编码/GB18030，仍无法可靠解码时显示明确提示，不会静默替换字符。
- Git 不能只推送中间某个提交而跳过祖先；普通推送会警告，不会自动改写历史。
  Clean branch 通过三方合并重建提交来隔离单号，需要 Git 2.40+；根提交和 merge commit 不支持
  （merge 的 first-parent diff 可能带入其它单号，插件会拒绝而不是声称已隔离）。
- Clean mode 使用 Git 常规三方合并；仓库配置的 merge driver 与 `.gitattributes` 由 Git 生效，
  依赖 clean 结果前请复核分支 diff。
- Clean branch 准备阶段只创建对象库对象和临时 anchor ref，推送/取消/HEAD 变化后会清理；
  不改工作区文件、索引或原提交。超大仓库逐个 commit 三方合并可能比普通推送慢。
- Clean branch 需要当前分支配置 upstream（例如 `origin/master`）来确定远端 base，
  并且需要已 fetch 的远端跟踪引用；没有 upstream 或 `origin/<base>` 时请先配置/fetch 再重试。
- Clean branch 当前只支持本地 Git 可执行文件；WSL 和远程 Git 解释器在 1.2.x 中不支持该操作。
- “记住上次推送选项”只保存在 IDE 设置；首次升级没有完整历史时使用现有默认值/预设。
  MR 目标提醒只是确认，不会阻止推送；clean branch 的 MR 目标固定为 upstream base，
  因此 clean 模式下不弹出该提醒。
- push options 会应用到本次操作的所有目标分支。
- 不自动提交、不自动推送、不修改全局 Git 配置。
- 自动分组是确定性的正则/模板逻辑，不使用 AI；同组提交中间夹着其它组提交时，普通推送
  仍会把中间提交带到目标分支，弹窗会警告；需要单号隔离时请用 Clean branch，不改写历史。
- 无匹配时选择“保持当前目标”不会改动任何行；正则匹配的是 commit subject，不是完整提交信息。

### 许可

MIT，详见 [LICENSE](LICENSE)。
