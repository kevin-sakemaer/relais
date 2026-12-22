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

    def test_triaged_backlog_stays_no_op_and_cleans_legacy_stage_labels(self) -> None:
        backlog = {"number": 10, "state": "open", "status": {"id": 2, "name": "Backlog", "category": "backlog"}, "labels": ["bug"]}
        self.assertEqual("no_op", iss.reconcile_issue_status(backlog, [TRIAGE_COMMENT], self.cfg)["reason"])

        legacy_null = {"number": 11, "state": "open", "status": None, "labels": ["enhancement"]}
        self.assertEqual("no_op", iss.reconcile_issue_status(legacy_null, [TRIAGE_COMMENT], self.cfg)["reason"])

        legacy_lbl = {
            "number": 12,
            "state": "open",
            "status": {"id": 2, "name": "Backlog", "category": "backlog"},
            "labels": ["enhancement", "stage/backlog", "stage/todo"],
        }
        act_clean = iss.reconcile_issue_status(legacy_lbl, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("cleanup_legacy_stage_labels", act_clean["reason"])
        self.assertEqual(["stage/backlog", "stage/todo"], act_clean["remove_labels"])
        self.assertIsNone(act_clean["set_native_status"])
        self.assertIsNone(act_clean["set_stage_label"])

    def test_todo_gate_external_approval_ac_ready_promotion_and_revert(self) -> None:
        # External without ac/ready moved to Todo -> approved and returned to Backlog for AC prep.
        ext_no_ac = {
            "number": 20,
            "state": "open",
            "status": {"id": 3, "name": "Todo", "category": "planned"},
            "labels": ["enhancement", "status/needs-approval", "stage/backlog"],
        }
        act = iss.reconcile_issue_status(ext_no_ac, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("approved_external_returned_to_backlog", act["reason"])
        self.assertTrue(act["approve_external"])
        self.assertEqual("Backlog", act["set_native_status"])
        self.assertIsNone(act["set_stage_label"])
        self.assertEqual(["stage/backlog"], act["remove_labels"])
        self.assertIsNone(act["reject_todo_reason"])

        # External WITH ac/ready moved to Todo -> approved and promoted straight to stage/dev.
        ext_ac_ready = {
            "number": 21,
            "state": "open",
            "status": {"id": 3, "name": "Todo", "category": "planned"},
            "labels": ["enhancement", "status/needs-approval", "ac/ready"],
        }
        act_ext_ready = iss.reconcile_issue_status(ext_ac_ready, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("approved_and_promoted_to_dev", act_ext_ready["reason"])
        self.assertTrue(act_ext_ready["approve_external"])
        self.assertIsNone(act_ext_ready["set_native_status"])
        self.assertEqual("stage/dev", act_ext_ready["set_stage_label"])

        # Owner ac/ready issue moved to Todo -> adds stage/dev, keeps native status Todo.
        ready_todo = {
            "number": 22,
            "state": "open",
            "status": {"id": 3, "name": "Todo", "category": "planned"},
            "labels": ["enhancement", "agent/ready", "ac/ready", "stage/backlog"],
        }
        act_ready = iss.reconcile_issue_status(ready_todo, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("ac_ready_promoted_to_dev", act_ready["reason"])
        self.assertEqual("stage/dev", act_ready["set_stage_label"])
        self.assertIsNone(act_ready["set_native_status"])

        # Unclaimed stage/dev dragged back to Backlog -> clears stage/dev cleanly.
        reverted = {
            "number": 23,
            "state": "open",
            "status": {"id": 2, "name": "Backlog", "category": "backlog"},
            "labels": ["enhancement", "ac/ready", "stage/dev"],
        }
        act_rev = iss.reconcile_issue_status(reverted, [TRIAGE_COMMENT], self.cfg)
        self.assertEqual("status_reverted_to_backlog", act_rev["reason"])
        self.assertEqual(["stage/dev"], act_rev["remove_labels"])
        self.assertIsNone(act_rev["set_stage_label"])

        # Premature Todo moves without ac/ready revert to Backlog with specific explanations.
        premature_cases = [
            ({"number": 24, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": []}, [], "not been triaged"),
            ({"number": 25, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["bug"]}, [TRIAGE_COMMENT], "bug-repro"),
            ({"number": 26, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["bug", "bug/confirmed"]}, [TRIAGE_COMMENT], "awaiting Acceptance Criteria"),
            ({"number": 27, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["enhancement", "stage/grill-me"]}, [TRIAGE_COMMENT], "grill-me"),
            ({"number": 28, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["enhancement", "stage/ac"]}, [TRIAGE_COMMENT], "acceptance-criteria"),
            ({"number": 29, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["enhancement", "ac/ready", "status/needs-info"]}, [TRIAGE_COMMENT], "status/needs-info"),
            ({"number": 30, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["good first issue"]}, [TRIAGE_COMMENT], "actionable type label"),
        ]
        for issue, comments, expected_substr in premature_cases:
            res = iss.reconcile_issue_status(issue, comments, self.cfg)
            self.assertEqual("todo_gate_missing_ac_ready", res["reason"], issue)
            self.assertEqual("Backlog", res["set_native_status"], issue)
            self.assertIn(expected_substr, res["reject_todo_reason"], issue)

    def test_backlog_prep_stays_backlog_and_active_stages_reflect_in_progress_and_in_review(self) -> None:
        # stage/grill-me and stage/ac remain in Backlog without flipping to In progress.
        for stage in ("stage/grill-me", "stage/ac"):
            issue = {"number": 30, "state": "open", "status": {"id": 2, "name": "Backlog", "category": "backlog"}, "labels": ["enhancement", stage]}
            self.assertEqual("no_op", iss.reconcile_issue_status(issue, [TRIAGE_COMMENT], self.cfg)["reason"], stage)

        # Unclaimed stage/dev in Todo stays Todo.
        unclaimed_dev = {"number": 30, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": ["enhancement", "ac/ready", "stage/dev"]}
        self.assertEqual("no_op", iss.reconcile_issue_status(unclaimed_dev, [TRIAGE_COMMENT], self.cfg)["reason"])

        # Claimed stage/dev (+ agent/in-progress) and stage/dev-rework reflect In progress.
        for lbls in (["stage/dev", "agent/in-progress"], ["stage/dev-rework"]):
            issue = {"number": 30, "state": "open", "status": {"id": 3, "name": "Todo", "category": "planned"}, "labels": lbls}
            act = iss.reconcile_issue_status(issue, [TRIAGE_COMMENT], self.cfg)
            self.assertEqual("In progress", act["set_native_status"], lbls)

            already = {"number": 30, "state": "open", "status": {"id": 4, "name": "In progress", "category": "started"}, "labels": lbls}
            self.assertEqual("no_op", iss.reconcile_issue_status(already, [TRIAGE_COMMENT], self.cfg)["reason"], lbls)

        for stage in ("stage/ci", "stage/review", "stage/criticality", "stage/human-approval", "stage/ready-to-merge"):
            issue = {"number": 31, "state": "open", "status": {"id": 4, "name": "In progress", "category": "started"}, "labels": [stage]}
            act = iss.reconcile_issue_status(issue, [TRIAGE_COMMENT], self.cfg)
            self.assertEqual("In review", act["set_native_status"], stage)

            already = {"number": 31, "state": "open", "status": {"id": 8, "name": "In review", "category": "started"}, "labels": [stage]}
            self.assertEqual("no_op", iss.reconcile_issue_status(already, [TRIAGE_COMMENT], self.cfg)["reason"], stage)

    def test_single_issue_sync_orders_status_patch_before_labels_and_comments(self) -> None:
        # Case 1: External issue without ac/ready -> PATCH Backlog FIRST, then label updates, then comment.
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

        self.assertEqual(1, stats["status_updated"])
        self.assertEqual(1, stats["labels_updated"])
        self.assertEqual(1, stats["approved"])
        self.assertEqual(0, stats["reverted"])

        patch_idx = next(i for i, (m, ep, p) in enumerate(calls) if m == "PATCH" and ep == "repos/kevin-sakemaer/relais/issues/42" and p == {"status": "Backlog"})
        post_lbl_idx = next(i for i, (m, ep, p) in enumerate(calls) if m == "POST" and ep.endswith("/issues/42/labels") and p == {"labels": ["agent/ready"]})
        del_backlog_idx = next(i for i, (m, ep, _) in enumerate(calls) if m == "DELETE" and ep.endswith("/labels/stage%2Fbacklog"))
        del_approval_idx = next(i for i, (m, ep, _) in enumerate(calls) if m == "DELETE" and ep.endswith("/labels/status%2Fneeds-approval"))
        comment_idx = next(i for i, (m, ep, p) in enumerate(calls) if m == "POST" and ep.endswith("/issues/42/comments") and "approved_backlog" in p["body"])
        self.assertLess(patch_idx, post_lbl_idx)
        self.assertLess(patch_idx, del_backlog_idx)
        self.assertLess(patch_idx, del_approval_idx)
        self.assertLess(del_approval_idx, comment_idx)

        # Case 2: Premature owner issue without ac/ready -> PATCH Backlog FIRST, then todo_reverted comment.
        rev_calls_todo: list[tuple[str, str, dict | None]] = []

        def fake_gh_todo_revert(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            rev_calls_todo.append((method, endpoint, payload))
            if method == "GET" and endpoint == "repos/kevin-sakemaer/relais/issues/44":
                return {
                    "number": 44,
                    "state": "open",
                    "comments": 1,
                    "status": {"id": 3, "name": "Todo", "category": "planned"},
                    "labels": [{"name": "enhancement"}, {"name": "agent/ready"}],
                }
            if method == "GET" and endpoint.endswith("/comments?per_page=100"):
                return [TRIAGE_COMMENT]
            return {}

        with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh_todo_revert):
            stats_revert = iss.sync_issue_statuses(self.cfg, issue_number=44)

        self.assertEqual(1, stats_revert["status_updated"])
        self.assertEqual(1, stats_revert["reverted"])
        r_patch_idx = next(i for i, (m, ep, p) in enumerate(rev_calls_todo) if m == "PATCH" and ep == "repos/kevin-sakemaer/relais/issues/44" and p == {"status": "Backlog"})
        r_comment_idx = next(i for i, (m, ep, p) in enumerate(rev_calls_todo) if m == "POST" and ep.endswith("/issues/44/comments") and "todo_reverted" in p["body"])
        self.assertLess(r_patch_idx, r_comment_idx)

        # Case 3: Reflective status sync sends REST PATCH {"status": "In review"}.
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

        # Case 4: External issue WITH ac/ready -> stays Todo, adds stage/dev + agent/ready, removes status/needs-approval.
        ext_dev_calls: list[tuple[str, str, dict | None]] = []

        def fake_gh_ext_dev(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            ext_dev_calls.append((method, endpoint, payload))
            if method == "GET" and endpoint == "repos/kevin-sakemaer/relais/issues/45":
                return {
                    "number": 45,
                    "state": "open",
                    "comments": 1,
                    "status": {"id": 3, "name": "Todo", "category": "planned"},
                    "labels": [{"name": "enhancement"}, {"name": "status/needs-approval"}, {"name": "ac/ready"}],
                }
            if method == "GET" and endpoint.endswith("/comments?per_page=100"):
                return [TRIAGE_COMMENT]
            return {}

        with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh_ext_dev):
            stats_ext_dev = iss.sync_issue_statuses(self.cfg, issue_number=45)

        self.assertEqual(0, stats_ext_dev["status_updated"])
        self.assertEqual(1, stats_ext_dev["labels_updated"])
        self.assertEqual(1, stats_ext_dev["approved"])
        self.assertTrue(
            any(
                m == "POST" and ep.endswith("/issues/45/labels") and set(p["labels"]) == {"stage/dev", "agent/ready"}
                for m, ep, p in ext_dev_calls
            )
        )
        self.assertTrue(
            any(m == "DELETE" and ep.endswith("/labels/status%2Fneeds-approval") for m, ep, _ in ext_dev_calls)
        )
        self.assertTrue(
            any(m == "POST" and ep.endswith("/issues/45/comments") and "approved_dev" in p["body"] for m, ep, p in ext_dev_calls)
        )


if __name__ == "__main__":
    unittest.main()
