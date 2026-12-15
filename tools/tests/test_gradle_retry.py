"""Unit tests for the fail-closed Gradle transient resolution retry wrapper."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/ci/gradle-with-retry.sh"


class GradleWithRetryTest(unittest.TestCase):
    def run_wrapper(self, fake_body, args=("assembleDebug", "--no-daemon"), extra_env=None):
        with tempfile.TemporaryDirectory() as tmp:
            temp = Path(tmp)
            counter = temp / "attempts.txt"
            fake = temp / "fake-gradlew"
            fake.write_text(
                f"#!{shutil.which('bash')}\n"
                "set -euo pipefail\n"
                f'count=0; [[ -f "{counter}" ]] && count=$(cat "{counter}")\n'
                "count=$((count + 1))\n"
                f'printf "%s" "$count" > "{counter}"\n'
                f"{fake_body}\n"
            )
            fake.chmod(0o755)
            env = dict(
                os.environ,
                GRADLE_WRAPPER=str(fake),
                GRADLE_RETRY_BASE_DELAY_SECONDS="0",
                GRADLE_RETRY_MAX_ATTEMPTS="3",
            )
            if extra_env:
                env.update(extra_env)
            result = subprocess.run(
                ["bash", str(SCRIPT), *args],
                env=env,
                text=True,
                capture_output=True,
                timeout=15,
            )
            attempts = int(counter.read_text()) if counter.exists() else 0
            return result, attempts

    def test_retries_transient_gradle_plugin_portal_503_and_succeeds(self):
        body = (
            'if (( count < 3 )); then\n'
            '  echo "Could not GET \'https://plugins.gradle.org/m2/com/android/tools/build/gradle/9.4.1/gradle-9.4.1.pom\'. Received status code 503 from server: Service Unavailable" >&2\n'
            '  exit 1\n'
            'fi\n'
            'echo "BUILD SUCCESSFUL"\n'
        )
        result, attempts = self.run_wrapper(body)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(3, attempts)
        self.assertIn("BUILD SUCCESSFUL", result.stdout)
        self.assertIn("retrying", result.stderr)
        self.assertIn("503", result.stderr)

    def test_retries_stdout_only_503_and_keeps_final_stdout_clean(self):
        body = (
            'if (( count == 1 )); then\n'
            '  echo "* What went wrong:"\n'
            '  echo "Execution failed for task \':app:verifyRuntimeDependencyLocks\'."\n'
            '  echo "> Could not resolve all files for configuration \':app:releaseRuntimeClasspath\'."\n'
            '  echo "  > Could not GET \'https://repo.maven.apache.org/maven2/org/example/a.jar\'. Received status code 503 from server"\n'
            '  exit 1\n'
            'fi\n'
            'echo "CLEAN_GRAPH_OUTPUT"\n'
        )
        result, attempts = self.run_wrapper(body)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(2, attempts)
        self.assertEqual("CLEAN_GRAPH_OUTPUT\n", result.stdout)
        self.assertIn("503", result.stderr)
        self.assertIn("retrying", result.stderr)

    def test_retries_compile_task_classpath_resolution_503_and_recovers(self):
        body = (
            'if (( count == 1 )); then\n'
            '  echo "* What went wrong:" >&2\n'
            '  echo "Execution failed for task \':app:compileQaKotlin\'." >&2\n'
            '  echo "> Could not resolve all files for configuration \':app:qaCompileClasspath\'." >&2\n'
            '  echo "  > Could not GET \'https://repo.maven.apache.org/maven2/org/example/a.jar\'. Received status code 503 from server" >&2\n'
            '  exit 1\n'
            'fi\n'
            'echo "BUILD SUCCESSFUL"\n'
        )
        result, attempts = self.run_wrapper(body)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(2, attempts)
        self.assertIn("BUILD SUCCESSFUL", result.stdout)
        self.assertIn("retrying", result.stderr)

    def test_retries_maven_central_timeout_up_to_max_attempts_and_preserves_exit_code(self):
        body = (
            'echo "* What went wrong:" >&2\n'
            'echo "Execution failed for task \':app:compileDebugKotlin\'." >&2\n'
            'echo "> Could not resolve all files for configuration \':app:debugCompileClasspath\'." >&2\n'
            'echo "  > Could not GET \'https://repo.maven.apache.org/maven2/org/example/a.jar\'." >&2\n'
            'echo "    > Read timed out" >&2\n'
            'exit 23\n'
        )
        result, attempts = self.run_wrapper(body)
        self.assertEqual(23, result.returncode)
        self.assertEqual(3, attempts)
        self.assertIn("Read timed out", result.stderr)

    def test_retries_realistic_gradle_root_project_required_by_503(self):
        for required_by_line in (
            "root project 'FirmaMobile'",
            "root project : > org.example:org.example.gradle.plugin:1",
        ):
            with self.subTest(required_by=required_by_line):
                body = (
                    'if (( count == 1 )); then\n'
                    '  echo "* What went wrong:" >&2\n'
                    '  echo "A problem occurred configuring root project \'FirmaMobile\'." >&2\n'
                    '  echo "> Could not resolve all artifacts for configuration \'classpath\'." >&2\n'
                    '  echo "  > Could not resolve org.example:a:1." >&2\n'
                    '  echo "    Required by:" >&2\n'
                    f'  echo "        {required_by_line}" >&2\n'
                    '  echo "    > Could not GET \'https://plugins.gradle.org/m2/org/example/a/1/a-1.pom\'. Received status code 503 from server: Service Unavailable" >&2\n'
                    '  exit 23\n'
                    'fi\n'
                    'echo "BUILD SUCCESSFUL"\n'
                )
                result, attempts = self.run_wrapper(body)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual(2, attempts)
                self.assertIn("BUILD SUCCESSFUL", result.stdout)
                self.assertIn("retrying", result.stderr)

    def test_retries_realistic_gradle_resource_wrapper_get_and_head_503(self):
        for verb in ("GET", "HEAD"):
            with self.subTest(verb=verb):
                body = (
                    'if (( count == 1 )); then\n'
                    '  echo "* What went wrong:" >&2\n'
                    '  echo "A problem occurred configuring root project \'FirmaMobile\'." >&2\n'
                    '  echo "> Could not resolve all artifacts for configuration \'classpath\'." >&2\n'
                    '  echo "  > Could not resolve org.example:a:1." >&2\n'
                    '  echo "    Required by:" >&2\n'
                    '  echo "        root project \'FirmaMobile\'" >&2\n'
                    '  echo "    > Could not get resource \'https://plugins.gradle.org/m2/org/example/a/1/a-1.pom\'." >&2\n'
                    f'  echo "      > Could not {verb} \'https://plugins.gradle.org/m2/org/example/a/1/a-1.pom\'. Received status code 503 from server: Service Unavailable" >&2\n'
                    '  exit 23\n'
                    'fi\n'
                    'echo "BUILD SUCCESSFUL"\n'
                )
                result, attempts = self.run_wrapper(body)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertEqual(2, attempts)
                self.assertIn("BUILD SUCCESSFUL", result.stdout)
                self.assertIn("retrying", result.stderr)

    # Gradle 9.8.2 reports a single underlying Maven response, then a summary
    # for all other dependencies that could not use that same repository.
    rate_limited_classpath = """* What went wrong:
