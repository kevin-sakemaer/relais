#!/usr/bin/env python3
"""Unit tests for scripts/release.py (collect, validate, prepare, and archive rollover)."""

from __future__ import annotations

import importlib.util
import pathlib
import shutil
import subprocess
import tempfile
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
RELEASE_SCRIPT = REPO_ROOT / "scripts" / "release.py"
EXTRACT_SCRIPT = REPO_ROOT / "scripts" / "extract-release-info.py"
SHARED_CORE_REL = pathlib.Path("relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core")
METAINFO_REL = pathlib.Path("packaging/linux/fr.sakemaer.relais.metainfo.xml")


def _load_module(name: str, path: pathlib.Path):
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def _git(cwd: pathlib.Path, *args: str) -> str:
    res = subprocess.run(
        ["git", *args],
        cwd=cwd,
        text=True,
        capture_output=True,
        check=True,
    )
    return res.stdout.strip()


def _init_git_repo(root: pathlib.Path) -> None:
    _git(root, "init", "-b", "main")
    _git(root, "config", "user.name", "Test Bot")
    _git(root, "config", "user.email", "test@example.invalid")


def _commit_file(root: pathlib.Path, rel_path: str, content: str, message: str) -> str:
    target = root / rel_path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(content, encoding="utf-8")
    _git(root, "add", rel_path)
    _git(root, "commit", "-m", message)
    return _git(root, "rev-parse", "HEAD")


def _sample_plan(inbox: dict) -> dict:
    return {
        "schema_version": 1,
        "outcome": "release",
        "head_sha": inbox["head_sha"],
        "target_version": inbox["target_version"],
        "target_version_code": inbox["target_version_code"],
        "release_date": inbox["release_date"],
        "title": {
            "en": "Weekly Polish & Reliability",
            "fr": "Finitions hebdomadaires et fiabilité",
        },
        "sections": [
            {
                "category": "CONVERSATIONS",
                "heading": {"en": "Conversations", "fr": "Conversations"},
                "items": [
                    {
                        "en": "Improved message retry backoff on flaky links with cost $0.",
                        "fr": "Amélioration du délai de nouvel essai des messages sur lien instable (0 $).",
                    },
                    {
                        "en": "Fixed draft restoration after switching tabs quickly.",
                        "fr": "Correction de la restauration du brouillon après un changement d'onglet rapide.",
                    },
                ],
            },
            {
                "category": "SETTINGS",
                "heading": {"en": "Settings & Security", "fr": "Paramètres & Sécurité"},
                "items": [
                    {
                        "en": "Clarified notification permission status in Settings.",
                        "fr": "Clarification du statut d'autorisation des notifications dans Paramètres.",
                    }
                ],
            },
        ],
    }


class ReleaseCliTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.mod = _load_module("release_cli", RELEASE_SCRIPT)
        cls.extract = _load_module("extract_release_info_for_release", EXTRACT_SCRIPT)

    def test_compute_next_version_minor_and_patch(self) -> None:
        self.assertEqual("0.6.0", self.mod.compute_next_version("0.5.2", "minor"))
        self.assertEqual("0.5.3", self.mod.compute_next_version("0.5.2", "patch"))
        self.assertEqual("0.6.1", self.mod.compute_next_version("0.6.0", "patch"))
        self.assertEqual("0.7.0", self.mod.compute_next_version("0.6.1", "minor"))

        with self.assertRaises(ValueError):
            self.mod.compute_next_version("0.5.2-rc1", "minor")
        with self.assertRaises(ValueError):
            self.mod.compute_next_version("0.5", "patch")
        with self.assertRaises(ValueError):
            self.mod.compute_next_version("0.5.2", "major")

    def test_is_release_worthy_path(self) -> None:
        positive = (
            "app/src/main/kotlin/fr/sakemaer/relais/Main.kt",
            "desktop/src/main/kotlin/fr/sakemaer/relais/desktop/Main.kt",
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedModels.kt",
            "relais-shared/src/androidMain/kotlin/Foo.kt",
            "relais-shared/src/desktopMain/kotlin/Foo.kt",
            "relais-core/src/main/kotlin/Foo.kt",
            "reticulum-core/src/main/kotlin/Foo.kt",
            "relais-lxst/src/main/kotlin/Foo.kt",
            "relais-video/src/main/kotlin/Foo.kt",
            "android-reticulum-runtime/src/main/kotlin/Foo.kt",
            "native/relais-vpx/relais_vpx.c",
            "packaging/linux/build-appimage.sh",
            "gradle/libs.versions.toml",
            "app/build.gradle.kts",
            "build.gradle.kts",
        )
        for path in positive:
            with self.subTest(positive=path):
                self.assertTrue(self.mod.is_release_worthy_path(path))

        negative = (
            "docs/release-cycle.md",
            "site/data/en.json",
            ".agents/skills/release/SKILL.md",
            ".github/workflows/ci.yml",
            "scripts/release.py",
            "architecture/file-size-ratchet.properties",
            "app/src/test/kotlin/FooTest.kt",
            "relais-shared/src/commonTest/kotlin/FooTest.kt",
            "app/src/androidTest/kotlin/FooTest.kt",
            "desktop/src/desktopTest/kotlin/FooTest.kt",
            "version.properties",
            "packaging/linux/fr.sakemaer.relais.metainfo.xml",
            "README.md",
            "LICENSE",
            "NOTICE",
            "reticulum-core/LICENSE",
            "relais-lxst/LICENSE",
            "relais-lxst/NOTICE",
            "relais-video/LICENSE",
        )
        for path in negative:
            with self.subTest(negative=path):
                self.assertFalse(self.mod.is_release_worthy_path(path))

    def test_collect_skips_when_only_repo_changes_and_ready_on_app_change(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            _init_git_repo(root)
            _commit_file(root, "version.properties", "versionName=0.5.2\nversionCode=73\n", "chore: init")
            _git(root, "tag", "v0.5.2")

            _commit_file(root, "docs/guide.md", "# Guide\n", "docs: update guide")
            _commit_file(root, "app/src/test/kotlin/A.kt", "class A\n", "test: add test")

            inbox_skip = self.mod.collect_inbox(root, "minor", release_date="2026-12-20", use_gh=False)
            self.assertEqual("skip_no_app_changes", inbox_skip["status"])
            self.assertEqual("0.6.0", inbox_skip["target_version"])
            self.assertEqual(74, inbox_skip["target_version_code"])
            self.assertEqual([], inbox_skip["app_impacting_commits"])
            self.assertEqual(2, inbox_skip["skipped_commits_count"])

            _commit_file(
                root,
                "app/src/main/kotlin/Foo.kt",
                "class Foo\n",
                "feat(chat): improve retry (#99)",
            )
            inbox_ready = self.mod.collect_inbox(root, "minor", release_date="2026-12-20", use_gh=False)
            self.assertEqual("ready", inbox_ready["status"])
            self.assertEqual(1, len(inbox_ready["app_impacting_commits"]))
            self.assertEqual(99, inbox_ready["app_impacting_commits"][0]["pr_number"])
            self.assertEqual(2, inbox_ready["skipped_commits_count"])

            _git(root, "tag", "v0.6.0")
            inbox_exists = self.mod.collect_inbox(root, "minor", release_date="2026-12-20", use_gh=False)
            self.assertEqual("tag_exists", inbox_exists["status"])

    def test_validate_plan_checks_schema_bilingual_categories_and_privacy(self) -> None:
        inbox = {
            "schema_version": 1,
            "status": "ready",
            "head_sha": "a" * 40,
            "target_version": "0.6.0",
            "target_version_code": 74,
            "release_date": "2026-12-20",
        }
        valid = _sample_plan(inbox)
        self.assertEqual([], self.mod.validate_plan(inbox, valid))

        bad_fr = _sample_plan(inbox)
        bad_fr["sections"][0]["items"][0]["fr"] = "   "
        self.assertTrue(any("items[0].fr" in err for err in self.mod.validate_plan(inbox, bad_fr)))

        bad_cat = _sample_plan(inbox)
        bad_cat["sections"][0]["category"] = "UNKNOWN"
        self.assertTrue(any("invalid" in err for err in self.mod.validate_plan(inbox, bad_cat)))

        dup_cat = _sample_plan(inbox)
        dup_cat["sections"][1]["category"] = "CONVERSATIONS"
        self.assertTrue(any("duplicated" in err for err in self.mod.validate_plan(inbox, dup_cat)))

        bad_sha = _sample_plan(inbox)
        bad_sha["head_sha"] = "b" * 40
        self.assertTrue(any("head_sha mismatch" in err for err in self.mod.validate_plan(inbox, bad_sha)))

        bad_leak = _sample_plan(inbox)
        bad_leak["sections"][0]["items"][0]["en"] = "Loaded config from /var/home/alice/config.toml"
        self.assertTrue(any("local Linux path" in err for err in self.mod.validate_plan(inbox, bad_leak)))

        bad_ip = _sample_plan(inbox)
        bad_ip["title"]["en"] = "Connected to 192.168.1.42"
        self.assertTrue(any("RFC1918" in err for err in self.mod.validate_plan(inbox, bad_ip)))

        skip_inbox = {**inbox, "status": "skip_no_app_changes"}
        self.assertTrue(any("cannot prepare release" in err for err in self.mod.validate_plan(skip_inbox, valid)))
        skip_plan = {
            "schema_version": 1,
            "outcome": "skip",
            "head_sha": inbox["head_sha"],
            "target_version": "0.6.0",
            "target_version_code": 74,
            "release_date": "2026-12-20",
            "skip_reason": "No app-impacting changes since v0.5.2.",
        }
        self.assertEqual([], self.mod.validate_plan(skip_inbox, skip_plan))

    def test_prepare_dry_run_and_full_rollover_on_real_changelog_copy(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            _init_git_repo(root)

            for rel in (
                "version.properties",
                METAINFO_REL.as_posix(),
                "app/build.gradle.kts",
                "desktop/build.gradle.kts",
                "relais-shared/build.gradle.kts",
            ):
                dst = root / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(REPO_ROOT / rel, dst)

            src_core = REPO_ROOT / SHARED_CORE_REL
            dst_core = root / SHARED_CORE_REL
            shutil.copytree(src_core, dst_core)

            _git(root, "add", ".")
            _git(root, "commit", "-m", "chore: baseline v0.5.2")
            _git(root, "tag", "v0.5.2")

            _commit_file(
                root,
                "app/src/main/kotlin/fr/sakemaer/relais/Dummy.kt",
                "class Dummy\n",
                "feat(chat): improve retry handling (#101)",
            )

            inbox = self.mod.collect_inbox(root, "minor", release_date="2026-12-20", use_gh=False)
            self.assertEqual("ready", inbox["status"])
            plan = _sample_plan(inbox)

            before_version = (root / "version.properties").read_text(encoding="utf-8")
            before_main = (dst_core / "SharedChangelog.kt").read_text(encoding="utf-8")
            dry_summary = self.mod.prepare_release(root, inbox, plan, dry_run=True)
            self.assertTrue(dry_summary)
            self.assertEqual(before_version, (root / "version.properties").read_text(encoding="utf-8"))
            self.assertEqual(before_main, (dst_core / "SharedChangelog.kt").read_text(encoding="utf-8"))
            self.assertFalse((dst_core / "SharedChangelogArchive001.kt").exists())

            # First minor release (0.6.0) fits right below MAX_CHANGELOG_LINES (390) inside SharedChangelog.kt.
            applied = self.mod.prepare_release(root, inbox, plan, dry_run=False)
            self.assertTrue(applied)

            new_version_props = (root / "version.properties").read_text(encoding="utf-8")
            self.assertEqual("versionName=0.6.0\nversionCode=74\n", new_version_props)

            new_metainfo = (root / METAINFO_REL).read_text(encoding="utf-8")
            self.assertIn(
                '<releases>\n    <release version="0.6.0" date="2026-12-20"/>\n    <release version="0.5.2"',
                new_metainfo,
            )

            main_060_lines = len((dst_core / "SharedChangelog.kt").read_text(encoding="utf-8").splitlines())
            self.assertLessEqual(main_060_lines, self.mod.MAX_CHANGELOG_LINES)

            # Second patch release (0.6.1) pushes SharedChangelog.kt past 390 lines and rolls over
            # into SharedChangelogArchive001.kt because SharedChangelogArchive.kt is already 392 lines.
            _git(root, "add", ".")
            _git(root, "commit", "-m", "chore(release): prepare Relais v0.6.0")
            _git(root, "tag", "v0.6.0")
            _commit_file(
                root,
                "app/src/main/kotlin/fr/sakemaer/relais/DummyFix.kt",
                "class DummyFix\n",
                "fix(calls): prevent audio glitch (#102)",
            )
            inbox_patch = self.mod.collect_inbox(root, "patch", release_date="2026-12-21", use_gh=False)
            self.assertEqual("ready", inbox_patch["status"])
            self.assertEqual("0.6.1", inbox_patch["target_version"])
            self.assertEqual(75, inbox_patch["target_version_code"])
            plan_patch = _sample_plan(inbox_patch)
            self.mod.prepare_release(root, inbox_patch, plan_patch, dry_run=False)

            self.assertEqual(
                "versionName=0.6.1\nversionCode=75\n",
                (root / "version.properties").read_text(encoding="utf-8"),
            )
            self.assertIn(
                '<releases>\n    <release version="0.6.1" date="2026-12-21"/>\n    <release version="0.6.0"',
                (root / METAINFO_REL).read_text(encoding="utf-8"),
            )

            archive_001 = dst_core / "SharedChangelogArchive001.kt"
            self.assertTrue(archive_001.is_file(), "Expected automatic rollover into SharedChangelogArchive001.kt")

            for kt_file in sorted(dst_core.glob("SharedChangelog*.kt")):
                line_count = len(kt_file.read_text(encoding="utf-8").splitlines())
                if kt_file.name == "SharedChangelogArchive.kt":
                    self.assertLessEqual(line_count, 400)
                else:
                    self.assertLessEqual(
                        line_count,
                        self.mod.MAX_CHANGELOG_LINES,
                        f"{kt_file.name} has {line_count} lines",
                    )

            main_src = (dst_core / "SharedChangelog.kt").read_text(encoding="utf-8")
            arch_001_src = archive_001.read_text(encoding="utf-8")
            self.assertIn(") + sharedChangelogArchive001Releases", main_src)
            self.assertIn(") + legacySharedChangelogReleases", arch_001_src)
            self.assertIn("    SharedChangelogEntry(", arch_001_src)
            self.assertNotIn("        SharedChangelogEntry(", arch_001_src)

            self.assertEqual("0.6.1", self.extract.find_latest_changelog_version(dst_core))
            entry_061 = self.extract.find_changelog_entry("0.6.1", dst_core)
            self.assertIsNotNone(entry_061)
            notes = self.extract.format_release_notes("0.6.1", 75, entry_061)
            self.assertEqual([], self.extract.validate_english_notes(entry_061, notes))
            self.assertIn("cost $0.", notes)
            self.assertNotIn(r"\$", notes)

            for older in ("0.6.0", "0.5.2", "0.4.6", "0.4.5", "0.3.2"):
                with self.subTest(older=older):
                    self.assertIsNotNone(self.extract.find_changelog_entry(older, dst_core))


if __name__ == "__main__":
    unittest.main()
