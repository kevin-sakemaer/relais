#!/usr/bin/env python3
"""Shared deterministic utilities for the Relais multi-agent delivery pipeline.

Provides config/label loading, GitHub REST/GraphQL CLI wrappers, idempotent HTML
marker codecs, CI status evaluation, human SHA-locked approval verification, and
hard criticality trigger detection using Python 3.12 standard library only.
"""

from __future__ import annotations

import fnmatch
import hashlib
import json
import os
import pathlib
import re
import subprocess
from typing import Any
import urllib.parse

REPO_ROOT = pathlib.Path(__file__).resolve().parents[1]
DEFAULT_CONFIG_PATH = REPO_ROOT / ".github" / "pipeline-config.json"
DEFAULT_PIPELINE_LABELS_PATH = REPO_ROOT / ".github" / "pipeline-labels.json"
DEFAULT_TRIAGE_LABELS_PATH = REPO_ROOT / ".github" / "triage-labels.json"
DEFAULT_REPO = "kevin-sakemaer/relais"

VALID_MODULES = frozenset(
    {
        ":relais-core",
        ":reticulum-core",
        ":relais-lxst",
        ":relais-video",
        ":relais-shared",
        ":android-reticulum-runtime",
        ":app",
        ":desktop",
        "site",
        "packaging",
        ".github",
        "scripts",
        "docs",
    }
)

GRADLE_MODULE_PREFIXES = (
    "relais-core/",
    "reticulum-core/",
    "relais-lxst/",
    "relais-video/",
    "relais-shared/",
    "android-reticulum-runtime/",
    "app/",
    "desktop/",
)

STAGE_LABELS = (
    "stage/grill-me",
    "stage/ac",
    "stage/dev",
    "stage/dev-rework",
    "stage/ci",
    "stage/review",
    "stage/criticality",
    "stage/human-approval",
    "stage/ready-to-merge",
)

LEGACY_STAGE_LABELS = frozenset({"stage/backlog", "stage/todo"})
AC_READY_LABEL = "ac/ready"
ACTIONABLE_TYPE_LABELS = frozenset(
    {"bug", "enhancement", "documentation", "accessibility", "chore"}
)
NON_BUG_ACTIONABLE_TYPE_LABELS = ACTIONABLE_TYPE_LABELS - {"bug"}

REPRO_LABELS = ("bug/confirmed", "bug/unreproducible", "bug/skip-repro")
RISK_LABELS = ("risk/low", "risk/medium", "risk/high", "risk/critical")
RISK_ORDER = {"low": 0, "medium": 1, "high": 2, "critical": 3}

NON_PIPELINE_TERMINAL_LABELS = frozenset(
    {"duplicate", "invalid", "wontfix", "question", "security"}
)

MAX_UNTRUSTED_CHARS = 20000
HEX_COLOR_RE = re.compile(r"^[0-9a-fA-F]{6}$")
SHA16_RE = re.compile(r"^[0-9a-f]{16}$")
SHA_FULL_RE = re.compile(r"^[0-9a-f]{40}$")
KV_RE = re.compile(r"([a-z0-9_]+)=([^\s]+)")

TRIAGE_MARKER_RE = re.compile(r"<!--\s*relais-triage:v1\s+([^>]+?)\s*-->")
STAGE_MARKER_RE = re.compile(r"<!--\s*relais-stage:v1\s+([^>]+?)\s*-->")
REVIEW_MARKER_RE = re.compile(r"<!--\s*relais-review:v1\s+([^>]+?)\s*-->")
CRITICALITY_MARKER_RE = re.compile(r"<!--\s*relais-criticality:v1\s+([^>]+?)\s*-->")
AUTOMATION_MARKER_RE = re.compile(
    r"<!--\s*relais-(?:triage|stage|review|criticality|split-from):v1\b"
)

LINKED_ISSUE_RE = re.compile(r"\b(?:closes|fixes|resolves)\s+#(\d+)\b", re.IGNORECASE)
APPROVE_CMD_RE = re.compile(r"(?m)^\s*/approve\s+([0-9a-fA-F]{7,40})\b")
REWORK_CMD_RE = re.compile(r"(?m)^\s*/rework(?:[ \t]+(.*))?$")


