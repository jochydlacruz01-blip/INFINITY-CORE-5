#!/usr/bin/env python3
"""Fail closed if any workflow can build or publish APKs during source-only work."""
from __future__ import annotations

import re
import sys
from pathlib import Path

GRADLE_INVOKED = re.compile(r"(?i)(?:^|[\s;&|])(?:\./)?(?:gradlew|gradle)(?:\.bat)?(?:\s|$)")
FORBIDDEN_GRADLE_TASK = re.compile(
    r"(?i)\b(?:assemble\w*|package\w*|bundle\w*|install\w*|build(?:Debug|Release)?|publish\w*)\b"
)
SIGNING = re.compile(r"\b(?:signingConfig|signingConfigs|apksigner|jarsigner)\b", re.IGNORECASE)
APK_REFERENCE = re.compile(
    r"(?:\.apk\b|app[-_](?:debug|release)|(?:^|[/\\])outputs[/\\](?:apk|(?=[^\s]*\.apk))|"
    r"\bAPK(?:_[A-Z0-9_]+|Path|File)\b)",
    re.IGNORECASE,
)
GENERIC_OUTPUT = re.compile(r"(?:^|[/\\])(?:app/)?build[/\\]outputs(?:[/\\]|$)", re.IGNORECASE)
DYNAMIC = re.compile(r"\$\{\{.*?\}\}|\$[A-Z_][A-Z0-9_]*", re.IGNORECASE)
UPLOAD_ACTION = re.compile(r"uses\s*:\s*actions/upload-artifact@", re.IGNORECASE)
RELEASE_UPLOAD = re.compile(
    r"(?:softprops/action-gh-release|gh\s+release\s+upload|actions/upload-release-asset)",
    re.IGNORECASE,
)
ALLOWED_REPORT_PATHS = ("app/build/test-results/", "app/build/reports/tests/", "app/build/reports/androidTests/connected/")
ALLOWED_LINT_REPORTS = ("app/build/reports/lint-results", "freerdp-core/build/reports/lint-results")
ALLOWED_NON_APK_ARTIFACT_PATHS = (
    "artifacts/infinity-windows-companion/",
    "artifacts/infinity-windows-companion-desktop/",
    "artifacts/emulator-screenshots/",
    "artifacts/test-results/",
)
TEMPORARILY_DISABLED_APK_WORKFLOWS = {
    "publish-release.yml",
    "android.yml",
    "android-validation-release.yml",
}
MANUAL_DEBUG_APK_WORKFLOW = "android.yml"
AUTHORIZED_DEBUG_BRANCH = "INFINITY-0.11-VIRTUAL-DESKTOPS"


def _artifact_steps(content: str) -> list[str]:
    lines = content.splitlines()
    blocks: list[str] = []
    index = 0
    while index < len(lines):
        if UPLOAD_ACTION.search(lines[index]):
            start = index
            index += 1
            while index < len(lines):
                if re.match(r"\s*-\s+(?:name|uses|run)\s*:", lines[index]):
                    break
                index += 1
            blocks.append("\n".join(lines[start:index]))
        else:
            index += 1
    return blocks


def _path_is_narrow_test_report(path_value: str) -> bool:
    value = path_value.strip().strip("'\"").replace("\\", "/")
    if value.endswith("/"):
        value = value.rstrip("/") + "/"
    if not value or DYNAMIC.search(value):
        return False
    if any(value.rstrip("/") == root.rstrip("/") or value == root + "**" for root in ALLOWED_NON_APK_ARTIFACT_PATHS):
        return True
    if any(value.startswith(root) and value.lower().endswith(".html") for root in ALLOWED_LINT_REPORTS):
        return True
    if not any(value.startswith(root) for root in ALLOWED_REPORT_PATHS):
        return False
    if value.endswith("/**"):
        return True
    return value.lower().endswith((".xml", ".html"))


def _all_jobs_explicitly_disabled(content: str) -> bool:
    jobs_match = re.search(r"(?ms)^jobs\s*:\s*\n(.*)\Z", content)
    if not jobs_match:
        return False
    jobs_section = jobs_match.group(1)
    headers = list(re.finditer(r"(?m)^  [A-Za-z0-9_-]+\s*:\s*$", jobs_section))
    if not headers:
        return False
    for index, header in enumerate(headers):
        end = headers[index + 1].start() if index + 1 < len(headers) else len(jobs_section)
        block = jobs_section[header.start():end]
        if not re.search(r"(?m)^    if\s*:\s*false(?:\s+#.*)?\s*$", block):
            return False
    return True


