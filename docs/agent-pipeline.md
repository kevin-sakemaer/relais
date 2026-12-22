# Multi-Agent Delivery Pipeline (Backlog -> Merge)

Relais extends automated weekday issue triage (`docs/triage-automation.md`) with a **modular, single-responsibility delivery pipeline** backed by deterministic Python 3.12 CLIs (`scripts/pipeline.py`, `scripts/pipeline_common.py`, `scripts/issue-status-sync.py`), versioned policy (`.github/pipeline-config.json`), and a dedicated 18-label taxonomy (`.github/pipeline-labels.json`).

**Zero extra tokens, zero secrets, and no GitHub Project v2 required:** the pipeline integrates directly with **GitHub native Issue Statuses** (`Draft`, `Backlog`, `Todo`, `In progress`, `In review`, `Done`, `Not planned`, `Duplicate`) using the built-in `GITHUB_TOKEN`.

Every LLM role owns **strictly one step** and never writes labels, comments, or merges directly outside the validated CLI.

## End-to-End Flow

```mermaid
flowchart TD
    DRAFT["New Issue (Draft)"] -.->|"Moved to Backlog"| NEW
    NEW["New Issue (Backlog, unlabeled)"] --> TRIAGE["1. issue-triage"]
    TRIAGE -->|"external_command"| CLOSED["Auto-closed (Not planned)<br/>Warning (+ repeat-offender escalation)"]
    TRIAGE -->|"security / needs-info / needs-decision /<br/>needs-human / duplicate / invalid"| HOLD["Held outside pipeline"]
    TRIAGE -->|"Triaged bug"| REPRO["1b. bug-repro in Backlog<br/>(no commit/push; external allowed)"]
    TRIAGE -->|"Triaged non-bug actionable<br/>(approved)"| GRILL["2. grill-me in Backlog<br/>(hybrid: GH comments or chat)"]

    REPRO -->|"confirmed"| BUG_OK["Backlog + bug/confirmed<br/>(waits for approval if external)"]
    REPRO -->|"needs_info / unreproducible / already_fixed"| HOLD

    GRILL -->|"questions (max 5 rounds)"| GRILL_WAIT["Backlog + stage/grill-me"]
    GRILL_WAIT -->|"OWNER reply"| GRILL
    GRILL -->|"decisions / unambiguous"| AC_Q["Backlog + stage/ac"]

    BUG_OK -->|"Approved (skips grill-me)"| AC["3. acceptance-criteria in Backlog"]
    AC_Q --> AC
    AC --> AC_READY["Backlog + ac/ready"]

    AC_READY -->|"Maintainer sets status: Todo"| TODO_GATE["Todo + stage/dev<br/>(native status stays Todo)"]
    HOLD -.->|"Premature Todo (no ac/ready)"| REVERT["Reverted to Backlog<br/>(explains missing ac/ready)"]
    EXT_WAIT["Backlog + status/needs-approval<br/>(no ac/ready)"] -.->|"Maintainer sets status: Todo"| EXT_APP["Approved (+agent/ready, -status/needs-approval)<br/>returned to Backlog for AC prep"]

    TODO_GATE -->|"dev-implement claims<br/>(+agent/in-progress)"| DEV["4. dev-implement (In progress, max 5 iterations)"]

    DEV --> CI["5. CI Gate (.github/workflows/ci-gate.yml)"]
    CI -->|"red (< 3 retries)"| REWORK["stage/dev-rework (In progress)"]
    CI -->|"red (>= 3 retries)"| ESC["agent/blocked + status/needs-human"]
    CI -->|"green on HEAD SHA"| REV["stage/review (In review)"]

    REV --> TECH["6a. tech-review (read-only)"]
    REV --> ACREV["6b. ac-review (read-only)"]
    TECH -->|"changes_requested"| REWORK
    ACREV -->|"changes_requested"| REWORK
    REWORK --> DEV

    TECH -->|"approved (same HEAD SHA)"| JOIN{"Both approved?"}
    ACREV -->|"approved (same HEAD SHA)"| JOIN
    JOIN -->|"yes"| CRIT["7. pr-criticality (In review)"]

    CRIT -->|"low / medium"| READY["stage/ready-to-merge (In review)"]
    CRIT -->|"high / critical (or hard trigger)"| HUMAN["stage/human-approval (In review)<br/>(/approve short_sha)"]
    HUMAN -->|"OWNER approves HEAD SHA"| READY
    HUMAN -->|"OWNER /rework"| REWORK

    READY --> MERGE["8. pr-merge (atomic SHA-locked squash)"]
    MERGE -->|"behind main"| UPD["update-branch -> stage/ci"]
    MERGE -->|"conflict"| REWORK
    MERGE -->|"merged"| DONE["PR merged, Issue closed (Done)"]
```

## Native GitHub Issue Status Mapping

The redundant `stage/backlog` and `stage/todo` labels are replaced by GitHub's native `Backlog` and `Todo` statuses plus `ac/ready`.

