#!/usr/bin/env python3
"""Reproducibility and single-source checks for the bundled public portal catalog."""

from __future__ import annotations

import importlib.util
import hashlib
from datetime import datetime, timedelta, timezone
import json
import subprocess
import sys
from pathlib import Path
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[2]
GENERATOR_PATH = ROOT / "tools" / "generate_public_portal_catalog.py"
SOURCE = ROOT / "docs" / "compatibility" / "all-spanish-public-portals-inventory.md"
SITE_PROFILES = ROOT / "config" / "site_profiles_v1.json"
OLD_RAW_SITE_PROFILES = (
    ROOT / "app" / "src" / "main" / "res" / "raw" / "site_profiles_v1.json"
)
REGISTRY_SOURCE = (
    ROOT
    / "app"
    / "src"
    / "main"
    / "java"
    / "dev"
    / "junta"
    / "firmamobile"
    / "profile"
    / "SiteProfileRegistry.kt"
)
OUTPUT = ROOT / "app" / "src" / "main" / "res" / "raw" / "public_portal_catalog_v1.json"

SPEC = importlib.util.spec_from_file_location("public_catalog_generator", GENERATOR_PATH)
if SPEC is None or SPEC.loader is None:
    raise RuntimeError("catalog generator could not be loaded")
GENERATOR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(GENERATOR)


