"""Offline source-to-catalog and daily-evidence boundary contracts. No network or APK keys."""
import json
import random
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

TOOLS = Path(__file__).resolve().parents[1]
if str(TOOLS) not in sys.path:
    sys.path.insert(0, str(TOOLS))

import age_sede_directory as age
import ccaa_directory as ccaa
import generate_public_portal_catalog as catalog
import pag_local_directory as pag
import public_portal_inventory as inventory
import verify_daily_apk_signature as apk
import verify_daily_ci as ci


class ProjectionContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        root = TOOLS.parent
        source = root / "docs/compatibility/all-spanish-public-portals-inventory.md"
        cls.record = catalog._records(source.read_text(encoding="utf-8"))[0]

    def test_entry_rejects_non_android_addresses_and_evidence(self):
        for changes in (
            {"entry_url": "https:///tramites"}, {"entry_url": "https://sede.example.es:443/"},
            {"entry_url": "https://sede.example.es/tramites#"}, {"entry_url": "https://sede.example.es/a/../b"},
            {"evidence_ids": ["A1", "A1"]}, {"evidence_ids": [42]},
            {"evidence_ids": [""]}, {"surface_key": "Oficina"}, {"inventory_id": "ES-0"},
        ):
            with self.subTest(changes=changes), self.assertRaises(ValueError):
                catalog._entry(dict(self.record, **changes), {})
        valid = "https://sede.example.es/tr%C3%A1mites?idioma=es&vista=1"
        self.assertEqual(catalog._entry(dict(self.record, entry_url=valid), {})["entryUrl"], valid)

    def test_profile_and_inventory_sources_have_unambiguous_object_members(self):
        profile = '{"profileId":"demo","startUrl":"https://sede.example.es/"}'
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory, "p.json")
            for top, obj in (('"schemaVersion":true,"catalogVersion":1', profile),
                             ('"schemaVersion":1,"catalogVersion":true', profile),
                             ('"schemaVersion":1,"catalogVersion":1', profile.replace('"demo"', '"d","profileId":"demo"')),
                             ('"schemaVersion":1,"catalogVersion":1', profile.replace("demo", "DEMO")),
                             ('"schemaVersion":1,"catalogVersion":1', profile.replace(".es/", ".es:443/"))):
                source.write_text('{' + top + ',"profiles":[' + obj + ']}', encoding="utf-8")
                with self.subTest(top=top, obj=obj), self.assertRaises(ValueError):
                    catalog._site_profiles(source)
        with self.assertRaises(ValueError):
            catalog._records("```yaml\nrecords:\n  - surface_key: uno\n    surface_key: dos\n```")

    def test_region_override_cannot_contradict_reviewed_community(self):
        good = dict(inventory_id="ES-PUB-0015", region_code="ES-CL", autonomous_community="Castilla y León")
        self.assertEqual(catalog._region_code(good), "ES-CL")
        with self.assertRaises(ValueError):
            catalog._region_code(dict(good, autonomous_community="Galicia"))

    def test_seeded_projection_preserves_valid_wire_values_and_rejects_mutations(self):
        rng = random.Random(100627)
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory, "profile.json")
            for index in range(96):
                code = f"r{index:02d}-{rng.randrange(65536):04x}"
                url = f"https://{code}.example.es/cita?lang=gl"
                record = dict(self.record, surface_key=code, entry_url=url, evidence_ids=[code])
                self.assertEqual(catalog._entry(record, {})["evidenceIds"], [code])
                invalid = rng.choice([{"entry_url": url.replace(".es/", ".es:/")},
                                      {"entry_url": url + "#"}, {"surface_key": code.upper()},
                                      {"evidence_ids": [code, code]}, {"evidence_ids": [rng.randrange(100)]}])
                with self.assertRaises(ValueError):
                    catalog._entry(dict(record, **invalid), {})
                source.write_text(json.dumps(dict(schemaVersion=1, catalogVersion=1,
                    profiles=[dict(profileId=code, startUrl=url)])), encoding="utf-8")
                self.assertEqual(catalog._site_profiles(source), [(code, url)])
                field = rng.choice(("schemaVersion", "catalogVersion"))
                raw = source.read_text().replace('"' + field + '": 1', '"' + field + '": true')
                source.write_text(raw, encoding="utf-8")
                with self.assertRaises(ValueError):
                    catalog._site_profiles(source)
                mapping = "```yaml\nrecords:\n  - k: a\n    k: " + code + "\n```"
                with self.assertRaises(ValueError):
                    catalog._records(mapping)
                ident, region = rng.choice(tuple(catalog.EXPLICIT_REGION_OVERRIDES.items()))
                wrong = rng.choice([name for name, v in catalog.COMMUNITY_REGION_CODES.items() if v != region])
                with self.assertRaises(ValueError):
                    catalog._region_code(dict(inventory_id=ident, region_code=region, autonomous_community=wrong))


