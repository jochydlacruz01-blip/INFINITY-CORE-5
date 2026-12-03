import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
GUARD = ROOT / "scripts" / "verify_no_device_simulations.py"


def run_guard(filename: str, content: str) -> int:
    with tempfile.TemporaryDirectory() as temporary:
        root = Path(temporary)
        (root / filename).write_text(content, encoding="utf-8")
        result = subprocess.run(
            [sys.executable, str(GUARD), str(root)],
            cwd=ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        return result.returncode


def authorized_closeout_workflow() -> str:
    return """name: Android closeout
on:
  push:
    branches:
      - INFINITY-CONNECT-RECOVERY-INTEGRATION
  pull_request:
    branches:
      - INFINITY-BEYOND-LIMITS-0.11-RECOVERY
  workflow_dispatch:
permissions:
  contents: read
jobs:
  android-closeout:
    if: ${{ (github.event_name == 'pull_request' && github.event.pull_request.head.ref == 'INFINITY-CONNECT-RECOVERY-INTEGRATION') || (github.event_name == 'push' && github.ref == 'refs/heads/INFINITY-CONNECT-RECOVERY-INTEGRATION') || (github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/INFINITY-CONNECT-RECOVERY-INTEGRATION') }}
    steps:
      - uses: reactivecircus/android-emulator-runner@v2
        with:
          api-level: 34
          target: google_apis
          arch: x86_64
          profile: pixel_tablet
          emulator-boot-timeout: 900
          ram-size: 3072M
          heap-size: 768M
          disable-animations: true
          script: gradle -PINFINITY_TEST_EMULATOR=true connectedDebugAndroidTest
"""


class DeviceSimulationPolicyTest(unittest.TestCase):
    def test_branch_scoped_closeout_emulator_is_allowed(self):
        self.assertEqual(
            run_guard("android-validation-release.yml", authorized_closeout_workflow()),
            0,
        )

    def test_emulator_in_any_other_workflow_is_rejected(self):
        self.assertEqual(
            run_guard("android-pr.yml", authorized_closeout_workflow()),
            1,
        )

    def test_closeout_on_wrong_branch_is_rejected(self):
        content = authorized_closeout_workflow().replace(
            "INFINITY-CONNECT-RECOVERY-INTEGRATION",
            "UNTRUSTED-BRANCH",
        )
        self.assertEqual(
            run_guard("android-validation-release.yml", content),
            1,
        )


if __name__ == "__main__":
    unittest.main()
