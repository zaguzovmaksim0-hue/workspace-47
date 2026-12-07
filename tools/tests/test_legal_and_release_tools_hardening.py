"""Regression and seeded properties for the offline release-evidence boundary."""
import copy
from datetime import datetime, timezone
import hashlib
import io
import json
from pathlib import Path
import random
import tempfile
import unittest
from unittest.mock import patch
import warnings
import zipfile

from tools import build_legal_index as index
from tools import collect_runtime_license_evidence as collector
from tools import verify_daily_apk_signature as signer
from tools import verify_daily_ci as daily
from tools import verify_legal_bundle as bundle

ROOT = Path(__file__).resolve().parents[2]
LEGAL = ROOT / "app/src/main/assets/legal"
SEED = 470406


def zip_bytes(entries):
    data = io.BytesIO()
    with zipfile.ZipFile(data, "w") as archive, warnings.catch_warnings():
        warnings.simplefilter("ignore", UserWarning)  # duplicates are deliberate fixtures
        for name, value in entries:
            archive.writestr(name, value)
    return data.getvalue()


class LegalEvidenceContractTest(unittest.TestCase):
    def test_seeded_coordinates_are_segments_not_relative_paths(self):
        rng = random.Random(SEED)
        for _ in range(90):
            parts = ["es.test", "documentos", "1.0"]
            parts[rng.randrange(3)] = rng.choice([".", "..", "../x", "bad/name", ""])
            line = ":".join(parts) + "=releaseRuntimeClasspath"
            with self.subTest(parts=parts), self.assertRaises(ValueError):
                collector.locked_modules(line, "releaseRuntimeClasspath")
        self.assertEqual(["es.test:app:1.0-rc.2"], collector.locked_modules(
            "es.test:app:1.0-rc.2=releaseRuntimeClasspath", "releaseRuntimeClasspath"))

    def test_truncated_and_duplicate_lock_lines_do_not_silently_disappear(self):
        valid = "org.example:portal:1=releaseRuntimeClasspath"
        for extra in (valid, "truncated", "es.test:other:1="):
            with self.subTest(extra=extra), self.assertRaises(ValueError):
                collector.locked_modules(valid + "\n" + extra, "releaseRuntimeClasspath")

    def test_cached_artifacts_may_not_resolve_outside_cache(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            external = root / "outside"
            external.mkdir()
            (external / "a.pom").write_text("<project/>")
            cache = root / "cache/a/b/1"
            cache.mkdir(parents=True)
            (cache / "hash").symlink_to(external, target_is_directory=True)
            lock = root / "lock"
            lock.write_text("a:b:1=releaseRuntimeClasspath")
            with self.assertRaises(ValueError):
                collector.inventory(lock, root / "cache", "releaseRuntimeClasspath", root / "out")
            self.assertFalse((root / "out/inventory.json").exists())

    def test_failed_collection_does_not_publish_partial_notice(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            lock = root / "lock"
            lock.write_text("a:b:1=releaseRuntimeClasspath")
            cache = root / "cache/a/b/1/hash"
            cache.mkdir(parents=True)
            (cache / "a.jar").write_bytes(zip_bytes([("NOTICE", b"first")]))
            (cache / "z.pom").write_text("not XML")
            with self.assertRaises((ValueError, collector.ET.ParseError)):
                collector.inventory(lock, root / "cache", "releaseRuntimeClasspath", root / "out")
            self.assertFalse(list((root / "out").rglob("*.txt")))
            self.assertFalse((root / "out/inventory.json").exists())

    def test_nested_class_archive_is_bounded_before_decompression(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(collector, "MAX_NESTED_BYTES", 8):
            with self.assertRaisesRegex(ValueError, "classes.jar"):
                collector.archive_notices(zip_bytes([("classes.jar", b"x" * 9)]), Path(directory))

    def test_frozen_inventory_and_current_must_both_bind_the_real_lock(self):
        data = json.loads((LEGAL / "dependencies/inventory.json").read_bytes())
        rng = random.Random(SEED)
        with tempfile.TemporaryDirectory() as directory:
            current = Path(directory) / "inventory.json"
            for field, value in [("lock_sha256", "0" * 64), ("schema_version", 0),
                                 ("release_approved", True), ("configuration", "debugRuntimeClasspath"),
                                 ("modules", [])]:
                mutated = dict(data, **{field: value})
                current.write_text(json.dumps(mutated))
                with self.subTest(field=field), self.assertRaises(ValueError):
                    bundle.verify_inventory(current)
            for _ in range(8):
                malformed = copy.deepcopy(data)
                malformed["modules"].pop(rng.randrange(len(malformed["modules"])))
                with self.assertRaises(ValueError):
                    bundle.reviewed_modules(malformed, (ROOT / "app/gradle.lockfile").read_bytes())

    def test_malformed_digest_cannot_be_used_as_an_asset_path_by_either_tool(self):
        data = json.loads((LEGAL / "dependencies/inventory.json").read_bytes())
        module = next(m for m in data["modules"] if any(a["notices"] for a in m["artifacts"]))
        next(a for a in module["artifacts"] if a["notices"])["notices"][0]["sha256"] = "../outside"
        with tempfile.TemporaryDirectory() as directory:
            fake = Path(directory)
            (fake / "dependencies").mkdir()
            (fake / "dependencies/inventory.json").write_text(json.dumps(data))
            for tool in (bundle, index):
                with self.subTest(tool=tool.__name__), patch.object(tool, "LEGAL", fake):
                    with self.assertRaisesRegex(ValueError, "digest"):
                        if tool is index:
                            index.build()
                        else:
                            bundle.verify_inventory(fake / "dependencies/inventory.json")
            self.assertFalse((fake / "documents.json").exists())

    def test_package_must_match_known_legal_files_once_with_no_extra_entries(self):
        entries = [("assets/legal/" + p.relative_to(LEGAL).as_posix(), p.read_bytes())
                   for p in LEGAL.rglob("*") if p.is_file()]
        with tempfile.TemporaryDirectory() as directory:
            file = Path(directory) / "app.apk"
            file.write_bytes(zip_bytes(entries))
            bundle.verify_apk(file)
            rng = random.Random(SEED)
            for additions in ([rng.choice(entries)], [("assets/legal/unreviewed.txt", b"unexpected")]):
                file.write_bytes(zip_bytes(entries + additions))
                with self.assertRaises(ValueError):
                    bundle.verify_apk(file)
            file.write_bytes(zip_bytes(entries[1:]))
            with self.assertRaises(ValueError):
                bundle.verify_apk(file)
            with patch.object(bundle, "LEGAL", Path(directory) / "absent"), self.assertRaises(ValueError):
                bundle.verify_apk(file)

    def test_legal_titles_and_attributions_are_validated_before_packaging(self):
        with tempfile.TemporaryDirectory() as directory:
            fake = Path(directory)
            case = fake / "receipt.txt"
            case.write_text("notice", encoding="utf-8")
            doc = {"asset": "legal/receipt.txt", "title": "Resolución"}
            mapping = fake / "component-licenses.json"
            mapping.write_text(json.dumps({"es:a:1": ["legal/receipt.txt"]}))
            held = [{"coordinate": "es:a:1", "artifacts": []}]
            listing = fake / "documents.json"
            listing.write_text(json.dumps([doc]))
            bundle.verify_reviewed_routes(fake, held)
            rng = random.Random(SEED)
            for _ in range(20):
                title = rng.choice(["", " " * 3, "x" * 181, "a\u202eb", "a\nb"])
                listing.write_text(json.dumps([dict(doc, title=title)]))
                with self.assertRaises(ValueError):
                    bundle.verify_reviewed_routes(fake, held)
            listing.write_text(json.dumps([doc]))
            mapping.write_text(json.dumps({"es:a:1": ["legal/other.txt"]}))
            with self.assertRaises(ValueError):
                bundle.verify_reviewed_routes(fake, held)

    def test_reviewed_runtime_families_and_go_relay_are_separate(self):
        data = json.loads((LEGAL / "dependencies/inventory.json").read_bytes())
        catalog = json.loads((LEGAL / "component-licenses.json").read_bytes())
        for group in ("org.bouncycastle:", "com.tom-roush:", "com.squareup.okhttp3:", "androidx."):
            rows = [m for m in data["modules"] if m["coordinate"].startswith(group)]
            self.assertTrue(rows, group)
            for row in rows:
                self.assertTrue(row["cached_evidence_present"])
                self.assertTrue(all((LEGAL.parent / p).is_file() for p in catalog[row["coordinate"]]))
        # The relay is a separate binary with no third-party Go modules today. New
        # runtime requirements need their own notice review, not an APK Maven row.
        go = (ROOT / "ws024-relay/go.mod").read_text()
        self.assertNotRegex(go, r"(?m)^\s*(?:require|replace)\b")


class DailyEvidenceContractTest(unittest.TestCase):
    def test_v2_status_is_unique_and_affirmative(self):
        rng = random.Random(SEED)
        for _ in range(50):
            pin = hashlib.sha256(rng.randbytes(16)).hexdigest()
            v2 = "Verified using v2 scheme (APK Signature Scheme v2): "
            base = [v2 + "true", "Number of signers: 1", f"Signer #1 certificate SHA-256 digest: {pin}"]
            signer.validate_report("\n".join(base), pin)
            for status in ("true", "false", "incomplete"):
                mutated = base + [v2 + status]
                rng.shuffle(mutated)
                with self.assertRaises(ValueError):
                    signer.validate_report("\n".join(mutated), pin)

    def test_failed_or_cancelled_dispatch_is_not_an_opt_out(self):
        now = datetime(2026, 12, 7, tzinfo=timezone.utc)
        common = dict(head_branch="main", head_sha="abc", status="completed",
                      conclusion="success", run_started_at=now.isoformat())
        push_run = dict(common, id=1, run_number=1, event="push")
        full_run = dict(common, id=2, run_number=2, event="schedule")
        jobs = [dict(name=name, status="completed", conclusion="success") for name in daily.FULL_JOBS]
        skipped = [dict(name=name, status="completed", conclusion="skipped") for name in daily.AGGREGATE_JOBS]
        for conclusion in ("cancelled", "failure", "timed_out", None):
            newer = dict(common, id=3, run_number=3, event="workflow_dispatch", conclusion=conclusion)
            with self.subTest(conclusion=conclusion), self.assertRaises(ValueError):
                daily.require_evidence([push_run, full_run, newer], [push_run], "abc",
                                       lambda run: skipped if run["id"] == 3 else jobs, now)

    def test_bad_run_shape_or_missing_utc_offset_is_not_signing_evidence(self):
        now = datetime(2026, 12, 7, tzinfo=timezone.utc)
        common = dict(head_branch="main", head_sha="abc", status="completed",
                      conclusion="success", run_started_at=now.isoformat())
        push_run = dict(common, id=1, run_number=1, event="push")
        full_run = dict(common, id=2, run_number=2, event="schedule")
        jobs = [dict(name=name, status="completed", conclusion="success") for name in daily.FULL_JOBS]
        for field, value in (("id", True), ("run_number", "2"), ("run_started_at", "2026-12-07")):
            with self.subTest(field=field), self.assertRaises(ValueError):
                daily.require_evidence([push_run, dict(full_run, **{field: value})], [push_run], "abc",
                                       lambda _: jobs, now)
