#!/usr/bin/env python3
"""Deterministic helper for opening simple, privacy-checked, unlabeled GitHub issues.

Scans draft titles and bodies for secrets and personal information before invoking
the GitHub REST API via `gh api`, and structurally omits `labels` so newly opened
issues are picked up by `scripts/triage-issues.py collect` (`new_unlabeled`).
Uses Python 3.12 standard library only.
"""

from __future__ import annotations

import argparse
import ipaddress
import json
import pathlib
import re
import subprocess
import sys
from typing import Any

REPO_ROOT = pathlib.Path(__file__).resolve().parents[1]
DEFAULT_REPO = "kevin-sakemaer/relais"

MAX_TITLE_CHARS = 256
MAX_BODY_CHARS = 20000

_PEM_PRIVATE_KEY_RE = re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")
_GITHUB_TOKEN_RE = re.compile(
    r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b"
)
_AWS_ACCESS_KEY_RE = re.compile(r"\bAKIA[0-9A-Z]{16}\b")
_BEARER_HEADER_RE = re.compile(
    r"(?i)\bAuthorization\s*:\s*Bearer\s+[A-Za-z0-9._~+/=-]{12,}"
)
_SECRET_ASSIGNMENT_RE = re.compile(
    r"""(?i)\b(?:relais\.keystore\.password|relais\.key\.password|"""
    r"""RELAIS_KEYSTORE_PASSWORD|RELAIS_KEY_PASSWORD|"""
    r"""passphrase|password|api[_-]?key|secret[_-]?key|access[_-]?token|private[_-]?key)"""
    r"""\s*[:=]\s*["']?([^\s"'<>]{4,})["']?"""
)

_RETICULUM_HASH_RE = re.compile(
    r"(?<![0-9a-fA-F])([0-9a-fA-F]{32}|[0-9a-fA-F]{64})(?![0-9a-fA-F])"
)
_IPV4_RE = re.compile(r"(?<![\w.])(\d{1,3}(?:\.\d{1,3}){3})(?![\w.])")
_IPV6_RE = re.compile(r"(?<![A-Za-z0-9:])([0-9a-fA-F:]{3,39})(?![A-Za-z0-9:])")

_GPS_PAIR_RE = re.compile(
    r"(?<![\d.-])([+-]?\d{1,2}\.\d{3,})\s*[,;/]\s*([+-]?\d{1,3}\.\d{3,})(?![\d.])"
)
_GPS_LAT_RE = re.compile(r"(?i)\b(?:lat(?:itude)?)\s*[:=]\s*([+-]?\d{1,2}\.\d{2,})")
_GPS_LON_RE = re.compile(r"(?i)\b(?:lon(?:g|gitude)?|lng)\s*[:=]\s*([+-]?\d{1,3}\.\d{2,})")

_UNIX_HOME_PATH_RE = re.compile(r"""/(?:home|Users)/[A-Za-z0-9._-]+(?:/[^\s"'`<>)]*)?""")
_WIN_USER_PATH_RE = re.compile(
    r"""[A-Za-z]:[\\/]Users[\\/][A-Za-z0-9._-]+(?:[\\/][^\s"'`<>)]*)?"""
)
_EMAIL_RE = re.compile(r"\b([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})\b")
_PHONE_RE = re.compile(
    r"(?<!\w)(\+[1-9]\d{0,2}[\s.-]?(?:\(?\d{1,4}\)?[\s.-]?){2,4}\d{2,4})(?!\w)"
)

_SECRET_PLACEHOLDERS = frozenset(
    {
        "redacted",
        "masked",
        "hidden",
        "placeholder",
        "example",
        "changeme",
        "none",
        "null",
        "true",
        "false",
        "empty",
        "missing",
        "wrong",
        "invalid",
        "required",
        "optional",
    }
)

_RETICULUM_HASH_PLACEHOLDERS = frozenset({"0123456789abcdef0123456789abcdef"})

_DOC_IPV4_NETS = (
    ipaddress.IPv4Network("192.0.2.0/24"),
    ipaddress.IPv4Network("198.51.100.0/24"),
    ipaddress.IPv4Network("203.0.113.0/24"),
)
_DOC_IPV6_NET = ipaddress.IPv6Network("2001:db8::/32")

