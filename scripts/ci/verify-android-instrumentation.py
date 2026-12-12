"""Check the synthetic QA shard actually ran; emit only numeric diagnostics."""
import math
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

REPORT_DIR = Path("app/build/outputs/androidTest-results/connected/qa")


def validate_suite(suite):
    cases = suite.findall(".//testcase")
    executed = [case for case in cases if case.find("skipped") is None]
    skipped = len(cases) - len(executed)
    if (
        int(suite.attrib["tests"]) != len(cases)
        or int(suite.attrib["skipped"]) != skipped
        or int(suite.attrib["failures"]) != 0 or int(suite.attrib["errors"]) != 0
    ):
        raise ValueError("Inconsistent result counters")
    return executed, skipped


def measure(xml):
    root = ET.fromstring(xml)
    if root.tag not in {"testsuites", "testsuite"}:
        raise ValueError("Unexpected test report")
    executed, skipped = validate_suite(root)
    if not executed or root.find(".//failure") is not None or root.find(".//error") is not None:
        raise ValueError("Missing or failing test results")
    for suite in root.findall(".//testsuite"):
        validate_suite(suite)

    # AGP can write time=0.000 on testsuites even when the cases take minutes.
    durations = [float(case.attrib["time"]) for case in executed]
    if any(duration < 0 for duration in durations) or not math.isfinite(sum(durations)):
        raise ValueError("Invalid test duration")
    return len(executed), skipped, sum(durations), max(durations)


def main():
    try:
        reports = [measure(path.read_bytes()) for path in REPORT_DIR.glob("TEST-*.xml")]
        if not reports:
            raise ValueError("No QA report")
    except (ET.ParseError, KeyError, OSError, ValueError):
        print("Invalid or missing synthetic QA report. Inspect the shard diagnostics.", file=sys.stderr)
        return 1

    executed, skipped, totals, longest = zip(*reports)
    print(f"Synthetic QA: {sum(executed)} executed, {sum(skipped)} skipped. "
          f"Sum of test times: {sum(totals):.3f} s; slowest case: {max(longest):.3f} s.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
