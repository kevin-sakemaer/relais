#!/usr/bin/env python3
"""Unit and invariant tests for the open-issue skill and personal-info guard script."""

from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import pathlib
import re
import unittest
from unittest import mock

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
OPEN_ISSUE_SCRIPT = REPO_ROOT / "scripts" / "open-issue.py"
SKILL_MD = REPO_ROOT / ".agents" / "skills" / "open-issue" / "SKILL.md"
TEMPLATES_DIR = REPO_ROOT / ".github" / "ISSUE_TEMPLATE"


def load_open_issue_module():
    spec = importlib.util.spec_from_file_location("open_issue", OPEN_ISSUE_SCRIPT)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def _parse_yaml_frontmatter(markdown_text: str) -> dict[str, str]:
    match = re.match(r"^---\n(.*?)\n---\n", markdown_text, re.DOTALL)
    if not match:
        raise AssertionError("SKILL.md must begin with YAML frontmatter delimited by ---")
    fields: dict[str, str] = {}
    for raw_line in match.group(1).splitlines():
        line = raw_line.strip()
        if not line or ":" not in line:
            continue
        key, value = line.split(":", 1)
        fields[key.strip()] = value.strip()
    return fields


class OpenIssueSkillTests(unittest.TestCase):
    def setUp(self) -> None:
        self.mod = load_open_issue_module()

    def test_skill_markdown_frontmatter_and_invariants(self) -> None:
        self.assertTrue(SKILL_MD.is_file(), "open-issue SKILL.md must exist")
        src = SKILL_MD.read_text(encoding="utf-8")
        frontmatter = _parse_yaml_frontmatter(src)

        self.assertEqual("open-issue", frontmatter.get("name"))
        raw_desc = frontmatter.get("description", "")
        self.assertTrue(
            raw_desc.startswith('"') and raw_desc.endswith('"'),
            "description must be double-quoted to avoid YAML truncation on '#'",
        )
        desc = raw_desc[1:-1]
        self.assertTrue(desc.strip())
        self.assertIn("open-issue.py", desc)
        self.assertIn("unlabeled", desc)

        for required_snippet in (
            "scripts/open-issue.py",
            "new_unlabeled",
            "Zero labels by default",
            "/security/advisories/new",
            "English only",
            "Show Preview & Wait for Confirmation",
            "no full spec",
            "`[Question]: <concise summary>`",
            "`[Docs]: <concise summary>`",
            "`[Chore]: <concise summary>`",
        ):
            self.assertIn(required_snippet, src)

        template_prefixes = {
            "bug_report.yml": "[Bug]:",
            "feature_request.yml": "[Feature]:",
        }
        for template_name, expected_prefix in template_prefixes.items():
            template_src = (TEMPLATES_DIR / template_name).read_text(encoding="utf-8")
            self.assertIn(f'title: "{expected_prefix} "', template_src)
            self.assertIn(expected_prefix, src)

    def test_privacy_scanner_blocks_all_personal_info_categories(self) -> None:
        dummy_gh_token = "gh" + "p_" + "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789"
        dummy_aws_key = "AK" + "IA" + "0123456789ABCDEF"
        dummy_pem = "-----BEGIN " + "PRIVATE KEY-----"
        dummy_secret = "my-super-secret-value"
        dummy_hash_32 = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        dummy_hash_64 = dummy_hash_32 + "908f7e6d5c4b3a291807f6e5d4c3b2a1"

        cases = [
            ("ip_address", "Connected to 82.64.12.34:4242", "82.64.12.34"),
            ("ip_address", "LAN peer 192.168.1.42 unreachable", "192.168.1.42"),
            ("ip_address", "IPv6 peer 2001:4860:4860::8888", "2001:4860:4860::8888"),
            ("ip_address", "Link-local fe80::1234:5678:9abc:def0", "fe80::1234:5678:9abc:def0"),
            ("reticulum_hash", f"Destination {dummy_hash_32}", dummy_hash_32),
            ("reticulum_hash", f"Identity key {dummy_hash_64}", dummy_hash_64),
            ("gps_coordinates", "Location pin 48.8566, 2.3522", "48.8566, 2.3522"),
            ("gps_coordinates", "lat: 43.2965", "43.2965"),
            ("local_filesystem_path", "Log at /home/jdoe/relais/file.kt", "/home/jdoe/relais/file.kt"),
            ("local_filesystem_path", "Path /Users/jdoe/Desktop/log.txt", "/Users/jdoe/Desktop/log.txt"),
            ("local_filesystem_path", r"Saved in C:\Users\jdoe\AppData\log.txt", r"C:\Users\jdoe\AppData\log.txt"),
            ("private_key_or_pem", dummy_pem, dummy_pem),
            ("api_token_or_secret", f"Token {dummy_gh_token}", dummy_gh_token),
            ("api_token_or_secret", f"AWS={dummy_aws_key}", dummy_aws_key),
            ("api_token_or_secret", f"passphrase={dummy_secret}", dummy_secret),
            ("api_token_or_secret", f"Authorization: Bearer {dummy_secret}", dummy_secret),
            ("email_address", "Contact person@gmail.com for logs", "person@gmail.com"),
            ("phone_number", "Call +33 6 12 34 56 78", "+33 6 12 34 56 78"),
        ]

        for expected_category, sample_text, raw_sensitive in cases:
            with self.subTest(category=expected_category, text=sample_text):
                findings = self.mod.scan_personal_info(sample_text)
                self.assertTrue(findings, f"Expected finding for {expected_category}")
                categories = {f["category"] for f in findings}
                self.assertIn(expected_category, categories)
                for finding in findings:
                    self.assertNotIn(raw_sensitive, finding["redacted_sample"])
                    if finding["category"] in {"private_key_or_pem", "api_token_or_secret"}:
                        self.assertEqual("[redacted]", finding["redacted_sample"])

    def test_privacy_scanner_allows_clean_technical_issue_content(self) -> None:
        clean_text = "\n".join(
            [
                "### Platform",
                "Linux (Relais 0.5.2, RNS 1.6.2, LXMF 1.3.2, LXST 0.6.2)",
                "Also tested on Android 15 (SDK 35).",
                "",
                "### Summary / Actual behavior",
                "Reproduced between 127.0.0.1 and 0.0.0.0; doc examples 192.0.2.1, ::1, ff12::, 2001:db8::1.",
                "Commit references: 9a4d41a and 9a4d41a81edb02eb70ff190f2fc6111493a8d48f.",
                "Files: app/src/main/kotlin/Example.kt and /tmp/relais-issue-body.md.",
                "Redacted placeholders: <redacted>, <public-ip>, user@example.com.",
                "Backup mention: .relaisbackup with passphrase: <redacted> and password: redacted.",
            ]
        )
        result = self.mod.validate_issue_draft(
            "[Bug]: Startup indicator stays stuck on Linux",
            clean_text,
        )
        self.assertTrue(result["ok"], f"Unexpected findings: {result}")
        self.assertEqual([], result["errors"])
        self.assertEqual([], result["findings"])

    def test_create_dry_run_and_live_send_zero_labels_and_block_on_pii(self) -> None:
        clean_title = "[Bug]: Desktop tray icon tooltip is truncated"
        clean_body = "### Platform\nLinux\n\n### Summary / Actual behavior\nTooltip cuts off."

        stdout = io.StringIO()
        stderr = io.StringIO()
        with (
            mock.patch.object(self.mod, "run_gh_api") as mock_api,
            contextlib.redirect_stdout(stdout),
            contextlib.redirect_stderr(stderr),
        ):
            rc = self.mod.main(
                ["create", "--dry-run", "--title", clean_title, "--body", clean_body]
            )
        self.assertEqual(0, rc)
        self.assertEqual("", stderr.getvalue())
        mock_api.assert_not_called()
        preview = json.loads(stdout.getvalue())
        self.assertTrue(preview["dry_run"])
        self.assertEqual([], preview["labels"])
        self.assertEqual("passed", preview["privacy_check"])

        for bad_title, bad_body in (
            ("[Bug]: Peer 82.64.12.34 drops packets", clean_body),
            (clean_title, "Destination a1b2c3d4e5f60718293a4b5c6d7e8f90 timed out"),
        ):
            stdout = io.StringIO()
            stderr = io.StringIO()
            with (
                mock.patch.object(self.mod, "run_gh_api") as mock_api,
                contextlib.redirect_stdout(stdout),
                contextlib.redirect_stderr(stderr),
            ):
                rc = self.mod.main(["create", "--title", bad_title, "--body", bad_body])
            self.assertEqual(2, rc)
            self.assertEqual("", stdout.getvalue())
            mock_api.assert_not_called()
            diag = json.loads(stderr.getvalue())
            self.assertFalse(diag["ok"])
            self.assertTrue(diag["findings"])

        stdout = io.StringIO()
        stderr = io.StringIO()
        with (
            mock.patch.object(
                self.mod,
                "run_gh_api",
                return_value={
                    "number": 77,
                    "html_url": "https://github.com/kevin-sakemaer/relais/issues/77",
                    "labels": [],
                },
            ) as mock_api,
            contextlib.redirect_stdout(stdout),
            contextlib.redirect_stderr(stderr),
        ):
            rc = self.mod.main(["create", "--title", clean_title, "--body", clean_body])
        self.assertEqual(0, rc)
        mock_api.assert_called_once()
        endpoint, method = mock_api.call_args.args[0], mock_api.call_args.kwargs["method"]
        payload = mock_api.call_args.kwargs["payload"]
        self.assertEqual("repos/kevin-sakemaer/relais/issues", endpoint)
        self.assertEqual("POST", method)
        self.assertEqual({"title": clean_title, "body": clean_body}, payload)
        self.assertNotIn("labels", payload)
        created = json.loads(stdout.getvalue())
        self.assertEqual(77, created["number"])
        self.assertEqual([], created["labels"])

        for forbidden_flag in ("--label", "--labels"):
            with contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as ctx:
                    self.mod.main(
                        ["create", "--title", clean_title, "--body", clean_body, forbidden_flag, "bug"]
                    )
                self.assertEqual(2, ctx.exception.code)

    def test_list_open_filters_out_pull_requests(self) -> None:
        fake_response = [
            {
                "number": 10,
                "title": "Real issue",
                "html_url": "https://github.com/kevin-sakemaer/relais/issues/10",
                "labels": [{"name": "bug"}],
            },
            {
                "number": 11,
                "title": "Pull request entry",
                "html_url": "https://github.com/kevin-sakemaer/relais/pull/11",
                "labels": [],
                "pull_request": {"url": "https://api.github.com/repos/o/r/pulls/11"},
            },
        ]
        stdout = io.StringIO()
        with (
            mock.patch.object(self.mod, "run_gh_api", return_value=fake_response) as mock_api,
            contextlib.redirect_stdout(stdout),
        ):
            rc = self.mod.main(["list-open", "--limit", "5"])
        self.assertEqual(0, rc)
        mock_api.assert_called_once()
        items = json.loads(stdout.getvalue())
        self.assertEqual(
            [
                {
                    "number": 10,
                    "title": "Real issue",
                    "url": "https://github.com/kevin-sakemaer/relais/issues/10",
                    "labels": ["bug"],
                }
            ],
            items,
        )


if __name__ == "__main__":
    unittest.main()
