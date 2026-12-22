#!/usr/bin/env python3
"""Unit tests for pipeline actionable-work gating and stale-claim helpers."""

from __future__ import annotations

import contextlib
import datetime as dt
import importlib.util
import io
import json
import pathlib
import subprocess
import sys
import tempfile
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


class SyncMainTests(unittest.TestCase):
    def _git(self, cwd: pathlib.Path, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            ["git", *args],
            cwd=str(cwd),
            capture_output=True,
            text=True,
            check=True,
        )

    def _create_remote_and_clones(self, tmp_root: pathlib.Path) -> tuple[pathlib.Path, pathlib.Path, pathlib.Path]:
        remote = tmp_root / "remote.git"
        seed = tmp_root / "seed"
        clone = tmp_root / "clone"
        self._git(tmp_root, "init", "--bare", "-b", "main", str(remote))
        self._git(tmp_root, "clone", str(remote), str(seed))
        self._git(seed, "config", "user.email", "test@example.invalid")
        self._git(seed, "config", "user.name", "Test User")
        (seed / "README.md").write_text("v1\n", encoding="utf-8")
        self._git(seed, "add", "README.md")
        self._git(seed, "commit", "-m", "chore: seed")
        self._git(seed, "push", "-u", "origin", "main")
        self._git(tmp_root, "clone", str(remote), str(clone))
        self._git(clone, "config", "user.email", "test@example.invalid")
        self._git(clone, "config", "user.name", "Test User")
        return remote, seed, clone

    def test_sync_main_updates_behind_clone_switches_branch_and_fetches_tags(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _, seed, clone = self._create_remote_and_clones(pathlib.Path(tmp))
            # Advance remote main and push a tag.
            (seed / "README.md").write_text("v2\n", encoding="utf-8")
            self._git(seed, "commit", "-am", "feat: v2")
            self._git(seed, "tag", "v0.9.9")
            self._git(seed, "push", "origin", "main", "--tags")
            expected_sha = self._git(seed, "rev-parse", "HEAD").stdout.strip()

            # Switch target clone onto a feature branch before syncing.
            self._git(clone, "checkout", "-b", "feat/temp")
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                rc = pl.main(["sync-main", "--repo-root", str(clone), "--tags"])
            self.assertEqual(0, rc)
            result = json.loads(buf.getvalue())
            self.assertTrue(result["updated"])
            self.assertEqual("main", result["branch"])
            self.assertEqual(expected_sha, result["head_sha"])
            self.assertEqual("v0.9.9", self._git(clone, "tag", "-l", "v0.9.9").stdout.strip())
            self.assertEqual("main", self._git(clone, "rev-parse", "--abbrev-ref", "HEAD").stdout.strip())

            # Second sync is a clean no-op.
            buf_second = io.StringIO()
            with contextlib.redirect_stdout(buf_second):
                rc_second = pl.main(["sync-main", "--repo-root", str(clone)])
            self.assertEqual(0, rc_second)
            second = json.loads(buf_second.getvalue())
            self.assertFalse(second["updated"])
            self.assertEqual(expected_sha, second["head_sha"])

    def test_sync_main_refuses_dirty_working_tree_without_discarding_edits(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _, _, clone = self._create_remote_and_clones(pathlib.Path(tmp))
            # Tracked modification.
            readme = clone / "README.md"
            readme.write_text("local edit\n", encoding="utf-8")
            err_mod = io.StringIO()
            with contextlib.redirect_stderr(err_mod):
                rc_mod = pl.main(["sync-main", "--repo-root", str(clone)])
            self.assertEqual(1, rc_mod)
            self.assertIn("working tree is dirty", err_mod.getvalue())
            self.assertEqual("local edit\n", readme.read_text(encoding="utf-8"))

            # Revert tracked edit and test untracked file.
            self._git(clone, "checkout", "--", "README.md")
            untracked = clone / "notes.tmp"
            untracked.write_text("keep me\n", encoding="utf-8")
            err_untracked = io.StringIO()
            with contextlib.redirect_stderr(err_untracked):
                rc_untracked = pl.main(["sync-main", "--repo-root", str(clone)])
            self.assertEqual(1, rc_untracked)
            self.assertIn("working tree is dirty", err_untracked.getvalue())
            self.assertEqual("keep me\n", untracked.read_text(encoding="utf-8"))

    def test_sync_main_refuses_diverged_non_ff_main(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _, seed, clone = self._create_remote_and_clones(pathlib.Path(tmp))
            (seed / "remote.txt").write_text("remote\n", encoding="utf-8")
            self._git(seed, "add", "remote.txt")
            self._git(seed, "commit", "-m", "feat: remote")
            self._git(seed, "push", "origin", "main")

            (clone / "local.txt").write_text("local\n", encoding="utf-8")
            self._git(clone, "add", "local.txt")
            self._git(clone, "commit", "-m", "feat: local")
            local_sha = self._git(clone, "rev-parse", "HEAD").stdout.strip()

            err_buf = io.StringIO()
            with contextlib.redirect_stderr(err_buf):
                rc = pl.main(["sync-main", "--repo-root", str(clone)])
            self.assertEqual(1, rc)
            self.assertIn("--ff-only", err_buf.getvalue())
            self.assertEqual(local_sha, self._git(clone, "rev-parse", "HEAD").stdout.strip())

    def test_all_pipeline_skills_require_sync_main_before_collect(self) -> None:
        skills = (
            "issue-triage",
            "bug-repro",
            "grill-me",
            "acceptance-criteria",
            "dev-implement",
            "tech-review",
            "ac-review",
            "pr-criticality",
            "pr-merge",
            "release",
        )
        for skill in skills:
            content = (REPO_ROOT / ".agents" / "skills" / skill / "SKILL.md").read_text(encoding="utf-8")
            self.assertIn("scripts/pipeline.py sync-main", content, skill)
            sync_pos = content.index("scripts/pipeline.py sync-main")
            collect_pos = content.index(".py collect")
            self.assertLess(sync_pos, collect_pos, f"{skill}: sync-main must precede collect")


if __name__ == "__main__":
    unittest.main()