def _is_temporarily_disabled_apk_workflow(path: Path, content: str) -> bool:
    return (
        path.name in TEMPORARILY_DISABLED_APK_WORKFLOWS
        and re.search(r"(?m)^on\s*:\s*\n\s+workflow_dispatch\s*:", content) is not None
        and _all_jobs_explicitly_disabled(content)
    )



def _is_safe_manual_debug_apk_workflow(path: Path, content: str) -> bool:
    """Allow only the explicitly authorized, manual, debug-only PR #87 APK workflow."""
    if path.name != MANUAL_DEBUG_APK_WORKFLOW:
        return False
    required = (
        re.search(r"(?m)^on:\s*\n\s+workflow_dispatch:\s*$", content),
        re.search(
            r"(?m)^    if:\s*\$\{\{\s*github\.event_name\s*==\s*'workflow_dispatch'\s*&&\s*github\.ref\s*==\s*'refs/heads/"
            + re.escape(AUTHORIZED_DEBUG_BRANCH)
            + r"'\s*\}\}\s*$",
            content,
        ),
        re.search(r"(?m)^permissions:\s*\n\s+contents:\s*read\s*$", content),
        re.search(r"(?m)^\s+ref:\s*" + re.escape(AUTHORIZED_DEBUG_BRANCH) + r"\s*$", content),
        re.search(r"(?m)^\s+gradle -PINFINITY_BUILD_FREERDP_NATIVE=true :freerdpCore:externalNativeBuildDebug compileDebugKotlin testDebugUnitTest lintDebug assembleDebug --stacktrace\s*$", content),
        re.search(r"(?m)^\s*\"?\$\{APKSIGNER\}\"? verify --verbose --print-certs", content),
        re.search(r'(?m)^\s+APK="app/build/outputs/apk/debug/app-debug\.apk"\s*$', content),
        re.search(r"(?m)^\s+REQUIRED_FREERDP_LIBRARIES=\($", content),
        re.search(r"(?m)^\s+libfreerdp-android\.so$", content),
        re.search(r"(?m)^\s+libfreerdp3\.so$", content),
        re.search(r"(?m)^\s+libfreerdp-client3\.so$", content),
        re.search(r"(?m)^\s+libwinpr3\.so$", content),
        re.search(r"(?m)^\s+libssl\.so$", content),
        re.search(r"(?m)^\s+libcrypto\.so$", content),
        re.search(r"(?m)^\s+liburiparser\.so$", content),
        re.search(r"unzip -Z1", content),
        re.search(r"grep -Fxq", content),
        re.search(r"ndk;27\.0\.12077973", content),
        re.search(r"cmake;3\.22\.1", content),
        re.search(r'entry="lib/arm64-v8a/\$\{library\}"', content),
        re.search(r"unzip -p", content),
        re.search(r"readelf -h", content),
        re.search(r"ELF64", content),
        re.search(r"AArch64", content),
        re.search(r"test -s", content),
    )
    if not all(required):
        return False

    forbidden = (
        r"(?i)assembleRelease|bundleRelease|packageRelease|publish\w*|softprops/action-gh-release|"
        r"gh\s+release|contents:\s*write|packages:\s*write|"
        r"INFINITY_KEYSTORE_BASE64|INFINITY_KEYSTORE_PASSWORD|INFINITY_KEY_ALIAS|INFINITY_KEY_PASSWORD|"
        r"signingConfig|signingConfigs\.release"
    )
    if re.search(forbidden, content) or "secrets." in content:
        return False

    # Permit exactly two narrowly-scoped artifacts: evidence plus the verified DEBUG APK.
    artifact_blocks = _artifact_steps(content)
    if len(artifact_blocks) != 2:
        return False
    evidence_blocks = [
        block for block in artifact_blocks
        if re.search(r"(?m)^\s+name:\s*PROJECT-INFINITY-0\.10-DEBUG-APK-EVIDENCE\s*$", block)
    ]
    apk_blocks = [
        block for block in artifact_blocks
        if re.search(r"(?m)^\s+name:\s*PROJECT-INFINITY-0\.10-DEBUG-APK\s*$", block)
    ]
    if len(evidence_blocks) != 1 or len(apk_blocks) != 1:
        return False
    evidence_block, apk_block = evidence_blocks[0], apk_blocks[0]
    return bool(
        "app/build/outputs/apk/debug/app-debug.apk" not in evidence_block
        and ".apk" not in evidence_block.lower()
        and "app/build/outputs" not in evidence_block
        and "app-debug-signature.txt" in evidence_block
        and "app-debug-size.txt" in evidence_block
        and "app-debug-freerdp-libraries.txt" in evidence_block
        and re.search(r"(?m)^\s+path:\s*app/build/outputs/apk/debug/app-debug\.apk\s*$", apk_block)
        and "if-no-files-found: error" in apk_block
        and re.search(r"(?m)^\s+retention-days:\s*14\s*$", apk_block)
    )



