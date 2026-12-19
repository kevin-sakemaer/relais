#!/usr/bin/env python3
"""Extract Relais version metadata and English-only GitHub release notes from project sources."""

from __future__ import annotations

import argparse
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SHARED_CORE_DIR = ROOT / "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core"


def read_versions() -> tuple[str, int]:
    props_text = (ROOT / "version.properties").read_text(encoding="utf-8")
    ver_m = re.search(r"^versionName\s*=\s*(.+)$", props_text, re.M)
    code_m = re.search(r"^versionCode\s*=\s*(\d+)\s*$", props_text, re.M)
    if not ver_m or not code_m:
        raise SystemExit("Unable to parse versionName / versionCode in version.properties")
    return ver_m.group(1).strip(), int(code_m.group(1))


def extract_balanced(text: str, open_idx: int) -> tuple[str, int]:
    """Return contents inside balanced parentheses starting at open_idx and end index."""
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
    raise SystemExit("Unbalanced parentheses while parsing SharedChangelog")


def unescape_kt_string(raw: str) -> str:
    return (
        raw.replace("\\$", "$")
        .replace('\\"', '"')
        .replace("\\'", "'")
        .replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace("\\\\", "\\")
    )


def parse_localized_text(block: str) -> tuple[str, str]:
    en_m = re.search(r'en\s*=\s*"((?:[^"\\]|\\.)*)"', block, re.S)
    fr_m = re.search(r'fr\s*=\s*"((?:[^"\\]|\\.)*)"', block, re.S)
    return (
        unescape_kt_string(en_m.group(1)) if en_m else "",
        unescape_kt_string(fr_m.group(1)) if fr_m else "",
    )


def discover_changelog_sources(shared_core_dir: pathlib.Path = SHARED_CORE_DIR) -> list[pathlib.Path]:
    return [
        shared_core_dir / "SharedChangelog.kt",
        *sorted(shared_core_dir.glob("SharedChangelogArchive*.kt")),
    ]


def find_latest_changelog_version(shared_core_dir: pathlib.Path = SHARED_CORE_DIR) -> str | None:
    main_path = shared_core_dir / "SharedChangelog.kt"
    if not main_path.is_file():
        return None
    changelog_src = main_path.read_text(encoding="utf-8")
    idx = changelog_src.find("SharedChangelogEntry(")
    if idx == -1:
        return None
    block, _ = extract_balanced(changelog_src, idx + len("SharedChangelogEntry"))
    ver_m = re.search(r'version\s*=\s*"([^"]+)"', block)
    return ver_m.group(1).strip() if ver_m else None


def find_changelog_entry(version: str, shared_core_dir: pathlib.Path = SHARED_CORE_DIR) -> dict | None:
    sources = discover_changelog_sources(shared_core_dir)
    for src_path in sources:
        if not src_path.is_file():
            continue
        changelog_src = src_path.read_text(encoding="utf-8")
        pos = 0
        while True:
            idx = changelog_src.find("SharedChangelogEntry(", pos)
            if idx == -1:
                break
            block, next_pos = extract_balanced(changelog_src, idx + len("SharedChangelogEntry"))
            pos = next_pos
            ver_m = re.search(r'version\s*=\s*"([^"]+)"', block)
            if not ver_m or ver_m.group(1).strip() != version:
                continue
            date_m = re.search(r'date\s*=\s*"([^"]+)"', block)
            title_idx = block.find("SharedLocalizedText(")
            if title_idx == -1:
                raise SystemExit(f"Changelog entry {version} missing title SharedLocalizedText")
            title_block, after_title = extract_balanced(block, title_idx + len("SharedLocalizedText"))
            title_en, title_fr = parse_localized_text(title_block)

            items: list[tuple[str, str]] = []
            sections: list[tuple[str, str, list[tuple[str, str]]]] = []
            scan = after_title
            if "SharedChangelogSection(" in block[after_title:]:
                while True:
                    sec_idx = block.find("SharedChangelogSection(", scan)
                    if sec_idx == -1:
                        break
                    sec_block, scan = extract_balanced(block, sec_idx + len("SharedChangelogSection"))
                    hd_idx = sec_block.find("SharedLocalizedText(")
                    if hd_idx == -1:
                        continue
                    hd_block, sec_scan = extract_balanced(sec_block, hd_idx + len("SharedLocalizedText"))
                    head_en, head_fr = parse_localized_text(hd_block)
                    sec_items: list[tuple[str, str]] = []
                    while True:
                        it_idx = sec_block.find("SharedLocalizedText(", sec_scan)
                        if it_idx == -1:
                            break
                        it_block, sec_scan = extract_balanced(sec_block, it_idx + len("SharedLocalizedText"))
                        pair = parse_localized_text(it_block)
                        sec_items.append(pair)
                        items.append(pair)
                    sections.append((head_en, head_fr, sec_items))
            else:
                while True:
                    item_idx = block.find("SharedLocalizedText(", scan)
                    if item_idx == -1:
                        break
                    item_block, scan = extract_balanced(block, item_idx + len("SharedLocalizedText"))
                    items.append(parse_localized_text(item_block))

            return {
                "version": version,
                "date": date_m.group(1).strip() if date_m else "",
                "title_en": title_en,
                "title_fr": title_fr,
                "sections": sections,
                "items": items,
            }
    return None