_SAFE_EMAIL_DOMAINS = frozenset(
    {
        "example.com",
        "example.org",
        "example.net",
        "users.noreply.github.com",
    }
)


def _redact_sample(category: str, raw: str) -> str:
    """Return a heavily redacted preview token without echoing sensitive values."""
    if category in {"private_key_or_pem", "api_token_or_secret"}:
        return "[redacted]"
    if len(raw) <= 6:
        return "[redacted]"
    return f"{raw[:3]}...{raw[-2:]}"


def _is_secret_placeholder(value: str) -> bool:
    stripped = value.strip().rstrip(".,;)")
    lower = stripped.lower()
    if lower in _SECRET_PLACEHOLDERS:
        return True
    if all(ch in "*xX•." for ch in stripped):
        return True
    return False


def _add_finding(
    findings: list[dict[str, Any]],
    category: str,
    line_no: int,
    raw: str,
    reason: str,
) -> None:
    findings.append(
        {
            "category": category,
            "line": line_no,
            "redacted_sample": _redact_sample(category, raw),
            "reason": reason,
        }
    )


def scan_personal_info(text: str) -> list[dict[str, Any]]:
    """Scan text line-by-line for secrets and personal info, returning redacted findings."""
    findings: list[dict[str, Any]] = []
    for line_no, line in enumerate((text or "").splitlines(), start=1):
        for match in _PEM_PRIVATE_KEY_RE.finditer(line):
            _add_finding(
                findings,
                "private_key_or_pem",
                line_no,
                match.group(0),
                "PEM private key block detected",
            )

        for pattern, reason in (
            (_GITHUB_TOKEN_RE, "GitHub token detected"),
            (_AWS_ACCESS_KEY_RE, "AWS access key ID detected"),
            (_BEARER_HEADER_RE, "Bearer authorization header detected"),
        ):
            for match in pattern.finditer(line):
                _add_finding(findings, "api_token_or_secret", line_no, match.group(0), reason)

        for match in _SECRET_ASSIGNMENT_RE.finditer(line):
            value = match.group(1)
            if not _is_secret_placeholder(value):
                _add_finding(
                    findings,
                    "api_token_or_secret",
                    line_no,
                    value,
                    "Secret, token, password, or passphrase assignment detected",
                )

        for match in _RETICULUM_HASH_RE.finditer(line):
            token = match.group(1)
            lower = token.lower()
            if len(set(lower)) <= 1 or lower in _RETICULUM_HASH_PLACEHOLDERS:
                continue
            _add_finding(
                findings,
                "reticulum_hash",
                line_no,
                token,
                "Potential Reticulum destination hash or full key hex string detected",
            )

        for match in _IPV4_RE.finditer(line):
            token = match.group(1)
            try:
                ip = ipaddress.IPv4Address(token)
            except ValueError:
                continue
            if (
                ip.is_loopback
                or ip.is_unspecified
                or token == "255.255.255.255"
                or ip.is_multicast
                or any(ip in net for net in _DOC_IPV4_NETS)
            ):
                continue
            _add_finding(
                findings,
                "ip_address",
                line_no,
                token,
                "Non-documentation IPv4 address detected",
            )

        for match in _IPV6_RE.finditer(line):
            token = match.group(1)
            if token.count(":") < 2:
                continue
            try:
                ip = ipaddress.IPv6Address(token)
            except ValueError:
                continue
            if (
                ip.is_loopback
                or ip.is_unspecified
                or ip.is_multicast
                or ip in _DOC_IPV6_NET
            ):
                continue
            _add_finding(
                findings,
                "ip_address",
                line_no,
                token,
                "Non-documentation IPv6 address detected",
            )

        for match in _GPS_PAIR_RE.finditer(line):
            lat = float(match.group(1))
            lon = float(match.group(2))
            if -90.0 <= lat <= 90.0 and -180.0 <= lon <= 180.0:
                _add_finding(
                    findings,
                    "gps_coordinates",
                    line_no,
                    match.group(0),
                    "Potential GPS latitude/longitude pair detected",
                )

        for match in _GPS_LAT_RE.finditer(line):
            lat = float(match.group(1))
            if -90.0 <= lat <= 90.0:
                _add_finding(
                    findings,
                    "gps_coordinates",
                    line_no,
                    match.group(0),
                    "Labeled latitude coordinate detected",
                )

        for match in _GPS_LON_RE.finditer(line):
            lon = float(match.group(1))
            if -180.0 <= lon <= 180.0:
                _add_finding(
                    findings,
                    "gps_coordinates",
                    line_no,
                    match.group(0),
                    "Labeled longitude coordinate detected",
                )

        for match in _UNIX_HOME_PATH_RE.finditer(line):
            _add_finding(
                findings,
                "local_filesystem_path",
                line_no,
                match.group(0),
                "Local Unix home directory path detected",
            )

        for match in _WIN_USER_PATH_RE.finditer(line):
            _add_finding(
                findings,
                "local_filesystem_path",
                line_no,
                match.group(0),
                "Local Windows user directory path detected",
            )

        for match in _EMAIL_RE.finditer(line):
            addr = match.group(1)
            domain = addr.rsplit("@", 1)[1].lower()
            if domain in _SAFE_EMAIL_DOMAINS:
                continue
            _add_finding(
                findings,
                "email_address",
                line_no,
                addr,
                "Email address detected",
            )

        for match in _PHONE_RE.finditer(line):
            token = match.group(1)
            digit_count = sum(ch.isdigit() for ch in token)
            if 9 <= digit_count <= 15:
                _add_finding(
                    findings,
                    "phone_number",
                    line_no,
                    token,
                    "Potential international phone number detected",
                )

    return findings


