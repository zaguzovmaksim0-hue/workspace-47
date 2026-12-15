"""Keep manual release-unit verification fast, credential-free and fail-closed."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ROOT / ".github/workflows"


class TaskVerifyPolicyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.workflow = yaml.load((WORKFLOWS / "task-verify.yml").read_text(), Loader=yaml.BaseLoader)
        cls.steps = cls.workflow["jobs"]["verify"]["steps"]
        ci = yaml.load((WORKFLOWS / "ci.yml").read_text(), Loader=yaml.BaseLoader)
        cls.release = ci["jobs"]["android-release-unit"]["steps"]

    def test_manual_only_exact_commit_and_no_credentials(self):
        self.assertEqual({"workflow_dispatch"}, set(self.workflow["on"]))
        inputs = self.workflow["on"]["workflow_dispatch"]["inputs"]
        self.assertEqual({"tests"}, set(inputs))
        self.assertEqual("string", inputs["tests"]["type"])
        self.assertEqual("false", inputs["tests"]["required"])
        self.assertEqual("", inputs["tests"]["default"])
        self.assertEqual({"contents": "read"}, self.workflow["permissions"])
        self.assertEqual({"verify"}, set(self.workflow["jobs"]))
        job = self.workflow["jobs"]["verify"]
        self.assertNotIn("environment", job)
        self.assertNotIn("if", job)
        self.assertNotIn("permissions", job)
        self.assertLessEqual(int(job["timeout-minutes"]), 30)
        self.assertNotRegex(str(self.workflow), r"continue-on-error|secrets\.|JFM_RELEASE_|keytool|github\.token")
        pins = {s["uses"] for s in self.release if "uses" in s}
        for step in self.steps:
            if "uses" in step:
                self.assertRegex(step["uses"], r"@[0-9a-f]{40}$")
                self.assertIn(step["uses"], pins)
        self.assertTrue(self.steps[0]["uses"].startswith("actions/checkout@"))
        self.assertEqual({"ref": "${{ github.sha }}", "persist-credentials": "false"}, self.steps[0]["with"])

    def test_shared_verified_caches_and_bounded_workers_before_tests(self):
        caches = [s for s in self.steps if s.get("uses", "").startswith("actions/cache@")]
        self.assertEqual(2, len(caches))
        shared = [s["with"] for s in self.release if s.get("uses", "").startswith("actions/cache@")]
        commands = [s.get("run", "") for s in self.steps]
        for cache, script in zip(caches, ("prepare-robolectric-sdks.sh", "prepare-android-sdk.sh")):
            self.assertIn(cache["with"], shared)
            self.assertEqual(f"bash scripts/ci/{script}", commands[self.steps.index(cache) + 1])
        self.assertEqual(".gradle/robolectric-sdks", caches[0]["with"]["path"])
        self.assertIn("hashFiles('scripts/ci/robolectric-sdks.sha256')", caches[0]["with"]["key"])
        self.assertTrue(caches[1]["with"]["key"].startswith("android-sdk-user-owned-"))
        self.assertTrue(any(s.get("uses", "").startswith("android-actions/setup-android@")
                            for s in self.steps[:self.steps.index(caches[1])]))
        gradle = next(s for s in self.steps if s.get("uses", "").startswith("gradle/actions/setup-gradle@"))
        self.assertEqual("true", gradle["with"]["cache-read-only"])
        self.assertLess(self.steps.index(gradle), commands.index("python3 scripts/ci/configure-android-gradle.py"))
        self.assertIn("bash scripts/ci/detekt.sh", commands[:-2])
        self.assertIn("python3 scripts/ci/configure-android-gradle.py", commands[:-2])
        for step in self.steps[:-1]:
            self.assertNotIn("if", step)
        self.assertNotRegex("\n".join(commands), r"sdkmanager|org\.gradle\.jvmargs|W47_CI_TEST_FORKS")

    def test_always_retain_release_results_for_dispatched_sha(self):
        report = self.steps[-1]
        self.assertTrue(report["uses"].startswith("actions/upload-artifact@"))
        self.assertEqual("always()", report["if"])
        self.assertEqual("task-verify-release-unit-results-${{ github.sha }}", report["with"]["name"])
        self.assertEqual("app/build/test-results/testReleaseUnitTest/", report["with"]["path"])
        self.assertEqual("3", report["with"]["retention-days"])

    def run_tests_step(self, filters, status=0):
        step = self.steps[-2]
        self.assertEqual({"TESTS": "${{ inputs.tests }}"}, step["env"])
        self.assertNotIn("${{", step["run"])
        # Exercise the dispatched Bash and real retry policy, never Gradle or the SDK.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            retry = root / "scripts/ci/gradle-with-retry.sh"
            retry.parent.mkdir(parents=True)
            retry.symlink_to(ROOT / "scripts/ci/gradle-with-retry.sh")
            wrapper = root / "gradlew"
            wrapper.write_text('#!/usr/bin/env bash\nprintf "%s\\n" "$@" >> args\nexit "$STATUS"\n')
            wrapper.chmod(0o700)
            result = subprocess.run(
                ["bash", "-c", step["run"]], cwd=root, capture_output=True, text=True, timeout=5,
                env=dict(os.environ, TESTS=filters, STATUS=str(status), GRADLE_WRAPPER=str(wrapper)),
            )
            args = root / "args"
            return result.returncode, args.read_text().splitlines() if args.exists() else []

    def test_single_metadata_and_release_unit_invocation_with_optional_filters(self):
        commands = "\n".join(s.get("run", "") for s in self.steps)
        self.assertEqual(1, commands.count("bash scripts/ci/gradle-with-retry.sh"))
        self.assertNotRegex(commands, r"\bgradlew\b|assembleRelease|bundleRelease|packageRelease")
        # Only the preReleaseBuild signing prerequisite is excluded; never package an APK.
        expected = ["verifyResolvedCoreVersion", "verifyPortableAapt2Configuration", ":app:testReleaseUnitTest"]
        flags = ["-x", ":app:verifyReleaseSigning", "--no-daemon", "--console=plain"]
        self.assertEqual((0, expected + flags), self.run_tests_step(""))
        filters = ["--tests", "*FooTest*", "--tests", "*pkg.Bar_2.method*"]
        self.assertEqual((0, expected + filters + flags), self.run_tests_step("FooTest,pkg.Bar_2.method"))
        self.assertEqual((17, expected + flags), self.run_tests_step("", status=17))

    def test_invalid_filters_never_launch_gradle_or_select_all_tests(self):
        for value in (",", "A,", ",B", "A,,B", "*", "A B", "--info", "A;exit 0", "A\nB", "$(true)"):
            with self.subTest(value=value):
                self.assertEqual((2, []), self.run_tests_step(value))
