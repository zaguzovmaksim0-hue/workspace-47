"""Offline release-tool contracts: only synthetic data, fake APK tools and local files."""
import argparse
import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import random
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]


def load_module(name, filename):
    spec = importlib.util.spec_from_file_location(name, ROOT / filename)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


REPORT = load_module("w6_real_e2e_report", "scripts/ci/real_e2e_report.py")
CAPTURE = load_module("w6_capture_android", "scripts/ci/capture-android-emulator.py")
HARNESS = load_module("w6_ws024_harness", "tools/ws024_tunnel_harness.py")


class EvidenceContractTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)

    def test_seeded_result_numeric_fields_require_exact_integer_types(self):
        rng = random.Random(20261207)
        valid = dict.fromkeys(REPORT.BOOLEAN_FIELDS, False)
        valid.update(schemaVersion=2, portalId="sede", profileId="sede",
                     classification="PENDING", level=0, capabilities=[], expectedStartHost=None,
                     currentHost=None, signingFailureCode=None, infrastructureError=None)
        for _ in range(32):
            data = dict(valid, level=rng.randrange(6))
            REPORT.validate_result_data(data, "sede")
            for field, raw in (("schemaVersion", 2.0), ("level", rng.choice([False, True]))):
                with self.subTest(field=field, raw=raw), self.assertRaises(ValueError):
                    REPORT.validate_result_data(dict(data, **{field: raw}), "sede")

    def test_sealed_result_rejects_duplicate_members_and_oversize_whitespace(self):
        catalog = ROOT / "app/src/main/res/raw/public_portal_catalog_v1.json"
        portal = REPORT.read_catalog(catalog)["entries"][0]["portalId"]
        path = self.root / "result.json"
        REPORT.synthetic(argparse.Namespace(catalog=catalog, portal=portal, reason="TEST", output=path))
        valid = path.read_bytes()
        args = argparse.Namespace(result=path, portal=portal)
        REPORT.validate_result(args)
        for invalid in [b'{"level":0,' + valid[1:], valid + b' ' * 65_536]:
            path.write_bytes(invalid)
            with self.assertRaises(ValueError):
                REPORT.validate_result(args)

    def test_all_published_profileless_portals_report_catalog_only(self):
        catalog = ROOT / "app/src/main/res/raw/public_portal_catalog_v1.json"
        entries = REPORT.read_catalog(catalog)["entries"]
        profileless = [entry for entry in entries if entry["profileId"] is None]
        self.assertTrue(profileless)
        for entry in profileless:
            portal = entry["portalId"]
            path = self.root / f"{portal}.json"
            with self.subTest(portal=portal):
                for reason in ("CATALOG_ONLY", "RESULT_MISSING", "EMULATOR_LOST"):
                    REPORT.synthetic(argparse.Namespace(
                        catalog=catalog, portal=portal, reason=reason, output=path))
                    data = REPORT.read_result(path)
                    self.assertIsNone(data["profileId"])
                    self.assertEqual("CATALOG_ONLY", data["classification"])
                    self.assertEqual(0, data["level"])
                    self.assertEqual([], data["capabilities"])
                    self.assertIsNone(data["infrastructureError"])
                    self.assertFalse(any(data[field] for field in REPORT.BOOLEAN_FIELDS))
                    REPORT.validate_result_data(data, portal)

    def test_seeded_mixed_catalog_selection_and_evidence_binding(self):
        rng = random.Random(677)
        catalog_path = ROOT / "app/src/main/res/raw/public_portal_catalog_v1.json"
        catalog = REPORT.read_catalog(catalog_path)
        entries = catalog["entries"]
        by_id = {entry["portalId"]: entry for entry in entries}
        for _ in range(24):
            rng.shuffle(entries)
            shards = rng.randint(1, 16)
            all_ids = []
            profiled_ids = []
            for index in range(shards):
                all_ids.extend(REPORT.selected_ids(catalog, shard_index=index, shard_total=shards))
                profiled_ids.extend(REPORT.selected_ids(
                    catalog, shard_index=index, shard_total=shards, profiled_only=True))
            self.assertEqual([entry["portalId"] for entry in entries], all_ids)
            self.assertEqual([entry["portalId"] for entry in entries if entry["profileId"] is not None],
                             profiled_ids)
            batch = rng.sample(all_ids, 12)
            self.assertEqual(batch, REPORT.selected_ids(catalog, portal=",".join(batch)))
            self.assertEqual([portal for portal in batch if by_id[portal]["profileId"] is not None],
                             REPORT.selected_ids(catalog, portal=",".join(batch), profiled_only=True))

        path = self.root / "result.json"
        for entry in entries:
            portal = entry["portalId"]
            REPORT.synthetic(argparse.Namespace(
                catalog=catalog_path, portal=portal, reason="RESULT_MISSING", output=path))
            data = REPORT.read_result(path)
            REPORT.validate_catalog_result(data, entry)
            invalid = dict(data, profileId=None if entry["profileId"] else "forged-profile",
                           classification="CATALOG_ONLY" if entry["profileId"] else "PENDING",
                           infrastructureError=None)
            with self.subTest(portal=portal), self.assertRaises(ValueError):
                REPORT.validate_catalog_result(invalid, entry)
            if entry["profileId"] is None:
                for mutation in ({"level": 1}, {"capabilities": ["SIGN"]},
                                 {"currentHost": "example.org"}, {"infrastructureError": "ERROR"},
                                 {"signingFailureCode": "ERROR"}, {rng.choice(sorted(REPORT.BOOLEAN_FIELDS)): True},
                                 {"classification": "PASS_BROWSE"}, {"profileId": []}):
                    with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                        REPORT.validate_result_data(dict(data, **mutation), portal)

    def test_profileless_explicit_target_and_full_summary(self):
        catalog = ROOT / "app/src/main/res/raw/public_portal_catalog_v1.json"
        entries = REPORT.read_catalog(catalog)["entries"]
        results = self.root / "results"
        results.mkdir()
        for entry in entries:
            portal = entry["portalId"]
            REPORT.synthetic(argparse.Namespace(
                catalog=catalog, portal=portal, reason="RESULT_MISSING",
                output=results / f"{portal}.json"))
        args = argparse.Namespace(catalog=catalog, results=results, portal="",
                                  shard_index=None, shard_total=None,
                                  json_output=self.root / "summary.json",
                                  markdown_output=self.root / "summary.md")
        REPORT.validate_partial_results(args)
        with contextlib.redirect_stdout(io.StringIO()):
            REPORT.summary(args)
            data = json.loads(args.json_output.read_text())
            self.assertEqual(len(entries), data["total"])
            profileless = [entry for entry in entries if entry["profileId"] is None]
            self.assertEqual(len(profileless), data["classifications"]["CATALOG_ONLY"])
            for entry in profileless:
                args.portal = entry["portalId"]
                self.assertEqual([], REPORT.selected_ids(
                    {"entries": entries}, portal=args.portal, profiled_only=True))
                REPORT.summary(args)
                targeted = json.loads(args.json_output.read_text())
                self.assertEqual({"CATALOG_ONLY": 1}, targeted["classifications"])
                self.assertIsNone(targeted["results"][0]["profileId"])

    def test_runner_profileless_only_needs_no_certificate_apk_or_adb(self):
        catalog = ROOT / "app/src/main/res/raw/public_portal_catalog_v1.json"
        entries = REPORT.read_catalog(catalog)["entries"]
        portals = [entry["portalId"] for entry in entries if entry["profileId"] is None]
        runner_dir = self.root / "scripts/ci"
        runner_dir.mkdir(parents=True)
        for name in ("run-real-e2e.sh", "real_e2e_report.py"):
            shutil.copy2(ROOT / "scripts/ci" / name, runner_dir / name)
        destination = self.root / "app/src/main/res/raw/public_portal_catalog_v1.json"
        destination.parent.mkdir(parents=True)
        shutil.copyfile(catalog, destination)
        fake_bin = self.root / "bin"
        fake_bin.mkdir()
        adb = fake_bin / "adb"
        marker = self.root / "unexpected-adb"
        adb.write_text(f'#!{shutil.which("sh")}\ntouch "$ADB_MARKER"\nexit 1\n')
        adb.chmod(0o755)
        env = dict(os.environ, PATH=f"{fake_bin}{os.pathsep}{os.environ['PATH']}",
                   ADB_MARKER=str(marker), RUNNER_TEMP=str(self.root),
                   REAL_E2E_SHARD_INDEX="0", REAL_E2E_SHARD_TOTAL="1",
                   PORTAL_ID_FILTER=",".join(portals), PYTHONDONTWRITEBYTECODE="1")
        for secret in ("REAL_E2E_CERT_P12_B64", "REAL_E2E_CERT_PASSWORD"):
            env.pop(secret, None)
        completed = subprocess.run(["bash", str(runner_dir / "run-real-e2e.sh")],
                                   env=env, capture_output=True, text=True, timeout=60)
        self.assertEqual(0, completed.returncode, completed.stderr)
        self.assertFalse(marker.exists())
        report = self.root / "build/reports/real-e2e"
        summary = json.loads((report / "summary.json").read_text())
        self.assertEqual({"CATALOG_ONLY": len(portals)}, summary["classifications"])
        REPORT.validate_partial_results(argparse.Namespace(catalog=catalog, results=report / "results"))
        REPORT.validate_progress(argparse.Namespace(catalog=catalog, progress=report / "progress.tsv"))
        self.assertTrue(all(path.stat().st_size == 0 for path in (report / "navigation").iterdir()))

    def test_progress_bound_tracks_current_catalog_size(self):
        catalog = ROOT / "app/src/main/res/raw/public_portal_catalog_v1.json"
        total = len(REPORT.read_catalog(catalog)["entries"])
        path = self.root / "progress.tsv"
        args = argparse.Namespace(catalog=catalog, progress=path)
        for count in (total, total + 1):
            path.write_text(f"2026-12-08T04:00:00Z\t0\t{count}/{count}\t-\tSUMMARY_DONE\t2\n")
            if count == total:
                REPORT.validate_progress(args)
            else:
                with self.assertRaises(ValueError):
                    REPORT.validate_progress(args)

    def test_journal_limit_is_inclusive_and_links_are_not_evidence(self):
        path = self.root / "journal"
        path.write_bytes(b"\n" * 65_536)
        REPORT.validate_log(argparse.Namespace(log=path))
        with path.open("ab") as stream:
            stream.write(b"\n")
        with self.assertRaises(ValueError):
            REPORT.validate_log(argparse.Namespace(log=path))
        path.write_bytes(b"event=PAGE_STARTED\n")
        linked = self.root / "linked-journal"
        linked.symlink_to(path)
        with self.assertRaises((ValueError, OSError)):
            REPORT.validate_log(argparse.Namespace(log=linked))

    def test_unknown_synthetic_portal_produces_no_report(self):
        path = self.root / "report.json"
        with self.assertRaises(ValueError):
            REPORT.synthetic(argparse.Namespace(
                catalog=ROOT / "app/src/main/res/raw/public_portal_catalog_v1.json",
                portal="absent-fixture-portal", reason="TEST", output=path))
        self.assertFalse(path.exists())

    def test_capture_invalid_or_failed_install_does_not_poison_next_install(self):
        launcher = self.root / "sdk" / "emulator" / "emulator"
        launcher.parent.mkdir(parents=True)
        output = self.root / "jfm-qemu"
        env = dict(CI="true", GITHUB_ACTIONS="true", RUNNER_OS="Linux", RUNNER_ENVIRONMENT="github-hosted",
                   ANDROID_HOME=str(self.root / "sdk"), RUNNER_TEMP=str(self.root))
        with patch.dict(os.environ, env), patch.object(sys, "argv", ["capture", "install"]):
            with self.assertRaises(SystemExit):
                CAPTURE.main()
            self.assertFalse(output.exists())
            launcher.write_bytes(b"fixture launcher")
            launcher.chmod(0o755)
            with patch.object(CAPTURE.shutil, "copyfile", side_effect=OSError("test I/O failure")):
                with self.assertRaises(OSError):
                    CAPTURE.main()
            self.assertEqual(launcher.read_bytes(), b"fixture launcher")
            self.assertFalse(output.exists())
            self.assertEqual(CAPTURE.main(), 0)
            self.assertTrue(output.is_dir())
            self.assertEqual(launcher.with_name("emulator.jfm-original").read_bytes(), b"fixture launcher")

    def test_harness_strict_bounded_records_keep_order_and_reject_duplicates(self):
        path = self.root / "result.json"
        rng = random.Random(6006)
        for _ in range(24):
            value = rng.randrange(100_000)
            path.write_text(json.dumps({"sample": value}))
            self.assertEqual(HARNESS.load_exact_json(path, ("sample",)), {"sample": value})
            path.write_text('{"sample":0,"sample":%d}' % value)
            with self.assertRaises(HARNESS.HarnessFailure):
                HARNESS.load_exact_json(path, ("sample",))
        path.write_text('{"sample":0}' + " " * 65_536)
        with self.assertRaises(HARNESS.HarnessFailure):
            HARNESS.load_exact_json(path, ("sample",))

    def test_relay_readiness_partial_or_absent_line_has_a_deadline(self):
        with contextlib.ExitStack() as stack:
            read_fd, write_fd = os.pipe()
            stream = stack.enter_context(os.fdopen(read_fd, "rb"))
            stack.callback(os.close, write_fd)
            proc = argparse.Namespace(stdout=stream)
            os.write(write_fd, b"READY ")
            with self.assertRaises(HARNESS.HarnessFailure):
                HARNESS.read_ready(proc, timeout=0.1)
            os.write(write_fd, b"READY 65000\n")
            self.assertEqual(HARNESS.read_ready(proc, timeout=1), (65000, b"READY 65000\n"))