def validate_issue_draft(title: str, body: str) -> dict[str, Any]:
    """Validate basic issue structure and ensure title/body contain no detected PII."""
    errors: list[str] = []
    findings: list[dict[str, Any]] = []

    raw_title = title or ""
    raw_body = body or ""
    clean_title = raw_title.strip()
    clean_body = raw_body.strip()

    if not clean_title:
        errors.append("title must be a non-empty single-line string")
    elif "\n" in clean_title or "\r" in clean_title:
        errors.append("title must be a single line")
    if len(clean_title) > MAX_TITLE_CHARS:
        errors.append(f"title exceeds {MAX_TITLE_CHARS} characters ({len(clean_title)})")

    if not clean_body:
        errors.append("body must be non-empty")
    if len(clean_body) > MAX_BODY_CHARS:
        errors.append(f"body exceeds {MAX_BODY_CHARS} characters ({len(clean_body)})")

    for finding in scan_personal_info(raw_title):
        tagged = dict(finding)
        tagged["field"] = "title"
        findings.append(tagged)

    for finding in scan_personal_info(raw_body):
        tagged = dict(finding)
        tagged["field"] = "body"
        findings.append(tagged)

    if findings:
        errors.append(
            f"personal info or secret detected ({len(findings)} finding(s)); "
            "redact before opening a public issue"
        )

    return {
        "ok": not errors,
        "errors": errors,
        "findings": findings,
    }


def _extract_label_names(issue: dict[str, Any]) -> list[str]:
    names: list[str] = []
    for item in issue.get("labels", []):
        if isinstance(item, dict) and isinstance(item.get("name"), str):
            names.append(item["name"])
        elif isinstance(item, str):
            names.append(item)
    return names


def run_gh_api(
    endpoint: str,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
) -> Any:
    """Invoke GitHub REST API via `gh api`, returning parsed JSON or None for 204."""
    cmd = ["gh", "api", "-X", method, endpoint]
    stdin_data: str | None = None
    if payload is not None:
        cmd.extend(["--input", "-"])
        stdin_data = json.dumps(payload)

    proc = subprocess.run(
        cmd,
        input=stdin_data,
        text=True,
        capture_output=True,
        check=False,
    )
    if proc.returncode != 0:
        detail = (proc.stderr or proc.stdout).strip()
        raise RuntimeError(f"gh api {method} {endpoint} failed ({proc.returncode}): {detail}")
    stdout = proc.stdout.strip()
    if not stdout:
        return None
    return json.loads(stdout)


