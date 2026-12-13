# Relais Technical Architecture

This document outlines the multi-module architecture, engineering invariants, Reticulum/LXMF/LXST protocol stack, and automated CI/CD pipelines powering **Relais** (`fr.sakemaer.relais`).

---

## 1. Multi-Module Overview

Relais is organized into **6 strictly decoupled Gradle modules**, sharing 100% of the cryptography, protocol engine, and Compose Multiplatform UI across Android and Desktop (Linux, macOS, Windows):

```mermaid
flowchart TB
    APP[":app (Android Compose + Koin)"]
    DESK[":desktop (JVM Desktop Compose)"]
    SHARED[":relais-shared (Compose Multiplatform UI + i18n)"]
    RUNTIME[":android-reticulum-runtime (Android Drivers & Audio)"]
    RNS[":reticulum-core (RNS 1.6.2 · LXMF 1.3.2 · LXST · NomadNet)"]
    CORE[":relais-core (Crypto X25519 · HKDF · AES-GCM · BlkVault1)"]

    APP --> SHARED
    APP --> RUNTIME
    APP --> RNS
    APP --> CORE

    DESK --> SHARED
    DESK --> RNS
    DESK --> CORE

    SHARED --> RNS
    SHARED --> CORE

    RUNTIME --> RNS
    RUNTIME --> CORE

    RNS --> CORE
```

| Module | Targets | Primary Responsibilities |
| --- | --- | --- |
| **`:relais-core`** | Pure Kotlin / JVM | Cryptographic primitives (`Ed25519`, `X25519`, `HKDF-SHA256`, `AES-256-GCM`), streaming chunked vault format (`BLKVAULT1`), and wall-clock abstraction. |
| **`:reticulum-core`** | Pure Kotlin / JVM | Clean-room Reticulum stack (RNS `1.6.2`, `PathTable`, `RnsLink`, split resources up to 1 GB, `IFAC`), **LXMF `1.3.2`** router & store-and-forward propagation sync, **LXST** voice call signaling (FDX/PTT), and **NomadNet** Micron page client. |
| **`:relais-shared`** | KMP (`Android` + `Desktop JVM`) | Material 3 design system (`RelaisSharedTheme`), shared avatars/chrome, adaptive 2/3/4-pane split layout policy, Compose Multiplatform screens, Concentus Opus / RFC 7845 Ogg / ZXing QR codecs, encrypted backup codec (`RELBAK1`), and EN/FR string catalog generated from `strings.xml`. |
| **`:android-reticulum-runtime`** | Android Library | Android hardware & socket drivers (Wi-Fi Multicast `AutoInterface`, BLE Mesh GATT/Advertising, LoRa RNode USB-OTG & Bluetooth SPP, TCP client), `AudioRecord`/`AudioTrack` voice pipeline, Camera2 QR scanner. **Invariant: zero `<uses-permission>` declarations in `AndroidManifest.xml`.** |
| **`:app`** | Android Application | Jetpack Compose *feature-first* Android app (`fr.sakemaer.relais`), Android Keystore-backed encrypted SQLite, persistent `RelaisNodeService` (`FOREGROUND_SERVICE_REMOTE_MESSAGING` + `stopWithTask="false"`), **MapLibre** maps, notifications, and lock-screen/overlay calls. |
| **`:desktop`** | JVM Desktop | Linux / macOS / Windows client (`1280×800`), `DesktopNodeEngine`, `javax.sound.sampled` duplex/PTT audio, encrypted SQLite JDBC WAL (`secret-tool` / macOS Keychain / Windows DPAPI), keyboard shortcuts, drag-and-drop, and native installers (`tar.gz`, AppImage, Flatpak, `.dmg`, `.msi`). |

---

## 2. Clean Architecture & Structural Invariants

### *Feature-First* Layering (`features/<feature>/`)
Every feature inside `:app` enforces four unidirectional layers wired via **Koin 4.1.1**:
- **`domain/`** (**pure Kotlin only** — zero `android.*`, `androidx.*`, `java.sql.*`, or `org.maplibre.*` imports):
  - `model/`: immutable domain models & invariants
  - `repository/`: port interfaces
  - `usecase/`: single-responsibility business actions (`1 UseCase = 1 action`)
- **`data/`**: I/O implementations (`dto/`, one `mapper/` per external boundary, `datasource/`, `repository/`).
- **`presentation/`**: immutable UI state, thin ViewModels/Controllers, thin Compose screens with zero direct DB or service imports.
- **`di/`**: Koin feature modules verified statically by `RelaisKoinGraphVerificationTest`.

### Automated Guardrails
- **400-line ceiling**: every main `.kt` file across all application and library modules is capped at **400 lines** (enforced by `RelaisArchitectureInvariantsTest`, `RelaisCoreArchitectureInvariantsTest`, and `DesktopArchitectureAndDbTest`), with `architecture/file-size-ratchet.properties` kept empty.
- **100% Kover domain coverage**: all `fr.sakemaer.relais.features.*.domain.*` classes must maintain **100% line coverage** (`:app:koverVerify`).

