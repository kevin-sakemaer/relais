# Relais Technical Architecture

This document outlines the multi-module architecture, module placement rules (*where goes what and why*), engineering invariants, Reticulum/LXMF/LXST protocol stack, and automated CI/CD pipelines powering **Relais** (`fr.sakemaer.relais`).

---

## 1. Multi-Module Overview

Relais is organized into **8 strictly decoupled Gradle modules** (each carrying **one single license**), sharing **100% of the cryptography, wire protocols, core business rules, adaptive navigation state, and shared Compose Multiplatform UI** across Android and Desktop (Linux, macOS, Windows):

```mermaid
flowchart TB
    APP[":app (Android Shell · CC BY-NC-SA 4.0)"]
    DESK[":desktop (JVM Desktop · CC BY-NC-SA 4.0)"]
    SHARED[":relais-shared (KMP Domain & UI · CC BY-NC-SA 4.0)"]
    RUNTIME[":android-reticulum-runtime (Android Drivers · CC BY-NC-SA 4.0)"]
    VIDEO[":relais-video (1-to-1 Video RTP/Control · CC BY-NC-SA 4.0)"]
    LXST[":relais-lxst (LXST 0.6.2 Telephony · Mark Qvist CC BY-NC-ND 4.0)"]
    RNS[":reticulum-core (RNS 1.6.2 · LXMF 1.3.2 · NomadNet · Opus · QR · Reticulum License)"]
    CORE[":relais-core (Crypto · RelVault1 · RelBak1 · CC BY-NC-SA 4.0)"]

    APP --> SHARED
    APP --> RUNTIME
    APP --> VIDEO
    APP --> LXST
    APP --> RNS
    APP --> CORE

    DESK --> SHARED
    DESK --> VIDEO
    DESK --> LXST
    DESK --> RNS
    DESK --> CORE

    SHARED --> VIDEO
    SHARED --> LXST
    SHARED --> RNS
    SHARED --> CORE

    RUNTIME --> VIDEO
    RUNTIME --> LXST
    RUNTIME --> RNS
    RUNTIME --> CORE

    VIDEO --> LXST
    VIDEO --> RNS

    LXST --> RNS
    LXST --> CORE

    RNS --> CORE
```

