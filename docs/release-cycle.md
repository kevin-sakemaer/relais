# Weekly Automated & Manual Release Cycle

Relais uses a **100% trunk-based pre-release cycle** (`0.x.y`) that decouples day-to-day pull requests from version numbers, changelogs, and release metadata:

- **Regular PRs (features, fixes, refactors, docs)** MUST NOT touch `version.properties`, `SharedChangelog*.kt`, or `packaging/linux/fr.sakemaer.relais.metainfo.xml`. This eliminates merge conflicts between parallel PRs, keeps `site/` pointing to the latest published release, and prevents small user-facing PRs from triggering release-file criticality gates.
- **Weekly automated pre-release (`0.x.0`)**: every **Sunday at 18:00 `Europe/Paris`** (`CRON_TZ=Europe/Paris 0 18 * * 0`), an Antigravity `/automation` task runs `.agents/skills/release/SKILL.md` in `--bump minor` mode (`0.5.2 -> 0.6.0`, `0.6.1 -> 0.7.0`, `versionCode + 1`).
- **Manual mid-week fix release (`0.x.y`)**: whenever a fix needs to ship before Sunday, the maintainer invokes the same `release` skill in chat with `--bump patch` (`0.5.2 -> 0.5.3`, `0.6.0 -> 0.6.1`, `versionCode + 1`) from up-to-date `main`. Manual mode previews the target version, commits, and bilingual changelog and asks for confirmation before pushing and merging.

## Release Workflow Diagram

```mermaid
flowchart TD
    PR["Regular PRs during the week<br/>(never touch version.properties, SharedChangelog*.kt, or metainfo.xml)"] --> MAIN["main (always releasable,<br/>version.properties = latest published release)"]

    MAIN -->|"Sunday 18:00 Europe/Paris<br/>(Antigravity /automation)"| COLL_M["scripts/release.py collect --bump minor"]
    MAIN -->|"Manual mid-week chat request"| COLL_P["scripts/release.py collect --bump patch"]

    COLL_M -->|"skip_no_app_changes /<br/>already_open_pr / tag_exists"| SKIP["Exit cleanly (no PR, no tag)"]
    COLL_M -->|"status = ready"| DRAFT_M["release skill drafts EN/FR<br/>grouped changelog"]
    COLL_P -->|"status = ready"| DRAFT_P["release skill drafts EN/FR<br/>+ maintainer confirmation"]

    DRAFT_M --> PREP["scripts/release.py validate + prepare<br/>(version.properties, SharedChangelog.kt + rollover <=390L, metainfo.xml)"]
    DRAFT_P -->|"Confirmed"| PREP

    PREP --> VER["Full local verification<br/>(release info, site SEO, Python tests, shell checks, Gradle + 4x Kover)"]
    VER --> RELPR["PR release/v0.x.y -> main<br/>SHA-locked squash auto-merge"]
    RELPR -->|"CI green"| GHA[".github/workflows/release.yml<br/>Full CI -> Android/Linux/macOS/Windows -> Tag v0.x.y -> GitHub Release -> Pages"]
```

## Deterministic CLI (`scripts/release.py`)

`scripts/release.py` uses Python 3.12 stdlib only and follows the same `collect -> validate -> prepare` contract as the triage and pipeline CLIs:

1. **`collect --bump <minor|patch>`**:
   - Reads `version.properties`, finds the highest `v*` semver tag, computes the next version and `versionCode + 1`, and checks idempotency (`tag_exists` and `already_open_pr` for open `release/v*` branches).
   - Filters commits in `<latest_tag>..HEAD` through `is_release_worthy_path()`:
     - **Included**: `app/src/main/`, `desktop/src/main/`, `relais-shared/src/{commonMain,androidMain,desktopMain}/`, `relais-core/src/main/`, `reticulum-core/src/main/`, `relais-lxst/src/main/`, `relais-video/src/main/`, `android-reticulum-runtime/src/main/`, `native/`, `packaging/` (excluding `metainfo.xml`), `gradle/`, root Gradle files, and module `build.gradle.kts` files.
     - **Excluded**: `docs/`, `site/`, `.agents/`, `.github/`, `scripts/`, `architecture/`, `*/src/*Test/`, root metadata files (`*.md`, `LICENSE`, `NOTICE`), `version.properties`, and `packaging/linux/fr.sakemaer.relais.metainfo.xml`.
   - Returns `skip_no_app_changes` when no commit modifies an included path.
