"""Hardening regression and unit tests for Python tooling under tools/."""

from __future__ import annotations

import base64
import contextlib
import errno
import io
import json
import os
from pathlib import Path
import random
import shutil
import stat
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from tools import build_legal_index
from tools import collect_runtime_license_evidence as collector
from tools import generate_afirma_shim as shim
from tools import public_portal_inventory as inventory
from tools import verify_daily_apk_signature as apk_signer
from tools import verify_daily_ci as daily_ci
from tools import verify_legal_bundle as legal_bundle
from tools import ws024_tunnel_harness as harness

ROOT = Path(__file__).resolve().parents[2]
LEGAL = ROOT / "app/src/main/assets/legal"


def _zip_with_spoofed_file_size(member_name: str, payload: bytes, spoofed_size: int) -> bytes:
    """Build a valid deflated ZIP whose header file_size lies about decompressed length."""
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        archive.writestr(member_name, payload)
    raw = bytearray(buf.getvalue())
    actual_le = struct.pack("<I", len(payload))
    spoofed_le = struct.pack("<I", spoofed_size)
    lfh = raw.index(b"PK\x03\x04")
    assert raw[lfh + 22 : lfh + 26] == actual_le
    raw[lfh + 22 : lfh + 26] = spoofed_le
    cdfh = raw.index(b"PK\x01\x02")
    assert raw[cdfh + 24 : cdfh + 28] == actual_le
    raw[cdfh + 24 : cdfh + 28] = spoofed_le
    return bytes(raw)


