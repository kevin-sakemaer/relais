#!/usr/bin/env python3
"""Bidirectional GitHub Project v2 <-> stage/* label synchronizer for Relais.

Keeps the maintainer's GitHub Project v2 board as the authoritative source of
truth for Backlog <-> Todo promotion while reflecting downstream delivery stages
(In Progress, In Review, Waiting Approval, Done) back onto the board.

Uses Python 3.12 standard library only and communicates via `gh api`.
Never prints or logs token values.
"""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import sys
from typing import Any

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import pipeline_common as pc  # noqa: E402

PRE_DEV_STAGES = frozenset({"stage/todo", "stage/grill-me", "stage/ac"})
IN_PROGRESS_STAGES = frozenset({"stage/grill-me", "stage/ac", "stage/dev", "stage/dev-rework"})
IN_REVIEW_STAGES = frozenset({"stage/ci", "stage/review", "stage/criticality", "stage/ready-to-merge"})

PROJECT_META_QUERY = """
query($owner: String!, $number: Int!) {
  %OWNER_FIELD%(login: $owner) {
    projectV2(number: $number) {
      id
      title
      url
      fields(first: 50) {
        nodes {
          ... on ProjectV2SingleSelectField {
            id
            name
            options {
              id
              name
            }
          }
        }
      }
    }
  }
}
"""

PROJECT_ITEMS_QUERY = """
query($projectId: ID!, $cursor: String) {
  node(id: $projectId) {
    ... on ProjectV2 {
      items(first: 100, after: $cursor) {
        pageInfo {
          hasNextPage
          endCursor
        }
        nodes {
          id
          fieldValueByName(name: %STATUS_FIELD_JSON%) {
            ... on ProjectV2ItemFieldSingleSelectValue {
              name
              optionId
            }
          }
          content {
            ... on Issue {
              number
              state
              repository {
                nameWithOwner
              }
            }
          }
        }
      }
    }
  }
}
"""

ADD_ITEM_MUTATION = """
mutation($projectId: ID!, $contentId: ID!) {
  addProjectV2ItemById(input: {projectId: $projectId, contentId: $contentId}) {
    item {
      id
    }
  }
}
"""

UPDATE_STATUS_MUTATION = """
mutation($projectId: ID!, $itemId: ID!, $fieldId: ID!, $optionId: String!) {
  updateProjectV2ItemFieldValue(
    input: {
      projectId: $projectId
      itemId: $itemId
      fieldId: $fieldId
      value: { singleSelectOptionId: $optionId }
    }
  ) {
    projectV2Item {
      id
    }
  }
}
"""


def _resolve_token_env(explicit: str | None) -> str | None:
    if explicit:
        return explicit if os.environ.get(explicit, "").strip() else None
    for candidate in ("PROJECT_SYNC_TOKEN", "RELAIS_PROJECT_TOKEN"):
        if os.environ.get(candidate, "").strip():
            return candidate
    return None


def _resolve_project_number(explicit: int | None, config: dict[str, Any]) -> int | None:
    if explicit is not None:
        return explicit if explicit > 0 else None
    env_name = config["project"].get("number_env") or "RELAIS_PROJECT_NUMBER"
    raw = os.environ.get(env_name, "").strip()
    if not raw:
        return None
    try:
        num = int(raw)
    except ValueError as exc:
        raise ValueError(f"Environment variable {env_name} must be a positive integer") from exc
    if num <= 0:
        raise ValueError(f"Environment variable {env_name} must be a positive integer")
    return num


def resolve_status_options(
    status_field: dict[str, Any],
    columns_config: dict[str, list[str]],
) -> dict[str, dict[str, str]]:
    """Map canonical pipeline phases to Project v2 single-select options via case-insensitive aliases."""
    options = status_field.get("options") or []
    by_lower: dict[str, dict[str, str]] = {}
    for opt in options:
        name = (opt.get("name") or "").strip()
        opt_id = opt.get("id") or ""
        if name and opt_id:
            by_lower[name.lower()] = {"id": opt_id, "name": name}

    resolved: dict[str, dict[str, str]] = {}
    for phase, aliases in columns_config.items():
        for alias in aliases:
            found = by_lower.get(alias.strip().lower())
            if found is not None:
                resolved[phase] = found
                break
    return resolved


def _phase_for_option_name(
    option_name: str | None,
    resolved_options: dict[str, dict[str, str]],
) -> str | None:
    if not option_name:
        return None
    lower = option_name.strip().lower()
    # Check primary phases first (prefer backlog/todo/done over waiting_approval fallback alias).
    for phase in ("backlog", "todo", "done", "in_progress", "in_review", "waiting_approval"):
        entry = resolved_options.get(phase)
        if entry and entry["name"].lower() == lower:
            return phase
    return None


