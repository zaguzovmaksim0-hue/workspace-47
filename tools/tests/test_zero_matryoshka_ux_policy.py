"""Protect the single citizen launch path, including translated catalog copy."""
import pathlib
import re
import unittest
import unicodedata
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]
MAIN = ROOT / "app/src/main"
JAVA = MAIN / "java"
LOCALES = ("values", "values-en", "values-ca", "values-gl", "values-eu")
REMOVED = ("PortalOptionsDialog", "onOpenUniversalPortal", "resolveUniversalOpenTarget")
MODE_LABELS = {
    "solo navegación", "modo universal", "perfil", "modo específico del portal",
    "browsing only", "browse only", "navigation only", "universal mode", "profile",
    "només navegació", "mode universal", "perfil del portal",
    "só navegación", "modo específico do portal",
    "nabigazioa soilik", "nabigazio hutsa", "modu unibertsala", "profila",
}


MODE_PHRASES = MODE_LABELS - {"perfil", "profile", "profila"}


def normalized(value):
    return " ".join(unicodedata.normalize("NFKC", value).casefold().split())


class ZeroMatryoshkaUxPolicy(unittest.TestCase):
    def test_removed_mode_routes_never_return_to_production(self):
        files = sorted(JAVA.rglob("*.kt")) + sorted(JAVA.rglob("*.java"))
        self.assertTrue(files)
        for path in files:
            with self.subTest(path=path.relative_to(ROOT)):
                source = path.read_text(encoding="utf-8")
                for symbol in REMOVED:
                    self.assertNotRegex(source, rf"\b{symbol}\b")

    def test_catalog_has_no_secondary_mode_gesture(self):
        catalog = JAVA / "dev/junta/firmamobile/catalog"
        files = sorted(catalog.rglob("*.kt"))
        self.assertTrue((catalog / "CatalogPortalCard.kt").is_file())
        for path in files:
            with self.subTest(path=path.name):
                self.assertNotRegex(
                    path.read_text(encoding="utf-8"),
                    r"\b(?:combinedClickable|onLongClick|detectTapGestures|onLongPress)\b",
                )

    def test_five_locales_have_no_technical_mode_labels(self):
        for locale in LOCALES:
            directory = MAIN / "res" / locale
            self.assertTrue((directory / "catalog_simple_strings.xml").is_file())
            catalog_keys = set()
            for path in sorted(directory.glob("*.xml")):
                for element in ET.parse(path).getroot():
                    name = element.get("name", "")
                    if element.tag not in {"string", "string-array", "plurals"}:
                        continue
                    if name.startswith("catalog_"):
                        catalog_keys.add(name)
                    labels = [element] if element.tag == "string" else list(element)
                    with self.subTest(locale=locale, resource=name):
                        for item in labels:
                            label = normalized("".join(item.itertext()))
                            for phrase in MODE_PHRASES:
                                self.assertNotRegex(label, rf"\b{re.escape(phrase)}\b")
                            if name.startswith(("catalog_", "browser_")):
                                self.assertNotIn(label, MODE_LABELS)
                        self.assertNotRegex(name, r"^catalog_(?:option_|options_|mode_|open_profile|open_universal)")
            self.assertIn("catalog_open_site", catalog_keys)

    def test_no_hardcoded_mode_labels_in_production_ui(self):
        for path in JAVA.rglob("*.kt"):
            if not ({"ui", "catalog"}.intersection(path.relative_to(JAVA).parts)
                    or path.name.startswith("MainActivity")):
                continue
            source = path.read_text(encoding="utf-8")
            for literal in re.findall(r'"([^"\n]*)"', source):
                with self.subTest(path=path.relative_to(ROOT), literal=literal[:80]):
                    label = normalized(literal)
                    self.assertNotIn(label, MODE_LABELS)
                    for phrase in MODE_PHRASES:
                        self.assertNotRegex(label, rf"\b{re.escape(phrase)}\b")


if __name__ == "__main__":
    unittest.main()
