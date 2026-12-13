import unittest
from pathlib import Path
from tools.verify_daily_apk_signature import validate_report

ROOT = Path(__file__).resolve().parents[2]
FINGERPRINT = "ab" * 32


def report(fingerprint=FINGERPRINT, signers=1, v2="true"):
    return (f"Verified using v2 scheme (APK Signature Scheme v2): {v2}\n"
            f"Number of signers: {signers}\n"
            f"Signer #1 certificate SHA-256 digest: {fingerprint}\n")


class DailyApkSigningTest(unittest.TestCase):
    def test_accepts_exact_single_pinned_signer(self):
        validate_report(report(), FINGERPRINT)

    def test_accepts_scheme_label_used_by_phone_apksigner(self):
        text = report().replace("Signer #1 certificate", "V3.0 Signer: certificate")
        validate_report(text, FINGERPRINT)

    def test_rejects_conflicting_scheme_certificate(self):
        extra = "V3.0 Signer: certificate SHA-256 digest: " + "cd" * 32 + "\n"
        with self.assertRaises(ValueError):
            validate_report(report() + extra, FINGERPRINT)

    def test_rejects_other_signer(self):
        with self.assertRaises(ValueError):
            validate_report(report("cd" * 32), FINGERPRINT)

    def test_rejects_multiple_signers(self):
        with self.assertRaises(ValueError):
            validate_report(report(signers=2), FINGERPRINT)

    def test_rejects_conflicting_signer_counts(self):
        with self.assertRaises(ValueError):
            validate_report(report() + "Number of signers: 2\n", FINGERPRINT)

    def test_rejects_missing_or_disabled_v2(self):
        for text in ("", report(v2="false"), report().replace("Number of signers: 1\n", "")):
            with self.subTest(text=text), self.assertRaises(ValueError):
                validate_report(text, FINGERPRINT)

    def test_rejects_malformed_expected_fingerprint(self):
        for fingerprint in ("", "ab", FINGERPRINT + "\nextra", "gg" * 32):
            with self.subTest(fingerprint=fingerprint), self.assertRaises(ValueError):
                validate_report(report(), fingerprint)

    def test_rejects_duplicate_or_extra_certificate_lines(self):
        for extra in (f"Signer #1 certificate SHA-256 digest: {FINGERPRINT}\n",
                      f"Signer #2 certificate SHA-256 digest: {FINGERPRINT}\n"):
            with self.assertRaises(ValueError):
                validate_report(report() + extra, FINGERPRINT)

    def test_workflow_exposes_secrets_only_to_signing_step(self):
        workflow = (ROOT / ".github/workflows/daily-apk.yml").read_text()
        self.assertIn("environment: daily-signing", workflow)
        self.assertIn("workflow_dispatch:", workflow)
        self.assertNotIn("pull_request", workflow)
        self.assertIn("github.ref == 'refs/heads/main'", workflow)
        self.assertIn("persist-credentials: false", workflow)
        self.assertIn("ref: ${{ github.sha }}", workflow)
        self.assertNotIn("secrets.JFM_DAILY", workflow.split("- name: Sign with persistent daily key")[0])
        self.assertIn("if: always()", workflow)
        self.assertNotIn("path: ${{ runner.temp }}", workflow)

    def test_daily_retries_resolving_external_inputs_not_tests_or_signing(self):
        workflow = (ROOT / ".github/workflows/daily-apk.yml").read_text()
        resolver = "bash scripts/ci/gradle-with-retry.sh :app:prepareDailyUnitTestDependencies --no-daemon"
        full_build = ("./gradlew verifyResolvedCoreVersion verifyPortableAapt2Configuration "
                      ":app:verifyRuntimeDependencyLocks assembleOptimized testOptimizedUnitTest "
                      "lintOptimized --no-daemon")
        self.assertEqual([f"        run: {resolver}"], [
            line for line in workflow.splitlines() if "gradle-with-retry" in line
        ])
        self.assertEqual([f"        run: {full_build}"], [
            line for line in workflow.splitlines() if "./gradlew" in line
        ])
        self.assertIn("cache-disabled: true", workflow)
        self.assertNotIn("GRADLE_RETRY_", workflow)
        self.assertNotIn("GRADLE_WRAPPER", workflow)
        self.assertNotIn("continue-on-error:", workflow)
        self.assertLess(workflow.index("tools/verify_daily_ci.py"), workflow.index(resolver))
        self.assertLess(workflow.index(resolver), workflow.index(full_build))
        self.assertLess(workflow.index(full_build), workflow.index("- name: Sign with persistent daily key"))
        source = (ROOT / "app/build.gradle.kts").read_text()
        task = source.split('tasks.register("prepareDailyUnitTestDependencies") {', 1)[1].split("\n}", 1)[0]
        self.assertIn('configurations.getByName("optimizedUnitTestRuntimeClasspath")', task)
        self.assertIn("componentFilter { it is ModuleComponentIdentifier }", task)
        self.assertIn("check(artifacts.files.files.isNotEmpty())", task)
        self.assertNotIn("dependsOn", task)
        self.assertNotIn("finalizedBy", task)
        self.assertNotIn("lenient", task.lower())

    def test_daily_dependency_429_retries_only_the_non_secret_task(self):
        from tools.tests.test_gradle_retry import GradleWithRetryTest

        args = (":app:prepareDailyUnitTestDependencies", "--no-daemon")
        artifact = "nativeruntime-dist-compat-1.0.19.jar"
        url = f"https://repo.maven.apache.org/maven2/org/robolectric/nativeruntime-dist-compat/1.0.19/{artifact}"
        failure = (
            "* What went wrong:\n"
            "Execution failed for task ':app:prepareDailyUnitTestDependencies'.\n"
            "> Could not resolve all files for configuration ':app:optimizedUnitTestRuntimeClasspath'.\n"
            f"   > Could not download {artifact} (org.robolectric:nativeruntime-dist-compat:1.0.19)\n"
            f"      > Could not get resource '{url}'.\n"
            f"         > Could not GET '{url}'.\n"
            "            > Received status code 429 from server: Too Many Requests\n"
            "* Try:\n"
        )
        for veto in ("", "Dependency verification failed", "There were failing tests", "Signing config"):
            with self.subTest(veto=veto):
                fake = ('if (( count == 1 )); then\n'
                        "cat >&2 <<'LOG'\n" + failure + veto + "\nLOG\nexit 1\nfi\n")
                result, attempts = GradleWithRetryTest().run_wrapper(fake, args=args)
                self.assertEqual(1 if veto else 2, attempts)
                self.assertEqual(1 if veto else 0, result.returncode)

    def test_no_secret_or_debug_fallback_in_signing_script(self):
        script = (ROOT / "scripts/ci/sign-daily-apk.sh").read_text()
        self.assertIn("set -euo pipefail", script)
        self.assertIn("env:JFM_DAILY_STORE_PASSWORD", script)
        self.assertIn("env:JFM_DAILY_KEY_PASSWORD", script)
        self.assertIn("verify_daily_apk_signature.py", script)
        self.assertNotIn("keytool -genkey", script)
        self.assertNotIn("|| true", script)

    def test_manual_and_daily_workflows_enforce_full_gate_and_signed_release_verification(self):
        daily = (ROOT / ".github/workflows/daily-apk.yml").read_text()
        self.assertIn(
            "bash scripts/ci/verify-android-artifacts.sh --signed-release dist/daily/firmamobile-daily.apk",
            daily,
        )
        manual = (ROOT / ".github/workflows/manual-signed-apk.yml").read_text()
        self.assertIn("python3 tools/verify_daily_ci.py", manual)
        self.assertIn("bash scripts/ci/gradle-with-retry.sh :app:prepareDailyUnitTestDependencies --no-daemon", manual)
        self.assertIn("testOptimizedUnitTest", manual)
        self.assertIn("lintOptimized", manual)
        self.assertIn(
            'bash scripts/ci/verify-android-artifacts.sh --signed-release "dist/manual/${apk_name}"',
            manual,
        )
        self.assertLess(
            manual.index("tools/verify_daily_ci.py"),
            manual.index("- name: Sign with persistent signing key"),
        )
        self.assertLess(
            manual.index("testOptimizedUnitTest"),
            manual.index("- name: Sign with persistent signing key"),
        )


if __name__ == "__main__":
    unittest.main()