def _current_stage(labels: set[str]) -> str | None:
    for lbl in sorted(labels):
        if lbl.startswith("stage/"):
            return lbl
    return None


def _has_triage_marker(comments: list[dict[str, Any]]) -> bool:
    return any(pc.parse_triage_marker(c.get("body") or "") is not None for c in comments)


def fetch_project_metadata(
    config: dict[str, Any],
    project_number: int,
    token_env: str,
) -> dict[str, Any]:
    proj_cfg = config["project"]
    owner_type = proj_cfg.get("owner_type", "user")
    owner_field = "organization" if owner_type == "organization" else "user"
    query = PROJECT_META_QUERY.replace("%OWNER_FIELD%", owner_field)
    data = pc.run_gh_graphql(
        query,
        variables={"owner": proj_cfg["owner"], "number": project_number},
        token_env=token_env,
    )
    project = (data.get(owner_field) or {}).get("projectV2")
    if not isinstance(project, dict) or not project.get("id"):
        raise RuntimeError(
            f"Project #{project_number} not found for {owner_type} '{proj_cfg['owner']}'"
        )
    status_name = (proj_cfg.get("status_field_name") or "Status").strip().lower()
    status_field: dict[str, Any] | None = None
    for node in (project.get("fields") or {}).get("nodes") or []:
        if isinstance(node, dict) and (node.get("name") or "").strip().lower() == status_name:
            status_field = node
            break
    if status_field is None:
        raise RuntimeError(
            f"Single-select field '{proj_cfg.get('status_field_name', 'Status')}' not found on project #{project_number}"
        )
    return {
        "id": project["id"],
        "title": project.get("title") or "",
        "url": project.get("url") or "",
        "status_field_id": status_field["id"],
        "status_field_name": status_field["name"],
        "status_options_raw": status_field.get("options") or [],
        "resolved_options": resolve_status_options(status_field, proj_cfg["columns"]),
    }


def fetch_project_items(
    project_id: str,
    status_field_name: str,
    repo: str,
    token_env: str,
) -> dict[int, dict[str, Any]]:
    """Fetch all Project v2 items belonging to `repo`, indexed by issue number."""
    query = PROJECT_ITEMS_QUERY.replace(
        "%STATUS_FIELD_JSON%", json.dumps(status_field_name)
    )
    cursor: str | None = None
    items_by_issue: dict[int, dict[str, Any]] = {}
    repo_lower = repo.lower()

    while True:
        data = pc.run_gh_graphql(
            query,
            variables={"projectId": project_id, "cursor": cursor},
            token_env=token_env,
        )
        items_conn = ((data.get("node") or {}).get("items")) or {}
        for node in items_conn.get("nodes") or []:
            if not isinstance(node, dict):
                continue
            content = node.get("content") or {}
            num = content.get("number")
            name_with_owner = ((content.get("repository") or {}).get("nameWithOwner") or "").lower()
            if not pc.is_strict_int(num) or name_with_owner != repo_lower:
                continue
            field_val = node.get("fieldValueByName") or {}
            items_by_issue[num] = {
                "item_id": node["id"],
                "option_name": field_val.get("name"),
                "option_id": field_val.get("optionId"),
                "state": (content.get("state") or "").upper(),
            }
        page_info = items_conn.get("pageInfo") or {}
        if not page_info.get("hasNextPage"):
            break
        cursor = page_info.get("endCursor")
        if not cursor:
            break

    return items_by_issue


