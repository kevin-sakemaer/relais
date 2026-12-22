## Summary

- Describe what changed, why, and the scope of this PR.

## Verification Evidence

Paste concrete results observed locally **after the final edit** (never write generic claims like "tested locally"):

- **Full local CI & checks executed**:
  - `python3 scripts/extract-release-info.py --check` ->
  - `python3 scripts/build-and-verify-site.py --verify` ->
  - `bash -n packaging/linux/build-tarball.sh packaging/linux/build-appimage.sh` ->
  - `./gradlew :relais-core:test :relais-core:koverVerify :reticulum-core:test :relais-lxst:test :relais-video:test :relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify :android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify :app:testDebugUnitTest :app:koverVerify :desktop:test --console=plain` ->
- **Bugfix / Concurrency proof** *(if applicable)*:
  - Anti-regression test(s) added:
  - Stress run (`--rerun-tasks`) result:
- **UI / Web / Release proof** *(if applicable)*:
  - Anonymized screenshots (light/dark, mobile/desktop), SEO/layout audit output, or APK smoke verification (`aapt2`, `apksigner`, live launch):

## Existing Tests (Iron Rule)

- [ ] No existing test was modified or weakened.
- *(If any existing test was modified, explain explicitly why: intentional contract change vs proven test bug.)*

## Checklist

- [ ] Complete local CI verification passed **before** pushing.
- [ ] All main `.kt` files stay `<= 400` lines and `domain/` stays pure Kotlin (all four `:koverVerify` at 100%).
- [ ] All modified/added `*.md` files, PR descriptions, and GitHub Release notes (`scripts/extract-release-info.py`) are written in English only.
- [ ] All code, logs, outputs, and screenshots are scrubbed of secrets, personal hashes, real IPs, GPS coordinates, and local filesystem paths.
