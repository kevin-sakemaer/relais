# Relais Engineering & Architecture Rules

Applies to all modules in this repository (`:relais-core`, `:reticulum-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, `:desktop`). See [ARCHITECTURE.md](ARCHITECTURE.md) for the full module dependency graph and the **"Where Does Code Go & Why?"** decision matrix.

## 1. Architecture (KISS / SRP / CLEAN / FEATURE + Koin 4.1.1)
- **Feature-first structure & KMP sharing**:
  - Cross-platform pure-Kotlin domain logic (`features/<feature>/domain/`), adaptive navigation (`ui/navigation/`), generated build metadata/strings/changelog (`shared/core/`, `shared/i18n/`), and shared Compose Multiplatform UI (`shared/ui/`) live in **`:relais-shared/commonMain`** so Android and Desktop share one canonical implementation.
  - Android-only UI, MapLibre maps, CameraX scanner, SQLite DAOs, Keystore/Vault, and Koin DI (`RelaisModules.kt`) live in **`:app`**; Android radio drivers, audio pipeline, and foreground service live in **`:android-reticulum-runtime`**.
  - Desktop JVM adapters (JDBC SQLite, OS keyring, JavaSound, OpenStreetMap tiles, native packaging) live in **`:desktop`**.
  - Pure cryptography, vault container (`RELVAULT1`, with transparent legacy `BLKVAULT1` read & migration), and encrypted backup codec (`RELBAK1`) live in **`:relais-core`**; Reticulum / LXMF / LXST / NomadNet wire codecs, Concentus Opus / Ogg, and QR matrix codecs live in **`:reticulum-core`**.
- **Strict layer boundaries** across `:app` and `:relais-shared`:
  - `domain/`: **Pure Kotlin only** (`0 android.*`, `0 androidx.*`, `0 java.sql.*`, `0 org.maplibre.*`, `0 java.awt.*`, `0 javax.swing.*`):
    - `model/`: immutable domain models & invariants
    - `repository/`: port interfaces
    - `usecase/`: single-responsibility business actions (`1 UseCase = 1 action`)
  - `data/` (`:app`, `:desktop`): I/O implementations (`dto/`, 1 `mapper/` per real boundary, `datasource/`, `repository/`).
  - `presentation/`: UI state, thin ViewModel/Controller, thin Compose screens.
  - `di/`: Koin modules verified statically by `RelaisKoinGraphVerificationTest`.
- **Canonical Precedence Rule (Android vs. Desktop)**:
  - Whenever Android and Desktop diverge in business rules, wire formats, privacy defaults, telemetry behavior, or UI structure, **Android is canonical**, **except** Desktop pointer/hover/cursor ergonomics (`Modifier.handCursor()`, `SharedActionRow`, `SharedFilterChip`, zero raw `FilterChip(`, rounded pill header hover, clipped bubble hover, circular reaction buttons, and right-click context menus, guarded by `DesktopHoverAndCursorTest`).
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

## 2. Concise Diffs, 400-Line Ceiling & Desktop UI Guard
- Keep changes minimal, readable, and strictly scoped to the active fix or feature.
- **All main `.kt` files** in `:relais-core`, `:reticulum-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, and `:desktop`: strictly `<= 400` lines (enforced by `RelaisArchitectureInvariantsTest`, `RelaisCoreArchitectureInvariantsTest`, `ReticulumCoreArchitectureInvariantsTest`, and `DesktopArchitectureAndDbTest`). `architecture/file-size-ratchet.properties` must stay empty of oversized waivers.
- Every `.kt` file under `relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/` MUST NOT call raw `FilterChip(` and MUST use `handCursor(`, `SharedActionRow(`, or `SharedFilterChip(` (enforced by `DesktopHoverAndCursorTest`).

## 3. 4-Level Testing Contract & Iron Rule on Tests
1. **Level 1 (JVM Unit Tests)**: test every `domain/` model, policy, codec, and use case across `:relais-core`, `:reticulum-core`, `:relais-shared`, `:app`, and `:desktop`. Every bugfix MUST include an anti-regression test written to fail on the bug before fixing it. All 4 pure/domain boundaries enforce **100% Kover line coverage** (`:relais-core:koverVerify`, `:relais-shared:koverVerify`, `:android-reticulum-runtime:koverVerify`, `:app:koverVerify`).
2. **Level 2 (Architecture & DI Tests)**: enforce `domain/` purity (`app`, `android-reticulum-runtime`, `relais-shared/commonMain`), 400-line ceiling, Koin `verify()` (`RelaisKoinGraphVerificationTest`), manifest permissions/service types, Desktop hover/cursor guards, EN/FR string completeness, and `fr.sakemaer.relais` + release signing invariants.
3. **Level 3 (Non-Destructive `androidTest`)**: `connectedAndroidTest` is blocked by default to avoid wiping device `local_identity`/Keystore; run instrumented checks against isolated temp DB/files cleaned up in `@After` via `am instrument`, and ALWAYS reinstall the Release APK afterward (`adb install -r`).
4. **Level 4 (Release & Device Smoke Gate)**: verify `./gradlew :relais-core:test :relais-core:koverVerify :reticulum-core:test :relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify :android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify :app:testDebugUnitTest :app:koverVerify :desktop:test :app:assembleRelease`, confirm `aapt2` metadata (`fr.sakemaer.relais`) and `apksigner` Release certificate (`CN=Relais`), install with `adb install -r` (preserving user data), and verify live PID + clean `logcat`.

- **IRON RULE ON EXISTING TESTS**: NEVER modify or weaken an existing test silently to make a build green. Any modification to an existing test MUST be explicitly explained and justified to the user (contract change vs proven test bug).
- **Single-Source Versioning & Changelog**: root `version.properties` (`versionName`, `versionCode`) is the single source of truth auto-injected into `:app`, `:desktop`, `RelaisBuildVersion`, `SharedConstants.APP_VERSION`, packaging scripts, and `site/`. **Regular feature/fix PRs MUST NOT modify `version.properties`, `SharedChangelog*.kt`, or `packaging/linux/fr.sakemaer.relais.metainfo.xml`.** Version bumps (`versionCode + 1`, `0.x.0` minor on Sunday releases, `0.x.y` patch on manual mid-week fixes), bilingual EN/FR entries in `relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedChangelog.kt` (listing **only user-facing Android/Desktop changes**, automatically rolling older releases into chained `SharedChangelogArchive*.kt` files at `<= 390` lines), and `metainfo.xml` entries are applied exclusively by `scripts/release.py` via `.agents/skills/release/SKILL.md`, and verified with `python3 scripts/extract-release-info.py --check` (which extracts **English-only** GitHub Release notes).

## 4. Protocol Interop, Legal Boundary & Privacy Invariants
- **Pinned Spec Versions (PyPI / `rngit`)**: target **RNS `1.6.2`**, **LXMF `1.3.2`**, and **LXST `0.6.2`** (`ReticulumSpecVersions.kt`, `scripts/interop/requirements-spec.txt`) as shipped on PyPI and `rngit`. Never bundle or copy code from official Python `LXST` (`CC BY-NC-ND 4.0`); `:reticulum-core`'s `lxst/` is minimal Kotlin signaling and RFC 6716 Opus framing for `lxst.telephony` call interoperability, validated black-box against unmodified `lxst==0.6.2`.
- **Standard LXMF/LXST compatibility**: remain interoperable with Sideband, Columba, MeshChat, and Reticulum propagation/NomadNet nodes. Preserve official LXMF `1.3.2` keys (`FIELD_COMMENT = 0x41`, `FIELD_CONTINUATION = 0x42`) and keep Relais extension fields strictly in `0x5201..0x5206` (`0x5201` read receipts, `0x5202` contact cards, `0x5203` capabilities, `0x5204` explicit location pin, `0x5205` reaction remove, `0x5206` typing indicator), optional and safely ignorable by non-Relais peers.
- **Telemetry vs Chat Pins**: silent live telemetry and Sideband piggybacked `FIELD_TELEMETRY` / `FIELD_TELEMETRY_STREAM` updates feed `contact_telemetry_samples` without creating spurious `LOCATION` chat bubbles unless `FIELD_LOCATION_PIN (0x5204)` is present.
- **Default-Closed Privacy**: unknown incoming messages and unknown incoming calls remain disabled by default; untrusted callers/senders never pollute the main inbox or trigger notifications when blocked.

## 5. GitHub Workflow, CI & Releases (Trunk-Based Development)
- **Branch & Tag Protection (`Rulesets`)**: `main` is protected against direct pushes, force-pushes, and deletion; published release tags (`v*`) are immutable.
- **Standard Contribution Flow**:
  1. Branch from up-to-date `main` using a short-lived descriptive branch (`feat/...`, `fix/...`, `refactor/...`, `chore/...`, `docs/...`).
  2. **Verify everything locally BEFORE pushing** (never rely on CI as a first check):
     - `python3 scripts/extract-release-info.py --check`
     - `python3 scripts/build-and-verify-site.py --verify`
     - `bash -n packaging/linux/build-tarball.sh packaging/linux/build-appimage.sh`
     - Full multi-module Gradle suite (`:relais-core:test`, `:relais-core:koverVerify`, `:reticulum-core:test`, `:relais-shared:desktopTest`, `:relais-shared:testDebugUnitTest`, `:relais-shared:koverVerify`, `:android-reticulum-runtime:testDebugUnitTest`, `:android-reticulum-runtime:koverVerify`, `:app:testDebugUnitTest`, `:app:koverVerify`, `:desktop:test`).
  3. Commit using **Conventional Commits** (`feat:`, `fix:`, `refactor:`, `test:`, `ci:`, `docs:`, `chore:`).
  4. Open a Pull Request (`gh pr create`) using `.github/pull_request_template.md` populated with concrete verification evidence, wait for the required CI check `Verify (Tests, Architecture & Kover)` (`gh pr checks --watch`), and merge via **Squash & Merge** (`gh pr merge --squash --delete-branch`).
- **PR Verification Evidence (Mandatory)**: every Pull Request description MUST contain concrete, reproducible proof of what was tested and verified (never generic claims like "tested locally") before merge:
  - **Exact commands & observed results**: list the local commands actually executed and their real pass outputs/task counts (unit/architecture tests, all four `:koverVerify` gates, release metadata/SEO/shell checks, and repeated `--rerun-tasks` stress runs for concurrency or timing fixes).
  - **Bugfix / UI / Web / Release proof**: cite the anti-regression test name(s) and what they verify for bugfixes; attach or reference anonymized screenshots / layout captures (desktop/mobile, light/dark), SEO audit output, or device smoke verification (`aapt2` metadata, `apksigner` cert `CN=Relais`, live PID / clean `logcat`) when UI, web, or release behavior is affected.
  - **Existing Tests (Iron Rule)**: explicitly state whether any existing test was modified, and justify every modification (contract change vs proven test bug).
  - **Privacy & Accuracy**: cite only checks and outputs observed directly in this workspace after the final edit, and confirm all pasted outputs/screenshots are scrubbed of personal Reticulum hashes, real IPs, GPS coordinates, secrets, and local filesystem paths.
- **Automated Multi-Platform Releases**: Relais uses a trunk-based pre-release cycle (`docs/release-cycle.md`): regular PRs never bump versions, an Antigravity `/automation` runs `.agents/skills/release/SKILL.md` (`--bump minor` -> `0.x.0`) every Sunday at 18:00 `Europe/Paris` (skipping cleanly when no app-impacting changes landed since the last tag), and urgent mid-week fixes cut `0.x.y` (`--bump patch`) manually from `main` with preview confirmation. When a release PR merges into `main` introducing an untagged `versionName`, `.github/workflows/release.yml` MUST re-run `.github/workflows/ci.yml` (`Verify (Tests, Architecture & Kover)`) before building Android signed APK + Linux (`.tar.gz` & `.AppImage`) + macOS (`.dmg`) + Windows (`.msi`) + `SHA256SUMS.txt`, and only creates `v<version>` + the GitHub Release (with **English-only** titles and release notes generated by `scripts/extract-release-info.py`) after all checks and builds pass.
- **Documentation & Release Language**: all repository Markdown files (`*.md`), Pull Requests, and GitHub Releases (titles & release notes) MUST be written in English only.
- **Public-Repo Privacy**: never commit `.signing/`, `local.properties`, backups (`*.relaisbackup`), real IPs/VPS hostnames, personal Reticulum hashes, real GPS coordinates, or local filesystem paths.

## 6. Multi-Agent Delivery Pipeline (Backlog -> Merge)
- **Single-responsibility roles** (`.agents/skills/<role>/SKILL.md`, orchestrated via deterministic Python 3.12 stdlib CLIs `scripts/triage-issues.py`, `scripts/pipeline.py`, and `scripts/issue-status-sync.py`):
  1. `issue-triage`: classifies untriaged non-Draft issues (security first, external-command auto-closure with repeat-offender block warning via `outcome: "external_command"`, splitting, duplicates, `needs-info`). Triaged issues stay in **Backlog**.
  2. `bug-repro`: reproduces triaged `bug` issues **while still in Backlog** (prioritizing any unconfirmed bug already in `stage/todo`), without committing or pushing code (`reproduce_external_bugs: true` while preserving `status/needs-approval`).
  3. `grill-me`: hybrid design clarification (async GitHub comments by default up to 5 rounds, or interactive live Antigravity chat) for **non-bug** `stage/todo` issues. Bugs skip `grill-me`.
  4. `acceptance-criteria`: writes testable `AC-1..N`, verified disk `candidate_files`, architecture constraints, and verification commands for `stage/ac` and confirmed/skipped `bug` issues in `stage/todo` -> `stage/dev`.
  5. `dev-implement`: implements `stage/dev` and fixes `stage/dev-rework` (max **5 iterations**), runs full local verification before push, opens/updates PR referencing `Closes #<N>`, and calls `scripts/pipeline.py dev-handoff` -> `stage/ci`.
  6. CI Gate (`.github/workflows/ci-gate.yml`): deterministic `workflow_run` job advancing `stage/ci` PRs to `stage/review` on green CI or returning to `stage/dev-rework` (max **3 retries**) before escalating.
  7. `tech-review` & `ac-review`: independent, strictly read-only reviews on green-CI `stage/review` PRs. Both must approve the **exact same `head_sha`** to advance to `stage/criticality`; any `changes_requested` returns the PR to `stage/dev-rework` (or escalates at 5 iterations).
  8. `pr-criticality`: combines non-overridable deterministic hard triggers (crypto, protocol, DB schema, vault/backup/keystore, manifest, workflows, packaging, root Gradle, `version.properties`, `SharedChangelog*`, existing test changes, >500 lines, >15 files, >=3 Gradle modules, `p0-critical`/`security`/`area/crypto`/`area/protocol`) with semantic risk analysis -> `stage/ready-to-merge` (`low`/`medium`) or `stage/human-approval` (`high`/`critical`).
  9. `pr-merge`: executes `scripts/pipeline.py merge --pr <P>` for live-verified, atomic SHA-locked Squash & Merge (`BEHIND` updates branch -> `stage/ci`; `DIRTY` or `/rework` -> `stage/dev-rework`).
  10. `release`: cuts weekly automated `0.x.0` pre-releases (Sunday 18:00 `Europe/Paris`, skipped when no app-impacting changes exist) and manual mid-week `0.x.y` fix releases from `main` via `scripts/release.py` (`collect` -> `validate` -> `prepare`, automatic changelog archive rollover at `<= 390` lines) and opens/auto-merges `release/v<version>` PRs triggering `.github/workflows/release.yml` (`docs/release-cycle.md`).
- **Source of Truth & Config**: `.github/pipeline-config.json` and `.github/pipeline-labels.json` (19 labels disjoint from the 32 labels in `.github/triage-labels.json`). **GitHub native Issue Statuses** (`Draft`, `Backlog`, `Todo`, `In progress`, `In review`, `Done`, `Not planned`, `Duplicate`) own `Backlog <-> Todo` promotion and are synced instantaneously via `.github/workflows/issue-status-sync.yml` (`issues: types: [status_changed, labeled, unlabeled, reopened]`) using the built-in `GITHUB_TOKEN` (**zero PATs, zero secrets**).
- **Critical PR Approval**: maintainer approves high/critical PRs on the current commit by commenting `/approve <short_sha>` (or a standard GitHub `APPROVED` review on exact `commit_id` for external PRs), and requests rework via `/rework <reason>`. Any new push invalidates prior approvals and reviews automatically.
- **Full guide**: see [docs/agent-pipeline.md](docs/agent-pipeline.md), [docs/triage-automation.md](docs/triage-automation.md), and [docs/release-cycle.md](docs/release-cycle.md).
