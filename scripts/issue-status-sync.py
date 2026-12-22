#!/usr/bin/env python3
"""Bidirectional native GitHub Issue Status <-> stage/* label synchronizer for Relais.

Uses GitHub's native planning statuses on repository issues (Draft, Backlog, Todo,
In progress, In review, Done, Not planned, Duplicate) via standard REST API and
GITHUB_TOKEN — no GitHub Project v2, no PAT, and no repository secrets required.

Uses Python 3.12 standard library only and communicates via `gh api`.
"""

from __future__ import annotations

import argparse
import json
import pathlib
import sys
from typing import Any

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import pipeline_common as pc  # noqa: E402

IN_REVIEW_STAGES = frozenset(
    {
        "stage/ci",
        "stage/review",
        "stage/criticality",
        "stage/human-approval",
        "stage/ready-to-merge",
    }
)

TODO_BLOCKING_LABELS = frozenset(
    {
        "status/needs-info",
        "status/needs-decision",
        "status/needs-human",
        "agent/blocked",
    }
)


def _active_stage(labels: set[str]) -> str | None:
    for lbl in sorted(labels):
        if lbl.startswith("stage/") and lbl not in pc.LEGACY_STAGE_LABELS:
            return lbl
    return None


def _explain_todo_rejection(
    labels: set[str],
    has_triage: bool,
    active_stage: str | None,
) -> str:
    if not has_triage:
        return "Issue has not been triaged yet (`issue-triage` must complete in Backlog first)."
    blocking = sorted(labels & TODO_BLOCKING_LABELS)
    if blocking:
        formatted = ", ".join(f"`{lbl}`" for lbl in blocking)
        return f"Issue currently carries blocking/hold label(s): {formatted}."
    if active_stage == "stage/grill-me":
        return "Design clarification (`grill-me`) is still in progress in Backlog."
    if active_stage == "stage/ac":
        return (
            "Acceptance Criteria (`acceptance-criteria`) are queued in Backlog "
            "and have not added `ac/ready` yet."
        )
    if "bug" in labels and not (labels & {"bug/confirmed", "bug/skip-repro"}):
        return (
            "Bug reproduction (`bug-repro`) and Acceptance Criteria (`ac/ready`) must "
            "complete in Backlog first (or add `bug/skip-repro` to skip reproduction)."
        )
    if "bug" in labels and (labels & {"bug/confirmed", "bug/skip-repro"}):
        return "Bug is confirmed/skipped and awaiting Acceptance Criteria (`ac/ready`) in Backlog."
    if not (labels & pc.ACTIONABLE_TYPE_LABELS):
        return (
            "Issue does not have an actionable type label "
            "(`bug`, `enhancement`, `documentation`, `accessibility`, `chore`)."
        )
    return (
        "Pre-implementation preparation (`grill-me` -> `acceptance-criteria` -> `ac/ready`) "
        "must complete in Backlog first."
    )


def _has_triage_marker(comments: list[dict[str, Any]]) -> bool:
    return any(pc.parse_triage_marker(c.get("body") or "") is not None for c in comments)


