"""The parallel JVM budget is opt-in and conservative on constrained runners."""

import importlib.util
import os
from pathlib import Path
import random
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import yaml

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/ci/configure-android-gradle.py"
GIB = 1024**3


class AndroidTestWorkerBudgetTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        spec = importlib.util.spec_from_file_location("android_gradle", SCRIPT)
        cls.settings = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.settings)

    def test_hosted_workers_only_and_both_resource_floors_are_inclusive(self):
        workers = self.settings.worker_count
        self.assertEqual(2, workers(True, 4, 12 * GIB, "max 100000", "max"))
        self.assertEqual(2, workers(True, 8, 16 * GIB, "400000 100000", str(12 * GIB)))
        self.assertEqual(1, workers(False, 8, 32 * GIB, "max 100000", "max"))
        self.assertEqual(1, workers(True, 3, 32 * GIB, "max 100000", "max"))
        self.assertEqual(1, workers(True, 4, 12 * GIB - 1, "max 100000", "max"))
        self.assertEqual(1, workers(True, 8, 16 * GIB, "399999 100000", "max"))
        self.assertEqual(1, workers(True, 8, 16 * GIB, "max 100000", str(12 * GIB - 1)))

    def test_unknown_or_invalid_limits_never_expand_the_budget(self):
        for bad in ("", "unknown", "-1", "0", "max max", "max 0", "400000 0", "400000 100000 junk"):
            with self.subTest(value=bad):
                self.assertEqual(1, self.settings.worker_count(True, 8, 24 * GIB, bad, "max"))
                self.assertEqual(1, self.settings.worker_count(True, 8, 24 * GIB, "max 100000", bad))

    def test_seeded_budgets_never_exceed_effective_capacity(self):
        rng = random.Random(0x47C1)
        for _ in range(1024):
            hosted = rng.choice((False, True))
            cpus = rng.randrange(1, 33)
            ram = rng.randrange(4, 65) * GIB
            period = rng.randrange(1000, 100001)
            quota = rng.randrange(1, 16 * period)
            cap = rng.randrange(1, 64 * GIB)
            expected = 2 if hosted and min(cpus, quota // period) >= 4 and min(ram, cap) >= 12 * GIB else 1
            actual = self.settings.worker_count(hosted, cpus, ram, f"{quota} {period}", str(cap))
            self.assertEqual(expected, actual, (hosted, cpus, ram, quota, period, cap))

    @patch.dict(os.environ, GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted")
    @patch("os.sched_getaffinity", return_value=set(range(4)), create=True)
    @patch("os.sysconf", side_effect=lambda key: {"SC_PAGE_SIZE": 4096, "SC_PHYS_PAGES": 4194304}[key])
    def test_tighter_parent_group_and_missing_membership_fall_back_to_one_worker(self, *_):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            member = root / "membership"
            leaf = root / "runner" / "job"
            leaf.mkdir(parents=True)
            count = self.settings.hosted_worker_count
            self.assertEqual(1, count(root, member))
            member.write_text("0::/runner/job\n")
            (leaf / "memory.max").write_text("max")
            self.assertEqual(2, count(root, member))
            (leaf.parent / "cpu.max").write_text("200000 100000")
            self.assertEqual(1, count(root, member))
            (leaf.parent / "cpu.max").write_text("max 100000")
            (root / "memory.max").write_text(str(8 * GIB))
            self.assertEqual(1, count(root, member))

    def test_script_preserves_existing_settings_and_single_worker_fallback(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            properties = path / "gradle.properties"
            properties.write_text("org.gradle.caching=true\n")
            env_file = path / "github-env"
            env_file.write_text("W47_ROBOLECTRIC_DIR=fixture\n")
            env = dict(os.environ, GRADLE_USER_HOME=directory, GITHUB_ENV=str(env_file),
                       GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="self-hosted")
            subprocess.run([sys.executable, SCRIPT], check=True, env=env, capture_output=True)
            self.assertEqual(["org.gradle.caching=true", "org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8"],
                             properties.read_text().splitlines())
            self.assertEqual(["W47_ROBOLECTRIC_DIR=fixture", "W47_CI_TEST_FORKS=1"],
                             env_file.read_text().splitlines())

    def test_four_android_unit_jobs_and_r8_opt_in_before_running_gradle(self):
        jobs = yaml.load((ROOT / ".github/workflows/ci.yml").read_text(), Loader=yaml.BaseLoader)["jobs"]
        selected = set()
        for name, job in jobs.items():
            steps = [s.get("run", "") for s in job.get("steps", [])]
            if "python3 scripts/ci/configure-android-gradle.py" in steps:
                selected.add(name)
                index = steps.index("python3 scripts/ci/configure-android-gradle.py")
                self.assertLess(index, next(i for i, cmd in enumerate(steps) if "gradle-with-retry.sh" in cmd))
        self.assertEqual({"android-release", "android-release-unit", "android-debug", "android-qa", "android-optimized"}, selected)
        for name in selected:
            commands = " ".join(step.get("run", "") for step in jobs[name]["steps"])
            self.assertEqual(name != "android-release", "prepare-robolectric-sdks.sh" in commands)
            self.assertEqual(name != "android-release", "UnitTest" in commands)
        gradle = (ROOT / "app/build.gradle.kts").read_text()
        self.assertIn('maxHeapSize = "2g"', gradle)
        self.assertIn('maxParallelForks = if (System.getenv("W47_CI_TEST_FORKS") == "2") 2 else 1', gradle)