def is_strict_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def is_nonempty_str(value: Any) -> bool:
    return isinstance(value, str) and bool(value.strip())


def compute_body_sha256(title: str, body: str | None) -> str:
    """Return the first 16 lowercase hex chars of SHA-256 over normalized title and body."""
    normalized = f"{(title or '').strip()}\n{(body or '').strip()}"
    return hashlib.sha256(normalized.encode("utf-8")).hexdigest()[:16]


def truncate_untrusted(text: str | None, limit: int = MAX_UNTRUSTED_CHARS) -> str:
    """Cap external user text to bound prompt size."""
    raw = text or ""
    if len(raw) <= limit:
        return raw
    return f"{raw[:limit]}\n...[truncated]"


def _normalize_repo_path(path: str) -> str:
    norm = path.replace("\\", "/")
    while norm.startswith("./"):
        norm = norm[2:]
    return norm


def encode_label(label_name: str) -> str:
    return urllib.parse.quote(label_name, safe="")


def extract_label_names(item: dict[str, Any]) -> list[str]:
    names: list[str] = []
    for entry in item.get("labels", []):
        if isinstance(entry, dict) and isinstance(entry.get("name"), str):
            names.append(entry["name"])
        elif isinstance(entry, str):
            names.append(entry)
    return names


def priority_rank(labels: list[str] | set[str]) -> int:
    label_set = set(labels)
    if "priority/p0-critical" in label_set:
        return 0
    if "priority/p1-high" in label_set:
        return 1
    if "priority/p2-normal" in label_set:
        return 2
    if "priority/p3-low" in label_set:
        return 3
    return 4


def parse_linked_issue_number(pr_body: str | None) -> int | None:
    """Extract the first linked issue number from Closes/Fixes/Resolves #N."""
    if not pr_body:
        return None
    match = LINKED_ISSUE_RE.search(pr_body)
    if not match:
        return None
    number = int(match.group(1))
    return number if number > 0 else None


def load_label_catalog(labels_path: pathlib.Path) -> dict[str, dict[str, str]]:
    """Load and validate a canonical label catalog JSON indexed by label name."""
    raw = json.loads(labels_path.read_text(encoding="utf-8"))
    if raw.get("schema_version") != 1 or not isinstance(raw.get("labels"), list):
        raise ValueError(f"Invalid label catalog schema in {labels_path}")
    catalog: dict[str, dict[str, str]] = {}
    for entry in raw["labels"]:
        name = entry.get("name", "")
        color = entry.get("color", "")
        description = entry.get("description", "")
        category = entry.get("category", "")
        if not name or not HEX_COLOR_RE.match(color) or not description or not category:
            raise ValueError(f"Invalid label entry in {labels_path}: {entry!r}")
        if len(description) > 100:
            raise ValueError(f"Label description exceeds 100 chars in {labels_path}: {name}")
        if name in catalog:
            raise ValueError(f"Duplicate label in {labels_path}: {name}")
        catalog[name] = {
            "name": name,
            "color": color.lower(),
            "description": description,
            "category": category,
        }
    return catalog


def load_pipeline_labels(
    labels_path: pathlib.Path = DEFAULT_PIPELINE_LABELS_PATH,
) -> dict[str, dict[str, str]]:
    return load_label_catalog(labels_path)


def load_triage_labels(
    labels_path: pathlib.Path = DEFAULT_TRIAGE_LABELS_PATH,
) -> dict[str, dict[str, str]]:
    return load_label_catalog(labels_path)


def load_all_labels(
    triage_path: pathlib.Path = DEFAULT_TRIAGE_LABELS_PATH,
    pipeline_path: pathlib.Path = DEFAULT_PIPELINE_LABELS_PATH,
) -> dict[str, dict[str, str]]:
    """Load triage and pipeline catalogs while asserting zero label overlap."""
    triage = load_triage_labels(triage_path)
    pipeline = load_pipeline_labels(pipeline_path)
    overlap = sorted(set(triage.keys()) & set(pipeline.keys()))
    if overlap:
        raise ValueError(
            f"Overlapping labels between triage and pipeline catalogs: {overlap}"
        )
    merged = dict(triage)
    merged.update(pipeline)
    return merged