def _read_body_arg(body: str | None, body_file: str | None) -> str:
    if body is not None:
        return body
    if body_file == "-":
        return sys.stdin.read()
    assert body_file is not None
    return pathlib.Path(body_file).read_text(encoding="utf-8")


def cmd_list_open(args: argparse.Namespace) -> int:
    limit = max(1, int(args.limit))
    per_page = min(max(limit * 2, 30), 100)
    endpoint = (
        f"repos/{args.repo}/issues?state=open&per_page={per_page}"
        "&sort=updated&direction=desc"
    )
    raw = run_gh_api(endpoint, method="GET")
    if not isinstance(raw, list):
        raise RuntimeError(f"Expected list from GitHub API, got {type(raw).__name__}")
    items: list[dict[str, Any]] = []
    for entry in raw:
        if not isinstance(entry, dict) or "pull_request" in entry:
            continue
        items.append(
            {
                "number": int(entry["number"]),
                "title": str(entry.get("title") or ""),
                "url": str(entry.get("html_url") or ""),
                "labels": _extract_label_names(entry),
            }
        )
        if len(items) >= limit:
            break
    print(json.dumps(items, indent=2))
    return 0


def cmd_check(args: argparse.Namespace) -> int:
    body = _read_body_arg(args.body, args.body_file)
    result = validate_issue_draft(args.title, body)
    print(json.dumps(result, indent=2))
    return 0 if result["ok"] else 2


def cmd_create(args: argparse.Namespace) -> int:
    body = _read_body_arg(args.body, args.body_file)
    result = validate_issue_draft(args.title, body)
    if not result["ok"]:
        print(json.dumps(result, indent=2), file=sys.stderr)
        return 2

    clean_title = args.title.strip()
    clean_body = body.strip()
    if args.dry_run:
        print(
            json.dumps(
                {
                    "dry_run": True,
                    "repo": args.repo,
                    "title": clean_title,
                    "labels": [],
                    "body": clean_body,
                    "privacy_check": "passed",
                },
                indent=2,
            )
        )
        return 0

    # Intentionally omit `labels` so `scripts/triage-issues.py` collects `new_unlabeled`.
    payload = {"title": clean_title, "body": clean_body}
    resp = run_gh_api(f"repos/{args.repo}/issues", method="POST", payload=payload)
    if not isinstance(resp, dict) or "number" not in resp or "html_url" not in resp:
        raise RuntimeError(f"Unexpected GitHub API response for issue creation: {resp!r}")
    print(
        json.dumps(
            {
                "number": int(resp["number"]),
                "url": str(resp["html_url"]),
                "labels": _extract_label_names(resp),
            },
            indent=2,
        )
    )
    return 0


def _add_draft_args(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("--title", required=True, help="Issue title (single line, English)")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--body", help="Issue body Markdown text")
    group.add_argument("--body-file", help="Path to issue body Markdown file (or '-' for stdin)")


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    list_parser = sub.add_parser(
        "list-open",
        help="List recent open non-PR issues for quick duplicate checking",
    )
    list_parser.add_argument("--repo", default=DEFAULT_REPO, help="Target owner/repo")
    list_parser.add_argument("--limit", type=int, default=30, help="Max issues to return")
    list_parser.set_defaults(func=cmd_list_open)

    check_parser = sub.add_parser(
        "check",
        help="Validate issue title/body structure and scan for personal info or secrets",
    )
    _add_draft_args(check_parser)
    check_parser.set_defaults(func=cmd_check)

    create_parser = sub.add_parser(
        "create",
        help="Validate and create an unlabeled GitHub issue via REST API",
    )
    _add_draft_args(create_parser)
    create_parser.add_argument("--repo", default=DEFAULT_REPO, help="Target owner/repo")
    create_parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Run all checks and print preview JSON without calling GitHub",
    )
    create_parser.set_defaults(func=cmd_create)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)
    try:
        return int(args.func(args))
    except (OSError, RuntimeError, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
