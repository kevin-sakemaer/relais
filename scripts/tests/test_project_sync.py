#!/usr/bin/env python3
"""Unit tests for scripts/project-sync.py."""

from __future__ import annotations

import importlib.util
import os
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
ps = _load_module("project_sync_mod", "project-sync.py")


class ProjectSyncTest(unittest.TestCase):
    def setUp(self) -> None:
        self.cfg = pc.load_pipeline_config()
        self.status_field = {
            "id": "FIELD_1",
            "name": "Status",
            "options": [
                {"id": "OPT_BACKLOG", "name": "Backlog"},
                {"id": "OPT_TODO", "name": "Ready"},
                {"id": "OPT_PROG", "name": "In progress"},
                {"id": "OPT_REV", "name": "In review"},
                {"id": "OPT_DONE", "name": "Done"},
            ],
        }
        self.resolved = ps.resolve_status_options(self.status_field, self.cfg["project"]["columns"])

    def test_alias_resolution_and_waiting_approval_fallback(self) -> None:
        self.assertEqual("Backlog", self.resolved["backlog"]["name"])
        self.assertEqual("Ready", self.resolved["todo"]["name"])
        self.assertEqual("In progress", self.resolved["in_progress"]["name"])
        self.assertEqual("In review", self.resolved["in_review"]["name"])
        # Waiting Approval is absent on default GitHub boards -> falls back to In review.
        self.assertEqual("In review", self.resolved["waiting_approval"]["name"])
        self.assertEqual("Done", self.resolved["done"]["name"])

    def test_reconcile_untriaged_issue_added_without_stage_label(self) -> None:
        issue = {"number": 5, "state": "open", "labels": []}
        act = ps.reconcile_issue(issue, [], None, self.resolved)
        self.assertTrue(act["add_to_board"])
        self.assertEqual("backlog", act["set_board_phase"])
        self.assertIsNone(act["set_stage_label"])

    def test_reconcile_board_todo_promotes_and_approves_external_issue(self) -> None:
        triage_comment = {
            "id": 1,
            "body": "<!-- relais-triage:v1 outcome=needs_approval round=0 last_comment_id=0 body_sha256=0123456789abcdef -->",
        }
        issue = {
            "number": 6,
            "state": "open",
            "labels": ["enhancement", "status/needs-approval", "stage/backlog"],
        }
        board_item = {"item_id": "ITEM_6", "option_name": "Ready"}
        act = ps.reconcile_issue(issue, [triage_comment], board_item, self.resolved)
        self.assertEqual("stage/todo", act["set_stage_label"])
        self.assertTrue(act["approve_external"])
        self.assertEqual("board_promoted_to_todo", act["reason"])

    def test_reconcile_board_backlog_reverts_early_pre_dev_stage(self) -> None:
        triage_comment = {
            "id": 1,
            "body": "<!-- relais-triage:v1 outcome=agent_ready round=0 last_comment_id=0 body_sha256=0123456789abcdef -->",
        }
        issue = {"number": 7, "state": "open", "labels": ["enhancement", "stage/grill-me"]}
        board_item = {"item_id": "ITEM_7", "option_name": "Backlog"}
        act = ps.reconcile_issue(issue, [triage_comment], board_item, self.resolved)
        # Active stage/grill-me reflects In progress back to the board.
        self.assertEqual("in_progress", act["set_board_phase"])

        issue_todo = {"number": 8, "state": "open", "labels": ["enhancement", "stage/todo"]}
        act_revert = ps.reconcile_issue(issue_todo, [triage_comment], board_item, self.resolved)
        self.assertEqual("stage/backlog", act_revert["set_stage_label"])
        self.assertEqual("board_reverted_to_backlog", act_revert["reason"])

    def test_reconcile_reflective_stages_and_closed_done(self) -> None:
        triage_comment = {
            "id": 1,
            "body": "<!-- relais-triage:v1 outcome=agent_ready round=0 last_comment_id=0 body_sha256=0123456789abcdef -->",
        }
        board_todo = {"item_id": "ITEM_1", "option_name": "Ready"}
        self.assertEqual(
            "in_progress",
            ps.reconcile_issue({"number": 1, "state": "open", "labels": ["stage/dev"]}, [triage_comment], board_todo, self.resolved)["set_board_phase"],
        )
        self.assertEqual(
            "in_review",
            ps.reconcile_issue({"number": 2, "state": "open", "labels": ["stage/review"]}, [triage_comment], board_todo, self.resolved)["set_board_phase"],
        )
        self.assertEqual(
            "waiting_approval",
            ps.reconcile_issue({"number": 3, "state": "open", "labels": ["stage/human-approval"]}, [triage_comment], board_todo, self.resolved)["set_board_phase"],
        )
        self.assertEqual(
            "done",
            ps.reconcile_issue({"number": 4, "state": "closed", "labels": []}, [], board_todo, self.resolved)["set_board_phase"],
        )

    def test_fetch_project_items_paginates_and_filters_repo(self) -> None:
        pages = [
            {
                "node": {
                    "items": {
                        "pageInfo": {"hasNextPage": True, "endCursor": "c1"},
                        "nodes": [
                            {
                                "id": "I1",
                                "fieldValueByName": {"name": "Backlog", "optionId": "OPT_BACKLOG"},
                                "content": {"number": 10, "state": "OPEN", "repository": {"nameWithOwner": "kevin-sakemaer/relais"}},
                            },
                            {
                                "id": "I_OTHER",
                                "fieldValueByName": {"name": "Backlog", "optionId": "OPT_BACKLOG"},
                                "content": {"number": 99, "state": "OPEN", "repository": {"nameWithOwner": "other/repo"}},
                            },
                        ],
                    }
                }
            },
            {
                "node": {
                    "items": {
                        "pageInfo": {"hasNextPage": False, "endCursor": None},
                        "nodes": [
                            {
                                "id": "I2",
                                "fieldValueByName": {"name": "Ready", "optionId": "OPT_TODO"},
                                "content": {"number": 11, "state": "OPEN", "repository": {"nameWithOwner": "kevin-sakemaer/relais"}},
                            }
                        ],
                    }
                }
            },
        ]
        with mock.patch.object(pc, "run_gh_graphql", side_effect=pages):
            items = ps.fetch_project_items("P1", "Status", "kevin-sakemaer/relais", "PROJECT_SYNC_TOKEN")
        self.assertEqual([10, 11], sorted(items.keys()))
        self.assertEqual("Ready", items[11]["option_name"])

    def test_sync_exits_cleanly_when_unconfigured(self) -> None:
        clean_env = {k: v for k, v in os.environ.items() if k not in {"PROJECT_SYNC_TOKEN", "RELAIS_PROJECT_TOKEN", "RELAIS_PROJECT_NUMBER"}}
        with mock.patch.dict(os.environ, clean_env, clear=True):
            rc = ps.main(["sync"])
        self.assertEqual(0, rc)


if __name__ == "__main__":
    unittest.main()
