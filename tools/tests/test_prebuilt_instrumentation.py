"""AndroidJUnitRunner -r protocol and JUnit evidence, without Android or Gradle."""
import importlib.util
from pathlib import Path
import random
import unittest
import xml.etree.ElementTree as ET

from scripts.ci.prebuilt_instrumentation import report

VERIFY = Path(__file__).resolve().parents[2] / "scripts/ci/verify-android-instrumentation.py"
spec = importlib.util.spec_from_file_location("verify", VERIFY)
verify = importlib.util.module_from_spec(spec)
spec.loader.exec_module(verify)


def transcript(codes):
    # Timestamps simulate the host monotonic clock, with gaps between tests.
    for index, outcome in enumerate(codes, 1):
        for code in (1, outcome):
            when = 100 * index + (0 if code == 1 else index / 8)
            fields = ["class=example.Test", f"current={index}", "id=AndroidJUnitRunner", f"numtests={len(codes)}"]
            if code in (-4, -2, -1):
                fields.append("stack=java.lang.AssertionError: <oops>\n\tat example.Test.run(Test.kt:42)")
            stream = {1: "\nexample.Test:" if index == 1 else "", 0: ".", -3: "I"}.get(code, "E")
            fields.extend([f"stream={stream}", f"test=case&{index}"])
            for field in fields:
                for line in ("INSTRUMENTATION_STATUS: " + field).splitlines():
                    yield when, line
            yield when, f"INSTRUMENTATION_STATUS_CODE: {code}"
    count = len(codes) - codes.count(-3)
    for line in ("INSTRUMENTATION_RESULT: stream=", "", "Time: 1,231.347", "",
                 f"OK ({count} {'test' if count == 1 else 'tests'})", "", "INSTRUMENTATION_CODE: -1"):
        yield 9999, line


class PrebuiltInstrumentationTest(unittest.TestCase):
    def test_seeded_shards_preserve_identities_skips_and_individual_elapsed_times(self):
        rng = random.Random(4712)
        for _ in range(64):
            codes = [0] + rng.choices([0, -3, -4], k=rng.randrange(25))
            rng.shuffle(codes)
            suite = report(transcript(codes))
            durations = [i / 8 for i, code in enumerate(codes, 1) if code == 0]
            self.assertEqual((len(durations), len(codes) - len(durations), sum(durations), max(durations)),
                             verify.measure(ET.tostring(suite)))
            for i, case in enumerate(suite, 1):
                self.assertEqual(f"case&{i}", case.get("name"))
                self.assertEqual(i / 8, float(case.get("time")))
                self.assertEqual(codes[i - 1] != 0, case.find("skipped") is not None)

    def test_diagnostic_statuses_only_belong_to_their_active_test_and_cannot_end_it(self):
        for subpackage, name, keys in (
            ("network", "PublicIpAddressPolicyInstrumentedTest",
             "iana_ipv6_registry_revision ordinary_global_ipv6 public_embedded_nat64 nonpublic_embedded_nat64"),
            ("browser", "WebViewCapabilitiesInstrumentedTest",
             "webview_provider_package webview_provider_version webview_multi_profile "
             "webview_get_cookie_info webview_message_listener webview_document_start_script"),
        ):
            cls = f"dev.junta.firmamobile.{subpackage}.{name}"
            lines = [(t, line.replace("example.Test", cls)) for t, line in transcript([0])]
            start = lines.index((100, "INSTRUMENTATION_STATUS_CODE: 1")) + 1
            stop = lines.index((100.125, "INSTRUMENTATION_STATUS_CODE: 0")) + 1
            status = [(100.01, f"INSTRUMENTATION_STATUS: {key}=value") for key in keys.split()]
            status.append((100.01, "INSTRUMENTATION_STATUS_CODE: 0"))
            suite = report(lines[:start] + status + lines[start:])
            self.assertEqual((1, 0, 0.125, 0.125), verify.measure(ET.tostring(suite)))
            for bad in (
                status + lines, lines[:start] + status + lines[stop:],
                lines[:start] + status[1:] + lines[start:],
                lines[:start] + status[:-1] + [(100.01, "INSTRUMENTATION_STATUS_CODE: -2")] + lines[start:],
                lines[:start] + status + status + lines[start:],
                lines[:start] + status[:-1] + [(100.01, "INSTRUMENTATION_STATUS: stack=error")] +
                status[-1:] + lines[start:],
                [(t, line.replace(cls, "other.Test")) for t, line in lines[:start] + status + lines[start:]],
            ):
                with self.assertRaises((KeyError, ValueError)):
                    report(bad)

    def test_failure_and_error_cannot_hide_behind_success_footer(self):
        suite = report(transcript([-1, 0, -2]))
        for kind in ("error", "failure"):
            self.assertEqual("1", suite.get(kind + "s"))
            self.assertIn("Test.kt:42", suite.findtext(f"testcase/{kind}"))
        with self.assertRaises(ValueError):
            verify.measure(ET.tostring(suite))

    def test_every_truncation_or_lost_or_duplicated_status_record_fails_closed(self):
        lines = list(transcript([0, 0]))
        for i, (_, line) in enumerate(lines):
            with self.subTest(i=i, line=line):
                with self.assertRaises((ValueError, KeyError)):
                    report(lines[:i])
                if line.startswith("INSTRUMENTATION_"):
                    with self.assertRaises((ValueError, KeyError)):
                        report(lines[:i] + lines[i + 1:])
                    with self.assertRaises((ValueError, KeyError)):
                        report(lines[:i] + lines[i: i + 1] + lines[i:])

    def test_empty_all_skipped_crashed_mismatched_and_duplicate_runs(self):
        lines = list(transcript([0, 0]))
        for codes in ([], [-3], [-4], [-3, -4], [0, 2], [0, -5]):
            with self.subTest(codes=codes), self.assertRaises(ValueError):
                report(transcript(codes))
        for source, replacement, count in (
            ("class=example.Test", "class=other.Test", 1), ("test=case&2", "test=case&1", -1),
            ("current=2", "current=1", -1), ("numtests=2", "numtests=3", -1),
            ("numtests=2", "numtests=1", 1), ("STATUS_CODE: 0", "STATUS_CODE: 1", 1),
            ("OK (2 tests)", "OK (1 test)", 1), ("OK (2 tests)", "FAILURES!!!", 1),
            ("Time: 1,231.347", "Time: ...", 1), ("STATUS_CODE: 0", "STATUS_CODE: -4", 1),
            ("stream=.", "stack=java.lang.Error", 1), ("test=case&1", "test=", -1),
        ):
            with self.subTest(replacement=replacement), self.assertRaises((ValueError, KeyError)):
                raw = "\n".join(line for _, line in lines).replace(source, replacement, count)
                report(enumerate(raw.splitlines()))
        for marker in ("INSTRUMENTATION_RESULT: shortMsg=Process crashed.", "INSTRUMENTATION_FAILED: error",
                       "INSTRUMENTATION_ABORTED: system", "adb: device offline", "FAILURES!!!"):
            for i in (0, 7, -1, len(lines)):
                with self.subTest(marker=marker, i=i), self.assertRaises(ValueError):
                    report(lines[:i] + [(100, marker)] + lines[i:])