def format_release_notes(version: str, version_code: int, entry: dict | None) -> str:
    lines: list[str] = []
    if entry:
        lines.append(f"## Relais v{version} (`versionCode {version_code}` — {entry['date']})")
        lines.append("")
        lines.append(f"### {entry['title_en']}")
        if entry.get("sections"):
            for head_en, _, sec_items in entry["sections"]:
                lines.append("")
                lines.append(f"#### {head_en}")
                for en_txt, _ in sec_items:
                    lines.append(f"- {en_txt}")
        else:
            for en_txt, _ in entry["items"]:
                lines.append(f"- {en_txt}")
    else:
        lines.append(f"## Relais v{version} (`versionCode {version_code}`)")
        lines.append("")
        lines.append("Release builds for Android, Linux, macOS, and Windows.")

    lines.extend(
        [
            "",
            "---",
            "### Downloads & Verification",
            f"- **Android**: `Relais-{version}-android.apk` (Release-signed)",
            f"- **Linux**: `Relais-{version}-x86_64.AppImage` & `relais-{version}-linux-x86_64.tar.gz`",
            f"- **macOS**: `Relais-{version}-macos-arm64.dmg`",
            f"- **Windows**: `Relais-{version}-windows-x64.msi`",
            "- **Checksums**: `sha256sum -c SHA256SUMS.txt`",
        ]
    )
    return "\n".join(lines) + "\n"


def validate_english_notes(entry: dict, notes: str) -> list[str]:
    errors: list[str] = []
    title_en = entry["title_en"].strip()
    title_fr = entry["title_fr"].strip()
    if not title_en:
        errors.append("SharedChangelog.kt entry missing English title")
    if any(not en_txt.strip() for en_txt, _ in entry["items"]):
        errors.append("SharedChangelog.kt entry contains an item with empty English text")
    if "### Downloads & Verification" not in notes:
        errors.append("Generated release notes missing English Downloads & Verification section")
    for forbidden in ("### Français", "Artefacts & Vérification", "signé Release"):
        if forbidden in notes:
            errors.append(f"Generated release notes contain non-English boilerplate: '{forbidden}'")
    if title_fr and title_fr != title_en and title_fr in notes:
        errors.append("Generated release notes leaked French changelog title")
    for head_en, head_fr, sec_items in entry.get("sections", []):
        if not head_en.strip():
            errors.append("SharedChangelog.kt section missing English heading")
        if not sec_items:
            errors.append(f"SharedChangelog.kt section '{head_en}' has empty items list")
        if head_fr.strip() and head_fr.strip() != head_en.strip() and head_fr.strip() in notes:
            errors.append(f"Generated release notes leaked French section heading '{head_fr}'")
    return errors


def check_version_wiring(version_name: str) -> list[str]:
    errors: list[str] = []
    for rel_build in ("app/build.gradle.kts", "desktop/build.gradle.kts", "relais-shared/build.gradle.kts"):
        src = (ROOT / rel_build).read_text(encoding="utf-8")
        if "version.properties" not in src:
            errors.append(f"{rel_build} does not load version.properties")

    shared_models = (SHARED_CORE_DIR / "SharedModels.kt").read_text(encoding="utf-8")
    if "RelaisBuildVersion.VERSION_NAME" not in shared_models:
        errors.append("SharedModels.kt must reference RelaisBuildVersion.VERSION_NAME")

    metainfo = (ROOT / "packaging/linux/fr.sakemaer.relais.metainfo.xml").read_text(encoding="utf-8")
    if f'version="{version_name}"' not in metainfo:
        errors.append(f'packaging/linux/fr.sakemaer.relais.metainfo.xml missing release version="{version_name}"')

    return errors


