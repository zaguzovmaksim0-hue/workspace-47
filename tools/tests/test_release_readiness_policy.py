"""Static release-policy tripwires; a pass is not device or signature acceptance."""
from copy import deepcopy
from pathlib import Path
import random
import re
import unicodedata
import unittest
import xml.etree.ElementTree as ET

if __package__:
    from . import test_locale_eu_resources as locale_contract
else:  # discovery with -s tools/tests
    import test_locale_eu_resources as locale_contract

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / "app/src/main"
RES = MAIN / "res"
LOCALES = ("values", "values-ca", "values-en", "values-eu", "values-gl")
ANDROID = "{http://schemas.android.com/apk/res/android}"
COMPONENTS = {"activity", "activity-alias", "service", "provider", "receiver"}

# The only reviewed unpermissioned entry points. Names alone are insufficient:
# widening an existing entry point's filters must be reviewed as a new contract.
PUBLIC_COMPONENTS = {
    ("activity", ".MainActivity"): (
        (
            ("action", "name", "android.intent.action.MAIN"),
            ("category", "name", "android.intent.category.LAUNCHER"),
        ),
    ),
    ("activity", ".afirma.external.ExternalAfirmaEntryActivity"): (
        (
            ("action", "name", "android.intent.action.VIEW"),
            ("category", "name", "android.intent.category.BROWSABLE"),
            ("category", "name", "android.intent.category.DEFAULT"),
            ("data", "scheme", "afirma"),
        ),
    ),
    ("activity", ".signing.share.ShareSignEntryActivity"): (
        (
            ("action", "name", "android.intent.action.SEND"),
            ("category", "name", "android.intent.category.DEFAULT"),
            ("data", "mimeType", "application/pdf"),
        ),
        (
            ("action", "name", "android.intent.action.SEND"),
            ("category", "name", "android.intent.category.DEFAULT"),
            ("data", "mimeType", "application/xml"),
        ),
        (
            ("action", "name", "android.intent.action.SEND"),
            ("category", "name", "android.intent.category.DEFAULT"),
            ("data", "mimeType", "text/xml"),
        ),
        (
            ("action", "name", "android.intent.action.SEND_MULTIPLE"),
            ("category", "name", "android.intent.category.DEFAULT"),
            ("data", "mimeType", "application/pdf"),
        ),
    ),
    ("receiver", ".widget.FirmaStatusWidgetProvider"): (
        (
            ("action", "name", "android.appwidget.action.APPWIDGET_UPDATE"),
        ),
    ),
}

# Compare human-facing text, not technical resource IDs, official source URLs,
# or registry data. Include regional/English equivalents of the rejected labels.
JARGON = re.compile(
    r"\b(?:tls|web[\s-]*view|perfil(?:es|s)?|profil(?:e|es|a|ak|aren)?|"
    r"solo navegacion|nomes navegacio|so navegacion|"
    r"(?:browse|browsing|navigation)[ -]only|"
    r"nabigazi(?:oa|orako) (?:bakarrik|soilik))\b"
)
CATALOG_REF = re.compile(r"\bR\.(?:string|plurals|array)\.(\w+)")

def require(ok, message):
    if not ok:
        raise ValueError(message)


def manifest_contract(manifest):
    app = manifest.find("application")
    require(app is not None, "missing application")
    require(app.get(ANDROID + "debuggable", "false") == "false", "application: debuggable")
    require(app.get(ANDROID + "usesCleartextTraffic") == "false", "application: cleartext")
    require(app.get(ANDROID + "networkSecurityConfig") == "@xml/network_security_config",
            "application: network config was removed or changed")
    found = set()
    for node in app:
        if node.tag not in COMPONENTS:
            continue
        key = (node.tag, node.get(ANDROID + "name"))
        exported = node.get(ANDROID + "exported")
        filters = node.findall("intent-filter")
        if exported == "false" or (exported is None and not filters):
            continue
        require(exported == "true", f"{key}: export must be an explicit literal")
        require(key in PUBLIC_COMPONENTS and key not in found, f"{key}: unreviewed export")
        expected_filters = sorted(
            tuple(sorted((tag, ((ANDROID + name, value),)) for tag, name, value in flt))
            for flt in PUBLIC_COMPONENTS[key]
        )
        require(len(filters) == len(expected_filters), f"{key}: changed public filter count")
        actual_filters = sorted(
            tuple(sorted((child.tag, tuple(sorted(child.attrib.items()))) for child in flt))
            for flt in filters
        )
        require(actual_filters == expected_filters, f"{key}: changed public intent contract")
        # Never pass this entry activity another exported component's identity.
        require(node.get(ANDROID + "targetActivity") is None, f"{key}: unexpected target")
        found.add(key)
    require(found == PUBLIC_COMPONENTS.keys(), "missing public entry point")