def load_pipeline_config(
    config_path: pathlib.Path = DEFAULT_CONFIG_PATH,
) -> dict[str, Any]:
    """Load and validate pipeline-config.json."""
    cfg = json.loads(config_path.read_text(encoding="utf-8"))
    if cfg.get("schema_version") != 1:
        raise ValueError(f"Unsupported pipeline config schema_version in {config_path}")
    for section in ("repo", "owner", "issue_statuses", "limits", "criticality", "ci"):
        if section not in cfg:
            raise ValueError(f"Missing required section '{section}' in {config_path}")
    statuses = cfg["issue_statuses"]
    if not isinstance(statuses, dict):
        raise ValueError("issue_statuses must be an object")
    for key in (
        "draft_id",
        "backlog_id",
        "todo_id",
        "in_progress_id",
        "in_review_id",
        "done_id",
        "not_planned_id",
        "duplicate_id",
    ):
        if not is_strict_int(statuses.get(key)) or statuses[key] < 0:
            raise ValueError(f"issue_statuses.{key} must be an integer >= 0")
    names = statuses.get("names")
    if not isinstance(names, dict):
        raise ValueError("issue_statuses.names must be an object")
    for key in (
        "draft",
        "backlog",
        "todo",
        "in_progress",
        "in_review",
        "done",
        "not_planned",
        "duplicate",
    ):
        if not is_nonempty_str(names.get(key)):
            raise ValueError(f"issue_statuses.names.{key} must be a non-empty string")
    limits = cfg["limits"]
    for key in (
        "max_grill_me_rounds",
        "max_dev_iterations",
        "max_ci_retries",
        "max_repro_needs_info_rounds",
    ):
        if not is_strict_int(limits.get(key)) or limits[key] < 1:
            raise ValueError(f"limits.{key} must be an integer >= 1")
    if not isinstance(limits.get("reproduce_external_bugs"), bool):
        raise ValueError("limits.reproduce_external_bugs must be a boolean")
    crit = cfg["criticality"]
    if not isinstance(crit.get("auto_merge_non_critical"), bool):
        raise ValueError("criticality.auto_merge_non_critical must be a boolean")
    for key in (
        "max_non_critical_changed_lines",
        "max_non_critical_files",
        "max_non_critical_gradle_modules",
    ):
        if not is_strict_int(crit.get(key)) or crit[key] < 1:
            raise ValueError(f"criticality.{key} must be an integer >= 1")
    return cfg


def flatten_paginated(data: Any) -> list[Any]:
    """Flatten either a JSON array or a gh-slurped list of page arrays."""
    if not isinstance(data, list):
        raise ValueError(f"Expected JSON list from GitHub API, got {type(data).__name__}")
    if data and all(isinstance(item, list) for item in data):
        flat: list[Any] = []
        for page in data:
            flat.extend(page)
        return flat
    return data


def _build_gh_env(token_env: str | None) -> dict[str, str] | None:
    if not token_env:
        return None
    token = os.environ.get(token_env, "").strip()
    if not token:
        raise RuntimeError(f"Required token environment variable '{token_env}' is not set")
    env = dict(os.environ)
    env["GH_TOKEN"] = token
    return env


def run_gh_api(
    endpoint: str,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    paginate: bool = False,
    token_env: str | None = None,
) -> Any:
    """Invoke GitHub REST API via `gh api`, returning parsed JSON or None for 204."""
    cmd = ["gh", "api", "-X", method, endpoint]
    if paginate:
        cmd.extend(["--paginate", "--slurp"])
    stdin_data: str | None = None
    if payload is not None:
        cmd.extend(["--input", "-"])
        stdin_data = json.dumps(payload)

    proc = subprocess.run(
        cmd,
        input=stdin_data,
        text=True,
        capture_output=True,
        check=False,
        env=_build_gh_env(token_env),
    )
    if proc.returncode != 0:
        detail = (proc.stderr or proc.stdout).strip()
        raise RuntimeError(f"gh api {method} {endpoint} failed ({proc.returncode}): {detail}")
    stdout = proc.stdout.strip()
    if not stdout:
        return None
    parsed = json.loads(stdout)
    return flatten_paginated(parsed) if paginate else parsed


