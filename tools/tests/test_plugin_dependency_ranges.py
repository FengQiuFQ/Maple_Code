import io
import json
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import plugin_market_audit as audit


class PluginDependencyRangesTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.enterContext(patch.object(audit, "ROOT", self.root))

    def pin(self, name, version, dependencies=None, **fields):
        manifest = dict(name=name, version=version, dependencies=dependencies or {}, **fields)
        archive = self.root / f"{name.replace('/', '__')}-{version}.tgz"
        with tarfile.open(archive, "w:gz") as stream:
            for path, data in (("package.json", json.dumps(manifest).encode()), ("main.js", version.encode())):
                entry = tarfile.TarInfo("package/" + path)
                entry.size = len(data)
                stream.addfile(entry, io.BytesIO(data))
        return dict(name=name, version=version, dependencies=dependencies or {}, archive=archive.name,
                    sri="sha512-" + audit.digest(archive, "sha512", "base64"))

    def test_media_host_projection_requires_the_exact_ordinary_edge(self):
        home = "@deepseek-ai/dsh-home-paths"
        requested = "0.2.1-rc.4 || >=0.2.2-rc.1 <0.3.0-0 || >=0.3.0-alpha.1 <0.4.0-0"
        manifest = {"name": "@ccch1mneyyy/dsh-media", "version": "0.4.0", "dependencies": {home: requested}}
        self.assertTrue(audit.host_provided_dependency(manifest, home, requested))
        for other in (None, dict(manifest, name="other"), dict(manifest, version="0.4.1"), dict(manifest, dependencies={})):
            self.assertFalse(audit.host_provided_dependency(other, home, requested))
        pins = [self.pin(home, "0.3.0-rc.2"), self.pin("image-size", "2.0.2")]
        roots = {home: requested, "image-size": "2.0.2"}
        self.assertEqual(audit.stage_dependencies(self.root / "override", roots, pins,
                         optional_dependencies={home: requested}, consumer_manifest=manifest), {})
        self.assertEqual(audit.stage_dependencies(self.root / "media", roots, pins, consumer_manifest=manifest),
                         {"image-size": "2.0.2"})

    def test_lucide_peer_must_be_present_and_reachable_without_peer_conflicts(self):
        roots = {"lucide-react": "^0.468.0"}
        pins = [self.pin("lucide-react", "0.468.0")]
        self.assertEqual(audit.stage_dependencies(self.root / "missing", roots, pins), {})
        pins.append(self.pin("react", "18.3.1"))
        self.assertEqual(audit.stage_dependencies(self.root / "conflict", roots, pins, peer_dependencies={"react": "^17.0.0"}), {})
        closure = {}
        audit.stage_dependencies(self.root / "ok", roots, pins, closure)
        self.assertEqual(closure, {"node_modules/lucide-react": "0.468.0", "node_modules/react": "18.3.1"})

    def test_prerelease_ranges_match_semver_order_and_exclude_next_compatibility_prerelease(self):
        cases = [
            ("3.18.5", "3.18.5 || 3.19.0 || ^3.20.0-alpha.4", True),
            ("3.20.0-alpha.10", "^3.20.0-alpha.2", True),
            ("3.20.0-alpha.2", "^3.20.0-alpha.10", False),
            ("3.20.0-alpha.2", "3.20.0-alpha.2", True),
            ("3.20.0-alpha.2+build.7", "3.20.0-alpha.2", True),
            ("3.20.0-alpha.beta", "^3.20.0-alpha.2", True),
            ("3.20.0", "^3.20.0-alpha.2", True),
            ("3.20.0-alpha.2", "^3.20.0", False),
            ("4.0.0-alpha.1", "^3.20.0-alpha.2", False),
            ("3.21.0-alpha.1", "~3.20.0-alpha.2", False),
            ("3.20.8-beta.1", "~3.20.0-alpha.2", True),
            ("0.3.0-alpha.1", "^0.2.3-beta.1", False),
            ("0.2.8-alpha.1", "^0.2.3-beta.1", True),
            ("0.0.4-alpha.1", "^0.0.3-beta.1", False),
            ("0.0.3", "^0.0.3-beta.1", True),
            ("1.2.3-alpha.2", "1.2.3-alpha.2.0", False),
            ("1.2.3-alpha.2.0", "^1.2.3-alpha.2", True),
        ]
        for version, requested, expected in cases:
            with self.subTest(version=version, requested=requested):
                self.assertEqual(audit.dependency_matches(version, requested), expected)

    def test_short_and_spaced_ranges_keep_shared_prerelease_floors_and_upper_bounds(self):
        cases = [
            ('3.24.9', '^3.25 || ^4.0', False),
            ('3.25.0-0', '^3.25 || ^4.0', True),
            ('3.25.0-alpha.1', '^3.25 || ^4.0', True),
            ('3.25.0', '^3.25 || ^4.0', True),
            ('3.99.0', '^3.25 || ^4.0', True),
            ('4.0.0-0', '^3.25 || ^4.0', True),
            ('4.0.0-alpha.1', '^3.25 || ^4.0', True),
            ('4.6.6', '^3.25 || ^4.0', True),
            ('4.99.0-alpha.1', '^3.25 || ^4.0', True),
            ('5.0.0-0', '^3.25 || ^4.0', False),
            ('5.0.0-alpha.1', '^3.25 || ^4.0', False),
            ('5.0.0', '^3.25 || ^4.0', False),
            ('0.99.0', '^1', False),
            ('1.0.0-0', '^1', True),
            ('1.0.0-alpha.1', '^1', True),
            ('1.9.0', '^1', True),
            ('2.0.0-0', '^1', False),
            ('2.0.0-alpha.1', '^1', False),
            ('3.99.0', '^4', False),
            ('4.0.0-0', '^4', True),
            ('4.6.6', '^4', True),
            ('5.0.0-0', '^4', False),
            ('0.99.0', '1', False),
            ('1.0.0-0', '1', True),
            ('1.0.0-alpha.1', '1', True),
            ('1.99.0-alpha.1', '1', True),
            ('2.0.0-0', '1', False),
            ('2.0.0', '1', False),
            ('2.1.2-alpha.1', '>= 2.1.2 < 3.0.0', False),
            ('2.1.2', '>= 2.1.2 < 3.0.0', True),
            ('2.99.0', '>= 2.1.2 < 3.0.0', True),
            ('3.0.0-0', '>= 2.1.2 < 3.0.0', True),
            ('3.0.0-alpha.1', '>= 2.1.2 < 3.0.0', True),
            ('3.0.0', '>= 2.1.2 < 3.0.0', False),
            ('2.1.2', '>=2.1.2 <3.0.0', True),
            ('2.1.2', '> 2.1.2 <= 2.2.0', False),
            ('2.2.0', '> 2.1.2 <= 2.2.0', True),
            ('2.2.1', '> 2.1.2 <= 2.2.0', False),
            ('4.0.0-alpha.1', '>=4.0.0', False),
            ('4.0.0', '>=4.0.0', True),
            ('4.0.0', '4 || ^4.0.0', True),
            ('4.0.0', '>= 2.1.2 < 3.0.0 || ^4', True),
            ('0.0.0-0', '0', True),
            ('0.9.0', '0', True),
            ('1.0.0-0', '0', False),
        ]
        for version, requested, expected in cases:
            with self.subTest(version=version, requested=requested):
                self.assertEqual(audit.dependency_matches(version, requested), expected)
        self.assertTrue(audit.dependency_matches("4.0.0", " ".join([">=4.0.0"] * 64)))

    def test_short_and_spaced_ranges_select_first_pin_and_keep_private_children(self):
        pins = [self.pin("parent", "1.0.0", {"zod": "^3.25 || ^4.0", "vary": "^1", "object-assign": "^4",
                                               "safer-buffer": ">= 2.1.2 < 3.0.0", "wrappy": "1"}),
                self.pin("zod", "4.6.6"), self.pin("zod", "4.6.7"), self.pin("vary", "1.1.2"),
                self.pin("object-assign", "4.1.1"), self.pin("safer-buffer", "2.1.2"), self.pin("wrappy", "1.0.2")]
        directory = self.root / "plugin"
        directory.mkdir()
        original = b'{"dependencies":{"parent":"1"}}'
        (directory / "package.json").write_bytes(original)
        closure = {}
        self.assertEqual(audit.stage_dependencies(directory, {"parent": "1"}, pins, closure), {"parent": "1.0.0"})
        prefix = "node_modules/parent"
        expected = {prefix: "1.0.0", **{prefix + "/node_modules/" + name: version for name, version in (
            ("zod", "4.6.6"), ("vary", "1.1.2"), ("object-assign", "4.1.1"), ("safer-buffer", "2.1.2"), ("wrappy", "1.0.2"))}}
        self.assertEqual(closure, expected)
        for path, version in expected.items():
            self.assertEqual((directory / path / "main.js").read_text(), version)
        for name in ("zod", "vary", "object-assign", "safer-buffer", "wrappy"):
            self.assertFalse((directory / "node_modules" / name).exists())
        self.assertEqual((directory / "package.json").read_bytes(), original)

    def test_every_branch_must_use_supported_complete_syntax(self):
        invalid = ["", "*", "4.0", "=4.0.0", "v4.0.0", "4.0.0+build",
                   "4.0.0-alpha.01", "04.0.0", "4.00.0", "4.0.00", "4.0.0-", "4.0.0-a..b",
                   "9007199254740992.0.0", "4.0.0 ||", "|| 4.0.0", "4.0.0 || *",
                   "4.0.0 || 4.0.0-alpha.01", "4.0.0 || 01.0.0", "4.0.0 || " + "a" * 4096,
                   "~4",
                   "~4.0",
                   "^0",
                   "^0.2",
                   "^01",
                   "^4.00",
                   "01",
                   ">= 4",
                   ">= 4.0",
                   "^ 4",
                   "~ 4.0.0",
                   "4.x",
                   "^4.x",
                   "> =4.0.0",
                   ">= >4.0.0",
                   ">=4.0.0<5.0.0",
                   ">= 4.0.0 < 5.0.0 garbage",
                   ">= 4.0.0 < 5.0.0 || *",
                   "^4 || 4.0",
                   ">= 4.0.0 < 5.0.0 || >= 4.0.0-alpha.01",
                   "^9007199254740992",
                   "9007199254740992",
                   ">= 9007199254740992.0.0",
                   ">=\u00a02.1.2 < 3.0.0",
                   ">= 2.1.2\u00a0< 3.0.0",
                   " ".join([">=4.0.0"] * 65),
                   " || ".join(["4.0.0"] * 65)]
        for requested in invalid:
            with self.subTest(requested=requested):
                self.assertFalse(audit.dependency_matches("4.0.0", requested))
        for version in ("4.0.0-alpha.01", "04.0.0", "9007199254740992.0.0", "4.0.0-" + "a" * 251):
            self.assertFalse(audit.dependency_matches(version, "^4.0.0-alpha.1"))
        self.assertTrue(audit.dependency_matches("4.0.0", " || ".join(["4.0.0"] * 64)))

    def test_mixed_range_selects_first_pin_and_preserves_private_children(self):
        pins = [self.pin("@deepseek-ai/schemastery", "3.18.5", {"leaf": "^1.0.0-beta.2"}),
                self.pin("@deepseek-ai/schemastery", "3.20.0"), self.pin("leaf", "1.0.0-beta.10")]
        directory = self.root / "plugin"
        directory.mkdir()
        manifest = b'{"dependencies":{"@deepseek-ai/schemastery":"3.18.5 || 3.19.0 || ^3.20.0-alpha.4"}}'
        (directory / "package.json").write_bytes(manifest)
        closure = {}
        self.assertEqual(audit.stage_dependencies(directory, json.loads(manifest)["dependencies"], pins, closure=closure),
                         {"@deepseek-ai/schemastery": "3.18.5"})
        self.assertEqual(closure, {"node_modules/@deepseek-ai/schemastery": "3.18.5",
                                   "node_modules/@deepseek-ai/schemastery/node_modules/leaf": "1.0.0-beta.10"})
        self.assertFalse((directory / "node_modules/leaf").exists())
        self.assertEqual((directory / "package.json").read_bytes(), manifest)

    def test_optional_roots_override_direct_and_peers_after_complete_tree_check(self):
        pins = [self.pin("lib", "1.0.0"), self.pin("lib", "2.0.0", {"leaf": "~1.2.0-beta.1"}),
                self.pin("leaf", "1.2.1"), self.pin("only", "1.0.0")]
        closure = {}
        self.assertEqual(audit.stage_dependencies(self.root / "plugin", {"lib": "unsupported"}, pins,
                                                 closure=closure, peer_dependencies={"lib": "1.0.0"},
                                                 optional_dependencies={"lib": "2.0.0", "only": "1.0.0"}),
                         {"lib": "2.0.0", "only": "1.0.0"})
        self.assertEqual(closure["node_modules/lib/node_modules/leaf"], "1.2.1")
        self.assertEqual(audit.stage_dependencies(self.root / "optional-only", {}, pins,
                                                 optional_dependencies={"only": "1.0.0"}), {"only": "1.0.0"})

    def test_missing_or_unsupported_optional_closure_never_stages_partial_roots(self):
        pins = [self.pin("lib", "1.0.0"), self.pin("parent", "1.0.0", {"missing": "1.0.0"})]
        cases = [({"lib": "1.0.0"}, {"missing": "1.0.0"}),
                 ({"lib": "1.0.0"}, {"lib": "*"}),
                 ({"lib": "1.0.0"}, {"lib": "2.0.0"}),
                 ({"lib": "1.0.0"}, {"parent": "1.0.0"}),
                 ({"missing": "1.0.0"}, {"lib": "1.0.0"})]
        for index, (direct, optional) in enumerate(cases):
            with self.subTest(direct=direct, optional=optional):
                directory = self.root / str(index)
                closure = {}
                self.assertEqual(audit.stage_dependencies(directory, direct, pins, closure=closure,
                                                         peer_dependencies={"lib": "1.0.0"},
                                                         optional_dependencies=optional), {})
                self.assertEqual(closure, {})
                self.assertFalse(directory.exists())
        for optional in (None, [], "lib"):
            self.assertEqual(audit.stage_dependencies(self.root / "invalid", {"lib": "1.0.0"}, pins,
                                                     optional_dependencies=optional), {})
        self.assertFalse((self.root / "invalid").exists())

    def test_transitive_optional_declarations_remain_unsupported(self):
        pin = self.pin("parent", "1.0.0", optionalDependencies={"lib": "1.0.0"})
        pins = [pin, self.pin("lib", "1.0.0")]
        with self.assertRaisesRegex(ValueError, "Unsupported transitive optional"):
            audit.stage_dependencies(self.root / "archive", {"parent": "1.0.0"}, pins)
        pin["optionalDependencies"] = {"lib": "1.0.0"}
        directory = self.root / "pinned"
        self.assertEqual(audit.stage_dependencies(directory, {}, pins, optional_dependencies={"parent": "1.0.0"}), {})
        self.assertFalse(directory.exists())


if __name__ == "__main__":
    unittest.main()
