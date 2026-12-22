#!/usr/bin/env python3
"""Unit tests for scripts/pipeline_common.py, scripts/pipeline.py, catalogs, and skills."""

from __future__ import annotations

import importlib.util
import json
import pathlib
import re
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
pl = _load_module("pipeline_mod", "pipeline.py")

SHA_A = "a" * 40
SHA_B = "b" * 40


class PipelineCatalogAndSkillsTest(unittest.TestCase):
    def test_pipeline_labels_disjoint_from_triage_and_valid(self) -> None:
        triage = pc.load_triage_labels()
        pipeline = pc.load_pipeline_labels()
        self.assertEqual(32, len(triage))
        self.assertEqual(18, len(pipeline))
        self.assertEqual(set(), set(triage.keys()) & set(pipeline.keys()))
        merged = pc.load_all_labels()
        self.assertEqual(50, len(merged))

        for name in (*pc.STAGE_LABELS, pc.AC_READY_LABEL, *pc.REPRO_LABELS, *pc.RISK_LABELS, "status/needs-human-approval"):
            self.assertIn(name, pipeline)
        for deprecated in ("stage/backlog", "stage/todo"):
            self.assertNotIn(deprecated, pipeline)

    def test_pipeline_config_valid_and_matches_approved_limits(self) -> None:
        cfg = pc.load_pipeline_config()
        self.assertEqual(5, cfg["limits"]["max_grill_me_rounds"])
        self.assertEqual(5, cfg["limits"]["max_dev_iterations"])
        self.assertEqual(3, cfg["limits"]["max_ci_retries"])
        self.assertEqual(2, cfg["limits"]["max_repro_needs_info_rounds"])
        self.assertTrue(cfg["limits"]["reproduce_external_bugs"])
        self.assertTrue(cfg["criticality"]["auto_merge_non_critical"])
        self.assertTrue(cfg["criticality"]["critical_on_existing_test_change"])

    def test_all_eight_new_skills_have_valid_frontmatter_and_english_invariants(self) -> None:
        expected_skills = (
            "bug-repro",
            "grill-me",
            "acceptance-criteria",
            "dev-implement",
            "tech-review",
            "ac-review",
            "pr-criticality",
            "pr-merge",
        )
        for skill in expected_skills:
            path = REPO_ROOT / ".agents" / "skills" / skill / "SKILL.md"
            self.assertTrue(path.is_file(), f"Missing skill file: {path}")
            content = path.read_text(encoding="utf-8")
            match = re.match(r"^---\n(.*?)\n---\n", content, re.DOTALL)
            self.assertIsNotNone(match, f"Invalid frontmatter in {skill}")
            front = match.group(1)
            self.assertIn(f"name: {skill}", front)
            self.assertIn("description:", front)
            self.assertIn("scripts/pipeline.py", content)


