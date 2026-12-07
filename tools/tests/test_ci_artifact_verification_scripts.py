"""Black-box CI gates. APKs, signer reports and Gradle failures here are synthetic."""
from __future__ import annotations

import os
from pathlib import Path
import random
import shutil
import subprocess
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
VERIFY = "scripts/ci/verify-android-artifacts.sh"
NO_SECRETS = "scripts/ci/verify-release-fail-closed.sh"
PIN = "ab" * 32
SIGNATURE = (
    "Verified using v2 scheme (APK Signature Scheme v2): true\nNumber of signers: 1\n"
    f"Signer #1 certificate SHA-256 digest: {PIN}\n"
)
BADGING = (
    "package: name='dev.junta.firmamobile' versionCode='1' versionName='1.2.3'\n"
    "uses-permission: name='android.permission.INTERNET'\n"
    "application-label:'Firma Mobile'\n"
)
NS = "http://schemas.android.com/apk/res/android:"
MANIFEST = (
    "N: android=http://schemas.android.com/apk/res/android (line=1)\n"
    "  E: manifest (line=1)\n      E: application (line=2)\n"
    f"        A: {NS}allowBackup(0x01010280)=false\n"
    f"        A: {NS}usesCleartextTraffic(0x010104ec)=false\n"
)
# Emulate Android build tools at the reporting seam. Even on error their stdout
# may contain perfectly plausible evidence; the exit code still has to win.
BUILD_TOOL = """
for last do :; done
[ -f "$last" ] || exit 51
case "${0##*/}" in
  aapt2)
    case "$2" in
      badging) cat "$FIXTURE/badging" ;;
      xmltree) cat "$FIXTURE/manifest" ;;
      *) exit 52 ;;
    esac ;;
  apksigner) cat "$FIXTURE/signature" ;;
  zipalign) : ;;
  *) exit 53 ;;
esac
[ "${FAIL_TOOL:-}" != "${0##*/}" ]
"""
GRADLE = """
# Fail the fixture if the gate ever forwards signing credentials, or ceases to
# override Gradle's separate project-property/signing channel.
for key in JFM_RELEASE_STORE_FILE JFM_RELEASE_STORE_PASSWORD JFM_RELEASE_KEY_ALIAS JFM_RELEASE_KEY_PASSWORD; do
  if printenv "$key" >/dev/null; then exit 71; fi
  case " $* " in *" -P$key= "*) : ;; *) exit 72 ;; esac
done
mkdir -p app/build/outputs/apk/release/nested
if [ -n "${LEFT_APK:-}" ]; then printf partial > "app/build/outputs/apk/release/nested/$LEFT_APK"; fi
printf "%s\\n" "Execution failed for task ':app:${TASK:-verifyReleaseSigning}'${TASK_SUFFIX:-}." "> ${CAUSE:-Private release signing is required. Set credentials.}"
exit "${GRADLE_EXIT:-1}"
"""


class CiArtifactVerificationScriptsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="firma gate ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name) / "checkout con espacios"
        for source in (
            VERIFY,
            NO_SECRETS,
            "app/gradle.lockfile",
            "tools/collect_runtime_license_evidence.py",
            "tools/verify_daily_apk_signature.py",
            "tools/verify_legal_bundle.py",
        ):
            target = self.root / source
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / source, target)
        shutil.copytree(ROOT / "app/src/main/assets/legal", self.root / "app/src/main/assets/legal")
        self.fixture = self.root / "fixture"
        self.binaries = self.root / "sdk tools"
        self.scratch = self.root / "temp files"
        for folder in (self.fixture, self.binaries, self.scratch):
            folder.mkdir()
        for tool in ("apksigner", "aapt2", "zipalign"):
            self.executable(self.binaries / tool, BUILD_TOOL)
        self.executable(self.root / "gradlew", GRADLE)
        self.put("config/signing/daily-cert-sha256.txt", PIN + "\n")
        self.put("version.properties", "versionCode=1\nversionName=1.2.3\n")
        self.put("fixture/manifest", MANIFEST)
        self.put("fixture/badging", BADGING)
        self.put("fixture/signature", SIGNATURE)
        self.apk = self.root / "firmado público.apk"
        self.make_zip(self.apk)

    @staticmethod
    def executable(path: Path, body: str):
        path.write_text(f"#!{shutil.which('sh')}\n" + body, encoding="utf-8")
        path.chmod(0o700)

    def make_zip(self, path: Path, payload: str = "fixture"):
        path.parent.mkdir(parents=True, exist_ok=True)
        legal_root = self.root / "app/src/main/assets/legal"
        with zipfile.ZipFile(path, "w") as archive:
            for item in sorted(legal_root.rglob("*")):
                if item.is_file():
                    archive.write(item, "assets/legal/" + item.relative_to(legal_root).as_posix())
            archive.writestr("classes.dex", payload)

    def put(self, rel: str, content: str):
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    def gate(self, script: str, *args, ok: bool, **extra_env):
        env = dict(os.environ, PATH=str(self.binaries) + os.pathsep + os.environ["PATH"],
                   FIXTURE=str(self.fixture), TMPDIR=str(self.scratch), **extra_env)
        result = subprocess.run(["bash", str(self.root / script), *map(str, args)], cwd=self.root.parent,
                                env=env, text=True, capture_output=True, timeout=20)
        self.assertEqual(ok, result.returncode == 0, f"{result.returncode}: {result.stdout} {result.stderr}")
        self.assertEqual([], list(self.scratch.iterdir()), "verification left temporary reports behind")

    def release(self, ok: bool, **extra_env):
        self.gate(VERIFY, "--signed-release", self.apk, ok=ok, **extra_env)

    def test_signed_distribution_uses_project_pin_and_preserves_qa_contract(self):
        self.release(True)
        self.put("fixture/signature", SIGNATURE.replace(PIN, "cd" * 32))
        self.release(False)
        for rel in ("qa/app-qa.apk", "androidTest/qa/app-qa-androidTest.apk"):
            self.make_zip(self.root / "app/build/outputs/apk" / rel)
        self.put("fixture/manifest", MANIFEST + f"        A: {NS}debuggable(0x0101000f)=true\n")
        self.gate(VERIFY, "--variant", "qa", ok=True)  # intentionally debug-signed/debuggable
        self.put("fixture/signature", SIGNATURE + "Number of signers: 2\n")
        self.gate(VERIFY, "--variant", "qa", ok=False)
        self.put("fixture/signature", SIGNATURE)
        self.put("fixture/manifest", MANIFEST + f"        A: {NS}testOnly(0x01010272)=true\n")
        self.gate(VERIFY, "--variant", "qa", ok=False)

    def test_tool_failures_signature_shape_and_packaging_are_not_masked(self):
        for tool in ("apksigner", "zipalign", "aapt2"):
            with self.subTest(tool=tool):
                self.release(False, FAIL_TOOL=tool)
        for report in ("", SIGNATURE.replace("true", "false"), SIGNATURE.replace("signers: 1", "signers: 2")):
            with self.subTest(report=report):
                self.put("fixture/signature", report)
                self.release(False)
        self.put("fixture/signature", SIGNATURE)
        self.make_zip(self.apk, "qa-secret-token-canary")
        self.release(False)

    def test_merged_application_requires_explicit_safe_flags_without_sibling_evidence(self):
        false_flags = MANIFEST.split("      E: application", 1)[1].split("\n", 1)[1]
        cases = [
            "",
            MANIFEST.replace("=false", "=true", 1),
            MANIFEST.replace("usesCleartextTraffic(0x010104ec)=false", "usesCleartextTraffic(0x010104ec)=true"),
            MANIFEST + f"        A: {NS}testOnly(0x01010272)=true\n",
            MANIFEST + f"        A: {NS}debuggable(0x0101000f)=true\n",
            MANIFEST + f"        A: {NS}debuggable(0x0101000f)=@0x7f000001\n",
            MANIFEST.split("        A:", 1)[0] + "          E: activity (line=3)\n" + false_flags,
        ]
        for number, manifest in enumerate(cases):
            with self.subTest(case=number):
                self.put("fixture/manifest", manifest)
                self.release(False)

    def test_seeded_unknown_and_implied_permissions_are_never_permitted(self):
        rng = random.Random(47036)
        for kind in ("uses-permission", "uses-permission-sdk-23", "uses-implied-permission"):
            with self.subTest(kind=kind):
                permission = f"android.permission.UNREVIEWED_{rng.randrange(10**8)}"
                self.put("fixture/badging", BADGING + f"{kind}: name='{permission}'\n")
                self.release(False)
        for malformed in (BADGING.replace("dev.junta.firmamobile", "other.id"),
                          BADGING.replace("uses-permission:", "missing:"), BADGING + "uses-permission-sdk-x: ?\n"):
            self.put("fixture/badging", malformed)
            self.release(False)

    def test_without_signing_only_the_expected_gradle_failure_is_success(self):
        self.gate(NO_SECRETS, ok=True, JFM_RELEASE_KEY_ALIAS="synthetic",
                  ORG_GRADLE_PROJECT_JFM_RELEASE_KEY_ALIAS="synthetic")
        self.gate(NO_SECRETS, ok=True, TASK_SUFFIX=" (registered in build file 'app/build.gradle.kts')")
        for change in ({"GRADLE_EXIT": "0"}, {"GRADLE_EXIT": "137"}, {"TASK": "unrelated"},
                       {"CAUSE": "Dependency unavailable"}):
            with self.subTest(change=change):
                self.gate(NO_SECRETS, ok=False, **change)

    def test_without_signing_no_apk_may_appear_or_be_silently_deleted(self):
        rng = random.Random(47047)
        for name in ("app-release-unsigned.apk", f"split con espacio {rng.randrange(100)}.APK"):
            with self.subTest(name=name):
                self.gate(NO_SECRETS, ok=False, LEFT_APK=name)
                output = self.root / "app/build/outputs/apk/release/nested" / name
                self.assertEqual(b"partial", output.read_bytes())
                output.unlink()
        link = self.root / "app/build/outputs/apk/release/nested/linked-output"
        link.symlink_to(self.fixture, target_is_directory=True)
        self.gate(NO_SECRETS, ok=False)
        self.assertTrue(link.is_symlink())
        link.unlink()
        self.put("app/build/outputs/apk/release/app-release.apk", "existing")
        self.gate(NO_SECRETS, ok=False)
        self.assertEqual("existing", (self.root / "app/build/outputs/apk/release/app-release.apk").read_text())


if __name__ == "__main__":
    unittest.main()