def reconcile_issue_status(
    issue: dict[str, Any],
    comments: list[dict[str, Any]],
    config: dict[str, Any],
) -> dict[str, Any]:
    """Compute the deterministic sync action for one non-PR issue."""
    statuses = config["issue_statuses"]
    names = statuses["names"]
    draft_id = int(statuses["draft_id"])
    in_progress_id = int(statuses["in_progress_id"])
    in_review_id = int(statuses["in_review_id"])

    num = int(issue["number"])
    action: dict[str, Any] = {
        "issue_number": num,
        "set_native_status": None,
        "set_stage_label": None,
        "remove_labels": [],
        "approve_external": False,
        "reject_todo_reason": None,
        "reason": "no_op",
    }

    if (issue.get("state") or "open").lower() != "open" or "pull_request" in issue:
        return action

    status_id = pc.get_issue_status_id(issue)
    if status_id == draft_id:
        return action

    labels = set(pc.extract_label_names(issue))
    if labels & pc.NON_PIPELINE_TERMINAL_LABELS:
        return action

    legacy_labels = sorted(labels & pc.LEGACY_STAGE_LABELS)
    active_stage = _active_stage(labels)
    has_triage = _has_triage_marker(comments)
    has_ac_ready = pc.AC_READY_LABEL in labels
    needs_approval = "status/needs-approval" in labels
    claimed = "agent/in-progress" in labels

    # Reflective updates from active review stages -> native GitHub Issue Status.
    if active_stage in IN_REVIEW_STAGES:
        action["remove_labels"] = legacy_labels
        if status_id != in_review_id:
            action["set_native_status"] = names["in_review"]
            action["reason"] = f"reflect_{active_stage}"
        elif legacy_labels:
            action["reason"] = "cleanup_legacy_stage_labels"
        return action

    # Reflective updates when implementation is claimed or in rework -> In progress.
    if active_stage == "stage/dev-rework" or (active_stage == "stage/dev" and claimed):
        action["remove_labels"] = legacy_labels
        if status_id != in_progress_id:
            action["set_native_status"] = names["in_progress"]
            action["reason"] = f"reflect_{active_stage}"
        elif legacy_labels:
            action["reason"] = "cleanup_legacy_stage_labels"
        return action

    # Unclaimed stage/dev dragged back to Backlog clears stage/dev cleanly.
    if active_stage == "stage/dev":
        if pc.is_issue_in_backlog(issue, config):
            action["remove_labels"] = sorted({"stage/dev"} | set(legacy_labels))
            action["reason"] = "status_reverted_to_backlog"
        elif legacy_labels:
            action["remove_labels"] = legacy_labels
            action["reason"] = "cleanup_legacy_stage_labels"
        return action

    # Authoritative strict Todo gate.
    if pc.is_issue_in_todo(issue, config):
        if needs_approval and has_triage:
            if has_ac_ready and not (labels & TODO_BLOCKING_LABELS):
                action["approve_external"] = True
                action["set_stage_label"] = "stage/dev"
                action["remove_labels"] = legacy_labels
                action["reason"] = "approved_and_promoted_to_dev"
            else:
                action["approve_external"] = True
                action["set_native_status"] = names["backlog"]
                action["remove_labels"] = legacy_labels
                action["reason"] = "approved_external_returned_to_backlog"
            return action

        if has_ac_ready and not needs_approval and not (labels & TODO_BLOCKING_LABELS):
            action["set_stage_label"] = "stage/dev"
            action["remove_labels"] = legacy_labels
            action["reason"] = "ac_ready_promoted_to_dev"
            return action

        action["set_native_status"] = names["backlog"]
        action["remove_labels"] = legacy_labels
        action["reject_todo_reason"] = _explain_todo_rejection(labels, has_triage, active_stage)
        action["reason"] = "todo_gate_missing_ac_ready"
        return action

    # Backlog / other statuses: leave stage/grill-me, stage/ac, or None untouched.
    if legacy_labels:
        action["remove_labels"] = legacy_labels
        action["reason"] = "cleanup_legacy_stage_labels"
    return action


