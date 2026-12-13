# Contributing to Relais

Thank you for contributing to **Relais**! This guide covers prerequisites, local setup, build & test commands, engineering standards, and our GitHub Pull Request workflow.

---

## 1. Prerequisites

- **JDK 17** (Temurin recommended)
- **Android SDK 35** (`compileSdk = 35`, `minSdk = 26`) to build `:app` and `:android-reticulum-runtime`
- **Python 3** (used for release metadata verification and static GitHub Pages SEO build/audit)
- **GitHub CLI (`gh`)** recommended for PR creation and merging

---

## 2. Local Configuration (Android & Release Signing)

Create a **`local.properties`** file at the repository root (**never committed** — ignored by `.gitignore`):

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

# Run full unit tests, architecture invariants, Koin graph check, and 100% Kover coverage
./gradlew \
  :relais-core:test \
  :reticulum-core:test \
  :relais-shared:desktopTest \
  :relais-shared:testDebugUnitTest \
  :android-reticulum-runtime:testDebugUnitTest \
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
# Signed Android Release APK (output: app/build/outputs/apk/release/app-release.apk)
./gradlew :app:assembleRelease

# Non-destructive install/update on a connected Android device (preserves identity & data)
adb install -r app/build/outputs/apk/release/app-release.apk

# Portable Linux tarball (dist/relais-0.3.0-linux-x86_64.tar.gz)
./packaging/linux/build-tarball.sh 0.3.0
```

> ⚠️ **Never run `connectedAndroidTest`** against a personal device: it clears app data and local Keystore identity (blocked by default in `app/build.gradle.kts`). For macOS `.dmg`, Windows `.msi`, Linux AppImage, and Flatpak instructions, see [packaging/README.md](packaging/README.md).

---

## 4. Code Standards & Engineering Rules

All architectural rules are enforced automatically by tests and documented in [AGENTS.md](AGENTS.md) and [ARCHITECTURE.md](ARCHITECTURE.md):

1. **CLEAN *feature-first* architecture**: the `domain/` layer must remain **100% pure Kotlin** (zero `android.*`, `androidx.*`, `java.sql.*`, or `org.maplibre.*` imports) and maintain **100% line coverage** (`:app:koverVerify`).
2. **400-line ceiling**: every main `.kt` file across `:relais-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, and `:desktop` must stay `<= 400` lines.
3. **Iron Rule on tests**:
   - Every bugfix must include an anti-regression test written to fail before the fix.
   - Never silently modify or weaken an existing test to make a build pass.
4. **Documentation language**: all repository Markdown files (`*.md`) must be written in English.
5. **Public-repo privacy**: never commit `.signing/`, `local.properties`, backups (`*.relaisbackup`), real IPs/hostnames, personal Reticulum hashes, real GPS coordinates, or local filesystem paths.

---

## 5. GitHub Workflow (Trunk-Based Development)

The `main` branch is protected by **GitHub Rulesets**: direct pushes, force-pushes, and deletion are blocked, and every merge requires a Pull Request with a green **`Verify (Tests, Architecture & Kover)`** check.

1. Create a short-lived branch from up-to-date `main` (`feat/...`, `fix/...`, `refactor/...`, `docs/...`, `chore/...`):
   ```bash
   git checkout main && git pull --ff-only
   git checkout -b feat/my-feature
   ```
2. Verify locally: full Gradle suite + `:app:koverVerify` + `extract-release-info.py --check` + `build-and-verify-site.py --verify`.
3. Commit using **Conventional Commits** (`feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `ci:`, `chore:`).
4. Push and open a Pull Request:
   ```bash
   git push -u origin feat/my-feature
   gh pr create
   gh pr checks --watch
   ```
5. Once CI passes, merge via **Squash & Merge**:
   ```bash
   gh pr merge --squash --delete-branch
   ```

---

## 6. Automated Releases

For every user-facing release, keep these files synchronized before opening the PR:

1. `versionCode` (+1) and `versionName` in [app/build.gradle.kts](app/build.gradle.kts)
2. `appVersion` in [desktop/build.gradle.kts](desktop/build.gradle.kts)
3. `SharedConstants.APP_VERSION` in [SharedModels.kt](relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedModels.kt)
4. Fallback version in `OpenSourceNotices.kt`
5. Prepended bilingual (EN/FR) entry in [AppChangelog.kt](app/src/main/kotlin/fr/sakemaer/relais/features/settings/domain/model/AppChangelog.kt)
6. Current-version assertions in `NodeMaintenanceAndDeliveryTest.kt`, `OpenSourceNoticesAndVersionTest.kt`, and `AppChangelogTest.kt`

Once merged into `main`, [.github/workflows/release.yml](.github/workflows/release.yml) re-runs the full CI verification, builds signed Android APK + Linux (`.tar.gz` & `.AppImage`) + macOS (`.dmg`) + Windows (`.msi`), generates `SHA256SUMS.txt`, creates an immutable `v<version>` tag, and publishes the GitHub Release (which automatically triggers [.github/workflows/pages.yml](.github/workflows/pages.yml) to refresh the landing page).