def reconcile_issue(
    issue: dict[str, Any],
    comments: list[dict[str, Any]],
    board_item: dict[str, Any] | None,
    resolved_options: dict[str, dict[str, str]],
) -> dict[str, Any]:
    """Compute the deterministic sync action(s) for a single non-PR issue."""
    state = (issue.get("state") or "open").lower()
    labels = set(pc.extract_label_names(issue))
    stage = _current_stage(labels)
    triaged = _has_triage_marker(comments)
    terminal = bool(labels & pc.NON_PIPELINE_TERMINAL_LABELS)

    action: dict[str, Any] = {
        "issue_number": int(issue["number"]),
        "add_to_board": False,
        "set_board_phase": None,
        "set_stage_label": None,
        "approve_external": False,
        "reason": "no_op",
    }

    if state == "closed":
        if board_item is not None and "done" in resolved_options:
            target = resolved_options["done"]
            if (board_item.get("option_name") or "").lower() != target["name"].lower():
                action["set_board_phase"] = "done"
                action["reason"] = "closed_issue_done"
        return action

    if board_item is None:
        action["add_to_board"] = True
        if "backlog" in resolved_options:
            action["set_board_phase"] = "backlog"
        action["reason"] = "add_open_issue_to_backlog"
        # NEVER add stage/backlog before triage completes, or new_unlabeled triage is skipped.
        if triaged and stage is None and not terminal:
            action["set_stage_label"] = "stage/backlog"
        return action

    board_phase = _phase_for_option_name(board_item.get("option_name"), resolved_options)

    if not triaged:
        # Leave untriaged issues unlabeled so issue-triage picks them up cleanly.
        if board_phase is None and "backlog" in resolved_options:
            action["set_board_phase"] = "backlog"
            action["reason"] = "set_untriaged_status_backlog"
        return action

    if terminal:
        if board_phase != "backlog" and "backlog" in resolved_options and stage is None:
            action["set_board_phase"] = "backlog"
            action["reason"] = "terminal_issue_stays_backlog"
        return action

    # Reflective updates for downstream active stages take precedence over Todo/Backlog drift.
    if stage in IN_PROGRESS_STAGES:
        if "in_progress" in resolved_options:
            target = resolved_options["in_progress"]
            if (board_item.get("option_name") or "").lower() != target["name"].lower():
                action["set_board_phase"] = "in_progress"
                action["reason"] = f"reflect_{stage}"
        return action

    if stage in IN_REVIEW_STAGES:
        if "in_review" in resolved_options:
            target = resolved_options["in_review"]
            if (board_item.get("option_name") or "").lower() != target["name"].lower():
                action["set_board_phase"] = "in_review"
                action["reason"] = f"reflect_{stage}"
        return action

    if stage == "stage/human-approval":
        if "waiting_approval" in resolved_options:
            target = resolved_options["waiting_approval"]
            if (board_item.get("option_name") or "").lower() != target["name"].lower():
                action["set_board_phase"] = "waiting_approval"
                action["reason"] = "reflect_stage/human-approval"
        return action

    # Authoritative human board control between Backlog and Todo.
    if board_phase == "todo":
        if stage in (None, "stage/backlog"):
            action["set_stage_label"] = "stage/todo"
            action["reason"] = "board_promoted_to_todo"
            if "status/needs-approval" in labels:
                action["approve_external"] = True
        return action

    if board_phase == "backlog":
        if stage in PRE_DEV_STAGES:
            action["set_stage_label"] = "stage/backlog"
            action["reason"] = "board_reverted_to_backlog"
        elif stage is None:
            action["set_stage_label"] = "stage/backlog"
            action["reason"] = "triaged_issue_backlog"
        return action

    # If the card has no Status set yet, default triaged issues to backlog.
    if board_phase is None and "backlog" in resolved_options:
        action["set_board_phase"] = "backlog"
        if stage is None:
            action["set_stage_label"] = "stage/backlog"
        action["reason"] = "default_triaged_to_backlog"
    return action