def run_gh_graphql(
    query: str,
    variables: dict[str, Any] | None = None,
    token_env: str | None = None,
) -> dict[str, Any]:
    """Invoke GitHub GraphQL API via `gh api graphql`, failing loudly on errors."""
    payload: dict[str, Any] = {"query": query}
    if variables:
        payload["variables"] = variables
    proc = subprocess.run(
        ["gh", "api", "graphql", "--input", "-"],
        input=json.dumps(payload),
        text=True,
        capture_output=True,
        check=False,
        env=_build_gh_env(token_env),
    )
    if proc.returncode != 0:
        detail = (proc.stderr or proc.stdout).strip()
        raise RuntimeError(f"gh api graphql failed ({proc.returncode}): {detail}")
    parsed = json.loads(proc.stdout)
    if not isinstance(parsed, dict):
        raise RuntimeError("Unexpected non-object GraphQL response")
    if parsed.get("errors"):
        messages = "; ".join(str(err.get("message", err)) for err in parsed["errors"])
        raise RuntimeError(f"GraphQL error(s): {messages}")
    return parsed.get("data") or {}


def _parse_kv(payload: str) -> dict[str, str]:
    return {match.group(1): match.group(2) for match in KV_RE.finditer(payload)}


def is_automation_comment(body: str | None) -> bool:
    if not body:
        return False
    return AUTOMATION_MARKER_RE.search(body) is not None


def parse_triage_marker(text: str | None) -> dict[str, str] | None:
    if not text:
        return None
    matches = list(TRIAGE_MARKER_RE.finditer(text))
    if not matches:
        return None
    parsed = _parse_kv(matches[-1].group(1))
    required = {"outcome", "round", "last_comment_id", "body_sha256"}
    return parsed if required.issubset(parsed.keys()) else None


def format_stage_marker(stage: str, status: str, **fields: Any) -> str:
    parts = [f"stage={stage}", f"status={status}"]
    for key, value in fields.items():
        if value is not None:
            parts.append(f"{key}={value}")
    return f"<!-- relais-stage:v1 {' '.join(parts)} -->"


def parse_stage_markers(
    comments: list[dict[str, Any]],
    stage: str | None = None,
) -> list[dict[str, Any]]:
    """Extract parsed relais-stage markers ordered chronologically by comment id."""
    results: list[dict[str, Any]] = []
    for comment in sorted(comments, key=lambda c: int(c.get("id", 0))):
        body = comment.get("body") or ""
        for match in STAGE_MARKER_RE.finditer(body):
            parsed = _parse_kv(match.group(1))
            if "stage" not in parsed or "status" not in parsed:
                continue
            if stage is not None and parsed["stage"] != stage:
                continue
            parsed["_comment_id"] = int(comment.get("id", 0))
            parsed["_created_at"] = comment.get("created_at") or ""
            parsed["_body"] = body
            results.append(parsed)
    return results


def format_review_marker(role: str, head_sha: str, verdict: str) -> str:
    return (
        f"<!-- relais-review:v1 role={role} head_sha={head_sha} verdict={verdict} -->"
    )


def parse_review_markers(
    comments: list[dict[str, Any]],
    role: str | None = None,
    head_sha: str | None = None,
) -> list[dict[str, Any]]:
    results: list[dict[str, Any]] = []
    for comment in sorted(comments, key=lambda c: int(c.get("id", 0))):
        body = comment.get("body") or ""
        for match in REVIEW_MARKER_RE.finditer(body):
            parsed = _parse_kv(match.group(1))
            if not {"role", "head_sha", "verdict"}.issubset(parsed.keys()):
                continue
            if role is not None and parsed["role"] != role:
                continue
            if head_sha is not None and parsed["head_sha"] != head_sha:
                continue
            parsed["_comment_id"] = int(comment.get("id", 0))
            parsed["_body"] = body
            results.append(parsed)
    return results