class DailySigningContractTest(unittest.TestCase):
    """External programs model process exits and argv; no SDK, keys or APK signing needed."""
    def setUp(self):
        work = tempfile.TemporaryDirectory(prefix="w6 daily signing ")
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.script = self.root / "scripts/ci/sign-daily-apk.sh"
        self.script.parent.mkdir(parents=True)
        shutil.copyfile(ROOT / "scripts/ci/sign-daily-apk.sh", self.script)
        (self.root / "tools").mkdir()
        shutil.copyfile(ROOT / "tools/verify_daily_apk_signature.py",
                        self.root / "tools/verify_daily_apk_signature.py")
        (self.root / "tools/verify_legal_bundle.py").write_text(
            "import os, sys\nsys.exit(int(os.environ.get('LEGAL_STATUS', '0')))\n")
        pin = self.root / "config/signing/daily-cert-sha256.txt"
        pin.parent.mkdir(parents=True)
        pin.write_text("ab" * 32)
        self.binary = self.root / "unsigned input.apk"
        self.binary.write_bytes(b"synthetic unsigned payload")
        self.output = self.root / "output dir" / "result file.apk"
        store = self.root / "synthetic-store"
        store.write_text("not a keystore")
        self.env = dict(os.environ, JFM_DAILY_STORE_FILE=str(store), JFM_DAILY_KEY_ALIAS="synthetic",
                        JFM_DAILY_STORE_PASSWORD="TEST-STORE-MARKER", JFM_DAILY_KEY_PASSWORD="TEST-KEY-MARKER",
                        PYTHONDONTWRITEBYTECODE="1")
        fake = """import os, shutil, sys
from pathlib import Path
name, args = Path(sys.argv[0]).name, sys.argv[1:]
if any('TEST-STORE-MARKER' in s or 'TEST-KEY-MARKER' in s for s in args):
    sys.exit(91)
if name == 'apksigner' and args[0] == 'sign':
    if os.environ.get('JFM_DAILY_STORE_PASSWORD') != 'TEST-STORE-MARKER': sys.exit(92)
    shutil.copyfile(args[-1], args[args.index('--out') + 1])
elif any(os.getenv(k) for k in ('JFM_DAILY_STORE_PASSWORD', 'JFM_DAILY_KEY_PASSWORD')):
    sys.exit(93)
elif name == 'aapt2' and 'badging' in args:
    print("package: name='dev.junta.firmamobile' versionCode='1'")
elif name == 'aapt2':
    print('android:allowBackup=false\\nandroid:usesCleartextTraffic=false')
elif name == 'apksigner':
    print('Verified using v2 scheme (APK Signature Scheme v2): true')
    print('Number of signers: 1')
    print('Signer #1 certificate SHA-256 digest: ' + ('ab' if os.getenv('BAD_PIN') != '1' else 'cd') * 32)
    sys.exit(int(os.environ.get('FAKE_VERIFY_STATUS', '0')))
"""
        for name in ("apksigner", "zipalign", "aapt2"):
            tool = self.root / name
            tool.write_text(f"#!{sys.executable}\n" + fake)
            tool.chmod(0o700)
            self.env[name.upper()] = str(tool)

    def sign(self, output=None, **extra):
        cp = subprocess.run(["bash", "-x", self.script, self.binary, output or self.output],
                            cwd=self.root, env=dict(self.env, **extra), capture_output=True, timeout=15)
        for secret in (b"TEST-STORE-MARKER", b"TEST-KEY-MARKER"):
            self.assertNotIn(secret, cp.stdout + cp.stderr)
        self.assertFalse(list(self.root.rglob(".daily-sign.*")))
        return cp

    def test_only_verified_output_is_published_and_spaces_roundtrip(self):
        self.assertEqual(self.sign().returncode, 0)
        self.assertEqual(self.output.read_bytes(), self.binary.read_bytes())
        self.assertEqual((self.output.parent / "SHA256SUMS").read_text().split("  ", 1)[1],
                         self.output.name + "\n")

    def test_failed_pin_or_verification_never_replaces_existing_output(self):
        self.output.parent.mkdir()
        for env in ({"FAKE_VERIFY_STATUS": "7"}, {"BAD_PIN": "1"}, {"LEGAL_STATUS": "1"}):
            self.output.write_bytes(b"previous-good")
            with self.subTest(env=env):
                self.assertNotEqual(self.sign(**env).returncode, 0)
                self.assertEqual(self.output.read_bytes(), b"previous-good")
                self.assertFalse((self.output.parent / "SHA256SUMS").exists())

    def test_alias_does_not_replace_the_input(self):
        # Textually distinct, same inode; also works where hard links are disabled (Termux).
        alias = str(self.root) + "/./" + self.binary.name
        self.assertNotEqual(self.sign(output=alias).returncode, 0)
        self.assertEqual(self.binary.read_bytes(), b"synthetic unsigned payload")


if __name__ == "__main__":
    unittest.main()
