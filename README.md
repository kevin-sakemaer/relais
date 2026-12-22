<div align="center">
  <img src="packaging/icons/relais.svg" alt="Relais Logo" width="76">
  <h1>Relais</h1>
  <p>
    <strong>Private messaging, voice &amp; video calls, and location sharing - no phone number, no account, no central server.</strong>
  </p>
  <p>
    <a href="https://relais.sakemaer.fr/">Official Website (EN)</a> ·
    <a href="https://relais.sakemaer.fr/fr/">Site officiel (FR)</a> ·
    <a href="https://github.com/kevin-sakemaer/relais/wiki">User Guide (Wiki)</a> ·
    <a href="https://github.com/kevin-sakemaer/relais/discussions">Discussions</a> ·
    <a href="https://github.com/kevin-sakemaer/relais/releases/latest">Download</a> ·
    <a href="docs/screenshots/README.md">Screenshots Gallery</a> ·
    <a href="#donate">Donate</a>
  </p>
</div>

---

Relais lets you send end-to-end encrypted messages, photos, voice notes, and real-time voice or 1-to-1 video calls across **Android and Linux** (with experimental, untested CI builds for **macOS** and **Windows**) - **with or without Internet access**.

Behind a clean, familiar everyday interface, Relais runs on the decentralized **Reticulum** network: at home over local Wi-Fi, nearby over Bluetooth, across miles with a small LoRa radio, or globally over public or self-hosted relays.