def format_criticality_marker(head_sha: str, risk: str, requires_human: bool) -> str:
    flag = "true" if requires_human else "false"
    return (
        f"<!-- relais-criticality:v1 head_sha={head_sha} "
        f"risk={risk} requires_human={flag} -->"
    )


def parse_criticality_markers(
    comments: list[dict[str, Any]],
    head_sha: str | None = None,
) -> list[dict[str, Any]]:
    results: list[dict[str, Any]] = []
    for comment in sorted(comments, key=lambda c: int(c.get("id", 0))):
        body = comment.get("body") or ""
        for match in CRITICALITY_MARKER_RE.finditer(body):
            parsed = _parse_kv(match.group(1))
            if not {"head_sha", "risk", "requires_human"}.issubset(parsed.keys()):
                continue
            if head_sha is not None and parsed["head_sha"] != head_sha:
                continue
            parsed["_comment_id"] = int(comment.get("id", 0))
            parsed["_body"] = body
            results.append(parsed)
    return results


def validate_repo_relative_paths(
    paths: Any,
    repo_root: pathlib.Path,
    prefix: str,
    field_name: str = "candidate_files",
) -> list[str]:
    """Ensure every entry is a safe relative path existing inside repo_root."""
    errors: list[str] = []
    if not isinstance(paths, list) or not paths:
        return [f"{prefix}: {field_name} must be a non-empty list"]
    root_resolved = repo_root.resolve()
    for rel_path in paths:
        if not is_nonempty_str(rel_path):
            errors.append(f"{prefix}: {field_name} entries must be non-empty strings")
            continue
        cleaned = rel_path.strip()
        posix = pathlib.PurePosixPath(cleaned)
        if posix.is_absolute() or ".." in posix.parts:
            errors.append(f"{prefix}: {field_name} path escapes repo root: '{cleaned}'")
            continue
        resolved = (root_resolved / cleaned).resolve()
        if not resolved.is_relative_to(root_resolved):
            errors.append(f"{prefix}: {field_name} path escapes repo root: '{cleaned}'")
            continue
        if not resolved.exists():
            errors.append(f"{prefix}: {field_name} path does not exist: '{cleaned}'")
    return errors


def extract_gradle_modules(file_paths: list[str]) -> list[str]:
    modules: set[str] = set()
    for path in file_paths:
        norm = _normalize_repo_path(path)
        for prefix in GRADLE_MODULE_PREFIXES:
            if norm.startswith(prefix):
                modules.add(prefix.rstrip("/"))
                break
    return sorted(modules)


def matches_glob_pattern(rel_path: str, pattern: str) -> bool:
    """Match repo-relative POSIX paths reliably, including leading '**/ ' at repo root."""
    norm_path = _normalize_repo_path(rel_path)
    norm_pat = pattern.replace("\\", "/")
    if norm_pat.startswith("**/"):
        suffix_pat = norm_pat[3:]
        if fnmatch.fnmatchcase(norm_path, suffix_pat):
            return True
        if fnmatch.fnmatchcase(norm_path, norm_pat):
            return True
        parts = norm_path.split("/")
        for idx in range(len(parts)):
            tail = "/".join(parts[idx:])
            if fnmatch.fnmatchcase(tail, suffix_pat):
                return True
        return False
    return fnmatch.fnmatchcase(norm_path, norm_pat)


def is_test_file_path(rel_path: str) -> bool:
    norm = _normalize_repo_path(rel_path)
    if norm.startswith("scripts/tests/test_") and norm.endswith(".py"):
        return True
    if "/test/" in norm or "/androidTest/" in norm or "/desktopTest/" in norm:
        return True
    if norm.endswith(("Test.kt", "Tests.kt")):
        return True
    return False


