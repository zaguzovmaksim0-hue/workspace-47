"""Shared resource parity across Spanish defaults and every shipped translation."""

import unittest

from tools.tests.test_locale_eu_resources import (
    ROOT, android_text_signature, format_signature, inventory, value_items,
)


class AllLocaleResourcesTest(unittest.TestCase):
    def test_all_locales_preserve_resource_keys_formats_and_line_escapes(self):
        base = ROOT / "app/src/main/res"
        defaults = inventory(base / "values", defaults=True)
        self.assertTrue(defaults)
        for locale in ("en", "ca", "eu", "gl"):
            with self.subTest(locale=locale):
                translated = inventory(base / f"values-{locale}")
                self.assertEqual(defaults.keys(), translated.keys())
                for key, source in defaults.items():
                    with self.subTest(locale=locale, resource=key):
                        target = translated[key]
                        self.assertEqual(source.tag, target.tag)
                        source_items = value_items(source)
                        target_items = value_items(target)
                        self.assertEqual(source_items.keys(), target_items.keys())
                        for item, element in source_items.items():
                            with self.subTest(item=item):
                                original = "".join(element.itertext())
                                localized = "".join(target_items[item].itertext())
                                if source.get("formatted", "true") != "false":
                                    self.assertEqual(format_signature(original), format_signature(localized))
                                self.assertEqual(android_text_signature(original), android_text_signature(localized))
                                self.assertEqual(original == original.strip(), localized == localized.strip())
