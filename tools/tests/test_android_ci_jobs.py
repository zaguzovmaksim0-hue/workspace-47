"""Keep independent Android checks bounded without weakening the required gate."""
import itertools
import os
from pathlib import Path
import subprocess
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[2]
PARALLEL_ANDROID_JOBS = ("android-debug", "android-qa", "android-optimized", "android-release")


class AndroidCiJobsTest(unittest.TestCase):
    def setUp(self):
        self.workflow = yaml.load(
            (ROOT / ".github/workflows/ci.yml").read_text(), Loader=yaml.BaseLoader
        )
        self.jobs = self.workflow["jobs"]

    def commands(self, job_id):
        return "\n".join(step.get("run", "") for step in self.jobs[job_id]["steps"])

    def test_required_check_preserves_its_name_and_requires_all_parallel_android_jobs(self):
        gate = self.jobs["android"]
        self.assertEqual("Android unit, lint, APK", gate["name"])
        self.assertEqual(set(PARALLEL_ANDROID_JOBS), set(gate["needs"]))
        self.assertEqual("${{ always() }}", gate["if"])
        self.assertNotIn("continue-on-error", gate)
        self.assertLessEqual(int(gate["timeout-minutes"]), 5)

    def test_aggregate_executes_failure_for_every_non_success_dependency(self):
        gate = self.jobs["android"]
        checks = [step for step in gate["steps"] if "ANDROID_RELEASE_RESULT" in step.get("env", {})]
        self.assertEqual(1, len(checks))
        check = checks[0]
        self.assertEqual("${{ needs.android-debug.result }}", check["env"]["ANDROID_DEBUG_RESULT"])
        self.assertEqual("${{ needs.android-qa.result }}", check["env"]["ANDROID_QA_RESULT"])
        self.assertEqual("${{ needs.android-optimized.result }}", check["env"]["ANDROID_OPTIMIZED_RESULT"])
        self.assertEqual("${{ needs.android-release.result }}", check["env"]["ANDROID_RELEASE_RESULT"])
        for debug, qa, optimized, release in itertools.product(
            ("success", "failure", "cancelled", "skipped", ""), repeat=4
        ):
            with self.subTest(debug=debug, qa=qa, optimized=optimized, release=release):
                result = subprocess.run(
                    ["bash", "-c", check["run"]],
                    env=dict(
                        os.environ,
                        ANDROID_DEBUG_RESULT=debug,
                        ANDROID_QA_RESULT=qa,
                        ANDROID_OPTIMIZED_RESULT=optimized,
                        ANDROID_RELEASE_RESULT=release,
                    ),
                    text=True, capture_output=True, timeout=5,
                )
                expected_ok = debug == qa == optimized == release == "success"
                self.assertEqual(expected_ok, result.returncode == 0)

    def test_variant_and_release_gates_preserve_all_checks_and_remain_parallel(self):
        debug = self.commands("android-debug")
        qa = self.commands("android-qa")
        optimized = self.commands("android-optimized")
        release = self.commands("android-release")
        for command in (
            "verifyResolvedCoreVersion verifyPortableAapt2Configuration",
            "testDebugUnitTest lintDebug assembleDebug",
            "scripts/ci/verify-android-artifacts.sh --variant debug",
        ):
            self.assertIn(command, debug)
        for command in (
            "verifyResolvedCoreVersion verifyPortableAapt2Configuration",
            "testQaUnitTest lintQa assembleQa assembleQaAndroidTest",
            "scripts/ci/verify-android-artifacts.sh --variant qa",
        ):
            self.assertIn(command, qa)
        for command in (
            "verifyResolvedCoreVersion verifyPortableAapt2Configuration",
            "testOptimizedUnitTest lintOptimized assembleOptimized",
            "scripts/ci/verify-android-artifacts.sh --variant optimized",
        ):
            self.assertIn(command, optimized)
        for command in (
            "verifyResolvedCoreVersion verifyPortableAapt2Configuration",
            "verifyRuntimeDependencyLocks",
            "tools/collect_runtime_license_evidence.py",
            "scripts/ci/verify-release-fail-closed.sh",
            "testReleaseUnitTest lintRelease assembleRelease",
            "tools/verify_legal_bundle.py --apk app/build/outputs/apk/release/app-release.apk",
        ):
            self.assertIn(command, release)
        for variant_cmds in (debug, qa, optimized):
            self.assertNotIn("testReleaseUnitTest", variant_cmds)
        for job_id in PARALLEL_ANDROID_JOBS:
            job = self.jobs[job_id]
            self.assertNotIn("needs", job)
            self.assertNotIn("if", job)
            self.assertNotIn("continue-on-error", job)
            self.assertNotIn("environment", job)
            self.assertNotIn("secrets.", str(job))
            self.assertLessEqual(int(job["timeout-minutes"]), 35)
            checkout = job["steps"][0]
            self.assertEqual("${{ env.VERIFY_REF }}", checkout["with"]["ref"])
            self.assertEqual("false", checkout["with"]["persist-credentials"])
            self.assertNotIn("connectedQaAndroidTest", self.commands(job_id))

    def test_split_jobs_retain_disjoint_failure_reports_and_cleanup_ci_signer(self):
        report_names = []
        for job_id in PARALLEL_ANDROID_JOBS:
            reports = [
                step for step in self.jobs[job_id]["steps"]
                if step.get("if") == "always()" and "test-results/" in step.get("with", {}).get("path", "")
            ]
            self.assertEqual(1, len(reports), f"expected 1 test report upload in {job_id}")
            report_names.append(reports[0]["with"]["name"])
        self.assertEqual(len(report_names), len(set(report_names)))
        release = self.commands("android-release")
        self.assertIn("trap 'rm -f \"$JFM_RELEASE_STORE_FILE\"' EXIT", release)

    def test_verify_android_artifacts_rejects_unknown_variant_fail_closed(self):
        script = str(ROOT / "scripts/ci/verify-android-artifacts.sh")
        for bad_args in (["--variant", "release"], ["--variant", "bogus"], ["--variant"], ["--unknown"]):
            with self.subTest(bad_args=bad_args):
                result = subprocess.run(
                    ["bash", script, *bad_args],
                    text=True, capture_output=True, timeout=5,
                )
                self.assertNotEqual(0, result.returncode)


if __name__ == "__main__":
    unittest.main()