def evaluate_ci_status(
    check_runs: list[dict[str, Any]],
    config: dict[str, Any],
) -> dict[str, Any]:
    """Deterministically evaluate check runs for a single commit SHA."""
    required_names: list[str] = list(config["ci"]["required_checks"])
    conditional_names: list[str] = list(config["ci"].get("conditional_checks", []))

    latest_by_name: dict[str, dict[str, Any]] = {}
    for run in check_runs:
        name = run.get("name")
        if not name:
            continue
        run_id = int(run.get("id", 0))
        existing = latest_by_name.get(name)
        if existing is None or run_id >= int(existing.get("id", 0)):
            latest_by_name[name] = run

    missing_required: list[str] = []
    pending_checks: list[str] = []
    failed_checks: list[str] = []

    for req in required_names:
        run = latest_by_name.get(req)
        if run is None:
            missing_required.append(req)
            continue
        status = (run.get("status") or "").lower()
        conclusion = (run.get("conclusion") or "").lower()
        if status != "completed":
            pending_checks.append(req)
        elif conclusion != "success":
            failed_checks.append(f"{req} ({conclusion or 'unknown'})")

    for cond in conditional_names:
        run = latest_by_name.get(cond)
        if run is None:
            continue
        status = (run.get("status") or "").lower()
        conclusion = (run.get("conclusion") or "").lower()
        if status != "completed":
            pending_checks.append(cond)
        elif conclusion not in {"success", "skipped", "neutral"}:
            failed_checks.append(f"{cond} ({conclusion or 'unknown'})")

    for name, run in sorted(latest_by_name.items()):
        if name in required_names or name in conditional_names:
            continue
        status = (run.get("status") or "").lower()
        if status and status != "completed":
            pending_checks.append(name)

    if failed_checks:
        state = "failed"
    elif pending_checks or missing_required:
        state = "pending"
    else:
        state = "green"

    return {
        "state": state,
        "required": required_names,
        "conditional": conditional_names,
        "missing_required": sorted(missing_required),
        "pending_checks": sorted(set(pending_checks)),
        "failed_checks": sorted(failed_checks),
        "observed_checks": {
            name: {
                "status": run.get("status"),
                "conclusion": run.get("conclusion"),
            }
            for name, run in sorted(latest_by_name.items())
        },
    }


def evaluate_human_approval(
    comments: list[dict[str, Any]],
    reviews: list[dict[str, Any]],
    head_sha: str,
    owner: str,
) -> dict[str, Any]:
    """Evaluate SHA-locked owner approval or /rework directives on a PR."""
    events: list[tuple[str, int, str, str]] = []
    sha_lower = (head_sha or "").lower()

    for comment in comments:
        author = (comment.get("user") or {}).get("login") or ""
        if author != owner:
            continue
        body = comment.get("body") or ""
        if is_automation_comment(body):
            continue
        ts = comment.get("created_at") or ""
        cid = int(comment.get("id", 0))
        approve_match = APPROVE_CMD_RE.search(body)
        if approve_match and sha_lower:
            prefix = approve_match.group(1).lower()
            if sha_lower.startswith(prefix):
                events.append((ts, cid, "approved", f"comment:/approve {prefix}"))
        rework_match = REWORK_CMD_RE.search(body)
        if rework_match:
            reason = (rework_match.group(1) or "maintainer requested rework").strip()
            events.append((ts, cid, "rework_requested", reason))

    for review in reviews:
        author = (review.get("user") or {}).get("login") or ""
        if author != owner:
            continue
        commit_id = (review.get("commit_id") or "").lower()
        state = (review.get("state") or "").upper()
        ts = review.get("submitted_at") or ""
        rid = int(review.get("id", 0))
        if state == "APPROVED" and sha_lower and commit_id == sha_lower:
            events.append((ts, rid, "approved", f"review:APPROVED@{commit_id[:7]}"))
        elif state == "CHANGES_REQUESTED":
            body = (review.get("body") or "maintainer requested changes").strip()
            events.append((ts, rid, "rework_requested", body))

    if not events:
        return {
            "approved": False,
            "rework_requested": False,
            "status": "pending",
            "source": None,
            "rework_reason": None,
        }

    events.sort(key=lambda item: (item[0], item[1]))
    _, _, kind, detail = events[-1]
    if kind == "approved":
        return {
            "approved": True,
            "rework_requested": False,
            "status": "approved",
            "source": detail,
            "rework_reason": None,
        }
    return {
        "approved": False,
        "rework_requested": True,
        "status": "rework_requested",
        "source": "owner_rework",
        "rework_reason": detail,
    }