A problem occurred configuring root project 'JuntaFirmaMobile'.
> Could not resolve all artifacts for configuration 'classpath'.
   > Could not resolve org.jetbrains.kotlin:kotlin-stdlib:2.4.10.
     Required by:
         buildscript of root project 'JuntaFirmaMobile'
      > Repository MavenRepo is disabled due to earlier error below:
         > Could not resolve org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.4.21.
            > Could not get resource 'https://repo.maven.apache.org/maven2/org/example/plugin/1/plugin-1.pom'.
               > Could not GET 'https://repo.maven.apache.org/maven2/org/example/plugin/1/plugin-1.pom'.
                  > Received status code 429 from server: Too Many Requests
> There are 52 more failures with identical causes.

* Try:"""

    def test_rate_limited_gradle_buildscript_uses_existing_backoff_and_cap(self):
        message = self.rate_limited_classpath
        failure = f"cat >&2 <<'LOG'\n{message}\nLOG\nexit 23\n"
        result, attempts = self.run_wrapper(
            f"if (( count == 1 )); then\n{failure}fi\necho CLEAN_GRAPH_OUTPUT"
        )
        self.assertEqual((0, 2), (result.returncode, attempts), result.stderr)
        self.assertEqual("CLEAN_GRAPH_OUTPUT\n", result.stdout)
        self.assertIn("429", result.stderr)
        result, attempts = self.run_wrapper(failure)
        self.assertEqual((23, 3), (result.returncode, attempts))
        self.assertEqual(2, result.stderr.count("retrying"))

    # Gradle 9.8.2, CI 49349497392 shard 10. There is no summary for a single failure.
    rate_limited_manifest = """* What went wrong:
