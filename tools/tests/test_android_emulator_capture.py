"""Behavioral checks for the hosted test-emulator recorder."""
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import tempfile
import unittest


WRAPPER = Path(__file__).resolve().parents[2] / "scripts/ci/capture-android-emulator.py"


class EmulatorCaptureTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        root = Path(work.name)
        sdk = root / "sdk"
        emulator_dir = sdk / "emulator"
        emulator_dir.mkdir(parents=True)
        self.capture = root / "jfm-qemu"
        self.launcher = emulator_dir / "emulator"
        fixture = emulator_dir / "qemu-system-fixture"
        shutil.copy2(sys.executable, fixture)
        self.launcher.write_text(
            f"#!{sys.executable}\nimport os, sys\n"
            f"os.execv({str(fixture)!r}, [{str(fixture)!r}, '-c', "
            "\"import os, signal, sys; print('guest stdout', flush=True); "
            "print('guest stderr', file=sys.stderr, flush=True); "
            "os.kill(os.getpid(), signal.SIGTERM) if sys.argv[-1] == 'signal' else sys.exit(139)\", "
            "*sys.argv[1:]])\n",
            encoding="utf-8",
        )
        self.launcher.chmod(0o755)
        self.env = dict(os.environ, CI="true", GITHUB_ACTIONS="true", RUNNER_OS="Linux",
                        RUNNER_ENVIRONMENT="github-hosted", RUNNER_TEMP=str(root), ANDROID_HOME=str(sdk))
        subprocess.run([sys.executable, WRAPPER, "install"], env=self.env, check=True, timeout=5)

    def launch(self, mode):
        result = subprocess.run([sys.executable, self.launcher, "-port", "5554", "-avd", "test", mode],
                                env=self.env, capture_output=True, timeout=5)
        status = json.loads((self.capture / "exit.json").read_text(encoding="utf-8"))
        self.assertEqual(status["phase"], "qemu-system")
        self.assertGreater(status["pid"], 0)
        self.assertIn("guest stdout", (self.capture / "stdout.log").read_text(encoding="utf-8"))
        self.assertIn("guest stderr", (self.capture / "stderr.log").read_text(encoding="utf-8"))
        return result, status

    def test_numeric_exit_is_not_a_signal(self):
        result, status = self.launch("ordinary")
        self.assertEqual(result.returncode, 139)
        self.assertEqual(status["exit_code"], 139)
        self.assertIsNone(status["signal"])

    def test_signal_is_not_a_numeric_exit(self):
        result, status = self.launch("signal")
        self.assertEqual(result.returncode, 128 + signal.SIGTERM)
        self.assertIsNone(status["exit_code"])
        self.assertEqual(status["signal"], signal.SIGTERM)
