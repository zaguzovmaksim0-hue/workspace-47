"""Offline release-tool contracts: weak or ambiguous inputs never become evidence."""
import json
from pathlib import Path
import random
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "tools"
if str(TOOLS) not in sys.path:
    sys.path.insert(0, str(TOOLS))

import age_sede_directory as age
import bump_android_version as version
import ccaa_directory as ccaa
import generate_afirma_shim as shim
import pag_local_directory as pag
import public_portal_inventory as inventory
import report_public_portal_coverage as coverage

REGIONS = ("ES ES-AN ES-AR ES-AS ES-CB ES-CL ES-CM ES-CN ES-CT ES-EX ES-GA "
           "ES-IB ES-MC ES-MD ES-NC ES-PV ES-RI ES-VC ES-CE ES-ML").split()


def entry(index, region):
    return {"portalId": f"portal-{index}", "inventoryId": f"ES-PUB-{index:04d}",
            "regionCode": region, "inventoryStatus": "IMPLEMENTED_NOT_E2E",
            "catalogStatus": "E2E_PENDING", "discoveryState": "REVIEWED"}


class DirectoryToolsTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

    def report(self, entries):
        path = self.root / "catalog.json"
        path.write_text(json.dumps({"schemaVersion": 2, "entries": entries}), encoding="utf-8")
        return coverage.summarize(path)

    def test_seeded_counts_include_all_territories_and_national_without_double_counting(self):
        rng = random.Random(470506)
        for _ in range(20):
            entries = [entry(i, region) for i, region in enumerate(REGIONS)]
            for row in entries:
                row["inventoryStatus"] = rng.choice(("BROWSE_ONLY", "IMPLEMENTED_NOT_E2E", "VERIFIED_E2E"))
            rng.shuffle(entries)
            summary = self.report(entries)
            self.assertEqual({code: 1 for code in REGIONS}, summary["region_counts"])
            self.assertEqual(summary["total"], summary["remaining"] + summary["implemented_total"])
            self.assertEqual(summary["verified_e2e"], sum(e["inventoryStatus"] == "VERIFIED_E2E" for e in entries))
            self.assertEqual(summary, self.report(entries[::-1]))
        bundled = json.loads(coverage.DEFAULT_CATALOG.read_text(encoding="utf-8"))["entries"]
        self.assertEqual(set(REGIONS), {row["regionCode"] for row in bundled})
        self.assertTrue(set(ccaa.SOURCE_LABEL_TO_TERRITORY.values()).issubset(
            {row["territory"] for row in bundled if row["regionCode"] != "ES"}))

    def test_coverage_rejects_duplicates_missing_identity_or_status_and_unknown_region(self):
        original = entry(1, "ES")
        for field in ("portalId", "inventoryId"):
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.report([original, {**entry(2, "ES-ML"), field: original[field]}])
        for key in ("portalId", "inventoryStatus", "catalogStatus", "discoveryState", "regionCode"):
            for value in (None, [], "", "UNKNOWN"):
                with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                    self.report([{**original, key: value}])
        for entries in ([], [None], [1]):
            with self.subTest(entries=entries), self.assertRaises(ValueError):
                self.report(entries)
        for bad_id in ("ES-PUB-1", "ES-PUB-0012 ", " "):
            with self.assertRaises(ValueError):
                self.report([{**original, "inventoryId": bad_id}])
        with self.assertRaises(ValueError):
            self.report([{k: v for k, v in original.items() if k != "inventoryId"}])
        # Some catalog-only portals have no inventory ID; this is not a shared identity.
        self.assertEqual(2, self.report([{**entry(i, "ES"), "inventoryId": None} for i in range(2)])["total"])

    def test_json_evidence_does_not_accept_duplicate_keys_or_boolean_versions(self):
        f = self.root / "seed.json"
        obj = {"schema_version": 1, "snapshot_id": "test", "snapshot_date": "2026-07-14", "seeds": [
            {"seed_id": "uno", "institution_name": "Uno", "administrative_level": "ESTATAL",
             "autonomous_community": "", "province_or_municipality": "", "source_url": "https://sede.example.es/",
             "entry_urls": ["https://sede.example.es/"], "public_query_keys": [], "allowed_redirect_origins": []}]}
        clean = json.dumps(obj)
        f.write_text(clean)
        self.assertEqual("uno", inventory.load_inventory(f).seeds[0].seed_id)
        for wrong in (clean.replace('"schema_version": 1', '"schema_version": true'),
                      clean.replace('"seed_id": "uno"', '"seed_id":"otro","seed_id":"uno"')):
            f.write_text(wrong)
            with self.assertRaises(inventory.InventoryError):
                inventory.load_inventory(f)
        f.write_text('{"schemaVersion":2,"entries":[],"entries":' + json.dumps([entry(1, "ES")]) + '}')
        with self.assertRaises(ValueError):
            coverage.summarize(f)

    def test_source_response_must_be_one_exact_https_html_page(self):
        from dataclasses import replace
        sample = age.FetchResult(age.SOURCE_URL, age.SOURCE_URL, (), 200, "text/html; charset=utf-8", b"x")
        parsed = age.ParsedDirectory((), 0, 0, 0)
        self.assertEqual([], age.build_records(parsed, sample, "2026-12-07"))
        for changes in ({"final_url": "https://sede.example.es/"}, {"requested_url": "https://sede.example.es/"},
                        {"request_count": 2}, {"redirect_chain": (age.SOURCE_URL,)}, {"status": 404},
                        {"content_type": "text/html-extra"}):
            with self.subTest(changes=changes), self.assertRaises(age.InventoryError):
                age.build_records(parsed, replace(sample, **changes), "2026-12-07")
        # A reviewed HTTP reference is never promoted to a fetchable URL.
        anchor = ccaa.DirectoryAnchor("Andalucía", "http://sede.example.es/")
        result = ccaa._target_record(anchor)
        self.assertFalse(result["candidate_seed_eligible"])
        self.assertNotIn("url", result["target"])
        spec = pag.DIRECTORIES["diputaciones"]
        result = pag._target_record(spec, pag.DirectoryAnchor(spec.labels[0], "http://sede.example.es/"))
        self.assertFalse(result["candidate_seed_eligible"])
        self.assertNotIn("url", result["target"])

    def test_parameterized_html_does_not_bypass_or_miss_reviewed_type(self):
        from unittest.mock import Mock, patch
        for module, kind in ((ccaa, None), (pag, next(iter(pag.DIRECTORIES)))):
            target = ccaa.SOURCE_URL if kind is None else pag.DIRECTORIES[kind].source_url
            fetcher = Mock()
            args = (fetcher, "2026-12-07") if kind is None else (fetcher, kind, "2026-12-07")
            for mime in ("text/html; charset=UTF-8", "APPLICATION/XHTML+XML", "text/html-extra"):
                fetcher.fetch.return_value = inventory.FetchResult(target, target, (), 200, mime, b"x")
                with patch.object(module, "parse_directory_html", side_effect=ValueError("at parser")) as parser:
                    with self.assertRaises(ValueError):
                        module.enumerate_directory(*args)
                    self.assertEqual(parser.called, mime != "text/html-extra")

    def test_seeded_bump_is_exactly_one_and_retains_canonical_bytes(self):
        rng = random.Random(470507)
        for code in (24, 99, 999, 9999, version.MAX_VERSION_CODE - 1, *rng.sample(range(25, 100000), 40)):
            nl = rng.choice(("\r\n", "\n"))
            old = f"versionCode={code}{nl}versionName=1.9.9"
            self.assertEqual(f"versionCode={code+1}{nl}versionName=1.10.0".encode(),
                             version.plan(old.encode(), str(code), "1.9.9", "1.10.0"))
            for name in ("1.9.9", "1.8.15", "01.10.0"):
                with self.assertRaises(ValueError):
                    version.plan(old.encode(), str(code), "1.9.9", name)
        with self.assertRaisesRegex(ValueError, "Version code"):
            version.version_code("9" * 10000)
        with self.assertRaises(ValueError):
            version.plan(f"versionCode={version.MAX_VERSION_CODE}\nversionName=1.0.0".encode(),
                         str(version.MAX_VERSION_CODE), "1.0.0", None)

    def test_shim_preflights_every_output_and_confines_directories_before_write(self):
        source = self.root / "config/afirma_shim"
        shutil.copytree(ROOT / "config/afirma_shim", source)
        raw = self.root / shim.RAW
        raw.mkdir(parents=True)
        self.assertTrue(shim.synchronize(self.root, write=True))
        first = raw / shim.RESOURCE_RANGES[0][0]
        first.write_bytes(b"old")
        last = raw / shim.RESOURCE_RANGES[-1][0]
        last.unlink()
        last.mkdir()
        with self.assertRaises(ValueError):
            shim.synchronize(self.root, write=True)
        self.assertEqual(b"old", first.read_bytes())
        last.rmdir()
        actual = self.root / "output-store"
        raw.rename(actual)
        raw.symlink_to(actual, target_is_directory=True)
        with self.assertRaises(ValueError):
            shim.synchronize(self.root, write=True)
        self.assertEqual(b"old", (actual / first.name).read_bytes())

    def test_seeded_shim_fragments_reject_empty_white_or_nul_and_preserve_order(self):
        rng = random.Random(470508)
        source = self.root / "config/afirma_shim"
        source.mkdir(parents=True)
        parts = [f"{i:02}-section.js" for i in range(7)]
        for i, name in enumerate(parts):
            (source / name).write_bytes(f"/* {i} */\n".encode())
        for _ in range(12):
            rng.shuffle(parts)
            (source / "manifest.json").write_text(json.dumps({"format": 1, "parts": parts}))
            expected = b"".join((source / name).read_bytes() for name in parts)
            self.assertEqual(expected, shim.compose(self.root))
            target = source / rng.choice(parts)
            good = target.read_bytes()
            target.write_bytes(rng.choice((b"\n", b" \t\n", b"const x = '\x00';\n")))
            with self.assertRaises(ValueError):
                shim.compose(self.root)
            target.write_bytes(good)


    @unittest.skipUnless(shutil.which("kotlinc") and shutil.which("java"), "standalone Kotlin/JVM unavailable")
    def test_seeded_android_smoke_protocol_rejects_non_ascii_or_oversize_verbs(self):
        # Exercise the actual controller with an empty in-memory repository. No SDK, UI or live portal.
        source = ROOT / "app/src/main/java/dev/junta/firmamobile/smoke/CatalogSmokeController.kt"
        fixtures = {
            "Profile.kt": "package dev.junta.firmamobile.profile\ndata class ProfileId(val value: String)",
            "Catalog.kt": """package dev.junta.firmamobile.catalog
import dev.junta.firmamobile.profile.ProfileId
import java.net.URI
data class PortalId(val value: String)
class PortalLaunchTarget
enum class Status { REVIEWED }
data class Portal(val portalId: PortalId, val profileId: ProfileId?, val entryUrl: URI, val supportStatus: Status)
class PortalCatalogRepository {
    fun portals() = emptyList<Portal>()
    fun resolveLaunch(portal: Portal): PortalLaunchTarget? = null
}""",
            "Exercise.kt": r"""package dev.junta.firmamobile.smoke
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import kotlin.random.Random
fun main() {
    val c = CatalogSmokeController(PortalCatalogRepository(), { error("unexpected unlock") },
        { error("unexpected navigation") }, { error("unexpected inspect") }, { error("unexpected adapter") })
    fun call(verb: String?) = c.execute(CatalogSmokeRequest("run-1", "unknown", verb)).result
    val random = Random(470509)
    repeat(120) {
        val verb = if (random.nextBoolean()) "OPEN" else "INSPECT"
        val mixed = verb.map { if (random.nextBoolean()) it.lowercaseChar() else it }.joinToString("")
        check(call(mixed) == CatalogSmokeResultCode.UNKNOWN_PORTAL)
    }
    for (invalid in listOf<String?>("op\u00e9n", "\u0131nspect", "in\u017fpect", "A".repeat(90000), "", null)) {
        check(call(invalid) == CatalogSmokeResultCode.INVALID_REQUEST)
    }
}""",
        }
        paths = []
        for name, spec in fixtures.items():
            path = self.root / name
            path.write_text(spec, encoding="utf-8")
            paths.append(str(path))
        jar = self.root / "smoke-test.jar"
        for command in (["kotlinc", str(source), *paths, "-include-runtime", "-d", str(jar)],
                        ["java", "-jar", str(jar)]):
            result = subprocess.run(command, capture_output=True, text=True, timeout=120)
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