---

## 3. Single Owners

| Concern | Android (`:app`) | Desktop (`:desktop`) |
| --- | --- | --- |
| **Radios & node lifecycle** | `RelaisNodeEngineCoordinator` + `RelaisDriversManager` in `RelaisNodeService` | `DesktopNodeEngine` |
| **Encrypted DB & vault** | `RelaisDatabaseSchema` (`DB_VERSION >= 6`) + `RelaisVault` | `DesktopDatabase` + `DesktopVault` |
| **Outbound queue & retries** | `RelaisOutboundDispatcher` + `RelaisOutboundRecovery` | `DesktopNodeEngine.flushOutboundQueue` |
| **Live location & telemetry** | `LiveLocationCoordinator` + `LocationFixQualityPolicy` | `DesktopAppController` + `DesktopMediaAndTileHelper` |
| **Voice calls & audio pipeline** | `RelaisCallCoordinator` + `AndroidOpusLxstAudioPipeline` | `LxstCallEngine` + `DesktopAudioPipeline` |

---

## 4. Cryptography, Protocol Stack & Interoperability

- **Decentralized Identity**: local `Ed25519` (signing) + `X25519` (key exchange) keypairs with zero central registration; `lxma://` invite links embed the verified public key.
- **Encryption at Rest**:
  - Media files & attachments encrypted using chunked `BLKVAULT1` (`AES-256-GCM`) bound to Android Keystore or Desktop OS keyring (`secret-tool` / Keychain / DPAPI).
  - Cross-device portable backups (`RELBAK1`) use PBKDF2 key derivation + `AES-256-GCM`.
- **Optional Relais LXMF Extensions** (safely ignored by Sideband, Columba, and MeshChat):
  - `0x41` (`FIELD_READ_RECEIPT`): encrypted read confirmations.
  - `0x42` (`FIELD_CONTACT_CARD`): shared contact introductions.
  - `0x43` (`FIELD_CLIENT_CAPABILITIES`): peer feature flags.
  - `0x44` (`FIELD_LOCATION_PIN`): distinguishes explicit chat map pins from silent telemetry (`FIELD_TELEMETRY` / `FIELD_TELEMETRY_STREAM`) persisted only in `contact_telemetry_samples`.
- **Closed Privacy Defaults**: unknown incoming messages and calls are disabled by default; optional **IFAC** network/passphrase credentials isolate private TCP relays.

---

## 5. 4-Level Testing Contract & CI/CD

### Testing Contract
1. **Level 1 — JVM Unit Tests** (`:relais-core`, `:reticulum-core`, `:relais-shared`, `:app`, `:desktop`): domain policies, binary codecs, RNS 1.6.2 / LXMF 1.3.2 golden vectors, Desktop encrypted loopback tests, and headless Compose UI snapshot rendering.
2. **Level 2 — Architecture & DI Tests**: domain purity, 400-line ceiling, Koin `verify()`, manifest & signing checks, and EN/FR string catalog completeness.
3. **Level 3 — Non-Destructive Instrumented Tests (`am instrument`)**: isolated temporary storage cleaned up in `@After` (never `connectedAndroidTest`).
4. **Level 4 — Release & Smoke Gate**: `aapt2` metadata + `apksigner` certificate checks, non-destructive `adb install -r`, clean `logcat`, and standalone Linux binary smoke run.

### GitHub Actions & GitHub Pages
- **[.github/workflows/ci.yml](.github/workflows/ci.yml)** (`Verify (Tests, Architecture & Kover)`): required before every **Squash & Merge** to `main`; checks version sync, site SEO validation, packaging script syntax, all unit/architecture tests, and **Kover 100%**.
- **[.github/workflows/release.yml](.github/workflows/release.yml)**: when a merged commit on `main` introduces a new untagged `versionName`, re-runs `ci.yml`, builds signed Android APK (`RELAIS_KEYSTORE_*`), Linux (`.tar.gz` + `.AppImage`), macOS (`.dmg`), and Windows (`.msi`), generates `SHA256SUMS.txt` and **English-only** release notes via `scripts/extract-release-info.py`, creates an immutable `v<version>` tag, and publishes the GitHub Release.
- **[.github/workflows/pages.yml](.github/workflows/pages.yml)** + **[scripts/build-and-verify-site.py](scripts/build-and-verify-site.py)**: builds the bilingual static site (`/` EN, `/fr/` FR), generates `sitemap.xml` / `robots.txt` / JSON-LD schemas (`SoftwareApplication`, `FAQPage`), validates technical SEO, and deploys to `https://relais.sakemaer.fr/`.