2. **`validate --inbox <path> --plan <path>`**:
   - Enforces exact `head_sha`, `target_version`, `target_version_code`, and `release_date` parity with the inbox.
   - Verifies bilingual EN/FR titles, headings, and items across valid `SharedChangelogCategory` entries without duplicates.
   - Scans human-authored text fields to reject local filesystem paths, private keys, long hex hashes, and private RFC1918 IP addresses.
3. **`prepare --inbox <path> --plan <path> [--dry-run]`**:
   - Re-validates the plan before writing anything.
   - Atomically updates `version.properties`, prepends the entry to `SharedChangelog.kt`, and inserts `<release version="..." date="..."/>` into `packaging/linux/fr.sakemaer.relais.metainfo.xml`.
   - Automatically rolls older entries out of `SharedChangelog.kt` whenever inserting would exceed **390 lines** (preserving a buffer under the 400-line Kotlin ceiling), creating chained archive files (`SharedChangelogArchive001.kt`, `002`, ...) whenever the head archive file would also exceed 390 lines. `scripts/extract-release-info.py` discovers all `SharedChangelogArchive*.kt` files dynamically.

## Post-Merge Publishing

Once the release PR merges into `main`:

- `.github/workflows/release.yml` re-runs `.github/workflows/ci.yml` (`full_suite: true`), builds the signed Android APK, Linux (`.tar.gz` & `.AppImage`), macOS (`.dmg`), and Windows (`.msi`), computes `SHA256SUMS.txt`, extracts **English-only** release notes via `scripts/extract-release-info.py`, creates the immutable `v<version>` tag, publishes the GitHub Release (announcing in Discussions), and triggers `.github/workflows/pages.yml` to refresh `https://relais.sakemaer.fr/`.

## Setting Up the Weekly Antigravity `/automation`

Register the scheduled background automation inside Antigravity (it starts **Paused** until you review permissions and enable it in the **Automations** dashboard):

```text
/automation Every Sunday at 6:00 PM Europe/Paris (CRON_TZ=Europe/Paris 0 18 * * 0), load and follow the repository skill `.agents/skills/release/SKILL.md` in `kevin-sakemaer/relais` in weekly automated mode (`--bump minor`). Sync `main` (`git fetch origin --tags && git checkout main && git pull --ff-only origin main`) and run `python3 scripts/release.py collect --bump minor --out /tmp/relais-release-inbox.json`. If `status` is not `ready`, stop cleanly and report the status. Otherwise draft a bilingual EN/FR grouped changelog plan strictly from `app_impacting_commits` into `/tmp/relais-release-plan.json`, create branch `release/v<target_version>`, validate and apply with `scripts/release.py validate` and `prepare`, run the full local verification suite (`extract-release-info.py --check`, `build-and-verify-site.py --verify`, Python unit tests and `py_compile`, `bash -n`, and full multi-module Gradle tests + all four `:koverVerify` gates), commit and push the release branch, open a PR targeting `main` using `.github/pull_request_template.md` with real observed verification outputs (no `stage/*` labels), and enable SHA-locked squash auto-merge (`gh pr merge <PR> --squash --auto --delete-branch --match-head-commit "$HEAD_SHA"` with direct SHA-locked squash fallback if already green). Remove temporary files in `/tmp/` when done. Never push directly to `main`, never force-push, and never edit existing test files.
```

### Recommended Least-Privilege `agent_permissions`

- Repository read/write access on `kevin-sakemaer/relais` (scoped to `release/v*` branches and PR creation/merge; `main` remains protected by GitHub Ruleset)
- `python3 scripts/release.py` (`collect`, `validate`, `prepare`)
- `python3 scripts/extract-release-info.py --check` and `python3 scripts/build-and-verify-site.py --verify`
- `python3 -m unittest discover -s scripts/tests -v` and `python3 -m py_compile ...`
- `bash -n packaging/linux/build-tarball.sh packaging/linux/build-appimage.sh scripts/watch-pr-checks.sh scripts/build-release-apk.sh`
- `./gradlew` verification tasks (`test`, `desktopTest`, `testDebugUnitTest`, `koverVerify`)
- `git` (`fetch`, `checkout`, `pull --ff-only`, `add`, `commit`, `push origin release/v*`)
- `gh pr create`, `gh pr list`, and `gh pr merge` (with `--match-head-commit`)

Note: because this automation runs inside Antigravity on your workstation, the machine must be powered on at Sunday 18:00 `Europe/Paris` (no extra GitHub secrets or PATs are required). If a scheduled run is missed, you can trigger the `release` skill manually in chat anytime.
