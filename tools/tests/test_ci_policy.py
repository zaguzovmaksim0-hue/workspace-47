from __future__ import annotations

import hashlib
import re
import tomllib
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CI = ROOT / ".github/workflows/ci.yml"
SECURITY = ROOT / ".github/workflows/security.yml"
DEPENDABOT = ROOT / ".github/dependabot.yml"
GITLEAKS = ROOT / ".gitleaks.toml"
GITLEAKS_IGNORE = ROOT / ".gitleaksignore"
VERIFY_APKS = ROOT / "scripts/ci/verify-android-artifacts.sh"
VERIFY_RELEASE = ROOT / "scripts/ci/verify-release-fail-closed.sh"
UPDATE_ANDROID_RUNTIME_LOCK = ROOT / "scripts/ci/update-android-runtime-lock.sh"
VERIFICATION_METADATA = ROOT / "gradle/verification-metadata.xml"
GRADLE_WRAPPER_PROPERTIES = ROOT / "gradle/wrapper/gradle-wrapper.properties"
GRADLE_WRAPPER_JAR = ROOT / "gradle/wrapper/gradle-wrapper.jar"
GO_MOD = ROOT / "ws024-relay/go.mod"
APP_BUILD = ROOT / "app" / "build.gradle.kts"
APP_RUNTIME_LOCK = ROOT / "app" / "gradle.lockfile"
BACKUP_RULES = ROOT / "app" / "src" / "main" / "res" / "xml" / "backup_rules.xml"
DATA_EXTRACTION_RULES = ROOT / "app" / "src" / "main" / "res" / "xml" / "data_extraction_rules.xml"
BACKUP_DOMAINS = {
    "root",
    "file",
    "database",
    "sharedpref",
    "external",
    "device_root",
    "device_file",
    "device_database",
    "device_sharedpref",
}
APP_RUNTIME_CONFIGURATIONS = {
    "debugRuntimeClasspath",
    "qaRuntimeClasspath",
    "releaseRuntimeClasspath",
    "optimizedRuntimeClasspath",
}
EXPECTED_GITLEAKS_IGNORES = {
    "eaf260815e2acfd285ea09090a7e164614b06f57:docs/compatibility/all-spanish-public-portals-inventory.md:generic-api-key:4306",
    "68b8bf9b778f7d8246aa963bb2318391aa927cda:app/src/test/java/dev/junta/firmamobile/control/E2eControlIntentParserTest.kt:generic-api-key:26",
    "f15a1d272cb088da8d900c238f7c745a9633b667:app/src/test/java/dev/junta/firmamobile/browser/ClientAuthNavigationAuthorizerTest.kt:generic-api-key:1283",
    "2c4b1b77d61c6d348db0a6114bf21c5dbb419d20:app/src/test/java/dev/junta/firmamobile/browser/ClientAuthNavigationAuthorizerTest.kt:generic-api-key:1057",
    "36ae2899b4039eb5da9d40c158ff2ebcd4a944a7:docs/compatibility/all-spanish-public-portals-inventory.md:generic-api-key:2999",
    "954eb98394d1d0682f9b7d61de52afd9847f3d3f:docs/compatibility/all-spanish-public-portals-inventory.md:generic-api-key:3932",
    "c52a1613e99d7ac0fe5f0b7cb80f4e26c8124bb4:app/src/test/java/dev/junta/firmamobile/browser/CaibBatchSigningAdapterTest.kt:generic-api-key:64",
    "c52a1613e99d7ac0fe5f0b7cb80f4e26c8124bb4:app/src/test/java/dev/junta/firmamobile/browser/CaibBatchSigningAdapterTest.kt:generic-api-key:65",
    "c52a1613e99d7ac0fe5f0b7cb80f4e26c8124bb4:app/src/test/java/dev/junta/firmamobile/network/CaibBatchUrlPolicyTest.kt:generic-api-key:30",
    "c52a1613e99d7ac0fe5f0b7cb80f4e26c8124bb4:app/src/test/java/dev/junta/firmamobile/network/CaibBatchUrlPolicyTest.kt:generic-api-key:31",
    "c52a1613e99d7ac0fe5f0b7cb80f4e26c8124bb4:app/src/test/java/dev/junta/firmamobile/signing/CaibBatchProtocolAdapterTest.kt:generic-api-key:139",
    "c52a1613e99d7ac0fe5f0b7cb80f4e26c8124bb4:app/src/test/java/dev/junta/firmamobile/signing/CaibBatchProtocolAdapterTest.kt:generic-api-key:140",
    "f3c8755356639b1e7842b9d20271186182dd754c:docs/compatibility/all-spanish-public-portals-inventory.md:generic-api-key:1307",
    "eaf260815e2acfd285ea09090a7e164614b06f57:docs/compatibility/all-spanish-public-portals-inventory.md:generic-api-key:4306",
}