class PipelineSelectionAndValidationTest(unittest.TestCase):
    def setUp(self) -> None:
        self.cfg = pc.load_pipeline_config()

    def _triage_comment(self, cid: int = 1, sha: str = "0123456789abcdef") -> dict:
        return {
            "id": cid,
            "user": {"login": "kevin-sakemaer"},
            "body": f"### Automated Triage\n<!-- relais-triage:v1 outcome=agent_ready round=0 last_comment_id=0 body_sha256={sha} -->",
        }

    def test_bug_repro_selection_in_backlog_and_preserves_external_approval(self) -> None:
        backlog_status = {"id": 2, "name": "Backlog", "category": "backlog"}
        todo_status = {"id": 3, "name": "Todo", "category": "planned"}
        draft_status = {"id": 0, "name": "Draft", "category": "backlog"}

        bug_backlog_ext = {
            "number": 10,
            "title": "External bug",
            "body": "Repro steps",
            "status": backlog_status,
            "labels": ["bug", "priority/p1-high", "status/needs-approval", "stage/backlog"],
            "user": {"login": "alice"},
        }
        bug_backlog_owner = {
            "number": 11,
            "title": "Owner bug",
            "body": "Repro steps",
            "status": backlog_status,
            "labels": ["bug", "priority/p2-normal", "agent/ready", "stage/todo"],
            "user": {"login": "kevin-sakemaer"},
        }
        bug_todo = {
            "number": 12,
            "title": "Todo bug",
            "body": "Should be ignored outside Backlog",
            "status": todo_status,
            "labels": ["bug", "agent/ready"],
            "user": {"login": "kevin-sakemaer"},
        }
        bug_draft = {
            "number": 13,
            "title": "Draft bug",
            "body": "Draft",
            "status": draft_status,
            "labels": ["bug"],
            "user": {"login": "kevin-sakemaer"},
        }
        bug_ac_ready = {
            "number": 14,
            "title": "AC ready bug",
            "body": "Done",
            "status": backlog_status,
            "labels": ["bug", "ac/ready"],
            "user": {"login": "kevin-sakemaer"},
        }
        untriaged_bug = {
            "number": 15,
            "title": "Untriaged bug",
            "body": "No marker",
            "status": backlog_status,
            "labels": ["bug"],
            "user": {"login": "alice"},
        }
        confirmed_bug = {
            "number": 16,
            "title": "Already confirmed",
            "body": "Done",
            "status": backlog_status,
            "labels": ["bug", "bug/confirmed"],
            "user": {"login": "alice"},
        }
        dev_bug = {
            "number": 17,
            "title": "In dev",
            "body": "Active",
            "status": backlog_status,
            "labels": ["bug", "stage/dev"],
            "user": {"login": "kevin-sakemaer"},
        }
        comments = {
            10: [self._triage_comment(1)],
            11: [self._triage_comment(2)],
            12: [self._triage_comment(3)],
            13: [self._triage_comment(4)],
            14: [self._triage_comment(5)],
            15: [],
            16: [self._triage_comment(6)],
            17: [self._triage_comment(7)],
        }
        cands = pl.select_bug_repro_candidates(
            [bug_backlog_ext, bug_backlog_owner, bug_todo, bug_draft, bug_ac_ready, untriaged_bug, confirmed_bug, dev_bug],
            comments,
            self.cfg,
        )
        self.assertEqual([10, 11], [c["number"] for c in cands])

        # Respect reproduce_external_bugs=False when flipped.
        strict_cfg = json.loads(json.dumps(self.cfg))
        strict_cfg["limits"]["reproduce_external_bugs"] = False
        cands_strict = pl.select_bug_repro_candidates([bug_backlog_ext, bug_backlog_owner], comments, strict_cfg)
        self.assertEqual([11], [c["number"] for c in cands_strict])

        # apply_stage_plan MUST preserve status/needs-approval across all bug-repro outcomes.
        sha = pc.compute_body_sha256("External bug", "Repro steps")
        for outcome in ("confirmed", "needs_info", "unreproducible", "already_fixed", "needs_human"):
            calls: list[tuple[str, str, dict | None]] = []

            def fake_gh(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
                calls.append((method, endpoint, payload))
                if method == "GET" and endpoint == "repos/kevin-sakemaer/relais/issues/10":
                    return {
                        "number": 10,
                        "state": "open",
                        "status": backlog_status,
                        "labels": [{"name": "bug"}, {"name": "status/needs-approval"}],
                    }
                return {}

            dec = {
                "number": 10,
                "reason": "bug_repro_initial",
                "previous_round": 0,
                "latest_comment_id": 1,
                "body_sha256": sha,
                "outcome": outcome,
                "summary": "Repro summary",
                "reproduction_evidence": "Failing test",
                "questions": ["Which OS?"],
                "escalation_reason": "Hardware only",
            }
            with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh):
                pl.apply_stage_plan("kevin-sakemaer/relais", "bug-repro", {"schema_version": 1, "decisions": [dec]}, self.cfg)
            self.assertFalse(
                any(m == "DELETE" and "status%2Fneeds-approval" in ep for m, ep, _ in calls),
                f"status/needs-approval was stripped on outcome={outcome}",
            )
            self.assertFalse(
                any(m == "PATCH" for m, _, _ in calls),
                f"native status unexpectedly changed on outcome={outcome}",
            )

    def test_bug_repro_needs_info_recollects_on_reply_and_caps_at_two_rounds(self) -> None:
        sha = pc.compute_body_sha256("Crash", "Old body")
        marker = pc.format_stage_marker("bug_repro", "needs_info", round=1, last_comment_id=10, body_sha256=sha)
        issue = {
            "number": 20,
            "title": "Crash",
            "body": "Old body",
            "status": {"id": 2, "name": "Backlog", "category": "backlog"},
            "labels": ["bug", "status/needs-info", "stage/backlog"],
            "user": {"login": "alice"},
        }
        comments = {
            20: [
                self._triage_comment(1, sha),
                {"id": 10, "user": {"login": "kevin-sakemaer"}, "body": f"Need logs\n{marker}"},
                {"id": 11, "user": {"login": "alice"}, "body": "Here are the steps on Linux."},
            ]
        }
        cands = pl.select_bug_repro_candidates([issue], comments, self.cfg)
        self.assertEqual(1, len(cands))
        self.assertEqual("bug_repro_needs_info_updated", cands[0]["reason"])
        self.assertEqual(1, cands[0]["previous_round"])

        # Round limit = 2 rejects a third needs_info decision.
        plan_bad = {
            "schema_version": 1,
            "decisions": [
                {
                    "number": 20,
                    "reason": "bug_repro_needs_info_updated",
                    "previous_round": 2,
                    "latest_comment_id": 11,
                    "body_sha256": sha,
                    "outcome": "needs_info",
                    "questions": ["Still need version?"],
                }
            ],
        }
        errs = pl.validate_stage_plan("bug-repro", plan_bad, self.cfg, REPO_ROOT)
        self.assertTrue(any("round limit (2) reached" in e for e in errs))

    def test_grill_me_runs_in_backlog_for_non_bug_actionable_types_without_in_progress(self) -> None:
        backlog_status = {"id": 2, "name": "Backlog", "category": "backlog"}
        todo_status = {"id": 3, "name": "Todo", "category": "planned"}
        draft_status = {"id": 0, "name": "Draft", "category": "backlog"}
        sha = pc.compute_body_sha256("Feature", "Add widget")
        marker = pc.format_stage_marker("grill_me", "waiting", round=1, last_comment_id=10, body_sha256=sha)

        bug_backlog = {"number": 1, "title": "Bug", "body": "", "status": backlog_status, "labels": ["bug"]}
        feat_backlog = {"number": 2, "title": "Feat", "body": "", "status": backlog_status, "labels": ["enhancement", "stage/backlog"]}
        doc_backlog = {"number": 3, "title": "Doc", "body": "", "status": backlog_status, "labels": ["documentation"]}
        a11y_backlog = {"number": 4, "title": "A11y", "body": "", "status": backlog_status, "labels": ["accessibility"]}
        chore_backlog = {"number": 5, "title": "Chore", "body": "", "status": backlog_status, "labels": ["chore"]}
        ext_backlog = {"number": 6, "title": "Ext", "body": "", "status": backlog_status, "labels": ["enhancement", "status/needs-approval"]}
        decision_backlog = {"number": 7, "title": "Decision", "body": "", "status": backlog_status, "labels": ["enhancement", "status/needs-decision"]}
        ac_ready_backlog = {"number": 8, "title": "Ready", "body": "", "status": backlog_status, "labels": ["enhancement", "ac/ready"]}
        feat_todo = {"number": 9, "title": "Todo", "body": "", "status": todo_status, "labels": ["enhancement"]}
        feat_draft = {"number": 10, "title": "Draft", "body": "", "status": draft_status, "labels": ["enhancement"]}
        untriaged_feat = {"number": 11, "title": "Untriaged", "body": "", "status": backlog_status, "labels": ["enhancement"]}
        feat_wait_third_party = {"number": 12, "title": "Feature", "body": "Add widget", "status": backlog_status, "labels": ["enhancement", "stage/grill-me"]}
        feat_wait_owner = {"number": 13, "title": "Feature", "body": "Add widget", "status": backlog_status, "labels": ["enhancement", "stage/grill-me"]}
        feat_stage_ac = {"number": 14, "title": "In AC", "body": "", "status": backlog_status, "labels": ["enhancement", "stage/ac"]}

        comments = {
            i: [self._triage_comment(i)]
            for i in (1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 14)
        }
        comments[11] = []
        comments[12] = [
            self._triage_comment(12, sha),
            {"id": 10, "user": {"login": "kevin-sakemaer"}, "body": f"Q?\n{marker}"},
            {"id": 11, "user": {"login": "random-user"}, "body": "My opinion"},
        ]
        comments[13] = [
            self._triage_comment(13, sha),
            {"id": 10, "user": {"login": "kevin-sakemaer"}, "body": f"Q?\n{marker}"},
            {"id": 12, "user": {"login": "kevin-sakemaer"}, "body": "Go with option A."},
        ]
        cands = pl.select_grill_me_candidates(
            [
                bug_backlog, feat_backlog, doc_backlog, a11y_backlog, chore_backlog,
                ext_backlog, decision_backlog, ac_ready_backlog, feat_todo, feat_draft,
                untriaged_feat, feat_wait_third_party, feat_wait_owner, feat_stage_ac,
            ],
            comments,
            self.cfg,
        )
        self.assertEqual([2, 3, 4, 5, 13], [c["number"] for c in cands])
        self.assertEqual("grill_me_initial", cands[0]["reason"])
        self.assertEqual("grill_me_owner_replied", cands[-1]["reason"])

        # Round 5 limit enforcement.
        plan_cap = {
            "schema_version": 1,
            "decisions": [
                {
                    "number": 13,
                    "reason": "grill_me_owner_replied",
                    "previous_round": 5,
                    "latest_comment_id": 12,
                    "body_sha256": sha,
                    "outcome": "waiting",
                    "questions": ["One more?"],
                }
            ],
        }
        errs = pl.validate_stage_plan("grill-me", plan_cap, self.cfg, REPO_ROOT)
        self.assertTrue(any("round limit (5) reached" in e for e in errs))

        # apply_stage_plan transitions waiting -> stage/grill-me and done -> stage/ac WITHOUT PATCHing native status.
        for outcome, expected_stage in (("waiting", "stage/grill-me"), ("done", "stage/ac")):
            calls: list[tuple[str, str, dict | None]] = []

            def fake_gh(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
                calls.append((method, endpoint, payload))
                if method == "GET" and endpoint == "repos/kevin-sakemaer/relais/issues/2":
                    return {
                        "number": 2,
                        "state": "open",
                        "status": backlog_status,
                        "labels": [{"name": "enhancement"}, {"name": "agent/ready"}],
                    }
                return {}

            dec = {
                "number": 2,
                "reason": "grill_me_initial",
                "previous_round": 0,
                "latest_comment_id": 2,
                "body_sha256": pc.compute_body_sha256("Feat", ""),
                "outcome": outcome,
                "questions": ["Scope?"],
                "decisions_summary": ["Option A"],
            }
            with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh):
                pl.apply_stage_plan("kevin-sakemaer/relais", "grill-me", {"schema_version": 1, "decisions": [dec]}, self.cfg)
            self.assertTrue(any(m == "POST" and ep.endswith("/labels") and p == {"labels": [expected_stage]} for m, ep, p in calls))
            self.assertFalse(any(m == "PATCH" for m, _, _ in calls))

    def test_ac_runs_in_backlog_checks_paths_and_marks_ac_ready(self) -> None:
        backlog_status = {"id": 2, "name": "Backlog", "category": "backlog"}
        todo_status = {"id": 3, "name": "Todo", "category": "planned"}
        draft_status = {"id": 0, "name": "Draft", "category": "backlog"}

        feat_ac = {"number": 5, "title": "Feat", "body": "", "status": backlog_status, "labels": ["enhancement", "stage/ac"]}
        bug_confirmed = {"number": 6, "title": "Bug", "body": "", "status": backlog_status, "labels": ["bug", "bug/confirmed", "stage/backlog"]}
        bug_skipped = {"number": 7, "title": "Bug", "body": "", "status": backlog_status, "labels": ["bug", "bug/skip-repro"]}
        bug_unconfirmed = {"number": 8, "title": "Bug", "body": "", "status": backlog_status, "labels": ["bug"]}
        bug_ext_confirmed = {"number": 9, "title": "ExtBug", "body": "", "status": backlog_status, "labels": ["bug", "bug/confirmed", "status/needs-approval"]}
        already_ready = {"number": 10, "title": "Ready", "body": "", "status": backlog_status, "labels": ["enhancement", "stage/ac", "ac/ready"]}
        untriaged_ac = {"number": 11, "title": "Untriaged", "body": "", "status": backlog_status, "labels": ["enhancement", "stage/ac"]}
        todo_ac = {"number": 12, "title": "Todo", "body": "", "status": todo_status, "labels": ["enhancement", "stage/ac"]}
        draft_ac = {"number": 13, "title": "Draft", "body": "", "status": draft_status, "labels": ["enhancement", "stage/ac"]}
        comments = {i: [self._triage_comment(i)] for i in (5, 6, 7, 8, 9, 10, 12, 13)}
        comments[11] = []

        cands = pl.select_ac_candidates(
            [feat_ac, bug_confirmed, bug_skipped, bug_unconfirmed, bug_ext_confirmed, already_ready, untriaged_ac, todo_ac, draft_ac],
            comments,
            self.cfg,
        )
        self.assertEqual([5, 6, 7], [c["number"] for c in cands])
        self.assertEqual("ac_after_grill_me", cands[0]["reason"])
        self.assertEqual("ac_bug_direct", cands[1]["reason"])

        bad_plan = {
            "schema_version": 1,
            "decisions": [
                {
                    "number": 6,
                    "reason": "ac_bug_direct",
                    "body_sha256": pc.compute_body_sha256("Bug", ""),
                    "outcome": "done",
                    "problem": "Fix issue",
                    "impacted_modules": ["scripts"],
                    "candidate_files": ["../etc/passwd", "scripts/does_not_exist.py"],
                    "acceptance_criteria": ["AC-1"],
                    "verification_commands": ["python3 -m unittest"],
                }
            ],
        }
        errs = pl.validate_stage_plan("ac", bad_plan, self.cfg, REPO_ROOT)
        self.assertTrue(any("escapes repo root" in e for e in errs))
        self.assertTrue(any("does not exist" in e for e in errs))

        # apply_stage_plan clears stage/ac and adds ac/ready WITHOUT setting stage/dev or PATCHing native status.
        calls: list[tuple[str, str, dict | None]] = []

        def fake_gh(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            calls.append((method, endpoint, payload))
            if method == "GET" and endpoint == "repos/kevin-sakemaer/relais/issues/5":
                return {
                    "number": 5,
                    "state": "open",
                    "status": backlog_status,
                    "labels": [{"name": "enhancement"}, {"name": "stage/ac"}],
                }
            return {}

        good_plan = {
            "schema_version": 1,
            "decisions": [
                {
                    "number": 5,
                    "reason": "ac_after_grill_me",
                    "body_sha256": pc.compute_body_sha256("Feat", ""),
                    "outcome": "done",
                    "problem": "Add feature cleanly",
                    "impacted_modules": ["scripts"],
                    "candidate_files": ["scripts/pipeline.py"],
                    "acceptance_criteria": ["AC-1"],
                    "verification_commands": ["python3 -m unittest"],
                }
            ],
        }
        with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh):
            pl.apply_stage_plan("kevin-sakemaer/relais", "ac", good_plan, self.cfg)
        self.assertTrue(any(m == "POST" and ep.endswith("/labels") and p == {"labels": ["ac/ready"]} for m, ep, p in calls))
        self.assertTrue(any(m == "DELETE" and ep.endswith("/labels/stage%2Fac") for m, ep, _ in calls))
        self.assertFalse(any(m == "POST" and p and "stage/dev" in (p.get("labels") or []) for m, _, p in calls))
        self.assertFalse(any(m == "PATCH" for m, _, _ in calls))

    def test_dev_selection_and_status_reflection_rules(self) -> None:
        backlog_status = {"id": 2, "name": "Backlog", "category": "backlog"}
        todo_status = {"id": 3, "name": "Todo", "category": "planned"}
        draft_status = {"id": 0, "name": "Draft", "category": "backlog"}

        stage_dev = {"number": 50, "title": "StageDev", "body": "", "status": todo_status, "labels": ["enhancement", "ac/ready", "stage/dev"]}
        todo_ac_ready = {"number": 51, "title": "TodoReady", "body": "", "status": todo_status, "labels": ["enhancement", "ac/ready"]}
        backlog_ac_ready = {"number": 52, "title": "BacklogReady", "body": "", "status": backlog_status, "labels": ["enhancement", "ac/ready"]}
        todo_not_ready = {"number": 53, "title": "TodoNoAC", "body": "", "status": todo_status, "labels": ["enhancement"]}
        todo_draft = {"number": 54, "title": "Draft", "body": "", "status": draft_status, "labels": ["enhancement", "ac/ready", "stage/dev"]}
        todo_needs_approval = {"number": 55, "title": "Ext", "body": "", "status": todo_status, "labels": ["enhancement", "ac/ready", "status/needs-approval"]}

        cands = pl.select_dev_candidates(
            [stage_dev, todo_ac_ready, backlog_ac_ready, todo_not_ready, todo_draft, todo_needs_approval],
            [],
            {},
            {},
            self.cfg,
        )
        self.assertEqual([50, 51], [c["number"] for c in cands])

        # _sync_native_status_for_stage maps only stage/dev-rework to In progress (and review stages to In review).
        patch_calls: list[tuple[str, str, dict | None]] = []

        def fake_patch(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            patch_calls.append((method, endpoint, payload))
            return {}

        with mock.patch.object(pc, "run_gh_api", side_effect=fake_patch):
            for untouched in ("stage/grill-me", "stage/ac", "stage/dev"):
                pl._sync_native_status_for_stage(
                    "kevin-sakemaer/relais", 60, {"status": backlog_status}, untouched, self.cfg
                )
            self.assertEqual([], patch_calls)

            pl._sync_native_status_for_stage(
                "kevin-sakemaer/relais", 60, {"status": todo_status}, "stage/dev-rework", self.cfg
            )
            pl._sync_native_status_for_stage(
                "kevin-sakemaer/relais", 61, {"status": {"id": 4, "name": "In progress", "category": "started"}}, "stage/review", self.cfg
            )
        self.assertEqual(
            [
                ("PATCH", "repos/kevin-sakemaer/relais/issues/60", {"status": "In progress"}),
                ("PATCH", "repos/kevin-sakemaer/relais/issues/61", {"status": "In review"}),
            ],
            patch_calls,
        )

    def test_criticality_hard_triggers_and_downgrade_protection(self) -> None:
        # Glob matches both root and nested AndroidManifest.xml.
        self.assertTrue(pc.matches_glob_pattern("AndroidManifest.xml", "**/AndroidManifest.xml"))
        self.assertTrue(pc.matches_glob_pattern("app/src/main/AndroidManifest.xml", "**/AndroidManifest.xml"))

        cases = [
            ([{"filename": "relais-core/src/Vault.kt", "status": "added", "additions": 1, "deletions": 0}], []),
            ([{"filename": "reticulum-core/src/Packet.kt", "status": "modified", "additions": 1, "deletions": 0}], []),
            ([{"filename": "relais-lxst/src/LxstCallEngine.kt", "status": "modified", "additions": 1, "deletions": 0}], []),
            ([{"filename": "app/src/main/AndroidManifest.xml", "status": "modified", "additions": 1, "deletions": 0}], []),
            ([{"filename": "app/src/main/kotlin/RelaisDatabaseSchema.kt", "status": "modified", "additions": 1, "deletions": 0}], []),
            ([{"filename": ".github/workflows/ci.yml", "status": "modified", "additions": 1, "deletions": 0}], []),
            ([{"filename": "scripts/tests/test_issue_triage.py", "status": "modified", "additions": 1, "deletions": 1}], []),
            ([{"filename": "docs/a.md", "status": "added", "additions": 501, "deletions": 0}], []),
            ([{"filename": f"docs/f{i}.md", "status": "added", "additions": 1, "deletions": 0} for i in range(16)], []),
            ([
                {"filename": "app/A.kt", "status": "added", "additions": 1, "deletions": 0},
                {"filename": "desktop/B.kt", "status": "added", "additions": 1, "deletions": 0},
                {"filename": "relais-shared/C.kt", "status": "added", "additions": 1, "deletions": 0},
            ], []),
            ([{"filename": "docs/note.md", "status": "added", "additions": 1, "deletions": 0}], ["priority/p0-critical"]),
        ]
        for files, issue_labels in cases:
            triggers = pc.compute_hard_critical_triggers(files, issue_labels, self.cfg)
            self.assertTrue(triggers, f"Expected hard trigger for {files} / {issue_labels}")

        # Pure doc addition with no triggers stays non-critical.
        clean = pc.compute_hard_critical_triggers(
            [{"filename": "docs/guide.md", "status": "added", "additions": 20, "deletions": 0}],
            ["documentation", "priority/p3-low"],
            self.cfg,
        )
        self.assertEqual([], clean)

        # Validator rejects downgrading a hard-triggered PR below critical.
        plan_downgrade = {
            "schema_version": 1,
            "decisions": [
                {
                    "number": 70,
                    "reason": "criticality_assessment_required",
                    "head_sha": SHA_A,
                    "outcome": "assessed",
                    "risk_level": "medium",
                    "requires_human": False,
                    "hard_critical_triggers": ["existing_test_changed:scripts/tests/test_issue_triage.py"],
                    "rationale": "Looks fine",
                }
            ],
        }
        errs = pl.validate_stage_plan("criticality", plan_downgrade, self.cfg, REPO_ROOT)
        self.assertTrue(any("must be 'critical'" in e for e in errs))
        self.assertTrue(any("requires_human=true" in e for e in errs))

        # AI may freely escalate a clean PR to high/critical.
        plan_escalate = {
            "schema_version": 1,
            "decisions": [
                {
                    "number": 71,
                    "reason": "criticality_assessment_required",
                    "head_sha": SHA_A,
                    "outcome": "assessed",
                    "risk_level": "high",
                    "requires_human": True,
                    "hard_critical_triggers": [],
                    "rationale": "Subtle concurrency change warrants human sign-off.",
                }
            ],
        }
        self.assertEqual([], pl.validate_stage_plan("criticality", plan_escalate, self.cfg, REPO_ROOT))

    def test_ci_evaluation_and_human_approval_sha_locking(self) -> None:
        # Green required + absent conditional => green.
        ci_ok = pc.evaluate_ci_status(
            [{"id": 1, "name": "Verify (Tests, Architecture & Kover)", "status": "completed", "conclusion": "success"}],
            self.cfg,
        )
        self.assertEqual("green", ci_ok["state"])

        # Failed conditional => failed.
        ci_fail = pc.evaluate_ci_status(
            [
                {"id": 1, "name": "Verify (Tests, Architecture & Kover)", "status": "completed", "conclusion": "success"},
                {"id": 2, "name": "Protocol Interop (RNS 1.6.2 · LXMF 1.3.2 · LXST 0.6.2)", "status": "completed", "conclusion": "failure"},
            ],
            self.cfg,
        )
        self.assertEqual("failed", ci_fail["state"])

        # Pending required => pending.
        ci_pending = pc.evaluate_ci_status(
            [{"id": 1, "name": "Verify (Tests, Architecture & Kover)", "status": "in_progress", "conclusion": None}],
            self.cfg,
        )
        self.assertEqual("pending", ci_pending["state"])

        # Owner /approve <short_sha> passes.
        ap = pc.evaluate_human_approval(
            [{"id": 1, "user": {"login": "kevin-sakemaer"}, "created_at": "2026-12-19T10:00:00Z", "body": f"/approve {SHA_A[:7]}"}],
            [],
            SHA_A,
            "kevin-sakemaer",
        )
        self.assertTrue(ap["approved"])

        # Non-owner rejected.
        ap_non = pc.evaluate_human_approval(
            [{"id": 1, "user": {"login": "bob"}, "created_at": "2026-12-19T10:00:00Z", "body": f"/approve {SHA_A[:7]}"}],
            [],
            SHA_A,
            "kevin-sakemaer",
        )
        self.assertFalse(ap_non["approved"])

        # Stale SHA rejected.
        ap_stale = pc.evaluate_human_approval(
            [{"id": 1, "user": {"login": "kevin-sakemaer"}, "created_at": "2026-12-19T10:00:00Z", "body": f"/approve {SHA_A[:7]}"}],
            [],
            SHA_B,
            "kevin-sakemaer",
        )
        self.assertFalse(ap_stale["approved"])

        # Bot automation comment ignored even if authored by owner login.
        ap_bot = pc.evaluate_human_approval(
            [{"id": 1, "user": {"login": "kevin-sakemaer"}, "created_at": "2026-12-19T10:00:00Z", "body": f"/approve {SHA_A[:7]}\n<!-- relais-stage:v1 stage=criticality status=done -->"}],
            [],
            SHA_A,
            "kevin-sakemaer",
        )
        self.assertFalse(ap_bot["approved"])

        # GitHub APPROVED review on exact commit_id accepted.
        ap_rev = pc.evaluate_human_approval(
            [],
            [{"id": 5, "user": {"login": "kevin-sakemaer"}, "state": "APPROVED", "commit_id": SHA_A, "submitted_at": "2026-12-19T10:00:00Z"}],
            SHA_A,
            "kevin-sakemaer",
        )
        self.assertTrue(ap_rev["approved"])

        # Later /rework overrides earlier /approve.
        ap_rework = pc.evaluate_human_approval(
            [
                {"id": 1, "user": {"login": "kevin-sakemaer"}, "created_at": "2026-12-19T10:00:00Z", "body": f"/approve {SHA_A[:7]}"},
                {"id": 2, "user": {"login": "kevin-sakemaer"}, "created_at": "2026-12-19T10:05:00Z", "body": "/rework Please add edge case check"},
            ],
            [],
            SHA_A,
            "kevin-sakemaer",
        )
        self.assertFalse(ap_rework["approved"])
        self.assertTrue(ap_rework["rework_requested"])


class PipelineApplyAndMergeTest(unittest.TestCase):
    def setUp(self) -> None:
        self.cfg = pc.load_pipeline_config()

    def test_dual_review_join_same_sha_and_five_iteration_cap(self) -> None:
        calls: list[tuple[str, str, dict | None]] = []
        comments_state: list[dict] = []

        def fake_gh(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            calls.append((method, endpoint, payload))
            if endpoint == "repos/kevin-sakemaer/relais/pulls/80":
                return {"number": 80, "state": "open", "draft": False, "body": "Closes #8", "head": {"sha": SHA_A}, "labels": [{"name": "stage/review"}]}
            if endpoint == "repos/kevin-sakemaer/relais/issues/80":
                return {"number": 80, "state": "open", "labels": [{"name": "stage/review"}]}
            if endpoint == "repos/kevin-sakemaer/relais/issues/8":
                return {"number": 8, "state": "open", "labels": [{"name": "stage/review"}]}
            if endpoint.endswith("/issues/80/comments?per_page=100"):
                return list(comments_state)
            if endpoint.endswith("/issues/8/comments?per_page=100"):
                return [{"id": 1, "body": pc.format_stage_marker("dev", "handed_off", pr=80, iteration=2, head_sha=SHA_A)}]
            if endpoint.endswith("/reviews?per_page=100"):
                return []
            if endpoint.endswith("/files?per_page=100"):
                return [{"filename": "docs/note.md", "status": "added", "additions": 5, "deletions": 0}]
            if "/check-runs" in endpoint:
                return {"check_runs": [{"id": 1, "name": "Verify (Tests, Architecture & Kover)", "status": "completed", "conclusion": "success"}]}
            if method == "POST" and endpoint.endswith("/issues/80/comments"):
                comments_state.append({"id": len(comments_state) + 10, "body": payload["body"]})
            return {}

        with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh):
            # Tech review approves first while AC review is missing => stays in stage/review.
            pl.apply_stage_plan(
                "kevin-sakemaer/relais",
                "tech-review",
                {"schema_version": 1, "decisions": [{"number": 80, "reason": "tech_review_required", "head_sha": SHA_A, "outcome": "approved", "summary": "OK"}]},
                self.cfg,
            )
            self.assertFalse(any(p and p.get("labels") == ["stage/criticality"] for _, _, p in calls))

            # AC review approves on stale SHA => mocked comment check ensures mismatch does NOT advance.
            comments_state.append({"id": 99, "body": pc.format_review_marker("ac", SHA_B, "approved")})
            self.assertFalse(pc.evaluate_dual_reviews(comments_state, SHA_A)["both_approved"])

            # AC review approves on exact SHA_A => advances to stage/criticality.
            pl.apply_stage_plan(
                "kevin-sakemaer/relais",
                "ac-review",
                {"schema_version": 1, "decisions": [{"number": 80, "reason": "ac_review_required", "head_sha": SHA_A, "outcome": "approved", "summary": "OK", "criteria_results": ["AC-1: PASS"]}]},
                self.cfg,
            )
            self.assertTrue(any(p and "stage/criticality" in (p.get("labels") or []) for _, _, p in calls))

        # At iteration 5, changes_requested escalates to agent/blocked + status/needs-human.
        esc_calls: list[tuple[str, str, dict | None]] = []

        def fake_gh_cap(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
            esc_calls.append((method, endpoint, payload))
            if endpoint == "repos/kevin-sakemaer/relais/pulls/81":
                return {"number": 81, "state": "open", "draft": False, "body": "Closes #9", "head": {"sha": SHA_A}, "labels": [{"name": "stage/review"}]}
            if endpoint == "repos/kevin-sakemaer/relais/issues/81":
                return {"number": 81, "state": "open", "labels": [{"name": "stage/review"}]}
            if endpoint == "repos/kevin-sakemaer/relais/issues/9":
                return {"number": 9, "state": "open", "labels": [{"name": "stage/review"}]}
            if endpoint.endswith("/issues/9/comments?per_page=100"):
                return [{"id": 1, "body": pc.format_stage_marker("dev", "handed_off", pr=81, iteration=5, head_sha=SHA_A)}]
            if endpoint.endswith("/comments?per_page=100") or endpoint.endswith("/reviews?per_page=100") or endpoint.endswith("/files?per_page=100"):
                return []
            if "/check-runs" in endpoint:
                return {"check_runs": [{"id": 1, "name": "Verify (Tests, Architecture & Kover)", "status": "completed", "conclusion": "success"}]}
            return {}

        with mock.patch.object(pc, "run_gh_api", side_effect=fake_gh_cap):
            pl.apply_stage_plan(
                "kevin-sakemaer/relais",
                "tech-review",
                {"schema_version": 1, "decisions": [{"number": 81, "reason": "tech_review_required", "head_sha": SHA_A, "outcome": "changes_requested", "required_changes": ["Fix leak"]}]},
                self.cfg,
            )
        self.assertTrue(
            any(
                p and "agent/blocked" in (p.get("labels") or []) and "status/needs-human" in (p.get("labels") or [])
                for _, _, p in esc_calls
            )
        )

    def test_ci_gate_green_failed_and_escalated(self) -> None:
        def make_fake(conclusion: str, prior_failures: int, out_calls: list):
            def fake(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
                out_calls.append((method, endpoint, payload))
                if endpoint == "repos/kevin-sakemaer/relais/pulls/90":
                    return {"number": 90, "state": "open", "draft": False, "body": "Closes #90", "head": {"sha": SHA_A}, "labels": [{"name": "stage/ci"}]}
                if endpoint == "repos/kevin-sakemaer/relais/issues/90":
                    return {"number": 90, "state": "open", "labels": [{"name": "stage/ci"}]}
                if endpoint.endswith("/comments?per_page=100"):
                    return [
                        {"id": i + 1, "body": pc.format_stage_marker("ci_gate", "failed", failures=i + 1, head_sha=SHA_A)}
                        for i in range(prior_failures)
                    ]
                if "/check-runs" in endpoint:
                    return {"check_runs": [{"id": 1, "name": "Verify (Tests, Architecture & Kover)", "status": "completed", "conclusion": conclusion}]}
                return []
            return fake

        c1: list = []
        with mock.patch.object(pc, "run_gh_api", side_effect=make_fake("success", 0, c1)):
            stats = pl.run_ci_gate("kevin-sakemaer/relais", self.cfg, pr_filter=90)
        self.assertEqual(1, stats["green"])
        self.assertTrue(any(p and p.get("labels") == ["stage/review"] for _, _, p in c1))

        c2: list = []
        with mock.patch.object(pc, "run_gh_api", side_effect=make_fake("failure", 1, c2)):
            stats = pl.run_ci_gate("kevin-sakemaer/relais", self.cfg, pr_filter=90)
        self.assertEqual(1, stats["failed"])
        self.assertTrue(any(p and p.get("labels") == ["stage/dev-rework"] for _, _, p in c2))

        c3: list = []
        with mock.patch.object(pc, "run_gh_api", side_effect=make_fake("failure", 2, c3)):
            stats = pl.run_ci_gate("kevin-sakemaer/relais", self.cfg, pr_filter=90)
        self.assertEqual(1, stats["escalated"])
        self.assertTrue(any(p and "agent/blocked" in (p.get("labels") or []) for _, _, p in c3))

    def test_merge_handles_approval_behind_dirty_and_atomic_sha_lock(self) -> None:
        def make_bundle_handler(mergeable_state: str, files: list, approved: bool, out_calls: list):
            def fake(endpoint: str, method: str = "GET", payload=None, paginate: bool = False, token_env=None):
                out_calls.append((method, endpoint, payload))
                if endpoint == "repos/kevin-sakemaer/relais/pulls/100":
                    return {
                        "number": 100,
                        "state": "open",
                        "draft": False,
                        "body": "Closes #10",
                        "mergeable_state": mergeable_state,
                        "head": {"sha": SHA_A, "ref": "feat/x", "repo": {"full_name": "kevin-sakemaer/relais"}},
                        "labels": [{"name": "stage/human-approval" if files and "relais-core" in files[0]["filename"] else "stage/ready-to-merge"}],
                    }
                if endpoint.startswith("repos/kevin-sakemaer/relais/issues/10"):
                    if endpoint.endswith("/comments?per_page=100"):
                        comments = [
                            {"id": 1, "body": pc.format_review_marker("tech", SHA_A, "approved")},
                            {"id": 2, "body": pc.format_review_marker("ac", SHA_A, "approved")},
                            {"id": 3, "body": pc.format_criticality_marker(SHA_A, "critical" if files and "relais-core" in files[0]["filename"] else "low", bool(files and "relais-core" in files[0]["filename"]))},
                        ]
                        if approved:
                            comments.append({"id": 4, "user": {"login": "kevin-sakemaer"}, "created_at": "2026-12-19T12:00:00Z", "body": f"/approve {SHA_A[:7]}"})
                        return comments
                    return {"number": 10, "state": "open", "labels": [{"name": "stage/ready-to-merge"}]}
                if endpoint.endswith("/reviews?per_page=100"):
                    return []
                if endpoint.endswith("/files?per_page=100"):
                    return files
                if "/check-runs" in endpoint:
                    return {"check_runs": [{"id": 1, "name": "Verify (Tests, Architecture & Kover)", "status": "completed", "conclusion": "success"}]}
                return {}
            return fake

        # Critical PR without approval must wait.
        c_wait: list = []
        with mock.patch.object(pc, "run_gh_api", side_effect=make_bundle_handler("clean", [{"filename": "relais-core/A.kt", "status": "modified", "additions": 1, "deletions": 0}], False, c_wait)):
            self.assertEqual("waiting_approval", pl.execute_merge("kevin-sakemaer/relais", 100, self.cfg))
        self.assertFalse(any(ep.endswith("/merge") for _, ep, _ in c_wait))

        # Behind branch updates and returns to stage/ci.
        c_upd: list = []
        with mock.patch.object(pc, "run_gh_api", side_effect=make_bundle_handler("behind", [{"filename": "docs/a.md", "status": "added", "additions": 1, "deletions": 0}], False, c_upd)):
            self.assertEqual("updated", pl.execute_merge("kevin-sakemaer/relais", 100, self.cfg))
        self.assertTrue(any(ep.endswith("/update-branch") and p == {"expected_head_sha": SHA_A} for _, ep, p in c_upd))

        # Dirty branch returns to stage/dev-rework.
        c_dirty: list = []
        with mock.patch.object(pc, "run_gh_api", side_effect=make_bundle_handler("dirty", [{"filename": "docs/a.md", "status": "added", "additions": 1, "deletions": 0}], False, c_dirty)):
            self.assertEqual("conflict", pl.execute_merge("kevin-sakemaer/relais", 100, self.cfg))
        self.assertTrue(any(p and p.get("labels") == ["stage/dev-rework"] for _, _, p in c_dirty))

        # Approved critical PR merges atomically with SHA lock.
        c_ok: list = []
        with mock.patch.object(pc, "run_gh_api", side_effect=make_bundle_handler("clean", [{"filename": "relais-core/A.kt", "status": "modified", "additions": 1, "deletions": 0}], True, c_ok)):
            self.assertEqual("merged", pl.execute_merge("kevin-sakemaer/relais", 100, self.cfg))
        self.assertTrue(
            any(ep.endswith("/merge") and p == {"merge_method": "squash", "sha": SHA_A} for _, ep, p in c_ok)
        )


if __name__ == "__main__":
    unittest.main()
