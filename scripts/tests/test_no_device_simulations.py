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


class DeviceSimulationPolicyTest(unittest.TestCase):
    def test_emulator_runner_is_rejected(self):
        content = """name: no emulators
jobs:
  test:
    steps:
      - uses: reactivecircus/android-emulator-runner@v2
"""
        self.assertEqual(run_guard("android-validation-release.yml", content), 1)

    def test_connected_instrumentation_task_is_rejected(self):
        content = """name: no connected instrumentation
jobs:
  test:
    steps:
      - run: gradle connectedDebugAndroidTest
"""
        self.assertEqual(run_guard("android-pr.yml", content), 1)

    def test_physical_hardware_pending_note_is_allowed(self):
        content = """name: Android closeout
jobs:
  closeout:
    steps:
      - run: echo "Instrumented execution awaits a connected physical device."
      - run: gradle compileDebugAndroidTestKotlin
"""
        self.assertEqual(run_guard("android-validation-release.yml", content), 0)


if __name__ == "__main__":
    unittest.main()
