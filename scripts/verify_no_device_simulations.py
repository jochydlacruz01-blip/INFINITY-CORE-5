#!/usr/bin/env python3
"""Keep emulator execution out of source-only workflows; allow only the authorized Android closeout run."""
from __future__ import annotations

import re
import sys
from pathlib import Path

FORBIDDEN = (
    re.compile(r"reactivecircus/android-emulator-runner", re.IGNORECASE),
    re.compile(r"\\bconnected(?:Debug|Release)AndroidTest\\b", re.IGNORECASE),
    re.compile(r"\\bavdmanager\\b", re.IGNORECASE),
    re.compile(r"\\bemulator\\s+-avd\\b", re.IGNORECASE),
    re.compile(r"\\badb\\s+shell\\s+am\\s+instrument\\b", re.IGNORECASE),
)
AUTHORIZED_CLOSEOUT_WORKFLOW = "android-validation-release.yml"
AUTHORIZED_BRANCH = "INFINITY-CONNECT-RECOVERY-INTEGRATION"


def _is_authorized_android_closeout(workflow: Path, content: str) -> bool:
    """Allow one explicitly authorized API 34 tablet instrumentation job, and nowhere else."""
    if workflow.name != AUTHORIZED_CLOSEOUT_WORKFLOW:
        return False
    required = (
        "reactivecircus/android-emulator-runner@v2" in content,
        "api-level: 34" in content,
        "target: google_apis" in content,
        "arch: x86_64" in content,
        "profile: pixel_tablet" in content,
        "emulator-boot-timeout: 900" in content,
        "ram-size: 3072M" in content,
        "heap-size: 768M" in content,
        "disable-animations: true" in content,
        "INFINITY_TEST_EMULATOR=true" in content,
        "connectedDebugAndroidTest" in content,
        "github.event.pull_request.head.ref == '" + AUTHORIZED_BRANCH + "'" in content,
        "github.ref == 'refs/heads/" + AUTHORIZED_BRANCH + "'" in content,
        "workflow_dispatch:" in content,
        "permissions:\\n  contents: read" in content,
    )
    forbidden = (
        "matrix:" in content,
        "secrets." in content,
        "contents: write" in content,
        "adb shell am instrument" in content,
    )
    return all(required) and not any(forbidden)


def audit_workflows(target: str | Path) -> list[str]:
    root = Path(target)
    if not root.exists():
        return [f"Cannot find workflow target: {root}"]
    files = [root] if root.is_file() else sorted(
        item for item in root.rglob("*")
        if item.is_file() and item.suffix.lower() in (".yml", ".yaml")
    )
    findings: list[str] = []
    for workflow in files:
        try:
            content = workflow.read_text(encoding="utf-8")
        except OSError as exc:
            findings.append(f"{workflow}: cannot read workflow: {exc}")
            continue
        if _is_authorized_android_closeout(workflow, content):
            continue
        for number, line in enumerate(content.splitlines(), start=1):
            for pattern in FORBIDDEN:
                if pattern.search(line):
                    findings.append(
                        f"{workflow}:{number}: device/emulator execution is disabled outside the authorized Android closeout workflow"
                    )
                    break
    return findings


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(".github/workflows")
    errors = audit_workflows(target)
    if errors:
        print("\\n".join("FAIL: " + error for error in errors))
        raise SystemExit(1)
    print("Device policy passed: emulator/instrumented execution is limited to the branch-pinned Android closeout workflow")
