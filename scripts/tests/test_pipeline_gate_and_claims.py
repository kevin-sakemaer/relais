#!/usr/bin/env python3
"""Unit tests for pipeline actionable-work gating and stale-claim helpers."""

from __future__ import annotations

import contextlib
import datetime as dt
import importlib.util
import io
import json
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


pc = _load_module("pipeline_common_gate_test", "pipeline_common.py")
pl = _load_module("pipeline_gate_test", "pipeline.py")

SHA_A = "a" * 40


def _merge_pr_payload(
    number: int,
    mergeable_state: str = "clean",
    labels: list[str] | None = None,
) -> dict:
    return {
        "number": number,
        "state": "open",
        "draft": False,
        "body": f"Closes #{number}",
        "html_url": f"https://github.com/kevin-sakemaer/relais/pull/{number}",
        "mergeable_state": mergeable_state,
        "head": {"sha": SHA_A, "ref": f"feat/pr-{number}"},
        "labels": [{"name": lbl} for lbl in (labels or ["stage/human-approval"])],
    }


def _make_merge_api(
    pr_payloads: list[dict],
    *,
    approved: bool = False,
    rework_requested: bool = False,
):
    by_num = {int(p["number"]): p for p in pr_payloads}

    def fake(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
        if endpoint.endswith("/pulls?state=open&per_page=100"):
            return pr_payloads
        for num, pr in by_num.items():
            if endpoint == f"repos/kevin-sakemaer/relais/pulls/{num}":
                return pr
            if endpoint == f"repos/kevin-sakemaer/relais/issues/{num}":
                return {"number": num, "state": "open", "labels": pr["labels"]}
            if endpoint.endswith(f"/issues/{num}/comments?per_page=100"):
                comments = [
                    {"id": 1, "body": pc.format_review_marker("tech", SHA_A, "approved")},
                    {"id": 2, "body": pc.format_review_marker("ac", SHA_A, "approved")},
                    {"id": 3, "body": pc.format_criticality_marker(SHA_A, "critical", True)},
                ]
                if approved:
                    comments.append(
                        {
                            "id": 4,
                            "user": {"login": "kevin-sakemaer"},
                            "created_at": "2026-12-22T10:00:00Z",
                            "body": f"/approve {SHA_A[:7]}",
                        }
                    )
                if rework_requested:
                    comments.append(
                        {
                            "id": 5,
                            "user": {"login": "kevin-sakemaer"},
                            "created_at": "2026-12-22T10:05:00Z",
                            "body": "/rework Please fix edge case",
                        }
                    )
                return comments
            if endpoint.endswith(f"/pulls/{num}/reviews?per_page=100"):
                return []
            if endpoint.endswith(f"/pulls/{num}/files?per_page=100"):
                return [{"filename": "relais-core/A.kt", "status": "modified", "additions": 1, "deletions": 0}]
        if "/check-runs" in endpoint:
            return {
                "check_runs": [
                    {
                        "id": 1,
                        "name": "Verify (Tests, Architecture & Kover)",
                        "status": "completed",
                        "conclusion": "success",
                    }
                ]
            }
        return []

    return fake


class ActionableAndHasWorkTest(unittest.TestCase):
    def test_is_candidate_actionable_rules(self) -> None:
        waiting = {
            "number": 1,
            "eligible_to_merge": False,
            "human_approval": {"rework_requested": False},
            "mergeable_state": "clean",
        }
        eligible = {
            "number": 2,
            "eligible_to_merge": True,
            "human_approval": {"rework_requested": False},
            "mergeable_state": "clean",
        }
        rework = {
            "number": 3,
            "eligible_to_merge": False,
            "human_approval": {"rework_requested": True},
            "mergeable_state": "clean",
        }
        behind = {
            "number": 4,
            "eligible_to_merge": False,
            "human_approval": {"rework_requested": False},
            "mergeable_state": "behind",
        }
        dirty = {
            "number": 5,
            "eligible_to_merge": False,
            "human_approval": {"rework_requested": False},
            "mergeable_state": "dirty",
        }

        self.assertFalse(pl.is_candidate_actionable("merge", waiting))
        self.assertTrue(pl.is_candidate_actionable("merge", eligible))
        self.assertTrue(pl.is_candidate_actionable("merge", rework))
        self.assertTrue(pl.is_candidate_actionable("merge", behind))
        self.assertTrue(pl.is_candidate_actionable("merge", dirty))
        self.assertEqual(
            [2, 3, 4, 5],
            [c["number"] for c in pl.filter_actionable_candidates("merge", [waiting, eligible, rework, behind, dirty])],
        )
        # Non-merge stages treat every collected candidate as actionable.
        self.assertTrue(pl.is_candidate_actionable("dev", waiting))
        self.assertEqual(
            [1],
            [c["number"] for c in pl.filter_actionable_candidates("tech-review", [waiting])],
        )

    def test_collect_reports_actionable_count_and_supports_actionable_only(self) -> None:
        prs = [_merge_pr_payload(10, mergeable_state="clean")]
        with mock.patch.object(pl.pc, "run_gh_api", side_effect=_make_merge_api(prs, approved=False)):
            buf_all = io.StringIO()
            with contextlib.redirect_stdout(buf_all):
                rc_all = pl.main(["collect", "--stage", "merge"])
            self.assertEqual(0, rc_all)
            payload_all = json.loads(buf_all.getvalue())
            self.assertEqual(0, payload_all["actionable_count"])
            self.assertEqual(1, len(payload_all["candidates"]))

            buf_only = io.StringIO()
            with contextlib.redirect_stdout(buf_only):
                rc_only = pl.main(["collect", "--stage", "merge", "--actionable-only"])
            self.assertEqual(0, rc_only)
            payload_only = json.loads(buf_only.getvalue())
            self.assertEqual(0, payload_only["actionable_count"])
            self.assertEqual([], payload_only["candidates"])

    def test_has_work_exit_codes_for_empty_actionable_and_error(self) -> None:
        # Waiting-only merge PR -> exit 2 (empty actionable queue).
        prs_wait = [_merge_pr_payload(10, mergeable_state="clean")]
        with mock.patch.object(pl.pc, "run_gh_api", side_effect=_make_merge_api(prs_wait, approved=False)):
            buf_wait = io.StringIO()
            with contextlib.redirect_stdout(buf_wait):
                rc_wait = pl.main(["has-work", "--stage", "merge"])
            self.assertEqual(2, rc_wait)
            self.assertEqual(
                {
                    "stage": "merge",
                    "total_count": 1,
                    "actionable_count": 0,
                    "actionable_numbers": [],
                },
                json.loads(buf_wait.getvalue()),
            )

        # Approved merge PR -> exit 0 with actionable_numbers.
        prs_ready = [_merge_pr_payload(11, mergeable_state="clean")]
        with mock.patch.object(pl.pc, "run_gh_api", side_effect=_make_merge_api(prs_ready, approved=True)):
            buf_ready = io.StringIO()
            with contextlib.redirect_stdout(buf_ready):
                rc_ready = pl.main(["has-work", "--stage", "merge"])
            self.assertEqual(0, rc_ready)
            self.assertEqual(
                {
                    "stage": "merge",
                    "total_count": 1,
                    "actionable_count": 1,
                    "actionable_numbers": [11],
                },
                json.loads(buf_ready.getvalue()),
            )

        # API error -> exit 1.
        with mock.patch.object(pl.pc, "run_gh_api", side_effect=RuntimeError("boom")):
            buf_err = io.StringIO()
            with contextlib.redirect_stderr(buf_err):
                rc_err = pl.main(["has-work", "--stage", "merge"])
            self.assertEqual(1, rc_err)
            self.assertIn("ERROR: boom", buf_err.getvalue())


class StaleClaimsAndSkillGuardsTest(unittest.TestCase):
    def test_find_stale_in_progress_items_filters_correctly(self) -> None:
        now = dt.datetime(2026, 12, 22, 12, 0, 0, tzinfo=dt.timezone.utc)
        items = [
            {
                "number": 101,
                "labels": ["agent/in-progress", "stage/dev"],
                "updated_at": "2026-12-22T09:30:00Z",  # 2.5h -> stale
            },
            {
                "number": 102,
                "pull_request": {"url": "https://api.github.com/repos/x/y/pulls/102"},
                "labels": ["agent/in-progress", "stage/dev-rework"],
                "updated_at": "2026-12-22T07:00:00Z",  # 5.0h -> stale, sorted first
            },
            {
                "number": 103,
                "labels": ["agent/in-progress", "stage/dev"],
                "updated_at": "2026-12-22T11:00:00Z",  # 1.0h -> fresh
            },
            {
                "number": 104,
                "labels": ["agent/in-progress", "agent/blocked", "stage/dev"],
                "updated_at": "2026-12-22T06:00:00Z",  # blocked -> excluded
            },
            {
                "number": 105,
                "labels": ["agent/in-progress", "status/needs-human", "stage/dev"],
                "updated_at": "2026-12-22T06:00:00Z",  # needs-human -> excluded
            },
            {
                "number": 106,
                "labels": ["agent/in-progress", "stage/dev"],
                "updated_at": "not-a-timestamp",  # malformed -> safely skipped
            },
            {
                "number": 107,
                "labels": ["agent/in-progress", "stage/dev"],
            },
        ]

        stale = pl.find_stale_in_progress_items(items, now=now)
        self.assertEqual(
            [
                {"number": 102, "kind": "pull_request", "stage": "stage/dev-rework", "age_hours": 5.0},
                {"number": 101, "kind": "issue", "stage": "stage/dev", "age_hours": 2.5},
            ],
            stale,
        )

    def test_status_warns_only_when_stale_claims_exist(self) -> None:
        fresh_updated = (
            dt.datetime.now(dt.timezone.utc) - dt.timedelta(minutes=30)
        ).strftime("%Y-%m-%dT%H:%M:%SZ")
        stale_updated = (
            dt.datetime.now(dt.timezone.utc) - dt.timedelta(hours=4)
        ).strftime("%Y-%m-%dT%H:%M:%SZ")

        with mock.patch.object(
            pl.pc,
            "run_gh_api",
            return_value=[
                {"number": 50, "labels": ["stage/dev", "agent/in-progress"], "updated_at": fresh_updated},
                {"number": 52, "labels": ["enhancement", "ac/ready", "stage/backlog"], "updated_at": fresh_updated},
            ],
        ):
            buf_clean = io.StringIO()
            with contextlib.redirect_stdout(buf_clean):
                rc_clean = pl.main(["status"])
            self.assertEqual(0, rc_clean)
            self.assertIn("| `ac/ready` | 1 | #52 |", buf_clean.getvalue())
            self.assertIn("| `stage/dev` | 1 | #50 |", buf_clean.getvalue())
            self.assertNotIn("Warning: stale `agent/in-progress`", buf_clean.getvalue())

        with mock.patch.object(
            pl.pc,
            "run_gh_api",
            return_value=[
                {"number": 51, "labels": ["stage/dev", "agent/in-progress"], "updated_at": stale_updated}
            ],
        ):
            buf_stale = io.StringIO()
            with contextlib.redirect_stdout(buf_stale):
                rc_stale = pl.main(["status"])
            self.assertEqual(0, rc_stale)
            self.assertIn("Warning: stale `agent/in-progress`", buf_stale.getvalue())
            self.assertIn("#51 (stage/dev,", buf_stale.getvalue())

    def test_dev_and_bug_repro_skills_include_dirty_tree_guards(self) -> None:
        for skill in ("dev-implement", "bug-repro"):
            content = (REPO_ROOT / ".agents" / "skills" / skill / "SKILL.md").read_text(encoding="utf-8")
            self.assertIn("git status --porcelain", content)


if __name__ == "__main__":
    unittest.main()
