#!/usr/bin/env python3
"""Select the minimal safe set of CI checks impacted by changed repository files."""

from __future__ import annotations

import argparse
import pathlib
import subprocess
import sys

ALL_MODULES: tuple[str, ...] = (
    "relais_core",
    "reticulum_core",
    "relais_lxst",
    "relais_video",
    "relais_shared",
    "android_runtime",
    "app",
    "desktop",
)

MODULE_TASKS: dict[str, tuple[str, ...]] = {
    "relais_core": (":relais-core:test", ":relais-core:koverVerify"),
    "reticulum_core": (":reticulum-core:test",),
    "relais_lxst": (":relais-lxst:test",),
    "relais_video": (":relais-video:test",),
    "relais_shared": (
        ":relais-shared:desktopTest",
        ":relais-shared:testDebugUnitTest",
        ":relais-shared:koverVerify",
    ),
    "android_runtime": (
        ":android-reticulum-runtime:testDebugUnitTest",
        ":android-reticulum-runtime:koverVerify",
    ),
    "app": (":app:testDebugUnitTest", ":app:koverVerify"),
    "desktop": (":desktop:test",),
}

ZERO_SHA = "0" * 40

OUTPUT_KEYS: tuple[str, ...] = (
    "run_scripts",
    "run_release_info",
    "run_site_verify",
    "run_script_tests",
    "run_shell_syntax",
    "run_vpx",
    "run_gradle",
    "gradle_tasks",
    "run_interop",
    "reason",
)

NON_CI_EXACT_FILES: frozenset[str] = frozenset(
    {
        "README.md",
        "CONTRIBUTING.md",
        "LICENSE",
        "NOTICE",
        ".gitignore",
        "packaging/README.md",
        ".github/pull_request_template.md",
        ".github/CODEOWNERS",
        "CODE_OF_CONDUCT.md",
    }
)

SPEC_VERSION_DOCS: frozenset[str] = frozenset({"ARCHITECTURE.md", "AGENTS.md"})

GLOBAL_BUILD_AND_CI_FILES: frozenset[str] = frozenset(
    {
        "build.gradle.kts",
        "settings.gradle.kts",
        "gradle.properties",
        "gradlew",
        "gradlew.bat",
        ".github/workflows/ci.yml",
        "scripts/select-ci-checks.py",
    }
)

SHARED_CORE_DIR = "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/"
SHARED_NOTICES_FILE = SHARED_CORE_DIR + "SharedOpenSourceNotices.kt"


def _sanitize_single_line(text: str) -> str:
    return " ".join(text.replace("\r", " ").replace("\n", " ").split())


def _normalize_path(raw: str) -> str:
    path = raw.strip().replace("\\", "/")
    while path.startswith("./"):
        path = path[2:]
    return path


def _build_plan(
    *,
    run_release_info: bool,
    run_site_verify: bool,
    run_script_tests: bool,
    run_shell_syntax: bool,
    gradle_modules: set[str],
    run_interop: bool,
    reason: str,
) -> dict[str, object]:
    ordered_modules = [m for m in ALL_MODULES if m in gradle_modules]
    gradle_tasks = " ".join(task for m in ordered_modules for task in MODULE_TASKS[m])
    run_vpx = "desktop" in gradle_modules
    run_gradle = bool(gradle_tasks)
    run_scripts = run_release_info or run_site_verify or run_script_tests or run_shell_syntax
    return {
        "run_scripts": run_scripts,
        "run_release_info": run_release_info,
        "run_site_verify": run_site_verify,
        "run_script_tests": run_script_tests,
        "run_shell_syntax": run_shell_syntax,
        "run_vpx": run_vpx,
        "run_gradle": run_gradle,
        "gradle_tasks": gradle_tasks,
        "run_interop": run_interop,
        "reason": _sanitize_single_line(reason),
    }


def full_plan(reason: str) -> dict[str, object]:
    return _build_plan(
        run_release_info=True,
        run_site_verify=True,
        run_script_tests=True,
        run_shell_syntax=True,
        gradle_modules=set(ALL_MODULES),
        run_interop=True,
        reason=reason,
    )


