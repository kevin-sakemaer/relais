#!/usr/bin/env python3
"""Extract Relais version metadata and English-only GitHub release notes from project sources."""

from __future__ import annotations

import argparse
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent


def read_versions() -> tuple[str, int, str, str]:
    app_gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
    ver_name_m = re.search(r'versionName\s*=\s*"([^"]+)"', app_gradle)
    ver_code_m = re.search(r"versionCode\s*=\s*(\d+)", app_gradle)
    if not ver_name_m or not ver_code_m:
        raise SystemExit("Unable to parse versionName / versionCode in app/build.gradle.kts")
    app_version = ver_name_m.group(1).strip()
    version_code = int(ver_code_m.group(1))

    desktop_gradle = (ROOT / "desktop/build.gradle.kts").read_text(encoding="utf-8")
    desktop_m = re.search(r'val\s+appVersion\s*=\s*"([^"]+)"', desktop_gradle) or re.search(
        r'packageVersion\s*=\s*"([^"]+)"', desktop_gradle
    )
    if not desktop_m:
        raise SystemExit("Unable to parse desktop version in desktop/build.gradle.kts")
    desktop_version = desktop_m.group(1).strip()

    shared_models = (
        ROOT / "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedModels.kt"
    ).read_text(encoding="utf-8")
    shared_m = re.search(r'APP_VERSION\s*=\s*"([^"]+)"', shared_models)
    if not shared_m:
        raise SystemExit("Unable to parse APP_VERSION in SharedModels.kt")
    shared_version = shared_m.group(1).strip()

    return app_version, version_code, desktop_version, shared_version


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
    raise SystemExit("Unbalanced parentheses while parsing AppChangelog.kt")


def unescape_kt_string(raw: str) -> str:
    return (
        raw.replace('\\"', '"')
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


def find_changelog_entry(version: str) -> dict | None:
    changelog_src = (
        ROOT / "app/src/main/kotlin/fr/sakemaer/relais/features/settings/domain/model/AppChangelog.kt"
    ).read_text(encoding="utf-8")

    pos = 0
    while True:
        idx = changelog_src.find("ChangelogRelease(", pos)
        if idx == -1:
            return None
        block, next_pos = extract_balanced(changelog_src, idx + len("ChangelogRelease"))
        pos = next_pos
        ver_m = re.search(r'version\s*=\s*"([^"]+)"', block)
        if not ver_m or ver_m.group(1).strip() != version:
            continue
        date_m = re.search(r'date\s*=\s*"([^"]+)"', block)
        title_idx = block.find("LocalizedText(")
        if title_idx == -1:
            raise SystemExit(f"Changelog entry {version} missing title LocalizedText")
        title_block, after_title = extract_balanced(block, title_idx + len("LocalizedText"))
        title_en, title_fr = parse_localized_text(title_block)

        items: list[tuple[str, str]] = []
        scan = after_title
        while True:
            item_idx = block.find("LocalizedText(", scan)
            if item_idx == -1:
                break
            item_block, scan = extract_balanced(block, item_idx + len("LocalizedText"))
            items.append(parse_localized_text(item_block))

        return {
            "version": version,
            "date": date_m.group(1).strip() if date_m else "",
            "title_en": title_en,
            "title_fr": title_fr,
            "items": items,
        }


def format_release_notes(version: str, version_code: int, entry: dict | None) -> str:
    lines: list[str] = []
    if entry:
        lines.append(f"## Relais v{version} (`versionCode {version_code}` — {entry['date']})")
        lines.append("")
        lines.append(f"### {entry['title_en']}")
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
        errors.append("AppChangelog.kt entry missing English title")
    if any(not en_txt.strip() for en_txt, _ in entry["items"]):
        errors.append("AppChangelog.kt entry contains an item with empty English text")
    if "### Downloads & Verification" not in notes:
        errors.append("Generated release notes missing English Downloads & Verification section")
    for forbidden in ("### Français", "Artefacts & Vérification", "signé Release"):
        if forbidden in notes:
            errors.append(f"Generated release notes contain non-English boilerplate: '{forbidden}'")
    if title_fr and title_fr != title_en and title_fr in notes:
        errors.append("Generated release notes leaked French changelog title")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description="Relais version and English-only release note helper")
    parser.add_argument("--check", action="store_true", help="Fail if versions or changelog are out of sync")
    parser.add_argument("--github-output", help="Write key=value outputs to GITHUB_OUTPUT file")
    parser.add_argument("--notes-out", help="Write formatted English-only Markdown release notes to path")
    parser.add_argument("--version", help="Override target version for release note extraction")
    parser.add_argument("--version-code", type=int, help="Override versionCode for release note extraction")
    args = parser.parse_args()

    app_ver, ver_code, desktop_ver, shared_ver = read_versions()
    target_ver = args.version.strip() if args.version else app_ver
    target_code = args.version_code if args.version_code is not None else ver_code
    entry = find_changelog_entry(target_ver)
    notes = format_release_notes(target_ver, target_code, entry)

    if args.check:
        errors: list[str] = []
        if desktop_ver != app_ver:
            errors.append(f"desktop/build.gradle.kts appVersion ({desktop_ver}) != app/build.gradle.kts ({app_ver})")
        if shared_ver != app_ver:
            errors.append(f"SharedModels.APP_VERSION ({shared_ver}) != app/build.gradle.kts ({app_ver})")
        if entry is None:
            errors.append(f"AppChangelog.kt has no ChangelogRelease entry for version '{target_ver}'")
        elif not entry["items"]:
            errors.append(f"AppChangelog.kt entry '{target_ver}' has empty items list")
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