_SEMVER_TAG_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?$")


def parse_semver_key(tag: str) -> tuple[int, int, int, int, str] | None:
    """Parse a release tag into a sortable semver tuple, sorting stable above prerelease."""
    m = _SEMVER_TAG_RE.match(tag.strip())
    if not m:
        return None
    major, minor, patch = int(m.group(1)), int(m.group(2)), int(m.group(3))
    prerelease = m.group(4) or ""
    return (major, minor, patch, 0 if prerelease else 1, prerelease)


def is_highest_semver_tag(target_tag: str, existing_tags: list[str]) -> bool:
    """Return True if no valid semver tag in existing_tags exceeds target_tag."""
    target_key = parse_semver_key(target_tag)
    if target_key is None:
        return True
    for raw in existing_tags:
        other_key = parse_semver_key(raw)
        if other_key is not None and other_key > target_key:
            return False
    return True


def list_git_version_tags() -> list[str]:
    """List existing v* release tags in the local git repository."""
    res = subprocess.run(
        ["git", "tag", "-l", "v*"],
        cwd=ROOT,
        text=True,
        capture_output=True,
        check=True,
    )
    return [line.strip() for line in res.stdout.splitlines() if line.strip()]


def main() -> int:
    parser = argparse.ArgumentParser(description="Relais version and English-only release note helper")
    parser.add_argument("--check", action="store_true", help="Fail if versions or changelog are out of sync")
    parser.add_argument("--github-output", help="Write key=value outputs to GITHUB_OUTPUT file")
    parser.add_argument("--notes-out", help="Write formatted English-only Markdown release notes to path")
    parser.add_argument("--version", help="Override target version for release note extraction")
    parser.add_argument("--version-code", type=int, help="Override versionCode for release note extraction")
    parser.add_argument("--is-latest-tag", help="Print 'true' if TAG is the highest semver tag, else 'false'")
    parser.add_argument("--tags-stdin", action="store_true", help="Read existing tags from stdin for --is-latest-tag")
    args = parser.parse_args()

    if args.is_latest_tag:
        existing = [line.strip() for line in sys.stdin.read().splitlines() if line.strip()] if args.tags_stdin else list_git_version_tags()
        print("true" if is_highest_semver_tag(args.is_latest_tag, existing) else "false")
        return 0

    app_ver, ver_code = read_versions()
    target_ver = args.version.strip() if args.version else app_ver
    target_code = args.version_code if args.version_code is not None else ver_code
    entry = find_changelog_entry(target_ver)
    notes = format_release_notes(target_ver, target_code, entry)

    if args.check:
        errors = check_version_wiring(app_ver)
        if not args.version:
            latest_ver = find_latest_changelog_version()
            if latest_ver != app_ver:
                errors.append(
                    f"SharedChangelog.kt top entry version '{latest_ver}' does not match version.properties '{app_ver}'"
                )
        if entry is None:
            errors.append(f"SharedChangelog has no SharedChangelogEntry for version '{target_ver}'")
        elif not entry["items"]:
            errors.append(f"SharedChangelog entry '{target_ver}' has empty items list")
        else:
            errors.extend(validate_english_notes(entry, notes))
        if errors:
            for err in errors:
                print(f"ERROR: {err}", file=sys.stderr)
            return 1

    if args.github_output:
        out_p = pathlib.Path(args.github_output)
        with out_p.open("a", encoding="utf-8") as fh:
            fh.write(f"version={target_ver}\n")
            fh.write(f"version_code={target_code}\n")
            fh.write(f"tag=v{target_ver}\n")

    if args.notes_out:
        notes_p = pathlib.Path(args.notes_out)
        notes_p.parent.mkdir(parents=True, exist_ok=True)
        notes_p.write_text(notes, encoding="utf-8")

    print(f"version={target_ver} version_code={target_code} tag=v{target_ver} changelog={'ok' if entry else 'missing'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