def select_checks(
    changed_files: list[str],
    force_full: bool = False,
    fallback_reason: str | None = None,
) -> dict[str, object]:
    if force_full or fallback_reason:
        return full_plan(fallback_reason or "full suite requested")

    normalized = [_normalize_path(f) for f in changed_files]
    normalized = [p for p in normalized if p]
    if not normalized:
        return _build_plan(
            run_release_info=False,
            run_site_verify=False,
            run_script_tests=False,
            run_shell_syntax=False,
            gradle_modules=set(),
            run_interop=False,
            reason="no changed files",
        )

    run_release_info = False
    run_site_verify = False
    run_script_tests = False
    run_shell_syntax = False
    run_interop = False
    gradle_modules: set[str] = set()

    for p in normalized:
        # 1. Explicit non-CI-impacting allowlist (zero checks triggered)
        if (
            p.startswith(".agents/")
            or p.startswith("docs/")
            or p in NON_CI_EXACT_FILES
            or p.startswith(".github/ISSUE_TEMPLATE/")
            or p.startswith(".github/DISCUSSION_TEMPLATE/")
        ):
            continue

        # 2. Docs checked by ReticulumPythonGoldenVectorsTest & RelaisLxstArchitectureInvariantsTest
        if p in SPEC_VERSION_DOCS:
            gradle_modules.update({"reticulum_core", "relais_lxst"})
            continue

        # 3. Global build / CI selector / CI workflow files -> FULL SUITE
        if p in GLOBAL_BUILD_AND_CI_FILES or p.startswith("gradle/"):
            return full_plan(f"global build/CI change ({p})")

        # 4. architecture/** (file-size ratchet & architecture guardrails)
        if p.startswith("architecture/"):
            gradle_modules.update(ALL_MODULES)
            continue

        # 5. Root version.properties
        if p == "version.properties":
            run_release_info = True
            run_site_verify = True
            run_script_tests = True
            gradle_modules.update({"relais_shared", "app", "desktop"})
            continue

        # 6. release.yml
        if p == ".github/workflows/release.yml":
            run_release_info = True
            run_script_tests = True
            continue

        # 7. pages.yml
        if p == ".github/workflows/pages.yml":
            run_site_verify = True
            run_script_tests = True
            continue

        # 7b. Pipeline config, label catalogs, and pipeline automation workflows
        if p in {
            ".github/pipeline-labels.json",
            ".github/pipeline-config.json",
            ".github/triage-labels.json",
            ".github/workflows/issue-status-sync.yml",
            ".github/workflows/ci-gate.yml",
        }:
            run_script_tests = True
            continue

        # 8. site/**
        if p.startswith("site/"):
            run_site_verify = True
            continue

        # 9. packaging/**
        if p.startswith("packaging/"):
            if p == "packaging/linux/fr.sakemaer.relais.metainfo.xml":
                run_release_info = True
            elif p.endswith(".sh"):
                run_shell_syntax = True
            else:
                run_release_info = True
                run_shell_syntax = True
            continue

        # 10. scripts/**
        if p.startswith("scripts/"):
            if p.startswith("scripts/interop/"):
                run_script_tests = True
                gradle_modules.update({"reticulum_core", "relais_lxst"})
                run_interop = True
            elif p == "scripts/extract-release-info.py":
                run_release_info = True
                run_script_tests = True
            elif p == "scripts/release.py":
                run_release_info = True
                run_script_tests = True
            elif p == "scripts/build-and-verify-site.py":
                run_site_verify = True
                run_script_tests = True
            elif p.startswith("scripts/tests/"):
                run_script_tests = True
            elif p.endswith(".sh"):
                run_shell_syntax = True
            else:
                run_release_info = True
                run_site_verify = True
                run_script_tests = True
                run_shell_syntax = True
            continue

        # 11. native/relais-vpx/**
        if p.startswith("native/relais-vpx/"):
            gradle_modules.add("desktop")
            if p.endswith(".sh"):
                run_shell_syntax = True
            continue

        # 12. relais-core/**
        if p.startswith("relais-core/"):
            gradle_modules.update(ALL_MODULES)
            run_interop = True
            continue

        # 13. reticulum-core/**
        if p.startswith("reticulum-core/"):
            gradle_modules.update(
                {
                    "reticulum_core",
                    "relais_lxst",
                    "relais_video",
                    "relais_shared",
                    "android_runtime",
                    "app",
                    "desktop",
                }
            )
            run_interop = True
            continue

        # 13b. relais-lxst/**
        if p.startswith("relais-lxst/"):
            gradle_modules.update(
                {
                    "relais_lxst",
                    "relais_video",
                    "relais_shared",
                    "android_runtime",
                    "app",
                    "desktop",
                }
            )
            run_interop = True
            continue

        # 13c. relais-video/**
        if p.startswith("relais-video/"):
            gradle_modules.update(
                {"relais_video", "relais_shared", "android_runtime", "app", "desktop"}
            )
            continue

        # 14. relais-shared/**
        if p.startswith("relais-shared/"):
            gradle_modules.update({"relais_shared", "app", "desktop"})
            if p == "relais-shared/build.gradle.kts" or p.startswith(SHARED_CORE_DIR):
                run_release_info = True
                run_script_tests = True
            if p == SHARED_NOTICES_FILE:
                gradle_modules.update({"reticulum_core", "relais_lxst"})
            continue

        # 15. android-reticulum-runtime/**
        if p.startswith("android-reticulum-runtime/"):
            gradle_modules.update({"android_runtime", "app"})
            continue

        # 16. app/**
        if p.startswith("app/"):
            gradle_modules.add("app")
            if p == "app/build.gradle.kts":
                run_release_info = True
            if p.startswith("app/src/main/res/values") and p.endswith("/strings.xml"):
                gradle_modules.update({"relais_shared", "desktop"})
            if p.startswith("app/src/main/kotlin/fr/sakemaer/relais/features/"):
                gradle_modules.add("desktop")
            continue

        # 17. desktop/**
        if p.startswith("desktop/"):
            gradle_modules.add("desktop")
            if p == "desktop/build.gradle.kts":
                run_release_info = True
            if p.startswith("desktop/src/main/kotlin/fr/sakemaer/relais/desktop/"):
                gradle_modules.add("app")
            continue

        # 18. Fail-closed catch-all
        return full_plan(f"unclassified path ({p})")

    labels: list[str] = []
    if run_release_info:
        labels.append("release-info")
    if run_site_verify:
        labels.append("site")
    if run_script_tests:
        labels.append("script-tests")
    if run_shell_syntax:
        labels.append("shell-syntax")
    for mod in ALL_MODULES:
        if mod in gradle_modules:
            labels.append(mod.replace("_", "-"))
    if "desktop" in gradle_modules:
        labels.append("vpx")
    if run_interop:
        labels.append("interop")

    if not labels:
        noun = "file" if len(normalized) == 1 else "files"
        reason = f"no CI-impacting files changed ({len(normalized)} {noun})"
    else:
        reason = f"selective: {', '.join(labels)}"

    return _build_plan(
        run_release_info=run_release_info,
        run_site_verify=run_site_verify,
        run_script_tests=run_script_tests,
        run_shell_syntax=run_shell_syntax,
        gradle_modules=gradle_modules,
        run_interop=run_interop,
        reason=reason,
    )