def _release_validation_job_bounds(content: str) -> tuple[int, int, str] | None:
    headers = list(re.finditer(r"(?m)^  [A-Za-z0-9_-]+\s*:\s*$", content))
    matches = [header for header in headers if header.group(0).strip() == "build-release-validation:"]
    if len(matches) != 1:
        return None
    header = matches[0]
    next_header = next((item for item in headers if item.start() > header.start()), None)
    end = next_header.start() if next_header else len(content)
    return header.start(), end, content[header.start():end]


def _is_safe_pr_release_validation_job(path: Path, content: str) -> bool:
    """Allow one ephemeral-signed Release job after verify on the authorized PR or branch."""
    if path.name != "android-pr.yml":
        return False
    bounds = _release_validation_job_bounds(content)
    if bounds is None:
        return False
    _, _, job = bounds
    trigger_match = re.search(r"(?ms)^on:\s*\n(.*?)^permissions:", content)
    trigger = trigger_match.group(1) if trigger_match else ""
    if re.search(r"(?m)^\s+(?:schedule|workflow_run):\s*$", trigger):
        return False
    push_match = re.search(r"(?ms)^  push:\s*\n(.*?)(?=^  [A-Za-z0-9_-]+\s*:|\Z)", content)
    if not push_match or push_match.group(1).strip() != "branches:\n      - INFINITY-0.11-VIRTUAL-DESKTOPS":
        return False
    required = (
        re.search(r"(?m)^\s+pull_request:\s*$", trigger),
        re.search(r"(?m)^\s+workflow_dispatch:\s*$", trigger),
        re.search(r"(?m)^\s+branches:\s*$", trigger),
        re.search(r"(?m)^\s+- INFINITY-PACK-14-REMOTE-FRAME-PIPELINE\s*$", trigger),
        re.search(r"(?m)^permissions:\s*\n\s+contents:\s*read\s*$", content),
        re.search(r"(?m)^    needs:\s*verify\s*$", job),
        re.search(
            r"(?m)^    if:\s*\$\{\{\s*\(github\.event_name\s*==\s*'pull_request'\s*&&\s*github\.event\.pull_request\.head\.ref\s*==\s*'INFINITY-0\.11-VIRTUAL-DESKTOPS'\s*&&\s*github\.event\.pull_request\.head\.repo\.full_name\s*==\s*github\.repository\s*&&\s*github\.event\.pull_request\.base\.ref\s*==\s*'INFINITY-PACK-14-REMOTE-FRAME-PIPELINE'\s*\)\s*\|\|\s*\(\(github\.event_name\s*==\s*'push'\s*\|\|\s*github\.event_name\s*==\s*'workflow_dispatch'\)\s*&&\s*github\.ref\s*==\s*'refs/heads/INFINITY-0\.11-VIRTUAL-DESKTOPS'\s*\)\s*\}\}\s*$",
            job,
        ),
        re.search(r"(?m)^    runs-on:\s*ubuntu-latest\s*$", job),
        re.search(r"(?m)^\s+permissions:\s*\n\s+contents:\s*read\s*$", job),
        re.search(r"actions/checkout@v7", job),
        re.search(r"(?m)^\s+ref:\s*\$\{\{\s*github\.sha\s*\}\}\s*$", job),
        re.search(r"EXPECTED_SOURCE_SHA", job),
        re.search(r"EXPECTED_HEAD_BRANCH", job),
        re.search(r"EXPECTED_BASE_BRANCH", job),
        re.search(r"EXPECTED_HEAD_REPOSITORY", job),
        re.search(r"GITHUB_EVENT_NAME", job),
        re.search(r"GITHUB_REF", job),
        re.search(r"git rev-parse HEAD", job),
        re.search(r"keytool\s+-genkeypair", job),
        re.search(r"(?s)keytool\s+-genkeypair.*?-storetype\s+PKCS12", job),
        re.search(r"openssl\s+rand", job),
        re.search(r"CN=INFINITY VALIDATION ONLY", job),
        re.search(r"INFINITY_KEYSTORE_FILE", job),
        re.search(r"INFINITY_KEYSTORE_PASSWORD", job),
        re.search(r"INFINITY_KEY_ALIAS", job),
        re.search(r"INFINITY_KEY_PASSWORD", job),
        re.search(r"-PINFINITY_BUILD_FREERDP_NATIVE=true", job),
        re.search(r"-PINFINITY_REMOTE_ACCEPTANCE_BUILD=true", job),
        re.search(r"-PINFINITY_REMOTE_ACCEPTANCE_EXPIRES_AT_EPOCH", job),
        re.search(r"172800", job),
        re.search(r"FILE_TRANSFER_ENABLED=false", job),
        re.search(r"CLIPBOARD_REDIRECTION_ENABLED=false", job),
        re.search(r":freerdpCore:externalNativeBuildRelease", job),
        re.search(r"assembleRelease", job),
        re.search(r"testReleaseUnitTest", job),
        re.search(r"lintRelease", job),
        re.search(r"app/build/outputs/apk/release/app-release\.apk", job),
        re.search(r"APKSIGNER.*verify\s+--verbose\s+--print-certs", job),
        re.search(r"keytool\s+-exportcert", job),
        re.search(r"APK_CERT_SHA256", job),
        re.search(r"KEYSTORE_CERT_SHA256", job),
        re.search(r"certificate SHA-256 digest", job),
        re.search(r'(?im)^\s*AAPT="\$\(\s*find .*?\b-name aapt\b.*', job),
        re.search(r'(?im)^\s*"\$\{AAPT\}"\s+dump\s+badging', job),
        re.search(r"versionCode='8' versionName='0\.11\.0'", job),
        re.search(r"readelf\s+-h", job),
        re.search(r"lib/arm64-v8a", job),
        re.search(r"sha256sum", job),
        re.search(r"release-validation-acceptance\.txt", job),
    )
    if not all(required):
        return False
    forbidden = (
        r"(?i)secrets\.|softprops/action-gh-release|gh\s+release|actions/upload-release-asset|"
        r"contents:\s*write|packages:\s*write|INFINITY_KEYSTORE_BASE64|push:|schedule:"
    )
    if re.search(forbidden, job):
        return False
    artifact_blocks = _artifact_steps(job)
    if len(artifact_blocks) != 1:
        return False
    artifact_block = artifact_blocks[0]
    return bool(
        "app/build/outputs/apk/release/app-release.apk" in artifact_block
        and "release-validation-acceptance.txt" in artifact_block
        and re.search(r"(?m)^\s+name:\s*PROJECT-INFINITY-0\.11-TEMPORARY-RELEASE-APK\s*$", artifact_block)
        and "if-no-files-found: error" in artifact_block
        and re.search(r"(?m)^\s+retention-days:\s*7\s*$", artifact_block)
    )


