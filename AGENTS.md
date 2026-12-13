# Relais Engineering & Architecture Rules

Applies to all modules in this repository (`:relais-core`, `:reticulum-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, `:desktop`).

## 1. Architecture (KISS / SRP / CLEAN / FEATURE + Koin 4.1.1)
- **Feature-first structure**: organize features under `features/<feature>/` with strict layers:
  - `domain/` — **Pure Kotlin only** (`0 android.*`, `0 androidx.*`, `0 java.sql.*`, `0 org.maplibre.*`):
    - `model/`: immutable domain models & invariants
    - `repository/`: port interfaces
    - `usecase/`: single-responsibility business actions (`1 UseCase = 1 action`)
  - `data/` — I/O implementations:
    - `dto/`: only where a real external boundary exists (SQLite, wire codec, FileProvider, keystore/vault)
    - `mapper/`: 1 mapper layer per real boundary (no pass-through boilerplate)
    - `datasource/` & `repository/`: port implementations
  - `presentation/` — UI state, thin ViewModel/Controller, thin Compose screens
  - `di/` — Feature Koin modules (`koin-core` / `koin-android` 4.1.1 in `RelaisModules.kt`)
- **Single Owner**:
  - Hardware radios & node lifecycle: owned solely by `RelaisNodeEngineCoordinator` + `RelaisDriversManager` inside `RelaisNodeService` (`FOREGROUND_SERVICE_REMOTE_MESSAGING` + `stopWithTask="false"` for Android 15 boot safety; never `dataSync`).
  - Encrypted storage & attachment vault: owned solely by `RelaisVault` + `RelaisDatabaseSchema` (never downgrade `DB_VERSION >= 6`).
  - Outbound delivery & retries: owned solely by `RelaisOutboundDispatcher`.
  - Live location sharing & GPS lifecycle: owned solely by `LiveLocationCoordinator`.
  - Voice calls & audio pipeline: owned solely by `RelaisCallCoordinator`.
- **Module & App Identity Invariants**:
  - `:app`: `namespace = "fr.sakemaer.relais"`, `applicationId = "fr.sakemaer.relais"`, zero dependency on `:design-system` or `:android-launcher`.
  - `:android-reticulum-runtime`: MUST NEVER declare `LOCATION` or any Android `<uses-permission>` in its `AndroidManifest.xml`.
  - `:app` Release builds MUST always sign with `relaisRelease` (`.signing/relais-release.keystore` or `RELAIS_KEYSTORE_*` env vars) and never fall back to debug signing.
- **SQLite & Identity Safety**:
  - `RelaisDatabaseSchema.DB_VERSION >= 6` (never downgrade; schema migrations must preserve user history and `contact_telemetry_samples`).
  - Never clear, overwrite, or regenerate `local_identity` on device or in tests.

## 2. Concise Diffs & 400-Line Ceiling
- Keep changes minimal, readable, and strictly scoped to the active fix or feature.
- **All main `.kt` files** in `:relais-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, and `:desktop`: strictly `<= 400` lines (enforced by `RelaisArchitectureInvariantsTest`, `RelaisCoreArchitectureInvariantsTest`, and `DesktopArchitectureAndDbTest`). `architecture/file-size-ratchet.properties` must stay empty of oversized waivers.

## 3. 4-Level Testing Contract & Iron Rule on Tests
1. **Level 1 (JVM Unit Tests)**: test every `domain/` model, policy, codec, and usecase. Every bugfix MUST include an anti-regression test written to fail on the bug before fixing it.
2. **Level 2 (Architecture & DI Tests)**: enforce `domain/` purity, 400-line ceiling, Koin `verify()` (`RelaisKoinGraphVerificationTest`), manifest permissions/service types, and `fr.sakemaer.relais` + release signing invariants across modules.
3. **Level 3 (Non-Destructive `androidTest`)**: `connectedAndroidTest` is blocked by default to avoid wiping device `local_identity`/Keystore; run instrumented checks against isolated temp DB/files cleaned up in `@After` via `am instrument`, and ALWAYS reinstall the Release APK afterward (`adb install -r`).
4. **Level 4 (Release & Device Smoke Gate)**: verify `./gradlew :relais-core:test :reticulum-core:test :android-reticulum-runtime:testDebugUnitTest :app:testDebugUnitTest :app:assembleRelease`, confirm `aapt2` metadata (`fr.sakemaer.relais`) and `apksigner` Release certificate (`CN=Relais`), install with `adb install -r` (preserving user data), and verify live PID + clean `logcat`.

- **IRON RULE ON EXISTING TESTS**: NEVER modify or weaken an existing test silently to make a build green. Any modification to an existing test MUST be explicitly explained and justified to the user (contract change vs proven test bug).
- **Versioning & Changelog**: for every user-facing feature or fix shipped, bump `versionCode` (+1) and `versionName` in `app/build.gradle.kts`, update `appVersion` in `desktop/build.gradle.kts`, `SharedConstants.APP_VERSION` in `SharedModels.kt`, and the fallback version in `OpenSourceNotices.kt`, prepend a bilingual (EN/FR) release entry in `AppChangelog.kt`, update the current-version test assertions (explicitly explained per the Iron Rule), and verify with `python3 scripts/extract-release-info.py --check`.

## 4. Protocol Interop & Privacy Invariants
- **Standard LXMF/LXST compatibility**: remain interoperable with Sideband, Columba, MeshChat, and Reticulum propagation/NomadNet nodes while keeping Relais extension fields (`0x41` read receipts, `0x42` contact cards, `0x43` capabilities, `0x44` explicit location pin) optional and safely ignorable by non-Relais peers.
- **Telemetry vs Chat Pins**: silent live telemetry and Sideband piggybacked `FIELD_TELEMETRY` / `FIELD_TELEMETRY_STREAM` updates feed `contact_telemetry_samples` without creating spurious `LOCATION` chat bubbles unless `FIELD_LOCATION_PIN (0x44)` is present.
- **Default-Closed Privacy**: unknown incoming messages and unknown incoming calls remain disabled by default; untrusted callers/senders never pollute the main inbox or trigger notifications when blocked.

## 5. GitHub Workflow, CI & Releases (Trunk-Based Development)
- **Branch & Tag Protection (`Rulesets`)**: `main` is protected against direct pushes, force-pushes, and deletion; published release tags (`v*`) are immutable.
- **Standard Contribution Flow**:
  1. Branch from up-to-date `main` using a short-lived descriptive branch (`feat/...`, `fix/...`, `refactor/...`, `chore/...`, `docs/...`).
  2. Verify locally before pushing: `python3 scripts/extract-release-info.py --check` + full multi-module Gradle tests & Kover 100% (`:app:koverVerify`).
  3. Commit using **Conventional Commits** (`feat:`, `fix:`, `refactor:`, `test:`, `ci:`, `docs:`, `chore:`).
  4. Open a Pull Request (`gh pr create`), wait for the required CI check `Verify (Tests, Architecture & Kover)` (`gh pr checks --watch`), and merge via **Squash & Merge** (`gh pr merge --squash --delete-branch`).
- **Automated Multi-Platform Releases**: when a merged PR on `main` introduces an untagged `versionName`, `.github/workflows/release.yml` MUST re-run `.github/workflows/ci.yml` (`Verify (Tests, Architecture & Kover)`) before building Android signed APK + Linux (`.tar.gz` & `.AppImage`) + macOS (`.dmg`) + Windows (`.msi`) + `SHA256SUMS.txt`, and only creates `v<version>` + the GitHub Release after all checks and builds pass.
- **Documentation Language**: all repository Markdown files (`*.md`) MUST be written in English.
- **Public-Repo Privacy**: never commit `.signing/`, `local.properties`, backups (`*.relaisbackup`), real IPs/VPS hostnames, personal Reticulum hashes, real GPS coordinates, or local filesystem paths.