| Native Status (ID) | Pipeline Meaning | Sync Direction |
| --- | --- | --- |
| `Draft` (`0`) | Work-in-progress draft — ignored by `issue-triage` and `issue-status-sync` | Untouched |
| `Backlog` (`2`) | Triaged issues and all pre-implementation prep (`bug-repro`, `grill-me` / `stage/grill-me`, `acceptance-criteria` / `stage/ac`, and `ac/ready`). Dragging unclaimed `stage/dev` back to `Backlog` clears `stage/dev`. | Authoritative |
| `Todo` (`3`) | Strict gate: `ac/ready` issues gain `stage/dev` (status stays `Todo` until claimed). Unapproved `status/needs-approval` issues without `ac/ready` are approved (`-status/needs-approval`, `+agent/ready`) and returned to `Backlog` for AC prep (or promoted to `stage/dev` if already `ac/ready`). Any other issue without `ac/ready` is reverted to `Backlog` with an explanatory comment. | Authoritative (enforced gate) |
| `In progress` (`4`) | Claimed implementation (`stage/dev` + `agent/in-progress`) or `stage/dev-rework` | Reflective (pipeline -> status) |
| `In review` (`8`) | Active `stage/ci`, `stage/review`, `stage/criticality`, `stage/human-approval`, or `stage/ready-to-merge` | Reflective (pipeline -> status) |
| `Done` (`5`), `Not planned` (`6`), `Duplicate` (`7`) | Closed issue states managed natively by GitHub | Managed by GitHub |

## Roles, Labels & Least-Privilege Permissions

| Stage | Skill | Allowed Write / Action | Label Transition |
| --- | --- | --- | --- |
| Triage | `issue-triage` | `scripts/triage-issues.py` only | Triaged issues stay in `Backlog` (`Draft` skipped; `external_command` -> `invalid` + closed `not_planned`) |
| Bug Repro | `bug-repro` | Isolated local tests (cleaned), `pipeline.py` (`bug-repro`) | Backlog only: adds `bug/confirmed`, `status/needs-info`, `bug/unreproducible`, or `status/needs-human` (always preserves `status/needs-approval`) |
| Design Q&A | `grill-me` | Read-only repo, `pipeline.py` (`grill-me`), chat `ask_question` | Backlog non-bug actionable issues (approved): `stage/grill-me` -> `stage/ac` (never bugs) |
| Spec | `acceptance-criteria` | Read-only repo, `pipeline.py` (`ac`) | Backlog `stage/ac` or confirmed/skipped `bug` (approved) -> removes `stage/ac`, adds `ac/ready` |
| Implement | `dev-implement` | Edit code, local tests/Kover, push feature branch, `gh pr create`, `pipeline.py dev-handoff` | Claims `stage/dev` (+ `agent/in-progress` -> `In progress`) or `stage/dev-rework` -> `stage/ci` |
| CI Gate | GitHub Actions | `ci-gate.yml` (checks out `main` only) | `stage/ci` -> `stage/review` or `stage/dev-rework` |
| Status Sync | GitHub Actions | `issue-status-sync.yml` (`issues.status_changed`, built-in `GITHUB_TOKEN`) | Enforces `Todo` gate (`ac/ready` -> `stage/dev`), approves external issues, strips legacy `stage/backlog` / `stage/todo`, and reflects `In progress` / `In review` |
| Tech Review | `tech-review` | Read-only repo/diff, `pipeline.py` (`tech-review`) | Both approved on same `head_sha` -> `stage/criticality`; else `stage/dev-rework` |
| AC Review | `ac-review` | Read-only repo/diff, `pipeline.py` (`ac-review`) | Both approved on same `head_sha` -> `stage/criticality`; else `stage/dev-rework` |
| Risk | `pr-criticality` | Read-only repo/diff, `pipeline.py` (`criticality`) | `risk/*` + `stage/ready-to-merge` or `stage/human-approval` |
| Merge | `pr-merge` | `pipeline.py merge` only (no code edits) | Atomic squash merge with `sha == head_sha` |

## Limits & Criticality Policy (`.github/pipeline-config.json`)

- **Anti-loop caps**: `max_grill_me_rounds = 5`, `max_dev_iterations = 5`, `max_ci_retries = 3`, `max_repro_needs_info_rounds = 2`.
- **External bug reproduction**: `reproduce_external_bugs = true` (reproduced in Backlog before `Todo`, keeping `status/needs-approval` intact until maintainer sets status to `Todo`).
- **Auto-merge toggle**: `auto_merge_non_critical = true` (set `false` to require maintainer approval on every PR while observing).
- **Deterministic critical floor** (AI can escalate, never downgrade): `relais-core/`, `reticulum-core/`, `relais-lxst/`, `.github/workflows/`, `packaging/`, `SECURITY.md`, `version.properties`, root Gradle files, `**/AndroidManifest.xml`, `*DatabaseSchema*`, `*Vault*`, `*Backup*`, `*Keystore*`, `*Keyring*`, `*SharedChangelog*`, any edit/delete/rename of an existing test file, `> 500` changed lines, `> 15` files, `>= 3` Gradle modules, or linked issue labels `priority/p0-critical`, `security`, `area/crypto`, `area/protocol`.

