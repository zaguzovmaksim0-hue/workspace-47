"""Keep independent Android checks bounded without weakening the required gate."""
import itertools
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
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
            "bash scripts/ci/gradle-with-retry.sh testReleaseUnitTest --no-daemon",
            "bash scripts/ci/gradle-with-retry.sh lintRelease assembleRelease --no-daemon",
            "tools/verify_legal_bundle.py --apk app/build/outputs/apk/release/app-release.apk",
        ):
            self.assertIn(command, release)
        release_steps = self.jobs["android-release"]["steps"]
        signer_steps = [
            step["run"] for step in release_steps
            if "keytool -genkeypair" in step.get("run", "")
        ]
        self.assertEqual(1, len(signer_steps))
        signer_lines = signer_steps[0].splitlines()
        test_index = signer_lines.index("bash scripts/ci/gradle-with-retry.sh testReleaseUnitTest --no-daemon")
        self.assertEqual("set -euo pipefail", signer_lines[0])
        self.assertEqual(
            "bash scripts/ci/gradle-with-retry.sh lintRelease assembleRelease --no-daemon",
            signer_lines[test_index + 1],
        )
        self.assertTrue(any("keytool -genkeypair" in line for line in signer_lines[:test_index]))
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

    def test_manual_feature_shards_reuse_one_gradle_cache_writer_without_serializing_tests(self):
        shards = self.jobs["android-instrumented-shards"]
        self.assertNotIn("needs", shards)
        self.assertEqual([str(i) for i in range(12)], shards["strategy"]["matrix"]["shard"])
        self.assertEqual("12", shards["strategy"]["max-parallel"])
        self.assertEqual("false", shards["strategy"]["fail-fast"])
        setup = [step for step in shards["steps"] if step.get("uses", "").startswith("gradle/actions/setup-gradle@")]
        self.assertEqual(1, len(setup))
        self.assertNotIn("if", setup[0])
        self.assertEqual({
            "cache-read-only": "${{ github.event_name == 'pull_request' || "
            "(github.ref != 'refs/heads/main' && matrix.shard != 0) }}",
        }, setup[0]["with"])
        self.assertIn("assembleQa assembleQaAndroidTest", self.commands("android-instrumented-shards"))
        for job in (*PARALLEL_ANDROID_JOBS, "android-release-r8-smoke"):
            gradle = next(s for s in self.jobs[job]["steps"] if s.get("uses", "").startswith("gradle/actions/setup-gradle@"))
            self.assertEqual("${{ github.event_name == 'pull_request' }}", gradle["with"]["cache-read-only"])

    def test_runtime_graphs_share_the_lock_verification_without_losing_variant_evidence(self):
        steps = self.jobs["android-release"]["steps"]
        gate = next(step["run"] for step in steps if "collect_runtime_license_evidence.py" in step.get("run", ""))
        builds = [line for line in gate.splitlines() if "gradle-with-retry.sh" in line]
        self.assertEqual(1, len(builds))
        self.assertIn(":app:verifyRuntimeDependencyLocks", builds[0])
        for variant in ("optimized", "release"):
            self.assertIn(f":app:{variant}RuntimeLicenseGraph", builds[0])
        self.assertIn('for variant in optimized release; do', gate)
        self.assertIn('--configuration "${variant}RuntimeClasspath"', gate)
        self.assertIn('verify_legal_bundle.py --inventory "app/build/reports/runtime-licenses/${variant}/inventory.json"', gate)

    def test_runtime_evidence_rejects_empty_failed_or_mismatched_graphs(self):
        steps = self.jobs["android-release"]["steps"]
        gate = next(step["run"] for step in steps if "collect_runtime_license_evidence.py" in step.get("run", ""))
        # Run the actual preflight with fixtures only. No SDK, credentials, cache, or network.
        self.assertIn('graph="', gate)
        check = gate[gate.index('graph="'):gate.index("python3 tools/collect_runtime_license_evidence.py")]
        for variant, other in (("optimized", "release"), ("release", "optimized")):
            header = f"{variant}RuntimeClasspath - locked runtime"
            for contents, expected in (
                (None, False), ("", False), (header, False),
                (header + "\nNo dependencies", False),
                (header + "\n+--- org.example:a:1 FAILED", False),
                (header + "\n+--- org.example:a:1\n+--- org.example:b:1 FAILED", False),
                (f"{other}RuntimeClasspath\n+--- org.example:a:1", False),
                (header + f"\n{other}RuntimeClasspath\n+--- org.example:a:1", False),
                (header + "\n+--- org.example:a:1", True),
                (header + "\n\\--- org.example:b:1", True),
            ):
                with self.subTest(variant=variant, graph=contents), tempfile.TemporaryDirectory() as root:
                    path = Path(root) / "app/build/reports/runtime-licenses" / f"{variant}-graph.txt"
                    path.parent.mkdir(parents=True)
                    if contents is not None:
                        path.write_text(contents + "\n")
                    result = subprocess.run(
                        ["bash", "-euo", "pipefail", "-c", check],
                        cwd=root, env=dict(os.environ, variant=variant), capture_output=True, timeout=5,
                    )
                    self.assertEqual(expected, result.returncode == 0, result.stderr)

    def test_toolchain_cache_targets_only_user_owned_sdk_packages(self):
        cache_root = "${{ runner.temp }}/firmamobile-android-sdk"
        paths = {
            f"{cache_root}/platforms/android-37.0",
            f"{cache_root}/build-tools/36.0.0",
        }
        for job_id in PARALLEL_ANDROID_JOBS:
            with self.subTest(job=job_id):
                steps = self.jobs[job_id]["steps"]
                caches = [
                    (index, step) for index, step in enumerate(steps)
                    if step.get("uses", "").startswith("actions/cache@")
                    and "android-sdk" in step.get("with", {}).get("key", "")
                ]
                self.assertEqual(1, len(caches))
                index, cache = caches[0]
                self.assertEqual(paths, set(cache["with"]["path"].splitlines()))
                self.assertEqual(
                    "android-sdk-user-owned-${{ runner.os }}-${{ runner.arch }}-37.0-bt-36.0.0-v2",
                    cache["with"]["key"],
                )
                self.assertNotIn("restore-keys", cache["with"])
                self.assertEqual(
                    "bash scripts/ci/prepare-android-sdk.sh", steps[index + 1]["run"]
                )
                self.assertTrue(any(
                    step.get("uses", "").startswith("android-actions/setup-android@")
                    for step in steps[:index]
                ))

    def test_prepare_sdk_installs_only_missing_cached_packages_and_exports_root(self):
        script = ROOT / "scripts/ci/prepare-android-sdk.sh"
        for platform_hit, tools_hit in itertools.product((False, True), repeat=2):
            with self.subTest(platform_hit=platform_hit, tools_hit=tools_hit):
                with tempfile.TemporaryDirectory() as tmp:
                    temp = Path(tmp)
                    root = temp / "firmamobile-android-sdk"
                    platform = root / "platforms/android-37.0"
                    tools = root / "build-tools/36.0.0"
                    if platform_hit:
                        platform.mkdir(parents=True)
                        (platform / "android.jar").touch()
                    if tools_hit:
                        tools.mkdir(parents=True)
                        for name in ("aapt2", "apksigner", "zipalign"):
                            binary = tools / name
                            binary.touch()
                            binary.chmod(0o700)
                    else:
                        # A partial restore must not count as a usable package.
                        tools.mkdir(parents=True)
                        (tools / "aapt2").touch()
                    fake = temp / "sdkmanager"
                    fake.write_text(
                        f"#!{shutil.which('bash')}" + chr(10)
                        + 'printf "%s|" "$@" >> "$SDK_CALLS"' + chr(10)
                        + 'echo >> "$SDK_CALLS"' + chr(10)
                    )
                    fake.chmod(0o700)
                    env = dict(
                        os.environ,
                        PATH=f"{temp}{os.pathsep}{os.environ['PATH']}",
                        RUNNER_TEMP=tmp,
                        ANDROID_HOME=str(temp / "hosted-sdk"),
                        ANDROID_SDK_ROOT=str(temp / "hosted-sdk"),
                        GITHUB_ENV=str(temp / "env"),
                        GITHUB_PATH=str(temp / "path"),
                        SDK_CALLS=str(temp / "calls"),
                    )
                    result = subprocess.run(
                        ["bash", str(script)], env=env, text=True,
                        capture_output=True, timeout=10,
                    )
                    self.assertEqual(0, result.returncode, result.stderr)
                    expected = [f"--sdk_root={root}", "platform-tools"]
                    if not platform_hit:
                        expected.append("platforms;android-37.0")
                    if not tools_hit:
                        expected.append("build-tools;36.0.0")
                    self.assertEqual(
                        [f"--sdk_root={root}|--licenses|", "|".join(expected) + "|"],
                        (temp / "calls").read_text().splitlines(),
                    )
                    self.assertEqual(
                        [f"ANDROID_HOME={root}", f"ANDROID_SDK_ROOT={root}"],
                        (temp / "env").read_text().splitlines(),
                    )
                    self.assertEqual(
                        [str(root / "platform-tools")],
                        (temp / "path").read_text().splitlines(),
                    )
                    self.assertFalse((temp / "hosted-sdk").exists())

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
