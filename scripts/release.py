#!/usr/bin/env python3
"""Deterministic release CLI for Relais (weekly 0.x.0 minor & manual 0.x.y patch releases)."""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import textwrap
from typing import Any
from zoneinfo import ZoneInfo

ROOT = pathlib.Path(__file__).resolve().parent.parent
SHARED_CORE_REL = pathlib.Path("relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core")
METAINFO_REL = pathlib.Path("packaging/linux/fr.sakemaer.relais.metainfo.xml")

SCHEMA_VERSION = 1
MAX_CHANGELOG_LINES = 390
HARD_CHANGELOG_LIMIT = 400

CATEGORY_HEADINGS: dict[str, tuple[str, str]] = {
    "CALLS": ("Calls & Video", "Appels & Visio"),
    "CONVERSATIONS": ("Conversations", "Conversations"),
    "CONTACTS": ("Contacts", "Contacts"),
    "NETWORK": ("Network & Relays", "Réseau & Relais"),
    "SETTINGS": ("Settings & Security", "Paramètres & Sécurité"),
    "GENERAL": ("Misc", "Divers"),
}

_SEMVER_PLAIN_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")
_SEMVER_TAG_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?$")
_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
_PR_NUM_RE = re.compile(r"\(#(\d+)\)")

_EXCLUDED_EXACT = {
    "version.properties",
    "packaging/linux/fr.sakemaer.relais.metainfo.xml",
    "reticulum-core/LICENSE",
    "relais-lxst/LICENSE",
    "relais-lxst/NOTICE",
    "relais-video/LICENSE",
}
_EXCLUDED_PREFIXES = (
    "docs/",
    "site/",
    ".agents/",
    ".github/",
    "scripts/",
    "architecture/",
)
_EXCLUDED_TEST_MARKERS = (
    "/src/test/",
    "/src/commonTest/",
    "/src/androidTest/",
    "/src/desktopTest/",
)
_PROD_SRC_RE = re.compile(
    r"^(?:app|desktop|relais-core|reticulum-core|relais-lxst|relais-video|android-reticulum-runtime)/src/main/"
)
_SHARED_SRC_RE = re.compile(r"^relais-shared/src/(?:commonMain|androidMain|desktopMain)/")
_GRADLE_BUILD_FILES = {
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "app/build.gradle.kts",
    "desktop/build.gradle.kts",
    "relais-shared/build.gradle.kts",
    "relais-core/build.gradle.kts",
    "reticulum-core/build.gradle.kts",
    "relais-lxst/build.gradle.kts",
    "relais-video/build.gradle.kts",
    "android-reticulum-runtime/build.gradle.kts",
}

_PRIVACY_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("local Linux path", re.compile(r"(?:/var/home/|/home/)[A-Za-z0-9._-]+/")),
    ("local macOS path", re.compile(r"/Users/[A-Za-z0-9._-]+/")),
    ("local Windows path", re.compile(r"C:\\{1,2}Users\\{1,2}[A-Za-z0-9._-]+\\{1,2}")),
    ("private key block", re.compile(r"BEGIN [A-Z0-9 ]*PRIVATE KEY")),
    ("long hex hash", re.compile(r"\b[0-9a-fA-F]{32,}\b")),
    (
        "private RFC1918 IP",
        re.compile(
            r"\b(?:10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|"
            r"172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})\b"
        ),
    ),
)


def compute_next_version(current_version: str, bump: str) -> str:
    """Compute the next X.Y.Z version for a minor (0.x.0) or patch (0.x.y) bump."""
    m = _SEMVER_PLAIN_RE.match(current_version.strip())
    if not m:
        raise ValueError(f"Invalid current version '{current_version}'; expected X.Y.Z")
    major, minor, patch = int(m.group(1)), int(m.group(2)), int(m.group(3))
    if bump == "minor":
        return f"{major}.{minor + 1}.0"
    if bump == "patch":
        return f"{major}.{minor}.{patch + 1}"
    raise ValueError(f"Invalid bump '{bump}'; expected 'minor' or 'patch'")