| Module | License | Targets | Primary Responsibilities |
| --- | --- | --- | --- |
| **`:relais-core`** | `CC BY-NC-SA 4.0` | Pure Kotlin / JVM | Cryptographic primitives (`Ed25519`, `X25519`, `HKDF-SHA256`, `AES-256-GCM`), streaming chunked vault format (`RELVAULT1`, backward-compatible with legacy `BLKVAULT1`), portable encrypted backup codec (`RELBAK1` via `RelaisBackupCodec`), and `WallClock`. |
| **`:reticulum-core`** | `Reticulum License` (`reticulum-core/LICENSE`) | Pure Kotlin / JVM | Independent Kotlin Reticulum stack (`RNS 1.6.2`, `PathTable`, `RnsLink`, split resources up to 1 GB, `IFAC`), **LXMF `1.3.2`** router & propagation sync, **NomadNet** Micron client, **Concentus Opus** / **RFC 7845 Ogg** containers, and **ZXing QR matrix** encoding (`QrMatrixCodec`). (Authoritative specs: PyPI / `rngit`.) |
| **`:relais-lxst`** | `CC BY-NC-ND 4.0` attribution (`relais-lxst/LICENSE`) | Pure Kotlin / JVM | App-specific, strictly non-commercial Kotlin **`lxst.telephony` (`LXST 0.6.2`)** call signaling & framing (`Copyright (c) Mark Qvist`, excluded from `CC BY-NC-SA 4.0` derivative/redistribution grants; official Python LXST is not bundled). |
| **`:relais-video`** | `CC BY-NC-SA 4.0` (`relais-video/LICENSE`) | Pure Kotlin / JVM | Relais's original 1-to-1 encrypted video signaling & RTP transport (`0x5210..0x5212` over `RnsLink` `CONTEXT_CHANNEL`, H.264/VP8 packetizers, `LxstVideoSessionController`), separate from LXST. |
| **`:relais-shared`** | `CC BY-NC-SA 4.0` | KMP (`Android` + `Desktop JVM`) | **Single source of truth** across platforms for: (1) build version (`RelaisBuildVersion` generated from `version.properties`), bilingual EN/FR changelog (`SharedChangelog` + `SharedChangelogArchive`), license/attribution notices (`SharedOpenSourceNotices`), and string catalog (`SharedStringsCatalog` generated from Android `strings.xml`); (2) shared **pure-Kotlin `domain/`** models, policies, and use cases (`features.*.domain.*`); (3) adaptive navigation & split layout policy (`RelaisNavigationState`, `RelaisAdaptiveLayoutPolicy`); (4) Material 3 palette/shapes (`RelaisSharedTheme`), reusable UI building blocks (`SharedConversationComponents`, `SharedListComponents`, `SharedActionRow`, `SharedFilterChip`, `SharedTelemetrySensorsView`, `SharedMessagingWidgets`, `SharedSplitChrome`) consumed directly by both Android and Desktop, and shared Compose Multiplatform screens (`SharedSettingsSubScreens`, `SharedPickersAndOverlays`, `SharedAdvancedPanes`, `SharedCallsPane`, etc.). |
| **`:android-reticulum-runtime`** | `CC BY-NC-SA 4.0` | Android Library | Android hardware & socket drivers (`AutoInterface`, BLE Mesh GATT/Advertising, LoRa RNode USB-OTG & Bluetooth SPP, TCP client), `AudioRecord`/`AudioTrack` voice pipeline, and Camera2/audio helpers. **Invariant: zero `<uses-permission>` declarations in `AndroidManifest.xml`.** |
| **`:app`** | `CC BY-NC-SA 4.0` | Android Application | Android-only *feature-first* layer (`fr.sakemaer.relais`), Android Keystore-backed encrypted SQLite (`RelaisDatabaseSchema` + `RelaisVault`), persistent `RelaisNodeService` (`FOREGROUND_SERVICE_REMOTE_MESSAGING` + `stopWithTask="false"`), Koin 4.1.1 DI (`RelaisModules`), **MapLibre** maps, CameraX QR scanner, dynamic colors/edge-to-edge bars, and thin Compose delegates calling `:relais-shared`. |
| **`:desktop`** | `CC BY-NC-SA 4.0` | JVM Desktop | Linux / macOS / Windows client (`1280×800`), `DesktopNodeEngine`, `DesktopInboundStorageAdapter` (bridging JDBC SQLite to shared `ProcessInboundLxmfUseCase`), OS keyring (`secret-tool` / macOS Keychain / Windows DPAPI), `javax.sound.sampled` audio, OpenStreetMap tile cache, desktop pointer/hover ergonomics, and native installers (`tar.gz`, AppImage, Flatpak, `.dmg`, `.msi`). |

---

## 2. Where Does Code Go & Why?

Use this decision matrix before creating any file or adding logic:

