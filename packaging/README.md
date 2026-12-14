# Relais Desktop Packaging (Linux, macOS, Windows)

## Run in Development (Linux / macOS / Windows)
```bash
./gradlew :desktop:run
```

## Linux Packaging
1. **Portable `.tar.gz` (recommended on Fedora Silverblue / Immutable Linux)**:
   ```bash
   ./packaging/linux/build-tarball.sh 0.3.0
   ```
   Produces `dist/relais-0.3.0-linux-x86_64.tar.gz` with bundled JRE and `install-user.sh`.

2. **AppImage**:
   ```bash
   ./packaging/linux/build-appimage.sh 0.3.0
   ```
   Requires `appimagetool` (`APPIMAGETOOL=/path/to/appimagetool-x86_64.AppImage`).

3. **Flatpak**:
   Manifest at `packaging/linux/flatpak/fr.sakemaer.relais.yml` (`org.freedesktop.Platform//24.08`).

## macOS (`.dmg` - experimental / unsigned)
> **Status**: Built automatically in CI (`macos-latest`), **unsigned / unnotarized**, and **not yet tested on physical macOS hardware**.

Build locally on macOS:
```bash
./gradlew :desktop:packageDmg
```

Opening an unsigned `.dmg` on macOS Sequoia (15+):
1. When macOS shows *"Relais" Not Opened*, click **Done** (do not click *Move to Bin*).
2. Open **System Settings -> Privacy & Security**, scroll to the **Security** section, and click **Open Anyway**.
3. Alternatively, after copying `Relais.app` into `/Applications`, clear the browser quarantine attribute in Terminal:
   ```bash
   xattr -cr /Applications/Relais.app
   ```

## Windows (`.msi` - experimental / unsigned)
> **Status**: Built automatically in CI (`windows-latest`), **unsigned**, and **not yet tested on physical Windows hardware**.

Build locally on Windows (requires WiX):
```bash
.\gradlew.bat :desktop:packageMsi
```

Opening an unsigned `.msi` on Windows:
- If Windows Defender SmartScreen displays *"Windows protected your PC"*, click **More info** -> **Run anyway**.