def _run_git_diff(diff_spec: list[str], cwd: pathlib.Path | None = None) -> list[str] | None:
    cmd = ["git", "-c", "core.quotepath=false", "diff", "--name-only", "--no-renames", *diff_spec]
    try:
        res = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, check=False)
    except OSError:
        return None
    if res.returncode != 0:
        return None
    return [line for line in res.stdout.splitlines() if line.strip()]


def resolve_changed_files(
    *,
    event_name: str,
    full_suite: str,
    pr_base: str,
    pr_head: str,
    push_before: str,
    head_sha: str,
    explicit_files: list[str] | None,
    cwd: pathlib.Path | None = None,
) -> tuple[list[str], bool, str | None]:
    if full_suite.strip().lower() == "true":
        return [], True, "full suite requested"

    if explicit_files is not None:
        return explicit_files, False, None

    event = event_name.strip()
    if event == "pull_request":
        if pr_base.strip() and pr_head.strip():
            files = _run_git_diff([f"{pr_base.strip()}...{pr_head.strip()}"], cwd=cwd)
            if files is not None:
                return files, False, None
        files = _run_git_diff(["HEAD^1", "HEAD"], cwd=cwd)
        if files is not None:
            return files, False, None
        return [], True, "unable to compute pull_request diff (fail-closed full suite)"

    if event == "push":
        before = push_before.strip()
        sha = head_sha.strip()
        if before and before != ZERO_SHA and sha:
            files = _run_git_diff([before, sha], cwd=cwd)
            if files is not None:
                return files, False, None
            return [], True, "unable to compute push diff (fail-closed full suite)"
        return [], True, "missing or initial push base SHA (fail-closed full suite)"

    return [], True, f"event '{event or 'unknown'}' defaults to full suite"


