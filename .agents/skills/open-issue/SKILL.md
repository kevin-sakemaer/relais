---
name: open-issue
description: "Quickly open a simple, concise, unlabeled GitHub issue (bug, feature idea, question, docs, or chore) on kevin-sakemaer/relais in English with automated personal-info checks via scripts/open-issue.py, ready for downstream issue-triage. Use when the user asks to create, file, or open a GitHub issue without writing a full specification."
---

# Relais Simple GitHub Issue Creation Playbook

Use this lightweight playbook to open a simple, well-formed GitHub issue on `kevin-sakemaer/relais`. Issue triage, root-cause investigation, module mapping, and implementation handoff briefs happen later in `.agents/skills/issue-triage/SKILL.md`.

## Hard Scope & Safety Rules

- **Just open a simple issue (no full spec)**: Do **not** inspect source code to write root-cause analyses, candidate file lists, architecture specs, or detailed acceptance-criteria checklists. Only read `version.properties` if the user explicitly refers to "the current version" for a bug report.
- **Zero labels by default**: Never apply labels when opening an issue. `scripts/triage-issues.py collect` selects newly opened issues only when they have zero labels (`new_unlabeled`). `scripts/open-issue.py` enforces this structurally by omitting `labels`. If the user explicitly insists on applying labels anyway, warn them first that it bypasses automated morning triage.
- **Security hard stop (`SECURITY.md`)**: If the user describes a security or cryptography vulnerability (`:relais-core`, Android Keystore / Desktop keyring, `RELVAULT1` / `BLKVAULT1` / `RELBAK1`, network RCE/DoS, or a bypass of default-closed privacy), **STOP immediately**. Never open a public issue; direct them to Private Vulnerability Reporting at `https://github.com/kevin-sakemaer/relais/security/advisories/new`.
- **Mandatory personal-info guard & single write path**: Always validate and publish through `python3 scripts/open-issue.py` (`create --dry-run` before preview, `create` after confirmation). Never bypass it with raw `gh issue create` so secrets, private keys, passphrases, real IPs, GPS coordinates, local filesystem paths, emails, phone numbers, and personal Reticulum hashes are never published.
- **English-only GitHub output**: Accept user prompts in any language (e.g., French or English) and reply to the user in their language, but always write the GitHub issue title and body in **English only**.
- **No repository edits**: Never modify repository files, create git branches, commit, or push during this workflow.

## Step-by-Step Workflow

### 1. Classify & Security Check

Pick the closest issue type from the user's request:

- **Bug**: crash, regression, unexpected behavior, or interoperability problem
- **Feature**: new capability or improvement idea
- **Question**: usage, setup, or architecture question *(normally directed to GitHub Discussions Q&A at https://github.com/kevin-sakemaer/relais/discussions/categories/q-a; use an issue only when explicitly requested)*
- **Docs / Chore**: documentation update, maintenance, CI, or tooling task

Apply the **Security hard stop** above before doing anything else.

### 2. Minimal Clarification (0–1 Round Max)

- Extract every fact already given by the user; do **not** invent missing details.
- If the request is clear enough to open a simple issue, ask **zero** questions and move straight to Step 3.
- Ask at most **one** short batch of 1–3 focused questions **only** if essential meaning is missing (for example, a bug report with neither platform nor symptom, or a 3-word note that cannot form a clear title and summary).

### 3. Fast Duplicate Check

Run a single read-only check for obviously identical open issues:

```bash
python3 scripts/open-issue.py list-open --limit 30
```

If an open issue clearly describes the exact same bug or request, mention `#N` and its URL before drafting a duplicate.

### 4. Draft Concise English Issue & Run Privacy Check

Use title prefixes matching `.github/ISSUE_TEMPLATE/*.yml`:

- Bug: `[Bug]: <concise summary>`
- Feature: `[Feature]: <concise summary>`
- Question: `[Question]: <concise summary>`
- Docs: `[Docs]: <concise summary>`
- Chore: `[Chore]: <concise summary>`

Keep the body concise (**5–20 lines max**), omit optional sections that have no information, and never expand an idea into a full engineering specification:

- **Bug**:
  - `### Platform`
  - `### Relais version` *(only read `version.properties` if user says "current version")*
  - `### Summary / Actual behavior`
  - `### Expected behavior`
  - `### Steps to reproduce`
  - Optional when relevant: `### Reticulum transport`, `### Interoperability peer`, `### Logs / Context`
- **Feature**:
  - `### Target platform(s)`
  - `### Problem or motivation`
  - `### Idea / Proposed behavior` *(high-level only)*
  - Optional when relevant: `### Interop / privacy notes`
- **Question**:
  - `### Question`
  - Optional when relevant: `### Context`
- **Docs / Chore**:
  - `### Summary` *(2–5 factual sentences or bullet points)*

Write the draft body to `/tmp/relais-issue-body.md` and run the mandatory privacy check:

```bash
python3 scripts/open-issue.py create --dry-run --title "<title>" --body-file /tmp/relais-issue-body.md
```

If the command exits non-zero, scrub every flagged personal-info item or secret (never paste raw private keys, passphrases, real IPs, GPS coordinates, local filesystem paths, emails, phone numbers, or personal Reticulum hashes), update `/tmp/relais-issue-body.md`, and re-run `--dry-run` until exit code `0`.

### 5. Show Preview & Wait for Confirmation

Before publishing, display a compact preview in chat:

- **Title**: `<title>`
- **Body**: the exact validated English Markdown
- **Labels**: `none (left unlabeled for issue-triage)`
- **Privacy check**: `passed`

Wait for the user's quick confirmation before calling GitHub, unless the user explicitly asked to skip preview and create the issue immediately.

### 6. Publish Unlabeled Issue & Report URL

After confirmation:

```bash
python3 scripts/open-issue.py create --title "<title>" --body-file /tmp/relais-issue-body.md
```

Confirm `"labels": []` in the JSON output, report the issue number (`#N`) and clickable URL to the user, and delete `/tmp/relais-issue-body.md`.
