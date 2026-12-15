"""Run am instrument -w -r once and turn its live status bundles into JUnit XML."""
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

REPORT_DIR = Path("app/build/outputs/androidTest-results/connected/qa")
OUTCOMES = {"0": None, "-1": "error", "-2": "failure", "-3": "skipped", "-4": "skipped"}


# Two synthetic tests call Instrumentation.sendStatus(0, ...) while active.
# These bundles are not runner results, despite sharing its success code.
DIAGNOSTICS = {
    "dev.junta.firmamobile.network.PublicIpAddressPolicyInstrumentedTest": {
        "iana_ipv6_registry_revision", "ordinary_global_ipv6", "public_embedded_nat64", "nonpublic_embedded_nat64",
    },
    "dev.junta.firmamobile.browser.WebViewCapabilitiesInstrumentedTest": {
        "webview_provider_package", "webview_provider_version", "webview_multi_profile",
        "webview_get_cookie_info", "webview_message_listener", "webview_document_start_script",
    },
}
RUNNER_FIELDS = {"id", "class", "test", "current", "numtests", "stack", "stream"}


def bundles(lines):
    """Each STATUS_CODE closes one bundle. Leave the JUnit footer for the caller."""
    fields = {}
    key = None
    for when, line in lines:
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, sep, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            if not sep or key in fields:
                raise ValueError("invalid status field")
            fields[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            yield when, line.removeprefix("INSTRUMENTATION_STATUS_CODE: "), fields
            fields = {}
            key = None
        elif line == "INSTRUMENTATION_RESULT: stream=" and not fields:
            return
        elif key in {"stream", "stack"} and not line.startswith("INSTRUMENTATION_"):
            fields[key] += "\n" + line
        else:
            raise ValueError("unexpected instrumentation output")
    raise ValueError("missing instrumentation result")


def report(lines):
    lines = iter(lines)
    suite = ET.Element("testsuite", name="AndroidJUnitRunner")
    seen = set()
    total = active = None
    ignored = 0
    elapsed = 0.0
    for when, code, fields in bundles(lines):
        if fields.keys() - RUNNER_FIELDS:
            if not active or diagnostic or code != "0" or fields.keys() != DIAGNOSTICS.get(active[0]):
                raise ValueError("unexpected diagnostic bundle")
            diagnostic = True
            continue
        identity = fields["class"], fields["test"]
        if total is None:
            total = int(fields["numtests"])
        if (fields["id"] != "AndroidJUnitRunner" or not all(part.strip() for part in identity)
                or fields["current"] != str(len(suite) + 1) or fields["numtests"] != str(total)
                or len(suite) >= total):
            raise ValueError("inconsistent status metadata")
        stream = fields["stream"].strip()
        if code == "1":
            if active or identity in seen or "stack" in fields or stream not in ("", identity[0] + ":"):
                raise ValueError("invalid or duplicate test start")
            active = identity
            diagnostic = False
            seen.add(identity)
            start = when
            continue
        if active != identity or code not in OUTCOMES:
            raise ValueError("unmatched test result")
        if (code == "0") != (stream == ".") or (code == "0" and "stack" in fields):
            raise ValueError("inconsistent passing test")
        duration = when - start
        elapsed += duration
        case = ET.SubElement(suite, "testcase", classname=identity[0], name=identity[1], time=f"{duration:.6f}")
        if outcome := OUTCOMES[code]:
            ET.SubElement(case, outcome).text = fields.get("stack")
        # JUnit's run count includes failed assumptions (-4), but not @Ignore (-3).
        ignored += code == "-3"
        active = None

    skipped = len(suite.findall("testcase/skipped"))
    failures = len(suite.findall("testcase/failure"))
    errors = len(suite.findall("testcase/error"))
    if active or len(suite) != total or skipped == total:
        raise ValueError("empty or incomplete run")
    footer = [line for _, line in lines if line.strip()]
    if not footer or footer[-1] != "INSTRUMENTATION_CODE: -1":
        raise ValueError("missing successful instrumentation exit")
    if not errors and not failures:
        count = total - ignored
        ok = f"OK ({count} {'test' if count == 1 else 'tests'})"
        if len(footer) != 3 or not re.fullmatch(r"Time: \d+(?:[.,\s]\d+)*", footer[0]) or footer[1] != ok:
            raise ValueError("inconsistent JUnit summary")
    suite.attrib.update(tests=str(total), skipped=str(skipped), failures=str(failures),
                        errors=str(errors), time=f"{elapsed:.6f}")
    return suite


def main(log, command):
    if any(REPORT_DIR.glob("TEST-*.xml")):
        sys.exit("Refusing to mix existing and new QA reports.")
    # Timestamp on arrival, not after adb exits. Keep the raw transcript in the
    # failure-only diagnostics even on transport errors and truncated runs.
    lines = []
    with log.open("wb", buffering=0) as output, subprocess.Popen(
        command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
    ) as adb:
        for raw in adb.stdout:
            lines.append((time.monotonic(), raw))
            output.write(raw)
    if adb.returncode:
        print(f"adb failed; inspect {log}", file=sys.stderr)
        return adb.returncode
    try:
        suite = report((when, raw.decode().rstrip("\r\n")) for when, raw in lines)
        xml = ET.tostring(suite, encoding="utf-8", xml_declaration=True)
        ET.fromstring(xml)  # Reject characters not representable in XML 1.0.
    except (ValueError, KeyError, ET.ParseError) as error:
        print(f"Invalid AndroidJUnitRunner output ({error}); inspect {log}", file=sys.stderr)
        return 1
    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    (REPORT_DIR / "TEST-AndroidJUnitRunner.xml").write_bytes(xml)
    if suite.find("testcase/failure") is not None or suite.find("testcase/error") is not None:
        print(f"AndroidJUnitRunner reported failed tests; inspect {log}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1]), sys.argv[2:]))
