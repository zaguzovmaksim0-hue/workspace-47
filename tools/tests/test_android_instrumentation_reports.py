"""Synthetic instrumentation must prove it ran, not just exit zero."""
import importlib.util
from pathlib import Path
import random
import subprocess
import sys
import tempfile
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/ci/verify-android-instrumentation.py"
REPORT_DIR = Path("app/build/outputs/androidTest-results/connected/qa")


def report(*cases, count=None, skipped=0, failures=0, errors=0):
    return (
        f'<testsuites tests="{len(cases) if count is None else count}" errors="{errors}" '
        f'failures="{failures}" skipped="{skipped}" time="0.000">'
        f'<testsuite tests="{len(cases)}" errors="{errors}" failures="{failures}" skipped="{skipped}">'
        f'{"".join(cases)}</testsuite></testsuites>'
    )


def case(seconds="0.250", child=""):
    return f'<testcase classname="Sensitive" name="Untrusted" time="{seconds}">{child}</testcase>'


class InstrumentationEvidenceTest(unittest.TestCase):
    def run_probe(self, reports):
        with tempfile.TemporaryDirectory() as temp:
            target = Path(temp) / REPORT_DIR
            target.mkdir(parents=True)
            for index, contents in enumerate(reports):
                (target / f"TEST-{index}.xml").write_text(contents)
            return subprocess.run(
                [sys.executable, str(SCRIPT)], cwd=temp, capture_output=True, text=True, timeout=10,
            )

    def test_success_counts_executed_tests_and_reports_real_case_times_without_identifiers(self):
        result = self.run_probe([
            report(case("1.375"), case("0", "<skipped/>"), skipped=1),
            report(case("0.750")),
        ])
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("2 executed, 1 skipped", result.stdout)
        self.assertIn("2.125 s", result.stdout)
        self.assertIn("1.375 s", result.stdout)
        self.assertNotIn("Sensitive", result.stdout)
        self.assertNotIn("Untrusted", result.stdout)

    def test_empty_inconsistent_or_failed_results_cannot_go_green(self):
        for reports in (
            [], [report()], ["<broken>"], [report(case(), count=0)], [report(case(), count=2)],
            [report(case("0", "<skipped/>"), skipped=1)], [report(case(), skipped=1)],
            [report(case(), failures=1)], [report(case(), errors=1)],
            [report(case()), report(case(child="<failure/>"))], [report(case(child="<error/>"))],
            [report(case("nan"))], [report(case("-1"))], [report(case("inf"))],
        ):
            with self.subTest(reports=reports):
                result = self.run_probe(reports)
                self.assertEqual(1, result.returncode)
                self.assertEqual("", result.stdout)
                self.assertIn("Invalid or missing", result.stderr)
                self.assertNotIn("Sensitive", result.stderr)
                self.assertNotIn("Untrusted", result.stderr)

    def test_aggregate_success_cannot_conceal_an_inconsistent_suite(self):
        valid = report(case())
        for key, value in (("tests", 3), ("errors", 1), ("failures", 1), ("skipped", 1)):
            with self.subTest(key=key):
                prefix, suite = valid.split("<testsuite ", 1)
                before = 1 if key == "tests" else 0
                invalid = suite.replace(f'{key}="{before}"', f'{key}="{value}"', 1)
                result = self.run_probe([prefix + "<testsuite " + invalid])
                self.assertEqual(1, result.returncode)
                self.assertEqual("", result.stdout)

    def test_seeded_report_counters_match_actual_case_elements(self):
        spec = importlib.util.spec_from_file_location("instrumentation", SCRIPT)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        randomizer = random.Random(360_012)
        for _ in range(256):
            count = randomizer.randrange(1, 81)
            skipped = randomizer.randrange(0, count)
            cases = [case()] * (count - skipped) + [case("0", "<skipped/>")] * skipped
            randomizer.shuffle(cases)
            valid = report(*cases, skipped=skipped)
            self.assertEqual((count - skipped, skipped, (count - skipped) / 4, 0.25), module.measure(valid))
            with self.assertRaises(ValueError):
                module.measure(report(*cases, skipped=skipped, count=count + randomizer.choice([-1, 1])))

    def test_only_green_shards_drop_screenshots_and_all_keep_the_xml_and_text_diagnostics(self):
        jobs = yaml.load((ROOT / ".github/workflows/ci.yml").read_text(), Loader=yaml.BaseLoader)["jobs"]
        steps = jobs["android-instrumented-shards"]["steps"]
        run = next(i for i, step in enumerate(steps) if step["name"] == "Run QA instrumentation on Android 16 emulator")
        probe = steps[run + 1]
        self.assertEqual('python3 scripts/ci/verify-android-instrumentation.py >> "$GITHUB_STEP_SUMMARY"', probe["run"])
        self.assertNotIn("if", probe)
        self.assertNotIn("continue-on-error", probe)
        failure = next(step for step in steps if step["name"] == "Upload instrumentation failure report")
        reports = ["app/build/reports/androidTests/connected/qa/", f"{REPORT_DIR}/"]
        self.assertEqual(reports, failure["with"]["path"].splitlines())
        self.assertEqual(f"failure() && hashFiles('{reports[0]}**', '{reports[1]}**') != ''", failure["if"])
        self.assertEqual("error", failure["with"]["if-no-files-found"])
        upload = next(step for step in steps if step["name"] == "Upload emulator precondition and window diagnostics")
        self.assertEqual("always()", upload["if"])
        paths = upload["with"]["path"].splitlines()
        self.assertIn("app/build/outputs/instrumentation-device-state/${{ job.status == 'success' && '*.txt' || '*' }}", paths)
        self.assertIn(f"{REPORT_DIR}/TEST-*.xml", paths)
        self.assertEqual("android-instrumented-shards", jobs["android-instrumented"]["needs"])
        self.assertEqual("12", jobs["android-instrumented-shards"]["strategy"]["max-parallel"])