Execution failed for task ':app:mergeQaAndroidTestManifest' (registered by plugin 'com.android.internal.application').
> Could not resolve all files for configuration ':app:qaAndroidTestRuntimeClasspath'.
   > Could not resolve com.google.errorprone:error_prone_annotations:2.30.0.
     Required by:
         project ':app' > androidx.test.espresso:espresso-intents:3.7.0
         project ':app' > androidx.test.espresso:espresso-core:3.7.0
      > Repository MavenRepo is disabled due to earlier error below:
         > Could not resolve com.google.errorprone:error_prone_annotations:2.30.0.
            > Could not get resource 'https://repo.maven.apache.org/maven2/org/example/a.pom'.
               > Could not GET 'https://repo.maven.apache.org/maven2/org/example/a.pom'.
                  > Received status code 429 from server: Too Many Requests
* Try:"""

    def test_manifest_maven_429_retries_only_a_proven_throttle(self):
        msg = self.rate_limited_manifest
        for method in ("GET", "HEAD"):
            failure = f"cat >&2 <<'LOG'\n{msg.replace('GET', method)}\nLOG\nexit 19"
            result, attempts = self.run_wrapper(failure)
            self.assertEqual((19, 3), (result.returncode, attempts), result.stderr)
            self.assertEqual(2, result.stderr.count("retrying"))
        for malformed in (
            msg.replace("429", "503"),
            msg.replace("qaAndroidTestRuntimeClasspath", "runtimeClasspath"),
            msg.replace("mergeQaAndroidTestManifest", "testQaUnitTest"),
            msg.replace("MavenRepo", "OtherRepo"),
            msg.replace("repo.maven.apache.org", "example.invalid"),
            msg.replace("429", "404"),
            msg.replace("* Try:", "> Unknown sibling cause\n* Try:"),
            msg.replace("* Try:", "> There were failing tests.\n* Try:"),
            msg.replace("* Try:", "> There are 52 more failures with identical causes.\n* Try:"),
            msg + "\nDependency verification failed",
            msg + "\nCould not find com.google.errorprone:error_prone_annotations:2.30.0.",
        ):
            with self.subTest(malformed=malformed):
                result, attempts = self.run_wrapper(f"cat >&2 <<'LOG'\n{malformed}\nLOG\nexit 19")
                self.assertEqual((19, 1), (result.returncode, attempts))
                self.assertNotIn("retrying", result.stderr)

    def test_maven_summary_requires_the_transient_leaf_and_no_independent_failure(self):
        msg = self.rate_limited_classpath
        final = "> There are 52 more failures with identical causes."
        refusal = "> Received status code 429 from server: Too Many Requests"
        for malformed in (
            msg.replace(refusal, "> Invalid POM"),
            msg.replace("429", "403"),
            msg.replace("429", "503"),
            msg.replace("MavenRepo", "OtherRepo"),
            msg.replace("repo.maven.apache.org", "example.invalid"),
            msg.replace("buildscript of root", "unknown root"),
            msg.replace("classpath", "runtimeClasspath"),
            msg.replace(final, final + " Unrelated error"),
            msg.replace(final, final + "\n> Invalid plugin descriptor"),
            msg.replace(final, "> Unknown sibling cause\n" + final),
            msg.replace(final, "  " + final),
            msg.replace(final, final + "\n" + final),
            msg.replace(final, final.replace("52", "0")),
            msg + "\n* What went wrong:\nExecution failed for task ':app:testQa'.\n> There were failing tests.",
            msg + "\nDependency verification failed",
            msg + "\nCompilation error",
            msg + "\n> Received status code 404 from server",
        ):
            with self.subTest(malformed=malformed):
                result, attempts = self.run_wrapper(f"cat >&2 <<'LOG'\n{malformed}\nLOG\nexit 23")
                self.assertEqual((23, 1), (result.returncode, attempts))
                self.assertNotIn("retrying", result.stderr)

    def test_does_not_retry_permanent_or_mixed_failures(self):
        cases = {
            "compile_error": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:compileQaKotlin'.\" >&2\n"
                "echo \"e: file:///app/src/Main.kt:1:1 Unresolved reference\" >&2\n"
                "exit 1\n"
            ),
            "unit_test": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:testReleaseUnitTest'.\" >&2\n"
                "echo \"> There were failing tests.\" >&2\n"
                "exit 1\n"
            ),
            "lint": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:lintQa'.\" >&2\n"
                "echo \"> Lint found errors in the project\" >&2\n"
                "exit 1\n"
            ),
            "mixed_lock_and_503": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:verifyRuntimeDependencyLocks'.\" >&2\n"
                "echo \"> Did not resolve 'org.example:foo:1.0' which is part of the dependency lock state\" >&2\n"
                "echo \"> Could not GET 'https://repo.maven.apache.org/maven2/foo' Received status code 503 from server\" >&2\n"
                "exit 1\n"
            ),
            "mixed_verify_assertion_and_503": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':verifyResolvedCoreVersion'.\" >&2\n"
                "echo \"> Resolved core version mismatch: expected 1.19.1\" >&2\n"
                "echo \"> Could not GET 'https://plugins.gradle.org/m2/foo' Received status code 503 from server\" >&2\n"
                "exit 1\n"
            ),
            "mixed_multi_task_resource_and_503": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"1: Task failed with an exception.\" >&2\n"
                "echo \"Execution failed for task ':app:processQaResources'.\" >&2\n"
                "echo \"> Android resource linking failed\" >&2\n"
                "echo \"2: Task failed with an exception.\" >&2\n"
                "echo \"Execution failed for task ':app:mergeQaNativeLibs'.\" >&2\n"
                "echo \"> Could not GET 'https://repo.maven.apache.org/maven2/foo' Received status code 503 from server\" >&2\n"
                "exit 1\n"
            ),
            "mixed_401_and_503_in_same_resolution": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:compileQaKotlin'.\" >&2\n"
                "echo \"> Could not resolve all files for configuration ':app:qaCompileClasspath'.\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/a.pom'. Received status code 401 from server: Unauthorized\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/b.pom'. Received status code 503 from server: Service Unavailable\" >&2\n"
                "exit 1\n"
            ),
            "mixed_412_and_503_in_same_resolution_block": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:compileQaKotlin'.\" >&2\n"
                "echo \"> Could not resolve all files for configuration ':app:qaCompileClasspath'.\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/a.pom'. Received status code 412 from server: Precondition Failed\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/b.pom'. Received status code 503 from server: Service Unavailable\" >&2\n"
                "exit 1\n"
            ),
            "mixed_409_and_503_in_same_resolution_block": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:compileQaKotlin'.\" >&2\n"
                "echo \"> Could not resolve all files for configuration ':app:qaCompileClasspath'.\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/a.pom'. Received status code 409 from server: Conflict\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/b.pom'. Received status code 503 from server: Service Unavailable\" >&2\n"
                "exit 1\n"
            ),
            "mixed_variant_mismatch_and_503_in_same_block": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:compileQaKotlin'.\" >&2\n"
                "echo \"> Could not resolve all files for configuration ':app:qaCompileClasspath'.\" >&2\n"
                "echo \"  > Could not resolve org.example:bad:1.0.\" >&2\n"
                "echo \"    No matching variant of org.example:bad:1.0 was found.\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/b.pom'. Received status code 503 from server: Service Unavailable\" >&2\n"
                "exit 1\n"
            ),
            "headerless_warning_503_and_oom": (
                "echo \"Warning: Could not GET 'https://plugins.gradle.org/m2/a.pom'. Received status code 503 from server\" >&2\n"
                "echo \"java.lang.OutOfMemoryError: Java heap space\" >&2\n"
                "exit 1\n"
            ),
            "headerless_offline_mode_and_503": (
                "echo \"Could not resolve org.example:bad:1.0. No cached version available for offline mode.\" >&2\n"
                "echo \"Could not GET 'https://plugins.gradle.org/m2/a.pom'. Received status code 503 from server\" >&2\n"
                "exit 1\n"
            ),
            "resource_wrapper_with_permanent_http_403": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"A problem occurred configuring root project 'FirmaMobile'.\" >&2\n"
                "echo \"> Could not resolve all artifacts for configuration 'classpath'.\" >&2\n"
                "echo \"  > Could not resolve org.example:a:1.\" >&2\n"
                "echo \"    > Could not get resource 'https://plugins.gradle.org/m2/org/example/a/1/a-1.pom'.\" >&2\n"
                "echo \"      > Could not GET 'https://plugins.gradle.org/m2/org/example/a/1/a-1.pom'. Received status code 403 from server: Forbidden\" >&2\n"
                "exit 1\n"
            ),
            "resource_wrapper_with_unknown_terminal_leaf_and_sibling_503": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"A problem occurred configuring root project 'FirmaMobile'.\" >&2\n"
                "echo \"> Could not resolve all artifacts for configuration 'classpath'.\" >&2\n"
                "echo \"  > Could not get resource 'https://plugins.gradle.org/m2/org/example/a/1/a-1.pom'.\" >&2\n"
                "echo \"    > Invalid pom XML syntax\" >&2\n"
                "echo \"  > Could not GET 'https://plugins.gradle.org/m2/org/example/b/1/b-1.pom'. Received status code 503 from server\" >&2\n"
                "exit 1\n"
            ),
            "empty_second_what_went_wrong_section": (
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:compileQaKotlin'.\" >&2\n"
                "echo \"> Could not resolve all files for configuration ':app:qaCompileClasspath'.\" >&2\n"
                "echo \"  > Could not GET 'https://repo.maven.apache.org/maven2/b.pom'. Received status code 503 from server\" >&2\n"
                "echo \"* What went wrong:\" >&2\n"
                "echo \"* Try:\" >&2\n"
                "exit 1\n"
            ),
            "unrelated_503_outside_what_went_wrong": (
                "echo \"Notice: plugins.gradle.org returned status code 503 earlier\" >&2\n"
                "echo \"* What went wrong:\" >&2\n"
                "echo \"Execution failed for task ':app:assembleDebug'.\" >&2\n"
                "echo \"> Signing config missing\" >&2\n"
                "exit 1\n"
            ),
            "generic_unknown_error": (
                "echo \"FAILURE: Build failed with an exception.\" >&2\n"
                "exit 1\n"
            ),
        }
        for name, body in cases.items():
            with self.subTest(case=name):
                result, attempts = self.run_wrapper(body)
                self.assertEqual(1, result.returncode)
                self.assertEqual(1, attempts)
                self.assertNotIn("retrying", result.stderr)

    def test_does_not_retry_signal_exit_codes(self):
        body = (
            "echo \"Could not GET 'https://plugins.gradle.org/m2/a.pom'. Received status code 503 from server\" >&2\n"
            "exit 143\n"
        )
        result, attempts = self.run_wrapper(body)
        self.assertEqual(143, result.returncode)
        self.assertEqual(1, attempts)
        self.assertNotIn("retrying", result.stderr)

    def test_rejects_empty_args_and_invalid_or_overflowing_env_fail_closed(self):
        result, attempts = self.run_wrapper("exit 0", args=())
        self.assertEqual(64, result.returncode)
        self.assertEqual(0, attempts)

        for env_override in (
            {"GRADLE_RETRY_MAX_ATTEMPTS": "0"},
            {"GRADLE_RETRY_MAX_ATTEMPTS": "11"},
            {"GRADLE_RETRY_MAX_ATTEMPTS": "08"},
            {"GRADLE_RETRY_MAX_ATTEMPTS": "18446744073709551618"},
            {"GRADLE_RETRY_MAX_ATTEMPTS": "9223372036854775809"},
            {"GRADLE_RETRY_MAX_ATTEMPTS": "abc"},
            {"GRADLE_RETRY_BASE_DELAY_SECONDS": "-1"},
            {"GRADLE_RETRY_BASE_DELAY_SECONDS": "08"},
            {"GRADLE_RETRY_BASE_DELAY_SECONDS": "00"},
            {"GRADLE_RETRY_BASE_DELAY_SECONDS": "301"},
            {"GRADLE_RETRY_BASE_DELAY_SECONDS": "18446744073709551616"},
            {"GRADLE_RETRY_BASE_DELAY_SECONDS": "9223372036854775808"},
        ):
            with self.subTest(env=env_override):
                result, attempts = self.run_wrapper("exit 0", extra_env=env_override)
                self.assertEqual(64, result.returncode)
                self.assertEqual(0, attempts)

    def test_workflows_wire_gradle_with_retry_wrapper(self):
        for rel in (".github/workflows/ci.yml", ".github/workflows/security.yml", ".github/workflows/manual-signed-apk.yml"):
            text = (ROOT / rel).read_text()
            self.assertIn("scripts/ci/gradle-with-retry.sh", text)
            self.assertNotIn("./gradlew ", text)


if __name__ == "__main__":
    unittest.main()
