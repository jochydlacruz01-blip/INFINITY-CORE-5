#!/usr/bin/env python3
"""Reject emulator or connected-device execution in CI; compile instrumented sources only."""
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
            lines = workflow.read_text(encoding="utf-8").splitlines()
        except OSError as exc:
            findings.append(f"{workflow}: cannot read workflow: {exc}")
            continue
        for number, line in enumerate(lines, start=1):
            for pattern in FORBIDDEN:
                if pattern.search(line):
                    findings.append(
                        f"{workflow}:{number}: emulator/connected instrumentation is disabled; use a real physical device for acceptance"
                    )
                    break
    return findings


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(".github/workflows")
    errors = audit_workflows(target)
    if errors:
        print("\\n".join("FAIL: " + error for error in errors))
        raise SystemExit(1)
    print("Device policy passed: no emulator or connected-device execution is configured in CI")
