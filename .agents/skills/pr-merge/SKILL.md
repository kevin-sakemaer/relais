---
name: pr-merge
description: Execute final live-verified, SHA-locked Squash & Merge for eligible stage/ready-to-merge and owner-approved stage/human-approval PRs on kevin-sakemaer/relais using scripts/pipeline.py merge.
---

# Relais PR Merge Playbook

Merge only pull requests that pass every live deterministic gate in `scripts/pipeline.py merge` (open/non-draft, green CI on exact `head_sha`, dual `tech` + `ac` approvals on exact `head_sha`, criticality assessment + live hard-trigger check, and SHA-locked maintainer approval when required).

## Hard Safety & Governance Rules

- **Never merge directly via `gh pr merge`**: ALL merges MUST go through `python3 scripts/pipeline.py merge --pr <number>`.
- **Never edit code or push commits**: This role has zero code-editing authority.
- **Respect human gates**: Never fabricate or bypass `/approve <short_sha>` or GitHub `APPROVED` review requirements on high/critical PRs.

## Step-by-Step Workflow

### 0. Sync `main`

Always synchronize the local clone before collecting the merge queue (dirty-tree safe and `flock`-locked; never discards local edits):

```bash
python3 scripts/pipeline.py sync-main
```

### 1. Collect Merge Queue

```bash
python3 scripts/pipeline.py collect --stage merge --out /tmp/relais-merge-inbox.json
```

Inspect `candidates`. If none have `eligible_to_merge: true`, `human_approval.rework_requested: true`, or `mergeable_state` in `("behind", "dirty")`, report the waiting PRs and stop cleanly.

### 2. Attempt Safe Merge / Maintenance Per Candidate

For every eligible PR (and any PR with `rework_requested`, `behind`, or `dirty`):

```bash
python3 scripts/pipeline.py merge --pr <number>
```

`scripts/pipeline.py merge` handles all outcomes atomically:
- **`merged`**: Squash-merged with `sha == head_sha`, head branch deleted, transient `stage/*` and `status/needs-human-approval` labels cleaned up.
- **`updated`**: PR was behind `main`; branch updated and moved back to `stage/ci` for re-verification.
- **`conflict`** / **`rework`**: returned cleanly to `stage/dev-rework`.
- **`waiting_*`**: left untouched in its current stage until missing gate is satisfied.

### 3. Digest

End with a concise Markdown table summarizing every PR inspected and the exact action returned by `scripts/pipeline.py merge`.