def sync_project(
    config: dict[str, Any],
    project_number: int,
    token_env: str,
    dry_run: bool = False,
) -> dict[str, int]:
    """Run one full idempotent synchronization pass."""
    repo = config["repo"]
    meta = fetch_project_metadata(config, project_number, token_env)
    resolved = meta["resolved_options"]
    board_items = fetch_project_items(
        meta["id"], meta["status_field_name"], repo, token_env
    )
    open_issues = (
        pc.run_gh_api(
            f"repos/{repo}/issues?state=open&per_page=100",
            paginate=True,
            token_env=token_env,
        )
        or []
    )
    closed_issues = (
        pc.run_gh_api(
            f"repos/{repo}/issues?state=closed&sort=updated&direction=desc&per_page=50",
            token_env=token_env,
        )
        or []
    )

    stats = {"added": 0, "board_updated": 0, "labels_updated": 0, "approved": 0}
    seen: set[int] = set()
    for issue in [*open_issues, *closed_issues]:
        if "pull_request" in issue:
            continue
        num = int(issue["number"])
        if num in seen:
            continue
        seen.add(num)
        comments: list[dict[str, Any]] = []
        if (issue.get("state") or "").lower() == "open" and int(issue.get("comments", 0)) > 0:
            comments = (
                pc.run_gh_api(
                    f"repos/{repo}/issues/{num}/comments?per_page=100",
                    paginate=True,
                    token_env=token_env,
                )
                or []
            )
        board_item = board_items.get(num)
        act = reconcile_issue(issue, comments, board_item, resolved)
        if act["reason"] == "no_op":
            continue

        item_id = board_item["item_id"] if board_item else None
        if act["add_to_board"]:
            stats["added"] += 1
            if dry_run:
                print(f"[dry-run] ADD issue #{num} to Project #{project_number} ({act['reason']})")
            else:
                node_id = issue.get("node_id")
                if not node_id:
                    continue
                res = pc.run_gh_graphql(
                    ADD_ITEM_MUTATION,
                    variables={"projectId": meta["id"], "contentId": node_id},
                    token_env=token_env,
                )
                item_id = ((res.get("addProjectV2ItemById") or {}).get("item") or {}).get("id")
                print(f"ADD issue #{num} to Project #{project_number}")

        if act["set_board_phase"] and item_id and act["set_board_phase"] in resolved:
            stats["board_updated"] += 1
            opt = resolved[act["set_board_phase"]]
            if dry_run:
                print(f"[dry-run] BOARD issue #{num} -> '{opt['name']}' ({act['reason']})")
            else:
                pc.run_gh_graphql(
                    UPDATE_STATUS_MUTATION,
                    variables={
                        "projectId": meta["id"],
                        "itemId": item_id,
                        "fieldId": meta["status_field_id"],
                        "optionId": opt["id"],
                    },
                    token_env=token_env,
                )
                print(f"BOARD issue #{num} -> '{opt['name']}'")

        if act["set_stage_label"]:
            stats["labels_updated"] += 1
            live_labels = set(pc.extract_label_names(issue))
            add_extra = ["agent/ready"] if act["approve_external"] else None
            remove_extra = ["status/needs-approval"] if act["approve_external"] else None
            if dry_run:
                extra_txt = " (approve external)" if act["approve_external"] else ""
                print(f"[dry-run] LABEL issue #{num} -> {act['set_stage_label']}{extra_txt}")
            else:
                pc.set_exclusive_label(
                    repo,
                    num,
                    live_labels,
                    "stage/",
                    act["set_stage_label"],
                    add_extra=add_extra,
                    remove_extra=remove_extra,
                    token_env=token_env,
                )
                print(f"LABEL issue #{num} -> {act['set_stage_label']}")
                if act["approve_external"]:
                    stats["approved"] += 1
                    pc.post_comment(
                        repo,
                        num,
                        "### Maintainer Approval via Project Board\n\n"
                        "Promoted to `Todo` on the GitHub Project board: removed "
                        "`status/needs-approval`, added `agent/ready`, and moved to `stage/todo`.\n\n"
                        + pc.format_stage_marker("project_sync", "approved_todo"),
                        token_env=token_env,
                    )

    print(f"project-sync complete: {stats}")
    return stats


def _cmd_inspect(args: argparse.Namespace) -> int:
    config = pc.load_pipeline_config(pathlib.Path(args.config))
    token_env = _resolve_token_env(args.token_env)
    project_number = _resolve_project_number(args.project_number, config)
    if not token_env or project_number is None:
        print(
            "Project sync is not configured (set PROJECT_SYNC_TOKEN and RELAIS_PROJECT_NUMBER).",
            file=sys.stderr,
        )
        return 1
    meta = fetch_project_metadata(config, project_number, token_env)
    print(json.dumps(meta, indent=2))
    return 0


def _cmd_sync(args: argparse.Namespace) -> int:
    config = pc.load_pipeline_config(pathlib.Path(args.config))
    token_env = _resolve_token_env(args.token_env)
    project_number = _resolve_project_number(args.project_number, config)
    if not token_env or project_number is None:
        missing = []
        if not token_env:
            missing.append("PROJECT_SYNC_TOKEN")
        if project_number is None:
            missing.append(config["project"].get("number_env") or "RELAIS_PROJECT_NUMBER")
        print(f"Project sync skipped cleanly: missing {', '.join(missing)}.")
        return 0
    sync_project(config, project_number, token_env, dry_run=args.dry_run)
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Synchronize GitHub Project v2 columns with Relais pipeline stage/* labels."
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_ins = sub.add_parser("inspect", help="Inspect Project v2 Status field and alias mapping.")
    p_ins.add_argument("--config", default=str(pc.DEFAULT_CONFIG_PATH))
    p_ins.add_argument("--project-number", type=int, default=None)
    p_ins.add_argument("--token-env", default=None)
    p_ins.set_defaults(func=_cmd_inspect)

    p_sync = sub.add_parser("sync", help="Run one idempotent bidirectional sync pass.")
    p_sync.add_argument("--config", default=str(pc.DEFAULT_CONFIG_PATH))
    p_sync.add_argument("--project-number", type=int, default=None)
    p_sync.add_argument("--token-env", default=None)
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