def evaluate_dual_reviews(
    comments: list[dict[str, Any]],
    head_sha: str,
) -> dict[str, Any]:
    """Return latest tech and ac review verdicts scoped strictly to head_sha."""
    latest: dict[str, str | None] = {"tech": None, "ac": None}
    for role in ("tech", "ac"):
        markers = parse_review_markers(comments, role=role, head_sha=head_sha)
        if markers:
            latest[role] = markers[-1]["verdict"]
    both_approved = latest["tech"] == "approved" and latest["ac"] == "approved"
    any_changes_requested = "changes_requested" in latest.values()
    return {
        "tech": latest["tech"],
        "ac": latest["ac"],
        "both_approved": both_approved,
        "any_changes_requested": any_changes_requested,
    }


def compute_hard_critical_triggers(
    pr_files: list[dict[str, Any]],
    issue_labels: list[str] | set[str],
    config: dict[str, Any],
) -> list[str]:
    """Compute non-overridable deterministic triggers that force risk=critical."""
    crit = config["criticality"]
    prefixes = tuple(crit.get("critical_path_prefixes", []))
    exact_files = set(crit.get("critical_exact_files", []))
    globs = list(crit.get("critical_path_globs", []))
    critical_labels = set(crit.get("critical_issue_labels", []))
    flag_existing_tests = bool(crit.get("critical_on_existing_test_change", True))

    triggers: set[str] = set()
    file_paths: list[str] = []
    total_changed_lines = 0

    for entry in pr_files:
        filename = _normalize_repo_path(entry.get("filename") or "")
        if not filename:
            continue
        file_paths.append(filename)
        status = (entry.get("status") or "").lower()
        additions = int(entry.get("additions", 0) or 0)
        deletions = int(entry.get("deletions", 0) or 0)
        total_changed_lines += additions + deletions

        if any(filename.startswith(pref) for pref in prefixes):
            triggers.add(f"critical_path_prefix:{filename}")
        if filename in exact_files:
            triggers.add(f"critical_exact_file:{filename}")
        for pattern in globs:
            if matches_glob_pattern(filename, pattern):
                triggers.add(f"critical_path_glob:{filename}")
                break
        if flag_existing_tests and status in {"modified", "removed", "renamed"}:
            if is_test_file_path(filename):
                triggers.add(f"existing_test_changed:{filename}")

    max_lines = int(crit["max_non_critical_changed_lines"])
    if total_changed_lines > max_lines:
        triggers.add(f"changed_lines_exceeded:{total_changed_lines}>{max_lines}")

    max_files = int(crit["max_non_critical_files"])
    if len(file_paths) > max_files:
        triggers.add(f"file_count_exceeded:{len(file_paths)}>{max_files}")

    gradle_modules = extract_gradle_modules(file_paths)
    max_modules = int(crit["max_non_critical_gradle_modules"])
    if len(gradle_modules) > max_modules:
        triggers.add(f"gradle_modules_exceeded:{len(gradle_modules)}>{max_modules}")

    for lbl in sorted(set(issue_labels) & critical_labels):
        triggers.add(f"critical_issue_label:{lbl}")

    return sorted(triggers)


def sync_label_catalog(
    repo: str,
    label_catalog: dict[str, dict[str, str]],
    dry_run: bool = False,
) -> dict[str, int]:
    """Create missing labels and align colors/descriptions without deleting custom labels."""
    live_labels = run_gh_api(f"repos/{repo}/labels?per_page=100", paginate=True) or []
    existing = {
        item["name"]: item for item in live_labels if isinstance(item, dict) and "name" in item
    }
    counts = {"created": 0, "updated": 0, "unchanged": 0}

    for name, desired in label_catalog.items():
        current = existing.get(name)
        if current is None:
            counts["created"] += 1
            if dry_run:
                print(f"[dry-run] CREATE label {name} (#{desired['color']})")
            else:
                run_gh_api(
                    f"repos/{repo}/labels",
                    method="POST",
                    payload={
                        "name": name,
                        "color": desired["color"],
                        "description": desired["description"],
                    },
                )
                print(f"CREATE label {name}")
            continue

        cur_color = (current.get("color") or "").lower()
        cur_desc = current.get("description") or ""
        if cur_color != desired["color"] or cur_desc != desired["description"]:
            counts["updated"] += 1
            if dry_run:
                print(f"[dry-run] UPDATE label {name} (#{cur_color} -> #{desired['color']})")
            else:
                run_gh_api(
                    f"repos/{repo}/labels/{encode_label(name)}",
                    method="PATCH",
                    payload={
                        "new_name": name,
                        "color": desired["color"],
                        "description": desired["description"],
                    },
                )
                print(f"UPDATE label {name}")
        else:
            counts["unchanged"] += 1

    print(
        f"sync-labels complete: created={counts['created']} "
        f"updated={counts['updated']} unchanged={counts['unchanged']}"
    )
    return counts


