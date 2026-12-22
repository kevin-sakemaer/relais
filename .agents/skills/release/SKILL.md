---
name: release
description: Cut trunk-based weekly automated pre-releases (0.x.0 minor every Sunday 18:00 Europe/Paris) and manual mid-week fix releases (0.x.y patch with preview confirmation) on kevin-sakemaer/relais using scripts/release.py.
---

# Relais Release Playbook

Cut releases strictly from up-to-date `main` using the deterministic Python 3.12 CLI `scripts/release.py` (`collect` -> `validate` -> `prepare`). All repository Markdown, commit messages, PR descriptions, and GitHub Release notes MUST be written in **English only** (only the `fr` fields inside `SharedChangelog.kt` are French).

## Hard Safety & Governance Rules

- **Single release write path**: Update `version.properties`, `SharedChangelog*.kt`, and `packaging/linux/fr.sakemaer.relais.metainfo.xml` exclusively via `python3 scripts/release.py validate` and `python3 scripts/release.py prepare`.
- **Branch protection**: Never push directly to `main` and never force-push. Always open a PR from `release/v<target_version>` into `main` without adding `stage/*` dev-pipeline labels.
- **No fabricated entries**: Summarize only real user-facing changes present in `app_impacting_commits`. Never list repository-only edits (`docs/`, `site/`, `.github/`, `.agents/`, `scripts/`, tests).
- **No empty releases**: When `collect` reports `skip_no_app_changes`, `already_open_pr`, or `tag_exists`, stop cleanly without creating a branch, PR, or tag.
- **No secrets or personal data**: Never include local filesystem paths, personal Reticulum hashes, real IPs, GPS coordinates, or secrets in changelog entries, commits, or PR descriptions.
- **Existing tests**: Do NOT edit existing tests during a release bump (version assertions are dynamic).

## Mode 1: Weekly Automated Pre-Release (`--bump minor` -> `0.x.0`)

Scheduled every **Sunday at 18:00 `Europe/Paris`** (`CRON_TZ=Europe/Paris 0 18 * * 0`). Runs end-to-end without pausing for confirmation.

### 1. Sync `main` and Collect Release Inbox

```bash
python3 scripts/pipeline.py sync-main --tags
python3 scripts/release.py collect --bump minor --out /tmp/relais-release-inbox.json
```

Inspect `/tmp/relais-release-inbox.json`. If `status != "ready"`, report the status (`skip_no_app_changes`, `already_open_pr`, or `tag_exists`) and stop cleanly.

### 2. Draft Bilingual Grouped Changelog Plan

Read `app_impacting_commits` (and linked PR titles/summaries when helpful). Write `/tmp/relais-release-plan.json` copying `head_sha`, `target_version`, `target_version_code`, and `release_date` verbatim from `/tmp/relais-release-inbox.json`:

```json
{
  "schema_version": 1,
  "outcome": "release",
  "head_sha": "<exact 40-char head_sha from inbox>",
  "target_version": "0.6.0",
  "target_version_code": 74,
  "release_date": "2026-12-20",
  "title": {
    "en": "Concise English Release Title",
    "fr": "Titre de version concis en français"
  },
  "sections": [
    {
      "category": "CONVERSATIONS",
      "heading": {
        "en": "Conversations",
        "fr": "Conversations"
      },
      "items": [
        {
          "en": "User-facing English summary of the change.",
          "fr": "Résumé orienté utilisateur en français du changement."
        }
      ]
    }
  ]
}
```

Use only valid `category` values from `valid_categories` (`CALLS`, `CONVERSATIONS`, `CONTACTS`, `NETWORK`, `SETTINGS`, `GENERAL`) without duplicate categories.

### 3. Branch, Validate, and Prepare Files

```bash
git checkout -b release/v<target_version>
python3 scripts/release.py validate --inbox /tmp/relais-release-inbox.json --plan /tmp/relais-release-plan.json
python3 scripts/release.py prepare --inbox /tmp/relais-release-inbox.json --plan /tmp/relais-release-plan.json
```

