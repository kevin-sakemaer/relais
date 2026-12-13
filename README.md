<div align="center">
  <img src="packaging/icons/relais.svg" alt="Relais Logo" width="76">
  <h1>Relais</h1>
  <p>
    <strong>Private messaging, voice calls, and location sharing — no phone number, no account, no central server.</strong>
  </p>
  <p>
    <a href="https://kevin-sakemaer.github.io/relais/">Official Website (EN)</a> ·
    <a href="https://kevin-sakemaer.github.io/relais/fr/">Site officiel (FR)</a> ·
    <a href="https://github.com/kevin-sakemaer/relais/releases/latest">Download</a> ·
    <a href="docs/screenshots/README.md">Screenshots Gallery</a>
  </p>
</div>

---

Relais lets you send end-to-end encrypted messages, photos, voice notes, and real-time voice calls across **Android, Linux, macOS, and Windows** — **with or without Internet access**.

Behind a clean, familiar everyday interface, Relais runs on the decentralized **Reticulum** network: at home over local Wi-Fi, nearby over Bluetooth, across miles with a small LoRa radio, or globally over public or self-hosted relays.

---

## Quick Preview

![Relais Desktop — 4-Pane Workspace (Dark Theme)](docs/screenshots/desktop-messaging-dark.png)

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshots/mobile-chats-dark.png" alt="Relais Mobile — Chats List" width="260"><br>
      <sub>Direct chats, groups &amp; encrypted <em>Note to Self</em></sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshots/mobile-conversation-light.png" alt="Relais Mobile — Conversation Thread" width="260"><br>
      <sub>Encrypted chat thread with read receipts</sub>
    </td>
  </tr>
</table>

👉 **[Browse the full screenshots gallery (8 views: Light & Dark themes, Calls, QR Code, Settings, Onboarding)](docs/screenshots/README.md)**

---

## What You Can Do with Relais

- **Chat privately or in groups**: text messages, quoted replies, emoji reactions, read receipts, live typing indicators, photos, videos, files, and voice notes — plus a local encrypted **Note to Self** space that never leaves your device.
- **Stay connected with or without Internet**: automatically routes across **local Wi-Fi**, nearby **Bluetooth**, long-range **LoRa radio** (USB or Bluetooth), and **Internet** community or private relays.
- **Make encrypted voice calls**: standard live calls or **Walkie-Talkie (Push-to-Talk)** mode designed for radio and low-bandwidth links.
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
| **macOS** | Disk image `.dmg` (Apple Silicon) | [Download on GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) |
| **Windows** | Installer `.msi` (64-bit) | [Download on GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) |

---

## Learn More

- **[ARCHITECTURE.md](ARCHITECTURE.md)** — Module breakdown, cryptography stack, Reticulum / LXMF / LXST protocols, and CI/CD pipelines.
- **[CONTRIBUTING.md](CONTRIBUTING.md)** — Prerequisites, building Android/Desktop, running tests, engineering rules, and Pull Request workflow.
- **[packaging/README.md](packaging/README.md)** — Detailed Desktop packaging guide (`tar.gz`, `AppImage`, `Flatpak`, `dmg`, `msi`).

---

## Licenses & Attributions

Relais builds on open-source software and protocols including **Reticulum / LXMF / LXST** (Mark Qvist), **Kotlin & Jetpack Compose / Compose Multiplatform**, **Koin**, **MapLibre Native**, **OpenStreetMap (ODbL)**, **Concentus (Opus)**, **ZXing**, and **SQLite**. Full library versions and license texts are embedded in the app under **Settings → Open-source licenses**.
