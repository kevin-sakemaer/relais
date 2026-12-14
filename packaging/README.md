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

## macOS (`.dmg` - build on macOS)
```bash
./gradlew :desktop:packageDmg
```

## Windows (`.msi` - build on Windows with WiX)
```bash
.\gradlew.bat :desktop:packageMsi
```