class PublicPortalCatalogGeneratorTest(unittest.TestCase):
    def test_reviewed_origin_shares_do_not_change_the_public_projection(self) -> None:
        data = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))
        data["reviewedOriginShares"] = []
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "profiles.json"
            source.write_text(json.dumps(data), encoding="utf-8")
            self.assertEqual(GENERATOR.generate(SOURCE, SITE_PROFILES), GENERATOR.generate(SOURCE, source))

    def test_last_verified_on_rejects_invalid_profile_dates(self) -> None:
        tomorrow = (datetime.now(timezone.utc).date() + timedelta(days=1)).isoformat()
        for value in (None, 42, "", "2026-7-21", "2026-02-30", "20260721",
                      "2026-07-21T00:00:00Z", " 2026-07-21", "0000-01-01", tomorrow):
            with self.subTest(value=value), tempfile.TemporaryDirectory() as directory:
                data = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))
                profile = next(p for p in data["profiles"] if p["compatibilityStatus"] == "VERIFIED_E2E")
                profile["lastVerifiedOn"] = value
                source = Path(directory) / "profiles.json"
                source.write_text(json.dumps(data), encoding="utf-8")
                with self.assertRaises(ValueError):
                    GENERATOR.generate(SOURCE, source)

    def test_last_verified_on_requires_verified_e2e(self) -> None:
        for status in ("EXPERIMENTAL", "VERIFIED_CONTRACT"):
            with self.subTest(status=status), tempfile.TemporaryDirectory() as directory:
                data = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))
                profile = next(p for p in data["profiles"] if p["compatibilityStatus"] == status)
                profile["lastVerifiedOn"] = "2026-07-21"
                source = Path(directory) / "profiles.json"
                source.write_text(json.dumps(data), encoding="utf-8")
                with self.assertRaises(ValueError):
                    GENERATOR.generate(SOURCE, source)

    def test_last_verified_on_accepts_missing_leap_day_and_today(self) -> None:
        today = datetime.now(timezone.utc).date().isoformat()
        for value in (None, "2024-02-29", today):
            with self.subTest(value=value), tempfile.TemporaryDirectory() as directory:
                data = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))
                for profile in data["profiles"]:
                    profile.pop("lastVerifiedOn", None)
                profile = next(p for p in data["profiles"] if p["compatibilityStatus"] == "VERIFIED_E2E")
                if value is not None:
                    profile["lastVerifiedOn"] = value
                source = Path(directory) / "profiles.json"
                source.write_text(json.dumps(data), encoding="utf-8")
                self.assertTrue(GENERATOR.generate(SOURCE, source)["entries"])

    def test_fondos_europeos_public_sede_binds_exact_qa_navigation(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0039")
        self.assertEqual("fondos-europeos-sede-public-home", target["profileId"])
        self.assertEqual("https://sedefondoscomunitarios.gob.es/", target["entryUrl"])
        self.assertEqual("https://webpub2.igae.hacienda.gob.es/accesoremoto/frmExecAPP.aspx?code=SIRIOWS&ta=ANO", target["launchUrl"])
        self.assertEqual("CLIENT_TLS_AUTH", target["protocolFamily"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])

    def test_cnmv_public_sede_binds_exact_qa_navigation_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0033")
        self.assertEqual("cnmv-sede-public-home", target["profileId"])
        self.assertEqual("https://sede.cnmv.gob.es/sedecnmv/sedeelectronica.aspx", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CNMV_PUBLIC_SEDE_NAVIGATION", target["protocolFamily"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
    def test_boe_public_sede_profile_binds_stable_qa_home_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        boe = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0026")
        self.assertEqual("age-agencia-estatal-del-boletin-oficial-del-estado-boe", boe["portalId"])
        self.assertEqual("boe-sede-public-home", boe["profileId"])
        self.assertEqual("https://www.boe.es/informacion/index.php", boe["entryUrl"])
        self.assertEqual("https://extranet.boe.es/anuncios/", boe["launchUrl"])
        self.assertEqual("CLIENT_TLS_AUTH", boe["protocolFamily"])
        self.assertEqual("E2E_PENDING", boe["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", boe["inventoryStatus"])
        self.assertEqual("REVIEWED", boe["discoveryState"])
        self.assertEqual("2026-11-08", boe["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], boe["observedMechanisms"])
        self.assertEqual([], boe["observedSignatureFormats"])
        self.assertIn("qa_only", boe["limitations"].lower())

    def test_cnmc_general_submission_page_binds_qa_navigation_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0032")
        self.assertEqual("age-comision-nacional-de-los-mercados-y-la-competencia-cnmc", target["portalId"])
        self.assertEqual("cnmc-remision-solicitudes-public", target["profileId"])
        self.assertEqual("https://sede.cnmc.gob.es/tramites/general/remision-de-solicitudes-escritos-y-comunicaciones", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CNMC_PUBLIC_PROCEDURE_NAVIGATION", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("tramites.cnmc.gob.es", target["limitations"].lower())
    def test_ciudad_real_registro_telematico_binds_exact_public_boundary(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0150")
        self.assertEqual("diputacion-ciudad-real-portal", target["portalId"])
        self.assertEqual("diputacion-ciudad-real-registro-telematico", target["profileId"])
        self.assertEqual("https://sede.dipucr.es/iniciaTramite/20", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("SIGEM_CLAVE_NONSTANDARD_PORT_HANDOFF", target["protocolFamily"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("4443", target["limitations"])
        self.assertIn("qa", target["limitations"].lower())

    def test_aecid_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        aecid = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0022")
        self.assertEqual("age-agencia-espanola-de-cooperacion-internacional-para-el-desarrollo-aecid", aecid["portalId"])
        self.assertEqual("reg-age-redsara", aecid["profileId"])
        self.assertEqual("https://www.aecid.gob.es/registro-de-solicitud", aecid["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", aecid["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", aecid["protocolFamily"])
        self.assertEqual("E2E_PENDING", aecid["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", aecid["inventoryStatus"])
        self.assertEqual("REVIEWED", aecid["discoveryState"])
        self.assertEqual("2026-08-23", aecid["reviewedOn"])
        self.assertEqual([], aecid["observedMechanisms"])
        self.assertEqual([], aecid["observedSignatureFormats"])
        self.assertIn("reg-age", aecid["limitations"].lower())
        self.assertIn("qa", aecid["limitations"].lower())

    def test_puertos_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        puertos = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-puertos-del-estado"
        )
        self.assertEqual("ES-PUB-0085", puertos["inventoryId"])
        self.assertEqual("reg-age-redsara", puertos["profileId"])
        self.assertEqual(
            "https://puertos.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General",
            puertos["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", puertos["launchUrl"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", puertos["inventoryStatus"])
        self.assertEqual("E2E_PENDING", puertos["catalogStatus"])
        self.assertEqual([], puertos["observedMechanisms"])
        self.assertEqual([], puertos["observedSignatureFormats"])

    def test_girona_profile_binds_the_current_public_etram_navigation(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        girona = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-girona-portal"
        )
        self.assertEqual("ES-PUB-0154", girona["inventoryId"])
        self.assertEqual("diputacion-girona-instancia-generica", girona["profileId"])
        self.assertEqual(
            "https://seu-e.cat/tramits/8001760009/instancia-generica",
            girona["entryUrl"],
        )
        self.assertEqual("AOC_ETRAM_PUBLIC_NAVIGATION", girona["protocolFamily"])
        self.assertEqual(
            ["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"],
            girona["observedMechanisms"],
        )
        self.assertEqual([], girona["observedSignatureFormats"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", girona["inventoryStatus"])
        self.assertEqual("E2E_PENDING", girona["catalogStatus"])
        self.assertEqual("2026-08-21", girona["reviewedOn"])

    def test_formentera_profile_binds_exact_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        formentera = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "formentera-sede-electronica"
        )

        self.assertEqual("formentera-sede-electronica", formentera["profileId"])
        self.assertEqual("ES-PUB-0124", formentera["inventoryId"])
        self.assertEqual("https://ovac.conselldeformentera.cat/", formentera["entryUrl"])
        self.assertNotIn("launchUrl", formentera)
        self.assertEqual("ABSIS_OVAC_PUBLIC_NAVIGATION", formentera["protocolFamily"])
        self.assertEqual("E2E_PENDING", formentera["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", formentera["inventoryStatus"])
        self.assertEqual("2026-08-16", formentera["reviewedOn"])
        self.assertIn("CERTIFICATE_ACCESS", formentera["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", formentera["observedMechanisms"])
        self.assertEqual([], formentera["observedSignatureFormats"])

    def test_iac_profile_binds_exact_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        iac = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-instituto-de-astrofisica-de-canarias-iac"
        )

        self.assertEqual("iac-sede-public-navigation", iac["profileId"])
        self.assertEqual("ES-PUB-0050", iac["inventoryId"])
        self.assertEqual("https://iac.sede.gob.es/", iac["entryUrl"])
        self.assertNotIn("launchUrl", iac)
        self.assertEqual("AGE_PUBLIC_SEDE_NAVIGATION", iac["protocolFamily"])
        self.assertEqual("E2E_PENDING", iac["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", iac["inventoryStatus"])
        self.assertEqual("REVIEWED", iac["discoveryState"])
        self.assertEqual("2026-08-25", iac["reviewedOn"])
        self.assertEqual([], iac["observedMechanisms"])
        self.assertEqual([], iac["observedSignatureFormats"])
        self.assertIn("qa-only", iac["limitations"].lower())
        self.assertIn("e2e", iac["limitations"].lower())

    def test_icac_profile_binds_exact_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        icac = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-instituto-de-contabilidad-y-auditoria-de-cuentas-icac"
        )

        self.assertEqual("icac-sede-public-navigation", icac["profileId"])
        self.assertEqual("ES-PUB-0051", icac["inventoryId"])
        self.assertEqual("https://icac.sede.gob.es/", icac["entryUrl"])
        self.assertNotIn("launchUrl", icac)
        self.assertEqual("AGE_PUBLIC_SEDE_NAVIGATION", icac["protocolFamily"])
        self.assertEqual("E2E_PENDING", icac["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", icac["inventoryStatus"])
        self.assertEqual("REVIEWED", icac["discoveryState"])
        self.assertEqual("2026-08-25", icac["reviewedOn"])
        self.assertEqual([], icac["observedMechanisms"])
        self.assertEqual([], icac["observedSignatureFormats"])
        self.assertIn("qa-only", icac["limitations"].lower())
        self.assertIn("e2e", icac["limitations"].lower())

    def test_itj_profile_binds_exact_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        itj = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-instituto-para-la-transicion-justa-itj"
        )

        self.assertEqual("itj-sede-public-navigation", itj["profileId"])
        self.assertEqual("ES-PUB-0057", itj["inventoryId"])
        self.assertEqual("https://sede.transicionjusta.gob.es/", itj["entryUrl"])
        self.assertNotIn("launchUrl", itj)
        self.assertEqual("AGE_PUBLIC_SEDE_NAVIGATION", itj["protocolFamily"])
        self.assertEqual("E2E_PENDING", itj["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", itj["inventoryStatus"])
        self.assertEqual("REVIEWED", itj["discoveryState"])
        self.assertEqual("2026-08-25", itj["reviewedOn"])
        self.assertEqual([], itj["observedMechanisms"])
        self.assertEqual([], itj["observedSignatureFormats"])
        self.assertIn("qa-only", itj["limitations"].lower())
        self.assertIn("e2e", itj["limitations"].lower())

    def test_red_es_profile_binds_exact_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        red_es = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-red-es"
        )

        self.assertEqual("red-es-sede-public-navigation", red_es["profileId"])
        self.assertEqual("ES-PUB-0086", red_es["inventoryId"])
        self.assertEqual("https://sede.red.gob.es/", red_es["entryUrl"])
        self.assertNotIn("launchUrl", red_es)
        self.assertEqual("AGE_PUBLIC_SEDE_NAVIGATION", red_es["protocolFamily"])
        self.assertEqual("E2E_PENDING", red_es["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", red_es["inventoryStatus"])
        self.assertEqual("REVIEWED", red_es["discoveryState"])
        self.assertEqual("2026-08-25", red_es["reviewedOn"])
        self.assertEqual([], red_es["observedMechanisms"])
        self.assertEqual([], red_es["observedSignatureFormats"])
        self.assertIn("qa-only", red_es["limitations"].lower())
        self.assertIn("e2e", red_es["limitations"].lower())

    def test_formentera_institutional_profile_binds_separate_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        institutional = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "formentera-portal-institucional"
        )

        self.assertEqual("formentera-portal-institucional-navigation", institutional["profileId"])
        self.assertEqual("ES-PUB-0123", institutional["inventoryId"])
        self.assertEqual(
            "https://www.consellinsulardeformentera.cat/",
            institutional["entryUrl"],
        )
        self.assertNotIn("launchUrl", institutional)
        self.assertEqual("FORMENTERA_PUBLIC_PORTAL_NAVIGATION", institutional["protocolFamily"])
        self.assertEqual("E2E_PENDING", institutional["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", institutional["inventoryStatus"])
        self.assertEqual("REVIEWED", institutional["discoveryState"])
        self.assertEqual("2026-08-25", institutional["reviewedOn"])
        self.assertEqual([], institutional["observedMechanisms"])
        self.assertEqual([], institutional["observedSignatureFormats"])
        self.assertIn("qa-only", institutional["limitations"].lower())
        self.assertIn("e2e", institutional["limitations"].lower())
        self.assertIn("ovac", institutional["limitations"].lower())

    def test_ico_profile_binds_exact_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        ico = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-instituto-de-credito-oficial-ico"
        )

        self.assertEqual("ico-sede-public-navigation", ico["profileId"])
        self.assertEqual("ES-PUB-0052", ico["inventoryId"])
        self.assertEqual("https://sedeico.gob.es/web/sedeico", ico["entryUrl"])
        self.assertNotIn("launchUrl", ico)
        self.assertEqual("AGE_PUBLIC_SEDE_NAVIGATION", ico["protocolFamily"])
        self.assertEqual("E2E_PENDING", ico["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", ico["inventoryStatus"])
        self.assertEqual("REVIEWED", ico["discoveryState"])
        self.assertEqual("2026-08-25", ico["reviewedOn"])
        self.assertEqual([], ico["observedMechanisms"])
        self.assertEqual([], ico["observedSignatureFormats"])
        self.assertIn("same-origin", ico["limitations"].lower())
        self.assertIn("e2e", ico["limitations"].lower())

    def test_el_hierro_profile_binds_session_backed_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        el_hierro = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "el-hierro-sede-electronica"
        )

        self.assertEqual("el-hierro-sede-public-navigation", el_hierro["profileId"])
        self.assertEqual("ES-PUB-0126", el_hierro["inventoryId"])
        self.assertEqual("https://elhierro.sedelectronica.es/info.0", el_hierro["entryUrl"])
        self.assertNotIn("launchUrl", el_hierro)
        self.assertEqual("INSULAR_SEDE_PUBLIC_NAVIGATION", el_hierro["protocolFamily"])
        self.assertEqual("E2E_PENDING", el_hierro["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", el_hierro["inventoryStatus"])
        self.assertEqual("REVIEWED", el_hierro["discoveryState"])
        self.assertEqual("2026-08-25", el_hierro["reviewedOn"])
        self.assertEqual([], el_hierro["observedMechanisms"])
        self.assertEqual([], el_hierro["observedSignatureFormats"])
        self.assertIn("qa-only", el_hierro["limitations"].lower())
        self.assertIn("handshake", el_hierro["limitations"].lower())
        self.assertIn("e2e", el_hierro["limitations"].lower())

    def test_la_gomera_profile_binds_session_backed_pending_qa_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        la_gomera = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "la-gomera-sede-electronica"
        )

        self.assertEqual("la-gomera-sede-public-navigation", la_gomera["profileId"])
        self.assertEqual("ES-PUB-0132", la_gomera["inventoryId"])
        self.assertEqual("https://lagomera.sedelectronica.es/info.0", la_gomera["entryUrl"])
        self.assertNotIn("launchUrl", la_gomera)
        self.assertEqual("INSULAR_SEDE_PUBLIC_NAVIGATION", la_gomera["protocolFamily"])
        self.assertEqual("E2E_PENDING", la_gomera["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", la_gomera["inventoryStatus"])
        self.assertEqual("REVIEWED", la_gomera["discoveryState"])
        self.assertEqual("2026-08-25", la_gomera["reviewedOn"])
        self.assertEqual([], la_gomera["observedMechanisms"])
        self.assertEqual([], la_gomera["observedSignatureFormats"])
        self.assertIn("qa-only", la_gomera["limitations"].lower())
        self.assertIn("handshake", la_gomera["limitations"].lower())
        self.assertIn("e2e", la_gomera["limitations"].lower())

    def test_lanzarote_profile_binds_redirect_and_session_backed_pending_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        lanzarote = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "lanzarote-sede-electronica"
        )

        self.assertEqual("lanzarote-sede-public-navigation", lanzarote["profileId"])
        self.assertEqual("ES-PUB-0136", lanzarote["inventoryId"])
        self.assertEqual(
            "https://cabildodelanzarote.sedelectronica.es/info.0",
            lanzarote["entryUrl"],
        )
        self.assertNotIn("launchUrl", lanzarote)
        self.assertEqual("INSULAR_SEDE_PUBLIC_NAVIGATION", lanzarote["protocolFamily"])
        self.assertEqual("E2E_PENDING", lanzarote["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", lanzarote["inventoryStatus"])
        self.assertEqual("REVIEWED", lanzarote["discoveryState"])
        self.assertEqual("2026-08-25", lanzarote["reviewedOn"])
        self.assertEqual([], lanzarote["observedMechanisms"])
        self.assertEqual([], lanzarote["observedSignatureFormats"])
        self.assertIn("qa-only", lanzarote["limitations"].lower())
        self.assertIn("handshake", lanzarote["limitations"].lower())
        self.assertIn("e2e", lanzarote["limitations"].lower())

    def test_zamora_profile_binds_exact_session_backed_pending_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        zamora = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-zamora-sede"
        )

        self.assertEqual("zamora-sede-public-navigation", zamora["profileId"])
        self.assertEqual("ES-PUB-0177", zamora["inventoryId"])
        self.assertEqual(
            "https://diputaciondezamora.sedelectronica.es/info.0",
            zamora["entryUrl"],
        )
        self.assertNotIn("launchUrl", zamora)
        self.assertEqual("PROVINCIAL_SEDE_PUBLIC_NAVIGATION", zamora["protocolFamily"])
        self.assertEqual("E2E_PENDING", zamora["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", zamora["inventoryStatus"])
        self.assertEqual("REVIEWED", zamora["discoveryState"])
        self.assertEqual("2026-08-25", zamora["reviewedOn"])
        self.assertEqual(
            ["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"],
            zamora["observedMechanisms"],
        )
        self.assertEqual([], zamora["observedSignatureFormats"])
        self.assertIn("qa-only", zamora["limitations"].lower())
        self.assertIn("handshake", zamora["limitations"].lower())
        self.assertIn("e2e", zamora["limitations"].lower())

    def test_zaragoza_profile_binds_exact_session_backed_pending_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        zaragoza = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-zaragoza-sede"
        )

        self.assertEqual("zaragoza-sede-public-navigation", zaragoza["profileId"])
        self.assertEqual("ES-PUB-0178", zaragoza["inventoryId"])
        self.assertEqual("https://dpz.sedelectronica.es/info.0", zaragoza["entryUrl"])
        self.assertNotIn("launchUrl", zaragoza)
        self.assertEqual("PROVINCIAL_SEDE_PUBLIC_NAVIGATION", zaragoza["protocolFamily"])
        self.assertEqual("E2E_PENDING", zaragoza["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", zaragoza["inventoryStatus"])
        self.assertEqual("REVIEWED", zaragoza["discoveryState"])
        self.assertEqual("2026-08-25", zaragoza["reviewedOn"])
        self.assertEqual(
            ["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"],
            zaragoza["observedMechanisms"],
        )
        self.assertEqual([], zaragoza["observedSignatureFormats"])
        self.assertIn("qa-only", zaragoza["limitations"].lower())
        self.assertIn("handshake", zaragoza["limitations"].lower())
        self.assertIn("e2e", zaragoza["limitations"].lower())

    def test_imserso_profile_binds_exact_pending_public_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        imserso = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-instituto-de-mayores-y-servicios-sociales-imserso"
        )

        self.assertEqual("imserso-sede-public-navigation", imserso["profileId"])
        self.assertEqual("ES-PUB-0053", imserso["inventoryId"])
        self.assertEqual("https://sede.imserso.gob.es/inicio", imserso["entryUrl"])
        self.assertEqual("https://sede.imserso.gob.es/sedecdi?locale=es&action=consulta&representante=no&aut=si", imserso["launchUrl"])
        self.assertEqual("CLIENT_TLS_AUTH", imserso["protocolFamily"])
        self.assertEqual("E2E_PENDING", imserso["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", imserso["inventoryStatus"])
        self.assertEqual("REVIEWED", imserso["discoveryState"])
        self.assertEqual("2026-11-08", imserso["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], imserso["observedMechanisms"])
        self.assertEqual([], imserso["observedSignatureFormats"])

    def test_ine_profile_binds_exact_pending_public_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        ine = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-instituto-nacional-de-estadistica-ine"
        )

        self.assertEqual("ine-sede-public-navigation", ine["profileId"])
        self.assertEqual("ES-PUB-0056", ine["inventoryId"])
        self.assertEqual("https://sede.ine.gob.es/es/index.htm", ine["entryUrl"])
        self.assertNotIn("launchUrl", ine)
        self.assertEqual("CLIENT_TLS_AUTH", ine["protocolFamily"])
        self.assertEqual("E2E_PENDING", ine["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", ine["inventoryStatus"])
        self.assertEqual("REVIEWED", ine["discoveryState"])
        self.assertEqual("2026-11-08", ine["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], ine["observedMechanisms"])
        self.assertEqual([], ine["observedSignatureFormats"])

    def test_seguridad_social_autofirma_profile_binds_external_android_handoff_without_local_sign_claim(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0005"
        )

        self.assertEqual("seguridad-social-sede", target["portalId"])
        self.assertEqual("seguridad-social-sede-autofirma", target["profileId"])
        self.assertEqual(
            "https://sede.seg-social.gob.es/wps/portal/sede/sede/Inicio/RegistroElectronicoApod/NREASS_3?changeLanguage=es",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("SEDESS_EXTERNAL_AUTOFIRMA_ANDROID_HANDOFF", target["protocolFamily"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual(["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("dev.junta.firmamobile", target["limitations"])
        self.assertIn("es.gob.afirma", target["limitations"])
        self.assertIn("sin capability sign", target["limitations"].lower())

    def test_isfas_profile_binds_exact_pending_public_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        isfas = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-instituto-social-de-las-fuerzas-armadas-isfas"
        )

        self.assertEqual("isfas-sede-public-navigation", isfas["profileId"])
        self.assertEqual("ES-PUB-0058", isfas["inventoryId"])
        self.assertEqual("https://sede.isfas.gob.es/", isfas["entryUrl"])
        self.assertNotIn("launchUrl", isfas)
        self.assertEqual("AGE_PUBLIC_SEDE_NAVIGATION", isfas["protocolFamily"])
        self.assertEqual("E2E_PENDING", isfas["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", isfas["inventoryStatus"])
        self.assertEqual("REVIEWED", isfas["discoveryState"])
        self.assertEqual("2026-08-25", isfas["reviewedOn"])
        self.assertEqual([], isfas["observedMechanisms"])
        self.assertEqual([], isfas["observedSignatureFormats"])
        self.assertIn("qa-only", isfas["limitations"].lower())
        self.assertIn("e2e", isfas["limitations"].lower())

    def test_madrid_gestiona2_profile_binds_exact_pending_public_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        madrid = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0013"
        )

        self.assertEqual("comunidad-madrid-gestiona2-public-navigation", madrid["profileId"])
        self.assertEqual("comunidad-madrid-gestiona2", madrid["portalId"])
        self.assertEqual(
            "https://gestiona2.comunidad.madrid/gpse_solicitud/accesos.jsf?numref=2094",
            madrid["entryUrl"],
        )
        self.assertNotIn("launchUrl", madrid)
        self.assertEqual("MADRID_GESTIONA2_PUBLIC_NAVIGATION", madrid["protocolFamily"])
        self.assertEqual("E2E_PENDING", madrid["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", madrid["inventoryStatus"])
        self.assertEqual("REVIEWED", madrid["discoveryState"])
        self.assertEqual("2026-08-25", madrid["reviewedOn"])
        self.assertEqual(
            ["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"],
            madrid["observedMechanisms"],
        )
        self.assertEqual([], madrid["observedSignatureFormats"])
        self.assertIn("móvil", madrid["limitations"].lower())
        self.assertIn("qa-only", madrid["limitations"].lower())

    def test_soria_profile_binds_exact_pending_public_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        soria = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0171"
        )

        self.assertEqual("diputacion-soria-sede-client-auth", soria["profileId"])
        self.assertEqual("diputacion-soria-sede", soria["portalId"])
        self.assertEqual(
            "https://portaltramitador.dipsoria.es/web/inicioWebc.do?opcion=cargar&redirige=L2NhcmdhTWVudVdlYi5kbz9vcGNpb249bm9yZWc%3D&entidad=SORIA&idioma=1",
            soria["entryUrl"],
        )
        self.assertNotIn("launchUrl", soria)
        self.assertEqual("CLIENT_TLS_AUTH", soria["protocolFamily"])
        self.assertEqual("E2E_PENDING", soria["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", soria["inventoryStatus"])
        self.assertEqual("REVIEWED", soria["discoveryState"])
        self.assertEqual("2026-08-25", soria["reviewedOn"])
        self.assertEqual(
            ["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH", "ELECTRONIC_SIGNATURE"],
            soria["observedMechanisms"],
        )
        self.assertEqual([], soria["observedSignatureFormats"])
        self.assertIn("qa-only", soria["limitations"].lower())
        self.assertIn("e2e", soria["limitations"].lower())

    def test_ciencia_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        ciencia = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-ciencia-innovacion-y-universidades"
        )

        self.assertEqual("reg-age-redsara", ciencia["profileId"])
        self.assertEqual("https://ciencia.sede.gob.es/", ciencia["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", ciencia["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", ciencia["protocolFamily"])
        self.assertEqual("E2E_PENDING", ciencia["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", ciencia["inventoryStatus"])
        self.assertEqual("REVIEWED", ciencia["discoveryState"])
        self.assertEqual("2026-08-17", ciencia["reviewedOn"])
        self.assertEqual([], ciencia["observedMechanisms"])
        self.assertEqual([], ciencia["observedSignatureFormats"])
        self.assertIn("reg-age", ciencia["limitations"].lower())
        self.assertIn("qa", ciencia["limitations"].lower())
        self.assertIn("e2e", ciencia["limitations"].lower())

    def test_new_citizen_portals_are_public_only_and_searchable(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entries = {entry["portalId"]: entry for entry in catalog["entries"]}
        expected = {
            "age-mi-carpeta-ciudadana": ("ES", "https://carpetaciudadana.gob.es/"),
            "age-muface-sede": ("ES", "https://sede.muface.gob.es/"),
            "age-sepe-sede-directa": ("ES", "https://sede.sepe.gob.es/"),
            "age-clave-portal": ("ES", "https://clave.gob.es/"),
            "murcia-sede-general": ("ES-MC", "https://sede.carm.es/"),
            "navarra-sede-general": ("ES-NC", "https://www.navarra.es/es/tramites"),
            "la-rioja-oficina-general": ("ES-RI", "https://web.larioja.org/oficina-electronica/"),
            "ceuta-sede-general": ("ES-CE", "https://sede.ceuta.es/"),
            "melilla-sede-general": ("ES-ML", "https://sede.melilla.es/"),
            "asturias-miprincipado-general": ("ES-AS", "https://miprincipado.asturias.es/"),
        }
        for key, (region, url) in expected.items():
            entry = entries[key]
            self.assertEqual((region, url), (entry["regionCode"], entry["entryUrl"]))
            self.assertEqual("CATALOGED", entry["catalogStatus"])
            self.assertEqual("BROWSE_ONLY", entry["inventoryStatus"])
            self.assertIsNone(entry["profileId"])
            self.assertNotIn("launchUrl", entry)
            self.assertEqual([], entry["observedMechanisms"])
            self.assertEqual([], entry["observedSignatureFormats"])
        self.assertEqual(set(expected), {key for key, entry in entries.items() if entry["profileId"] is None})
        self.assertEqual("ES-CB", entries["cantabria-sede"]["regionCode"])

    def test_generator_check_is_read_only_and_detects_stale_output(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "catalog.json"
            command = [sys.executable, str(GENERATOR_PATH), "--source", str(SOURCE),
                       "--profiles", str(SITE_PROFILES), "--output", str(output)]
            self.assertEqual(0, subprocess.run(command, capture_output=True).returncode)
            self.assertEqual(0, subprocess.run(command + ["--check"], capture_output=True).returncode)
            output.write_bytes(b"stale")
            self.assertNotEqual(0, subprocess.run(command + ["--check"], capture_output=True).returncode)
            self.assertEqual(b"stale", output.read_bytes())

    def test_committed_resource_is_byte_for_byte_reproducible(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        generated = json.dumps(
            catalog,
            ensure_ascii=False,
            indent=2,
            sort_keys=False,
        ) + "\n"

        self.assertEqual(2, catalog["schemaVersion"])
        self.assertEqual(2, catalog["catalogVersion"])
        self.assertEqual(OUTPUT.read_text(encoding="utf-8"), generated)
        inventory_count = sum(entry["inventoryId"] is not None for entry in catalog["entries"])
        self.assertGreaterEqual(inventory_count, GENERATOR.MIN_INVENTORY_RECORDS)
        self.assertEqual(inventory_count, len(catalog["entries"]))
        profile_count = len(json.loads(SITE_PROFILES.read_text(encoding="utf-8"))["profiles"])
        bound_profile_ids = {
            entry["profileId"] for entry in catalog["entries"] if entry["profileId"] is not None
        }
        self.assertEqual(profile_count, len(bound_profile_ids))
        self.assertGreaterEqual(
            sum(entry["profileId"] is not None for entry in catalog["entries"]),
            profile_count,
        )
        valid_region_codes = {
            "ES", "ES-AN", "ES-AR", "ES-AS", "ES-CB", "ES-CL", "ES-CM",
            "ES-CN", "ES-CT", "ES-EX", "ES-GA", "ES-IB", "ES-MC", "ES-MD",
            "ES-NC", "ES-PV", "ES-RI", "ES-VC", "ES-CE", "ES-ML",
        }
        self.assertTrue(all(entry["regionCode"] in valid_region_codes for entry in catalog["entries"]))
        expected_overrides = {
            "ES-PUB-0015": "ES-CL",
            "ES-PUB-0016": "ES-AN",
            "ES-PUB-0017": "ES-MD",
            "ES-PUB-0018": "ES-AN",
            "ES-PUB-0020": "ES-AR",
            "ES-PUB-0092": "ES",
        }
        self.assertEqual(
            expected_overrides,
            {
                entry["inventoryId"]: entry["regionCode"]
                for entry in catalog["entries"]
                if entry["inventoryId"] in expected_overrides
            },
        )
        pag_reg = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-pag-reg"
        )
        self.assertEqual("reg-age-redsara", pag_reg["profileId"])
        self.assertEqual("https://reg.redsara.es/es/", pag_reg["launchUrl"])
        self.assertEqual("E2E_PENDING", pag_reg["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", pag_reg["inventoryStatus"])
        self.assertIn("reg-age", pag_reg["limitations"].lower())
        self.assertIn("qa", pag_reg["limitations"].lower())
        self.assertIn("e2e", pag_reg["limitations"].lower())

        archived_url, = GENERATOR.ARCHIVED_ENTRY_URLS
        historical = GENERATOR._records(SOURCE.read_text(encoding="utf-8"))
        self.assertIn(("ES-PUB-0066", archived_url), {(r["inventory_id"], r["entry_url"]) for r in historical})
        self.assertFalse(any(row["entryUrl"] == archived_url for row in catalog["entries"]))
        self.assertFalse(any(row["inventoryId"] == "ES-PUB-0066" for row in catalog["entries"]))
        self.assertEqual(
            {r["entry_url"] for r in historical} - {archived_url},
            {row["entryUrl"] for row in catalog["entries"]},
        )


        redsara = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-reg-redsara"
        )
        self.assertEqual("reg-age-redsara", redsara["profileId"])
        self.assertEqual("E2E_PENDING", redsara["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", redsara["inventoryStatus"])
        self.assertEqual("2026-07-30", redsara["reviewedOn"])
        self.assertIn("cl@ve", redsara["limitations"].lower())
        self.assertIn("administrativa", redsara["limitations"].lower())
        self.assertIn("xades", redsara["limitations"].lower())

        aemps = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-agencia-espanola-de-medicamentos-y-productos-sanitarios-aemps"
        )
        self.assertEqual("reg-age-redsara", aemps["profileId"])
        self.assertEqual("https://sede.aemps.gob.es/", aemps["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", aemps["launchUrl"])
        self.assertEqual("E2E_PENDING", aemps["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", aemps["inventoryStatus"])
        self.assertEqual("2026-08-17", aemps["reviewedOn"])
        self.assertEqual([], aemps["observedMechanisms"])
        self.assertEqual([], aemps["observedSignatureFormats"])
        self.assertIn("reg-age", aemps["limitations"].lower())
        self.assertIn("qa", aemps["limitations"].lower())
        self.assertIn("e2e", aemps["limitations"].lower())

        puertos = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-puertos-del-estado"
        )
        self.assertEqual("reg-age-redsara", puertos["profileId"])
        self.assertEqual(
            "https://puertos.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General",
            puertos["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", puertos["launchUrl"])
        self.assertEqual("E2E_PENDING", puertos["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", puertos["inventoryStatus"])
        self.assertEqual("2026-08-17", puertos["reviewedOn"])
        self.assertEqual([], puertos["observedMechanisms"])
        self.assertEqual([], puertos["observedSignatureFormats"])
        self.assertIn("reg-age", puertos["limitations"].lower())
        self.assertIn("qa", puertos["limitations"].lower())
        self.assertIn("e2e", puertos["limitations"].lower())

        uned = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-universidad-nacional-de-educacion-a-distancia-uned"
        )
        self.assertEqual("ES-PUB-0092", uned["inventoryId"])
        self.assertEqual("reg-age-redsara", uned["profileId"])
        self.assertEqual(
            "https://uned.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General",
            uned["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", uned["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", uned["protocolFamily"])
        self.assertEqual("E2E_PENDING", uned["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", uned["inventoryStatus"])
        self.assertEqual("REVIEWED", uned["discoveryState"])
        self.assertEqual("2026-08-17", uned["reviewedOn"])
        self.assertEqual([], uned["observedMechanisms"])
        self.assertEqual([], uned["observedSignatureFormats"])
        self.assertIn("reg-age", uned["limitations"].lower())
        self.assertIn("qa", uned["limitations"].lower())
        self.assertIn("e2e", uned["limitations"].lower())

        aeat = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "aeat-sede"
        )
        self.assertEqual("aeat-mis-datos-censales", aeat["profileId"])
        self.assertEqual("E2E_PENDING", aeat["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", aeat["inventoryStatus"])
        self.assertEqual("2026-07-31", aeat["reviewedOn"])
        self.assertIn("client tls", aeat["limitations"].lower())
        self.assertIn("qa", aeat["limitations"].lower())
        self.assertIn("e2e", aeat["limitations"].lower())
        self.assertNotIn("firma aceptada", aeat["limitations"].lower())

        ugr = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "ugr-sede"
        )
        self.assertEqual("ugr-certificado-login", ugr["profileId"])
        self.assertEqual("E2E_PENDING", ugr["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", ugr["inventoryStatus"])
        self.assertEqual("2026-08-09", ugr["reviewedOn"])
        self.assertIn("autoscript", ugr["protocolFamily"].lower())
        self.assertIn("cades", ugr["protocolFamily"].lower())
        self.assertIn("e2e", ugr["limitations"].lower())
        self.assertIn("storage", ugr["limitations"].lower())

        cdti = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-centro-para-el-desarrollo-tecnologico-industrial-cdti"
        )
        self.assertEqual("cdti-certificate-validation", cdti["profileId"])
        self.assertEqual("ES-PUB-0030", cdti["inventoryId"])
        self.assertEqual(
            "https://sede.cdti.gob.es/AreaPrivada/Expedientes/Common/Certificados/ValidarCertificado.aspx",
            cdti["entryUrl"],
        )
        self.assertNotIn("launchUrl", cdti)
        self.assertEqual("E2E_PENDING", cdti["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", cdti["inventoryStatus"])
        self.assertEqual("2026-08-16", cdti["reviewedOn"])
        self.assertIn("AUTOSCRIPT", cdti["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", cdti["observedMechanisms"])
        self.assertEqual(["XADES"], cdti["observedSignatureFormats"])
        self.assertIn("e2e", cdti["limitations"].lower())

        sevilla = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "sevilla-sede"
        )
        self.assertEqual("sevilla-atse-certificate-login", sevilla["profileId"])
        self.assertEqual(
            "https://www.sevilla.org/ovweb/ov-web-certificado/index.xhtml?modo=Contribuyente",
            sevilla["entryUrl"],
        )
        self.assertNotIn("launchUrl", sevilla)
        self.assertEqual("E2E_PENDING", sevilla["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", sevilla["inventoryStatus"])
        self.assertEqual("2026-08-11", sevilla["reviewedOn"])
        self.assertIn("AUTOSCRIPT", sevilla["observedMechanisms"])
        self.assertIn("XADES", sevilla["observedSignatureFormats"])
        self.assertIn("qa", sevilla["limitations"].lower())
        self.assertIn("e2e", sevilla["limitations"].lower())
        self.assertIn("authenticate", sevilla["limitations"].lower())

        us = next(entry for entry in catalog["entries"] if entry["portalId"] == "us-sede")
        self.assertEqual("reg-age-redsara", us["profileId"])
        self.assertEqual(
            "https://sede.us.es/oficina/tramites/acceso.do?entity=1098&proc=ISG_01",
            us["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", us["launchUrl"])
        self.assertEqual("E2E_PENDING", us["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", us["inventoryStatus"])
        self.assertEqual("2026-08-09", us["reviewedOn"])
        self.assertIn("reg-age", us["limitations"].lower())
        self.assertIn("e2e", us["limitations"].lower())

        cantabria = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "cantabria-registro-electronico-comun"
        )
        self.assertEqual("cantabria-rec-cert-login", cantabria["profileId"])
        self.assertEqual("E2E_PENDING", cantabria["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", cantabria["inventoryStatus"])
        self.assertEqual("2026-08-09", cantabria["reviewedOn"])
        self.assertIn("miniapplet", cantabria["protocolFamily"].lower())
        self.assertIn("cades", cantabria["protocolFamily"].lower())
        self.assertIn("e2e", cantabria["limitations"].lower())
        self.assertIn("qa", cantabria["limitations"].lower())

        aragon = next(entry for entry in catalog["entries"] if entry["portalId"] == "aragon-siraw")
        self.assertEqual("aragon-siraw", aragon["profileId"])
        self.assertEqual("E2E_VERIFIED", aragon["catalogStatus"])
        self.assertEqual("VERIFIED_E2E", aragon["inventoryStatus"])
        ofvirtual = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "junta-andalucia-ofvirtual"
        )
        self.assertEqual("junta-ofvirtual", ofvirtual["profileId"])
        self.assertEqual("E2E_VERIFIED", ofvirtual["catalogStatus"])
        self.assertEqual("VERIFIED_E2E", ofvirtual["inventoryStatus"])
        self.assertEqual("2026-07-29", ofvirtual["reviewedOn"])
        self.assertIn("portal real aceptó", ofvirtual["limitations"].lower())
        self.assertIn("login", ofvirtual["limitations"].lower())
        unizar = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "unizar-tramitador"
        )
        self.assertEqual("unizar-tramitador", unizar["profileId"])
        self.assertEqual("E2E_VERIFIED", unizar["catalogStatus"])
        self.assertEqual("VERIFIED_E2E", unizar["inventoryStatus"])
        self.assertEqual("2026-07-30", unizar["reviewedOn"])
        self.assertIn("portal real aceptó", unizar["limitations"].lower())
        self.assertIn("autenticación", unizar["limitations"].lower())
        self.assertEqual(
            hashlib.sha256(SOURCE.read_bytes()).hexdigest(),
            catalog["sourceRevision"],
        )

    def test_aragon_tramites_binds_exact_client_tls_qa_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(item for item in catalog["entries"] if item["inventoryId"] == "ES-PUB-0094")

        self.assertEqual("aragon-tramites-sede", entry["portalId"])
        self.assertEqual("aragon-solicitud-general-client-auth", entry["profileId"])
        self.assertEqual(
            "https://aplicaciones.aragon.es/tramitar/solicitud-general/identificacion",
            entry["entryUrl"],
        )
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("2026-08-19", entry["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", entry["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", entry["observedMechanisms"])
        self.assertEqual([], entry["observedSignatureFormats"])
        self.assertIn("qa-only", entry["limitations"].lower())

    def test_transportes_qys_xades_profile_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(
            item for item in catalog["entries"]
            if item["portalId"] == "age-ministerio-de-transportes-y-movilidad-sostenible"
        )

        self.assertEqual("ES-PUB-0075", entry["inventoryId"])
        self.assertEqual("transportes-qys-cert-login", entry["profileId"])
        self.assertEqual(
            "https://sede.transportes.gob.es/MFOM.genericprocedure.web/?id=7002",
            entry["entryUrl"],
        )
        self.assertNotIn("launchUrl", entry)
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("REVIEWED", entry["discoveryState"])
        self.assertEqual("2026-08-17", entry["reviewedOn"])
        self.assertIn("MINIAPPLET", entry["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", entry["observedMechanisms"])
        self.assertEqual(["XADES"], entry["observedSignatureFormats"])
        self.assertIn("e2e", entry["limitations"].lower())
        self.assertNotEqual("VERIFIED_E2E", entry["inventoryStatus"])

    def test_mites_certificate_login_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        mites = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-trabajo-y-economia-social"
        )

        self.assertEqual("mites-certificate-login", mites["profileId"])
        self.assertEqual("ES-PUB-0074", mites["inventoryId"])
        self.assertEqual("https://sede.mites.gob.es/", mites["entryUrl"])
        self.assertNotIn("launchUrl", mites)
        self.assertEqual("E2E_PENDING", mites["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", mites["inventoryStatus"])
        self.assertEqual("REVIEWED", mites["discoveryState"])
        self.assertEqual("2026-08-17", mites["reviewedOn"])
        self.assertIn("AUTOSCRIPT", mites["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", mites["observedMechanisms"])
        self.assertEqual(["CADES"], mites["observedSignatureFormats"])
        self.assertIn("e2e", mites["limitations"].lower())
        self.assertIn("qa", mites["limitations"].lower())
        self.assertNotEqual("VERIFIED_E2E", mites["inventoryStatus"])

    def test_melilla_batch_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        melilla = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "melilla-sede"
        )

        self.assertEqual("melilla-sede", melilla["profileId"])
        self.assertEqual("ES-PUB-0107", melilla["inventoryId"])
        self.assertEqual(
            "https://sede.melilla.es/sta/CarpetaPublic/doEvent?"
            "APP_CODE=STA&PAGE_CODE=CATALOGO&DETALLE=6269000018479610199999",
            melilla["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", melilla["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", melilla["inventoryStatus"])
        self.assertEqual("2026-08-11", melilla["reviewedOn"])
        self.assertIn("AUTOSCRIPT", melilla["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", melilla["observedMechanisms"])
        self.assertIn("CADES", melilla["observedSignatureFormats"])
        self.assertIn("e2e", melilla["limitations"].lower())
        self.assertIn("qa", melilla["limitations"].lower())
        self.assertNotIn("VERIFIED_E2E", melilla["inventoryStatus"])

    def test_extremadura_sta_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        extremadura = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "extremadura-tramites"
        )

        self.assertEqual("extremadura-tramites", extremadura["profileId"])
        self.assertEqual("ES-PUB-0109", extremadura["inventoryId"])
        self.assertEqual("https://tramites.juntaex.es/", extremadura["entryUrl"])
        self.assertEqual("E2E_PENDING", extremadura["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", extremadura["inventoryStatus"])
        self.assertEqual("2026-08-13", extremadura["reviewedOn"])
        self.assertIn("AUTOSCRIPT", extremadura["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", extremadura["observedMechanisms"])
        self.assertIn("CADES", extremadura["observedSignatureFormats"])
        self.assertIn("e2e", extremadura["limitations"].lower())
        self.assertIn("qa", extremadura["limitations"].lower())
        self.assertNotEqual("VERIFIED_E2E", extremadura["inventoryStatus"])

    def test_extremadura_legacy_sede_alias_binds_existing_qa_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        legacy = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "extremadura-sede-anterior"
        )

        self.assertEqual("extremadura-tramites", legacy["profileId"])
        self.assertEqual("ES-PUB-0110", legacy["inventoryId"])
        self.assertEqual("https://sede.juntaex.es/SEDE/", legacy["entryUrl"])
        self.assertEqual("https://tramites.juntaex.es/", legacy["launchUrl"])
        self.assertEqual("E2E_PENDING", legacy["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", legacy["inventoryStatus"])
        self.assertEqual("2026-08-18", legacy["reviewedOn"])
        self.assertNotEqual("VERIFIED_E2E", legacy["inventoryStatus"])

    def test_huesca_sta_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        huesca = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-huesca-portal"
        )

        self.assertEqual("diputacion-huesca-portal", huesca["profileId"])
        self.assertEqual("ES-PUB-0159", huesca["inventoryId"])
        self.assertEqual(
            "https://ovc24.dphuesca.es/sta/CarpetaPublic/doEvent?APP_CODE=STA&PAGE_CODE=OVC_HOME",
            huesca["entryUrl"],
        )
        self.assertNotIn("launchUrl", huesca)
        self.assertEqual("E2E_PENDING", huesca["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", huesca["inventoryStatus"])
        self.assertEqual("REVIEWED", huesca["discoveryState"])
        self.assertEqual("2026-08-16", huesca["reviewedOn"])
        self.assertIn("AUTOSCRIPT", huesca["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", huesca["observedMechanisms"])
        self.assertEqual(
            {"CADES", "PADES", "XADES"},
            set(huesca["observedSignatureFormats"]),
        )
        self.assertIn("e2e", huesca["limitations"].lower())
        self.assertIn("qa", huesca["limitations"].lower())
        self.assertNotEqual("VERIFIED_E2E", huesca["inventoryStatus"])

    def test_burgos_sta_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        burgos = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-burgos-portal"
        )

        self.assertEqual("diputacion-burgos-portal", burgos["profileId"])
        self.assertEqual("ES-PUB-0146", burgos["inventoryId"])
        self.assertEqual(
            "https://registro.diputaciondeburgos.es/sta/CarpetaPublic/doEvent?APP_CODE=STA&DETALLE=6269000968832920507194&PAGE_CODE=CATALOGO",
            burgos["entryUrl"],
        )
        self.assertNotIn("launchUrl", burgos)
        self.assertEqual("E2E_PENDING", burgos["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", burgos["inventoryStatus"])
        self.assertEqual("REVIEWED", burgos["discoveryState"])
        self.assertEqual("2026-08-16", burgos["reviewedOn"])
        self.assertIn("AUTOSCRIPT", burgos["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", burgos["observedMechanisms"])
        self.assertEqual(
            {"CADES", "PADES", "XADES"},
            set(burgos["observedSignatureFormats"]),
        )
        self.assertIn("e2e", burgos["limitations"].lower())
        self.assertIn("qa", burgos["limitations"].lower())
        self.assertNotEqual("VERIFIED_E2E", burgos["inventoryStatus"])

    def test_jccm_certificate_probe_binds_separate_public_catalog_surface(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        broad = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "castilla-la-mancha-sede"
        )
        probe = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "castilla-la-mancha-certificate-login-probe"
        )

        self.assertEqual("jccm-registro-generico", broad["profileId"])
        self.assertEqual("ES-PUB-0103", broad["inventoryId"])
        self.assertEqual(
            "https://registrounicociudadanos.jccm.es/registrounicociudadanos/acceso.do?id=SJLZ",
            broad["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", broad["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", broad["inventoryStatus"])
        self.assertEqual("2026-08-19", broad["reviewedOn"])
        self.assertIn("AUTOSCRIPT", broad["observedMechanisms"])
        self.assertIn("MINIAPPLET", broad["observedMechanisms"])
        self.assertIn("CLIENT_TLS_AUTH", broad["observedMechanisms"])
        self.assertIn("XADES", broad["observedSignatureFormats"])

        self.assertEqual("jccm-certificate-login-probe", probe["profileId"])
        self.assertEqual("ES-PUB-0183", probe["inventoryId"])
        self.assertEqual(
            "https://ventanillaelectronica.jccm.es/administracion_electronica/formularios/identificacion.phtml",
            probe["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", probe["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", probe["inventoryStatus"])
        self.assertEqual("2026-08-09", probe["reviewedOn"])
        self.assertIn("AUTOSCRIPT", probe["observedMechanisms"])
        self.assertIn("MINIAPPLET", probe["observedMechanisms"])
        self.assertIn("CADES", probe["observedSignatureFormats"])

        limitations = probe["limitations"].lower()
        self.assertIn("solo para qa", limitations)
        self.assertIn("e2e pendiente", limitations)

    def test_sanidad_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        sanidad = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-sanidad"
        )

        self.assertEqual("ministerio-sanidad-certificado", sanidad["profileId"])
        self.assertEqual("ES-PUB-0073", sanidad["inventoryId"])
        self.assertEqual("https://sede.mscbs.gob.es/", sanidad["entryUrl"])
        self.assertNotIn("launchUrl", sanidad)
        self.assertEqual("E2E_PENDING", sanidad["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", sanidad["inventoryStatus"])
        self.assertEqual("2026-08-14", sanidad["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", sanidad["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", sanidad["observedMechanisms"])
        self.assertNotIn("ELECTRONIC_SIGNATURE", sanidad["observedMechanisms"])
        self.assertEqual([], sanidad["observedSignatureFormats"])
        self.assertIn("tls 1.2", sanidad["limitations"].lower())
        self.assertIn("e2e", sanidad["limitations"].lower())

    def test_tea_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        tea = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-sede-electronica-de-los-tribunales-economico-administrativos-tea"
        )

        self.assertEqual("tea-alegaciones-certificado", tea["profileId"])
        self.assertEqual("ES-PUB-0090", tea["inventoryId"])
        self.assertEqual("https://sede.tea.hacienda.gob.es/TEA/alegaciones.html", tea["entryUrl"])
        selector = (
            "https://sede.tea.hacienda.gob.es/static_files/common/html/selector_acceso/"
            "SelectorAccesos.html?rep=S&ref=%2Fwlpl%2FTEAC-TRAM%2FSedeTRAM%3Ftram%3D0&aut=CPE"
        )
        self.assertEqual(selector, tea["launchUrl"])
        self.assertEqual([tea], [entry for entry in catalog["entries"] if entry.get("launchUrl") == selector])
        self.assertEqual("E2E_PENDING", tea["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", tea["inventoryStatus"])
        self.assertEqual("2026-11-08", tea["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", tea["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", tea["observedMechanisms"])
        self.assertNotIn("ELECTRONIC_SIGNATURE", tea["observedMechanisms"])
        self.assertEqual([], tea["observedSignatureFormats"])
        self.assertIn("tls 1.2", tea["limitations"].lower())
        self.assertIn("e2e", tea["limitations"].lower())
        self.assertIn("ref=/wlpl/TEAC-TRAM/SedeTRAM?tram=0", tea["limitations"])
        self.assertIn("selector", tea["limitations"].lower())

    def test_menorca_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        menorca = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "menorca-portal-institucional"
        )

        self.assertEqual("menorca-carpeta-ciutadana", menorca["profileId"])
        self.assertEqual("ES-PUB-0117", menorca["inventoryId"])
        self.assertEqual(
            "https://www.carpetaciutadana.org/cime/gesserveis/Gestion.aspx?IDGESTION=990100262",
            menorca["entryUrl"],
        )
        self.assertNotIn("launchUrl", menorca)
        self.assertEqual("E2E_PENDING", menorca["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", menorca["inventoryStatus"])
        self.assertEqual("2026-08-18", menorca["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", menorca["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", menorca["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", menorca["observedMechanisms"])
        self.assertIn("AUTOFIRMA", menorca["observedMechanisms"])
        self.assertEqual([], menorca["observedSignatureFormats"])
        self.assertIn("solo en qa", menorca["limitations"].lower())
        self.assertIn("e2e", menorca["limitations"].lower())

    def test_menorca_sede_alias_reuses_exact_generic_client_tls_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        menorca = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "menorca-sede-electronica"
        )

        self.assertEqual("menorca-carpeta-ciutadana", menorca["profileId"])
        self.assertEqual("ES-PUB-0118", menorca["inventoryId"])
        self.assertEqual("https://seuelectronica.cime.es/", menorca["entryUrl"])
        self.assertEqual(
            "https://www.carpetaciutadana.org/cime/gesserveis/Gestion.aspx?IDGESTION=990100262",
            menorca["launchUrl"],
        )
        self.assertEqual("E2E_PENDING", menorca["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", menorca["inventoryStatus"])
        self.assertEqual("2026-08-21", menorca["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", menorca["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", menorca["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", menorca["observedMechanisms"])
        self.assertIn("AUTOFIRMA", menorca["observedMechanisms"])
        self.assertEqual([], menorca["observedSignatureFormats"])
        self.assertIn("alias exacto", menorca["limitations"].lower())
        self.assertIn("e2e android pendiente", menorca["limitations"].lower())

    def test_canarias_certificate_login_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(
            item for item in catalog["entries"]
            if item["portalId"] == "canarias-sede"
        )

        self.assertEqual("canarias-sede", entry["profileId"])
        self.assertEqual("ES-PUB-0099", entry["inventoryId"])
        self.assertEqual(
            "https://sede.gobiernodecanarias.org/sede/la_sede",
            entry["entryUrl"],
        )
        self.assertNotIn("launchUrl", entry)
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual("2026-08-17", entry["reviewedOn"])
        self.assertIn("AUTOSCRIPT", entry["observedMechanisms"])
        self.assertIn("MINIAPPLET", entry["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", entry["observedMechanisms"])
        self.assertEqual(["CADES"], entry["observedSignatureFormats"])
        self.assertEqual("AUTOSCRIPT_MINIAPPLET_LOCAL_CADES", entry["protocolFamily"])
        self.assertIn("e2e", entry["limitations"].lower())

    def test_gran_canaria_institutional_alias_binds_exact_existing_sede_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0137"
        )

        self.assertEqual("gran-canaria-portal-institucional", target["portalId"])
        self.assertEqual("gran-canaria-sede-electronica", target["profileId"])
        self.assertEqual("https://cabildo.grancanaria.com/", target["entryUrl"])
        self.assertEqual(
            "https://sede.grancanaria.com/sede-privado/instancia-general?inicio",
            target["launchUrl"],
        )
        self.assertEqual("DELEGACION_GRAN_CANARIA_SEDE_INSTANCIA_GENERAL", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("alias", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_gran_canaria_pades_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(
            item for item in catalog["entries"]
            if item["portalId"] == "gran-canaria-sede-electronica"
        )

        self.assertEqual("gran-canaria-sede-electronica", entry["profileId"])
        self.assertEqual("ES-PUB-0138", entry["inventoryId"])
        self.assertEqual(
            "https://sede.grancanaria.com/sede-privado/instancia-general?inicio",
            entry["entryUrl"],
        )
        self.assertNotIn("launchUrl", entry)
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual("2026-08-17", entry["reviewedOn"])
        self.assertIn("AUTOFIRMA", entry["observedMechanisms"])
        self.assertIn("MINIAPPLET", entry["observedMechanisms"])
        self.assertEqual(["PADES"], entry["observedSignatureFormats"])
        self.assertIn("e2e", entry["limitations"].lower())

    def test_transparencia_pades_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(
            item for item in catalog["entries"]
            if item["portalId"] == "age-portal-de-la-transparencia"
        )

        self.assertEqual("age-portal-de-la-transparencia", entry["profileId"])
        self.assertEqual("ES-PUB-0083", entry["inventoryId"])
        self.assertEqual(
            "https://transparencia.sede.gob.es/procedimiento/portada?idProc=133628&idAmb=101524",
            entry["entryUrl"],
        )
        self.assertNotIn("launchUrl", entry)
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual("2026-08-18", entry["reviewedOn"])
        self.assertIn("AUTOFIRMA", entry["observedMechanisms"])
        self.assertIn("MINIAPPLET", entry["observedMechanisms"])
        self.assertEqual(["PADES"], entry["observedSignatureFormats"])
        self.assertIn("e2e", entry["limitations"].lower())

    def test_tenerife_autoscript_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        tenerife = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "tenerife-sede-electronica"
        )

        self.assertEqual("tenerife-sede-electronica", tenerife["profileId"])
        self.assertEqual("ES-PUB-0128", tenerife["inventoryId"])
        self.assertEqual("https://sede.tenerife.es/", tenerife["entryUrl"])
        self.assertNotIn("launchUrl", tenerife)
        self.assertEqual("E2E_PENDING", tenerife["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", tenerife["inventoryStatus"])
        self.assertEqual("2026-08-14", tenerife["reviewedOn"])
        self.assertIn("AUTOFIRMA", tenerife["observedMechanisms"])
        self.assertIn("AUTOSCRIPT", tenerife["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", tenerife["observedMechanisms"])
        self.assertEqual(["CADES"], tenerife["observedSignatureFormats"])
        self.assertIn("e2e", tenerife["limitations"].lower())

    def test_toledo_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        toledo = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-toledo-sede"
        )

        self.assertEqual("diputacion-toledo-sede", toledo["profileId"])
        self.assertEqual("ES-PUB-0174", toledo["inventoryId"])
        self.assertEqual(
            "https://diputacion.toledo.gob.es/SIGEM_RegistroTelematicoWeb/realizarSolicitudRegistro.do?tramiteId=TRAM_31",
            toledo["entryUrl"],
        )
        self.assertNotIn("launchUrl", toledo)
        self.assertEqual("E2E_PENDING", toledo["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", toledo["inventoryStatus"])
        self.assertEqual("2026-08-13", toledo["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", toledo["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", toledo["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", toledo["observedMechanisms"])
        self.assertEqual([], toledo["observedSignatureFormats"])
        self.assertIn("client_tls_auth", toledo["limitations"].lower())
        self.assertIn("firma", toledo["limitations"].lower())
        self.assertIn("e2e", toledo["limitations"].lower())

    def test_policia_autoscript_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        policia = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-cuerpo-nacional-de-policia"
        )

        self.assertEqual("policia-solicitud-generica", policia["profileId"])
        self.assertEqual("ES-PUB-0038", policia["inventoryId"])
        self.assertEqual("https://sede.policia.gob.es/", policia["entryUrl"])
        self.assertNotIn("launchUrl", policia)
        self.assertEqual("E2E_PENDING", policia["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", policia["inventoryStatus"])
        self.assertEqual("2026-08-15", policia["reviewedOn"])
        self.assertIn("AUTOSCRIPT", policia["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", policia["observedMechanisms"])
        self.assertEqual(["XADES"], policia["observedSignatureFormats"])
        self.assertIn("xades", policia["limitations"].lower())
        self.assertIn("e2e", policia["limitations"].lower())

    def test_ceuta_ani_profile_binds_exact_authenticated_form_boundary_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        ceuta = next(entry for entry in catalog["entries"] if entry["portalId"] == "ceuta-sede")

        self.assertEqual("ceuta-sede", ceuta["profileId"])
        self.assertEqual("ES-PUB-0106", ceuta["inventoryId"])
        self.assertEqual("https://sede.ceuta.es/controlador/controlador?modulo=tramites&funcion=applet&tramite=ANI", ceuta["entryUrl"])
        self.assertNotIn("launchUrl", ceuta)
        self.assertEqual("CEUTA_AUTHENTICATED_FORM_BOUNDARY", ceuta["protocolFamily"])
        self.assertEqual("E2E_PENDING", ceuta["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", ceuta["inventoryStatus"])
        self.assertEqual("2026-08-19", ceuta["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], ceuta["observedMechanisms"])
        self.assertEqual([], ceuta["observedSignatureFormats"])
        self.assertIn("no_verificado", ceuta["limitations"].lower())

    def test_pattex_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        pattex = next(entry for entry in catalog["entries"] if entry["portalId"] == "extremadura-portal-tributario")

        self.assertEqual("extremadura-pattex-client-auth", pattex["profileId"])
        self.assertEqual("ES-PUB-0111", pattex["inventoryId"])
        self.assertEqual(
            "https://pattex.juntaex.es/PATTEX/externos.jsf?info=060~user~pass~SEDE_ALTA~https://pattex.juntaex.es~codigo",
            pattex["entryUrl"],
        )
        self.assertNotIn("launchUrl", pattex)
        self.assertEqual("E2E_PENDING", pattex["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", pattex["inventoryStatus"])
        self.assertEqual("CLIENT_TLS_AUTH", pattex["protocolFamily"])
        self.assertEqual("2026-08-19", pattex["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", pattex["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", pattex["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", pattex["observedMechanisms"])
        self.assertEqual([], pattex["observedSignatureFormats"])
        self.assertIn("qa", pattex["limitations"].lower())
        self.assertIn("firma", pattex["limitations"].lower())

    def test_navarra_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        navarra = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "navarra-sede-registro-general"
        )

        self.assertEqual("navarra-sede-registro-general", navarra["profileId"])
        self.assertEqual("ES-PUB-0114", navarra["inventoryId"])
        self.assertEqual(
            "https://www.navarra.es/es/tramites/on/-/line/registro-general-electronico",
            navarra["entryUrl"],
        )
        self.assertNotIn("launchUrl", navarra)
        self.assertEqual("E2E_PENDING", navarra["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", navarra["inventoryStatus"])
        self.assertEqual("2026-08-18", navarra["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", navarra["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", navarra["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", navarra["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", navarra["observedMechanisms"])
        self.assertEqual([], navarra["observedSignatureFormats"])
        self.assertIn("qa", navarra["limitations"].lower())
        self.assertIn("e2e", navarra["limitations"].lower())
        self.assertIn("firma", navarra["limitations"].lower())
    def test_gva_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        gva = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "gva-sede"
        )

        self.assertEqual("generalitat-valenciana-client-auth", gva["profileId"])
        self.assertEqual("ES-PUB-0108", gva["inventoryId"])
        self.assertEqual(
            "https://www.tramita.gva.es/ctt-att-atr/asistente/iniciarTramite.html?tramite=DGM_GEN&version=4&idioma=es&idProcGuc=15602&idSubfaseGuc=SOLICITUD&idCatGuc=PR",
            gva["entryUrl"],
        )
        self.assertNotIn("launchUrl", gva)
        self.assertEqual("E2E_PENDING", gva["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", gva["inventoryStatus"])
        self.assertEqual("2026-08-18", gva["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", gva["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", gva["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", gva["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", gva["observedMechanisms"])
        self.assertEqual([], gva["observedSignatureFormats"])
        self.assertIn("firma", gva["limitations"].lower())
        self.assertIn("e2e", gva["limitations"].lower())

    def test_jaen_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        jaen = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-jaen-sede"
        )

        self.assertEqual("diputacion-jaen-sede", jaen["profileId"])
        self.assertEqual("ES-PUB-0160", jaen["inventoryId"])
        self.assertEqual("https://sede.dipujaen.es/SolicitudGenerica", jaen["entryUrl"])
        self.assertEqual("E2E_PENDING", jaen["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", jaen["inventoryStatus"])
        self.assertEqual("2026-08-19", jaen["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", jaen["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", jaen["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", jaen["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", jaen["observedMechanisms"])
        self.assertEqual([], jaen["observedSignatureFormats"])
        self.assertIn("qa", jaen["limitations"].lower())
        self.assertIn("e2e", jaen["limitations"].lower())
        self.assertIn("firma", jaen["limitations"].lower())

    def test_leon_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        leon = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-leon-sede"
        )

        self.assertEqual("diputacion-leon-sede", leon["profileId"])
        self.assertEqual("ES-PUB-0161", leon["inventoryId"])
        self.assertEqual(
            "https://sede.dipuleon.es/carpetaciudadana/tramite.aspx?idtramite=20270",
            leon["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", leon["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", leon["inventoryStatus"])
        self.assertEqual("2026-08-16", leon["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", leon["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", leon["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", leon["observedMechanisms"])
        self.assertEqual([], leon["observedSignatureFormats"])
        self.assertIn("qa", leon["limitations"].lower())
        self.assertIn("e2e", leon["limitations"].lower())
        self.assertIn("firma", leon["limitations"].lower())

    def test_mallorca_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        mallorca = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "mallorca-sede-electronica"
        )

        self.assertEqual("consell-mallorca-sede", mallorca["profileId"])
        self.assertEqual("ES-PUB-0120", mallorca["inventoryId"])
        self.assertEqual(
            "https://cim.secimallorca.net/segex/tramite.aspx?idtramite=12082",
            mallorca["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", mallorca["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", mallorca["inventoryStatus"])
        self.assertEqual("2026-08-18", mallorca["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", mallorca["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", mallorca["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", mallorca["observedMechanisms"])
        self.assertEqual([], mallorca["observedSignatureFormats"])
        self.assertIn("qa", mallorca["limitations"].lower())
        self.assertIn("e2e", mallorca["limitations"].lower())
        self.assertIn("firma", mallorca["limitations"].lower())

    def test_albacete_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(e for e in catalog["entries"] if e["portalId"] == "diputacion-albacete-portal")
        self.assertEqual("diputacion-albacete-portal", entry["profileId"])
        self.assertEqual("ES-PUB-0141", entry["inventoryId"])
        self.assertEqual("https://sede.dipualba.es/carpetaciudadana/tramite.aspx?idtramite=567", entry["entryUrl"])
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual("2026-08-18", entry["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", entry["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", entry["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", entry["observedMechanisms"])
        self.assertEqual([], entry["observedSignatureFormats"])
        self.assertIn("qa", entry["limitations"].lower())
        self.assertIn("e2e", entry["limitations"].lower())
        self.assertIn("firma", entry["limitations"].lower())

    def test_cuenca_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(e for e in catalog["entries"] if e["portalId"] == "diputacion-cuenca-portal")
        self.assertEqual("diputacion-cuenca-portal", entry["profileId"])
        self.assertEqual("ES-PUB-0153", entry["inventoryId"])
        self.assertEqual(
            "https://sede.dipucuenca.es/carpetaciudadana/tramite.aspx?idtramite=12074",
            entry["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual("2026-08-21", entry["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", entry["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", entry["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", entry["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", entry["observedMechanisms"])
        self.assertEqual([], entry["observedSignatureFormats"])
        self.assertIn("qa", entry["limitations"].lower())
        self.assertIn("e2e", entry["limitations"].lower())
        self.assertIn("firma", entry["limitations"].lower())

    def test_diputacion_lleida_implemented_not_e2e_profile_binds_exact_catalog_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        lleida = next(entry for entry in catalog["entries"] if entry["portalId"] == "diputacion-lleida-sede")

        self.assertEqual("diputacion-lleida-sede", lleida["profileId"])
        self.assertEqual("ES-PUB-0162", lleida["inventoryId"])
        self.assertEqual("https://seu.diputaciolleida.cat", lleida["entryUrl"])
        self.assertNotIn("launchUrl", lleida)
        self.assertEqual("E2E_PENDING", lleida["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", lleida["inventoryStatus"])
        self.assertEqual("2026-07-16", lleida["reviewedOn"])
        self.assertEqual(["CADES"], lleida["observedSignatureFormats"])

    def test_diputacion_badajoz_implemented_not_e2e_profile_binds_exact_catalog_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        badajoz = next(entry for entry in catalog["entries"] if entry["portalId"] == "diputacion-badajoz-portal")

        self.assertEqual("diputacion-badajoz-portal", badajoz["profileId"])
        self.assertEqual("ES-PUB-0144", badajoz["inventoryId"])
        self.assertEqual("https://sede.dip-badajoz.es", badajoz["entryUrl"])
        self.assertNotIn("launchUrl", badajoz)
        self.assertEqual("E2E_PENDING", badajoz["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", badajoz["inventoryStatus"])
        self.assertEqual("2026-08-18", badajoz["reviewedOn"])
        self.assertEqual(["CADES"], badajoz["observedSignatureFormats"])

    def test_diputacion_barcelona_2057_profile_binds_exact_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0145")

        self.assertEqual("diputacion-barcelona-solicitud-generica-2057", target["profileId"])
        self.assertEqual("diputacion-barcelona-portal", target["portalId"])
        self.assertEqual("https://seuelectronica.diba.cat/es/sol%C2%B7licitud-gen%C3%A8rica", target["entryUrl"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("2026-08-18", target["reviewedOn"])
        self.assertIn("CERTIFICATE_ACCESS", target["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])

    def test_huelva_sede_public_profile_binds_exact_qa_launch_without_signing_claim(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0158")

        self.assertEqual("diputacion-huelva-portal", target["portalId"])
        self.assertEqual("diputacion-huelva-sede-public", target["profileId"])
        self.assertEqual("https://sede.diphuelva.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("HUELVA_MOAD_PUBLIC_SEDE_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_pontevedra_instancia_xenerica_binds_exact_qa_launch_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0167")
        profiles = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))["profiles"]
        profile = next(item for item in profiles if item["profileId"] == "diputacion-pontevedra-instancia-xenerica")

        self.assertEqual("diputacion-pontevedra-sede", target["portalId"])
        self.assertEqual("diputacion-pontevedra-instancia-xenerica", target["profileId"])
        self.assertEqual(
            "https://sede.depo.gal/web/public/catalog-detail/50709505",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-11-08", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertEqual("NO_VERIFICADO", target["protocolFamily"])
        self.assertEqual("VERIFIED_CONTRACT", profile["compatibilityStatus"])
        self.assertEqual("QA_ONLY", profile["activation"])
        self.assertEqual([], profile["operationPolicies"])
        self.assertEqual(2, profile["profileVersion"])
        self.assertEqual(["CLIENT_TLS_AUTH"], profile["capabilities"])
        policy = profile["clientAuthPolicy"]
        self.assertEqual("IN_PLACE_FROM_SOURCE", policy["transitionMode"])
        self.assertEqual("POST", policy["requestMethod"])
        self.assertEqual(["https://pasarela.clave.gob.es/Proxy2/ServiceRedirect"], policy["sourceUrls"])
        self.assertEqual(["https://pasarela-ident.clave.gob.es"], policy["requestOrigins"])
        self.assertEqual("/IdP2/AuthenticateCitizen", policy["requestPath"])
        self.assertIn("clienteFirma".lower(), target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_diputacion_malaga_profile_binds_exact_clave_client_tls_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0164")
        profiles = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))["profiles"]
        profile = next(item for item in profiles if item["profileId"] == "diputacion-malaga-instancia-general")

        self.assertEqual("diputacion-malaga-instancia-general", target["profileId"])
        self.assertEqual("diputacion-malaga-sede", target["portalId"])
        self.assertEqual(
            "https://sede.malaga.es/instancia-general/nueva-instancia-general/",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("2026-09-03", target["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH_CLAVE", target["protocolFamily"])
        self.assertEqual(
            ["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH", "ELECTRONIC_SIGNATURE"],
            target["observedMechanisms"],
        )
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertEqual(3, profile["profileVersion"])
        self.assertEqual(["CLIENT_TLS_AUTH"], profile["capabilities"])
        self.assertEqual(
            ["https://clave.malaga.es", "https://pasarela.clave.gob.es"],
            profile["redirectOrigins"],
        )
        policy = profile["clientAuthPolicy"]
        self.assertEqual("IN_PLACE_FROM_SOURCE", policy["transitionMode"])
        self.assertEqual(["https://pasarela-ident.clave.gob.es"], policy["requestOrigins"])
        self.assertEqual(
            ["https://pasarela.clave.gob.es/Proxy2/ServiceRedirect"],
            policy["sourceUrls"],
        )
        self.assertEqual("/IdP2/AuthenticateCitizen", policy["requestPath"])
        self.assertEqual("POST", policy["requestMethod"])
        self.assertEqual({}, policy["fixedQueryParameters"])
        self.assertEqual([], policy["requiredEphemeralQueryParameters"])
        self.assertTrue(policy["allowEmptyIssuerList"])
        self.assertEqual(15, policy["grantTtlSeconds"])
        self.assertEqual(443, policy["requestPort"])
        self.assertIn("client tls", target["limitations"].lower())
        self.assertIn("no expone sign", target["limitations"].lower())
    def test_tarragona_valid_client_tls_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        tarragona = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "diputacion-tarragona-sede"
        )

        self.assertEqual("diputacion-tarragona-sede", tarragona["profileId"])
        self.assertEqual("ES-PUB-0172", tarragona["inventoryId"])
        self.assertEqual(
            "https://seuelectronica.dipta.cat/tramits-online/fr/administracions/8004330008/"
            "procediments/DIP80_EGIST_00001/crearInstancia",
            tarragona["entryUrl"],
        )
        self.assertNotIn("launchUrl", tarragona)
        self.assertEqual("E2E_PENDING", tarragona["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", tarragona["inventoryStatus"])
        self.assertEqual("2026-08-21", tarragona["reviewedOn"])
        self.assertEqual("CLIENT_TLS_AUTH", tarragona["protocolFamily"])
        self.assertIn("CLIENT_TLS_AUTH", tarragona["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", tarragona["observedMechanisms"])
        self.assertEqual([], tarragona["observedSignatureFormats"])
        self.assertIn("qa", tarragona["limitations"].lower())
        self.assertIn("e2e", tarragona["limitations"].lower())
        self.assertIn("firma", tarragona["limitations"].lower())

    def test_acceda_profile_binds_exact_catalog_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        acceda = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-acceda")

        self.assertEqual("age-acceda", acceda["profileId"])
        self.assertEqual("ES-PUB-0003", acceda["inventoryId"])
        self.assertEqual(
            "https://sede.administracionespublicas.gob.es/certificado/info/idp/82/ida/0/language/es_ES",
            acceda["entryUrl"],
        )
        self.assertNotIn("launchUrl", acceda)
        self.assertEqual("E2E_PENDING", acceda["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", acceda["inventoryStatus"])
        self.assertEqual("2026-07-15", acceda["reviewedOn"])
        self.assertEqual(["PADES", "XADES"], acceda["observedSignatureFormats"])
        self.assertEqual(
            ["AUTOSCRIPT", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"],
            acceda["observedMechanisms"],
        )


    def test_every_profile_has_one_canonical_exact_entry_or_launch_owner(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entries = catalog["entries"]
        self.assertEqual(192, len(entries))
        self.assertEqual(len(entries), len({entry["entryUrl"] for entry in entries}))
        profiles = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))["profiles"]
        for profile in profiles:
            direct = [entry for entry in entries if entry["entryUrl"] == profile["startUrl"]]
            owners = direct or [entry for entry in entries if entry.get("launchUrl") == profile["startUrl"]]
            self.assertEqual(1, len(owners), profile["profileId"])
            self.assertEqual(profile["profileId"], owners[0]["profileId"])

    def test_missing_inventory_match_fails_closed(self) -> None:
        inventory = SOURCE.read_text(encoding="utf-8")
        exact = (
            'entry_url: "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs"'
        )
        self.assertIn(exact, inventory)
        mutated = inventory.replace(
            exact,
            'entry_url: "https://ws072.juntadeandalucia.es/ofvirtual/auth/changed"',
            1,
        )
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "inventory.md"
            path.write_text(mutated, encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "no inventory entry"):
                GENERATOR.generate(path, SITE_PROFILES)

    def test_airef_authenticated_xades_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        airef = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0027"
        )

        self.assertEqual(
            "age-autoridad-independiente-de-responsabilidad-fiscal-airef",
            airef["portalId"],
        )
        self.assertEqual("airef-instancia-general", airef["profileId"])
        self.assertEqual(
            "https://sede.airef.es/invesiteRE/action/inicio?authMethod=Clave&organismo=AIREF&tramite=AF-01",
            airef["entryUrl"],
        )
        self.assertNotIn("launchUrl", airef)
        self.assertEqual("AUTOSCRIPT_XADES_CLIENT_TLS_AUTH", airef["protocolFamily"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", airef["inventoryStatus"])
        self.assertEqual("E2E_PENDING", airef["catalogStatus"])
        self.assertEqual("REVIEWED", airef["discoveryState"])
        self.assertEqual("2026-08-18", airef["reviewedOn"])
        self.assertEqual(["XADES"], airef["observedSignatureFormats"])
        self.assertEqual(
            [
                "AUTOSCRIPT",
                "CERTIFICATE_ACCESS",
                "CLIENT_TLS_AUTH",
                "ELECTRONIC_SIGNATURE",
                "MINIAPPLET",
            ],
            airef["observedMechanisms"],
        )
        self.assertIn("qa", airef["limitations"].lower())
        self.assertIn("e2e", airef["limitations"].lower())

    def test_mugeju_client_auth_profile_binds_only_the_bounded_qa_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        mugeju = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0081"
        )

        self.assertEqual("age-mutualidad-general-judicial-mugeju", mugeju["portalId"])
        self.assertEqual("mugeju-remision-documentacion-client-auth", mugeju["profileId"])
        self.assertEqual("https://sedemugeju.gob.es/remisiondocumentacion", mugeju["entryUrl"])
        self.assertNotIn("launchUrl", mugeju)
        self.assertEqual("CLIENT_TLS_AUTH", mugeju["protocolFamily"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", mugeju["inventoryStatus"])
        self.assertEqual("E2E_PENDING", mugeju["catalogStatus"])
        self.assertEqual("REVIEWED", mugeju["discoveryState"])
        self.assertEqual("2026-08-19", mugeju["reviewedOn"])
        self.assertEqual(["CADES"], mugeju["observedSignatureFormats"])
        self.assertEqual(
            [
                "AUTOSCRIPT",
                "CERTIFICATE_ACCESS",
                "CLIENT_TLS_AUTH",
                "ELECTRONIC_SIGNATURE",
                "MINIAPPLET",
            ],
            mugeju["observedMechanisms"],
        )
        self.assertIn("qa_only", mugeju["limitations"].lower())
        self.assertIn("signatureserviceurl", mugeju["limitations"].lower())

    def test_dsca_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        dsca = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-ministerio-de-derechos-sociales-consumo-y-agenda-2030")
        self.assertEqual("reg-age-redsara", dsca["profileId"])
        self.assertEqual("ES-PUB-0064", dsca["inventoryId"])
        self.assertEqual("https://www.dsca.gob.es/es/derechos-sociales/derechos-animales/premios/artisticos/v-certamen-clipmetraje", dsca["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", dsca["launchUrl"])
        self.assertEqual("E2E_PENDING", dsca["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", dsca["inventoryStatus"])
        self.assertEqual("REVIEWED", dsca["discoveryState"])
        self.assertIn("reg-age", dsca["limitations"].lower())
        self.assertIn("qa", dsca["limitations"].lower())
        self.assertIn("e2e", dsca["limitations"].lower())


    def test_inclusion_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        inclusion = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-ministerio-de-inclusion-seguridad-social-y-migraciones")
        self.assertEqual("reg-age-redsara", inclusion["profileId"])
        self.assertEqual("ES-PUB-0068", inclusion["inventoryId"])
        self.assertEqual("https://sede.inclusion.gob.es/", inclusion["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", inclusion["launchUrl"])
        self.assertEqual("E2E_PENDING", inclusion["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", inclusion["inventoryStatus"])
        self.assertEqual("REVIEWED", inclusion["discoveryState"])
        self.assertEqual("2026-08-17", inclusion["reviewedOn"])
        self.assertEqual([], inclusion["observedSignatureFormats"])
        self.assertIn("reg-age", inclusion["limitations"].lower())
        self.assertIn("qa", inclusion["limitations"].lower())
        self.assertIn("e2e", inclusion["limitations"].lower())


    def test_dgoj_public_navigation_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0041")
        self.assertEqual("age-direccion-general-de-ordenacion-del-juego", target["portalId"])
        self.assertEqual("dgoj-public-navigation", target["profileId"])
        self.assertEqual("https://sede.ordenacionjuego.gob.es/", target["entryUrl"])
        start = "https://sede.ordenacionjuego.gob.es/tramite/login/inicio.jjsp?iA=no&limpiarBusqueda=S"
        self.assertEqual(start, target["launchUrl"])
        self.assertEqual("CLIENT_TLS_AUTH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-11-08", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("DGOJ-LOGIN-PROBE-42471980144", target["evidenceIds"])
        self.assertIn("login", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

        profiles = json.loads(SITE_PROFILES.read_text())["profiles"]
        profile = next(item for item in profiles if item["profileId"] == "dgoj-public-navigation")
        self.assertEqual("VERIFIED_CONTRACT", profile["compatibilityStatus"])
        self.assertEqual("QA_ONLY", profile["activation"])
        self.assertEqual(2, profile["profileVersion"])
        self.assertEqual("DGOJ — acceso con Cl@ve", profile["displayName"])
        self.assertEqual(start, profile["startUrl"])
        self.assertEqual(["https://sede.ordenacionjuego.gob.es"], profile["initiatorOrigins"])
        self.assertEqual(["https://pasarela.clave.gob.es"], profile["redirectOrigins"])
        self.assertEqual([], profile["trustedBrowseOrigins"])
        self.assertEqual([], profile["endpoints"])
        self.assertEqual([], profile["operationPolicies"])
        self.assertEqual(["CLIENT_TLS_AUTH"], profile["capabilities"])
        self.assertEqual({
            "transitionMode": "IN_PLACE_FROM_SOURCE", "requestMethod": "POST", "requestPort": 443,
            "requestOrigins": ["https://pasarela-ident.clave.gob.es"],
            "requestPath": "/IdP2/AuthenticateCitizen",
            "sourceUrls": ["https://pasarela.clave.gob.es/Proxy2/ServiceRedirect"],
            "fixedQueryParameters": {}, "requiredEphemeralQueryParameters": [],
            "sourceFixedQueryParameters": {}, "sourceRequiredEphemeralQueryParameters": [],
            "linkedEphemeralQueryParameters": [], "linkedEphemeralQueryParameterMappings": {},
            "sourceBase64UrlConstraints": {}, "requestContinuationUrlConstraints": [], "returnUrlConstraints": [],
            "allowEmptyIssuerList": True, "grantTtlSeconds": 15,
            "requireOfferedKeyTypeMatch": True, "requireTlsClientAuthExtendedKeyUsage": True,
        }, profile["clientAuthPolicy"])
        self.assertEqual({"allowedKeyAlgorithms": ["RSA", "EC"], "requireDigitalSignatureKeyUsage": True},
                         profile["certificateRules"])
        self.assertEqual({
            "https://sede.ordenacionjuego.gob.es/": "2026-08-24",
            "https://sede.ordenacionjuego.gob.es/es/firma": "2026-08-24",
            "https://sede.ordenacionjuego.gob.es/aviso-navegador-chrome": "2026-08-24",
            start: "2026-11-08",
            "https://sede.ordenacionjuego.gob.es/tramite/clave/lanzarPeticionClave.jjsp": "2026-11-08",
            "https://pasarela.clave.gob.es/Proxy2/ServiceProvider": "2026-11-08",
            "https://pasarela.clave.gob.es/Proxy2/ServiceRedirect": "2026-11-08",
            "https://pasarela-ident.clave.gob.es/IdP2/AuthenticateCitizen": "2026-11-08",
        }, {entry["url"]: entry["reviewedOn"] for entry in profile["evidence"]})
        self.assertEqual(8, len(profile["evidence"]))

    def test_fogasa_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        fogasa = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-fondo-de-garantia-salarial-fogasa")
        self.assertEqual("ES-PUB-0046", fogasa["inventoryId"])
        self.assertEqual("reg-age-redsara", fogasa["profileId"])
        self.assertEqual(
            "https://sede.fogasa.mites.gob.es/SEDE/gestion/catalogoTramites/otrosTramites.xhtml",
            fogasa["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", fogasa["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", fogasa["protocolFamily"])
        self.assertEqual("E2E_PENDING", fogasa["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", fogasa["inventoryStatus"])
        self.assertEqual("REVIEWED", fogasa["discoveryState"])
        self.assertEqual("2026-08-24", fogasa["reviewedOn"])
        self.assertEqual([], fogasa["observedMechanisms"])
        self.assertEqual([], fogasa["observedSignatureFormats"])
        self.assertIn("reg-age", fogasa["limitations"].lower())
        self.assertIn("qa", fogasa["limitations"].lower())
        self.assertIn("e2e", fogasa["limitations"].lower())

    def test_csic_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        csic = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-consejo-superior-de-investigaciones-cientificas-csic"
        )
        self.assertEqual("ES-PUB-0037", csic["inventoryId"])
        self.assertEqual("reg-age-redsara", csic["profileId"])
        self.assertEqual("https://sede.csic.gob.es/registro-electronico", csic["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", csic["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", csic["protocolFamily"])
        self.assertEqual("E2E_PENDING", csic["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", csic["inventoryStatus"])
        self.assertEqual("REVIEWED", csic["discoveryState"])
        self.assertEqual("2026-08-23", csic["reviewedOn"])
        self.assertEqual(
            ["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"],
            csic["observedMechanisms"],
        )
        self.assertEqual([], csic["observedSignatureFormats"])
        self.assertIn("reg-age", csic["limitations"].lower())
        self.assertIn("qa", csic["limitations"].lower())
        self.assertIn("e2e", csic["limitations"].lower())


    def test_cervantes_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        cervantes = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-instituto-cervantes")
        self.assertEqual("reg-age-redsara", cervantes["profileId"])
        self.assertEqual("ES-PUB-0049", cervantes["inventoryId"])
        self.assertEqual("https://cervantes.sede.gob.es/", cervantes["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", cervantes["launchUrl"])
        self.assertEqual("E2E_PENDING", cervantes["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", cervantes["inventoryStatus"])
        self.assertEqual("REVIEWED", cervantes["discoveryState"])
        self.assertEqual("2026-08-17", cervantes["reviewedOn"])
        self.assertEqual([], cervantes["observedSignatureFormats"])
        self.assertIn("reg-age", cervantes["limitations"].lower())
        self.assertIn("qa", cervantes["limitations"].lower())
        self.assertIn("e2e", cervantes["limitations"].lower())


    def test_reina_sofia_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        reina = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-museo-nacional-centro-de-arte-reina-sofia"
        )
        self.assertEqual("reg-age-redsara", reina["profileId"])
        self.assertEqual("ES-PUB-0080", reina["inventoryId"])
        self.assertEqual("https://museoreinasofia.sede.gob.es/", reina["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", reina["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", reina["protocolFamily"])
        self.assertEqual("E2E_PENDING", reina["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", reina["inventoryStatus"])
        self.assertEqual("REVIEWED", reina["discoveryState"])
        self.assertEqual("2026-08-17", reina["reviewedOn"])
        self.assertEqual([], reina["observedMechanisms"])
        self.assertEqual([], reina["observedSignatureFormats"])
        self.assertIn("reg-age", reina["limitations"].lower())
        self.assertIn("qa", reina["limitations"].lower())
        self.assertIn("e2e", reina["limitations"].lower())


    def test_inap_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        inap = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-instituto-nacional-de-administracion-publica-inap")
        self.assertEqual("reg-age-redsara", inap["profileId"])
        self.assertEqual("ES-PUB-0055", inap["inventoryId"])
        self.assertEqual("https://sede.inap.gob.es/", inap["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", inap["launchUrl"])
        self.assertEqual("E2E_PENDING", inap["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", inap["inventoryStatus"])
        self.assertEqual("REVIEWED", inap["discoveryState"])
        self.assertEqual("2026-08-17", inap["reviewedOn"])
        self.assertIn("reg-age", inap["limitations"].lower())
        self.assertIn("qa", inap["limitations"].lower())
        self.assertIn("e2e", inap["limitations"].lower())


    def test_sepe_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        sepe = next(entry for entry in catalog["entries"] if entry["portalId"] == "sepe-sede")
        self.assertEqual("ES-PUB-0007", sepe["inventoryId"])
        self.assertEqual("reg-age-redsara", sepe["profileId"])
        self.assertEqual(
            "https://sede.sepe.gob.es/portalSede/registro-electronico.html",
            sepe["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", sepe["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", sepe["protocolFamily"])
        self.assertEqual("E2E_PENDING", sepe["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", sepe["inventoryStatus"])
        self.assertEqual("REVIEWED", sepe["discoveryState"])
        self.assertEqual("2026-08-19", sepe["reviewedOn"])
        self.assertEqual([], sepe["observedMechanisms"])
        self.assertEqual([], sepe["observedSignatureFormats"])
        self.assertIn("reg-age", sepe["limitations"].lower())
        self.assertIn("qa", sepe["limitations"].lower())
        self.assertIn("e2e", sepe["limitations"].lower())


    def test_cultura_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        cultura = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-ministerio-de-cultura")
        self.assertEqual("reg-age-redsara", cultura["profileId"])
        self.assertEqual("ES-PUB-0062", cultura["inventoryId"])
        self.assertEqual("https://cultura.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General", cultura["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", cultura["launchUrl"])
        self.assertEqual("E2E_PENDING", cultura["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", cultura["inventoryStatus"])
        self.assertEqual("REVIEWED", cultura["discoveryState"])
        self.assertEqual("2026-08-17", cultura["reviewedOn"])
        self.assertIn("reg-age", cultura["limitations"].lower())
        self.assertIn("qa", cultura["limitations"].lower())
        self.assertIn("e2e", cultura["limitations"].lower())


    def test_unknown_alias_launch_url_fails_closed(self) -> None:
        inventory = SOURCE.read_text(encoding="utf-8")
        exact = '    launch_url: "https://reg.redsara.es/es/"\n'
        self.assertIn(exact, inventory)
        mutated = inventory.replace(
            exact,
            '    launch_url: "https://example.invalid/not-a-profile"\n',
            1,
        )
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "inventory.md"
            path.write_text(mutated, encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "alias launch_url"):
                GENERATOR.generate(path, SITE_PROFILES)

    def test_exact_launch_only_owner_preserves_the_original_inventory_surface(self) -> None:
        records = [{"surface_key": "reviewed-portal", "entry_url": "https://public.example/",
                    "launch_url": "https://login.example/consultation"}]
        self.assertEqual(
            {"reviewed-portal": "reviewed-profile"},
            GENERATOR._profile_bindings(records, [("reviewed-profile", "https://login.example/consultation")]),
        )

    def test_launch_only_binding_rejects_missing_ambiguous_and_redundant_owners(self) -> None:
        start = "https://login.example/consultation"
        record = {"surface_key": "reviewed-portal", "entry_url": "https://public.example/", "launch_url": start}
        for records in ([], [record, dict(record, surface_key="second")], [dict(record, entry_url=start)]):
            with self.subTest(records=records), self.assertRaises(ValueError):
                GENERATOR._profile_bindings(records, [("reviewed-profile", start)])

    def test_launch_only_binding_cannot_reuse_a_profile_owned_surface(self) -> None:
        records = [
            {"surface_key": "same-surface", "entry_url": "https://first.example/"},
            {"surface_key": "same-surface", "entry_url": "https://public.example/",
             "launch_url": "https://second.example/"},
        ]
        with self.assertRaisesRegex(ValueError, "multiple profiles map"):
            GENERATOR._profile_bindings(
                records, [("first", "https://first.example/"), ("second", "https://second.example/")],
            )

    def test_duplicate_profile_start_url_fails_closed(self) -> None:
        profile_catalog = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))
        profiles = profile_catalog["profiles"]
        profiles[1]["startUrl"] = profiles[0]["startUrl"]
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "site-profiles.json"
            path.write_text(
                json.dumps(profile_catalog, ensure_ascii=False),
                encoding="utf-8",
            )
            with self.assertRaisesRegex(ValueError, "duplicate profile startUrl"):
                GENERATOR.generate(SOURCE, path)

    def test_multiple_inventory_matches_for_one_profile_fail_closed(self) -> None:
        duplicate = """
```yaml
records:
  - inventory_id: "ES-PUB-9999"
    surface_key: "duplicate-junta-ofvirtual"
    entry_url: "https://ws072.juntadeandalucia.es/ofvirtual/auth/signInAutcertjs"
```
"""
        inventory = SOURCE.read_text(encoding="utf-8").replace(
            "## 8. Relación con el catálogo de producto",
            duplicate + "\n## 8. Relación con el catálogo de producto",
            1,
        )
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "inventory.md"
            path.write_text(inventory, encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "multiple inventory entries"):
                GENERATOR.generate(path, SITE_PROFILES)

    def test_unexpected_site_profile_root_key_fails_closed(self) -> None:
        profile_catalog = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))
        profile_catalog["unexpected"] = True
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "site-profiles.json"
            path.write_text(json.dumps(profile_catalog), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "invalid site profile catalog root"):
                GENERATOR.generate(SOURCE, path)

    def test_site_profile_catalog_has_one_committed_source(self) -> None:
        self.assertTrue(SITE_PROFILES.is_file())
        self.assertFalse(OLD_RAW_SITE_PROFILES.exists())
        tracked = subprocess.check_output(
            ["git", "ls-files"],
            cwd=ROOT,
            text=True,
        ).splitlines()
        self.assertEqual(
            ["config/site_profiles_v1.json"],
            [name for name in tracked if name.endswith("/site_profiles_v1.json")],
        )
        registry = REGISTRY_SOURCE.read_text(encoding="utf-8")
        self.assertIn("SiteProfileCatalogResource.read()", registry)
        self.assertNotIn("BuildConfig.SITE_PROFILE_CATALOG_JSON", registry)
        self.assertNotIn('const val JSON = """', registry)


    def test_la_rioja_client_tls_profile_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0116")

        self.assertEqual("la-rioja-oficina-electronica", target["portalId"])
        self.assertEqual("la-rioja-oficina-electronica", target["profileId"])
        self.assertEqual(
            "https://ias1.larioja.org/oficinavirtual/presentacion?act_codi=24697",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CLIENT_TLS_AUTH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("2026-08-18", target["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())
        self.assertIn("firma", target["limitations"].lower())


    def test_bne_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        bne = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-biblioteca-nacional-de-espana"
        )

        self.assertEqual("ES-PUB-0028", bne["inventoryId"])
        self.assertEqual("reg-age-redsara", bne["profileId"])
        self.assertEqual(
            "https://sede.bne.gob.es/es/tramites/quejas-sugerencias",
            bne["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", bne["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", bne["protocolFamily"])
        self.assertEqual("E2E_PENDING", bne["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", bne["inventoryStatus"])
        self.assertIn("reg-age", bne["limitations"].lower())
        self.assertIn("e2e", bne["limitations"].lower())


    def test_eivissa_institutional_alias_binds_exact_existing_sede_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        eivissa = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "eivissa-portal-institucional"
        )

        self.assertEqual("eivissa-sede-electronica", eivissa["profileId"])
        self.assertEqual("ES-PUB-0121", eivissa["inventoryId"])
        self.assertEqual("https://www.conselldeivissa.es/", eivissa["entryUrl"])
        self.assertEqual("https://seu.conselldeivissa.es/", eivissa["launchUrl"])
        self.assertEqual("E2E_PENDING", eivissa["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", eivissa["inventoryStatus"])
        self.assertEqual("2026-08-21", eivissa["reviewedOn"])
        self.assertEqual("DELEGACION_EIVISSA_SEDE", eivissa["protocolFamily"])
        self.assertEqual([], eivissa["observedMechanisms"])
        self.assertEqual([], eivissa["observedSignatureFormats"])
        self.assertIn("alias", eivissa["limitations"].lower())
        self.assertIn("e2e", eivissa["limitations"].lower())


    def test_fuerteventura_institutional_alias_binds_exact_existing_sede_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "fuerteventura-portal-institucional"
        )

        self.assertEqual("fuerteventura-sede-electronica", target["profileId"])
        self.assertEqual("ES-PUB-0133", target["inventoryId"])
        self.assertEqual("https://www.cabildofuer.es/cabildo/", target["entryUrl"])
        self.assertEqual(
            "https://sede.cabildofuer.es/eAdmin/Registrar.do?action=comenzar&tipoReg=1",
            target["launchUrl"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual("DELEGACION_FUERTEVENTURA_SEDE", target["protocolFamily"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("alias", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())


    def test_mallorca_institutional_alias_binds_exact_existing_sede_operation(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        mallorca = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "mallorca-portal-institucional"
        )

        self.assertEqual("consell-mallorca-sede", mallorca["profileId"])
        self.assertEqual("ES-PUB-0119", mallorca["inventoryId"])
        self.assertEqual("https://www.conselldemallorca.es/", mallorca["entryUrl"])
        self.assertEqual(
            "https://cim.secimallorca.net/segex/tramite.aspx?idtramite=12082",
            mallorca["launchUrl"],
        )
        self.assertEqual("E2E_PENDING", mallorca["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", mallorca["inventoryStatus"])
        self.assertEqual("2026-08-21", mallorca["reviewedOn"])
        self.assertEqual("DELEGACION_MALLORCA_SEDE", mallorca["protocolFamily"])
        self.assertEqual([], mallorca["observedMechanisms"])
        self.assertEqual([], mallorca["observedSignatureFormats"])
        self.assertIn("alias", mallorca["limitations"].lower())
        self.assertIn("e2e", mallorca["limitations"].lower())

    def test_tenerife_institutional_alias_binds_exact_qa_sede_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        tenerife = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "tenerife-portal-institucional"
        )

        self.assertEqual("tenerife-sede-electronica", tenerife["profileId"])
        self.assertEqual("ES-PUB-0127", tenerife["inventoryId"])
        self.assertEqual("https://www.tenerife.es/", tenerife["entryUrl"])
        self.assertEqual("https://sede.tenerife.es/", tenerife["launchUrl"])
        self.assertEqual("E2E_PENDING", tenerife["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", tenerife["inventoryStatus"])
        self.assertEqual("2026-08-16", tenerife["reviewedOn"])
        self.assertEqual("DELEGACION_TENERIFE_SEDE", tenerife["protocolFamily"])
        self.assertEqual([], tenerife["observedMechanisms"])
        self.assertEqual([], tenerife["observedSignatureFormats"])
        self.assertIn("alias", tenerife["limitations"].lower())
        self.assertIn("e2e", tenerife["limitations"].lower())

    def test_cantabria_sede_alias_binds_exact_existing_rec_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["portalId"] == "cantabria-sede")

        self.assertEqual("cantabria-rec-cert-login", target["profileId"])
        self.assertEqual("https://sede.cantabria.es/sede/", target["entryUrl"])
        self.assertEqual("https://rec.cantabria.es/rec/bienvenida.htm", target["launchUrl"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertIn("alias", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_la_palma_institutional_alias_binds_exact_existing_sede_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["portalId"] == "la-palma-portal-institucional")

        self.assertEqual("la-palma-sede-electronica", target["profileId"])
        self.assertEqual("https://www.cabildodelapalma.es/", target["entryUrl"])
        self.assertEqual("https://sedeelectronica.cabildodelapalma.es/", target["launchUrl"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertIn("alias", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_mivau_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        mivau = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-vivienda-y-agenda-urbana"
        )
        self.assertEqual("reg-age-redsara", mivau["profileId"])
        self.assertEqual("ES-PUB-0076", mivau["inventoryId"])
        self.assertEqual(
            "https://mivau.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General",
            mivau["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", mivau["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", mivau["protocolFamily"])
        self.assertEqual("E2E_PENDING", mivau["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", mivau["inventoryStatus"])
        self.assertEqual("REVIEWED", mivau["discoveryState"])
        self.assertEqual("2026-08-17", mivau["reviewedOn"])
        self.assertEqual([], mivau["observedMechanisms"])
        self.assertEqual([], mivau["observedSignatureFormats"])
        self.assertIn("reg-age", mivau["limitations"].lower())
        self.assertIn("qa", mivau["limitations"].lower())
        self.assertIn("e2e", mivau["limitations"].lower())


    def test_miteco_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        miteco = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-para-la-transicion-ecologica-y-el-reto-demografico"
        )
        self.assertEqual("reg-age-redsara", miteco["profileId"])
        self.assertEqual("ES-PUB-0079", miteco["inventoryId"])
        self.assertEqual(
            "https://www.miteco.gob.es/es/costas/participacion-publica/30-cnc12-07-30-0006.html",
            miteco["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", miteco["launchUrl"])
        self.assertEqual("E2E_PENDING", miteco["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", miteco["inventoryStatus"])
        self.assertEqual("REVIEWED", miteco["discoveryState"])
        self.assertEqual("2026-08-17", miteco["reviewedOn"])
        self.assertIn("reg-age", miteco["limitations"].lower())
        self.assertIn("qa", miteco["limitations"].lower())
        self.assertIn("e2e", miteco["limitations"].lower())


    def test_exteriores_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        exteriores = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-asuntos-exteriores-union-europea-y-cooperacion"
        )
        self.assertEqual("reg-age-redsara", exteriores["profileId"])
        self.assertEqual("ES-PUB-0060", exteriores["inventoryId"])
        self.assertEqual(
            "https://www.exteriores.gob.es/Consulados/monterrey/es/ServiciosConsulares/Paginas/index.aspx?scca=Inscripci%C3%B3n+Consular&scco=M%C3%A9xico&scd=198&scs=Baja+del+Registro+de+Matr%C3%ADcula",
            exteriores["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", exteriores["launchUrl"])
        self.assertEqual("E2E_PENDING", exteriores["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", exteriores["inventoryStatus"])
        self.assertEqual("REVIEWED", exteriores["discoveryState"])
        self.assertEqual("2026-08-16", exteriores["reviewedOn"])
        self.assertIn("reg-age", exteriores["limitations"].lower())
        self.assertIn("qa", exteriores["limitations"].lower())
        self.assertIn("e2e", exteriores["limitations"].lower())


    def test_mapa_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        mapa = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-agricultura-pesca-y-alimentacion"
        )
        self.assertEqual("ES-PUB-0059", mapa["inventoryId"])
        self.assertEqual("reg-age-redsara", mapa["profileId"])
        self.assertEqual("https://sede.mapa.gob.es/portal/site/seMAPA", mapa["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", mapa["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", mapa["protocolFamily"])
        self.assertEqual("E2E_PENDING", mapa["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", mapa["inventoryStatus"])
        self.assertEqual("REVIEWED", mapa["discoveryState"])
        self.assertEqual("2026-08-17", mapa["reviewedOn"])
        self.assertEqual([], mapa["observedMechanisms"])
        self.assertEqual([], mapa["observedSignatureFormats"])
        self.assertIn("reg-age", mapa["limitations"].lower())
        self.assertIn("qa", mapa["limitations"].lower())
        self.assertIn("e2e", mapa["limitations"].lower())


    def test_juventud_infancia_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-ministerio-de-juventud-e-infancia")
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual("ES-PUB-0070", target["inventoryId"])
        self.assertEqual("https://juventudeinfancia.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General", target["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_igualdad_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        igualdad = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-ministerio-de-igualdad")
        self.assertEqual("reg-age-redsara", igualdad["profileId"])
        self.assertEqual("ES-PUB-0067", igualdad["inventoryId"])
        self.assertEqual("https://igualdad.sede.gob.es/", igualdad["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", igualdad["launchUrl"])
        self.assertEqual("E2E_PENDING", igualdad["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", igualdad["inventoryStatus"])
        self.assertEqual("REVIEWED", igualdad["discoveryState"])
        self.assertEqual("2026-08-17", igualdad["reviewedOn"])
        self.assertEqual([], igualdad["observedSignatureFormats"])
        self.assertIn("reg-age", igualdad["limitations"].lower())
        self.assertIn("qa", igualdad["limitations"].lower())
        self.assertIn("e2e", igualdad["limitations"].lower())

    def test_defensa_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        defensa = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-ministerio-de-defensa")
        self.assertEqual("reg-age-redsara", defensa["profileId"])
        self.assertEqual("ES-PUB-0063", defensa["inventoryId"])
        self.assertEqual("https://sede.defensa.gob.es/", defensa["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", defensa["launchUrl"])
        self.assertEqual("E2E_PENDING", defensa["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", defensa["inventoryStatus"])
        self.assertEqual("REVIEWED", defensa["discoveryState"])
        self.assertEqual("2026-08-17", defensa["reviewedOn"])
        self.assertIn("reg-age", defensa["limitations"].lower())
        self.assertIn("qa", defensa["limitations"].lower())
        self.assertIn("e2e", defensa["limitations"].lower())

    def test_mpr_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-la-presidencia-justicia-y-relaciones-con-las-cortes"
        )
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual("ES-PUB-0071", target["inventoryId"])
        self.assertEqual("https://mpr.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General", target["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_mptmd_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-de-politica-territorial-y-memoria-democratica"
        )
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual("ES-PUB-0072", target["inventoryId"])
        self.assertEqual("https://mptmd.sede.gob.es/servicio?id=Registro-Electr%C3%B3nico-General", target["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_industria_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        industria = next(entry for entry in catalog["entries"] if entry["portalId"] == "age-ministerio-de-industria-y-turismo")
        self.assertEqual("reg-age-redsara", industria["profileId"])
        self.assertEqual("ES-PUB-0069", industria["inventoryId"])
        self.assertEqual("https://sede.minetur.gob.es/", industria["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", industria["launchUrl"])
        self.assertEqual("E2E_PENDING", industria["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", industria["inventoryStatus"])
        self.assertEqual("REVIEWED", industria["discoveryState"])
        self.assertEqual("2026-08-17", industria["reviewedOn"])
        self.assertEqual([], industria["observedSignatureFormats"])
        self.assertIn("reg-age", industria["limitations"].lower())
        self.assertIn("qa", industria["limitations"].lower())
        self.assertIn("e2e", industria["limitations"].lower())


    def test_interior_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-del-interior"
        )
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual("ES-PUB-0077", target["inventoryId"])
        self.assertEqual("https://sede.interior.gob.es/portal/sede/tramites?codAgrupacion=GENERAL", target["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())


    def test_transformacion_digital_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-ministerio-para-la-transformacion-digital-y-de-la-funcion-publica"
        )
        self.assertEqual("ES-PUB-0078", target["inventoryId"])
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual("https://digital.sede.gob.es/", target["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())


    def test_la_gomera_instancia_general_profile_binds_exact_public_launch_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0131"
        )
        self.assertEqual("la-gomera-instancia-general", target["profileId"])
        self.assertEqual(
            "https://lagomera.sedelectronica.es/catalog/tw/5161fa8d-970e-4b48-a506-b2ac34ceafe5",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual(
            "LA_GOMERA_SEDE_INSTANCIA_GENERAL_PUBLIC_LAUNCH",
            target["protocolFamily"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_lanzarote_instancia_general_profile_binds_exact_public_launch_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0135"
        )
        self.assertEqual("lanzarote-instancia-general", target["profileId"])
        self.assertEqual(
            "https://lanzaroteylagraciosa.sedelectronica.es/catalog/tw/5161fa8d-970e-4b48-a506-b2ac34ceafe5",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual(
            "LANZAROTE_INSTANCIA_GENERAL_PUBLIC_LAUNCH",
            target["protocolFamily"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_alicante_solicitud_general_profile_binds_exact_public_launch_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0139"
        )
        self.assertEqual("diputacion-alicante-solicitud-general", target["profileId"])
        self.assertEqual(
            "https://diputacionalicante.sedelectronica.es/catalog/tw/66192629-8b04-4cf8-a121-e2cb86cd45cb",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual(
            "ALICANTE_SEDE_SOLICITUD_GENERAL_PUBLIC_LAUNCH",
            target["protocolFamily"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-18", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_ctbg_solicitud_informacion_binds_exact_qa_launch_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0035")
        self.assertEqual("age-consejo-de-transparencia-y-buen-gobierno-ctbg", target["portalId"])
        self.assertEqual("ctbg-solicitud-informacion", target["profileId"])
        self.assertEqual("https://sede.consejodetransparencia.gob.es/catalog/tw/01b4b72b-7f21-4d7c-9576-e1d7871624a6", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CTBG_ESPUBLICO_CLAVE_PUBLIC_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())

    def test_granada_public_sede_profile_binds_stable_qa_launch_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0155")
        self.assertEqual("diputacion-granada-sede-public", target["profileId"])
        self.assertEqual("https://sede.dipgra.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("GRANADA_SEDE_PUBLIC_QA_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-23", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_castellon_instancia_general_binds_exact_public_launch_without_sensitive_capabilities(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0149")
        self.assertEqual("diputacion-castellon-portal", target["portalId"])
        self.assertEqual("diputacion-castellon-instancia-general", target["profileId"])
        self.assertEqual("https://dipcas.sedelectronica.es/catalog/tw/5161fa8d-970e-4b48-a506-b2ac34ceafe5", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CASTELLON_SEDE_INSTANCIA_GENERAL_PUBLIC_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-23", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_catastro_generic_submissions_binds_exact_qa_launch_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0043")
        self.assertEqual("age-direccion-general-del-catastro", target["portalId"])
        self.assertEqual("catastro-solicitudes-genericas", target["profileId"])
        self.assertEqual("https://www.sedecatastro.gob.es/Accesos/SECAccProcedimientos.aspx?Dest=22", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CATASTRO_CLAVE_PUBLIC_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-24", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())
        self.assertIn("sin e2e", target["limitations"].lower())

    def test_fega_solicitud_general_binds_exact_qa_launch_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0047")
        self.assertEqual("age-fondo-espanol-de-garantia-agraria-o-a-fega", target["portalId"])
        self.assertEqual("fega-solicitud-general-ofvsg02", target["profileId"])
        self.assertEqual("https://www3.sede.fega.gob.es/ConRegExt/regmantenimientos/inicioAsientos.action?tramite=OFVSG02", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("FEGA_CLAVE_PUBLIC_REGISTRY", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-24", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client tls", target["limitations"].lower())
        self.assertIn("sin endpoint", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())
    def test_almeria_solicitud_general_profile_binds_exact_qa_launch_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0142")

        self.assertEqual("diputacion-almeria-portal", target["portalId"])
        self.assertEqual("diputacion-almeria-solicitud-general", target["profileId"])
        self.assertEqual(
            "https://ov.dipalme.org/TiProceeding/ciudadano?entrada=ciudadano&idLogica=accesoDirecto&idExpediente=800210_SolicitudGeneral&idEntidad=400000",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual(
            "DIPALME_OFICINA_VIRTUAL_SOLICITUD_GENERAL_QA_LAUNCH",
            target["protocolFamily"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())
        self.assertIn("firma", target["limitations"].lower())

    def test_cadiz_solicitud_generica_binds_exact_qa_launch_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0148"
        )
        self.assertEqual("diputacion-cadiz-portal", target["portalId"])
        self.assertEqual("diputacion-cadiz-solicitud-generica", target["profileId"])
        self.assertEqual(
            "https://sede.dipucadiz.es/group/sede/detalle-tramite?tramite=761",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("DIPUCADIZ_CLAVE_PUBLIC_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())
        self.assertIn("sin e2e", target["limitations"].lower())

    def test_caceres_instancia_general_binds_exact_qa_launch_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0147")
        self.assertEqual("diputacion-caceres-portal", target["portalId"])
        self.assertEqual("diputacion-caceres-instancia-general", target["profileId"])
        self.assertEqual(
            "https://sede.dip-caceres.es/carpetaCiudadano/fichaprocedimiento.do?idproc=341",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("DIP_CACERES_CLAVE_PUBLIC_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())
        self.assertIn("sin e2e", target["limitations"].lower())

    def test_diputacion_alava_binds_exact_registro_comun_qa_start_without_signer_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0140")
        self.assertEqual("diputacion-alava-portal", target["portalId"])
        self.assertEqual("diputacion-alava-registro-comun", target["profileId"])
        self.assertEqual("https://egoitza.araba.eus/izapidetu/at/01/es/0000301", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("ALAVA_EGOITZA_REGISTRO_COMUN_QA_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-18", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("dinámic", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_bizkaia_instancia_generica_binds_exact_giltza_qa_navigation_without_sensitive_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0176")
        profiles = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))["profiles"]
        profile = next(item for item in profiles if item["profileId"] == "diputacion-bizkaia-instancia-generica")

        self.assertEqual("diputacion-bizkaia-sede", target["portalId"])
        self.assertEqual("diputacion-bizkaia-instancia-generica", target["profileId"])
        self.assertEqual(
            "https://appsec.ebizkaia.eus/JXSS001C/?procedimiento=1664&formulario=4912&idioma=C&sede=S",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("BIZKAIA_INSTANCIA_GENERICA_GILTZA_QA_NAVIGATION", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertEqual(["https://appsec.ebizkaia.eus"], profile["initiatorOrigins"])
        self.assertEqual(["https://eidasbiz.izenpe.com"], profile["redirectOrigins"])
        self.assertEqual(["https://appstac.ebizkaia.eus"], profile["trustedBrowseOrigins"])
        self.assertEqual([], profile["capabilities"])
        self.assertIsNone(profile["clientAuthPolicy"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())


    def test_aemet_profile_binds_only_the_local_certificate_login(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0024")
        self.assertEqual("age-agencia-estatal-de-meteorologia-aemet", target["portalId"])
        self.assertEqual("aemet-public-solicitud-navigation", target["profileId"])
        self.assertEqual("https://sede.aemet.gob.es/AEMET/es/GestionPeticiones/home", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("AEMET_SEDE_CERTIFICATE_LOGIN_PUBLIC_BOUNDARY", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-11-08", target["reviewedOn"])
        self.assertEqual(
            ["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE", "MINIAPPLET"],
            target["observedMechanisms"],
        )
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("nonce", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_oepm_protegeo_profile_binds_exact_public_launch_without_sensitive_mechanisms(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        oepm = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-oficina-espanola-de-patentes-y-marcas"
        )
        self.assertEqual("ES-PUB-0082", oepm["inventoryId"])
        self.assertEqual("oepm-protegeo-general", oepm["profileId"])
        self.assertEqual(
            "https://sede.oepm.gob.es/ProtegeOWeb/inicio.html?tipoTramite=SOLIC_PROP_GEN_OEPM",
            oepm["entryUrl"],
        )
        self.assertNotIn("launchUrl", oepm)
        self.assertEqual("OEPM_PROTEGEO_PUBLIC_LAUNCH", oepm["protocolFamily"])
        self.assertEqual("E2E_PENDING", oepm["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", oepm["inventoryStatus"])
        self.assertEqual("REVIEWED", oepm["discoveryState"])
        self.assertEqual("2026-08-17", oepm["reviewedOn"])
        self.assertEqual([], oepm["observedMechanisms"])
        self.assertEqual([], oepm["observedSignatureFormats"])
        self.assertIn("qa_only", oepm["limitations"].lower())
        self.assertIn("e2e", oepm["limitations"].lower())


    def test_cmt_public_navigation_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0031"
        )
        self.assertEqual("age-comisionado-para-el-mercado-de-tabacos-cmt", target["portalId"])
        self.assertEqual("cmt-public-navigation", target["profileId"])
        self.assertEqual("https://sede.cmt.gob.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CLIENT_TLS_AUTH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-11-08", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())

        profiles = json.loads(SITE_PROFILES.read_text())["profiles"]
        profile = next(item for item in profiles if item["profileId"] == "cmt-public-navigation")
        self.assertEqual("VERIFIED_CONTRACT", profile["compatibilityStatus"])
        self.assertEqual("QA_ONLY", profile["activation"])
        self.assertEqual("https://sede.cmt.gob.es/", profile["startUrl"])
        self.assertEqual(["https://sede.cmt.gob.es"], profile["initiatorOrigins"])
        self.assertEqual([], profile["redirectOrigins"])
        self.assertEqual([], profile["trustedBrowseOrigins"])
        self.assertEqual([], profile["endpoints"])
        self.assertEqual([], profile["operationPolicies"])
        self.assertEqual(["CLIENT_TLS_AUTH"], profile["capabilities"])
        self.assertEqual("99006", profile["clientAuthPolicy"]["fixedQueryParameters"]["entidad"])
        self.assertEqual({
            "allowedKeyAlgorithms": ["RSA", "EC"],
            "requireDigitalSignatureKeyUsage": True,
        }, profile["certificateRules"])


    def test_castilla_leon_quju_binds_exact_public_form_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        quju = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "castilla-leon-tramita"
        )
        self.assertEqual("ES-PUB-0102", quju["inventoryId"])
        self.assertEqual("castilla-leon-quju-public", quju["profileId"])
        self.assertEqual("https://presidencia.jcyl.es/QUJU?O=1", quju["entryUrl"])
        self.assertNotIn("launchUrl", quju)
        self.assertEqual("JCYL_QUJU_PUBLIC_FORM_BOUNDARY", quju["protocolFamily"])
        self.assertEqual("E2E_PENDING", quju["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", quju["inventoryStatus"])
        self.assertEqual("REVIEWED", quju["discoveryState"])
        self.assertEqual("2026-08-19", quju["reviewedOn"])
        self.assertEqual([], quju["observedMechanisms"])
        self.assertEqual([], quju["observedSignatureFormats"])
        self.assertIn("qa_only", quju["limitations"].lower())
        self.assertIn("no_verificado", quju["limitations"].lower())


    def test_sepes_binds_current_transportes_public_page_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0045")
        self.assertEqual("sepes-transportes-public-complaints", target["profileId"])
        self.assertEqual(
            "https://sede.transportes.gob.es/grupo-transportes/entidad-publica-empresarial-suelo-sepes/quejas-reclamaciones",
            target["entryUrl"],
        )
        self.assertEqual("https://sede.transportes.gob.es/MFOM.Sisgest/autenticacion.aspx", target["launchUrl"])
        self.assertEqual("CLIENT_TLS_AUTH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-11-08", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("procedurekey=7601", target["limitations"].lower())

    def test_dgsfp_public_sede_binds_exact_qa_navigation(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0042")
        self.assertEqual("dgsfp-sede-public-home", target["profileId"])
        self.assertEqual("https://www.sededgsfp.gob.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("DGSFP_PUBLIC_SEDE_NAVIGATION", target["protocolFamily"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-11-08", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())

    def test_aesa_solicitud_general_binds_public_launch_without_unproven_signing_abi(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        aesa = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0025")
        self.assertEqual("age-agencia-estatal-de-seguridad-aerea-aesa", aesa["portalId"])
        self.assertEqual("aesa-solicitud-general-public", aesa["profileId"])
        self.assertEqual(
            "https://sede.seguridadaerea.gob.es/sede-aesa/catalogo-de-procedimientos/solicitud-general",
            aesa["entryUrl"],
        )
        self.assertNotIn("launchUrl", aesa)
        self.assertEqual("AESA_SOLICITUD_GENERAL_PUBLIC_LAUNCH", aesa["protocolFamily"])
        self.assertEqual("E2E_PENDING", aesa["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", aesa["inventoryStatus"])
        self.assertEqual("REVIEWED", aesa["discoveryState"])
        self.assertEqual("2026-11-08", aesa["reviewedOn"])
        self.assertEqual(
            ["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"],
            aesa["observedMechanisms"],
        )
        self.assertEqual([], aesa["observedSignatureFormats"])
        self.assertIn("qa_only", aesa["limitations"].lower())
        self.assertIn("client_tls_auth", aesa["limitations"].lower())
        self.assertIn("formato", aesa["limitations"].lower())

    def test_adif_binds_exact_public_home_without_auth_or_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        adif = next(
            entry for entry in catalog["entries"]
            if entry["inventoryId"] == "ES-PUB-0021"
        )
        self.assertEqual("age-administrador-de-infraestructuras-ferroviarias-adif", adif["portalId"])
        self.assertEqual("adif-sede-public-home", adif["profileId"])
        self.assertEqual("https://sede.adif.gob.es/", adif["entryUrl"])
        self.assertNotIn("launchUrl", adif)
        self.assertEqual("ADIF_SEDE_INSTANCIA_GENERAL_PUBLIC_LAUNCH", adif["protocolFamily"])
        self.assertEqual("E2E_PENDING", adif["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", adif["inventoryStatus"])
        self.assertEqual("REVIEWED", adif["discoveryState"])
        self.assertEqual("2026-08-23", adif["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], adif["observedMechanisms"])
        self.assertEqual([], adif["observedSignatureFormats"])
        self.assertIn("qa_only", adif["limitations"].lower())
        self.assertIn("client_tls_auth", adif["limitations"].lower())
        self.assertIn("sign", adif["limitations"].lower())

    def test_portal_funciona_binds_exact_public_home_without_auth_or_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        funciona = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-portal-funciona"
        )
        self.assertEqual("ES-PUB-0084", funciona["inventoryId"])
        self.assertEqual("portal-funciona-public-home", funciona["profileId"])
        self.assertEqual("https://sede.funciona.gob.es/es/home", funciona["entryUrl"])
        self.assertNotIn("launchUrl", funciona)
        self.assertEqual("OIDC_PKCE_AUTENTICA_SAML_CLIENT_TLS_BOUNDARY", funciona["protocolFamily"])
        self.assertEqual("E2E_PENDING", funciona["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", funciona["inventoryStatus"])
        self.assertEqual("REVIEWED", funciona["discoveryState"])
        self.assertEqual("2026-08-17", funciona["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], funciona["observedMechanisms"])
        self.assertEqual([], funciona["observedSignatureFormats"])
        self.assertIn("qa_only", funciona["limitations"].lower())
        self.assertIn("auth-api.redsara.es", funciona["limitations"].lower())
        self.assertIn("fnc", funciona["limitations"].lower())
        self.assertIn("e2e", funciona["limitations"].lower())


    def test_ourense_general_request_binds_exact_clave_client_tls_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0165")

        self.assertEqual("diputacion-ourense-sede", target["portalId"])
        self.assertEqual("diputacion-ourense-sede", target["profileId"])
        self.assertEqual(
            "https://sede.depourense.es/sta/CarpetaPublic/doEvent?APP_CODE=STA&"
            "PAGE_CODE=CATALOGO&DETALLE=6269000946476474507610&lang=ES",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CLIENT_TLS_AUTH_CLAVE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-20", target["reviewedOn"])
        self.assertIn("CERTIFICATE_ACCESS", target["observedMechanisms"])
        self.assertIn("CLIENT_TLS_AUTH", target["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("firma", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_diputacion_sevilla_clave_client_tls_profile_binds_exact_catalog_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0170")

        self.assertEqual("diputacion-sevilla-sede", target["portalId"])
        self.assertEqual("diputacion-sevilla-sede", target["profileId"])
        self.assertEqual("https://sedeelectronicadipusevilla.es", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CLIENT_TLS_AUTH_CLAVE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", target["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("autofirma", target["limitations"].lower())

    def test_diputacion_a_coruna_x004_clave_client_tls_profile_binds_exact_catalog_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0152")

        self.assertEqual("diputacion-a-coruna-portal", target["portalId"])
        self.assertEqual("diputacion-a-coruna-solicitud-general", target["profileId"])
        self.assertEqual("https://www.dacoruna.gal/portada", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CLIENT_TLS_AUTH_CLAVE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertIn("CLIENT_TLS_AUTH", target["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("firma", target["limitations"].lower())

    def test_diputacion_palencia_solicitud_general_binds_exact_pending_preauth_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0166")
        self.assertEqual("diputacion-palencia-sede", target["portalId"])
        self.assertEqual("diputacion-palencia-solicitud-general", target["profileId"])
        self.assertEqual(
            "https://sede.diputaciondepalencia.es/opensiac/informacionpublica/tramitacion.action?tramitacionForm.id=5",
            target["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-20", target["reviewedOn"])
        self.assertEqual("CLAVE_PREAUTH_NAVIGATION", target["protocolFamily"])
        self.assertIn("AUTOFIRMA", target["observedMechanisms"])
        self.assertIn("CERTIFICATE_ACCESS", target["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])

    def test_el_hierro_solicitud_general_binds_exact_pending_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0125")
        self.assertEqual("el-hierro-portal-institucional", target["portalId"])
        self.assertEqual("el-hierro-solicitud-general", target["profileId"])
        self.assertEqual(
            "https://elhierro.sedelectronica.es/catalog/tw/7944e884-3b98-48fc-abcd-d6db6ef8bd71",
            target["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertEqual("NO_VERIFICADO", target["protocolFamily"])
        self.assertEqual(["D12", "I05A", "I05B"], target["evidenceIds"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("no_verificado", target["limitations"].lower())


    def test_diputacion_avila_instancia_general_binds_exact_pending_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0143")
        self.assertEqual("diputacion-avila-portal", target["portalId"])
        self.assertEqual("diputacion-avila-instancia-general", target["profileId"])
        self.assertEqual(
            "https://diputacionavila.sedelectronica.es/catalog/tw/5161fa8d-970e-4b48-a506-b2ac34ceafe5",
            target["entryUrl"],
        )
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-18", target["reviewedOn"])

    def test_diputacion_salamanca_profile_binds_exact_pending_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0168")

        self.assertEqual("diputacion-salamanca-instancia-general", target["profileId"])
        self.assertEqual("diputacion-salamanca-sede", target["portalId"])
        self.assertEqual(
            "https://sede.diputaciondesalamanca.gob.es/moad/oficina-moad/tramites/acceso.do?id=12183&entity=1496&siteCode=DIPT_SALAM_SEDE",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertIn("CERTIFICATE_ACCESS", target["observedMechanisms"])
        self.assertIn("ELECTRONIC_SIGNATURE", target["observedMechanisms"])
        self.assertEqual(["CADES"], target["observedSignatureFormats"])

    def test_diputacion_teruel_profile_binds_exact_pending_navigation_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0173")

        self.assertEqual("diputacion-teruel-instancia-general", target["profileId"])
        self.assertEqual("diputacion-teruel-sede", target["portalId"])
        self.assertEqual(
            "https://dpteruel.sedelectronica.es/catalog/tw/5161fa8d-970e-4b48-a506-b2ac34ceafe5",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("TERUEL_SEDE_INSTANCIA_GENERAL_PUBLIC_LAUNCH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("no_verificado", target["limitations"].lower())

    def test_diputacion_guadalajara_instancia_general_binds_exact_bounded_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0156")
        self.assertEqual("diputacion-guadalajara-sede", target["portalId"])
        self.assertEqual("diputacion-guadalajara-instancia-general", target["profileId"])
        self.assertEqual(
            "https://dguadalajara.sedelectronica.es/catalog/tw/5161fa8d-970e-4b48-a506-b2ac34ceafe5",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertEqual("NO_VERIFICADO", target["protocolFamily"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("pasarela-ident", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_comercio_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-secretaria-de-estado-de-comercio"
        )
        self.assertEqual("ES-PUB-0087", target["inventoryId"])
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual(
            "https://sede.mineco.gob.es/es/procedimientos-y-servicios-electronicos/areas-tematicas/comercio/detalle-procedimiento?val=3057517",
            target["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())


    def test_digital_sede_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-sede-electronica-de-la-s-e-de-digitalizacion-e-inteligencia-artificial-y-s-e-de-telecomunica"
        )
        self.assertEqual("ES-PUB-0089", target["inventoryId"])
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual("https://sedediatid.digital.gob.es/es-es/Paginas/Index.aspx", target["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())


    def test_hacienda_central_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        hacienda = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-sede-electronica-central-del-ministerio"
        )
        self.assertEqual("ES-PUB-0088", hacienda["inventoryId"])
        self.assertEqual("reg-age-redsara", hacienda["profileId"])
        self.assertEqual("https://sede.hacienda.gob.es/", hacienda["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", hacienda["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", hacienda["protocolFamily"])
        self.assertEqual("E2E_PENDING", hacienda["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", hacienda["inventoryStatus"])
        self.assertEqual("REVIEWED", hacienda["discoveryState"])
        self.assertEqual("2026-08-17", hacienda["reviewedOn"])
        self.assertEqual([], hacienda["observedMechanisms"])
        self.assertEqual([], hacienda["observedSignatureFormats"])
        self.assertIn("reg-age", hacienda["limitations"].lower())
        self.assertIn("qa", hacienda["limitations"].lower())
        self.assertIn("e2e", hacienda["limitations"].lower())


    def test_tesoro_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(
            entry for entry in catalog["entries"]
            if entry["portalId"] == "age-tesoro-publico"
        )
        self.assertEqual("ES-PUB-0091", target["inventoryId"])
        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual(
            "https://www.tesoropublico.gob.es/es/servicios/adhesion-al-codigo-de-buenas-practicas-para-deudores-hipotecarios-en-riesgo-de",
            target["entryUrl"],
        )
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-17", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())


    def test_comunidad_madrid_registro_general_binds_exact_qa_launch_only(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0012")

        self.assertEqual("comunidad-madrid-sede", target["portalId"])
        self.assertEqual("comunidad-madrid-registro-general", target["profileId"])
        self.assertEqual(
            "https://gestiona.comunidad.madrid/ereg_virtual_presenta/run/j/InicioDistribuidor.icm",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("MADRID_EREG_MULTIPART_ROUTER", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-19", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("formato", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())


    def test_junta_andalucia_vea_peg_profile_binds_exact_public_start(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0093")

        self.assertEqual("junta-andalucia-sede", target["portalId"])
        self.assertEqual("junta-andalucia-vea-peg", target["profileId"])
        self.assertEqual(
            "https://veaja.cloud.juntadeandalucia.es/inicio/procedimiento-detalle/PEG_VEA",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("VEA_CLIENT_TLS_AUTH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-28", target["reviewedOn"])
        self.assertEqual(
            [
                "AUTOFIRMA",
                "AUTOSCRIPT",
                "CERTIFICATE_ACCESS",
                "CLIENT_TLS_AUTH",
                "ELECTRONIC_SIGNATURE",
            ],
            target["observedMechanisms"],
        )
        self.assertEqual([], target["observedSignatureFormats"])
        limitations = target["limitations"].lower()
        self.assertIn("client_tls_auth", limitations)
        self.assertIn("solo en qa", limitations)
        self.assertIn("falta e2e", limitations)


    def test_fuerteventura_pades_profile_binds_exact_qa_pending_contract(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        entry = next(item for item in catalog["entries"] if item["inventoryId"] == "ES-PUB-0134")

        self.assertEqual("fuerteventura-sede-electronica", entry["portalId"])
        self.assertEqual("fuerteventura-sede-electronica", entry["profileId"])
        self.assertEqual(
            "https://sede.cabildofuer.es/eAdmin/Registrar.do?action=comenzar&tipoReg=1",
            entry["entryUrl"],
        )
        self.assertNotIn("launchUrl", entry)
        self.assertEqual("MINIAPPLET_LOCAL_PADES", entry["protocolFamily"])
        self.assertEqual("E2E_PENDING", entry["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", entry["inventoryStatus"])
        self.assertEqual(["PADES"], entry["observedSignatureFormats"])
        self.assertIn("AUTOFIRMA", entry["observedMechanisms"])
        self.assertIn("MINIAPPLET", entry["observedMechanisms"])
        self.assertEqual("2026-08-18", entry["reviewedOn"])
        self.assertIn("e2e", entry["limitations"].lower())


    def test_asturias_sede_redirect_navigation_profile_binds_exact_public_start(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0096")

        self.assertEqual("asturias-sede-tramite-autofirma", target["portalId"])
        self.assertEqual("asturias-sede-tramite-navigation", target["profileId"])
        self.assertEqual(
            "https://sede.asturias.es/ast/-/dboid-6269000011903512107573",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("ASTURIAS_SEDE_MIPRINCIPADO_REDIRECT_NAVIGATION", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("2026-08-19", target["reviewedOn"])
        self.assertEqual(["ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("tramita.asturias.es", target["limitations"].lower())

    def test_mineco_instancia_generica_binds_exact_qa_profile(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0065")

        self.assertEqual("ministerio-economia-instancia-generica", target["profileId"])
        self.assertEqual(
            "https://serviciosede.mineco.gob.es/FB/Home.aspx?control=161_IG",
            target["entryUrl"],
        )
        self.assertEqual("MINIAPPLET_LOCAL_PADES", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual(["PADES"], target["observedSignatureFormats"])
        self.assertIn("AUTOFIRMA", target["observedMechanisms"])
        self.assertIn("MINIAPPLET", target["observedMechanisms"])
        self.assertIn("CLIENT_TLS_AUTH", target["observedMechanisms"])
        self.assertEqual("2026-08-17", target["reviewedOn"])


    def test_enaire_public_sede_binds_exact_qa_boundary_without_sensitive_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0044")

        self.assertEqual("enaire-sede-public", target["profileId"])
        self.assertEqual("https://enaire.sede.gob.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("ENAIRE_CLAVE_AUTOFIRMA_PUBLIC_BOUNDARY", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-24", target["reviewedOn"])
        self.assertEqual(["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_fnmt_general_form_reg_age_alias_binds_exact_qa_launch(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0048")

        self.assertEqual("reg-age-redsara", target["profileId"])
        self.assertEqual("https://www.sede.fnmt.gob.es/tramites/formulario-proposito-general", target["entryUrl"])
        self.assertEqual("https://reg.redsara.es/es/", target["launchUrl"])
        self.assertEqual("DELEGACION_REG_AGE", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-24", target["reviewedOn"])
        self.assertEqual([], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("reg-age", target["limitations"].lower())
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_guardia_civil_public_sede_binds_exact_qa_boundary_without_sensitive_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0040")

        self.assertEqual("guardia-civil-sede-public", target["profileId"])
        self.assertEqual("https://sede.guardiacivil.gob.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("GUARDIA_CIVIL_CLAVE_AUTOFIRMA_PUBLIC_BOUNDARY", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-23", target["reviewedOn"])
        self.assertEqual(["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_csd_public_sede_binds_exact_qa_boundary_without_sensitive_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0036")

        self.assertEqual("csd-sede-public", target["profileId"])
        self.assertEqual("https://sede.csd.gob.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CSD_AUTOFIRMA_PUBLIC_BOUNDARY", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-23", target["reviewedOn"])
        self.assertEqual(["AUTOFIRMA", "CERTIFICATE_ACCESS", "ELECTRONIC_SIGNATURE"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_csn_public_sede_profile_binds_exact_qa_launch_without_sensitive_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0034")

        self.assertEqual("csn-sede-public", target["profileId"])
        self.assertEqual("https://sede.csn.gob.es/", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("NO_VERIFICADO", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-23", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())

    def test_cordoba_solicitud_generica_binds_exact_public_form_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0151")
        self.assertEqual("diputacion-cordoba-portal", target["portalId"])
        self.assertEqual("diputacion-cordoba-solicitud-generica", target["profileId"])
        self.assertEqual(
            "https://sede.dipucordoba.es/diputacion/tramites/procedimiento/8876/solicitud-generica",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("DIPCORDOBA_EPRINSA_PUBLIC_FORM", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa-only", target["limitations"].lower())
        self.assertIn("client_tls_auth", target["limitations"].lower())
        self.assertIn("sin e2e", target["limitations"].lower())

    def test_gipuzkoa_registro_profile_binds_exact_public_start_without_sensitive_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0157")

        self.assertEqual("diputacion-gipuzkoa-sede", target["portalId"])
        self.assertEqual("diputacion-gipuzkoa-registro-public", target["profileId"])
        self.assertEqual(
            "https://egoitza.gipuzkoa.eus/WAS/CORP/WATTramiteakWEB/inicio.do?idioma=C&app=00001",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("GILTZA_OAUTH_DELEGATED_CLIENT_TLS", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-19", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa_only", target["limitations"].lower())
        self.assertIn("eidas2.izenpe.com", target["limitations"].lower())
        self.assertIn("post", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_segovia_registro_binds_exact_qa_clave_login_without_signing_capability(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0169")
        profiles = json.loads(SITE_PROFILES.read_text(encoding="utf-8"))["profiles"]
        profile = next(item for item in profiles if item["profileId"] == "diputacion-segovia-registro")

        self.assertEqual("diputacion-segovia-sede", target["portalId"])
        self.assertEqual("diputacion-segovia-registro", target["profileId"])
        self.assertEqual(2, profile["profileVersion"])
        self.assertEqual("https://sede.dipsegovia.es/registro", target["entryUrl"])
        self.assertNotIn("launchUrl", target)
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual("VERIFIED_CONTRACT", profile["compatibilityStatus"])
        self.assertEqual("QA_ONLY", profile["activation"])
        self.assertEqual(["https://sede.dipsegovia.es"], profile["initiatorOrigins"])
        self.assertEqual(["https://pasarela.clave.gob.es"], profile["redirectOrigins"])
        self.assertEqual([], profile["trustedBrowseOrigins"])
        self.assertEqual(["CLIENT_TLS_AUTH"], profile["capabilities"])
        self.assertEqual([], profile["operationPolicies"])
        self.assertEqual("POST", profile["clientAuthPolicy"]["requestMethod"])
        self.assertEqual(
            ["https://pasarela.clave.gob.es/Proxy2/ServiceRedirect"],
            profile["clientAuthPolicy"]["sourceUrls"],
        )


    def test_importass_client_tls_profile_binds_exact_ipce_boundary(self) -> None:
        catalog = GENERATOR.generate(SOURCE, SITE_PROFILES)
        target = next(entry for entry in catalog["entries"] if entry["inventoryId"] == "ES-PUB-0006")

        self.assertEqual("tgss-importass", target["portalId"])
        self.assertEqual("tgss-importass-client-auth", target["profileId"])
        self.assertEqual(
            "https://portal.seg-social.gob.es/wps/myportal/importass/importass/personal/",
            target["entryUrl"],
        )
        self.assertNotIn("launchUrl", target)
        self.assertEqual("CLIENT_TLS_AUTH", target["protocolFamily"])
        self.assertEqual("E2E_PENDING", target["catalogStatus"])
        self.assertEqual("IMPLEMENTED_NOT_E2E", target["inventoryStatus"])
        self.assertEqual("REVIEWED", target["discoveryState"])
        self.assertEqual("2026-08-21", target["reviewedOn"])
        self.assertEqual(["CERTIFICATE_ACCESS", "CLIENT_TLS_AUTH"], target["observedMechanisms"])
        self.assertEqual([], target["observedSignatureFormats"])
        self.assertIn("qa", target["limitations"].lower())
        self.assertIn("firma", target["limitations"].lower())
        self.assertIn("e2e", target["limitations"].lower())

    def test_reviewed_on_requires_strict_non_future_iso_date(self) -> None:
        from datetime import date

        self.assertIsNone(GENERATOR._reviewed_on({"surface_key": "s", "reviewed_at": "NO_VERIFICADO"}))
        self.assertEqual("2026-08-21", GENERATOR._reviewed_on({"surface_key": "s", "reviewed_at": "2026-08-21"}))
        for invalid in ("", "not-a-date", "2026/08/21", "2026-8-1", "2026-02-30", "2099-01-01", None, 20260821, date(2026, 8, 21)):
            with self.subTest(reviewed_at=invalid):
                with self.assertRaises(ValueError):
                    GENERATOR._reviewed_on({"surface_key": "s", "reviewed_at": invalid})


if __name__ == "__main__":
    unittest.main()


if __name__ == "__main__":
    unittest.main()
