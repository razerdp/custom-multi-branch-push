# JetBrains Marketplace upload guide — Custom Multi-Branch Push 1.3.2

This guide is for the first public release. **Do not publish or upload until the
owner has reviewed the signed ZIP and the listing text.** No secrets belong in this
repository.

## Vendor profile

Use these values on <https://plugins.jetbrains.com/author/me>:

| Field | Value |
| --- | --- |
| Vendor name / display name | `razerdp` |
| Vendor ID | `razerdp` |
| Public email | `razerdp123@gmail.com` |
| Website | <https://github.com/razerdp> |
| License | MIT |
| Source code | <https://github.com/razerdp/custom-multi-branch-push> |
| Issue tracker | <https://github.com/razerdp/custom-multi-branch-push/issues> |
| License text | <https://github.com/razerdp/custom-multi-branch-push/blob/main/LICENSE> |

Notes:

- The **Vendor ID is permanent** after it is created/claimed. Verify `razerdp`
  before submitting the first plugin.
- The vendor profile must be linked to the JetBrains Account that will own the
  plugin. Do not create a second vendor for later releases.
- Accept the JetBrains **Developer Agreement** in the vendor profile.
- This plugin is **free** and **not a trader**: no price, no paid support plan.
- MIT license and the public source repository are already in place.
- Public email only: never use a work email or workplace identity here.

## Plugin identity

| Field | Value |
| --- | --- |
| Plugin ID | `com.custompush.multibranch` |
| Name | Custom Multi-Branch Push |
| Version | 1.3.2 |
| License | MIT |
| Vendor | `razerdp` |
| Supported IDEs | 2025.2 (252) through 2026.3 (263.*) |
| Marketplace numeric ID | `[MARKETPLACE_PLUGIN_ID]` (assigned after the first upload) |
| Marketplace URL | `[MARKETPLACE_URL]` (available after approval) |

The plugin ID and vendor ID are permanent. Do not change them after the first
publication.

## Listing content

- **Name:** Custom Multi-Branch Push
- **Tagline / short description:** Push selected commits to different remote
  branches in one Git push flow.
- **Description:** use `marketplace/description.html`.
- **Change notes for 1.3.2:** use `marketplace/change-notes.html`.
- **Category:** Version Control.
- **Tags:** git, push, branches, merge request, gitlab, vcs.
- **License:** MIT.
- **Source code / issue tracker:** links above.
- **Free / non-trader:** selected; no pricing.

## Icons

The plugin ZIP contains the 40×40 SVG icons:

- `src/main/resources/META-INF/pluginIcon.svg` (light)
- `src/main/resources/META-INF/pluginIcon_dark.svg` (dark)

Preview PNGs for review:

- `marketplace/icon/pluginIcon-light.png`
- `marketplace/icon/pluginIcon-dark.png`

The icons are original: a branch line, two commit nodes and a check mark. They do
not use JetBrains product artwork.

## Screenshots

Upload the 1280×800 PNGs in this order:

1. `marketplace/screenshots/01-clean-mode.png` — main dialog with the
   **Clean branches (one MR per ticket)** option selected and the clean-branch
   summary (base, MR target, per-ticket groups), plus the changed-files tree.
2. `marketplace/screenshots/02-options.png` — the normal push dialog with the
   single-choice **MR target** dropdown, the push option block restored from the last
   confirmed PUSH, and the remaining options as checkboxes in the aligned grid.
3. `marketplace/screenshots/03-settings.png` — **Settings | Tools | Custom Push**,
   including **Remember last used push options**, the MR-target warning toggle and
   the Auto branch naming section.
4. `marketplace/screenshots/04-native-diff.png` — native diff opened from the file
   tree (optional; include only if captured).
5. `marketplace/screenshots/05-target-reminder.png` — the localized Continue/Cancel
   reminder shown when the MR target differs from the upstream branch (optional).