class Ws024TunnelHarnessTest(unittest.TestCase):
    def setUp(self) -> None:
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)

    def test_write_private_enforces_mode_and_exclusivity(self) -> None:
        secret = self.root / "cred.bin"
        harness.write_private(secret, b"opaque-credential")
        self.assertEqual(secret.read_bytes(), b"opaque-credential")
        self.assertEqual(stat.S_IMODE(secret.stat().st_mode), 0o600)
        with self.assertRaises(FileExistsError):
            harness.write_private(secret, b"overwrite")

    def test_pem_to_der_decodes_valid_and_rejects_malformed_or_non_ascii(self) -> None:
        payload = b"\x30\x03\x02\x01\x01"
        pem = self.root / "cert.pem"
        b64 = base64.b64encode(payload).decode("ascii")
        pem.write_text(
            f"-----BEGIN CERTIFICATE-----\n{b64}\n-----END CERTIFICATE-----\n",
            encoding="ascii",
        )
        self.assertEqual(harness.pem_to_der(pem), payload)

        for bad in (
            b"not a pem",
            b"\xff\xfe-----BEGIN CERTIFICATE-----\nAA==\n-----END CERTIFICATE-----\n",
            b"-----BEGIN CERTIFICATE-----\n***invalid***\n-----END CERTIFICATE-----\n",
            b"-----BEGIN CERTIFICATE-----\nA\n-----END CERTIFICATE-----\n",
        ):
            pem.write_bytes(bad)
            with self.subTest(bad=bad[:24]), self.assertRaises(harness.HarnessFailure):
                harness.pem_to_der(pem)

    def test_artifact_bytes_rejects_symlink_oversize_and_unsafe_private_permissions(self) -> None:
        target = self.root / "data.json"
        target.write_bytes(b"{}")
        target.chmod(0o644)
        self.assertEqual(harness.artifact_bytes(target, private=False), b"{}")
        with self.assertRaises(harness.HarnessFailure):
            harness.artifact_bytes(target, private=True)

        target.chmod(0o600)
        self.assertEqual(harness.artifact_bytes(target, private=True), b"{}")

        link = self.root / "link.json"
        link.symlink_to(target)
        with self.assertRaises(harness.HarnessFailure):
            harness.artifact_bytes(link)

        target.write_bytes(b"x" * 65_537)
        with self.assertRaises(harness.HarnessFailure):
            harness.artifact_bytes(target)

    def test_load_audit_validates_schema_and_wraps_json_and_recursion_errors(self) -> None:
        audit = self.root / "relay-audit.jsonl"
        valid_row = {
            "protocol_version": "1",
            "result": "ok",
            "duration_bucket": "fast",
            "downstream_to_upstream_bucket": "small",
            "upstream_to_downstream_bucket": "small",
        }
        audit.write_bytes((json.dumps(valid_row) + "\n").encode("utf-8"))
        audit.chmod(0o600)
        records, raw = harness.load_audit(audit)
        self.assertEqual(records, [valid_row])
        self.assertTrue(raw.endswith(b"\n"))

        bad_payloads = [
            b"{not-json}\n",
            b"\xff\xfe\n",
            b"\n",
            b'{"a":' * 1100 + b"1" + b"}" * 1100 + b"\n",
            json.dumps({**valid_row, "protocol_version": "2"}).encode("utf-8") + b"\n",
            json.dumps({"protocol_version": "1"}).encode("utf-8") + b"\n",
            b'{"protocol_version":"1","protocol_version":"1","result":"ok","duration_bucket":"a","downstream_to_upstream_bucket":"b","upstream_to_downstream_bucket":"c"}\n',
        ]
        for payload in bad_payloads:
            audit.write_bytes(payload)
            with self.subTest(payload=payload[:32]), self.assertRaises(harness.HarnessFailure):
                harness.load_audit(audit)

        audit.write_bytes((json.dumps(valid_row) + "\n").encode("utf-8"))
        with patch.object(harness.json, "loads", side_effect=RecursionError("depth")):
            with self.assertRaises(harness.HarnessFailure):
                harness.load_audit(audit)

    def test_load_stages_validates_allowlist_and_ascii(self) -> None:
        stage_file = self.root / "relay-stage.txt"
        stage_file.write_bytes(b"outer_tls\nsuccess\n")
        stage_file.chmod(0o600)
        stages, _ = harness.load_stages(stage_file)
        self.assertEqual(stages, ["outer_tls", "success"])

        for bad in (b"unknown_stage\n", b"\xff\n"):
            stage_file.write_bytes(bad)
            with self.subTest(bad=bad), self.assertRaises(harness.HarnessFailure):
                harness.load_stages(stage_file)

    def test_validate_result_and_prove_opacity(self) -> None:
        for name, exp in harness.SCENARIOS.items():
            valid = {
                "direct": exp.direct,
                "tunnel": exp.tunnel,
                "innerTls": exp.inner_tls,
                "httpPosts": exp.http_posts,
                "relayPayloadVisible": False,
            }
            harness.validate_result(valid, exp)
            with self.subTest(scenario=name), self.assertRaises(harness.HarnessFailure):
                harness.validate_result(dict(valid, relayPayloadVisible=True), exp)
        with self.assertRaises(harness.HarnessFailure):
            harness.validate_result(
                {
                    "direct": "TCP_BEFORE_HTTP_BYTES",
                    "tunnel": "ESTABLISHED",
                    "innerTls": "VERIFIED_WS024",
                    "httpPosts": True,
                    "relayPayloadVisible": False,
                },
                harness.SCENARIOS["success"],
            )

        req = harness.make_request(b"canary-123")
        self.assertEqual(len(req), harness.TARGET_REQUEST_BYTES)
        with self.assertRaises(harness.HarnessFailure):
            harness.make_request(b"c" * harness.TARGET_REQUEST_BYTES)

        harness.prove_opacity(
            b"READY 12345\n",
            b'{"protocol_version":"1"}\n',
            request=req,
            canary=b"canary-123",
            credential=b"secret-token",
            certificate_material=(b"CERT-BYTES",),
        )
        for leak in (b"canary-123", b"secret-token", b"POST ", b"CERT-BYTES"):
            with self.subTest(leak=leak), self.assertRaises(harness.HarnessFailure):
                harness.prove_opacity(
                    b"READY 12345\n" + leak,
                    b"",
                    request=req,
                    canary=b"canary-123",
                    credential=b"secret-token",
                    certificate_material=(b"CERT-BYTES",),
                )


