"""Keep independent Android checks bounded without weakening the required gate."""
import itertools
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[2]
UNIT_JOBS = ("android-debug", "android-qa", "android-optimized", "android-release-unit")
PARALLEL_ANDROID_JOBS = (*UNIT_JOBS, "android-release", "android-qa-apks")


def reviewed_variant_checkout(temp):
    # Recreate the exact reviewed probe tree even in a shallow checkout
    # where the candidate has changed or deleted all debug resources.
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")

    def git(*args):
        subprocess.run(["git", "-c", "user.name=Fixture", "-c", "user.email=ci@example.invalid",
                        *args], cwd=temp, check=True, timeout=5, env=env)

    git("init", "-q", "--template=", "--object-format=sha1")
    debug = Path(temp) / "app/src/debug/res"
    header = '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
    for suffix, show, hide in (
        ("", "Detalles", "Ocultar detalles"),
        ("-ca", "Detalls", "Amaga els detalls"),
        ("-en", "Details", "Hide details"),
        ("-eu", "Xehetasunak", "Ezkutatu xehetasunak"),
        ("-gl", "Detalles", "Agochar os detalles"),
    ):
        folder = debug / f"values{suffix}"
        folder.mkdir(parents=True)
        (folder / "strings.xml").write_text(
            header + f'    <string name="browser_probe_details">{show}</string>\n'
            f'    <string name="browser_probe_hide_details">{hide}</string>\n</resources>\n'
        )
    (debug / "values/ids.xml").write_text(
        header + "".join(f'    <item name="protocol_probe_{name}" type="id" />\n'
                         for name in ("root", "status", "webview")) + "</resources>\n"
    )
    git("add", ".")
    git("commit", "-qm", "reviewed resources")
    return git, env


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
        self.assertEqual({"android-scope", *PARALLEL_ANDROID_JOBS}, set(gate["needs"]))
        self.assertEqual("${{ always() }}", gate["if"])
        self.assertNotIn("continue-on-error", gate)
        self.assertLessEqual(int(gate["timeout-minutes"]), 5)

    def test_aggregate_executes_failure_for_every_non_success_dependency(self):
        gate = self.jobs["android"]
        check, = gate["steps"]
        self.assertNotIn("if", check)
        self.assertNotIn("continue-on-error", check)
        env = check["env"]
        self.assertEqual("${{ needs.android-scope.outputs.scope }}", env["SCOPE"])
        self.assertEqual("${{ needs.android-scope.result }}", env["SCOPE_RESULT"])
        keys = []
        for job in PARALLEL_ANDROID_JOBS:
            key = job.replace("-", "_").upper() + "_RESULT"
            keys.append(key)
            self.assertEqual("${{ needs." + job + ".result }}", env[key])

        def verify(event, scope, status, results, success):
            with self.subTest(event=event, scope=scope, status=status, results=results):
                result = subprocess.run(
                    ["bash", "-c", check["run"]],
                    env=dict(os.environ, GITHUB_EVENT_NAME=event, SCOPE=scope,
                             SCOPE_RESULT=status, **dict(zip(keys, results, strict=True))),
                    capture_output=True, timeout=5,
                )
                self.assertEqual(success, result.returncode == 0, result.stderr)

        states = ("success", "failure", "cancelled", "skipped", "")
        for variants in itertools.product(states, repeat=4):
            verify("push", "full", "success", [*variants, "success", "success"],
                   all(state == "success" for state in variants))
        for event in ("pull_request", "push", "schedule", "workflow_dispatch"):
            for scope, expected in (("full", "success"), ("non-android", "skipped"), ("", "success")):
                valid = scope == "full" or (scope == "non-android" and event == "pull_request")
                for status in states:
                    verify(event, scope, status, [expected] * len(keys), valid and status == "success")
                for index, state in itertools.product(range(len(keys)), states):
                    results = [expected] * len(keys)
                    results[index] = state
                    verify(event, scope, "success", results, valid and state == expected)

    def test_variant_and_release_gates_preserve_all_checks_and_remain_parallel(self):
        for variant in ("Debug", "Qa", "Optimized"):
            commands = self.commands("android-" + variant.lower())
            self.assertIn("verifyResolvedCoreVersion verifyPortableAapt2Configuration", commands)
            self.assertIn(f"source scripts/ci/pr-variant-tests.sh {variant}\n", commands)
            self.assertIn(f'test{variant}UnitTest "${{variant_tests[@]}}" lint{variant}', commands)
            packaging = self.commands("android-qa-apks") if variant == "Qa" else commands
            self.assertIn("assemble" + variant, packaging)
            self.assertIn("scripts/ci/verify-android-artifacts.sh --variant " + variant.lower(), packaging)
            self.assertNotIn("testReleaseUnitTest", commands)
        release = self.commands("android-release")
        for command in (
            "verifyResolvedCoreVersion verifyPortableAapt2Configuration",
            "verifyRuntimeDependencyLocks",
            "tools/collect_runtime_license_evidence.py",
            "scripts/ci/verify-release-fail-closed.sh",
            "tools/verify_legal_bundle.py --apk app/build/outputs/apk/release/app-release.apk",
        ):
            self.assertIn(command, release)
        self.assertLess(release.index("verify-release-fail-closed.sh"), release.index("keytool -genkeypair"))
        self.assertNotIn("testReleaseUnitTest", release)
        for job_id, tasks in (("android-release-unit", "testReleaseUnitTest"),
                              ("android-release", "lintRelease assembleRelease")):
            signup, = [s for s in self.jobs[job_id]["steps"] if "keytool -genkeypair" in s.get("run", "")]
            self.assertNotIn("if", signup)
            lines = signup["run"].splitlines()
            self.assertEqual("set -euo pipefail", lines[0])
            build = lines.index(f"bash scripts/ci/gradle-with-retry.sh {tasks} --no-daemon")
            self.assertTrue(any("keytool -genkeypair" in line for line in lines[:build]))
            self.assertIn("trap 'rm -f \"$JFM_RELEASE_STORE_FILE\"' EXIT", lines[:build])
            self.assertNotIn("--tests", signup["run"])
            self.assertNotIn(" -x ", signup["run"])
        for job_id in PARALLEL_ANDROID_JOBS:
            job = self.jobs[job_id]
            self.assertEqual("android-scope", job["needs"])
            self.assertEqual("${{ needs.android-scope.outputs.scope == 'full' }}", job["if"])
            self.assertNotIn("continue-on-error", str(job))
            self.assertNotIn("environment", job)
            self.assertNotIn("secrets.", str(job))
            self.assertLessEqual(int(job["timeout-minutes"]), 35)
            checkout = job["steps"][0]
            self.assertEqual("${{ env.VERIFY_REF }}", checkout["with"]["ref"])
            self.assertEqual("false", checkout["with"]["persist-credentials"])
            self.assertNotIn("connectedQaAndroidTest", self.commands(job_id))

    def test_only_pr_repetition_is_filtered_and_every_variant_contract_is_selected(self):
        root = ROOT / "app/src"
        self.assertEqual({"test", "testDevelopment"}, {p.name for p in root.glob("test*")})
        # Also cover callers of production types whose defaults depend on
        # BuildConfig, not just assertions that mention the flag themselves.
        sensitive_types = set()
        for source_set in ("main", "debug", "qa", "optimized", "release"):
            for production in (root / source_set).rglob("*"):
                if production.suffix not in (".kt", ".java"):
                    continue
                source = production.read_text()
                if "BuildConfig." in source or "BuiltInSiteProfiles.runtimeRegistry" in source:
                    sensitive_types.add(production.stem)
        self.assertTrue({"WebMessageBridge", "AfirmaJavascriptShim", "SiteProfileRegistry",
                         "BuildVariantSecureTunnelRuntimeFactory"} <= sensitive_types)
        uses_variant_defaults = re.compile(r"\b(?:" + "|".join(map(re.escape, sensitive_types)) + r")\b")
        contracts, development = set(), set()
        for path in root.glob("test*/**/*"):
            if path.suffix not in (".java", ".kt"):
                continue
            source = path.read_text()
            dev = path.is_relative_to(root / "testDevelopment")
            # Build flags can change behavior indirectly, as can merged manifest
            # overlays and resource sets. These checks must run against each one.
            if path.name == "PublicPortalCatalogTestData.kt":
                self.assertNotRegex(source, r"@Test\b")
                continue  # Fixture loader, not a test; alternate resources force a full run.
            if dev or uses_variant_defaults.search(source) or re.search(
                r"\b(BuildConfig|Assume|assumeTrue|assumeFalse|requestedPermissions|FLAG_DEBUGGABLE|"
                r"getActivityInfo|getApplicationInfo|getPackageInfo|getProviderInfo|resolveContentProvider|"
                r"runtimeRegistry|FirstRunCopyTest|AndroidManifest\.xml|\w*Resources?Test|TrustedJuntaWebViewTest|openRawResource|"
                r"R\.raw|assets\.open|AfirmaJavascriptShimAssemblerTest|AfirmaJavascriptShimFragmentTest)\b", source
            ):
                classes = re.findall(r"\bclass\s+(\w+Test)\b", source)
                self.assertTrue(classes, path)
                (development if dev else contracts).update(classes)
        self.assertTrue({"MainActivityHardeningTest", "RuntimeProfilePolicyTest", "ManifestIpcHardeningTest",
                         "CatalogLocationSecurityTest", "VisualResourceContractTest", "StaticBridgeJavascriptCacheTest",
                         "AfirmaJavascriptShimAssemblerTest", "CatalogBrowserHardeningTest",
                         "PublicPortalCatalogParserTest", "AfirmaJavascriptShimTest", "EuskadiAfirmaJavascriptShimTest",
                         "WebMessageBridgeBurgosBatchTest", "FirstRunCopyTest",
                         "SigningModuleRegistryRegressionTest", "SigningCoordinatorTest",
                         "JuntaOriginPolicyTest", "JuntaNavigationPolicyTest"} <= contracts)
        self.assertEqual({"ProtocolObservationRecorderTest", "QaOneShotTunnelCredentialProviderTest"}, development)
        with tempfile.TemporaryDirectory() as temp:
            _, env = reviewed_variant_checkout(temp)
            for event, variant in itertools.product(
                    ("pull_request", "push", "schedule", "workflow_dispatch"), ("Debug", "Qa", "Optimized")):
                proc = subprocess.run(
                    ["bash", "-euc", 'source "$1" "$2"; echo "${variant_tests[@]}"', "_",
                     str(ROOT / "scripts/ci/pr-variant-tests.sh"), variant],
                    cwd=temp, env=dict(env, GITHUB_EVENT_NAME=event), capture_output=True,
                    text=True, timeout=5, check=True,
                )
                args = proc.stdout.split()
                if event == "pull_request":
                    expected = contracts if variant == "Optimized" else contracts | development
                    self.assertEqual(["--tests"] * len(expected), args[::2])
                    self.assertEqual(expected, set(args[1::2]))
                else:
                    self.assertEqual([], args)

    def test_variant_resource_overrides_force_full_unit_suites_even_on_pr(self):
        for overlay in ("debug/res/raw-es", "debug/res/values", "qa/assets", "optimized/res/values-es",
                        "optimized/res/xml", "release/res/raw", "deleted-debug-res"):
            with self.subTest(overlay=overlay), tempfile.TemporaryDirectory() as temp:
                git, env = reviewed_variant_checkout(temp)

                def filter_count():
                    result = subprocess.run(
                        ["bash", "-euc", 'source "$1" Qa; echo "${#variant_tests[@]}"', "_",
                         str(ROOT / "scripts/ci/pr-variant-tests.sh")], cwd=temp, capture_output=True,
                        env=dict(env, GITHUB_EVENT_NAME="pull_request"), text=True, check=True, timeout=5,
                    )
                    return int(result.stdout)

                self.assertGreater(filter_count(), 0)
                if overlay == "deleted-debug-res":
                    git("rm", "-qr", "app/src/debug/res")
                else:
                    directory = Path(temp) / "app/src" / overlay
                    directory.mkdir(parents=True, exist_ok=True)
                    (directory / "strings.xml").write_text('<resources><string name="privacy_copy">X</string></resources>')
                    git("add", ".")
                git("commit", "-qm", "changed resources")
                self.assertEqual(0, filter_count())

    def test_shards_never_write_gradle_cache_and_all_pr_gradle_jobs_are_read_only(self):
        shards = self.jobs["android-instrumented-shards"]
        self.assertEqual("android-qa-apks", shards["needs"])
        self.assertEqual([str(i) for i in range(12)], shards["strategy"]["matrix"]["shard"])
        self.assertEqual("12", shards["strategy"]["max-parallel"])
        self.assertEqual("false", shards["strategy"]["fail-fast"])
        for forbidden in ("setup-gradle", "setup-android", "sdkmanager", "gradlew", "assembleQa", "actions/cache"):
            self.assertNotIn(forbidden, str(shards))
        for job in (*PARALLEL_ANDROID_JOBS, "android-release-r8-smoke"):
            gradle, = [s for s in self.jobs[job]["steps"] if s.get("uses", "").startswith("gradle/actions/setup-gradle@")]
            self.assertNotIn("if", gradle)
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
        for job_id in (*UNIT_JOBS, "android-release"):
            reports = [
                step for step in self.jobs[job_id]["steps"]
                if step.get("if") == "always()" and (
                    "test-results/" if job_id in UNIT_JOBS else "lint-results-release.xml"
                ) in step.get("with", {}).get("path", "")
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
