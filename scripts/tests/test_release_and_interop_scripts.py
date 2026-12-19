#!/usr/bin/env python3
"""Unit and structural invariant tests for release metadata, workflows, and interop tooling."""

from __future__ import annotations

import importlib.util
import pathlib
import subprocess
import sys
import tempfile
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
EXTRACT_SCRIPT = REPO_ROOT / "scripts" / "extract-release-info.py"
INTEROP_SCRIPT = REPO_ROOT / "scripts" / "interop" / "run-live-python-interop.py"
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"


def load_extract_module():
    spec = importlib.util.spec_from_file_location("extract_release_info", EXTRACT_SCRIPT)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


class ReleaseMetadataAndSemverTests(unittest.TestCase):
    def test_semver_ordering_prevents_out_of_order_latest_downgrade(self) -> None:
        mod = load_extract_module()
        self.assertTrue(mod.is_highest_semver_tag("v0.4.18", ["v0.4.8", "v0.4.17", "v0.4.9"]))
        self.assertTrue(mod.is_highest_semver_tag("v0.4.10", ["v0.4.9"]))
        self.assertFalse(mod.is_highest_semver_tag("v0.4.16", ["v0.4.15", "v0.4.17"]))
        self.assertFalse(mod.is_highest_semver_tag("v0.4.17-rc1", ["v0.4.17"]))
        self.assertTrue(mod.is_highest_semver_tag("v0.4.17", ["v0.4.17-rc1", "v0.4.16"]))

    def test_cli_is_latest_tag_reads_stdin(self) -> None:
        res_newer = subprocess.run(
            [sys.executable, str(EXTRACT_SCRIPT), "--is-latest-tag", "v0.4.18", "--tags-stdin"],
            input="v0.4.9\nv0.4.17\n",
            text=True,
            capture_output=True,
            check=True,
        )
        self.assertEqual("true", res_newer.stdout.strip())

        res_older = subprocess.run(
            [sys.executable, str(EXTRACT_SCRIPT), "--is-latest-tag", "v0.4.16", "--tags-stdin"],
            input="v0.4.16\nv0.4.17\n",
            text=True,
            capture_output=True,
            check=True,
        )
        self.assertEqual("false", res_older.stdout.strip())

    def test_extracts_grouped_english_release_notes_without_french_leaks(self) -> None:
        mod = load_extract_module()
        entry = mod.find_changelog_entry("0.5.0")
        self.assertIsNotNone(entry)
        self.assertGreaterEqual(len(entry["sections"]), 4)
        notes = mod.format_release_notes("0.5.0", 71, entry)
        errors = mod.validate_english_notes(entry, notes)
        self.assertEqual([], errors)
        self.assertIn("#### Calls & Video", notes)
        self.assertIn("#### Conversations", notes)
        self.assertIn("#### Contacts", notes)
        self.assertIn("#### Misc", notes)
        self.assertNotIn("Appels & Visio", notes)
        self.assertNotIn("Divers", notes)

    def test_discovers_numbered_changelog_archives_dynamically(self) -> None:
        mod = load_extract_module()
        with tempfile.TemporaryDirectory() as tmp:
            core_dir = pathlib.Path(tmp)
            (core_dir / "SharedChangelog.kt").write_text(
                'object SharedChangelog {\n    val releases = listOf(\n'
                '        SharedChangelogEntry(\n'
                '            version = "0.6.0",\n'
                '            date = "2026-12-20",\n'
                '            title = SharedLocalizedText(en = "Latest", fr = "Dernière"),\n'
                '            items = listOf(SharedLocalizedText(en = "New item", fr = "Nouveau")),\n'
                '        ),\n'
                '    ) + sharedChangelogArchive001Releases\n}\n',
                encoding="utf-8",
            )
            (core_dir / "SharedChangelogArchive001.kt").write_text(
                'internal val sharedChangelogArchive001Releases = listOf(\n'
                '    SharedChangelogEntry(\n'
                '        version = "0.5.9",\n'
                '        date = "2026-12-19",\n'
                '        title = SharedLocalizedText(en = "Archived", fr = "Archivée"),\n'
                '        items = listOf(SharedLocalizedText(en = "Old item", fr = "Ancien")),\n'
                '    ),\n'
                ')\n',
                encoding="utf-8",
            )
            self.assertEqual("0.6.0", mod.find_latest_changelog_version(core_dir))
            archived = mod.find_changelog_entry("0.5.9", core_dir)
            self.assertIsNotNone(archived)
            self.assertEqual("Archived", archived["title_en"])