The screenshots were generated from a temporary demo repository with fictional
commits and demo authors. They contain no real repository path, real commit hash,
company identity or business content. The dialog, settings page and native diff
were captured programmatically with Win32 `PrintWindow`; the smaller reminder
dialog is the native window padded onto a 1280×800 canvas. No mouse or keyboard
automation was used.

The stored screenshots show the dialog before the 1.3.0 Squash / editable Author
controls were added. They were not regenerated for 1.3.0, 1.3.1 or 1.3.2 (the
1.3.1 settings `+` picker and 1.3.2 default Clean branches UI are also not shown
yet); the listing text, change notes and plugin build are current for 1.3.2.
Update the screenshots in the Marketplace console when new captures are available.

Local release evidence for 1.3.0 (archived in
`%USERPROFILE%\.config\custompush-releases\1.3.0\`): signed ZIP 389,224 bytes,
SHA-256 `c8a0468e32c644772d5d4c7da3e5e39d611043714de35e921459c0e8e0ab9f65`;
unsigned ZIP 387,097 bytes, SHA-256
`341d26f0ff0804c61924efdc3f279e62ae4aaee13667f2832be10a5c4a4dac27`; 197 tests
passed; the signed archive carries the `PK Sig Block 42` signature from the
`razerdp` certificate.

Local release evidence for 1.3.1 (archived in
`%USERPROFILE%\.config\custompush-releases\1.3.1\`): signed ZIP 398,578 bytes,
SHA-256 `60986797a3aa448e76d1250fdc200c1aa16416b7e45db4ebaf48098af30540fe`;
unsigned ZIP 396,451 bytes, SHA-256
`29e88ab279f651317b61f7dbc8c381eba2bbe85a3ffe5e2c58a77b886f3c344c`; 203 tests
passed; the signed archive carries the `PK Sig Block 42` signature from the
`razerdp` certificate.

Local release evidence for 1.3.2 (archived in
`%USERPROFILE%\.config\custompush-releases\1.3.2\`): signed ZIP 403,357 bytes,
SHA-256 `ce558a40acf973b1db48f129944a4064169bf0803443adc1f35f6bb970119a18`;
unsigned ZIP 401,230 bytes, SHA-256
`472064af20127026dce3cf0c8c1c6dab15052dc7457168dbcd680111ae64abe1`; 210 tests
passed; the signed archive carries the `PK Sig Block 42` signature from the
`razerdp` certificate.

## Release status

**1.3.1 is the latest approved, listed Marketplace version** (update `1237582`).
It added the branch-template placeholder picker in settings and renamed the squash
marking actions to **Mark selected for squash** / **Clear squash marks**. 1.3.2
uses each target branch's newest selected commit subject as the merge request
title (instead of GitLab falling back to the branch name on multi-commit pushes)
and makes Clean branches the default push mode with a new setting. It was built,
signed and uploaded with `publishPlugin` on 2026-12-16; the submitted update id is
**`1237607`**, with `approve=false` and `listed=false` while JetBrains reviews it.
The public Marketplace version remains 1.3.1 until that review approves 1.3.2.
Do not upload another version while `1237607` is pending. GitHub tag `v1.3.2`
points at `d9d215c` (`release: Custom Multi-Branch Push 1.3.2`). 1.0.5 and 1.1.0
were built and retained locally but were not uploaded. The 1.0.2, 1.0.3, 1.0.4,
1.0.5, 1.1.0, clean 1.2.0, clean 1.2.1, 1.2.2, 1.2.3, 1.2.4, 1.3.0 and 1.3.1
signed/unsigned ZIPs are preserved locally and must not be deleted. The published
`v1.2.0` Git tag is the earlier stacked release; `v1.2.1` is the clean branch
release and must keep its tag and package.

## First upload (manual)

The first version (1.0.2) was submitted manually. Updates such as 1.3.2 can be
uploaded with the Marketplace console or the Gradle task below after owner
approval:

1. Sign in at <https://plugins.jetbrains.com/> with the vendor account.
2. Open **Upload plugin** in the vendor console.
3. Upload the **signed** ZIP:
   `build/distributions/custom-multi-branch-push-1.3.2-signed.zip`
4. Paste the listing content and change notes from this directory.
5. Add the screenshots and verify the icons render in both light and dark themes.
6. Select **free** / **non-trader**, MIT license, public source and issue links.
7. Submit for review.

JetBrains' first review normally takes about **3–4 business days**. Do not upload a
new build while the first one is in review unless requested by the review team.

## Later releases (Gradle publish)

After the first publication, create a Marketplace token at
<https://plugins.jetbrains.com/author/me/tokens>. Never commit the token or put it
in `gradle.properties`; keep the repository value empty.

Use either an environment-style Gradle property:

```bat
set ORG_GRADLE_PROJECT_intellijPlatformPublishingToken=***
gradlew.bat publishPlugin
```

or pass it on the command line:

```bat
gradlew.bat publishPlugin -PintellijPlatformPublishingToken=***
```

The Gradle 2.x `publishPlugin` task builds and signs the plugin, then uploads the
signed ZIP. The signing environment variables from the next section must be set.
The first publication still requires the manual vendor-console steps; every
update submitted with `publishPlugin` also goes through JetBrains review. Do not
upload while the current submission is still in review.

## Signing

The signed ZIP must be produced locally with a private key and certificate stored
outside the repository:

```bat
set CUSTOM_PUSH_SIGNING_DIR=C:\Users\<user>\.config\custompush-signing
set CUSTOM_PUSH_SIGNING_PASSWORD=***
gradlew.bat signPlugin
```

Expected files in the signing directory:

- `private.pem` — PEM private key (never commit)
- `cert.pem` — X.509 certificate chain (never commit)

The repository `.gitignore` excludes `*.pem`, `*.key`, `*.p12`, `*.pfx`, `*.jks`,
`*.keystore`, `signing/`, `custom-push.xml` and local environment files.

## Pre-upload checklist

- [ ] `gradlew.bat clean test build buildPlugin` passes (1.3.2 suite: 210 tests,
      including MR-title injection and explicit-title precedence, default Clean
      branches settings, placeholder-catalogue and caret insertion tests,
      squash/author rewrite, generated preview, branch-editor regression,
      single-target selection, remembered-option, reminder and clean-branch tests).
- [ ] `gradlew.bat signPlugin` produces the signed ZIP.
- [ ] Plugin Verifier reports Compatible for 2025.2 (252) and 2026.3 (263.*).
- [ ] The MR target is one dropdown (`None` plus presets); the other push options are
      checkboxes and the option block is aligned and theme-consistent.
- [ ] In clean mode the MR target dropdown is disabled and targets the upstream base.
- [ ] Remembered options save on PUSH only; CANCEL leaves the saved history intact.
- [ ] The MR-target reminder is localized in EN/ZH, is advisory, and “Don't ask
      again” persists but can be re-enabled from settings.
- [ ] Clean-branch paths use `git merge-tree --write-tree`; Git 2.40+ is documented.
- [ ] No worktree or checkout is used; original branches/commits remain unchanged.
- [ ] `com.custompush.multibranch` and vendor `razerdp` are unchanged.
- [ ] No work email, real repository path, real commit hash or internal business
      content in the repository, README, marketplace text or screenshots.
- [ ] No API key, token, password, private key or certificate is tracked.
- [ ] README links point to <https://github.com/razerdp/custom-multi-branch-push>.
- [ ] Icons and the five 1280×800 screenshots look correct in both themes.
- [ ] Owner explicitly approves the first upload.

## Remaining placeholders

Only values that require the first JetBrains upload:

- `[MARKETPLACE_PLUGIN_ID]` — numeric plugin ID assigned by the Marketplace.
- `[MARKETPLACE_URL]` — public listing URL after approval.

Everything else (vendor, email, website, source, issues, license, version, icon,
screenshots) is filled in.