`prepare` atomically updates `version.properties`, prepends the entry to `SharedChangelog.kt` (automatically rolling older entries into numbered `SharedChangelogArchiveNNN.kt` files to stay `<= 390` lines), and inserts `<release .../>` into `packaging/linux/fr.sakemaer.relais.metainfo.xml`.

### 4. Verify Everything Locally BEFORE Pushing

```bash
python3 scripts/extract-release-info.py --check
python3 scripts/build-and-verify-site.py --verify
python3 -m unittest discover -s scripts/tests -v
python3 -m py_compile \
  scripts/extract-release-info.py \
  scripts/release.py \
  scripts/build-and-verify-site.py \
  scripts/select-ci-checks.py \
  scripts/triage-issues.py \
  scripts/open-issue.py \
  scripts/pipeline_common.py \
  scripts/pipeline.py \
  scripts/issue-status-sync.py \
  scripts/interop/run-live-python-interop.py
bash -n packaging/linux/build-tarball.sh packaging/linux/build-appimage.sh scripts/watch-pr-checks.sh scripts/build-release-apk.sh
env -u DISPLAY -u WAYLAND_DISPLAY ./gradlew \
  :relais-core:test :relais-core:koverVerify \
  :reticulum-core:test \
  :relais-lxst:test \
  :relais-video:test \
  :relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify \
  :android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify \
  :app:testDebugUnitTest :app:koverVerify \
  :desktop:test \
  --no-daemon --console=plain
```

### 5. Commit, Push, Open PR, and Enable SHA-Locked Squash Auto-Merge

1. Commit staged release files only:
   ```bash
   git add version.properties packaging/linux/fr.sakemaer.relais.metainfo.xml relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedChangelog*.kt
   git commit -m "chore(release): prepare Relais v<target_version>"
   HEAD_SHA="$(git rev-parse HEAD)"
   git push -u origin "release/v<target_version>"
   ```
2. Open a PR targeting `main` using `.github/pull_request_template.md`, filled with the real observed local verification outputs (scrubbed of secrets/paths) and noting that no existing tests were modified. Do NOT add `stage/*` labels.
3. Enable SHA-locked squash auto-merge (falling back to immediate SHA-locked squash merge if required checks are already satisfied):
   ```bash
   gh pr merge <PR_NUMBER> --squash --auto --delete-branch --match-head-commit "$HEAD_SHA" \
     || gh pr merge <PR_NUMBER> --squash --delete-branch --match-head-commit "$HEAD_SHA"
   ```
4. Once merged into `main`, `.github/workflows/release.yml` automatically runs full CI, builds signed Android APK + Linux (`.tar.gz` & `.AppImage`) + macOS (`.dmg`) + Windows (`.msi`) + `SHA256SUMS.txt`, creates the immutable `v<target_version>` tag, publishes the English-only GitHub Release, and refreshes GitHub Pages.

### 6. Clean Up Temporary Files

Remove `/tmp/relais-release-inbox.json` and `/tmp/relais-release-plan.json` after finishing.

## Mode 2: Manual Mid-Week Fix Release (`--bump patch` -> `0.x.y`)

Used when shipping an urgent fix directly from `main` between scheduled Sunday releases.

1. Run **Step 1** (`python3 scripts/pipeline.py sync-main --tags` then `scripts/release.py collect --bump patch --out /tmp/relais-release-inbox.json`) instead of `--bump minor`.
2. Run **Step 2** to draft `/tmp/relais-release-plan.json`.
3. **Pause for confirmation**: show the maintainer a concise preview containing:
   - Target `versionName` (`0.x.y`) and `versionCode`
   - Release date and base tag
   - Included `app_impacting_commits` (and skipped repo-only commit count)
   - Proposed bilingual EN/FR title and grouped changelog sections
4. Only after explicit maintainer confirmation, run **Steps 3–6** above (branch `release/v<target_version>`, validate, prepare, full local verification, commit, push, PR, SHA-locked squash merge).