> **Non-Commercial Licensing & Upstream Attribution**
> Relais is strictly **non-commercial** software licensed under **[CC BY-NC-SA 4.0](LICENSE)** (`Copyright (c) 2026 Kevin Segaud`), with one license per Gradle module:
> - **Reticulum (`RNS 1.6.2`) & LXMF (`1.3.2`)** in `:reticulum-core`: `Copyright (c) 2016-2026 Mark Qvist` ([Reticulum License](reticulum-core/LICENSE)).
> - **LXST (`0.6.2`) telephony interoperability** in `:relais-lxst`: **`Copyright (c) Mark Qvist` (`unsigned.io`)**, upstream license **[CC BY-NC-ND 4.0](https://creativecommons.org/licenses/by-nc-nd/4.0/)** ([`github.com/markqvist/LXST`](https://github.com/markqvist/LXST)). Explicitly **excluded** from `CC BY-NC-SA 4.0` derivative or standalone redistribution grants (see [relais-lxst/LICENSE](relais-lxst/LICENSE) and [relais-lxst/NOTICE](relais-lxst/NOTICE)).
> - **1-to-1 encrypted video** in `:relais-video`: `Copyright (c) 2026 Kevin Segaud` ([CC BY-NC-SA 4.0](relais-video/LICENSE)), separate from LXST.
>
> See **[Licenses & Attributions](#licenses--attributions)** and **[NOTICE](NOTICE)** for full details.

---

## Quick Preview

![Relais Desktop - 4-Pane Workspace (Dark Theme)](docs/screenshots/desktop-messaging-dark.png)

![Relais Android Tablet - 4-Pane Split Workspace (Light Theme)](docs/screenshots/tablet-messaging-light.png)

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshots/mobile-chats-dark.png" alt="Relais Android Phone - Chats List (Dark Theme)" width="260"><br>
      <sub><strong>Android Phone (Dark)</strong> · Direct chats, groups &amp; <em>Note to Self</em></sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshots/mobile-conversation-light.png" alt="Relais Android Phone - Conversation Thread (Light Theme)" width="260"><br>
      <sub><strong>Android Phone (Light)</strong> · Encrypted chat thread with read receipts</sub>
    </td>
  </tr>
</table>

👉 **[Browse the full screenshots gallery (11 views: Desktop, Android Tablet & Phone, Light & Dark)](docs/screenshots/README.md)** · **[Read the illustrated User Guide on GitHub Wiki](https://github.com/kevin-sakemaer/relais/wiki)**

---

## What You Can Do with Relais

- **Chat privately or in groups**: text messages, quoted replies, emoji reactions, read receipts, live typing indicators, photos, videos, files, and voice notes, plus a local encrypted **Note to Self** space that never leaves your device.
- **Stay connected with or without Internet**: automatically routes across **local Wi-Fi**, nearby **Bluetooth**, **Internet** community or private relays, and experimental **LoRa radio** (USB-OTG or Bluetooth SPP, untested on physical LoRa hardware).
- **Make encrypted voice and video calls**: standard live audio calls, optional **1-to-1 encrypted video calls** (Android H.264 / Desktop VP8 via `libvpx`, adaptive up to 720p with strict audio priority, automatic LoRa/BLE guard, and self-healing recovery), or **Walkie-Talkie (Push-to-Talk)** mode designed for radio and low-bandwidth links.
- **Share your location on a map**: send a one-time map pin or enable temporary/continuous live sharing with battery telemetry on the built-in map.
- **Closed privacy by default**: no sign-up, no phone number, no central directory; unknown senders and callers are blocked unless you choose otherwise.
- **Take your identity anywhere**: add contacts by **QR Code** and export a passphrase-protected encrypted backup (`.relaisbackup`) to restore on any phone or computer.
- **Interoperable**: talk directly with Sideband, Columba, MeshChat, and NomadNet nodes on the Reticulum network.

---

## Download Relais

Ready-to-run installers are published on **[GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest)** alongside `SHA256SUMS.txt` checksums:

| Platform | Package Format | Link |
| --- | --- | --- |
| **Android** | Signed APK (`Android 8.0+`, phones & tablets) | [Download on GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) |
| **Linux** | Portable `AppImage`, `.tar.gz` archive, Flatpak manifest | [Download](https://github.com/kevin-sakemaer/relais/releases/latest) · [Linux Guide](packaging/README.md) |
| **macOS** | Disk image `.dmg` (Apple Silicon, experimental / unsigned / untested on Mac hardware) | [Download on GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) · [Gatekeeper Note](packaging/README.md#macos-dmg---experimental--unsigned) |
| **Windows** | Installer `.msi` (64-bit, experimental / unsigned / untested on Windows hardware) | [Download on GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) · [SmartScreen Note](packaging/README.md#windows-msi---experimental--unsigned) |

> **Unsigned macOS & Windows CI builds:**
> - **macOS (Sequoia / Gatekeeper)**: macOS `.dmg` releases are not Apple-signed or notarized, so macOS will show *"Relais" Not Opened*. Click **Done**, open **System Settings -> Privacy & Security**, scroll down and click **Open Anyway**; or after dragging `Relais.app` to `/Applications`, run `xattr -cr /Applications/Relais.app` in Terminal.
> - **Windows (SmartScreen)**: Windows `.msi` releases are unsigned; if Windows Defender SmartScreen prompts, click **More info -> Run anyway**.

---

## Learn More

- **[User Guide (GitHub Wiki)](https://github.com/kevin-sakemaer/relais/wiki)**: Complete illustrated documentation of every UI screen and mesh feature across Android Phone, Android Tablet, and Desktop.
- **[GitHub Discussions](https://github.com/kevin-sakemaer/relais/discussions)**: Community Q&A, early feature ideas, Show and Tell setups, and release announcements. Participation is governed by our **[Code of Conduct](CODE_OF_CONDUCT.md)**.
- **[ARCHITECTURE.md](ARCHITECTURE.md)**: Module breakdown, cryptography stack, Reticulum `1.6.2` / LXMF `1.3.2` / LXST `0.6.2` protocols, and CI/CD pipelines.
- **[CONTRIBUTING.md](CONTRIBUTING.md)**: Prerequisites, building Android/Desktop, running tests, engineering rules, and Pull Request workflow.
- **[packaging/README.md](packaging/README.md)**: Detailed Desktop packaging guide (`tar.gz`, `AppImage`, `Flatpak`, `dmg`, `msi`).

---

## Donate

Relais is free, strictly non-commercial software (CC BY-NC-SA 4.0) with no ads, no paid tiers, no tracking, and no central servers. Optional voluntary donations help cover hardware and development costs:

- **Bitcoin (BTC)**:
  ```text
  bc1qum6e5scjygy0uv9q4j4jtz6dhz266kfmrfgps4
  ```
- **Ethereum (ETH)**:
  ```text
  0x50154607AdB2BDF2fEfb26B716BC569C686387BB
  ```

---

## Project Status & Security

- **Pre-1.0 development (`v0.x.x`)**: Relais is under active development. Wire protocol alignment or local database migrations may require updating paired devices (for example, `v0.4.0` moves Relais LXMF extension fields to `0x5201..0x5206` to match LXMF `1.3.2`).
- **No independent third-party security audit yet**: Cryptography, key management, and transport implementations have automated 100% unit test coverage gates on core domain/crypto boundaries and live interop verification against upstream `rns==1.6.2`, `lxmf==1.3.2`, and `lxst==0.6.2`, but have **not** undergone a formal external cryptographic audit.
- **Experimental LoRa RNode support**: The Android USB-OTG and Bluetooth RNode KISS drivers follow the RNode serial framing specification, but are **experimental and untested on physical LoRa hardware**.
- **Experimental macOS & Windows desktop builds**: macOS (`.dmg`) and Windows (`.msi`) packages are compiled automatically in GitHub Actions, are **unsigned and unnotarized**, and have **not yet been tested by the maintainer on physical macOS or Windows hardware**.

## Development & Provenance

- **Author & maintainer**: Developed by **Kevin Segaud**, with AI-assisted coding workflows documented in [AGENTS.md](AGENTS.md).
- **Protocol conformance**: `:reticulum-core` implements **RNS `1.6.2`** and **LXMF `1.3.2`**, and `:relais-lxst` isolates Relais's app-specific, strictly non-commercial Kotlin **`lxst.telephony` (`LXST 0.6.2`)** interoperability layer (separate from `:relais-video`'s 1-to-1 encrypted video layer). Implementations target the authoritative **PyPI / `rngit`** releases and are verified offline via PyPI-generated golden vectors and live over TCP against unmodified upstream Python packages (`rns==1.6.2`, `lxmf==1.3.2`, `lxst==0.6.2`).
- **Real-device testing**: Daily hardware interoperability testing is performed on **Android** and **Linux** (primarily against **Sideband** and `rnsd` over Wi-Fi LAN, BLE, and TCP/IFAC), excluding physical LoRa hardware, macOS, and Windows.

## Licenses & Attributions

Relais uses **one license per Gradle module** and is strictly **non-commercial**. Full notices are in **[LICENSE](LICENSE)** and **[NOTICE](NOTICE)**:
- **Relais core, shared domain, Android & Desktop (`:relais-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, `:desktop`)**: `Copyright (c) 2026 Kevin Segaud`, licensed under **[CC BY-NC-SA 4.0](LICENSE)** (`https://creativecommons.org/licenses/by-nc-sa/4.0/`).
- **Relais 1-to-1 encrypted video layer (`:relais-video`)**: `Copyright (c) 2026 Kevin Segaud`, licensed under **[CC BY-NC-SA 4.0](relais-video/LICENSE)** (separate from LXST).
- **Reticulum Network Stack (`RNS 1.6.2`) & LXMF (`1.3.2`) (`:reticulum-core`)**: **Mark Qvist** (`unsigned.io`, `Copyright (c) 2016-2026 Mark Qvist`), verbatim **[Reticulum License](reticulum-core/LICENSE)** (including non-harm and non-AI/ML training dataset clauses).
- **LXST (`0.6.2`) telephony interoperability (`:relais-lxst`)**: **Mark Qvist** (`unsigned.io`, **`Copyright (c) Mark Qvist`**, [`https://github.com/markqvist/LXST`](https://github.com/markqvist/LXST)). Upstream LXST is licensed under **[CC BY-NC-ND 4.0](https://creativecommons.org/licenses/by-nc-nd/4.0/)** (`Attribution-NonCommercial-NoDerivatives 4.0 International`). The official Python LXST package is **not** bundled in Relais. `:relais-lxst` is strictly non-commercial, app-specific, and explicitly **excluded** from the `CC BY-NC-SA 4.0` derivative and standalone redistribution grants of the root license; see **[relais-lxst/LICENSE](relais-lxst/LICENSE)** and **[relais-lxst/NOTICE](relais-lxst/NOTICE)**.
- **Third-party libraries**: **Kotlin & Jetpack Compose / Compose Multiplatform**, **Koin**, **MapLibre Native**, **OpenStreetMap (ODbL)**, **Concentus (Opus)**, **libvpx (BSD-3-Clause)**, **openpnp-capture-java (MIT)**, **ZXing**, and **SQLite**. Full library versions and license texts are embedded in the app under **Settings -> Licenses & attributions**.