def _is_safe_freerdp_native_workflow(path: Path, content: str) -> bool:
    """Allow only the narrowly-scoped FreeRDP arm64 native build and AAR inspection; never an APK."""
    if path.name != "freerdp-android.yml":
        return False
    required = (
        re.search(r"(?m)^on:\s*\n\s+pull_request:", content),
        re.search(r"(?m)^\s+workflow_dispatch:\s*$", content),
        re.search(r"(?m)^permissions:\s*\n\s+contents:\s*read\s*$", content),
        re.search(r"(?m)^\s+gradle -PINFINITY_BUILD_FREERDP_NATIVE=true :freerdpCore:externalNativeBuildDebug :freerdpCore:bundleDebugAar --no-daemon --max-workers=2 --stacktrace\s*$", content),
        """AAR="$(find freerdp-core/build -type f -name '*.aar' -print -quit)" """ .strip() in content,
        'unzip -Z1 "$AAR"' in content,
        "readelf -h" in content,
        "ELF64" in content,
        "AArch64" in content,
        "65bcca1913a28cbdd7eb913599f692bd2b707991" in content,
        "ndk;27.0.12077973" in content,
        "cmake;3.22.1" in content,
        "jni/arm64-v8a/$library" in content,
    )
    forbidden = re.compile(
        r"(?im)^\s*gradle\s+.*\b(?:assemble\w*|package\w*|install\w*|publish\w*)\b|\.apk\b|"
        r"signingConfig|signingConfigs|apksigner|jarsigner|secrets\.|"
        r"actions/upload-artifact|app/build/outputs|softprops/action-gh-release|gh\s+release"
    )
    return all(required) and not forbidden.search(content)


