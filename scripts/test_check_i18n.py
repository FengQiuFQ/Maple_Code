"""Regression fixtures for the build-free Android translation checker."""

import importlib.util
from pathlib import Path
import tempfile
import unittest


SPEC = importlib.util.spec_from_file_location("check_i18n", Path(__file__).with_name("check-i18n.py"))
CHECKER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CHECKER)


class ResourceChecksTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix="maple-i18n-regression-")
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        for language in CHECKER.LANGUAGES:
            self.write(language, '<string name="label">Value %1$s</string>')

    def write(self, language, content):
        path = self.root / language / "strings.xml"
        path.parent.mkdir(exist_ok=True)
        path.write_text("<resources>" + content + "</resources>", encoding="utf-8")

    def errors(self):
        return CHECKER.check_resources(self.root)[0]

    def test_indexed_arguments_allow_reordering_but_preserve_types_and_repeated_uses(self):
        signature = CHECKER.format_signature
        self.assertEqual(signature("%1$s %2$d"), signature("%2$d %1$s"))
        self.assertNotEqual(signature("%1$s %1$s"), signature("%1$s"))
        self.assertNotEqual(signature("%1$d"), signature("%1$s"))
        self.assertEqual(signature("%s %<s"), signature("%1$s %1$s"))
        self.assertFalse(signature("100%% complete%n"))

    def test_nontranslatable_brand_is_allowed_without_local_copies(self):
        self.write("values", '<string name="label">Value %1$s</string>'
            '<string name="brand" translatable="false">Maple Code</string>')
        self.assertEqual([], self.errors())

    def test_untranslated_english_duplicate_and_missing_entries_are_reported(self):
        self.write("values", '<string name="label">Untranslated \u4e2d\u6587 %1$s</string>'
            '<string name="label">Duplicate %1$s</string><string name="empty"></string>')
        errors = self.errors()
        for expected in ("untranslated CJK", "duplicate", "empty text", "missing translation"):
            self.assertTrue(any(expected in error for error in errors), errors)

    def test_locale_only_key_and_mismatched_format_are_reported(self):
        self.write("values-b+zh+Hans", '<string name="label">Translated %1$d</string>'
            '<string name="orphan">No default</string>')
        errors = self.errors()
        for expected in ("format argument", "no default English"):
            self.assertTrue(any(expected in error for error in errors), errors)

    def test_plural_arguments_and_template_placeholders_are_checked(self):
        for language in CHECKER.LANGUAGES:
            self.write(language, '<plurals name="count"><item quantity="one">%1$d item</item>'
                '<item quantity="other">%1$d items</item></plurals>'
                '<string name="template">{{query}} {{count}}</string>')
        self.assertEqual([], self.errors())
        self.write("values-b+zh+Hant", '<plurals name="count"><item quantity="other">%1$s items</item></plurals>'
            '<string name="template">{{query}}</string>')
        errors = self.errors()
        for expected in ("format argument", "template placeholders"):
            self.assertTrue(any(expected in error for error in errors), errors)

    def test_invalid_xml_and_formatted_attribute_are_reported(self):
        self.write("values-b+zh+Hans", '<string name="label" formatted="false">Value %1$s</string>')
        self.assertTrue(any("formatted attribute" in error for error in self.errors()))
        self.write("values-b+zh+Hans", '<string name="label">')
        self.assertTrue(self.errors())


if __name__ == "__main__":
    unittest.main()