def release_contract(gradle, rules):
    # Scoped source tripwire for this build script; not a Gradle evaluator.
    kotlin = re.sub(r"/\*.*?\*/|(?m:^\s*//[^\n]*)", "", gradle, flags=re.DOTALL)
    blocks = list(re.finditer(r"^(?P<i>[ \t]*)release\s*\{\s*$\n(?P<body>.*?)^(?P=i)\}", kotlin,
                              flags=re.MULTILINE | re.DOTALL))
    require(len(blocks) == 1, "expected one release build type")
    body = blocks[0].group("body")
    for flag, value in (("isDebuggable", "false"), ("isMinifyEnabled", "true")):
        assignments = re.findall(rf"(?m)^[ \t]*{flag}\s*=\s*([^\s/;]+)", body)
        require(assignments == [value], f"release: {flag} must be {value}")
    require(re.search(r'proguardFiles\s*\(\s*getDefaultProguardFile\s*\(\s*'
                      r'"proguard-android-optimize\.txt"\s*\)\s*,\s*"proguard-rules\.pro"', body),
            "release: R8 config is not wired")
    for flag in ("ENABLE_WEBVIEW_CONTENTS_DEBUGGING", "ENABLE_WS024_QA_TUNNEL"):
        assignments = re.findall(r'buildConfigField\s*\(\s*"boolean"\s*,\s*"' + flag +
                                 r'"\s*,\s*"([^"]+)"\s*\)', body)
        require(assignments == ["false"], f"release: {flag} must be false")
    active = "\n".join(line.partition("#")[0].strip() for line in rules.splitlines())
    require(not re.search(r"(?m)^-(?:dontshrink|dontoptimize|dontobfuscate|ignorewarnings)\b", active),
            "R8 disabled globally or warnings ignored")
    require(not re.search(r"(?m)^-dontwarn(?:\s+\*{1,3})?[ \t]*$", active),
            "blanket -dontwarn rule")
    for namespace in ("org.bouncycastle", "org.apache.xml.security", "com.tom_roush"):
        require(re.search(r"(?m)^-keep\s+class\s+" + re.escape(namespace) + r"\.\*\*\s*\{", active),
                f"R8: review before removing reflection rules for {namespace}")


def catalog_copy(name, value):
    folded = unicodedata.normalize("NFKD", value.casefold())
    folded = " ".join("".join(c for c in folded if not unicodedata.combining(c)).split())
    hit = JARGON.search(folded)
    require(not hit, f"{name}: catalog jargon: {hit.group() if hit else ''}")


def locale_signatures(directory, *, default=False):
    signatures = {}
    for (_, name), entry in locale_contract.inventory(directory, defaults=default).items():
        parts = locale_contract.value_items(entry)
        formatted = entry.get("formatted", "true") != "false"
        signatures[(entry.tag, name)] = (formatted, {
            index: locale_contract.format_signature("".join(item.itertext())) if formatted else None
            for index, item in parts.items()
        })
    require(bool(signatures), f"{directory}: empty locale")
    return signatures


def compare_locale(expected, actual):
    require(expected.keys() == actual.keys(),
            f"missing/extra text keys: {sorted(expected.keys() ^ actual.keys())[:5]}")
    for key in expected:
        require(expected[key] == actual[key], f"{key}: changed format or plural/array item")