def sync_issue_statuses(
    config: dict[str, Any],
    repo: str | None = None,
    issue_number: int | None = None,
    dry_run: bool = False,
) -> dict[str, int]:
    """Run one idempotent native Issue Status <-> stage/* synchronization pass."""
    target_repo = repo or config["repo"]
    if issue_number is not None:
        fetched = pc.run_gh_api(f"repos/{target_repo}/issues/{issue_number}")
        if not isinstance(fetched, dict) or "pull_request" in fetched:
            print(f"SKIP #{issue_number}: not a repository issue")
            return {"status_updated": 0, "labels_updated": 0, "approved": 0, "skipped": 1}
        issues = [fetched]
    else:
        raw = (
            pc.run_gh_api(
                f"repos/{target_repo}/issues?state=open&per_page=100",
                paginate=True,
            )
            or []
        )
        issues = [item for item in raw if isinstance(item, dict) and "pull_request" not in item]

    stats = {
        "status_updated": 0,
        "labels_updated": 0,
        "approved": 0,
        "reverted": 0,
        "skipped": 0,
    }
    draft_id = int(config["issue_statuses"]["draft_id"])

    for issue in issues:
        num = int(issue["number"])
        if (issue.get("state") or "open").lower() != "open":
            stats["skipped"] += 1
            continue
        if pc.get_issue_status_id(issue) == draft_id:
            stats["skipped"] += 1
            continue

        comments: list[dict[str, Any]] = []
        if int(issue.get("comments", 0)) > 0:
            comments = (
                pc.run_gh_api(
                    f"repos/{target_repo}/issues/{num}/comments?per_page=100",
                    paginate=True,
                )
                or []
            )

        act = reconcile_issue_status(issue, comments, config)
        if act["reason"] == "no_op":
            continue

        # 1. Update native status FIRST so follow-up label webhooks see the settled status.
        if act["set_native_status"]:
            stats["status_updated"] += 1
            if act["reject_todo_reason"]:
                stats["reverted"] += 1
            if dry_run:
                print(
                    f"[dry-run] STATUS issue #{num} -> '{act['set_native_status']}' ({act['reason']})"
                )
            else:
                pc.set_native_issue_status(target_repo, num, act["set_native_status"])
                print(f"STATUS issue #{num} -> '{act['set_native_status']}' ({act['reason']})")

        # 2. Apply label updates after native status settles.
        live_labels = set(pc.extract_label_names(issue))
        if act["set_stage_label"]:
            stats["labels_updated"] += 1
            add_extra = ["agent/ready"] if act["approve_external"] else None
            remove_extra = ["status/needs-approval"] if act["approve_external"] else None
            if dry_run:
                extra_txt = " (approve external)" if act["approve_external"] else ""
                print(
                    f"[dry-run] LABEL issue #{num} -> {act['set_stage_label']}{extra_txt} ({act['reason']})"
                )
            else:
                pc.set_exclusive_label(
                    target_repo,
                    num,
                    live_labels,
                    "stage/",
                    act["set_stage_label"],
                    add_extra=add_extra,
                    remove_extra=remove_extra,
                )
                print(f"LABEL issue #{num} -> {act['set_stage_label']} ({act['reason']})")
        elif act["approve_external"] or act["remove_labels"]:
            stats["labels_updated"] += 1
            to_add = (
                ["agent/ready"]
                if (act["approve_external"] and "agent/ready" not in live_labels)
                else []
            )
            to_remove = sorted(
                (
                    ({"status/needs-approval"} if act["approve_external"] else set())
                    | set(act["remove_labels"])
                )
                & live_labels
            )
            if dry_run:
                extra_txt = " (approve external)" if act["approve_external"] else ""
                print(
                    f"[dry-run] LABEL issue #{num} +{to_add} -{to_remove}{extra_txt} ({act['reason']})"
                )
            else:
                if to_add:
                    pc.run_gh_api(
                        f"repos/{target_repo}/issues/{num}/labels",
                        method="POST",
                        payload={"labels": to_add},
                    )
                for lbl in to_remove:
                    pc.run_gh_api(
                        f"repos/{target_repo}/issues/{num}/labels/{pc.encode_label(lbl)}",
                        method="DELETE",
                    )
                print(f"LABEL issue #{num} +{to_add} -{to_remove} ({act['reason']})")

        # 3. Post explanatory comment for approvals or Todo-gate reverts.
        if act["approve_external"]:
            stats["approved"] += 1
            if not dry_run:
                if act["set_stage_label"] == "stage/dev":
                    body = (
                        "### Maintainer Approval via Issue Status\n\n"
                        "Issue status was set to `Todo` with `ac/ready`: removed "
                        "`status/needs-approval`, added `agent/ready`, and moved to `stage/dev`.\n\n"
                        + pc.format_stage_marker("issue_status_sync", "approved_dev")
                    )
                else:
                    body = (
                        "### Maintainer Approval via Issue Status\n\n"
                        "Approved external issue via `Todo`: removed `status/needs-approval` and "
                        "added `agent/ready`. Returned native status to `Backlog` so Acceptance "
                        "Criteria (`ac/ready`) can be prepared before moving to `Todo` for "
                        "`dev-implement`.\n\n"
                        + pc.format_stage_marker("issue_status_sync", "approved_backlog")
                    )
                pc.post_comment(target_repo, num, body)
        elif act["reject_todo_reason"] and not dry_run:
            pc.post_comment(
                target_repo,
                num,
                "### Todo Gate — Returned to Backlog\n\n"
                "Issues must carry `ac/ready` before entering `Todo` so `dev-implement` can "
                "start immediately.\n\n"
                f"**Reason:** {act['reject_todo_reason']}\n\n"
                + pc.format_stage_marker("issue_status_sync", "todo_reverted"),
            )

    print(f"issue-status-sync complete: {stats}")
    return stats


def _cmd_inspect(args: argparse.Namespace) -> int:
    config = pc.load_pipeline_config(pathlib.Path(args.config))
    repo = args.repo or config["repo"]
    statuses = pc.run_gh_api(f"repos/{repo}/planning-statuses")
    print(json.dumps(statuses, indent=2))
    return 0


def _cmd_sync(args: argparse.Namespace) -> int:
    config = pc.load_pipeline_config(pathlib.Path(args.config))
    sync_issue_statuses(
        config,
        repo=args.repo,
        issue_number=args.issue,
        dry_run=args.dry_run,
    )
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Synchronize native GitHub Issue statuses with Relais pipeline stage/* labels."
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_ins = sub.add_parser("inspect", help="List available native planning statuses for the repo.")
    p_ins.add_argument("--config", default=str(pc.DEFAULT_CONFIG_PATH))
    p_ins.add_argument("--repo", default=None)
    p_ins.set_defaults(func=_cmd_inspect)

    p_sync = sub.add_parser("sync", help="Run one idempotent status <-> label sync pass.")
    p_sync.add_argument("--config", default=str(pc.DEFAULT_CONFIG_PATH))
    p_sync.add_argument("--repo", default=None)
    p_sync.add_argument("--issue", type=int, default=None)
    p_sync.add_argument("--dry-run", action="store_true")
    p_sync.set_defaults(func=_cmd_sync)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return args.func(args)
    except (RuntimeError, ValueError, json.JSONDecodeError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