def format_output_value(value: object) -> str:
    if isinstance(value, bool):
        return "true" if value else "false"
    return _sanitize_single_line(str(value))


def write_github_output(path: str, plan: dict[str, object]) -> None:
    lines = [f"{key}={format_output_value(plan[key])}\n" for key in OUTPUT_KEYS]
    with open(path, "a", encoding="utf-8") as fh:
        fh.writelines(lines)


def render_step_summary(changed_files: list[str], plan: dict[str, object]) -> str:
    def badge(flag: object) -> str:
        return "RUN" if bool(flag) else "SKIP"

    lines = [
        "### CI Scope Selection",
        "",
        f"**Reason:** `{plan['reason']}`",
        "",
        "| Check | Status | Details |",
        "| --- | --- | --- |",
        f"| Release info (`extract-release-info.py`) | {badge(plan['run_release_info'])} | version/changelog check |",
        f"| Site verify (`build-and-verify-site.py`) | {badge(plan['run_site_verify'])} | static build & SEO |",
        f"| Python script tests & `py_compile` | {badge(plan['run_script_tests'])} | `scripts/tests` |",
        f"| Shell syntax (`bash -n`) | {badge(plan['run_shell_syntax'])} | packaging & helper scripts |",
        f"| Native VP8 JNI (`librelais_vpx`) | {badge(plan['run_vpx'])} | required for `:desktop:test` |",
        f"| Gradle tasks & Kover | {badge(plan['run_gradle'])} | `{plan['gradle_tasks'] or 'none'}` |",
        f"| Protocol Interop (RNS/LXMF/LXST) | {badge(plan['run_interop'])} | live Python interop |",
        "",
    ]
    cleaned = [_normalize_path(f) for f in changed_files if _normalize_path(f)]
    if cleaned:
        preview = cleaned[:50]
        lines.append(f"**Changed files ({len(cleaned)}):**")
        for f in preview:
            lines.append(f"- `{_sanitize_single_line(f)}`")
        if len(cleaned) > len(preview):
            lines.append(f"- ... and {len(cleaned) - len(preview)} more")
        lines.append("")
    return "\n".join(lines)


def write_step_summary(path: str, changed_files: list[str], plan: dict[str, object]) -> None:
    with open(path, "a", encoding="utf-8") as fh:
        fh.write(render_step_summary(changed_files, plan))


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--event-name", default="", help="GitHub Actions event name")
    parser.add_argument("--full-suite", default="", help="Set to 'true' to force all checks")
    parser.add_argument("--pr-base", default="", help="Pull request base SHA")
    parser.add_argument("--pr-head", default="", help="Pull request head SHA")
    parser.add_argument("--push-before", default="", help="Push event before SHA")
    parser.add_argument("--head-sha", default="", help="Commit head SHA")
    parser.add_argument(
        "--files",
        action="append",
        nargs="*",
        default=None,
        help="Explicit changed file paths (skips git diff)",
    )
    parser.add_argument("--github-output", default="", help="Path to append GITHUB_OUTPUT key=value lines")
    parser.add_argument("--step-summary", default="", help="Path to append Markdown summary")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_arg_parser().parse_args(argv)
    explicit_files: list[str] | None = None
    if args.files is not None:
        explicit_files = [item for group in args.files for item in group]

    changed_files, force_full, fallback_reason = resolve_changed_files(
        event_name=args.event_name,
        full_suite=args.full_suite,
        pr_base=args.pr_base,
        pr_head=args.pr_head,
        push_before=args.push_before,
        head_sha=args.head_sha,
        explicit_files=explicit_files,
    )
    plan = select_checks(changed_files, force_full=force_full, fallback_reason=fallback_reason)

    for key in OUTPUT_KEYS:
        print(f"{key}={format_output_value(plan[key])}")

    if args.github_output:
        write_github_output(args.github_output, plan)
    if args.step_summary:
        write_step_summary(args.step_summary, changed_files, plan)
    return 0


if __name__ == "__main__":
    sys.exit(main())
