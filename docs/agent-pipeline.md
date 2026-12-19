# Multi-Agent Delivery Pipeline (Backlog -> Merge)

Relais extends automated weekday issue triage (`docs/triage-automation.md`) with a **modular, single-responsibility delivery pipeline** backed by deterministic Python 3.12 CLIs (`scripts/pipeline.py`, `scripts/pipeline_common.py`, `scripts/project-sync.py`), versioned policy (`.github/pipeline-config.json`), and a dedicated 19-label taxonomy (`.github/pipeline-labels.json`).

Every LLM role owns **strictly one step** and never writes labels, comments, or merges directly outside the validated CLI.

## End-to-End Flow

```mermaid
flowchart TD
    NEW["New Issue (unlabeled)"] --> TRIAGE["1. issue-triage"]
    TRIAGE -->|"external_command"| CLOSED["Auto-closed (not_planned)<br/>Warning (+ repeat-offender escalation)"]
    TRIAGE -->|"security / needs-info / needs-decision /<br/>needs-human / duplicate / invalid"| HOLD["Held outside pipeline"]
    TRIAGE -->|"Triaged"| BACKLOG["Project: Backlog (stage/backlog)"]

    BACKLOG -->|"If bug (after triage)"| REPRO["1b. bug-repro (no commit/push)"]
    REPRO -->|"confirmed"| BUG_OK["Backlog + bug/confirmed"]
    REPRO -->|"needs_info / unreproducible / already_fixed"| HOLD

    BACKLOG -->|"Maintainer moves card: Backlog -> Todo"| TODO_FEAT["Project: Todo (non-bug)"]
    BUG_OK -->|"Maintainer moves card: Backlog -> Todo"| TODO_BUG["Project: Todo (bug/confirmed)"]

    TODO_FEAT --> GRILL["2. grill-me (hybrid: GH comments or chat)"]
    GRILL -->|"questions"| GRILL_WAIT["stage/grill-me (max 5 rounds)"]
    GRILL_WAIT -->|"OWNER reply"| GRILL
    GRILL -->|"decisions"| AC_Q["stage/ac"]

    TODO_BUG -->|"Skips grill-me"| AC["3. acceptance-criteria"]
    AC_Q --> AC
    AC --> DEV["4. dev-implement (max 5 iterations)"]

    DEV --> CI["5. CI Gate (.github/workflows/ci-gate.yml)"]
    CI -->|"red (< 3 retries)"| REWORK["stage/dev-rework"]
    CI -->|"red (>= 3 retries)"| ESC["agent/blocked + status/needs-human"]
    CI -->|"green on HEAD SHA"| REV["stage/review"]

    REV --> TECH["6a. tech-review (read-only)"]
    REV --> ACREV["6b. ac-review (read-only)"]
    TECH -->|"changes_requested"| REWORK
    ACREV -->|"changes_requested"| REWORK
    REWORK --> DEV

    TECH -->|"approved (same HEAD SHA)"| JOIN{"Both approved?"}
    ACREV -->|"approved (same HEAD SHA)"| JOIN
    JOIN -->|"yes"| CRIT["7. pr-criticality"]

    CRIT -->|"low / medium"| READY["stage/ready-to-merge"]
    CRIT -->|"high / critical (or hard trigger)"| HUMAN["stage/human-approval<br/>(/approve short_sha)"]
    HUMAN -->|"OWNER approves HEAD SHA"| READY
    HUMAN -->|"OWNER /rework"| REWORK

    READY --> MERGE["8. pr-merge (atomic SHA-locked squash)"]
    MERGE -->|"behind main"| UPD["update-branch -> stage/ci"]
    MERGE -->|"conflict"| REWORK
    MERGE -->|"merged"| DONE["PR merged, Issue closed, Project: Done"]
```

## Roles, Labels & Least-Privilege Permissions