class DirectoryEvidenceTest(unittest.TestCase):
    def test_empty_and_ambiguous_age_links_are_not_a_portal(self):
        template = ('<div class="cmp-accordion list-container"><div class="cmp-accordion__item pagination-sgad">'
                    '<button class="cmp-accordion__button">Ministerio</button>'
                    '<div class="cmp-text"><a %s>Entidad</a></div></div></div>')
        for attrs in ('href=""', 'href="#"', 'href=" "',
                      'href="https://uno.example.es/" href="https://dos.example.es/"'):
            with self.subTest(attrs=attrs), self.assertRaises(inventory.InventoryError):
                age.parse_directory_html((template % attrs).encode())
        self.assertEqual(age.parse_directory_html((template % 'href="/sede"').encode()).entries[0].entry_url,
                         age.SOURCE_ORIGIN + "/sede")

    def test_empty_ports_and_unencoded_spaces_are_not_executable_directory_targets(self):
        # Test the inventory and both regional directory validators (including HTTP evidence).
        bad = "https://sede.example.es:/tramites"
        for url in (bad, bad.replace(".es:/", ".es/").replace("tramites", "dos pasos")):
            with self.assertRaises(inventory.InventoryError):
                inventory.sanitize_url(url)
            with self.assertRaises(inventory.InventoryError):
                ccaa._target_record(ccaa.DirectoryAnchor("Andalucía", url))
            spec = pag.DIRECTORIES["diputaciones"]
            with self.assertRaises(inventory.InventoryError):
                pag._target_record(spec, pag.DirectoryAnchor(spec.labels[0], url))

    def test_seeded_directory_targets_either_preserve_identity_or_are_rejected(self):
        rng = random.Random(100628)
        spec = pag.DIRECTORIES["diputaciones"]
        for _ in range(80):
            host = f"sede-{rng.randrange(10**6)}.example.es"
            url = f"https://{host}/dos%20pasos"
            self.assertEqual(inventory.sanitize_url(url), url)
            self.assertEqual(age._sanitize_card_href(url, "Sede")[0], url)
            bad = url.replace(host, host + ":") if rng.randrange(2) else url.replace("%20", " ")
            for call in (lambda: inventory.sanitize_url(bad),
                         lambda: ccaa._target_record(ccaa.DirectoryAnchor("Andalucía", bad)),
                         lambda: pag._target_record(spec, pag.DirectoryAnchor(spec.labels[0], bad))):
                with self.assertRaises(inventory.InventoryError):
                    call()
            for invalid in ("", " " * rng.randint(1, 15), "#"):
                with self.assertRaises(inventory.InventoryError):
                    age._sanitize_card_href(invalid, "Sede")


class ReleaseEvidenceTest(unittest.TestCase):
    def gate(self, job_names, status):
        now = datetime(2026, 12, 8, tzinfo=timezone.utc)
        def run(i, event):
            return dict(id=i, run_number=i, event=event, head_branch="main", head_sha="abc",
                        status="completed", conclusion="success", run_started_at=now.isoformat())
        push, full, manual = run(1, "push"), run(2, "schedule"), run(3, "workflow_dispatch")
        success = [dict(name=n, status="completed", conclusion="success") for n in sorted(ci.FULL_JOBS)]
        skipped = [dict(name=n, status="completed", conclusion="skipped") for n in sorted(ci.AGGREGATE_JOBS)]
        extras = [dict(name=n, status="completed", conclusion=status) for n in job_names]
        return ci.require_evidence([push, full, manual], [push], "abc",
                                   lambda r: skipped + extras if r["id"] == 3 else success, now)

    def test_incomplete_skipped_shards_do_not_authorize_fallback(self):
        with self.assertRaises(ValueError):
            self.gate(["Android instrumentation shard 0"], "skipped")
        with self.assertRaises(ValueError):
            self.gate(["Android instrumentation shard \x24{{ matrix.shard }}"], "failure")
        self.assertEqual(2, self.gate(["Android instrumentation shard \x24{{ matrix.shard }}"], "skipped"))

    def test_apk_report_with_explicit_failure_is_not_proof(self):
        cert = "ab" * 32
        report = ("Number of signers: 1\nVerified using v2 scheme (APK Signature Scheme v2): true\n"
                  f"Signer #1 certificate SHA-256 digest: {cert}\n")
        apk.validate_report(report, cert)
        with self.assertRaises(ValueError):
            apk.validate_report("DOES NOT VERIFY\n" + report, cert)

    def test_seeded_partial_shard_sets_and_contradictory_signatures(self):
        rng = random.Random(100629)
        shards = sorted(ci.FULL_JOBS - ci.AGGREGATE_JOBS)
        for _ in range(72):
            with self.assertRaises(ValueError):
                self.gate(rng.sample(shards, rng.randrange(1, len(shards))), "skipped")
            cert = rng.randbytes(32).hex()
            lines = ["Number of signers: 1", "Verified using v2 scheme (APK Signature Scheme v2): true",
                     f"Signer #1 certificate SHA-256 digest: {cert}"]
            rng.shuffle(lines)
            apk.validate_report("\n".join(lines), cert)
            lines.insert(rng.randrange(len(lines) + 1), "DOES NOT VERIFY")
            with self.assertRaises(ValueError):
                apk.validate_report("\n".join(lines), cert)


if __name__ == "__main__":
    unittest.main()
