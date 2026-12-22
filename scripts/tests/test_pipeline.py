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
        self.assertEqual(19, len(pipeline))
        self.assertEqual(set(), set(triage.keys()) & set(pipeline.keys()))
        merged = pc.load_all_labels()
        self.assertEqual(51, len(merged))

        for name in (*pc.STAGE_LABELS, *pc.REPRO_LABELS, *pc.RISK_LABELS, "status/needs-human-approval"):
            self.assertIn(name, pipeline)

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

    def test_bug_repro_selection_prioritizes_todo_and_allows_external_bugs(self) -> None:
        bug_backlog_ext = {
            "number": 10,
            "title": "External bug",
            "body": "Repro steps",
            "labels": ["bug", "priority/p1-high", "status/needs-approval", "stage/backlog"],
            "user": {"login": "alice"},
        }
        bug_todo_owner = {
            "number": 11,
            "title": "Todo bug",
            "body": "Repro steps",
            "labels": ["bug", "priority/p2-normal", "agent/ready", "stage/todo"],
            "user": {"login": "kevin-sakemaer"},
        }
        untriaged_bug = {
            "number": 12,
            "title": "Untriaged bug",
            "body": "No marker",
            "labels": ["bug"],
            "user": {"login": "alice"},
        }
        confirmed_bug = {
            "number": 13,
            "title": "Already confirmed",
            "body": "Done",
            "labels": ["bug", "bug/confirmed", "stage/backlog"],
            "user": {"login": "alice"},
        }
        comments = {
            10: [self._triage_comment(1)],
            11: [self._triage_comment(2)],
            12: [],
            13: [self._triage_comment(3)],
        }
        cands = pl.select_bug_repro_candidates(
            [bug_backlog_ext, bug_todo_owner, untriaged_bug, confirmed_bug], comments, self.cfg
        )
        self.assertEqual([11, 10], [c["number"] for c in cands])

        # Respect reproduce_external_bugs=False when flipped.
        strict_cfg = json.loads(json.dumps(self.cfg))
        strict_cfg["limits"]["reproduce_external_bugs"] = False
        cands_strict = pl.select_bug_repro_candidates([bug_backlog_ext, bug_todo_owner], comments, strict_cfg)
        self.assertEqual([11], [c["number"] for c in cands_strict])

    def test_bug_repro_needs_info_recollects_on_reply_and_caps_at_two_rounds(self) -> None:
        sha = pc.compute_body_sha256("Crash", "Old body")
        marker = pc.format_stage_marker("bug_repro", "needs_info", round=1, last_comment_id=10, body_sha256=sha)
        issue = {
            "number": 20,
            "title": "Crash",
            "body": "Old body",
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

    def test_grill_me_excludes_bugs_and_wakes_only_on_owner_reply(self) -> None:
        sha = pc.compute_body_sha256("Feature", "Add widget")
        marker = pc.format_stage_marker("grill_me", "waiting", round=1, last_comment_id=10, body_sha256=sha)
        bug_in_todo = {"number": 1, "title": "Bug", "body": "", "labels": ["bug", "stage/todo"]}
        feat_todo = {"number": 2, "title": "Feat", "body": "", "labels": ["enhancement", "stage/todo"]}
        feat_wait_third_party = {"number": 3, "title": "Feature", "body": "Add widget", "labels": ["enhancement", "stage/grill-me"]}
        feat_wait_owner = {"number": 4, "title": "Feature", "body": "Add widget", "labels": ["enhancement", "stage/grill-me"]}
        comments = {
            1: [],
            2: [],
            3: [
                {"id": 10, "user": {"login": "kevin-sakemaer"}, "body": f"Q?\n{marker}"},
                {"id": 11, "user": {"login": "random-user"}, "body": "My opinion"},
            ],
            4: [
                {"id": 10, "user": {"login": "kevin-sakemaer"}, "body": f"Q?\n{marker}"},
                {"id": 12, "user": {"login": "kevin-sakemaer"}, "body": "Go with option A."},
            ],
        }
        cands = pl.select_grill_me_candidates(
            [bug_in_todo, feat_todo, feat_wait_third_party, feat_wait_owner], comments, self.cfg
        )
        self.assertEqual([2, 4], [c["number"] for c in cands])
        self.assertEqual("grill_me_initial", cands[0]["reason"])
        self.assertEqual("grill_me_owner_replied", cands[1]["reason"])

        # Round 5 limit enforcement.
        plan_cap = {
            "schema_version": 1,
            "decisions": [
                {
                    "number": 4,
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

    def test_ac_selects_stage_ac_and_confirmed_or_skipped_todo_bugs_and_checks_paths(self) -> None:
        feat_ac = {"number": 5, "title": "Feat", "body": "", "labels": ["enhancement", "stage/ac"]}
        bug_confirmed = {"number": 6, "title": "Bug", "body": "", "labels": ["bug", "bug/confirmed", "stage/todo"]}
        bug_skipped = {"number": 7, "title": "Bug", "body": "", "labels": ["bug", "bug/skip-repro", "stage/todo"]}
        bug_unconfirmed = {"number": 8, "title": "Bug", "body": "", "labels": ["bug", "stage/todo"]}
        cands = pl.select_ac_candidates([feat_ac, bug_confirmed, bug_skipped, bug_unconfirmed], {})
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