| Stage | Skill | Allowed Write / Action | Label Transition |
| --- | --- | --- | --- |
| Triage | `issue-triage` | `scripts/triage-issues.py` only | Triaged -> `stage/backlog` (via sync); `external_command` -> `invalid` + closed `not_planned` |
| Bug Repro | `bug-repro` | Isolated local tests (cleaned), `pipeline.py` (`bug-repro`) | Adds `bug/confirmed`, `status/needs-info`, `bug/unreproducible`, or `status/needs-human` (keeps `stage/backlog` / `stage/todo` & `status/needs-approval`) |
| Design Q&A | `grill-me` | Read-only repo, `pipeline.py` (`grill-me`), chat `ask_question` | `stage/todo` -> `stage/grill-me` -> `stage/ac` (never bugs) |
| Spec | `acceptance-criteria` | Read-only repo, `pipeline.py` (`ac`) | `stage/ac` or confirmed `bug` in `stage/todo` -> `stage/dev` |
| Implement | `dev-implement` | Edit code, local tests/Kover, push feature branch, `gh pr create`, `pipeline.py dev-handoff` | `stage/dev` / `stage/dev-rework` -> `stage/ci` |
| CI Gate | GitHub Actions | `ci-gate.yml` (checks out `main` only) | `stage/ci` -> `stage/review` or `stage/dev-rework` |
| Tech Review | `tech-review` | Read-only repo/diff, `pipeline.py` (`tech-review`) | Both approved on same `head_sha` -> `stage/criticality`; else `stage/dev-rework` |
| AC Review | `ac-review` | Read-only repo/diff, `pipeline.py` (`ac-review`) | Both approved on same `head_sha` -> `stage/criticality`; else `stage/dev-rework` |
| Risk | `pr-criticality` | Read-only repo/diff, `pipeline.py` (`criticality`) | `risk/*` + `stage/ready-to-merge` or `stage/human-approval` |
| Merge | `pr-merge` | `pipeline.py merge` only (no code edits) | Atomic squash merge with `sha == head_sha` |

## Limits & Criticality Policy (`.github/pipeline-config.json`)

- **Anti-loop caps**: `max_grill_me_rounds = 5`, `max_dev_iterations = 5`, `max_ci_retries = 3`, `max_repro_needs_info_rounds = 2`.
- **External bug reproduction**: `reproduce_external_bugs = true` (reproduced in Backlog before `Todo`, keeping `status/needs-approval` intact until maintainer promotes the card to `Todo`).
- **Auto-merge toggle**: `auto_merge_non_critical = true` (set `false` to require maintainer approval on every PR while observing).
- **Deterministic critical floor** (AI can escalate, never downgrade): `relais-core/`, `reticulum-core/`, `.github/workflows/`, `packaging/`, `SECURITY.md`, `version.properties`, root Gradle files, `**/AndroidManifest.xml`, `*DatabaseSchema*`, `*Vault*`, `*Backup*`, `*Keystore*`, `*Keyring*`, `*SharedChangelog*`, any edit/delete/rename of an existing test file, `> 500` changed lines, `> 15` files, `>= 3` Gradle modules, or linked issue labels `priority/p0-critical`, `security`, `area/crypto`, `area/protocol`.

## One-Time Setup

### 1. Sync Pipeline Labels

```bash
python3 scripts/pipeline.py sync-labels --dry-run
python3 scripts/pipeline.py sync-labels
```

### 2. Enable GitHub Project v2 Synchronization

Because the GitHub OAuth app does not hold `ProjectsV2` scope and GitHub Actions has no native `projects_v2_item` trigger for user-owned projects, `scripts/project-sync.py` runs inside `.github/workflows/project-sync.yml` every 10 minutes and on issue/PR events — keeping your PAT isolated from every LLM agent.

1. Create a fine-grained or classic GitHub PAT with **`project`** (read/write) and repository **`issues: write`**, **`pull_requests: read`**.
2. In repository **Settings -> Secrets and variables -> Actions**:
   - Add secret **`PROJECT_SYNC_TOKEN`** with the PAT.
   - Add variable **`RELAIS_PROJECT_NUMBER`** with your Project v2 number (the integer in the Project URL).
3. Verify column alias matching locally or via `workflow_dispatch`:
   ```bash
   PROJECT_SYNC_TOKEN=... RELAIS_PROJECT_NUMBER=... python3 scripts/project-sync.py inspect
   ```
   Alias lists in `.github/pipeline-config.json` match case-insensitively (`Backlog`, `Todo`/`Ready`, `In Progress`/`In progress`, `In Review`/`In review`, `Waiting Approval` falling back to `In Review`, `Done`).
4. Note: Until `PROJECT_SYNC_TOKEN` and `RELAIS_PROJECT_NUMBER` are configured, `project-sync.yml` exits cleanly with status `0` and logs a notice.

## HTML Idempotency Markers

- `<!-- relais-triage:v1 outcome=... round=... last_comment_id=... body_sha256=... -->`
- `<!-- relais-stage:v1 stage=... status=... ... -->`
- `<!-- relais-review:v1 role=<tech|ac> head_sha=<40hex> verdict=<approved|changes_requested> -->`
- `<!-- relais-criticality:v1 head_sha=<40hex> risk=<low|medium|high|critical> requires_human=<true|false> -->`

