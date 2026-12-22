#!/usr/bin/env python3
"""Unit and structural tests for dependency-aware selective CI selection."""

from __future__ import annotations

import importlib.util
import pathlib
import re
import subprocess
import sys
import tempfile
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
SELECTOR_SCRIPT = REPO_ROOT / "scripts" / "select-ci-checks.py"
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"

FULL_GRADLE_TASKS = (
    ":relais-core:test :relais-core:koverVerify "
    ":reticulum-core:test "
    ":relais-lxst:test "
    ":relais-video:test "
    ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
    ":android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify "
    ":app:testDebugUnitTest :app:koverVerify "
    ":desktop:test"
)


def load_selector_module():
    spec = importlib.util.spec_from_file_location("select_ci_checks", SELECTOR_SCRIPT)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def active_tasks(mod, files: list[str], *, force_full: bool = False) -> dict[str, object]:
    return mod.select_checks(files, force_full=force_full)


class SelectCiChecksRulesTests(unittest.TestCase):
    def setUp(self) -> None:
        self.mod = load_selector_module()

    def assertFullSuite(self, plan: dict[str, object]) -> None:
        self.assertTrue(plan["run_scripts"])
        self.assertTrue(plan["run_release_info"])
        self.assertTrue(plan["run_site_verify"])
        self.assertTrue(plan["run_script_tests"])
        self.assertTrue(plan["run_shell_syntax"])
        self.assertTrue(plan["run_vpx"])
        self.assertTrue(plan["run_gradle"])
        self.assertEqual(FULL_GRADLE_TASKS, plan["gradle_tasks"])
        self.assertTrue(plan["run_interop"])

    def assertNoChecks(self, plan: dict[str, object]) -> None:
        self.assertFalse(plan["run_scripts"])
        self.assertFalse(plan["run_release_info"])
        self.assertFalse(plan["run_site_verify"])
        self.assertFalse(plan["run_script_tests"])
        self.assertFalse(plan["run_shell_syntax"])
        self.assertFalse(plan["run_vpx"])
        self.assertFalse(plan["run_gradle"])
        self.assertEqual("", plan["gradle_tasks"])
        self.assertFalse(plan["run_interop"])

    def test_non_ci_impacting_files_skip_all_checks(self) -> None:
        paths = [
            ".agents/environment.json",
            "README.md",
            "CONTRIBUTING.md",
            "LICENSE",
            "NOTICE",
            ".gitignore",
            "packaging/README.md",
            ".github/pull_request_template.md",
            ".github/CODEOWNERS",
            "CODE_OF_CONDUCT.md",
            ".github/ISSUE_TEMPLATE/bug_report.md",
            ".github/DISCUSSION_TEMPLATE/q-a.yml",
            "docs/screenshots/desktop-calls.png",
        ]
        for path in paths:
            with self.subTest(path=path):
                self.assertNoChecks(active_tasks(self.mod, [path]))
        self.assertNoChecks(active_tasks(self.mod, paths))
        self.assertNoChecks(active_tasks(self.mod, []))

    def test_spec_version_docs_run_only_reticulum_core_tests(self) -> None:
        for path in ("ARCHITECTURE.md", "AGENTS.md"):
            with self.subTest(path=path):
                plan = active_tasks(self.mod, [path])
                self.assertFalse(plan["run_scripts"])
                self.assertFalse(plan["run_vpx"])
                self.assertTrue(plan["run_gradle"])
                self.assertEqual(":reticulum-core:test :relais-lxst:test", plan["gradle_tasks"])
                self.assertFalse(plan["run_interop"])

    def test_site_and_pages_workflow_rules(self) -> None:
        plan = active_tasks(self.mod, ["site/index.html", ".agents/environment.json"])
        self.assertTrue(plan["run_scripts"])
        self.assertTrue(plan["run_site_verify"])
        self.assertFalse(plan["run_release_info"])
        self.assertFalse(plan["run_script_tests"])
        self.assertFalse(plan["run_shell_syntax"])
        self.assertFalse(plan["run_gradle"])
        self.assertFalse(plan["run_vpx"])
        self.assertFalse(plan["run_interop"])

        pages_plan = active_tasks(self.mod, [".github/workflows/pages.yml"])
        self.assertTrue(pages_plan["run_scripts"])
        self.assertTrue(pages_plan["run_site_verify"])
        self.assertTrue(pages_plan["run_script_tests"])
        self.assertFalse(pages_plan["run_release_info"])
        self.assertFalse(pages_plan["run_shell_syntax"])
        self.assertFalse(pages_plan["run_gradle"])
        self.assertFalse(pages_plan["run_interop"])

    def test_packaging_and_release_workflow_rules(self) -> None:
        meta = active_tasks(self.mod, ["packaging/linux/fr.sakemaer.relais.metainfo.xml"])
        self.assertTrue(meta["run_release_info"])
        self.assertFalse(meta["run_site_verify"])
        self.assertFalse(meta["run_script_tests"])
        self.assertFalse(meta["run_shell_syntax"])
        self.assertFalse(meta["run_gradle"])
        self.assertFalse(meta["run_interop"])

        sh = active_tasks(self.mod, ["packaging/linux/build-tarball.sh"])
        self.assertTrue(sh["run_shell_syntax"])
        self.assertFalse(sh["run_release_info"])
        self.assertFalse(sh["run_gradle"])

        other_pkg = active_tasks(self.mod, ["packaging/linux/fr.sakemaer.relais.desktop"])
        self.assertTrue(other_pkg["run_release_info"])
        self.assertTrue(other_pkg["run_shell_syntax"])
        self.assertFalse(other_pkg["run_gradle"])

        rel = active_tasks(self.mod, [".github/workflows/release.yml"])
        self.assertTrue(rel["run_release_info"])
        self.assertTrue(rel["run_script_tests"])
        self.assertFalse(rel["run_site_verify"])
        self.assertFalse(rel["run_shell_syntax"])
        self.assertFalse(rel["run_gradle"])
        self.assertFalse(rel["run_interop"])

    def test_native_vpx_rules(self) -> None:
        c_plan = active_tasks(self.mod, ["native/relais-vpx/src/relais_vpx_jni.c"])
        self.assertFalse(c_plan["run_scripts"])
        self.assertTrue(c_plan["run_vpx"])
        self.assertEqual(":desktop:test", c_plan["gradle_tasks"])
        self.assertFalse(c_plan["run_interop"])

        sh_plan = active_tasks(self.mod, ["native/relais-vpx/build-linux-podman.sh"])
        self.assertTrue(sh_plan["run_scripts"])
        self.assertTrue(sh_plan["run_shell_syntax"])
        self.assertTrue(sh_plan["run_vpx"])
        self.assertEqual(":desktop:test", sh_plan["gradle_tasks"])
        self.assertFalse(sh_plan["run_interop"])

    def test_desktop_and_app_cross_module_rules(self) -> None:
        desk_test = active_tasks(self.mod, ["desktop/src/test/kotlin/fr/sakemaer/relais/desktop/FooTest.kt"])
        self.assertFalse(desk_test["run_scripts"])
        self.assertTrue(desk_test["run_vpx"])
        self.assertEqual(":desktop:test", desk_test["gradle_tasks"])
        self.assertFalse(desk_test["run_interop"])

        desk_main = active_tasks(self.mod, ["desktop/src/main/kotlin/fr/sakemaer/relais/desktop/ui/DesktopApp.kt"])
        self.assertEqual(":app:testDebugUnitTest :app:koverVerify :desktop:test", desk_main["gradle_tasks"])
        self.assertTrue(desk_main["run_vpx"])
        self.assertFalse(desk_main["run_scripts"])

        desk_gradle = active_tasks(self.mod, ["desktop/build.gradle.kts"])
        self.assertTrue(desk_gradle["run_release_info"])
        self.assertEqual(":desktop:test", desk_gradle["gradle_tasks"])

        app_service = active_tasks(self.mod, ["app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeService.kt"])
        self.assertFalse(app_service["run_scripts"])
        self.assertFalse(app_service["run_vpx"])
        self.assertEqual(":app:testDebugUnitTest :app:koverVerify", app_service["gradle_tasks"])
        self.assertFalse(app_service["run_interop"])

        app_feat = active_tasks(
            self.mod,
            ["app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt"],
        )
        self.assertTrue(app_feat["run_vpx"])
        self.assertEqual(":app:testDebugUnitTest :app:koverVerify :desktop:test", app_feat["gradle_tasks"])

        for strings_path in (
            "app/src/main/res/values/strings.xml",
            "app/src/main/res/values-fr/strings.xml",
        ):
            with self.subTest(path=strings_path):
                p = active_tasks(self.mod, [strings_path])
                self.assertTrue(p["run_vpx"])
                self.assertEqual(
                    ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
                    ":app:testDebugUnitTest :app:koverVerify :desktop:test",
                    p["gradle_tasks"],
                )
                self.assertFalse(p["run_interop"])

        app_gradle = active_tasks(self.mod, ["app/build.gradle.kts"])
        self.assertTrue(app_gradle["run_release_info"])
        self.assertEqual(":app:testDebugUnitTest :app:koverVerify", app_gradle["gradle_tasks"])

    def test_runtime_shared_reticulum_and_core_module_rules(self) -> None:
        rt = active_tasks(self.mod, ["android-reticulum-runtime/src/main/kotlin/Foo.kt"])
        self.assertFalse(rt["run_scripts"])
        self.assertFalse(rt["run_vpx"])
        self.assertFalse(rt["run_interop"])
        self.assertEqual(
            ":android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify",
            rt["gradle_tasks"],
        )

        shared_ui = active_tasks(
            self.mod,
            ["relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/Foo.kt"],
        )
        self.assertFalse(shared_ui["run_scripts"])
        self.assertFalse(shared_ui["run_interop"])
        self.assertTrue(shared_ui["run_vpx"])
        self.assertEqual(
            ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify :desktop:test",
            shared_ui["gradle_tasks"],
        )

        shared_changelog = active_tasks(
            self.mod,
            ["relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedChangelog.kt"],
        )
        self.assertTrue(shared_changelog["run_release_info"])
        self.assertTrue(shared_changelog["run_script_tests"])
        self.assertFalse(shared_changelog["run_interop"])
        self.assertEqual(
            ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify :desktop:test",
            shared_changelog["gradle_tasks"],
        )

        shared_notices = active_tasks(
            self.mod,
            ["relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedOpenSourceNotices.kt"],
        )
        self.assertTrue(shared_notices["run_release_info"])
        self.assertTrue(shared_notices["run_script_tests"])
        self.assertEqual(
            ":reticulum-core:test "
            ":relais-lxst:test "
            ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify :desktop:test",
            shared_notices["gradle_tasks"],
        )

        ret = active_tasks(self.mod, ["reticulum-core/src/main/kotlin/Foo.kt"])
        self.assertTrue(ret["run_interop"])
        self.assertTrue(ret["run_vpx"])
        self.assertNotIn(":relais-core:", str(ret["gradle_tasks"]))
        self.assertEqual(
            ":reticulum-core:test "
            ":relais-lxst:test "
            ":relais-video:test "
            ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
            ":android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify :desktop:test",
            ret["gradle_tasks"],
        )

        lxst = active_tasks(self.mod, ["relais-lxst/src/main/kotlin/Foo.kt"])
        self.assertTrue(lxst["run_interop"])
        self.assertTrue(lxst["run_vpx"])
        self.assertNotIn(":reticulum-core:", str(lxst["gradle_tasks"]))
        self.assertEqual(
            ":relais-lxst:test "
            ":relais-video:test "
            ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
            ":android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify :desktop:test",
            lxst["gradle_tasks"],
        )

        video = active_tasks(self.mod, ["relais-video/src/main/kotlin/Foo.kt"])
        self.assertFalse(video["run_interop"])
        self.assertTrue(video["run_vpx"])
        self.assertNotIn(":relais-lxst:", str(video["gradle_tasks"]))
        self.assertEqual(
            ":relais-video:test "
            ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
            ":android-reticulum-runtime:testDebugUnitTest :android-reticulum-runtime:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify :desktop:test",
            video["gradle_tasks"],
        )

        core = active_tasks(self.mod, ["relais-core/src/main/kotlin/Foo.kt"])
        self.assertTrue(core["run_interop"])
        self.assertTrue(core["run_vpx"])
        self.assertEqual(FULL_GRADLE_TASKS, core["gradle_tasks"])
        self.assertFalse(core["run_scripts"])

        arch = active_tasks(self.mod, ["architecture/file-size-ratchet.properties"])
        self.assertEqual(FULL_GRADLE_TASKS, arch["gradle_tasks"])
        self.assertFalse(arch["run_scripts"])
        self.assertFalse(arch["run_interop"])

    def test_scripts_and_version_properties_rules(self) -> None:
        interop = active_tasks(self.mod, ["scripts/interop/run-live-python-interop.py"])
        self.assertTrue(interop["run_script_tests"])
        self.assertFalse(interop["run_release_info"])
        self.assertFalse(interop["run_site_verify"])
        self.assertFalse(interop["run_shell_syntax"])
        self.assertFalse(interop["run_vpx"])
        self.assertEqual(":reticulum-core:test :relais-lxst:test", interop["gradle_tasks"])
        self.assertTrue(interop["run_interop"])

        extract = active_tasks(self.mod, ["scripts/extract-release-info.py"])
        self.assertTrue(extract["run_release_info"])
        self.assertTrue(extract["run_script_tests"])
        self.assertFalse(extract["run_site_verify"])
        self.assertFalse(extract["run_gradle"])

        release_cli = active_tasks(self.mod, ["scripts/release.py"])
        self.assertTrue(release_cli["run_release_info"])
        self.assertTrue(release_cli["run_script_tests"])
        self.assertFalse(release_cli["run_site_verify"])
        self.assertFalse(release_cli["run_shell_syntax"])
        self.assertFalse(release_cli["run_gradle"])

        site_script = active_tasks(self.mod, ["scripts/build-and-verify-site.py"])
        self.assertTrue(site_script["run_site_verify"])
        self.assertTrue(site_script["run_script_tests"])
        self.assertFalse(site_script["run_release_info"])
        self.assertFalse(site_script["run_gradle"])

        test_script = active_tasks(self.mod, ["scripts/tests/test_release_and_interop_scripts.py"])
        self.assertTrue(test_script["run_script_tests"])
        self.assertFalse(test_script["run_release_info"])
        self.assertFalse(test_script["run_site_verify"])
        self.assertFalse(test_script["run_shell_syntax"])
        self.assertFalse(test_script["run_gradle"])

        sh_script = active_tasks(self.mod, ["scripts/watch-pr-checks.sh"])
        self.assertTrue(sh_script["run_shell_syntax"])
        self.assertFalse(sh_script["run_script_tests"])
        self.assertFalse(sh_script["run_gradle"])

        unknown_script = active_tasks(self.mod, ["scripts/new-helper.py"])
        self.assertTrue(unknown_script["run_release_info"])
        self.assertTrue(unknown_script["run_site_verify"])
        self.assertTrue(unknown_script["run_script_tests"])
        self.assertTrue(unknown_script["run_shell_syntax"])
        self.assertFalse(unknown_script["run_gradle"])

        ver = active_tasks(self.mod, ["version.properties"])
        self.assertTrue(ver["run_release_info"])
        self.assertTrue(ver["run_site_verify"])
        self.assertTrue(ver["run_script_tests"])
        self.assertFalse(ver["run_shell_syntax"])
        self.assertTrue(ver["run_vpx"])
        self.assertFalse(ver["run_interop"])
        self.assertEqual(
            ":relais-shared:desktopTest :relais-shared:testDebugUnitTest :relais-shared:koverVerify "
            ":app:testDebugUnitTest :app:koverVerify :desktop:test",
            ver["gradle_tasks"],
        )

    def test_global_unclassified_and_force_full_rules(self) -> None:
        for path in (
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            "gradlew",
            "gradlew.bat",
            "gradle/libs.versions.toml",
            ".github/workflows/ci.yml",
            "scripts/select-ci-checks.py",
            "foo/bar.txt",
        ):
            with self.subTest(path=path):
                self.assertFullSuite(active_tasks(self.mod, [path]))

        self.assertFullSuite(active_tasks(self.mod, [".agents/environment.json"], force_full=True))

    def test_cli_outputs_and_step_summary(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = pathlib.Path(tmp)
            out_file = tmp_path / "github_output.txt"
            sum_file = tmp_path / "step_summary.md"
            res = subprocess.run(
                [
                    sys.executable,
                    str(SELECTOR_SCRIPT),
                    "--files",
                    ".agents/environment.json",
                    "--github-output",
                    str(out_file),
                    "--step-summary",
                    str(sum_file),
                ],
                capture_output=True,
                text=True,
                check=True,
            )
            kv = dict(line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines())
            self.assertEqual("false", kv["run_scripts"])
            self.assertEqual("false", kv["run_vpx"])
            self.assertEqual("false", kv["run_gradle"])
            self.assertEqual("", kv["gradle_tasks"])
            self.assertEqual("false", kv["run_interop"])
            self.assertEqual(set(self.mod.OUTPUT_KEYS), set(kv.keys()))
            self.assertIn("run_scripts=false", res.stdout)
            summary = sum_file.read_text(encoding="utf-8")
            self.assertIn("### CI Scope Selection", summary)
            self.assertIn(".agents/environment.json", summary)
            self.assertIn("| SKIP |", summary)

    def test_cli_git_fallbacks_fail_closed_and_renames_include_both_paths(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = pathlib.Path(tmp)
            subprocess.run(["git", "init", "-b", "main"], cwd=repo, check=True, capture_output=True)
            subprocess.run(["git", "config", "user.email", "test@example.com"], cwd=repo, check=True)
            subprocess.run(["git", "config", "user.name", "Test"], cwd=repo, check=True)
            (repo / "site").mkdir()
            (repo / "site" / "a.txt").write_text("hello", encoding="utf-8")
            subprocess.run(["git", "add", "."], cwd=repo, check=True)
            subprocess.run(["git", "commit", "-m", "initial"], cwd=repo, check=True, capture_output=True)
            base_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=repo, text=True).strip()

            (repo / "docs").mkdir()
            subprocess.run(["git", "mv", "site/a.txt", "docs/a.txt"], cwd=repo, check=True)
            subprocess.run(["git", "commit", "-m", "move"], cwd=repo, check=True, capture_output=True)
            head_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=repo, text=True).strip()

            mod = self.mod
            files, force_full, fallback = mod.resolve_changed_files(
                event_name="pull_request",
                full_suite="false",
                pr_base=base_sha,
                pr_head=head_sha,
                push_before="",
                head_sha=head_sha,
                explicit_files=None,
                cwd=repo,
            )
            self.assertFalse(force_full)
            self.assertIsNone(fallback)
            self.assertEqual({"site/a.txt", "docs/a.txt"}, set(files))
            plan = mod.select_checks(files)
            self.assertTrue(plan["run_site_verify"])

            _, zero_full, zero_reason = mod.resolve_changed_files(
                event_name="push",
                full_suite="false",
                pr_base="",
                pr_head="",
                push_before="0" * 40,
                head_sha=head_sha,
                explicit_files=None,
                cwd=repo,
            )
            self.assertTrue(zero_full)
            self.assertIsNotNone(zero_reason)

            # Empty repo commit with invalid SHAs cannot diff HEAD^1 HEAD -> fail-closed
            empty_repo = pathlib.Path(tmp) / "single"
            empty_repo.mkdir()
            subprocess.run(["git", "init", "-b", "main"], cwd=empty_repo, check=True, capture_output=True)
            subprocess.run(["git", "config", "user.email", "test@example.com"], cwd=empty_repo, check=True)
            subprocess.run(["git", "config", "user.name", "Test"], cwd=empty_repo, check=True)
            (empty_repo / "only.txt").write_text("x", encoding="utf-8")
            subprocess.run(["git", "add", "."], cwd=empty_repo, check=True)
            subprocess.run(["git", "commit", "-m", "only"], cwd=empty_repo, check=True, capture_output=True)

            _, bad_full, bad_reason = mod.resolve_changed_files(
                event_name="pull_request",
                full_suite="false",
                pr_base="deadbeef",
                pr_head="cafebabe",
                push_before="",
                head_sha="",
                explicit_files=None,
                cwd=empty_repo,
            )
            self.assertTrue(bad_full)
            self.assertIsNotNone(bad_reason)

            _, dispatch_full, _ = mod.resolve_changed_files(
                event_name="workflow_dispatch",
                full_suite="",
                pr_base="",
                pr_head="",
                push_before="",
                head_sha="",
                explicit_files=None,
                cwd=repo,
            )
            self.assertTrue(dispatch_full)

    def test_ci_and_release_workflow_structural_invariants(self) -> None:
        ci_src = (WORKFLOWS_DIR / "ci.yml").read_text(encoding="utf-8")
        release_src = (WORKFLOWS_DIR / "release.yml").read_text(encoding="utf-8")

        self.assertNotIn("paths-ignore:", ci_src)
        self.assertIn("scripts/select-ci-checks.py", ci_src)
        self.assertIn("name: Verify (Tests, Architecture & Kover)", ci_src)
        self.assertIn("if: needs.changes.outputs.run_interop == 'true'", ci_src)
        self.assertIn("full_suite: ${{ needs.detect-version.outputs.should_release == 'true' }}", release_src)

        verify_block = ci_src.split("  verify:\n", 1)[1].split("  protocol-interop:\n", 1)[0]
        verify_header = verify_block.split("    steps:\n", 1)[0]
        self.assertNotIn("\n    if:", verify_header, "verify job must never have a job-level if: skip")

        lines = ci_src.splitlines()
        idx = 0
        while idx < len(lines):
            m_block = re.match(r"^([ \t]*)run:\s*\|[ \t]*$", lines[idx])
            if m_block:
                base_indent = len(m_block.group(1))
                idx += 1
                while idx < len(lines):
                    cur = lines[idx]
                    if cur.strip() == "" or (len(cur) - len(cur.lstrip(" \t"))) > base_indent:
                        self.assertNotIn("${{", cur, f"Do not interpolate ${{{{ }}}} directly inside run: block (line {idx + 1})")
                        idx += 1
                    else:
                        break
                continue
            m_inline = re.match(r"^[ \t]*run:\s*(.+)$", lines[idx])
            if m_inline:
                self.assertNotIn("${{", m_inline.group(1), f"Do not interpolate ${{{{ }}}} directly inside run: line {idx + 1}")
            idx += 1

    def test_pipeline_configs_and_workflows_select_script_tests_only(self) -> None:
        for path in (
            ".github/pipeline-labels.json",
            ".github/pipeline-config.json",
            ".github/triage-labels.json",
            ".github/workflows/issue-status-sync.yml",
            ".github/workflows/ci-gate.yml",
        ):
            plan = active_tasks(self.mod, [path])
            self.assertTrue(plan["run_script_tests"], path)
            self.assertFalse(plan["run_gradle"], path)
            self.assertFalse(plan["run_interop"], path)
            self.assertFalse(plan["run_site_verify"], path)


if __name__ == "__main__":
    unittest.main()
