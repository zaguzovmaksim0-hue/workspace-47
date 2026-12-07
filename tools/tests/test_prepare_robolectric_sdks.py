"""Behavioral invariant checks for scripts/ci/prepare-robolectric-sdks.sh."""
import hashlib
import os
from pathlib import Path
import shutil
import stat
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[2] / "scripts/ci/prepare-robolectric-sdks.sh"


class PrepareRobolectricSdksTest(unittest.TestCase):
    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.addCleanup(self.work.cleanup)
        self.root = Path(self.work.name)
        (self.root / "scripts/ci").mkdir(parents=True)
        self.script = self.root / "scripts/ci/prepare-robolectric-sdks.sh"
        shutil.copy2(SCRIPT, self.script)
        self.manifest = self.root / "scripts/ci/robolectric-sdks.sha256"
        self.sdk_dir = self.root / ".gradle/robolectric-sdks"
        self.github_env = self.root / "github.env"
        self.github_env.write_text("", encoding="utf-8")
        self.mirror = self.root / "mirror"
        self.mirror.mkdir()
        self.bin_dir = self.root / "bin"
        self.bin_dir.mkdir()
        self._install_fake_curl()

    def _install_fake_curl(self):
        curl = self.bin_dir / "curl"
        curl.write_text(
            "#!/usr/bin/env bash\n"
            "set -euo pipefail\n"
            "out=''\n"
            "url=''\n"
            "while (($# > 0)); do\n"
            "  case \"$1\" in\n"
            "    -o) out=\"$2\"; shift 2 ;;\n"
            "    --connect-timeout|--max-time) shift 2 ;;\n"
            "    -*) shift ;;\n"
            "    *) url=\"$1\"; shift ;;\n"
            "  esac\n"
            "done\n"
            "name=\"${url##*/}\"\n"
            "if [[ \"${FAKE_CURL_FAIL:-0}\" == 1 ]]; then exit 22; fi\n"
            "cp \"${FAKE_MIRROR:?}/$name\" \"$out\"\n",
            encoding="utf-8",
        )
        curl.chmod(curl.stat().st_mode | stat.S_IXUSR)

    def _run(self, extra_env=None):
        env = dict(
            os.environ,
            PATH=f"{self.bin_dir}:{os.environ['PATH']}",
            GITHUB_ENV=str(self.github_env),
            FAKE_MIRROR=str(self.mirror),
        )
        if extra_env:
            env.update(extra_env)
        return subprocess.run(
            ["bash", str(self.script)],
            cwd=self.root,
            env=env,
            capture_output=True,
            text=True,
            timeout=15,
        )

    def _publish(self, name, payload):
        (self.mirror / name).write_bytes(payload)
        return hashlib.sha256(payload).hexdigest()

    def test_valid_manifest_prunes_unexpected_files_and_symlinks(self):
        jar_a = "android-all-instrumented-16-robolectric-13921718-i7.jar"
        digest_a = self._publish(jar_a, b"synthetic-sdk-a")
        self.manifest.write_text(f"{digest_a}  {jar_a}\n", encoding="utf-8")

        self.sdk_dir.mkdir(parents=True)
        (self.sdk_dir / "stale-extra.jar").write_bytes(b"unexpected")
        os.symlink("/etc/hosts", self.sdk_dir / "evil-link.jar")
        os.symlink("/etc/hosts", self.sdk_dir / jar_a)

        result = self._run()
        self.assertEqual(0, result.returncode, result.stderr)
        entries = sorted(p.name for p in self.sdk_dir.iterdir())
        self.assertEqual([jar_a], entries)
        self.assertFalse((self.sdk_dir / jar_a).is_symlink())
        self.assertEqual(b"synthetic-sdk-a", (self.sdk_dir / jar_a).read_bytes())
        self.assertIn(f"W47_ROBOLECTRIC_DIR={self.sdk_dir}", self.github_env.read_text(encoding="utf-8"))

    def test_rejects_malformed_duplicate_blank_empty_and_corrupted_entries(self):
        jar_a = "android-all-instrumented-16-robolectric-13921718-i7.jar"
        digest_a = self._publish(jar_a, b"synthetic-sdk-a")
        bad_manifests = [
            "",
            "\n",
            f"{digest_a}  ../escape.jar\n",
            f"{digest_a}  evil.jar\n",
            f"not-a-sha  {jar_a}\n",
            f"{digest_a}  {jar_a}\n{digest_a}  {jar_a}\n",
            f"{'0' * 64}  {jar_a}\n",
        ]
        for idx, content in enumerate(bad_manifests):
            self.manifest.write_text(content, encoding="utf-8")
            result = self._run()
            self.assertNotEqual(0, result.returncode, f"case {idx} unexpectedly succeeded")
            self.assertFalse((self.sdk_dir / f"{jar_a}.part").exists())


if __name__ == "__main__":
    unittest.main()