| Concern / Artifact Type | Exact Destination | Why It Lives There |
| --- | --- | --- |
| **Version (`versionName`, `versionCode`)** | Root [version.properties](version.properties) | Single source of truth auto-injected into `:app`, `:desktop`, `:relais-shared` (`RelaisBuildVersion`), packaging scripts, and `site/`. Prevents multi-file version drift. |
| **In-app & release Changelog + OSS notices** | [SharedChangelog.kt](relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedChangelog.kt), [SharedChangelogArchive.kt](relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedChangelogArchive.kt), [SharedOpenSourceNotices.kt](relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedOpenSourceNotices.kt) | Shared identically by Android UI, Desktop UI, and `scripts/extract-release-info.py` (which generates English GitHub Release notes). |
| **UI strings (EN / FR)** | `app/src/main/res/values/strings.xml` & `values-fr/strings.xml` | Android XML resources compile into `R.string.*` and automatically generate `SharedStringsCatalog.kt` in `:relais-shared` (`tr(...)`). |
| **Cryptography, Vault format & Backups (`RELBAK1`)** | `:relais-core` | Platform-independent security core with zero UI or Android dependencies and 100% Kover line coverage. |
| **Reticulum / LXMF / NomadNet / Opus / Ogg / QR codecs** | `:reticulum-core` | Wire-level interoperability layer (`Reticulum License`); zero database or UI coupling. |
| **LXST `0.6.2` telephony interoperability** | `:relais-lxst` | Isolated non-commercial module carrying Mark Qvist `CC BY-NC-ND 4.0` attribution (`relais-lxst/LICENSE`). |
| **1-to-1 encrypted video transport (`0x5210..0x5212`)** | `:relais-video` | Relais's own `CC BY-NC-SA 4.0` video signaling/RTP layer (`relais-video/LICENSE`), separate from LXST. |
| **Shared business rules, domain policies & inbound use cases** | `relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/features/<feature>/domain/` | Pure Kotlin (`0 android.*`, `0 androidx.*`, `0 java.sql.*`, `0 org.maplibre.*`, `0 java.awt.*`, `0 javax.swing.*`). Executed identically on Android and Desktop via port interfaces (`InboundStoragePort`, etc.) with 100% Kover coverage. |
| **Adaptive navigation & split-pane policy** | `relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/ui/navigation/` | Keeps Phone/Tablet/Desktop navigation transitions, rail tab selection, and overlay rules unified. |
| **Cross-platform Compose screens & reusable UI bricks** | `relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/` | Single source of truth for reusable UI bricks (`SharedConversationHeader`, `SharedReplyQuoteBlock`, `SharedReplyComposerBanner`, `SharedQuickReactionBar`, `SharedOutgoingStatusIcon`, `SharedEmptyState`, `SharedConversationRowContent`, `SharedDestructiveConfirmDialog`, `SharedActionRow`, `SharedFilterChip`) and shared feature screens consumed by both `:desktop` and `:app`. |
| **Android Keystore, SQLite DAOs, Koin DI, MapLibre, CameraX, Foreground Service** | `:app` (UI/DI/Data) & `:android-reticulum-runtime` (radios/audio/service) | Android OS APIs, permissions, Android-only libraries, and hardware lifecycle cannot live in pure KMP code. |
| **Desktop JDBC SQLite, OS Keyring, JavaSound, File dialogs, Native Installers** | `:desktop` | JVM Desktop I/O adapters implementing the same shared domain/storage contracts. |

### Canonical Precedence Rule (Android vs. Desktop)
Whenever Android and Desktop diverge in business logic, wire formats, privacy gates, telemetry rules, or UI structure, **Android is the canonical source of truth**, **except** for Desktop pointer/mouse ergonomics introduced for desktop usability:
- `Modifier.handCursor()`, `SharedActionRow`, `SharedFilterChip` (`hoveredElevation = 0.dp`, zero raw `FilterChip(` across both `:relais-shared` screens and `:app` features), pill-clipped conversation header (`SharedConversationHeader`), clipped list/bubble hovers (`SharedConversationRowContent`), circular quick-reaction buttons (`SharedQuickReactionBar`), and right-click message context menus (`onSecondaryClick`), enforced automatically by `DesktopHoverAndCursorTest`.

---

## 3. Clean Architecture & Automated Guardrails

### *Feature-First* Layering (`features/<feature>/`)
Every feature across `:app` and `:relais-shared` enforces unidirectional CLEAN boundaries wired on Android via **Koin 4.1.1**:
- **`domain/`** (**pure Kotlin only**: zero `android.*`, `androidx.*`, `java.sql.*`, `org.maplibre.*`, `java.awt.*`, or `javax.swing.*` imports):
  - `model/`: immutable domain models & invariants
  - `repository/`: port interfaces
  - `usecase/`: single-responsibility business actions (`1 UseCase = 1 action`)
- **`data/`** (`:app`, `:desktop`): I/O implementations (`dto/`, one `mapper/` per external boundary, `datasource/`, `repository/`).
- **`presentation/`**: immutable UI state, thin ViewModels/Controllers, thin Compose screens with zero direct DB or service imports.
- **`di/`** (`:app`, `:desktop`): Koin modules verified statically by `RelaisKoinGraphVerificationTest`.