def is_release_worthy_path(path: str) -> bool:
    """Return True only if path impacts application code, native libs, packaging, or Gradle build."""
    p = path.replace("\\", "/").strip()
    while p.startswith("./"):
        p = p[2:]
    if not p:
        return False
    if p in _EXCLUDED_EXACT:
        return False
    if any(p.startswith(prefix) for prefix in _EXCLUDED_PREFIXES):
        return False
    if any(marker in p for marker in _EXCLUDED_TEST_MARKERS):
        return False
    if _PROD_SRC_RE.match(p) or _SHARED_SRC_RE.match(p):
        return True
    if p.startswith("native/") or p.startswith("packaging/") or p.startswith("gradle/"):
        return True
    if p in _GRADLE_BUILD_FILES:
        return True
    return False


def _parse_semver_key(tag: str) -> tuple[int, int, int, int, str] | None:
    m = _SEMVER_TAG_RE.match(tag.strip())
    if not m:
        return None
    major, minor, patch = int(m.group(1)), int(m.group(2)), int(m.group(3))
    prerelease = m.group(4) or ""
    return (major, minor, patch, 0 if prerelease else 1, prerelease)


def _run(
    cmd: list[str],
    cwd: pathlib.Path,
    *,
    check: bool = True,
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(cmd, cwd=cwd, text=True, capture_output=True, check=check)


def read_versions(repo_root: pathlib.Path) -> tuple[str, int]:
    props_path = repo_root / "version.properties"
    props_text = props_path.read_text(encoding="utf-8")
    ver_m = re.search(r"^versionName\s*=\s*(.+)$", props_text, re.M)
    code_m = re.search(r"^versionCode\s*=\s*(\d+)\s*$", props_text, re.M)
    if not ver_m or not code_m:
        raise SystemExit(f"Unable to parse versionName / versionCode in {props_path}")
    return ver_m.group(1).strip(), int(code_m.group(1))


def find_latest_semver_tag(repo_root: pathlib.Path) -> str | None:
    """Return the highest v* semver git tag in repo_root, or None if none exist."""
    res = _run(["git", "tag", "-l", "v*"], repo_root)
    best_tag: str | None = None
    best_key: tuple[int, int, int, int, str] | None = None
    for raw in res.stdout.splitlines():
        tag = raw.strip()
        key = _parse_semver_key(tag)
        if key is None:
            continue
        if best_key is None or key > best_key:
            best_key = key
            best_tag = tag
    return best_tag


def _tag_exists(repo_root: pathlib.Path, tag: str, *, check_remote: bool) -> bool:
    local = _run(["git", "tag", "-l", tag], repo_root)
    if any(line.strip() == tag for line in local.stdout.splitlines()):
        return True
    if check_remote:
        remote = _run(
            ["git", "ls-remote", "--exit-code", "--tags", "origin", f"refs/tags/{tag}"],
            repo_root,
            check=False,
        )
        if remote.returncode == 0 and remote.stdout.strip():
            return True
    return False


def _list_open_release_prs(repo_root: pathlib.Path) -> list[dict[str, Any]]:
    res = _run(
        ["gh", "pr", "list", "--state", "open", "--json", "number,title,headRefName,url"],
        repo_root,
        check=False,
    )
    if res.returncode != 0 or not res.stdout.strip():
        return []
    try:
        data = json.loads(res.stdout)
    except json.JSONDecodeError:
        return []
    if not isinstance(data, list):
        return []
    out: list[dict[str, Any]] = []
    for item in data:
        if isinstance(item, dict) and str(item.get("headRefName", "")).startswith("release/v"):
            out.append(
                {
                    "number": item.get("number"),
                    "title": item.get("title"),
                    "headRefName": item.get("headRefName"),
                    "url": item.get("url"),
                }
            )
    return out


def _validate_date(raw_date: str) -> str:
    value = raw_date.strip()
    if not _DATE_RE.match(value):
        raise ValueError(f"Invalid date '{raw_date}'; expected YYYY-MM-DD")
    dt.date.fromisoformat(value)
    return value


def collect_inbox(
    repo_root: pathlib.Path,
    bump: str,
    *,
    since_tag: str | None = None,
    release_date: str | None = None,
    use_gh: bool = True,
) -> dict[str, Any]:
    current_version, current_version_code = read_versions(repo_root)
    target_version = compute_next_version(current_version, bump)
    target_version_code = current_version_code + 1
    target_tag = f"v{target_version}"
    head_sha = _run(["git", "rev-parse", "HEAD"], repo_root).stdout.strip()
    date_str = (
        _validate_date(release_date)
        if release_date
        else dt.datetime.now(ZoneInfo("Europe/Paris")).date().isoformat()
    )
    latest_tag = since_tag.strip() if since_tag else find_latest_semver_tag(repo_root)

    status: str | None = None
    if _tag_exists(repo_root, target_tag, check_remote=use_gh):
        status = "tag_exists"

    open_release_prs = _list_open_release_prs(repo_root) if use_gh else []
    if status is None and open_release_prs:
        status = "already_open_pr"

    rev_range = f"{latest_tag}..HEAD" if latest_tag else "HEAD"
    rev_res = _run(["git", "rev-list", "--reverse", rev_range], repo_root)
    commit_shas = [line.strip() for line in rev_res.stdout.splitlines() if line.strip()]

    app_impacting_commits: list[dict[str, Any]] = []
    skipped_commits_count = 0

    for sha in commit_shas:
        meta = _run(["git", "show", "-s", "--format=%s%x1f%b", sha], repo_root).stdout
        parts = meta.split("\x1f", 1)
        subject = parts[0].strip()
        body = (parts[1].strip() if len(parts) > 1 else "")[:1500]
        diff_res = _run(
            ["git", "diff-tree", "--no-commit-id", "--name-only", "-r", "-m", "--root", sha],
            repo_root,
        )
        seen: set[str] = set()
        files: list[str] = []
        for raw_file in diff_res.stdout.splitlines():
            fpath = raw_file.strip()
            if fpath and fpath not in seen:
                seen.add(fpath)
                files.append(fpath)
        release_files = [f for f in files if is_release_worthy_path(f)]
        if not release_files:
            skipped_commits_count += 1
            continue
        pr_m = _PR_NUM_RE.search(subject)
        app_impacting_commits.append(
            {
                "sha": sha,
                "short_sha": sha[:7],
                "subject": subject,
                "body": body,
                "pr_number": int(pr_m.group(1)) if pr_m else None,
                "files": files,
                "release_worthy_files": release_files,
            }
        )

    if status is None:
        status = "ready" if app_impacting_commits else "skip_no_app_changes"

    return {
        "schema_version": SCHEMA_VERSION,
        "status": status,
        "bump": bump,
        "head_sha": head_sha,
        "latest_tag": latest_tag,
        "current_version": current_version,
        "current_version_code": current_version_code,
        "target_version": target_version,
        "target_version_code": target_version_code,
        "target_tag": target_tag,
        "release_date": date_str,
        "open_release_prs": open_release_prs,
        "app_impacting_commits": app_impacting_commits,
        "skipped_commits_count": skipped_commits_count,
        "valid_categories": {
            cat: {"en": en, "fr": fr} for cat, (en, fr) in CATEGORY_HEADINGS.items()
        },
    }


def _check_privacy_string(label: str, text: str, errors: list[str]) -> None:
    for kind, pattern in _PRIVACY_PATTERNS:
        if pattern.search(text):
            errors.append(f"{label} contains forbidden {kind}")


def _validate_localized_pair(label: str, obj: Any, errors: list[str]) -> None:
    if not isinstance(obj, dict):
        errors.append(f"{label} must be an object with non-empty 'en' and 'fr' strings")
        return
    for lang in ("en", "fr"):
        val = obj.get(lang)
        if not isinstance(val, str) or not val.strip():
            errors.append(f"{label}.{lang} must be a non-empty string")
        else:
            _check_privacy_string(f"{label}.{lang}", val, errors)


def validate_plan(inbox: dict[str, Any], plan: dict[str, Any]) -> list[str]:
    """Validate a release plan JSON object against a collected inbox JSON object."""
    errors: list[str] = []
    if not isinstance(plan, dict):
        return ["plan must be a JSON object"]
    if plan.get("schema_version") != SCHEMA_VERSION:
        errors.append(f"schema_version must be {SCHEMA_VERSION}")

    for field in ("head_sha", "target_version", "target_version_code", "release_date"):
        if plan.get(field) != inbox.get(field):
            errors.append(
                f"{field} mismatch: plan={plan.get(field)!r} vs inbox={inbox.get(field)!r}"
            )

    outcome = plan.get("outcome")
    if outcome not in {"release", "skip"}:
        errors.append("outcome must be 'release' or 'skip'")
        return errors

    if outcome == "skip":
        reason = plan.get("skip_reason")
        if not isinstance(reason, str) or not reason.strip():
            errors.append("skip_reason must be a non-empty string when outcome is 'skip'")
        else:
            _check_privacy_string("skip_reason", reason, errors)
        return errors

    if inbox.get("status") != "ready":
        errors.append(f"cannot prepare release when inbox status is '{inbox.get('status')}'")

    _validate_localized_pair("title", plan.get("title"), errors)

    sections = plan.get("sections")
    if not isinstance(sections, list) or not sections:
        errors.append("sections must be a non-empty list")
        return errors

    seen_categories: set[str] = set()
    for idx, section in enumerate(sections):
        sec_label = f"sections[{idx}]"
        if not isinstance(section, dict):
            errors.append(f"{sec_label} must be an object")
            continue
        category = section.get("category")
        if not isinstance(category, str) or category not in CATEGORY_HEADINGS:
            errors.append(
                f"{sec_label}.category '{category}' invalid; expected one of {sorted(CATEGORY_HEADINGS)}"
            )
        elif category in seen_categories:
            errors.append(f"{sec_label}.category '{category}' is duplicated")
        else:
            seen_categories.add(category)

        _validate_localized_pair(f"{sec_label}.heading", section.get("heading"), errors)

        items = section.get("items")
        if not isinstance(items, list) or not items:
            errors.append(f"{sec_label}.items must be a non-empty list")
            continue
        for item_idx, item in enumerate(items):
            _validate_localized_pair(f"{sec_label}.items[{item_idx}]", item, errors)

    return errors


def escape_kt_string(value: str) -> str:
    """Escape a Python string for safe embedding in a Kotlin double-quoted string literal."""
    return (
        value.replace("\\", "\\\\")
        .replace('"', '\\"')
        .replace("\r\n", "\\n")
        .replace("\r", "\\n")
        .replace("\n", "\\n")
        .replace("\t", "\\t")
        .replace("$", "\\$")
    )


def _extract_balanced(text: str, open_idx: int) -> tuple[str, int]:
    depth = 0
    in_str = False
    escaped = False
    i = open_idx
    while i < len(text):
        ch = text[i]
        if in_str:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_str = False
        else:
            if ch == '"':
                in_str = True
            elif ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    return text[open_idx + 1 : i], i + 1
        i += 1
    raise ValueError("Unbalanced parentheses while parsing SharedChangelog")


def _parse_changelog_file(text: str) -> tuple[str, list[str], str, str]:
    """Return (header_including_listOf_open, dedented_entry_blocks, footer, archive_symbol)."""
    decl_m = re.search(
        r"val\s+[A-Za-z_][A-Za-z0-9_]*\s*:\s*List<SharedChangelogEntry>\s*=\s*listOf\(",
        text,
    )
    if not decl_m:
        raise ValueError("Could not locate List<SharedChangelogEntry> = listOf( declaration")
    open_paren_idx = decl_m.end() - 1
    _, close_idx = _extract_balanced(text, open_paren_idx)

    header = text[: decl_m.end()]
    if not header.endswith("\n"):
        header += "\n"
    list_body = text[decl_m.end() : close_idx - 1]
    footer = text[close_idx - 1 :]

    entries: list[str] = []
    pos = 0
    while True:
        idx = list_body.find("SharedChangelogEntry(", pos)
        if idx == -1:
            break
        line_start = list_body.rfind("\n", 0, idx)
        start = 0 if line_start == -1 else line_start + 1
        _, after_paren = _extract_balanced(list_body, idx + len("SharedChangelogEntry"))
        end = after_paren
        if end < len(list_body) and list_body[end] == ",":
            end += 1
        raw_entry = list_body[start:end].rstrip()
        if not raw_entry.endswith(","):
            raw_entry += ","
        entries.append(textwrap.dedent(raw_entry))
        pos = end

    sym_m = re.search(r"^\)\s*\+\s*([A-Za-z_][A-Za-z0-9_]*)", footer)
    archive_symbol = sym_m.group(1) if sym_m else ""
    return header, entries, footer, archive_symbol


def _render_changelog_file(header: str, entries: list[str], footer: str, indent: str) -> str:
    indented = "\n".join(textwrap.indent(entry.rstrip("\n"), indent) for entry in entries)
    clean_header = header if header.endswith("\n") else header + "\n"
    clean_footer = footer.lstrip("\n")
    return f"{clean_header}{indented}\n{clean_footer}"


def _entry_version(entry_block: str) -> str | None:
    m = re.search(r'version\s*=\s*"([^"]+)"', entry_block)
    return m.group(1).strip() if m else None


def format_changelog_entry(plan: dict[str, Any]) -> str:
    """Format a validated release plan into a dedented SharedChangelogEntry Kotlin block."""
    version = escape_kt_string(str(plan["target_version"]).strip())
    date_str = escape_kt_string(str(plan["release_date"]).strip())
    title_en = escape_kt_string(plan["title"]["en"].strip())
    title_fr = escape_kt_string(plan["title"]["fr"].strip())

    lines = [
        "SharedChangelogEntry(",
        f'    version = "{version}",',
        f'    date = "{date_str}",',
        "    title = SharedLocalizedText(",
        f'        en = "{title_en}",',
        f'        fr = "{title_fr}",',
        "    ),",
        "    sections = listOf(",
    ]
    for section in plan["sections"]:
        cat = section["category"]
        head_en = escape_kt_string(section["heading"]["en"].strip())
        head_fr = escape_kt_string(section["heading"]["fr"].strip())
        lines.extend(
            [
                "        SharedChangelogSection(",
                f"            category = SharedChangelogCategory.{cat},",
                f'            heading = SharedLocalizedText(en = "{head_en}", fr = "{head_fr}"),',
                "            items = listOf(",
            ]
        )
        for item in section["items"]:
            it_en = escape_kt_string(item["en"].strip())
            it_fr = escape_kt_string(item["fr"].strip())
            lines.extend(
                [
                    "                SharedLocalizedText(",
                    f'                    en = "{it_en}",',
                    f'                    fr = "{it_fr}",',
                    "                ),",
                ]
            )
        lines.extend(["            ),", "        ),"])
    lines.extend(["    ),", "),"])
    return "\n".join(lines)


def _line_count(text: str) -> int:
    return len(text.splitlines())


def _find_archive_file_for_symbol(shared_core_dir: pathlib.Path, symbol: str) -> pathlib.Path | None:
    pattern = re.compile(rf"\bval\s+{re.escape(symbol)}\s*:\s*List<SharedChangelogEntry>\s*=")
    for path in sorted(shared_core_dir.glob("SharedChangelogArchive*.kt")):
        if pattern.search(path.read_text(encoding="utf-8")):
            return path
    return None


def _next_archive_slot(shared_core_dir: pathlib.Path, reserved: set[int]) -> tuple[int, pathlib.Path, str]:
    num = 1
    while True:
        path = shared_core_dir / f"SharedChangelogArchive{num:03d}.kt"
        if num not in reserved and not path.exists():
            return num, path, f"sharedChangelogArchive{num:03d}Releases"
        num += 1


def _render_numbered_archive(symbol: str, entries: list[str], prev_symbol: str) -> str:
    header = (
        "package fr.sakemaer.relais.shared.core\n\n"
        f"internal val {symbol}: List<SharedChangelogEntry> = listOf(\n"
    )
    footer = f") + {prev_symbol}\n"
    return _render_changelog_file(header, entries, footer, "    ")


def _atomic_write(path: pathlib.Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{path.name}.", dir=path.parent)
    tmp_path = pathlib.Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="") as fh:
            fh.write(content)
        os.replace(tmp_path, path)
    except Exception:
        if tmp_path.exists():
            tmp_path.unlink()
        raise


def _stage_release_changes(
    repo_root: pathlib.Path,
    plan: dict[str, Any],
) -> dict[pathlib.Path, str]:
    target_version = str(plan["target_version"]).strip()
    target_version_code = int(plan["target_version_code"])
    release_date = str(plan["release_date"]).strip()

    shared_core_dir = repo_root / SHARED_CORE_REL
    main_changelog_path = shared_core_dir / "SharedChangelog.kt"
    all_changelog_files = [
        main_changelog_path,
        *sorted(shared_core_dir.glob("SharedChangelogArchive*.kt")),
    ]
    for src_path in all_changelog_files:
        if not src_path.is_file():
            continue
        _, existing_entries, _, _ = _parse_changelog_file(src_path.read_text(encoding="utf-8"))
        if any(_entry_version(e) == target_version for e in existing_entries):
            raise ValueError(f"Version '{target_version}' already exists in {src_path.name}")

    staged: dict[pathlib.Path, str] = {}

    main_header, main_entries, main_footer, prev_symbol = _parse_changelog_file(
        main_changelog_path.read_text(encoding="utf-8")
    )
    new_entry = format_changelog_entry(plan)
    updated_main_entries = [new_entry, *main_entries]
    overflow: list[str] = []

    main_text = _render_changelog_file(main_header, updated_main_entries, main_footer, "        ")
    while _line_count(main_text) > MAX_CHANGELOG_LINES and len(updated_main_entries) > 1:
        overflow.insert(0, updated_main_entries.pop())
        main_text = _render_changelog_file(main_header, updated_main_entries, main_footer, "        ")

    if _line_count(main_text) > MAX_CHANGELOG_LINES:
        raise ValueError(
            f"SharedChangelog.kt still exceeds {MAX_CHANGELOG_LINES} lines with a single entry "
            f"({_line_count(main_text)} lines)"
        )

    if overflow:
        if not prev_symbol:
            raise ValueError("SharedChangelog.kt missing archive concatenation footer ') + <symbol>'")
        archive_path = _find_archive_file_for_symbol(shared_core_dir, prev_symbol)
        if archive_path is None:
            raise ValueError(f"Could not locate archive file defining '{prev_symbol}'")

        arch_header, arch_entries, arch_footer, _ = _parse_changelog_file(
            archive_path.read_text(encoding="utf-8")
        )
        candidate_arch_text = _render_changelog_file(
            arch_header, [*overflow, *arch_entries], arch_footer, "    "
        )
        if _line_count(candidate_arch_text) <= MAX_CHANGELOG_LINES:
            staged[archive_path] = candidate_arch_text
        else:
            reserved: set[int] = set()
            chain_symbol = prev_symbol
            # Pack oldest entries first so numbered archives stay strictly newest-first.
            remaining = list(overflow)
            while remaining:
                slot_num, new_arch_path, new_arch_symbol = _next_archive_slot(shared_core_dir, reserved)
                reserved.add(slot_num)
                chunk: list[str] = []
                while remaining:
                    candidate_chunk = [remaining[-1], *chunk]
                    candidate_text = _render_numbered_archive(
                        new_arch_symbol, candidate_chunk, chain_symbol
                    )
                    if chunk and _line_count(candidate_text) > MAX_CHANGELOG_LINES:
                        break
                    if _line_count(candidate_text) > MAX_CHANGELOG_LINES:
                        raise ValueError(
                            f"Single changelog entry exceeds {MAX_CHANGELOG_LINES} lines in {new_arch_path.name}"
                        )
                    chunk = candidate_chunk
                    remaining.pop()
                staged[new_arch_path] = _render_numbered_archive(
                    new_arch_symbol, chunk, chain_symbol
                )
                chain_symbol = new_arch_symbol

            main_footer_updated = re.sub(
                rf"^(\)\s*\+\s*){re.escape(prev_symbol)}\b",
                rf"\1{chain_symbol}",
                main_footer,
                count=1,
            )
            main_text = _render_changelog_file(
                main_header, updated_main_entries, main_footer_updated, "        "
            )

    staged[main_changelog_path] = main_text

    for path, content in staged.items():
        if path.name.startswith("SharedChangelog") and path.suffix == ".kt":
            count = _line_count(content)
            if count > MAX_CHANGELOG_LINES or count > HARD_CHANGELOG_LIMIT:
                raise ValueError(f"{path.name} has {count} lines (max {MAX_CHANGELOG_LINES})")

    staged[repo_root / "version.properties"] = (
        f"versionName={target_version}\nversionCode={target_version_code}\n"
    )

    metainfo_path = repo_root / METAINFO_REL
    metainfo_src = metainfo_path.read_text(encoding="utf-8")
    if f'version="{target_version}"' in metainfo_src:
        raise ValueError(
            f'{METAINFO_REL.as_posix()} already contains release version="{target_version}"'
        )
    release_line = f'    <release version="{target_version}" date="{release_date}"/>'
    metainfo_updated, replacements = re.subn(
        r"(<releases>\r?\n)",
        rf"\1{release_line}\n",
        metainfo_src,
        count=1,
    )
    if replacements != 1:
        raise ValueError(f"Could not locate <releases> tag in {METAINFO_REL.as_posix()}")
    staged[metainfo_path] = metainfo_updated

    return staged


def prepare_release(
    repo_root: pathlib.Path,
    inbox: dict[str, Any],
    plan: dict[str, Any],
    *,
    dry_run: bool = False,
) -> list[dict[str, Any]]:
    errors = validate_plan(inbox, plan)
    if errors:
        raise ValueError("Invalid release plan:\n- " + "\n- ".join(errors))
    if plan["outcome"] == "skip":
        return []
    staged = _stage_release_changes(repo_root, plan)
    summary: list[dict[str, Any]] = []
    for path, content in staged.items():
        rel = path.relative_to(repo_root).as_posix()
        existed = path.exists()
        if not dry_run:
            _atomic_write(path, content)
        summary.append(
            {
                "path": rel,
                "action": "modify" if existed else "create",
                "lines": _line_count(content),
            }
        )
    return summary


def _load_json(path: pathlib.Path) -> dict[str, Any]:
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise SystemExit(f"Expected JSON object in {path}")
    return data


def _cmd_collect(args: argparse.Namespace) -> int:
    repo_root = pathlib.Path(args.repo_root).resolve()
    inbox = collect_inbox(
        repo_root,
        args.bump,
        since_tag=args.since_tag,
        release_date=args.date,
        use_gh=not args.no_gh,
    )
    payload = json.dumps(inbox, indent=2, ensure_ascii=False) + "\n"
    if args.out:
        out_p = pathlib.Path(args.out)
        _atomic_write(out_p, payload)
        print(
            f"status={inbox['status']} target={inbox['target_version']} "
            f"versionCode={inbox['target_version_code']} "
            f"commits={len(inbox['app_impacting_commits'])} "
            f"skipped={inbox['skipped_commits_count']} out={out_p}"
        )
    else:
        sys.stdout.write(payload)
    return 0


def _cmd_validate(args: argparse.Namespace) -> int:
    inbox = _load_json(pathlib.Path(args.inbox))
    plan = _load_json(pathlib.Path(args.plan))
    errors = validate_plan(inbox, plan)
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print(f"OK: outcome={plan['outcome']} target={plan['target_version']} versionCode={plan['target_version_code']}")
    return 0


def _cmd_prepare(args: argparse.Namespace) -> int:
    repo_root = pathlib.Path(args.repo_root).resolve()
    inbox = _load_json(pathlib.Path(args.inbox))
    plan = _load_json(pathlib.Path(args.plan))
    try:
        summary = prepare_release(repo_root, inbox, plan, dry_run=args.dry_run)
    except ValueError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    if plan["outcome"] == "skip":
        print(f"SKIP: {plan['skip_reason']}")
        return 0
    mode = "DRY-RUN" if args.dry_run else "APPLIED"
    for item in summary:
        print(f"{mode}: {item['action']} {item['path']} ({item['lines']} lines)")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Relais weekly/manual release preparation CLI")
    sub = parser.add_subparsers(dest="command", required=True)

    p_collect = sub.add_parser("collect", help="Inspect commits since latest tag and emit release inbox JSON")
    p_collect.add_argument("--bump", choices=("minor", "patch"), required=True)
    p_collect.add_argument("--out", help="Write inbox JSON to file instead of stdout")
    p_collect.add_argument("--since-tag", help="Override base release tag")
    p_collect.add_argument("--date", help="Override release date (YYYY-MM-DD)")
    p_collect.add_argument("--no-gh", action="store_true", help="Skip remote tag and GitHub PR queries")
    p_collect.add_argument("--repo-root", default=str(ROOT), help="Repository root path")
    p_collect.set_defaults(func=_cmd_collect)

    p_validate = sub.add_parser("validate", help="Validate release plan JSON against collected inbox")
    p_validate.add_argument("--inbox", required=True)
    p_validate.add_argument("--plan", required=True)
    p_validate.set_defaults(func=_cmd_validate)

    p_prepare = sub.add_parser("prepare", help="Apply validated release plan atomically")
    p_prepare.add_argument("--inbox", required=True)
    p_prepare.add_argument("--plan", required=True)
    p_prepare.add_argument("--dry-run", action="store_true")
    p_prepare.add_argument("--repo-root", default=str(ROOT), help="Repository root path")
    p_prepare.set_defaults(func=_cmd_prepare)

    args = parser.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
