import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from verify_no_apk_builds import audit_workflow


def audit_text(content: str) -> list[str]:
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / "workflow.yml"
        path.write_text(content, encoding="utf-8")
        return audit_workflow(path)


def audit_named_workflow(name: str, content: str) -> list[str]:
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / name
        path.write_text(content, encoding="utf-8")
        return audit_workflow(path)


class NoApkBuildPolicyTest(unittest.TestCase):
    def test_source_only_workflow_is_accepted(self):
        self.assertEqual(audit_text("steps:\n  - run: gradle compileDebugKotlin testDebugUnitTest lintDebug\n"), [])

    def test_debug_and_release_apk_tasks_are_rejected(self):
        self.assertTrue(audit_text("run: gradle assembleDebug"))
        self.assertTrue(audit_text("run: gradle assembleRelease"))

    def test_gradle_wrapper_apk_tasks_are_rejected(self):
        self.assertTrue(audit_text("run: ./gradlew assembleDebug"))
        self.assertTrue(audit_text("run: gradlew.bat bundleRelease"))

    def test_gradle_wrapper_continuation_cannot_hide_apk_task(self):
        content = "run: ./gradlew \\\n  assembleDebug"
        self.assertTrue(audit_text(content))

    def test_apk_output_variable_reference_is_rejected(self):
        self.assertTrue(audit_text('run: cp "$APK_OUTPUT_PATH" ./dist/'))

    def test_install_and_build_tasks_are_rejected(self):
        self.assertTrue(audit_text("run: gradle :app:installDebug"))
        self.assertTrue(audit_text("run: gradle build"))

    def test_package_and_bundle_tasks_are_rejected(self):
        self.assertTrue(audit_text("run: gradle packageDebug"))
        self.assertTrue(audit_text("run: gradle bundleRelease"))

    def test_signing_configuration_is_rejected(self):
        self.assertTrue(audit_text("signingConfig = signingConfigs.release"))

    def test_apk_artifact_name_and_path_are_rejected(self):
        content = """steps:
  - name: Upload
    uses: actions/upload-artifact@v7
    with:
      name: app-debug.apk
      path: app/build/outputs/apk/debug/app-debug.apk
"""
        self.assertTrue(audit_text(content))

    def test_generic_outputs_directory_is_rejected(self):
        content = """steps:
  - name: Upload
    uses: actions/upload-artifact@v7
    with:
      name: build-files
      path: app/build/outputs/**
"""
        self.assertTrue(audit_text(content))

    def test_wildcard_apk_path_is_rejected(self):
        content = """steps:
  - name: Upload
    uses: actions/upload-artifact@v7
    with:
      name: binaries
      path: **/*.apk
"""
        self.assertTrue(audit_text(content))

    def test_indirect_apk_output_variable_is_rejected(self):
        content = """steps:
  - name: Upload
    uses: actions/upload-artifact@v7
    with:
      name: reports
      path: ${{ env.APK_OUTPUT_PATH }}
"""
        self.assertTrue(audit_text(content))

    def test_dynamic_artifact_path_is_rejected_closed(self):
        content = """steps:
  - name: Upload
    uses: actions/upload-artifact@v7
    with:
      name: build
      path: ${{ env.ARTIFACT_PATH }}
"""
        self.assertTrue(audit_text(content))

    def test_indirect_generic_output_directory_is_rejected(self):
        content = """steps:
  - name: Upload
    uses: actions/upload-artifact@v7
    with:
      name: build
      path: ${{ env.OUTPUT_DIRECTORY }}
"""
        self.assertTrue(audit_text(content))

    def test_release_asset_publication_is_rejected(self):
        content = """steps:
  - name: Publish release assets
    uses: softprops/action-gh-release@v3
    with:
      files: app-release.apk
"""
        self.assertTrue(audit_text(content))

    def test_xml_html_test_reports_are_allowed(self):
        content = """steps:
  - name: Upload reports
    if: always()
    uses: actions/upload-artifact@v7
    with:
      name: ANDROID-TEST-REPORTS-${{ github.sha }}
      path: |
        app/build/test-results/**
        app/build/reports/tests/**
      if-no-files-found: warn
      retention-days: 14
"""
        self.assertEqual(audit_text(content), [])

    def test_android_and_freerdp_lint_html_reports_are_allowed(self):
        content = """steps:
  - uses: actions/upload-artifact@v7
    with:
      name: lint
      path: |
        app/build/reports/lint-results*.html
        freerdp-core/build/reports/lint-results*.html
"""
        self.assertEqual(audit_text(content), [])

    def test_single_xml_report_is_allowed(self):
        content = """steps:
  - uses: actions/upload-artifact@v7
    with:
      name: junit
      path: app/build/test-results/testDebugUnitTest/TEST-result.xml
"""
        self.assertEqual(audit_text(content), [])

    def test_windows_companion_non_apk_artifact_is_allowed(self):
        content = """steps:
  - uses: actions/upload-artifact@v7
    with:
      name: INFINITY-WINDOWS-COMPANION-win-x64
      path: artifacts/infinity-windows-companion/
"""
        self.assertEqual(audit_text(content), [])

    def test_windows_companion_desktop_non_apk_artifact_is_allowed(self):
        content = """steps:
  - uses: actions/upload-artifact@v7
    with:
      name: INFINITY-WINDOWS-COMPANION-DESKTOP-win-x64
      path: artifacts/infinity-windows-companion-desktop/
"""
        self.assertEqual(audit_text(content), [])


    def test_safe_freerdp_native_workflow_is_allowed(self):
        self.assertEqual(
            audit_named_workflow("freerdp-android.yml", self._freerdp_native_workflow_fixture()),
            [],
        )

    def test_freerdp_native_workflow_cannot_build_an_apk(self):
        content = self._freerdp_native_workflow_fixture().replace(
            ":freerdpCore:bundleDebugAar", ":freerdpCore:bundleDebugAar assembleDebug"
        )
        self.assertTrue(audit_named_workflow("freerdp-android.yml", content))

    def _freerdp_native_workflow_fixture(self):
        return """name: INFINITY FreeRDP Android Native Verification
on:
  pull_request:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  android-arm64-native:
    steps:
      - run: sdkmanager --install "ndk;27.0.12077973" "cmake;3.22.1"
      - run: |
          test "$(git -C external/FreeRDP rev-parse HEAD)" = "65bcca1913a28cbdd7eb913599f692bd2b707991"
          gradle -PINFINITY_BUILD_FREERDP_NATIVE=true :freerdpCore:externalNativeBuildDebug :freerdpCore:bundleDebugAar --no-daemon --max-workers=2 --stacktrace
      - run: |
          readelf -h library.so
          echo "ELF64 AArch64"
          AAR="$(find freerdp-core/build -type f -name '*.aar' -print -quit)"
          unzip -Z1 "$AAR" | grep -Fx "jni/arm64-v8a/$library"
"""

    def test_codmagic_release_apk_build_route_is_rejected(self):
        content = """workflows:
  infinity-core-android:
    scripts:
      - name: Build APKs
        script: gradle assembleDebug assembleRelease
    artifacts:
      - app/build/outputs/apk/**/*.apk
"""
        self.assertTrue(audit_named_workflow("codemagic.yaml", content))

    def test_codmagic_source_only_pipeline_is_allowed(self):
        content = """workflows:
  infinity-core-android:
    scripts:
      - name: Unit tests
        script: gradle testDebugUnitTest testReleaseUnitTest
      - name: Lint
        script: gradle lintDebug lintRelease
    artifacts:
      - app/build/test-results/**/*.xml
      - app/build/reports/lint-results*.html
"""
        self.assertEqual(audit_named_workflow("codemagic.yaml", content), [])

    def test_manual_apk_workflow_requires_every_job_disabled(self):
        content = """name: legacy release
on:
  workflow_dispatch:
jobs:
  build:
    if: false # temporary release hold
    steps:
      - run: gradle assembleRelease
"""
        self.assertEqual(audit_named_workflow("publish-release.yml", content), [])

    def test_all_manual_apk_workflows_are_accepted_only_when_disabled(self):
        disabled = """name: blocked APK workflow
on:
  workflow_dispatch:
jobs:
  build:
    if: false # source-only recovery
    steps:
      - run: gradle assembleRelease
      - uses: actions/upload-artifact@v7
        with:
          name: validation.apk
          path: app/build/outputs/apk/release/app-release.apk
"""
        for workflow_name in ("android.yml", "android-validation-release.yml", "publish-release.yml"):
            with self.subTest(workflow=workflow_name):
                self.assertEqual(audit_named_workflow(workflow_name, disabled), [])

    def test_manual_apk_workflow_with_enabled_job_is_rejected(self):
        enabled = """name: blocked APK workflow
on:
  workflow_dispatch:
jobs:
  build:
    if: true
    steps:
      - run: gradle assembleRelease
"""
        for workflow_name in ("android.yml", "android-validation-release.yml"):
            with self.subTest(workflow=workflow_name):
                self.assertTrue(audit_named_workflow(workflow_name, enabled))

    def test_manual_apk_workflow_without_job_gate_is_rejected(self):
        content = """name: legacy release
on:
  workflow_dispatch:
jobs:
  build:
    steps:
      - run: gradle assembleRelease
"""
        self.assertTrue(audit_named_workflow("android.yml", content))

    def test_manual_apk_workflow_with_an_ungated_second_job_is_rejected(self):
        content = """name: legacy release
on:
  workflow_dispatch:
jobs:
  build:
    if: false
    steps:
      - run: gradle assembleRelease
  publish:
    steps:
      - uses: softprops/action-gh-release@v3
"""
        self.assertTrue(audit_named_workflow("publish-release.yml", content))


    def test_authorized_manual_debug_workflow_is_allowed(self):
        self.assertEqual(
            audit_named_workflow("android.yml", self._authorized_debug_workflow_fixture()),
            [],
        )

    def _authorized_debug_workflow_fixture(self):
        return """name: PROJECT INFINITY 0.10 - DEBUG TEST APK
on:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  build-debug-test-apk:
    if: ${{ github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/INFINITY-0.11-VIRTUAL-DESKTOPS' }}
    steps:
      - uses: actions/checkout@v7
        with:
          ref: INFINITY-0.11-VIRTUAL-DESKTOPS
      - name: Install Android native build toolchain
        run: sdkmanager --install "platforms;android-35" "build-tools;35.0.0" "ndk;27.0.12077973" "cmake;3.22.1"
      - name: Compile native and DEBUG
        run: |
          gradle -PINFINITY_BUILD_FREERDP_NATIVE=true :freerdpCore:externalNativeBuildDebug compileDebugKotlin testDebugUnitTest lintDebug assembleDebug --stacktrace
      - name: Verify DEBUG APK and native libraries
        run: |
          APK="app/build/outputs/apk/debug/app-debug.apk"
          test -s "${APK}"
          APK_ENTRIES="$(unzip -Z1 "${APK}")"
          REQUIRED_FREERDP_LIBRARIES=(
            libfreerdp-android.so
            libfreerdp3.so
            libfreerdp-client3.so
            libwinpr3.so
            libssl.so
            libcrypto.so
            liburiparser.so
          )
          for library in "${REQUIRED_FREERDP_LIBRARIES[@]}"; do
            entry="lib/arm64-v8a/${library}"
            grep -Fxq "${entry}" <<< "${APK_ENTRIES}"
            extracted="apk-native-inspection/${library}"
            unzip -p "${APK}" "${entry}" > "${extracted}"
            test -s "${extracted}"
            readelf -h "${extracted}"
            echo "ELF64 AArch64"
          done
          "${APKSIGNER}" verify --verbose --print-certs "${APK}"
      - uses: actions/upload-artifact@v7
        with:
          name: PROJECT-INFINITY-0.10-DEBUG-APK-EVIDENCE
          path: |
            app-debug-sha256.txt
            app-debug-size.txt
            app-debug-signature.txt
            app-debug-freerdp-libraries.txt
      - name: Upload verified DEBUG APK
        uses: actions/upload-artifact@v7
        with:
          name: PROJECT-INFINITY-0.10-DEBUG-APK
          path: app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error
          retention-days: 14
"""

    def test_authorized_pr_release_job_is_allowed_only_after_source_verification(self):
        self.assertEqual(audit_named_workflow("android-pr.yml", Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8")), [])

    def test_release_validation_apk_job_remains_hard_disabled(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8")
        self.assertIn("if: ${{ false && github.event_name == 'workflow_dispatch'", content)
        enabled = content.replace("if: ${{ false && github.event_name", "if: ${{ github.event_name", 1)
        self.assertTrue(audit_named_workflow("android-pr.yml", enabled))

    def test_release_job_rejects_missing_aapt_badging_verification(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            '''          "${AAPT}" dump badging "${APK}" | grep -Fq "versionCode='8' versionName='0.11.0'"''',
            "          echo skipped package identity verification",
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_rejects_aapt_lookup_for_another_tool(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace("-name aapt", "-name zipalign")
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_allows_blank_line_before_workflow_dispatch(self):
        needle = """      - INFINITY-0.11-VIRTUAL-DESKTOPS
  push:
    branches:
      - INFINITY-0.11-VIRTUAL-DESKTOPS
      - security/audit-hardening-2026-11
  workflow_dispatch:
    inputs:"""
        replacement = """      - INFINITY-0.11-VIRTUAL-DESKTOPS
  push:
    branches:
      - INFINITY-0.11-VIRTUAL-DESKTOPS
      - security/audit-hardening-2026-11

  workflow_dispatch:
    inputs:"""
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(needle, replacement, 1)
        self.assertNotEqual(content, Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8"))
        self.assertEqual(audit_named_workflow("android-pr.yml", content), [])

    def test_release_job_rejects_wrong_base_branch(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "      - INFINITY-PACK-14-REMOTE-FRAME-PIPELINE",
            "      - main",
            1,
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_rejects_wrong_head_branch(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "inputs.build_validation_apk == true",
            "inputs.build_validation_apk == false",
            1,
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_rejects_an_additional_push_branch(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "  push:\n    branches:\n      - INFINITY-0.11-VIRTUAL-DESKTOPS",
            "  push:\n    branches:\n      - INFINITY-0.11-VIRTUAL-DESKTOPS\n      - main",
            1,
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_rejects_pull_request_triggered_apk_build(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "github.event_name == 'workflow_dispatch'",
            "github.event_name == 'pull_request'",
            1,
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_rejects_missing_manual_boolean_input(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "        default: false",
            "        default: true",
            1,
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_requires_source_verification_dependency(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "    needs: verify",
            "    needs: build",
            1,
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def test_release_job_rejects_commercial_signing_secret(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "keytool -genkeypair", "echo secrets.INFINITY_KEYSTORE_PASSWORD\n          keytool -genkeypair"
        )
        self.assertTrue(audit_named_workflow("android-pr.yml", content))

    def _authorized_release_validation_workflow_fixture(self):
        return r"""name: PROJECT INFINITY 0.11 - Source and Release Validation
on:
  pull_request:
    branches:
      - INFINITY-PACK-14-REMOTE-FRAME-PIPELINE
  push:
    branches:
      - INFINITY-0.11-VIRTUAL-DESKTOPS
  workflow_dispatch:
permissions:
  contents: read
jobs:
  verify:
    runs-on: ubuntu-latest
    steps:
      - run: gradle testDebugUnitTest
  build-release-validation:
    needs: verify
    permissions:
      contents: read
    if: ${{ (github.event_name == 'pull_request' && github.event.pull_request.head.ref == 'INFINITY-0.11-VIRTUAL-DESKTOPS' && github.event.pull_request.head.repo.full_name == github.repository && github.event.pull_request.base.ref == 'INFINITY-PACK-14-REMOTE-FRAME-PIPELINE') || ((github.event_name == 'push' || github.event_name == 'workflow_dispatch') && github.ref == 'refs/heads/INFINITY-0.11-VIRTUAL-DESKTOPS') }}
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
        with:
          ref: ${{ github.sha }}
      - run: |
          test "${EXPECTED_HEAD_BRANCH}" = "INFINITY-0.11-VIRTUAL-DESKTOPS"
          test "${EXPECTED_BASE_BRANCH}" = "INFINITY-PACK-14-REMOTE-FRAME-PIPELINE"
          test "${EXPECTED_HEAD_REPOSITORY}" = "${GITHUB_REPOSITORY}"
          test "$(git rev-parse HEAD)" = "${EXPECTED_SOURCE_SHA}"
          if [ "${GITHUB_EVENT_NAME}" != "pull_request" ]; then
            test "${GITHUB_REF}" = "refs/heads/INFINITY-0.11-VIRTUAL-DESKTOPS"
          fi
      - run: openssl rand -hex 32
      - run: |
          keytool -genkeypair -storetype PKCS12 -dname "CN=INFINITY VALIDATION ONLY"
      - run: |
          export INFINITY_KEYSTORE_FILE=/tmp/validation.p12
          export INFINITY_KEYSTORE_PASSWORD=ephemeral
          export INFINITY_KEY_ALIAS=infinity-validation-only
          export INFINITY_KEY_PASSWORD=ephemeral
          gradle -PINFINITY_BUILD_FREERDP_NATIVE=true -PINFINITY_REMOTE_ACCEPTANCE_BUILD=true -PINFINITY_REMOTE_ACCEPTANCE_EXPIRES_AT_EPOCH=2000000000 :freerdpCore:externalNativeBuildRelease compileReleaseKotlin testReleaseUnitTest lintRelease assembleRelease
          echo VALIDATION_WINDOW_SECONDS=172800
          echo FILE_TRANSFER_ENABLED=false
          echo CLIPBOARD_REDIRECTION_ENABLED=false
          echo release-validation-acceptance.txt
      - run: |
          APK="app/build/outputs/apk/release/app-release.apk"
          "${APKSIGNER}" verify --verbose --print-certs "${APK}"
          APK_CERT_SHA256=abc
          KEYSTORE_CERT_SHA256=abc
          keytool -exportcert -keystore validation.p12 -alias infinity-validation-only
          echo "certificate SHA-256 digest"
          AAPT="$(find "${ANDROID_HOME}/build-tools" -type f -name aapt | sort -V | tail -n 1)"
          "${AAPT}" dump badging "${APK}" | grep -Fq "versionCode='8' versionName='0.11.0'"
          zipalign -c -v 4 "${APK}"
          echo "lib/arm64-v8a/libfreerdp-android.so"
          echo "lib/arm64-v8a/libfreerdp3.so"
          echo "lib/arm64-v8a/libfreerdp-client3.so"
          echo "lib/arm64-v8a/libwinpr3.so"
          echo "lib/arm64-v8a/libssl.so"
          echo "lib/arm64-v8a/libcrypto.so"
          echo "lib/arm64-v8a/liburiparser.so"
          readelf -h lib/arm64-v8a/libfreerdp3.so
          echo "ELF64 AArch64"
          sha256sum "${APK}"
      - uses: actions/upload-artifact@v7
        with:
          name: PROJECT-INFINITY-0.11-TEMPORARY-RELEASE-APK
          path: |
            app/build/outputs/apk/release/app-release.apk
            release-validation-acceptance.txt
          if-no-files-found: error
          retention-days: 7
"""

    def test_instrumented_android_ui_reports_are_allowed(self):
        content = """steps:
  - name: Upload instrumented Android reports
    uses: actions/upload-artifact@v7
    with:
      name: UI-REPORTS
      path: app/build/reports/androidTests/connected/**
"""
        self.assertEqual(audit_text(content), [])

    def test_release_validation_workflow_with_commercial_secret_is_rejected(self):
        content = Path(".github/workflows/android-pr.yml").read_text(encoding="utf-8").replace(
            "keytool -genkeypair", "echo \\${{ secrets.INFINITY_KEYSTORE_PASSWORD }}\n      - run: keytool -genkeypair"
        )
        self.assertTrue(audit_named_workflow("android-validation-release.yml", content))

    def test_manual_debug_workflow_wrong_branch_is_rejected(self):
        content = """on:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  build:
    if: ${{ github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main' }}
    steps:
      - run: gradle assembleDebug
"""
        self.assertTrue(audit_named_workflow("android.yml", content))

    def test_manual_debug_workflow_with_commercial_signing_is_rejected(self):
        content = """on:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  build:
    if: ${{ github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/INFINITY-0.11-VIRTUAL-DESKTOPS' }}
    steps:
      - run: gradle assembleDebug
      - run: echo ${{ secrets.INFINITY_KEYSTORE_PASSWORD }}
"""
        self.assertTrue(audit_named_workflow("android.yml", content))


    def test_every_checkout_step_disables_persisted_credentials(self):
        for workflow in sorted(Path(".github/workflows").glob("*.yml")):
            lines = workflow.read_text(encoding="utf-8").splitlines()
            for index, line in enumerate(lines):
                if "uses: actions/checkout@" not in line:
                    continue
                indent = len(line) - len(line.lstrip())
                step_indent = max(0, indent - 2)
                start = index
                while start > 0:
                    candidate = lines[start - 1]
                    if len(candidate) - len(candidate.lstrip()) == step_indent and candidate.lstrip().startswith("- "):
                        break
                    start -= 1
                end = index + 1
                while end < len(lines):
                    candidate = lines[end]
                    if len(candidate) - len(candidate.lstrip()) == step_indent and candidate.lstrip().startswith("- "):
                        break
                    end += 1
                block = "\n".join(lines[start:end])
                with self.subTest(workflow=workflow.name, checkout_line=index + 1):
                    self.assertEqual(len(re.findall(r"(?m)^\s+with:\s*$", block)), 1)
                    self.assertRegex(block, r"(?m)^\s+persist-credentials:\s*false\s*$")

    def test_every_checked_in_workflow_pins_external_actions_to_full_shas(self):
        workflows = sorted(Path(".github/workflows").glob("*.yml"))
        self.assertTrue(workflows)
        for workflow in workflows:
            content = workflow.read_text(encoding="utf-8")
            actions = __import__("re").findall(r"(?m)^\s*uses:\s*([^\s#]+)", content)
            for action in actions:
                with self.subTest(workflow=workflow.name, action=action):
                    self.assertRegex(action, r"^[^@]+@[0-9a-f]{40}$")

    def test_checked_in_0_11_release_workflow_satisfies_its_policy(self):
        workflow = Path(".github/workflows/android-pr.yml")
        self.assertTrue(workflow.is_file())
        self.assertEqual(audit_workflow(workflow), [])

    def test_isolated_android_source_gate_is_source_only(self):
        workflow = Path(".github/workflows/android-source-gate.yml")
        self.assertTrue(workflow.is_file())
        self.assertEqual(audit_workflow(workflow), [])



if __name__ == "__main__":
    unittest.main()
