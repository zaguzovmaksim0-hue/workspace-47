"""Keep nightly/manual emulator checks separate from ordinary unit/build gates."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]


class OperatorVerificationScopeTest(unittest.TestCase):
    def test_unit_build_and_security_jobs_are_not_conditioned_on_the_label(self):
        ci = (ROOT / ".github/workflows/ci.yml").read_text()
        sections = dict(re.findall(r"^  ([a-z-]+):\n(.*?)(?=^  [a-z-]+:\n|\Z)", ci.split("jobs:\n", 1)[1], re.M | re.S))
        for name in (
            "android-debug",
            "android-qa",
            "android-optimized",
            "android-release",
            "android-qa-apks",
            "android-release-unit",
            "android-scope",
            "detekt",
            "python",
            "go",
        ):
            self.assertNotIn("verification:no-e2e", sections[name])
            if name.startswith("android-") and name != "android-scope":
                self.assertEqual(["${{ needs.android-scope.outputs.scope == 'full' }}"],
                                 re.findall(r"^    if: (.*)$", sections[name], re.M))
            else:
                self.assertIsNone(re.search(r"^    if:", sections[name], re.M))
        self.assertNotIn("verification:no-e2e", sections["android"])
        self.assertRegex(
            sections["android"],
            re.compile(r"^    if: \$\{\{ always\(\) \}\}$", re.M),
        )
        self.assertIn('testDebugUnitTest "${variant_tests[@]}" lintDebug assembleDebug', sections["android-debug"])
        self.assertIn('testQaUnitTest "${variant_tests[@]}" lintQa', sections["android-qa"])
        self.assertIn("assembleQa assembleQaAndroidTest", sections["android-qa-apks"])
        self.assertIn('testOptimizedUnitTest "${variant_tests[@]}" lintOptimized assembleOptimized', sections["android-optimized"])
        self.assertIn("testReleaseUnitTest --no-daemon", sections["android-release-unit"])
        self.assertIn("verify-release-fail-closed.sh", sections["android-release"])
        security = (ROOT / ".github/workflows/security.yml").read_text()
        self.assertNotIn("verification:no-e2e", security)


if __name__ == "__main__":
    unittest.main()
