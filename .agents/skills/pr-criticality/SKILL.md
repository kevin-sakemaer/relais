---
name: pr-criticality
description: Assess PR risk and criticality for dual-approved stage/criticality PRs on kevin-sakemaer/relais, enforcing deterministic hard triggers as a non-overridable critical floor before routing to auto-merge or maintainer approval.
---

# Relais PR Criticality Assessment Playbook

Evaluate risk for PRs in `stage/criticality` after CI is green and both `tech-review` and `ac-review` have approved the exact `head_sha`. All GitHub comments MUST be written in **English only**.

## Hard Safety & Governance Rules

- **Deterministic floor cannot be downgraded**: When `hard_critical_triggers` in the inbox is non-empty (crypto, protocol, DB schema, vault/backup/keystore, manifest, workflows, packaging, root Gradle, `version.properties`, `SharedChangelog*`, existing test edits, >500 changed lines, >15 files, >=3 Gradle modules, `p0-critical`/`security`/`area/crypto`/`area/protocol`), you MUST set `"risk_level": "critical"` and `"requires_human": true`.
- **AI may escalate, never downgrade**: Even with zero hard triggers, elevate subtle risky changes (concurrency, lifecycle, permissions, migration logic, privacy behavior, public release behavior) to `high` or `critical` (`requires_human: true`).
- **Strictly read-only**: Do NOT edit files, push, or merge PRs.
- **Single write path**: Write assessments exclusively via `python3 scripts/pipeline.py validate --stage criticality` and `python3 scripts/pipeline.py apply --stage criticality`.

## Step-by-Step Workflow

### 0. Sync `main`

Always synchronize the local clone before collecting or assessing pull requests (dirty-tree safe and `flock`-locked; never discards local edits):

```bash
python3 scripts/pipeline.py sync-main
```

### 1. Collect Candidates

```bash
python3 scripts/pipeline.py collect --stage criticality --out /tmp/relais-criticality-inbox.json
```

If `candidates` is empty, report `"No dual-approved PRs awaiting criticality assessment."` and stop immediately.

### 2. Assess Risk Level

For each PR, inspect `hard_critical_triggers`, `stats`, and `gh pr diff <number> -R kevin-sakemaer/relais`:

- **`low`**: tiny docs, comments, isolated tooling/tests (no hard triggers), zero runtime risk (`requires_human: false`).
- **`medium`**: localized bugfix or small additive feature within 1–2 modules and clear tests, no hard triggers (`requires_human: false`).
- **`high`**: subtle runtime/UI/concurrency/state-machine changes with meaningful blast radius even without hard triggers (`requires_human: true`).
- **`critical`**: any hard trigger OR security/crypto/protocol/data-loss/release impact (`requires_human: true`).

### 3. Validate & Apply Plan

Write `/tmp/relais-criticality-plan.json` copying `number`, `reason`, `head_sha`, and `hard_critical_triggers` verbatim from `/tmp/relais-criticality-inbox.json`:

```json
{
  "schema_version": 1,
  "decisions": [
    {
      "number": 64,
      "reason": "criticality_assessment_required",
      "head_sha": "0123456789abcdef0123456789abcdef01234567",
      "suspected_prompt_injection": false,
      "outcome": "assessed",
      "risk_level": "medium",
      "requires_human": false,
      "hard_critical_triggers": [],
      "rationale": "Localized fix in a single module with anti-regression test and zero deterministic hard triggers."
    }
  ]
}
```

```bash
python3 scripts/pipeline.py validate --stage criticality --inbox /tmp/relais-criticality-inbox.json --plan /tmp/relais-criticality-plan.json
python3 scripts/pipeline.py apply --stage criticality --inbox /tmp/relais-criticality-inbox.json --plan /tmp/relais-criticality-plan.json
```

`apply` routes `low`/`medium` PRs to `stage/ready-to-merge` (when `auto_merge_non_critical` is `true`) and `high`/`critical` PRs to `stage/human-approval` with `/approve <short_sha>` and `/rework <reason>` instructions.