### Automated Guardrails (Enforced in CI)
1. **400-line ceiling**: every main `.kt` file across `:relais-core`, `:reticulum-core`, `:relais-lxst`, `:relais-video`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, and `:desktop` is capped at **400 lines** (enforced by `RelaisArchitectureInvariantsTest`, `RelaisCoreArchitectureInvariantsTest`, `ReticulumCoreArchitectureInvariantsTest`, `RelaisLxstArchitectureInvariantsTest`, `RelaisVideoArchitectureInvariantsTest`, and `DesktopArchitectureAndDbTest`), with `architecture/file-size-ratchet.properties` kept empty.
2. **100% Kover domain coverage across 4 modules**: `:relais-core:koverVerify`, `:relais-shared:koverVerify`, `:android-reticulum-runtime:koverVerify`, and `:app:koverVerify` all enforce **100% line coverage** (`CoverageUnit.LINE`).
3. **Cross-platform UI consistency, pointer/hover & i18n parity**: `DesktopHoverAndCursorTest` rejects raw `FilterChip(` in every file under both `relais-shared/.../ui/screens/` and `app/.../features/`, and verifies shared reusable UI bricks are used by both Android and Desktop; `DesktopArchitectureAndDbTest` verifies every `tr("...")` key exists in both EN and FR.

---

## 4. Single Owners

| Concern | Shared / Core Contract | Android (`:app` + `:android-reticulum-runtime`) | Desktop (`:desktop`) |
| --- | --- | --- | --- |
| **Inbound LXMF & privacy firewall** | `ProcessInboundLxmfUseCase` + `InboundTrustPolicy` (`:relais-shared`) | `RelaisInboundStorageAdapter` -> `RelaisNodeService` | `DesktopInboundStorageAdapter` -> `DesktopInboundHandler` |
| **Radios & node lifecycle** | `RnsTransport` + `LxmfRouter` (`:reticulum-core`) | `RelaisNodeEngineCoordinator` + `RelaisDriversManager` in `RelaisNodeService` | `DesktopNodeEngine` |
| **Encrypted DB & vault** | `RelVault1` (`BLKVAULT1` compat) + `RelaisBackupCodec` (`:relais-core`) | `RelaisDatabaseSchema` (`DB_VERSION >= 6`) + `RelaisVault` | `DesktopDatabase` + `DesktopVault` |
| **Outbound queue & retries** | `NodeMaintenancePolicy` (`:relais-shared`) | `RelaisOutboundDispatcher` + `RelaisOutboundRecovery` | `DesktopNodeEngine` |
| **Telemetry & 24h expiry** | `ContactTelemetryParser` + `ContactLocationTrackBuilder` (`:relais-shared`) | `LiveLocationCoordinator` + `LocationFixQualityPolicy` | `DesktopAppController.openTelemetry` + `DesktopMediaAndTileHelper` |
| **Voice calls & audio pipeline** | `LxstCallEngine` + `ConcentusOpusCodec` + `CallHistoryRecordPolicy` | `RelaisCallCoordinator` + `AndroidOpusLxstAudioPipeline` | `LxstCallEngine` + `DesktopAudioPipeline` |

---

## 5. Cryptography, Protocol Stack & Interoperability

- **Decentralized Identity**: local `Ed25519` (signing) + `X25519` (key exchange) keypairs with zero central registration; `lxma://` invite links embed the verified public key.
- **Encryption at Rest**:
  - Media files & attachments encrypted using chunked `RELVAULT1` (`AES-256-GCM`, with transparent reading and automatic atomic migration of legacy `BLKVAULT1` files) bound to Android Keystore or Desktop OS keyring (`secret-tool` / Keychain / DPAPI).
  - Cross-device portable backups (`RELBAK1`) use PBKDF2 key derivation + `AES-256-GCM`.