class ReleaseReadinessPolicy(unittest.TestCase):
    def test_release_crypto_smoke_expected_methods_match_instrumentation(self):
        source = (ROOT / "app/src/androidTest/java/dev/junta/firmamobile/ReleaseCryptoSmokeInstrumentedTest.kt").read_text()
        script = (ROOT / "scripts/ci/release-r8-smoke.sh").read_text()
        methods = set(re.findall(r"@Test\s+fun (\w+)\(", source))
        expected = re.search(r"expected = \{([^}]+)\}", script).group(1)
        self.assertEqual(methods, set(re.findall(r'"(\w+)"', expected)))
        self.assertIn(f"OK ({len(methods)} tests)", script)
        self.assertEqual(len(methods), 6)
        self.assertIn("importedEcKeysRoundTripInAllThreeContainersAndRejectWrongAlgorithms", methods)
        self.assertIn("pkcs12ImportRejectsUnsupportedSecp256k1", methods)

    def test_crypto_smoke_jdk_annotation_suppression_is_exact_and_test_only(self):
        script = (ROOT / "scripts/ci/release-r8-smoke.sh").read_text()
        production_rules = (ROOT / "app/proguard-rules.pro").read_text()
        jdk_type = "javax.lang.model.element.Modifier"
        rule = f"-dontwarn {jdk_type}"
        self.assertEqual(re.findall(r"(?m)^[ \t]*'(-dontwarn [^']+)'", script), [rule])
        self.assertIn(f"'{rule}' >\"$scratch/test-only.pro\"", script)
        self.assertIn("release.testProguardFile(new File(work, 'test-only.pro'))", script)
        self.assertNotIn(jdk_type, production_rules)

    def test_release_source_manifest_and_network_policy(self):
        manifest_contract(ET.parse(MAIN / "AndroidManifest.xml").getroot())
        config = ET.parse(RES / "xml/network_security_config.xml").getroot()
        self.assertEqual(config.find("base-config").get("cleartextTrafficPermitted"), "false")
        for entry in config.iter():
            if "cleartextTrafficPermitted" in entry.attrib:
                with self.subTest(entry=entry.tag):
                    self.assertEqual(entry.get("cleartextTrafficPermitted"), "false")

    def test_release_minification_config(self):
        release_contract((ROOT / "app/build.gradle.kts").read_text(),
                         (ROOT / "app/proguard-rules.pro").read_text())

    def test_five_complete_locales_and_format_arguments(self):
        declared = [node.get(ANDROID + "name")
                    for node in ET.parse(RES / "xml/locales_config.xml").getroot()]
        self.assertCountEqual(declared, ["es", "ca", "en", "eu", "gl"])
        expected = locale_signatures(RES / LOCALES[0], default=True)
        for locale in LOCALES[1:]:
            with self.subTest(locale=locale):
                compare_locale(expected, locale_signatures(RES / locale))

    def test_actual_catalog_copy_in_all_languages(self):
        sources = MAIN / "java/dev/junta/firmamobile/catalog"
        referenced = {key for f in sources.rglob("*.kt")
                      for key in CATALOG_REF.findall(f.read_text())}
        self.assertIn("catalog_title", referenced)
        for directory in LOCALES:
            entries = locale_contract.inventory(RES / directory, defaults=directory == "values")
            for (_, name), entry in entries.items():
                if name.startswith("catalog_") or name in referenced:
                    for part in locale_contract.value_items(entry).values():
                        with self.subTest(locale=directory, resource=name):
                            catalog_copy(name, "".join(part.itertext()))

    def test_seeded_mutations_reject_changed_export_contract(self):
        original = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        rng = random.Random(0xA57A)
        for expected in PUBLIC_COMPONENTS:
            for field in ("extra filter", "extra category", "other component"):
                modified = deepcopy(original)
                app = modified.find("application")
                entry = next(n for n in app if (n.tag, n.get(ANDROID + "name")) == expected)
                suffix = str(rng.getrandbits(30))
                if field == "extra filter":
                    ET.SubElement(entry, "intent-filter")
                elif field == "extra category":
                    ET.SubElement(entry.find("intent-filter"), "category",
                                  {ANDROID + "name": "dev.example.C" + suffix})
                else:
                    ET.SubElement(app, rng.choice(sorted(COMPONENTS)),
                                  {ANDROID + "name": ".Fixture" + suffix,
                                   ANDROID + "exported": "true"})
                with self.subTest(entry=expected, field=field), self.assertRaises(ValueError):
                    manifest_contract(modified)

    def test_changed_argument_or_missing_translation_is_detected(self):
        def signature(string):
            return (True, {"text": locale_contract.format_signature(string)})

        rng = random.Random(0x5C0)
        for index in rng.sample(range(1, 21), 6):
            key = ("string", f"catalog_count_{index}")
            base = {key: signature(f"%{index}$d")}
            for changed in ({}, {key: signature(f"%{index}$s")},
                            {key: signature(f"%{index + 1}$d")}):
                with self.subTest(index=index, changed=changed), self.assertRaises(ValueError):
                    compare_locale(base, changed)

    def test_jargon_and_allowed_neighbors(self):
        for phrase in ("tLs", "WebView", " SÓLO  navegación ", "Perfil", "Browse-only",
                       "Només navegació", "Só navegación", "Nabigazioa soilik"):
            with self.subTest(phrase=phrase), self.assertRaises(ValueError):
                catalog_copy("catalog_fixture", phrase)
        for phrase in ("Abrir sede", "Your certificate", "Visitar o sitio", "https://sede.es"):
            with self.subTest(phrase=phrase):
                catalog_copy("catalog_fixture", phrase)

    def test_build_policy_rejects_disabled_or_detached_rules(self):
        gradle = (ROOT / "app/build.gradle.kts").read_text()
        rules = (ROOT / "app/proguard-rules.pro").read_text()
        for source, config in (
            (gradle.replace("isMinifyEnabled = true", "isMinifyEnabled = false"), rules),
            (gradle.replace('"proguard-rules.pro"', '"other.pro"'), rules),
            (gradle, rules + "\n-dontshrink"),
            (gradle, rules.replace("-keep class org.bouncycastle.", "# removed org.bouncycastle.")),
        ):
            with self.subTest(source_modified=source != gradle, rules_modified=config != rules):
                with self.assertRaises(ValueError):
                    release_contract(source, config)


if __name__ == "__main__":
    unittest.main()
