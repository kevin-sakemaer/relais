#!/usr/bin/env python3
"""Unit tests for scripts/issue-status-sync.py and native GitHub Issue Status helpers."""

from __future__ import annotations

import importlib.util
import pathlib
import sys
import unittest
from unittest import mock

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
SCRIPTS_DIR = REPO_ROOT / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))


def _load_module(name: str, filename: str):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS_DIR / filename)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    sys.modules[name] = mod
    spec.loader.exec_module(mod)
    return mod


pc = _load_module("pipeline_common", "pipeline_common.py")
iss = _load_module("issue_status_sync_mod", "issue-status-sync.py")

TRIAGE_COMMENT = {
    "id": 1,
    "body": "<!-- relais-triage:v1 outcome=agent_ready round=0 last_comment_id=0 body_sha256=0123456789abcdef -->",
}


class IssueStatusSyncTest(unittest.TestCase):
    def setUp(self) -> None:
        self.cfg = pc.load_pipeline_config()

    def test_draft_untriaged_closed_and_terminal_issues_are_no_ops(self) -> None:
        draft = {"number": 1, "state": "open", "status": {"id": 0, "name": "Draft", "category": "backlog"}, "labels": []}
        self.assertEqual("no_op", iss.reconcile_issue_status(draft, [], self.cfg)["reason"])

        untriaged = {"number": 2, "state": "open", "status": {"id": 2, "name": "Backlog", "category": "backlog"}, "labels": []}
        self.assertEqual("no_op", iss.reconcile_issue_status(untriaged, [], self.cfg)["reason"])

        closed = {"number": 3, "state": "closed", "status": {"id": 5, "name": "Done", "category": "completed"}, "labels": ["stage/dev"]}
        self.assertEqual("no_op", iss.reconcile_issue_status(closed, [TRIAGE_COMMENT], self.cfg)["reason"])

        terminal = {"number": 4, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["duplicate"]}
        self.assertEqual("no_op", iss.reconcile_issue_status(terminal, [TRIAGE_COMMENT], self.cfg)["reason"])

    def test_triaged_backlog_and_null_status_receive_stage_backlog(self) -> None:
        backlog = {"number": 10, "state": "open", "status": {"id": 2, "name": "Backlog", "category": "backlog"}, "labels": ["bug"]}
        act = iss.reconcile_issue_status(backlog, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("stage/backlog", act["set_stage_label"])
        self.assertEqual("triaged_issue_backlog", act["reason"])

        legacy_null = {"number": 11, "state": "open", "status": None, "labels": ["enhancement"]}
        act_null = iss.reconcile_issue_status(legacy_null, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("stage/backlog", act_null["set_stage_label"])
        self.assertEqual("triaged_issue_backlog", act_null["reason"])

    def test_todo_status_promotes_and_approves_external_and_backlog_reverts_todo(self) -> None:
        ext_todo = {
            "number": 20,
            "state": "open",
            "status": {"id": 3, "name": "Todo", "category": "planned"},
            "labels": ["enhancement", "status/needs-approval", "stage/backlog"],
        }
        act = iss.reconcile_issue_status(ext_todo, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("stage/todo", act["set_stage_label"])
        self.assertTrue(act["approve_external"])
        self.assertEqual("status_promoted_to_todo", act["reason"])

        reverted = {
            "number": 21,
            "state": "open",
            "status": {"id": 2, "name": "Backlog", "category": "backlog"},
            "labels": ["enhancement", "stage/todo"],
        }
        act_rev = iss.reconcile_issue_status(reverted, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("stage/backlog", act_rev["set_stage_label"])
        self.assertEqual("status_reverted_to_backlog", act_rev["reason"])

    def test_active_stages_reflect_in_progress_and_in_review(self) -> None:
        for stage in ("stage/grill-me", "stage/ac", "stage/dev", "stage/dev-rework"):
            issue = {"number": 30, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": [stage]}
            act = iss.reconcile_issue_status(issue, [TRIAGE_COMMENT], self.cfg)
            self.assertEqual("In progress", act["set_native_status"], stage)

            already = {"number": 30, "state": "open", "status": {"id": 4, "name": "In progress", "category": "started"}, "labels": [stage]}
            self.assertEqual("no_op", iss.reconcile_issue_status(already, [TRIAGE_COMMENT], self.cfg)["reason"])

        for stage in ("stage/ci", "stage/review", "stage/criticality", "stage/human-approval", "stage/ready-to-merge"):
            issue = {"number": 31, "state": "open", "status": {"id": 4, "name": "In progress", "category": "started"}, "labels": [stage]}
            act = iss.reconcile_issue_status(issue, [TRIAGE_COMMENT], self.cfg)
            self.assertEqual("In review", act["set_native_status"], stage)

            already = {"number": 31, "state": "open", "status": {"id": 8, "name": "In review", "category": "started"}, "labels": [stage]}
            self.assertEqual("no_op", iss.reconcile_issue_status(already, [TRIAGE_COMMENT], self.cfg)["reason"])

    def test_single_issue_sync_updates_status_labels_and_posts_approval_comment(self) -> None:
        calls: list[tuple[str, str, dict | None]] = []

        def fake_gh(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            calls.append((method, endpoint, payload))
            if method == "GET" and endpoint == "repos/kevin-sakemaer/relais/issues/42":
                return {
                    "number": 42,
                    "state": "open",
                    "comments": 1,
                    "status": {"id": 3, "name": "Todo", "category": "planned"},
                    "labels": [{"name": "enhancement"}, {"name": "status/needs-approval"}, {"name": "stage/backlog"}],
                }
            if method == "GET" and endpoint.endswith("/comments?per_page=100"):
                return [TRIAGE_COMMENT]
            return {}

        with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh):
            stats = iss.sync_issue_statuses(self.cfg, issue_number=42)

        self.assertEqual(1, stats["labels_updated"])
        self.assertEqual(1, stats["approved"])
        self.assertTrue(
            any(
                m == "POST" and ep.endswith("/issues/42/labels") and set(p["labels"]) == {"stage/todo", "agent/ready"}
                for m, ep, p in calls
            )
        )
        self.assertTrue(
            any(m == "DELETE" and ep.endswith("/labels/stage%2Fbacklog") for m, ep, _ in calls)
        )
        self.assertTrue(
            any(m == "DELETE" and ep.endswith("/labels/status%2Fneeds-approval") for m, ep, _ in calls)
        )
        self.assertTrue(
            any(m == "POST" and ep.endswith("/issues/42/comments") and "Issue status was set to `Todo`" in p["body"] for m, ep, p in calls)
        )

        # Reflective status sync sends REST PATCH {"status": "In review"}.
        rev_calls: list[tuple[str, str, dict | None]] = []

        def fake_gh_rev(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            rev_calls.append((method, endpoint, payload))
            if method == "GET" and endpoint == "repos/kevin-sakemaer/relais/issues/43":
                return {
                    "number": 43,
                    "state": "open",
                    "comments": 1,
                    "status": {"id": 4, "name": "In progress", "category": "started"},
                    "labels": [{"name": "stage/review"}],
                }
            if method == "GET" and endpoint.endswith("/comments?per_page=100"):
                return [TRIAGE_COMMENT]
            return {}

        with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh_rev):
            stats_rev = iss.sync_issue_statuses(self.cfg, issue_number=43)

        self.assertEqual(1, stats_rev["status_updated"])
        self.assertTrue(
            any(m == "PATCH" and ep == "repos/kevin-sakemaer/relais/issues/43" and p == {"status": "In review"} for m, ep, p in rev_calls)
        )


if __name__ == "__main__":
    unittest.main()