def set_exclusive_label(
    repo: str,
    number: int,
    live_labels: set[str],
    prefix: str,
    target_label: str | None,
    add_extra: list[str] | None = None,
    remove_extra: list[str] | None = None,
    token_env: str | None = None,
) -> set[str]:
    """Swap mutually exclusive labels sharing `prefix` on an issue or PR."""
    to_remove = {lbl for lbl in live_labels if lbl.startswith(prefix) and lbl != target_label}
    if remove_extra:
        to_remove.update(lbl for lbl in remove_extra if lbl in live_labels)

    to_add: list[str] = []
    if target_label and target_label not in live_labels:
        to_add.append(target_label)
    if add_extra:
        for lbl in add_extra:
            if lbl not in live_labels and lbl not in to_add:
                to_add.append(lbl)

    if to_add:
        run_gh_api(
            f"repos/{repo}/issues/{number}/labels",
            method="POST",
            payload={"labels": to_add},
            token_env=token_env,
        )
    for lbl in sorted(to_remove):
        if lbl in to_add:
            continue
        run_gh_api(
            f"repos/{repo}/issues/{number}/labels/{encode_label(lbl)}",
            method="DELETE",
            token_env=token_env,
        )
    updated = (live_labels - to_remove) | set(to_add)
    return updated


def post_comment(
    repo: str,
    number: int,
    body: str,
    token_env: str | None = None,
) -> None:
    run_gh_api(
        f"repos/{repo}/issues/{number}/comments",
        method="POST",
        payload={"body": body},
        token_env=token_env,
    )


def get_issue_status_id(issue: dict[str, Any]) -> int | None:
    """Return the integer native GitHub Issue status ID, or None if unavailable."""
    status = issue.get("status")
    if not isinstance(status, dict):
        return None
    status_id = status.get("id")
    return status_id if is_strict_int(status_id) else None


def get_issue_status_category(issue: dict[str, Any]) -> str | None:
    """Return the native GitHub Issue status category string, or None if unavailable."""
    status = issue.get("status")
    if not isinstance(status, dict):
        return None
    category = status.get("category")
    return str(category).lower() if category else None


def is_issue_in_draft(issue: dict[str, Any], config: dict[str, Any]) -> bool:
    """Return True when an issue's native GitHub status is Draft."""
    return get_issue_status_id(issue) == int(config["issue_statuses"]["draft_id"])


def is_issue_in_todo(issue: dict[str, Any], config: dict[str, Any]) -> bool:
    """Return True when an issue's native GitHub status is Todo (planned)."""
    status_id = get_issue_status_id(issue)
    return (
        status_id == int(config["issue_statuses"]["todo_id"])
        or get_issue_status_category(issue) == "planned"
    )


def is_issue_in_backlog(issue: dict[str, Any], config: dict[str, Any]) -> bool:
    """Return True when an issue's native GitHub status is Backlog (or unset/legacy)."""
    status_id = get_issue_status_id(issue)
    if status_id is not None:
        return status_id == int(config["issue_statuses"]["backlog_id"])
    return get_issue_status_category(issue) in (None, "backlog")


def set_native_issue_status(
    repo: str,
    issue_number: int,
    status_name: str,
    token_env: str | None = None,
) -> None:
    """Update a repository issue's native GitHub planning status via REST PATCH."""
    run_gh_api(
        f"repos/{repo}/issues/{issue_number}",
        method="PATCH",
        payload={"status": status_name},
        token_env=token_env,
    )