## One-Time Setup

### 1. Sync Pipeline Labels

```bash
python3 scripts/pipeline.py sync-labels --dry-run
python3 scripts/pipeline.py sync-labels
```

### 2. Verify Native Planning Statuses (Optional Check)

No GitHub Actions secrets, variables, or PATs are required — `.github/workflows/issue-status-sync.yml` and `.github/workflows/ci-gate.yml` both use the built-in `${{ secrets.GITHUB_TOKEN }}`. You can inspect live status IDs anytime with:

```bash
python3 scripts/issue-status-sync.py inspect
python3 scripts/issue-status-sync.py sync --dry-run
```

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

### Isolated Local Clones & Zero-Token Gate (Recommended)

When running all 8 delivery roles alongside local development, keep them isolated from your primary working copy:

- **Dedicated local clones instead of `git worktree`**: maintain separate clones for `readonly` (shared by `issue-triage`, `grill-me`, `acceptance-criteria`, `tech-review`, `ac-review`, `pr-criticality`, `pr-merge`, and the gate script), `bug-repro`, `dev` (WIP = 1), and `release`. Unlike `git worktree`, separate clones allow every run to fast-forward `main` cleanly without conflicting with a primary checkout already on `main` (and isolating `issue-triage` on `readonly` avoids git-lock races with scheduled jobs).
- **Mandatory automatic `main` sync at every run**: every skill begins with `python3 scripts/pipeline.py sync-main` (`--tags` for `release`), which takes an exclusive `flock` (`<git-dir>/relais-sync.lock`), refuses dirty working trees without discarding edits, switches to `main`, and runs `git pull --ff-only origin main`. Pair this in your scheduler with pre-launch sync of both `readonly` and dedicated work clones (`bug-repro`, `dev`, `release`) so every agent starts on the latest merged rules and scripts.
- **Release signing isolation**: never copy `.signing/` or keystore passwords into agent clones; write a minimal `local.properties` containing only `sdk.dir=<android-sdk-path>` in `bug-repro`, `dev`, and `release` so autonomous runs can execute Gradle unit tests without access to signing secrets.
- **Dirty-tree protection**: `dev-implement` and `bug-repro` verify `git status --porcelain` is empty before switching branches or writing temporary reproduction files, aborting cleanly if local modifications are present.
- **Zero-token pre-filtering with `has-work`**: before calling `agentapi new-conversation --model=<model_id>`, invoke `python3 scripts/pipeline.py has-work --stage <stage>` from the synced `readonly` clone:
  - Exit `0`: actionable work exists (prints `{"stage", "total_count", "actionable_count", "actionable_numbers"}`).
  - Exit `2`: queue is empty (or contains only waiting `merge` PRs) — exit `0` silently without launching an LLM conversation.
  - Exit `1`: unexpected error (propagated to scheduler logs).
  - Call `python3 scripts/pipeline.py collect --stage <stage> --actionable-only` when you also want the filtered JSON payload directly (`actionable_count` is always included).
- **Overlap protection**: persist the last launched conversation ID per stage and query Antigravity's local `ConversationService/GetConversation` endpoint (`RUN_STATE_RUNNING` / `RUN_STATE_CANCELLING`) before spawning a new run (with a short fallback cooldown if the endpoint is unreachable).

## Daily Maintainer Commands

- **Promote work**: once an issue has `ac/ready` in **`Backlog`**, change its native GitHub status dropdown from **`Backlog`** to **`Todo`** to add `stage/dev` and queue `dev-implement` directly (moving an issue without `ac/ready` reverts it to `Backlog`; moving a `status/needs-approval` issue without `ac/ready` approves it and returns it to `Backlog` for AC prep).
- **Pause before triage**: leave new issues in **`Draft`** until ready for `issue-triage`.
- **Skip bug repro**: add label `bug/skip-repro` to move a known bug straight to `acceptance-criteria` in Backlog.
- **Interactive Grill Me**: invoke the `grill-me` skill directly in Antigravity chat to answer via `ask_question` instead of waiting on GitHub comments.
- **Approve a high/critical PR**: comment **`/approve <short_sha>`** matching the PR's exact `head_sha` (or submit a standard GitHub `APPROVED` review for external-author PRs). Any new commit automatically invalidates prior approvals.
- **Request rework**: comment **`/rework <reason>`** on any PR in `stage/ready-to-merge` or `stage/human-approval`.
- **Inspect queue anytime**: `python3 scripts/pipeline.py status` (also flags any open `agent/in-progress` claim untouched for `>= 2h` that may indicate an interrupted run).
- **Weekly automated release (`0.x.0`) & manual fixes (`0.x.y`)**: regular PRs never bump versions or edit changelogs; see [docs/release-cycle.md](release-cycle.md) and `.agents/skills/release/SKILL.md` (`scripts/release.py`).