## Setting Up Independent Antigravity `/automation` Tasks

Register each role independently (each starts **Paused** until you confirm its least-privilege permissions):

1. **`bug-repro`** (every 2 hours, weekdays):
   ```text
   /automation Every 2 hours on weekdays (CRON_TZ=Europe/Paris 15 8-20/2 * * 1-5), follow `.agents/skills/bug-repro/SKILL.md` in `kevin-sakemaer/relais` using `scripts/pipeline.py` (`bug-repro`). Clean any temporary local reproduction files before finishing. Never commit, push, or close issues.
   ```
2. **`grill-me`** (hourly, weekdays):
   ```text
   /automation Every hour on weekdays (CRON_TZ=Europe/Paris 20 8-20 * * 1-5), follow `.agents/skills/grill-me/SKILL.md` in `kevin-sakemaer/relais` using `scripts/pipeline.py` (`grill-me`). Never process bug issues, edit repo files, or push.
   ```
3. **`acceptance-criteria`** (hourly, weekdays):
   ```text
   /automation Every hour on weekdays (CRON_TZ=Europe/Paris 30 8-20 * * 1-5), follow `.agents/skills/acceptance-criteria/SKILL.md` in `kevin-sakemaer/relais` using `scripts/pipeline.py` (`ac`). Never edit repo files or push.
   ```
4. **`dev-implement`** (every 2 hours, weekdays):
   ```text
   /automation Every 2 hours on weekdays (CRON_TZ=Europe/Paris 40 8-20/2 * * 1-5), follow `.agents/skills/dev-implement/SKILL.md` in `kevin-sakemaer/relais`. Handle at most one item per run (rework first, priority p0->p3), verify locally before push, open/update the PR, and call `scripts/pipeline.py dev-handoff`. Never push to main or merge PRs.
   ```
5. **`tech-review`** (every 30 minutes, weekdays):
   ```text
   /automation Every 30 minutes on weekdays (CRON_TZ=Europe/Paris 5,35 8-20 * * 1-5), follow `.agents/skills/tech-review/SKILL.md` in `kevin-sakemaer/relais` using `scripts/pipeline.py` (`tech-review`). Strictly read-only on repository files.
   ```
6. **`ac-review`** (every 30 minutes, weekdays):
   ```text
   /automation Every 30 minutes on weekdays (CRON_TZ=Europe/Paris 10,40 8-20 * * 1-5), follow `.agents/skills/ac-review/SKILL.md` in `kevin-sakemaer/relais` using `scripts/pipeline.py` (`ac-review`). Strictly read-only on repository files.
   ```
7. **`pr-criticality`** (every 30 minutes, weekdays):
   ```text
   /automation Every 30 minutes on weekdays (CRON_TZ=Europe/Paris 25,55 8-20 * * 1-5), follow `.agents/skills/pr-criticality/SKILL.md` in `kevin-sakemaer/relais` using `scripts/pipeline.py` (`criticality`). Never downgrade deterministic hard triggers.
   ```
8. **`pr-merge`** (every 30 minutes, weekdays):
   ```text
   /automation Every 30 minutes on weekdays (CRON_TZ=Europe/Paris 0,30 8-20 * * 1-5), follow `.agents/skills/pr-merge/SKILL.md` in `kevin-sakemaer/relais`. Merge exclusively via `scripts/pipeline.py merge --pr <number>`. Never edit files or bypass approval gates.
   ```

## Daily Maintainer Commands

- **Promote work**: drag a triaged card on your GitHub Project v2 board from **`Backlog`** to **`Todo`** (external issues promoted to `Todo` automatically clear `status/needs-approval` and add `agent/ready`).
- **Skip bug repro**: add label `bug/skip-repro` to move a known bug straight to `acceptance-criteria` once in `Todo`.
- **Interactive Grill Me**: invoke the `grill-me` skill directly in Antigravity chat to answer via `ask_question` instead of waiting on GitHub comments.
- **Approve a high/critical PR**: comment **`/approve <short_sha>`** matching the PR's exact `head_sha` (or submit a standard GitHub `APPROVED` review for external-author PRs). Any new commit automatically invalidates prior approvals.
- **Request rework**: comment **`/rework <reason>`** on any PR in `stage/ready-to-merge` or `stage/human-approval`.
- **Inspect queue anytime**: `python3 scripts/pipeline.py status`.
