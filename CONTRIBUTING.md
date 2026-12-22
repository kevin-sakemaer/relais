# Contributing to Relais

Thank you for contributing to **Relais**! This guide covers prerequisites, local setup, build & test commands, engineering standards, and our GitHub Pull Request workflow.

> **Questions or early ideas?** Please use **[GitHub Discussions](https://github.com/kevin-sakemaer/relais/discussions)** (`Q&A` for usage and setup help, `Ideas` for brainstorming before opening a tracked issue). All community participation is governed by our **[Code of Conduct](CODE_OF_CONDUCT.md)**.

---

## 1. Prerequisites

- **JDK 17** (Temurin recommended)
- **Android SDK 35** (`compileSdk = 35`, `minSdk = 26`) to build `:app` and `:android-reticulum-runtime`
- **Python 3** (used for release metadata verification and static GitHub Pages SEO build/audit)
- **GitHub CLI (`gh`)** recommended for PR creation and merging

---

## 2. Local Configuration (Android & Release Signing)

Create a **`local.properties`** file at the repository root (**never committed**, ignored by `.gitignore`):

```properties
sdk.dir=/path/to/Android/Sdk

# Required only to sign :app:assembleRelease locally
relais.keystore.file=.signing/relais-release.keystore
relais.keystore.password=<keystore-password>
relais.key.alias=relais-release
relais.key.password=<key-password>
```

> **Note**: In CI or CLI builds, the environment variables `RELAIS_KEYSTORE_FILE`, `RELAIS_KEYSTORE_PASSWORD`, `RELAIS_KEY_ALIAS`, and `RELAIS_KEY_PASSWORD` are supported as well. Release builds **never** fall back to debug signing.

---

## 3. Development & Build Commands

### Run and Test Locally

```bash
# Launch Desktop app (Linux / macOS / Windows)
./gradlew :desktop:run

# Run full unit tests, architecture invariants, Koin graph check, and 100% Kover coverage (all 4 modules)
./gradlew \
  :relais-core:test \
  :relais-core:koverVerify \
  :reticulum-core:test \
  :relais-lxst:test \
  :relais-video:test \
  :relais-shared:desktopTest \
  :relais-shared:testDebugUnitTest \
  :relais-shared:koverVerify \
  :android-reticulum-runtime:testDebugUnitTest \
  :android-reticulum-runtime:koverVerify \
  :app:testDebugUnitTest \
  :app:koverVerify \
  :desktop:test

# Verify version alignment and Changelog integrity
python3 scripts/extract-release-info.py --check

# Build and run automated SEO verification for GitHub Pages (output: site/dist/)
python3 scripts/build-and-verify-site.py --verify
```

*(On headless Linux without X11/Wayland, run `:desktop:test` with `env -u DISPLAY -u WAYLAND_DISPLAY`.)*

### Build, Sign & Package

```bash
# Signed Android Release APK (clears stale AGP proto resource intermediates after branch switches)
./scripts/build-release-apk.sh
# Or directly via Gradle:
./gradlew :app:assembleRelease

# Non-destructive install/update on a connected Android device (preserves identity & data)
adb install -r app/build/outputs/apk/release/app-release.apk

# Portable Linux tarball (dist/relais-0.3.0-linux-x86_64.tar.gz)
./packaging/linux/build-tarball.sh 0.3.0
```

> ⚠️ **Never run `connectedAndroidTest`** against a personal device: it clears app data and local Keystore identity (blocked by default in `app/build.gradle.kts`). If `:app:shrinkReleaseRes` fails locally with `InvalidProtocolBufferException` after switching branches, use `./scripts/build-release-apk.sh`. For macOS `.dmg`, Windows `.msi`, Linux AppImage, and Flatpak instructions, see [packaging/README.md](packaging/README.md).

---

## 4. Code Standards & Engineering Rules

All architectural rules are enforced automatically by tests and documented in [AGENTS.md](AGENTS.md) and [ARCHITECTURE.md](ARCHITECTURE.md):

1. **CLEAN *feature-first* architecture**: shared pure-Kotlin business logic lives in `:relais-shared/commonMain`; `domain/` must remain **100% pure Kotlin** (zero `android.*`, `androidx.*`, `java.sql.*`, `org.maplibre.*`, `java.awt.*`, or `javax.swing.*` imports) and maintain **100% line coverage** (`:relais-core:koverVerify`, `:relais-shared:koverVerify`, `:android-reticulum-runtime:koverVerify`, and `:app:koverVerify`). See [ARCHITECTURE.md](ARCHITECTURE.md) for the *"Where Does Code Go & Why?"* decision matrix and Canonical Precedence Rule.
2. **400-line ceiling**: every main `.kt` file across `:relais-core`, `:reticulum-core`, `:relais-lxst`, `:relais-video`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, and `:desktop` must stay `<= 400` lines.
3. **Iron Rule on tests**:
   - Every bugfix must include an anti-regression test written to fail before the fix.
   - Never silently modify or weaken an existing test to make a build pass.
4. **Documentation & release language**: all repository Markdown files (`*.md`), Pull Requests, and GitHub Releases (titles & notes) must be written in English only.
5. **Public-repo privacy**: never commit `.signing/`, `local.properties`, backups (`*.relaisbackup`), real IPs/hostnames, personal Reticulum hashes, real GPS coordinates, or local filesystem paths.

---

## 5. GitHub Workflow (Trunk-Based Development)

The `main` branch is protected by **GitHub Rulesets**: direct pushes, force-pushes, and deletion are blocked, and every merge requires a Pull Request with a green **`Verify (Tests, Architecture & Kover)`** check.

1. Create a short-lived branch from up-to-date `main` (`feat/...`, `fix/...`, `refactor/...`, `docs/...`, `chore/...`):
   ```bash
   git checkout main && git pull --ff-only
   git checkout -b feat/my-feature
   ```
2. **Verify everything locally BEFORE pushing** (never push unverified changes hoping CI will catch issues): run the complete multi-module Gradle suite (all four `:koverVerify` gates included), `python3 scripts/extract-release-info.py --check`, `python3 scripts/build-and-verify-site.py --verify`, `python3 -m unittest discover -s scripts/tests -v`, and `bash -n packaging/linux/build-tarball.sh packaging/linux/build-appimage.sh scripts/watch-pr-checks.sh scripts/build-release-apk.sh`.
3. Commit using **Conventional Commits** (`feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `ci:`, `chore:`).
4. Push and open a Pull Request filled out using [.github/pull_request_template.md](.github/pull_request_template.md) with concrete verification proof, then watch CI (`./scripts/watch-pr-checks.sh` waits automatically for check registration right after `gh pr create`):
   ```bash
   git push -u origin feat/my-feature
   gh pr create
   ./scripts/watch-pr-checks.sh
   ```
5. Once `Verify (Tests, Architecture & Kover)` passes, merge via **Squash & Merge**:
   ```bash
   gh pr merge --squash --delete-branch
   ```

### Pull Request Description & Verification Proof

Every Pull Request MUST document **reproducible evidence** proving the change works before it is merged into `main` (avoid vague statements like `"tested locally"`):

- **Summary & Scope**: concise bullet list of what changed and why.
- **Exact Commands & Observed Results**: paste the exact local commands executed *after your final edit* along with their real pass results (test suites, `:app:koverVerify`, `extract-release-info.py --check`, `build-and-verify-site.py --verify`, packaging script checks).
- **Bugfixes & Concurrency Fixes**: name the anti-regression test(s) added, explain what fails without the fix, and include repeated `--rerun-tasks` stress-run results for async or timing changes.
- **UI, Landing Page & Release Changes**: include anonymized screenshots (light/dark, desktop/mobile where applicable), automated SEO/layout audit output, or release smoke output (`aapt2` metadata, `apksigner` certificate `CN=Relais`, live launch/logcat verification).
- **Existing Tests (Iron Rule)**: state explicitly if no existing test was modified, or justify each modified test (contract change vs proven test bug).
- **Privacy Check**: ensure all pasted logs, command outputs, and screenshots contain zero secrets, personal Reticulum hashes, real IPs/hostnames, GPS coordinates, or local filesystem paths.

---

## 6. Automated Releases

Relais follows a **trunk-based weekly pre-release cycle** (`docs/release-cycle.md`):

- **Regular PRs** MUST NOT modify [version.properties](version.properties), `SharedChangelog*.kt`, or `packaging/linux/fr.sakemaer.relais.metainfo.xml`.
- **Weekly automated pre-release (`0.x.0`)**: every Sunday at 18:00 `Europe/Paris`, an Antigravity `/automation` runs `.agents/skills/release/SKILL.md` (`scripts/release.py collect --bump minor`) from `main`. If app-impacting changes landed since the last tag, it synthesizes a bilingual EN/FR grouped changelog entry, updates `version.properties` (`0.x.0`, `versionCode + 1`), `SharedChangelog.kt` (automatically rolling older entries into chained `SharedChangelogArchive*.kt` files at `<= 390` lines), and `metainfo.xml`, verifies everything locally, and opens a `release/v0.x.0` PR with SHA-locked squash auto-merge.
- **Manual mid-week fix release (`0.x.y`)**: run the same `release` skill in chat with `--bump patch` from `main` to preview and confirm a patch release before pushing and merging.

Once a release PR merges into `main`, [.github/workflows/release.yml](.github/workflows/release.yml) runs full CI verification once (`cancel-in-progress: false` so back-to-back merges do not cancel intermediate releases), builds signed Android APK + Linux (`.tar.gz` & `.AppImage`) + macOS (`.dmg`) + Windows (`.msi`), generates `SHA256SUMS.txt` + **English-only** release notes via [scripts/extract-release-info.py](scripts/extract-release-info.py), creates an immutable `v<version>` tag, and publishes the GitHub Release (marking `--latest` only when it is the highest semver tag, which automatically triggers [.github/workflows/pages.yml](.github/workflows/pages.yml) to refresh the landing page).