- **Protocol Versions & Authoritative Upstream Source**: `:reticulum-core` and `:relais-lxst` align with **RNS `1.6.2`**, **LXMF `1.3.2`**, and **LXST `0.6.2`** as shipped on **PyPI / `rngit`** (`ReticulumSpecVersions.kt` and `scripts/interop/requirements-spec.txt`).
- **Relais LXMF Extension Fields (`0x5201..0x5206`)** (strictly outside official LXMF `1.3.2` `0x00..0x80`, safely ignored by Sideband, Columba, and MeshChat, preserving official `FIELD_COMMENT = 0x41` and `FIELD_CONTINUATION = 0x42`):
  - `0x5201` (`FIELD_READ_RECEIPT`): encrypted read confirmations.
  - `0x5202` (`FIELD_CONTACT_CARD`): shared contact introductions.
  - `0x5203` (`FIELD_CLIENT_CAPABILITIES`): peer feature flags.
  - `0x5204` (`FIELD_LOCATION_PIN`): distinguishes explicit chat map pins from silent telemetry (`FIELD_TELEMETRY` / `FIELD_TELEMETRY_STREAM`) persisted only in `contact_telemetry_samples`.
  - `0x5205` (`FIELD_REACTION_REMOVE`): explicit reaction removal signal.
  - `0x5206` (`FIELD_TYPING_INDICATOR`): ephemeral typing/voice recording signals over fast LAN/TCP links only.
- **Closed Privacy Defaults**: unknown incoming messages and calls are disabled by default; optional **IFAC** network/passphrase credentials isolate private TCP relays.

---

## 6. 4-Level Testing Contract & CI/CD

### Testing Contract
1. **Level 1 - JVM Unit Tests** (`:relais-core`, `:reticulum-core`, `:relais-lxst`, `:relais-video`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, `:desktop`): domain policies, binary codecs, PyPI-generated RNS `1.6.2` / LXMF `1.3.2` / LXST `0.6.2` golden vectors (`spec-golden-vectors.json`), live Python TCP interop (`scripts/interop/run-live-python-interop.py`), Desktop encrypted loopback & shared-domain parity tests, and headless Compose UI snapshot rendering.
2. **Level 2 - Architecture & DI Tests**: domain purity across `:app`, `:android-reticulum-runtime`, and `:relais-shared/commonMain`, 400-line ceiling across all 8 modules, license header and attribution guards (`RelaisLxstArchitectureInvariantsTest`, `RelaisVideoArchitectureInvariantsTest`), Koin `verify()`, manifest & signing checks, Desktop hover/cursor guards, and EN/FR string catalog completeness.
3. **Level 3 - Non-Destructive Instrumented Tests (`am instrument`)**: isolated temporary storage cleaned up in `@After` (never `connectedAndroidTest`).
4. **Level 4 - Release & Smoke Gate**: `aapt2` metadata + `apksigner` certificate checks, non-destructive `adb install -r`, clean `logcat`, and standalone Linux binary smoke run.

### GitHub Actions & GitHub Pages
- **[.github/workflows/ci.yml](.github/workflows/ci.yml)** (`Verify (Tests, Architecture & Kover)`): required before every **Squash & Merge** to `main`; checks version/changelog alignment, site SEO validation, packaging script syntax, all unit/architecture tests, and all four **Kover 100%** gates (`:relais-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`).
- **[.github/workflows/release.yml](.github/workflows/release.yml)** + **[scripts/release.py](scripts/release.py)**: regular PRs never touch `version.properties`, `SharedChangelog*.kt`, or `metainfo.xml`; weekly Sunday `0.x.0` pre-releases and manual mid-week `0.x.y` fixes are cut from `main` via [docs/release-cycle.md](docs/release-cycle.md) (`scripts/release.py` with automatic archive rollover at `<= 390` lines). When the release PR merges into `main` with a new untagged `versionName`, `release.yml` re-runs `ci.yml`, builds signed Android APK (`RELAIS_KEYSTORE_*`), Linux (`.tar.gz` + `.AppImage`), macOS (`.dmg`), and Windows (`.msi`), generates `SHA256SUMS.txt` and **English-only** release notes via [scripts/extract-release-info.py](scripts/extract-release-info.py), creates an immutable `v<version>` tag, and publishes the GitHub Release.
- **[.github/workflows/pages.yml](.github/workflows/pages.yml)** + **[scripts/build-and-verify-site.py](scripts/build-and-verify-site.py)**: builds the bilingual static site (`/` EN, `/fr/` FR), generates `sitemap.xml` / `robots.txt` / JSON-LD schemas (`SoftwareApplication`, `FAQPage`), validates technical SEO, and deploys cleanly on site/release updates to `https://relais.sakemaer.fr/`.