class InteropHarnessHardeningTests(unittest.TestCase):
    def test_python_interop_harness_avoids_pow_starvation_and_stale_snapshot(self) -> None:
        src = INTEROP_SCRIPT.read_text(encoding="utf-8")
        pow_idx = src.index("router.lxmf_propagation(")
        direct_idx = src.index("router.handle_outbound(m_direct)")
        self.assertLess(pow_idx, direct_idx, "PoW propagation deposit should run before queueing m_direct")
        self.assertIn("direct_delivered_event = threading.Event()", src)
        self.assertIn("m_direct.register_delivery_callback", src)
        self.assertIn("direct_delivered_event.wait(", src)
        self.assertIn('prev["py_direct_state"] = direct_msg_ref.state', src)
        self.assertIn('prev["py_direct_delivered_cb"] = direct_delivered_event.is_set()', src)
        self.assertIn("except AssertionError:", src)
        self.assertIn("(tail)", src)


class WorkflowInvariantsTests(unittest.TestCase):
    def test_ci_and_release_workflows_deduplicate_main_preserve_releases_and_keep_macos(self) -> None:
        ci_src = (WORKFLOWS_DIR / "ci.yml").read_text(encoding="utf-8")
        release_src = (WORKFLOWS_DIR / "release.yml").read_text(encoding="utf-8")

        self.assertIn("pull_request:", ci_src)
        self.assertIn("workflow_call:", ci_src)
        self.assertNotIn("\n  push:\n", ci_src, "ci.yml must not duplicate push runs on main alongside release.yml")

        self.assertIn("group: release-${{ github.sha }}", release_src)
        self.assertIn("cancel-in-progress: false", release_src)
        self.assertIn("verify:\n    name: Verify before Release\n    needs: detect-version\n    uses: ./.github/workflows/ci.yml", release_src)
        self.assertIn("runs-on: macos-latest", release_src)
        self.assertIn("--is-latest-tag", release_src)
        self.assertIn('"$LATEST_FLAG"', release_src)
        self.assertIn("discussions: write", release_src)

        create_lines = [line for line in release_src.splitlines() if "gh release create " in line]
        edit_lines = [line for line in release_src.splitlines() if "gh release edit " in line]
        self.assertEqual(1, len(create_lines))
        self.assertEqual(1, len(edit_lines))
        self.assertIn('--discussion-category "Announcements"', create_lines[0])
        self.assertNotIn("--discussion-category", edit_lines[0])

    def test_workflows_use_node24_compatible_action_majors(self) -> None:
        deprecated_pins = (
            "actions/checkout@v4",
            "actions/setup-java@v4",
            "actions/setup-python@v5",
            "gradle/actions/setup-gradle@v4",
            "actions/upload-artifact@v4",
            "actions/download-artifact@v4",
            "actions/configure-pages@v5",
            "actions/upload-pages-artifact@v3",
            "actions/deploy-pages@v4",
        )
        for wf in ("ci.yml", "release.yml", "pages.yml"):
            src = (WORKFLOWS_DIR / wf).read_text(encoding="utf-8")
            for pin in deprecated_pins:
                self.assertNotIn(pin, src, f"{wf} still references deprecated action pin {pin}")


if __name__ == "__main__":
    unittest.main()