def _audit_file(workflow: Path) -> list[str]:
    try:
        content = workflow.read_text(encoding="utf-8")
    except OSError as exc:
        return [f"{workflow}: cannot read workflow: {exc}"]

    # APK generation remains deny-by-default. The only Release exception is a
    # same-repository 0.11 PR job that needs the source gate and uses a 48-hour
    # remote-acceptance window plus a one-run ephemeral signing identity.
    disabled_apk_workflow = _is_temporarily_disabled_apk_workflow(workflow, content)
    safe_debug_workflow = _is_safe_manual_debug_apk_workflow(workflow, content)
    safe_pr_release_job = _is_safe_pr_release_validation_job(workflow, content)
    safe_freerdp_native = _is_safe_freerdp_native_workflow(workflow, content)
    if safe_pr_release_job:
        bounds = _release_validation_job_bounds(content)
        assert bounds is not None
        start, end, _ = bounds
        content = content[:start] + content[end:]
    if workflow.name == MANUAL_DEBUG_APK_WORKFLOW and not (safe_debug_workflow or disabled_apk_workflow):
        return [f"{workflow}: manual DEBUG APK workflow does not satisfy the strict PR #87 allowlist"]

    findings: list[str] = []
    normalized_shell = content.replace("\\\n", " ")
    gradle_build = any(
        GRADLE_INVOKED.search(line) and FORBIDDEN_GRADLE_TASK.search(line)
        for line in normalized_shell.splitlines()
    )
    has_apk_output = any(
        pattern.search(content)
        for pattern in (APK_REFERENCE, GENERIC_OUTPUT, SIGNING, RELEASE_UPLOAD)
    )
    if (gradle_build or has_apk_output) and not (disabled_apk_workflow or safe_debug_workflow or safe_freerdp_native):
        findings.append(f"{workflow}: APK build, signing, or publication route is not disabled")

    if not (disabled_apk_workflow or safe_debug_workflow or safe_freerdp_native):
        for block in _artifact_steps(content):
            path_match = re.search(
                r"(?ims)^[ ]*path[ ]*:[ ]*(.*?)(?=^[ ]*[a-zA-Z_-]+[ ]*:|\Z)",
                block,
            )
            name_match = re.search(r"(?im)^\s*name\s*:\s*(.*?)\s*$", block)
            path_value = path_match.group(1).strip() if path_match else ""
            name_value = name_match.group(1).strip() if name_match else ""

            if APK_REFERENCE.search(name_value) or APK_REFERENCE.search(path_value):
                findings.append(f"{workflow}: artifact upload references an APK name/path/output")
            elif GENERIC_OUTPUT.search(path_value):
                findings.append(f"{workflow}: artifact upload references generic build/outputs")
            elif path_value:
                entries = [
                    line.strip().strip("'\"")
                    for line in path_value.splitlines()
                    if line.strip() and line.strip() not in ("|", ">")
                ]
                if not entries or any(not _path_is_narrow_test_report(item) for item in entries):
                    findings.append(f"{workflow}: artifact upload path is broad, dynamic, or not an allowlisted test report")
            else:
                findings.append(f"{workflow}: artifact upload has no explicit allowlisted test-report path")

    return findings


def audit_workflow(path: str | Path) -> list[str]:
    target = Path(path)
    if not target.exists():
        return [f"Cannot find workflow target: {target}"]
    if target.is_dir():
        workflows = sorted(
            item for item in target.rglob("*")
            if item.is_file() and item.suffix.lower() in (".yml", ".yaml")
        )
        findings = [finding for workflow in workflows for finding in _audit_file(workflow)]
        return sorted(findings)
    return sorted(_audit_file(target))


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(".github/workflows")
    errors = audit_workflow(target)
    if errors:
        print("\n".join("FAIL: " + error for error in errors))
        raise SystemExit(1)
    print("Workflow policy passed: Release APK is gated behind source verification and ephemeral signing; FreeRDP native exception remains ARM64-only")