PINNED_ACTION = re.compile(r"^\s*-?\s*uses:\s*([\w.-]+/[\w./-]+)@([0-9a-f]{40})\s*(?:#.*)?$", re.M)
ANY_ACTION = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)", re.M)


class CiPolicyTest(unittest.TestCase):
    def read(self, path: Path) -> str:
        self.assertTrue(path.is_file(), f"required CI file is missing: {path.relative_to(ROOT)}")
        return path.read_text(encoding="utf-8")

    def test_required_ci_files_exist(self) -> None:
        for path in (
            CI,
            SECURITY,
            DEPENDABOT,
            GITLEAKS,
            GITLEAKS_IGNORE,
            VERIFY_APKS,
            VERIFY_RELEASE,
            UPDATE_ANDROID_RUNTIME_LOCK,
            VERIFICATION_METADATA,
            GRADLE_WRAPPER_PROPERTIES,
            GRADLE_WRAPPER_JAR,
            GO_MOD,
            APP_BUILD,
            APP_RUNTIME_LOCK,
        ):
            self.assertTrue(path.is_file(), f"missing {path.relative_to(ROOT)}")

    def test_backup_rules_exclude_every_supported_app_domain(self) -> None:
        legacy = ET.parse(BACKUP_RULES).getroot()
        self.assertEqual("full-backup-content", legacy.tag)
        self.assertFalse(legacy.findall("include"))
        legacy_excludes = legacy.findall("exclude")
        self.assertEqual(BACKUP_DOMAINS, {item.attrib.get("domain") for item in legacy_excludes})
        self.assertEqual(len(BACKUP_DOMAINS), len(legacy_excludes))
        self.assertTrue(all(item.attrib.get("path") == "." for item in legacy_excludes))

        modern = ET.parse(DATA_EXTRACTION_RULES).getroot()
        self.assertEqual("data-extraction-rules", modern.tag)
        self.assertEqual(["cloud-backup", "device-transfer"], [child.tag for child in modern])
        for section_name in ("cloud-backup", "device-transfer"):
            section = modern.find(section_name)
            self.assertIsNotNone(section)
            assert section is not None
            self.assertFalse(section.findall("include"))
            excludes = section.findall("exclude")
            self.assertEqual(BACKUP_DOMAINS, {item.attrib.get("domain") for item in excludes})
            self.assertEqual(len(BACKUP_DOMAINS), len(excludes))
            self.assertTrue(all(item.attrib.get("path") == "." for item in excludes))

    def test_workflows_are_read_only_and_sha_pinned(self) -> None:
        allowed = {
            "actions/checkout",
            "actions/cache",
            "actions/setup-java",
            "actions/setup-go",
            "actions/setup-python",
            "android-actions/setup-android",
            "gradle/actions/setup-gradle",
            "ReactiveCircus/android-emulator-runner",
            "actions/upload-artifact",
            "actions/download-artifact",
        }
        for path in (CI, SECURITY):
            source = self.read(path)
            self.assertIn("permissions:\n  contents: read", source)
            self.assertNotIn("pull_request_target:", source)
            self.assertNotRegex(source, r"permissions:\s*write-all")
            all_uses = ANY_ACTION.findall(source)
            pinned = PINNED_ACTION.findall(source)
            self.assertEqual(len(all_uses), len(pinned), f"unpinned action in {path.name}")
            self.assertTrue(all_uses, f"no actions in {path.name}")
            self.assertTrue({name for name, _ in pinned}.issubset(allowed))
            self.assertIn("persist-credentials: false", source)

    def test_workflows_gate_main_push_and_pull_requests_without_duplicate_branch_pushes(self) -> None:
        for path in (CI, SECURITY):
            source = self.read(path)
            self.assertNotRegex(source, r"(?m)^\s*paths(?:-ignore)?:")
            push_start = source.index("  push:\n")
            pr_start = source.index("  pull_request:\n", push_start)
            push_block = source[push_start:pr_start]
            self.assertIn("      - main\n", push_block)
            for branch in ("feature/**", "fix/**", "security/**", "agent/**", "oss/**"):
                self.assertNotIn(f"      - {branch}\n", push_block)
            pr_end = source.find("  schedule:\n", pr_start)
            if pr_end < 0:
                pr_end = source.find("  workflow_dispatch:\n", pr_start)
            pull_request_block = source[pr_start:pr_end if pr_end >= 0 else len(source)]
            self.assertIn("      - main\n", pull_request_block)

    def test_pull_request_jobs_checkout_the_exact_head_sha(self) -> None:
        expression = "${{ github.event_name == 'pull_request' && github.event.pull_request.head.sha || github.sha }}"
        for path in (CI, SECURITY):
            source = self.read(path)
            self.assertIn(f"VERIFY_REF: {expression}", source)
            checkout_count = source.count("uses: actions/checkout@")
            self.assertGreater(checkout_count, 0)
            self.assertEqual(checkout_count, source.count("ref: ${{ env.VERIFY_REF }}"))
        ci_source = self.read(CI)
        self.assertIn("android-instrumentation-failure-${{ env.VERIFY_REF }}", ci_source)
        self.assertNotIn("android-instrumentation-failure-${{ github.sha }}", ci_source)

    def test_ci_runs_android_python_go_and_release_fail_closed_gates(self) -> None:
        source = self.read(CI)
        for required in (
            "testDebugUnitTest",
            "testQaUnitTest",
            "testOptimizedUnitTest",
            "lintDebug",
            "lintQa",
            "lintOptimized",
            "assembleDebug",
            "assembleQa assembleQaAndroidTest",
            "assembleOptimized",
            "python -m unittest discover -s tools/tests",
            "go test ./... -race -count=1",
            "go vet ./...",
            "govulncheck ./...",
            "scripts/ci/verify-android-artifacts.sh",
            "scripts/ci/verify-release-fail-closed.sh",
            "script: bash scripts/run-android-instrumentation-ci.sh",
            "Android emulator instrumentation",
            "python -m pip install --disable-pip-version-check --requirement tools/requirements.txt",
        ):
            self.assertIn(required, source)
        harness = self.read(ROOT / "scripts/run-android-instrumentation-ci.sh")
        # The emulator-only harness runs every synthetic Android test while
        # excluding exactly the manual-only credential-gated
        # RealE2eInstrumentedTest. That credential-only E2E remains protected
        # by scripts/ci/run-real-e2e.sh and is not run by ordinary CI.
        command = harness[harness.index("shard_args=()"):]
        self.assertEqual(1, harness.count("adb -e shell am instrument"))
        self.assertEqual(1, harness.count("-e notClass"))
        self.assertNotIn("gradlew", harness)
        self.assertIn('shard_args=(-e numShards 12 -e shardIndex "$W47_INSTRUMENTATION_SHARD")', command)
        self.assertEqual(
            'adb -e shell am instrument -w -r '
            '-e notClass dev.junta.firmamobile.RealE2eInstrumentedTest "${shard_args[@]}" '
            'dev.junta.firmamobile.test/androidx.test.runner.AndroidJUnitRunner',
            " ".join(command[command.index("adb -e shell am instrument"):].replace(chr(92) + "\n", "").split()),
        )
        self.assertNotRegex(command, r"-e (?:class|notPackage|annotation|size|package) |\|\| true|@Ignore")
        self.assertIn('adb -e install -t "$apk_dir/app-qa.apk"', harness)
        self.assertIn('adb -e install -t "$apk_dir/app-qa-androidTest.apk"', harness)
        self.assertIn('[[ "${GITHUB_ACTIONS:-}" == "true" && "${CI:-}" == "true" ]]', harness)
        self.assertIn('getprop ro.kernel.qemu', harness)
        self.assertIn('exit "$status"', harness)
        self.assertIn("scripts/tests/android-instrumentation-harness.test.mjs", source)
        self.assertIn("android-emulator-state-${{ env.VERIFY_REF }}", source)
        self.assertIn("timeout-minutes:", source)
        self.assertIn('GO_VERSION: "1.26.10"', source)
        self.assertIn("android-actions/setup-android@be39fa834029ff78f1a44aa3bb0819b8fc2bd8fd", source)
        self.assertIn("ReactiveCircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d", source)
        self.assertIn("actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9", source)
        self.assertIn("if: failure()", source)
        self.assertIn("app/build/reports/androidTests/connected/qa/", source)
        self.assertIn("app/build/outputs/androidTest-results/connected/qa/", source)
        self.assertIn("retention-days: 1", source)
        self.assertIn("api-level: 36", source)
        self.assertIn("target: google_apis", source)
        self.assertIn("arch: x86_64", source)
        self.assertIn("sudo udevadm trigger --name-match=kvm", source)
        self.assertIn("concurrency:", source)
        self.assertNotIn("cache-dependency-path: ws024-relay/go.sum", source)
        self.assertIn("cache: false", source)
        self.assertIn("set +o pipefail", source)
        self.assertIn("set -o pipefail", source)

    def test_keep_dependency_caches_between_main_pushes_but_still_prune_periodically(self) -> None:
        import yaml

        workflow = yaml.load(self.read(CI), Loader=yaml.BaseLoader)
        self.assertEqual(["main"], workflow["on"]["push"]["branches"])
        self.assertTrue(workflow["on"]["schedule"][0]["cron"])
        target = {"android-debug", "android-qa", "android-optimized"}
        configured = set()
        for name, job in workflow["jobs"].items():
            for step in job.get("steps", []):
                if not step.get("uses", "").startswith("gradle/actions/setup-gradle@"):
                    continue
                options = step["with"]
                if name not in target:
                    self.assertNotIn("cache-cleanup", options, name)
                    continue
                self.assertNotIn(name, configured)
                configured.add(name)
                self.assertEqual("${{ github.event_name == 'pull_request' }}", options["cache-read-only"])
                self.assertEqual(
                    "${{ github.event_name == 'push' && github.ref == 'refs/heads/main' && 'never' || 'on-success' }}",
                    options.get("cache-cleanup"), name,
                )
        self.assertEqual(target, configured)

    def test_ci_does_not_restore_cache_into_hosted_android_sdk(self) -> None:
        source = self.read(CI)
        self.assertNotIn("/usr/local/lib/android/sdk/", source)
        self.assertNotIn("android-sdk-37.0-bt-36.0.0-v1", source)
        self.assertEqual(6, source.count("run: bash scripts/ci/prepare-android-sdk.sh"))
        helper = self.read(ROOT / "scripts/ci/prepare-android-sdk.sh")
        self.assertIn('sdk_root="${RUNNER_TEMP:?}/firmamobile-android-sdk"', helper)
        self.assertIn('sdkmanager --sdk_root="$sdk_root" --licenses', helper)
        self.assertNotIn("sudo", helper)

    def test_candidate_apk_has_exact_head_provenance(self) -> None:
        source = self.read(CI)
        self.assertLess(source.index("Verify Android artifacts"), source.index("Retain verified QA candidate"))
        self.assertLess(source.index("Verify release signing fails closed"), source.index("Retain verified QA candidate"))
        self.assertIn("firmamobile-qa-${{ env.VERIFY_REF }}", source)
        self.assertIn('"$VERIFY_REF" > app/build/outputs/apk/qa/SOURCE_COMMIT.txt', source)
        self.assertIn("sha256sum app-qa.apk > SHA256SUMS", source)
        self.assertIn("Retain Android unit and lint reports", source)

    def test_security_workflow_scans_history_and_dependencies_with_pinned_tools(self) -> None:
        source = self.read(SECURITY)
        self.assertIn("fetch-depth: 0", source)
        self.assertIn("gitleaks_8.30.1_linux_x64.tar.gz", source)
        self.assertIn("551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb", source)
        self.assertIn("gitleaks git --redact --no-banner", source)
        self.assertIn("https://github.com/google/osv-scanner/releases/download/v2.3.8/osv-scanner_linux_amd64", source)
        self.assertIn("curl --proto '=https' --proto-redir '=https' --tlsv1.2", source)
        digest = "bc98e15319ed0d515e3f9235287ba53cdc5535d576d24fd573978ecfe9ab92dc  osv-scanner' | sha256sum --check --strict"
        self.assertLess(source.index(digest), source.index("chmod 700 osv-scanner"))
        self.assertLess(source.index("chmod 700 osv-scanner"), source.index('"$RUNNER_TEMP"/osv-scanner scan source'))
        self.assertNotIn("actions/setup-go@", source)
        self.assertNotIn("go install", source)
        self.assertIn('GO_VERSION: "1.26.10"', self.read(CI))
        self.assertIn("android-actions/setup-android@be39fa834029ff78f1a44aa3bb0819b8fc2bd8fd", source)
        gradle_verify = "bash scripts/ci/gradle-with-retry.sh :app:verifyRuntimeDependencyLocks --no-daemon"
        osv_install = "Install pinned OSV-Scanner"
        self.assertIn(gradle_verify, source)
        self.assertLess(source.index(gradle_verify), source.index(osv_install))
        for lockfile in (
            "--lockfile app/gradle.lockfile",
            "--lockfile tools/requirements.txt",
            "--lockfile ws024-relay/go.mod",
        ):
            self.assertIn(lockfile, source)
        self.assertNotIn("osv-scanner scan source -r .", source)
        self.assertIn("schedule:", source)

    def test_android_runtime_dependency_lock_is_strict_and_scoped(self) -> None:
        source = self.read(APP_BUILD)
        self.assertIn("LockMode.STRICT", source)
        self.assertIn("verifyRuntimeDependencyLocks", source)
        self.assertNotIn("lockAllConfigurations()", source)
        match = re.search(
            r"val\s+runtimeDependencyLockConfigurations\s*=\s*setOf\((.*?)\)",
            source,
            re.S,
        )
        self.assertIsNotNone(match, "runtime dependency lock set is missing")
        configured = set(re.findall(r'"([A-Za-z0-9]+)"', match.group(1)))
        self.assertEqual(APP_RUNTIME_CONFIGURATIONS, configured)
        self.assertIn("configuration.incoming.artifactView { }.files.files.size", source)
        self.assertNotIn("resolutionResult.allComponents.size", source)

    def test_android_runtime_lock_updater_is_fail_closed(self) -> None:
        source = self.read(UPDATE_ANDROID_RUNTIME_LOCK)
        self.assertTrue(source.startswith("#!/usr/bin/env bash\nset -euo pipefail\n"))
        for required in (
            ":app:verifyRuntimeDependencyLocks --write-locks",
            "settings-gradle.lockfile",
            "empty=incomingCatalogForLibs0",
            "test_android_runtime_lockfile_is_canonical",
        ):
            self.assertIn(required, source)
        self.assertNotIn("rm -f app/gradle.lockfile", source)
        self.assertNotIn("lockAllConfigurations", source)
        self.assertNotIn("trap cleanup EXIT", source)
        self.assertIn('rm -f "$settings_lock" "$expected_settings_lock"', source)

    def test_android_runtime_lockfile_is_canonical(self) -> None:
        source = self.read(APP_RUNTIME_LOCK)
        rows = [
            line
            for line in source.splitlines()
            if line and not line.startswith("#")
        ]
        self.assertGreater(len(rows), 1, "runtime lockfile has no dependency rows")
        self.assertEqual("empty=", rows[-1])
        dependency_rows = rows[:-1]
        self.assertEqual(sorted(dependency_rows), dependency_rows)
        self.assertEqual(len(dependency_rows), len(set(dependency_rows)))
        self.assertEqual([], sorted(ROOT.glob("*gradle.lockfile")))
        row_pattern = re.compile(
            r"^[^:=\s]+:[^:=\s]+:[^=\s]+="
            r"(?:debugRuntimeClasspath|optimizedRuntimeClasspath|qaRuntimeClasspath|releaseRuntimeClasspath)"
            r"(?:,(?:debugRuntimeClasspath|optimizedRuntimeClasspath|qaRuntimeClasspath|releaseRuntimeClasspath))*$"
        )
        seen_configurations: set[str] = set()
        forbidden_versions = ("+", "SNAPSHOT", "latest.", "[", "(")
        for row in dependency_rows:
            self.assertRegex(row, row_pattern)
            coordinate, configurations = row.split("=", 1)
            version = coordinate.split(":", 2)[2]
            self.assertFalse(
                any(marker in version for marker in forbidden_versions),
                f"dynamic/changing runtime dependency version: {coordinate}",
            )
            seen_configurations.update(configurations.split(","))
        self.assertEqual(APP_RUNTIME_CONFIGURATIONS, seen_configurations)

    def test_go_module_requires_the_patched_toolchain(self) -> None:
        source = self.read(GO_MOD)
        self.assertRegex(source, r"(?m)^go 1\.26\.10$")

    def test_dependabot_covers_all_package_managers(self) -> None:
        source = self.read(DEPENDABOT)
        self.assertEqual(source.count('package-ecosystem: "gradle"'), 1)
        self.assertEqual(source.count('package-ecosystem: "gomod"'), 1)
        self.assertEqual(source.count('package-ecosystem: "github-actions"'), 1)
        self.assertEqual(source.count('package-ecosystem: "pip"'), 1)
        self.assertIn('directory: "/ws024-relay"', source)
        self.assertIn('dependency-name: "org.apache.santuario:xmlsec"', source)
        self.assertIn('"version-update:semver-major"', source)

        pip_start = source.index('package-ecosystem: "pip"')
        next_ecosystem = source.find('\n  - package-ecosystem:', pip_start + 1)
        pip_block = source[pip_start:next_ecosystem if next_ecosystem >= 0 else len(source)]
        self.assertIn('directory: "/tools"', pip_block)
        self.assertIn('interval: "weekly"', pip_block)
        self.assertIn('day: "monday"', pip_block)
        self.assertIn('open-pull-requests-limit: 5', pip_block)
        self.assertGreaterEqual(source.count('interval: "weekly"'), 4)

    def test_gitleaks_allowlist_is_exact_and_does_not_disable_rules(self) -> None:
        source = self.read(GITLEAKS)
        self.assertIn("useDefault = true", source)
        self.assertNotIn("disabledRules", source)
        self.assertIn('targetRules = ["generic-api-key"]', source)
        self.assertIn('condition = "AND"', source)
        self.assertIn('regexTarget = "line"', source)
        self.assertIn("all-spanish-public-portals-inventory", source)
        self.assertNotRegex(source, r"paths\s*=\s*\[\s*['\"]\.\*['\"]")

    def test_gitleaks_ignore_contains_only_reviewed_historical_findings(self) -> None:
        source = self.read(GITLEAKS_IGNORE)
        entries = [
            line.strip()
            for line in source.splitlines()
            if line.strip() and not line.lstrip().startswith("#")
        ]
        self.assertEqual(EXPECTED_GITLEAKS_IGNORES, set(entries))
        self.assertEqual(len(entries), len(set(entries)), "duplicate gitleaks ignore")

    def test_artifact_scripts_are_fail_closed(self) -> None:
        apk = self.read(VERIFY_APKS)
        release = self.read(VERIFY_RELEASE)
        for source in (apk, release):
            self.assertTrue(source.startswith("#!/usr/bin/env bash\nset -euo pipefail\n"))
        for required in (
            "-c -p -v 4",
            "verify --verbose --print-certs",
            "Verified using v2 scheme",
            "Number of signers: 1",
            "android:allowBackup",
            "android:usesCleartextTraffic",
            "forbidden canary",
        ):
            self.assertIn(required, apk)
        self.assertIn("Private release signing is required", release)
        self.assertIn("assembleRelease", release)
        self.assertIn("app-release.apk", release)

    def test_network_failure_detail_is_internal_without_exposed_type_suppression(self) -> None:
        source = self.read(
            ROOT / "app" / "src" / "main" / "java" / "dev" / "junta" / "firmamobile" / "network" / "ProfileHttpTransport.kt"
        )
        self.assertNotIn('EXPOSED_PARAMETER_TYPE', source)
        self.assertNotIn('EXPOSED_PROPERTY_TYPE', source)
        self.assertNotIn('data class Failure', source)
        signature = re.search(
            r"class Failure internal constructor\((.*?)\)\s*:\s*ProfileHttpResult",
            source,
            re.S,
        )
        self.assertIsNotNone(signature)
        self.assertRegex(signature.group(1), r"\binternal val detail: ProfileHttpFailureDetail\b")
        self.assertIn('val code: ProfileHttpFailure', source)
        self.assertIn('constructor(code: ProfileHttpFailure)', source)

    def test_webview_debugging_is_debug_only(self) -> None:
        gradle = self.read(APP_BUILD)
        webview = self.read(
            ROOT / "app" / "src" / "main" / "java" / "dev" / "junta" / "firmamobile" / "browser" / "TrustedJuntaWebView.kt"
        )
        disabled = 'buildConfigField("boolean", "ENABLE_WEBVIEW_CONTENTS_DEBUGGING", "false")'
        enabled = 'buildConfigField("boolean", "ENABLE_WEBVIEW_CONTENTS_DEBUGGING", "true")'
        self.assertIn(disabled, gradle)

        debug_start = gradle.index("        debug {")
        qa_start = gradle.index('        create("qa") {', debug_start)
        release_start = gradle.index("        release {", qa_start)
        source_sets_start = gradle.index("    sourceSets {", release_start)
        debug_block = gradle[debug_start:qa_start]
        qa_block = gradle[qa_start:release_start]
        release_block = gradle[release_start:source_sets_start]

        self.assertIn(enabled, debug_block)
        self.assertNotIn(disabled, debug_block)
        self.assertIn(disabled, qa_block)
        self.assertNotIn(enabled, qa_block)
        self.assertIn(disabled, release_block)
        self.assertNotIn(enabled, release_block)
        self.assertEqual(1, gradle.count(enabled))
        self.assertEqual(3, gradle.count(disabled))
        self.assertIn(
            "setWebContentsDebuggingEnabled(BuildConfig.ENABLE_WEBVIEW_CONTENTS_DEBUGGING)",
            webview,
        )
        self.assertNotIn("setWebContentsDebuggingEnabled(BuildConfig.DEBUG)", webview)

    def test_cades_capture_stream_clears_owned_backing_buffer(self) -> None:
        source = self.read(
            ROOT / "app" / "src" / "main" / "java" / "dev" / "junta" / "firmamobile" / "signing" / "LocalCadesDetachedAdapter.kt"
        )
        self.assertNotIn("output.toByteArray().fill(0)", source)
        self.assertIn("private val output = ClearingByteArrayOutputStream()", source)
        self.assertIn(
            "private class ClearingByteArrayOutputStream : ByteArrayOutputStream() {\n"
            "        fun clear() {\n"
            "            buf.fill(0)\n"
            "            reset()\n"
            "        }\n"
            "    }",
            source,
        )
        capture_start = source.index("private class CapturingContentSigner")
        capture_end = source.index("private class ClearingByteArrayOutputStream", capture_start)
        capture = source[capture_start:capture_end]
        self.assertIn("output.clear()", capture)

    def test_xades_serialization_streams_clear_owned_backing_buffers(self) -> None:
        source = self.read(
            ROOT / "app" / "src" / "main" / "java" / "dev" / "junta" / "firmamobile" / "signing" / "LocalXadesDetachedAdapter.kt"
        )
        self.assertNotIn("val output = ByteArrayOutputStream()", source)
        self.assertNotIn("ByteArrayOutputStream().use", source)
        self.assertGreaterEqual(source.count("val output = ClearingByteArrayOutputStream()"), 2)
        self.assertIn(
            "private class ClearingByteArrayOutputStream : ByteArrayOutputStream() {\n"
            "        fun clear() {\n"
            "            buf.fill(0)\n"
            "            reset()\n"
            "        }\n"
            "    }",
            source,
        )
        serialize_start = source.index("private fun serialize(document: Document): ByteArray")
        canonicalize_start = source.index("private fun canonicalize(node: Node): ByteArray", serialize_start)
        stream_class_start = source.index("private class ClearingByteArrayOutputStream", canonicalize_start)
        serialize = source[serialize_start:canonicalize_start]
        canonicalize = source[canonicalize_start:stream_class_start]
        self.assertIn("finally", serialize)
        self.assertIn("output.clear()", serialize)
        self.assertIn("finally", canonicalize)
        self.assertIn("output.clear()", canonicalize)

    def test_threat_model_matches_persisted_certificate_unlock_boundary(self) -> None:
        threat_model = self.read(ROOT / "docs" / "threat-model.md")
        for marker in (
            "AES-256-GCM",
            "noBackupFilesDir",
            "Android Keystore",
            "24 horas",
            "memory pressure",
            "process death",
            "no renueva",
        ):
            self.assertIn(marker, threat_model)
        self.assertNotIn(
            "bloqueo en lifecycle/timeout/manual/process death",
            threat_model,
        )

    def test_dependency_verification_uses_sha256_and_has_no_trusted_wildcard(self) -> None:
        source = self.read(VERIFICATION_METADATA)
        self.assertIn("<verify-metadata>true</verify-metadata>", source)
        self.assertIn("<verify-signatures>false</verify-signatures>", source)
        self.assertIn("<sha256 value=", source)
        self.assertNotIn("trusted-artifacts", source)
        self.assertNotIn('regex="true"', source)

    def test_compose_marker_uses_the_pinned_pom_without_a_google_repository_probe(self) -> None:
        catalog = tomllib.loads(self.read(ROOT / "gradle/libs.versions.toml"))
        plugin = catalog["plugins"]["compose-compiler"]
        version = catalog["versions"][plugin["version"]["ref"]]
        group = plugin["id"]
        marker = f"{group}.gradle.plugin"
        plugins, dependencies = self.read(ROOT / "settings.gradle.kts").split("dependencyResolutionManagement")
        source = " ".join(plugins.split())
        self.assertIn(f'google {{ content {{ excludeModule("{group}", "{marker}") }} }}', source)
        self.assertIn("mavenCentral()", plugins)
        self.assertIn("gradlePluginPortal()", plugins)
        self.assertNotIn("useModule(", plugins)
        self.assertIn("google()", dependencies)
        self.assertIn("mavenCentral()", dependencies)

        # The actual Gradle marker must still be resolved and verified, even on a cache miss.
        metadata = ET.parse(VERIFICATION_METADATA)
        pom = metadata.find(
            f".//{{*}}component[@group='{group}'][@name='{marker}'][@version='{version}']/"
            f"{{*}}artifact[@name='{marker}-{version}.pom']/{{*}}sha256"
        )
        self.assertIsNotNone(pom, "Missing SHA-256 for the selected Compose compiler marker")
        self.assertRegex(pom.attrib["value"], r"^[0-9a-f]{64}$")

    def test_ci_central_mirror_requires_strict_verification_in_both_repository_scopes(self) -> None:
        version = tomllib.loads(self.read(ROOT / "gradle/libs.versions.toml"))["versions"]["compose-compiler"]
        settings = self.read(ROOT / "settings.gradle.kts")
        mirror = "https://maven-central.storage-download.googleapis.com/maven2"
        expected = (
            'if (System.getenv("GITHUB_ACTIONS") == "true") { '
            'check(gradle.startParameter.dependencyVerificationMode == DependencyVerificationMode.STRICT) '
            'check(gradle.startParameter.writeDependencyVerifications.isEmpty()) '
            f'maven {{ url = uri("{mirror}") }} }} mavenCentral()'
        )
        for scope in settings.split("dependencyResolutionManagement"):
            self.assertEqual(1, scope.count(mirror))
            self.assertIn(expected, " ".join(scope.split()))
            self.assertLess(scope.index("google"), scope.index(mirror))
        # Require the reviewed checksums for both the buildscript and the device test runtime.
        coordinates = {
            ("org.jetbrains.kotlin", "compose-compiler-gradle-plugin", version): (".module", "-gradle96.jar"),
            ("org.jetbrains.kotlin", "kotlin-gradle-plugins-bom", version): (".pom", ".module"),
            ("com.google.errorprone", "error_prone_annotations", "2.30.0"): (".pom", ".jar"),
            ("org.junit", "junit-bom", "5.13.3"): (".pom", ".module"),
            ("org.junit.platform", "junit-platform-launcher", "1.13.3"): (".module", ".jar"),
            ("org.junit.platform", "junit-platform-engine", "1.13.3"): (".module", ".jar"),
            ("org.junit.platform", "junit-platform-commons", "1.13.3"): (".module", ".jar"),
            ("org.opentest4j", "opentest4j", "1.3.0"): (".module", ".jar"),
        }
        metadata = ET.parse(VERIFICATION_METADATA)
        for (group, name, version), suffixes in coordinates.items():
            for suffix in suffixes:
                with self.subTest(name=name, suffix=suffix):
                    checksum = metadata.find(
                        f".//{{*}}component[@group='{group}'][@name='{name}'][@version='{version}']/"
                        f"{{*}}artifact[@name='{name}-{version}{suffix}']/{{*}}sha256"
                    )
                    self.assertIsNotNone(checksum)
                    self.assertRegex(checksum.attrib["value"], r"^[0-9a-f]{64}$")

    def test_local_compose_marker_is_byte_identical_and_cannot_supply_the_compiler(self) -> None:
        catalog = tomllib.loads(self.read(ROOT / "gradle/libs.versions.toml"))
        plugin = catalog["plugins"]["compose-compiler"]
        group = plugin["id"]
        marker = f"{group}.gradle.plugin"
        version = catalog["versions"][plugin["version"]["ref"]]
        source = self.read(ROOT / "settings.gradle.kts").split("dependencyResolutionManagement")[0]
        local = source.split("google {")[0]
        self.assertIn('settingsDir.resolve("gradle/plugin-markers")', local)
        self.assertIn(f'includeVersion("{group}", "{marker}", "{version}")', local)
        self.assertIn("metadataSources { mavenPom() }", local)
        self.assertIn("gradle/plugin-markers/**/*.pom text eol=lf", self.read(ROOT / ".gitattributes"))

        folder = ROOT / "gradle/plugin-markers"
        path = folder / group.replace(".", "/") / marker / version / f"{marker}-{version}.pom"
        self.assertEqual([path], [item for item in folder.rglob("*") if item.is_file()])
        self.assertFalse(path.is_symlink())
        metadata = ET.parse(VERIFICATION_METADATA)
        pinned = metadata.find(
            f".//{{*}}component[@group='{group}'][@name='{marker}'][@version='{version}']/"
            f"{{*}}artifact[@name='{path.name}']/{{*}}sha256"
        )
        self.assertIsNotNone(pinned)
        self.assertEqual(pinned.attrib["value"], hashlib.sha256(path.read_bytes()).hexdigest())
        root = ET.parse(path)
        self.assertEqual("pom", root.findtext("{*}packaging"))
        fields = ["groupId", "artifactId", "version"]
        self.assertEqual([group, marker, version], [root.findtext(f"{{*}}{field}") for field in fields])
        self.assertEqual(
            [["org.jetbrains.kotlin", "compose-compiler-gradle-plugin", version]],
            [[node.findtext(f"{{*}}{field}") for field in fields]
             for node in root.findall("{*}dependencies/{*}dependency")],
        )

    def test_gradle_wrapper_distribution_is_checksum_pinned(self) -> None:
        source = self.read(GRADLE_WRAPPER_PROPERTIES)
        self.assertRegex(source, r"(?m)^distributionUrl=https\\://services\.gradle\.org/distributions/gradle-9\.8\.2-bin\.zip$")
        self.assertRegex(source, r"(?m)^distributionSha256Sum=21bd5da2de49b642904077f38c0efdc7778e92b3ed0889392dca61b97e389607$")
        wrapper_sha256 = hashlib.sha256(GRADLE_WRAPPER_JAR.read_bytes()).hexdigest()
        self.assertEqual(
            wrapper_sha256,
            "3b8a25775a69158b5ad2b1d17a80a88dc7b40a352a73eb27d06c612a7ce68e98",
        )


if __name__ == "__main__":
    unittest.main()