class RuntimeLicenseCollectorHardeningTest(unittest.TestCase):
    def test_spoofed_zip_file_size_cannot_bypass_notice_or_nested_limits(self) -> None:
        rng = random.Random(3901)
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory)
            spoofed_notice = _zip_with_spoofed_file_size("META-INF/NOTICE", rng.randbytes(16_384), 1)
            with patch.object(collector, "MAX_NOTICE_BYTES", 32):
                with self.assertRaises((ValueError, zipfile.BadZipFile)):
                    collector.archive_notices(spoofed_notice, out)
            self.assertEqual([], list(out.iterdir()))

            spoofed_nested = _zip_with_spoofed_file_size("classes.jar", rng.randbytes(131_072), 1)
            with patch.object(collector, "MAX_NESTED_BYTES", 64):
                with self.assertRaises((ValueError, zipfile.BadZipFile)):
                    collector.archive_notices(spoofed_nested, out)

            # Also exercise the bounded stream checks directly regardless of stdlib zipfile version.
            tiny_notice = _zip_with_spoofed_file_size("META-INF/NOTICE", b"x", 1)
            with patch.object(collector, "MAX_NOTICE_BYTES", 32):
                with patch.object(zipfile.ZipFile, "open", return_value=io.BytesIO(b"A" * 64)):
                    with self.assertRaisesRegex(ValueError, "oversized notice"):
                        collector.archive_notices(tiny_notice, out)

            tiny_nested = _zip_with_spoofed_file_size("classes.jar", b"x", 1)
            with patch.object(collector, "MAX_NESTED_BYTES", 64):
                with patch.object(zipfile.ZipFile, "open", return_value=io.BytesIO(b"B" * 128)):
                    with self.assertRaisesRegex(ValueError, "classes.jar"):
                        collector.archive_notices(tiny_nested, out)

    def test_pom_size_limit_is_enforced_when_reading(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            module = root / "cache/a/b/1/hash"
            module.mkdir(parents=True)
            pom = module / "b-1.pom"
            pom.write_bytes(b"<project/>")
            with patch.object(collector, "MAX_POM_BYTES", 16):
                # Bypass stat().st_size check (10 <= 16) and exercise the bounded read post-check.
                with patch.object(
                    Path,
                    "open",
                    return_value=io.BytesIO(b"<project>" + b" " * 32 + b"</project>"),
                ):
                    with self.assertRaisesRegex(ValueError, "POM exceeds"):
                        collector.cached_row(root / "cache", "a:b:1", root / "notices")


class DailyCiHardeningTest(unittest.TestCase):
    def test_index_required_jobs_rejects_missing_status_or_conclusion(self) -> None:
        job_name = next(iter(daily_ci.FULL_JOBS))
        for bad_row in (
            "not-a-dict",
            {"name": ["unhashable"], "status": "completed", "conclusion": "success"},
            {"name": {"nested": True}, "status": "completed", "conclusion": "success"},
            {"name": None, "status": "completed", "conclusion": "success"},
            {"name": 123, "status": "completed", "conclusion": "success"},
            {"name": job_name, "conclusion": "success"},
            {"name": job_name, "status": 123, "conclusion": "success"},
            {"name": job_name, "status": "completed"},
        ):
            with self.subTest(bad_row=bad_row), self.assertRaises(ValueError):
                daily_ci.index_required_jobs([bad_row])

    def test_rows_wraps_invalid_and_deeply_nested_json(self) -> None:
        completed = subprocess.CompletedProcess(["gh"], 0, stdout="{invalid", stderr="")
        with patch.object(daily_ci.subprocess, "run", return_value=completed):
            with self.assertRaises(ValueError):
                daily_ci.rows("repos/a/b/actions", "jobs")
        completed_ok = subprocess.CompletedProcess(["gh"], 0, stdout="[]", stderr="")
        with patch.object(daily_ci.subprocess, "run", return_value=completed_ok):
            with patch.object(daily_ci.json, "loads", side_effect=RecursionError("depth")):
                with self.assertRaises(ValueError):
                    daily_ci.rows("repos/a/b/actions", "jobs")

    def test_main_exits_cleanly_on_missing_env_or_gh_failure(self) -> None:
        with patch.dict(os.environ, {}, clear=True):
            with self.assertRaises(SystemExit) as ctx:
                daily_ci.main()
            self.assertIn("Invalid repository or commit identity", str(ctx.exception))

        env = {"GITHUB_REPOSITORY": "owner/repo", "GITHUB_SHA": "a" * 40}
        for error in (
            subprocess.CalledProcessError(1, ["gh"]),
            subprocess.TimeoutExpired(["gh"], 90),
            FileNotFoundError("gh"),
        ):
            with patch.dict(os.environ, env, clear=True):
                with patch.object(daily_ci.subprocess, "run", side_effect=error):
                    with self.subTest(error=type(error).__name__), self.assertRaises(SystemExit):
                        daily_ci.main()


class PublicPortalAndShimHardeningTest(unittest.TestCase):
    def test_offline_fixture_fetcher_rejects_bool_and_float_schema_version(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            manifest = Path(directory) / "fixtures.json"
            for bad_version in (True, 1.0, "1", 2):
                manifest.write_text(
                    json.dumps({"schema_version": bad_version, "responses": []}),
                    encoding="utf-8",
                )
                with self.subTest(version=bad_version), self.assertRaises(inventory.InventoryError):
                    inventory.OfflineFixtureFetcher(manifest, inventory.ScanLimits())

    def test_write_jsonl_atomic_sets_private_mode_and_rejects_symlink(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            out = root / "records.jsonl"
            inventory.write_jsonl_atomic(out, [{"b": 2, "a": 1}])
            self.assertEqual(out.read_text(encoding="utf-8"), '{"a":1,"b":2}\n')
            self.assertEqual(stat.S_IMODE(out.stat().st_mode), 0o600)

            link = root / "link.jsonl"
            link.symlink_to(out)
            with self.assertRaises(inventory.InventoryError):
                inventory.write_jsonl_atomic(link, [{"a": 1}])

    def test_write_jsonl_atomic_closes_fd_and_removes_temp_on_fchmod_failure(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            out = root / "records.jsonl"
            captured_fds: list[int] = []
            real_mkstemp = inventory.tempfile.mkstemp

            def tracking_mkstemp(*args, **kwargs):
                fd, name = real_mkstemp(*args, **kwargs)
                captured_fds.append(fd)
                return fd, name

            with patch.object(inventory.tempfile, "mkstemp", side_effect=tracking_mkstemp):
                with patch.object(inventory.os, "fchmod", side_effect=OSError("chmod failed")):
                    with self.assertRaisesRegex(OSError, "chmod failed"):
                        inventory.write_jsonl_atomic(out, [{"a": 1}])

            self.assertEqual(len(captured_fds), 1)
            with self.assertRaises(OSError) as ctx:
                os.fstat(captured_fds[0])
            self.assertEqual(ctx.exception.errno, errno.EBADF)
            self.assertEqual([], list(root.iterdir()))

    def test_afirma_shim_rejects_deeply_nested_and_non_utf8_manifest(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            shim_dir = root / "config/afirma_shim"
            shim_dir.mkdir(parents=True)
            manifest = shim_dir / "manifest.json"
            manifest.write_bytes(b"\xff\xfe")
            with self.assertRaisesRegex(ValueError, "invalid manifest JSON"):
                shim.compose(root)

            manifest.write_text('{"format": 1, "parts": []}', encoding="utf-8")
            with patch.object(shim.json, "loads", side_effect=RecursionError("depth")):
                with self.assertRaisesRegex(ValueError, "invalid manifest JSON"):
                    shim.compose(root)


class LegalAndSignatureCliHardeningTest(unittest.TestCase):
    def test_build_legal_index_works_in_non_literal_directory_name(self) -> None:
        with tempfile.TemporaryDirectory(prefix="custom-legal-dir-") as directory:
            target_dir = Path(directory)
            shutil.copytree(LEGAL, target_dir, dirs_exist_ok=True)
            for generated in ("documents.json", "component-licenses.json", "components.txt"):
                (target_dir / generated).unlink(missing_ok=True)
            with patch.object(build_legal_index, "LEGAL", target_dir):
                build_legal_index.build()
            modules = legal_bundle.frozen_modules(target_dir, (ROOT / "app/gradle.lockfile").read_bytes())
            legal_bundle.verify_reviewed_routes(target_dir, modules)
            self.assertTrue((target_dir / "components.txt").is_file())

    def test_verify_daily_apk_signature_cli_handles_success_and_errors(self) -> None:
        pin = "ab" * 32
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            report = root / "report.txt"
            expected = root / "expected.txt"
            report.write_text(
                "Verified using v2 scheme (APK Signature Scheme v2): true\n"
                "Number of signers: 1\n"
                f"Signer #1 certificate SHA-256 digest: {pin}\n",
                encoding="utf-8",
            )
            expected.write_text(pin + "\n", encoding="utf-8")
            stdout = io.StringIO()
            with contextlib.redirect_stdout(stdout):
                self.assertEqual(
                    apk_signer.main(["--report", str(report), "--expected", str(expected)]),
                    0,
                )
            self.assertIn("matches", stdout.getvalue())

            report.write_bytes(b"\xff\xfe")
            stderr = io.StringIO()
            with contextlib.redirect_stderr(stderr), self.assertRaises(SystemExit) as ctx:
                apk_signer.main(["--report", str(report), "--expected", str(expected)])
            self.assertEqual(ctx.exception.code, 1)

    def test_verify_legal_bundle_cli_handles_missing_args_and_bad_inputs(self) -> None:
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr), self.assertRaises(SystemExit) as ctx:
            legal_bundle.main([])
        self.assertEqual(ctx.exception.code, 2)

        with tempfile.TemporaryDirectory() as directory:
            bad_apk = Path(directory) / "corrupt.apk"
            bad_apk.write_bytes(b"not-a-zip")
            stderr = io.StringIO()
            with contextlib.redirect_stderr(stderr), self.assertRaises(SystemExit) as ctx:
                legal_bundle.main(["--apk", str(bad_apk)])
            self.assertEqual(ctx.exception.code, 1)
            self.assertIn("verification failed", stderr.getvalue())


if __name__ == "__main__":
    unittest.main()
