import json
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import plugin_market_audit as audit
from plugin_research_deps import RESEARCH_DEPENDENCY_PINS


@unittest.skipUnless(all((audit.ROOT / pin["archive"]).is_file() for pin in RESEARCH_DEPENDENCY_PINS),
                     "Original research/table npm archives are not cached")
class PluginResearchDependenciesTest(unittest.TestCase):
    def test_original_archive_integrity_identity_and_leaf_closure(self):
        for pin in RESEARCH_DEPENDENCY_PINS:
            with self.subTest(name=pin["name"]):
                archive = audit.ROOT / pin["archive"]
                self.assertEqual("sha512-" + audit.digest(archive, "sha512", "base64"), pin["sri"])
                audit.archive_members(archive)
                with tarfile.open(archive) as stream:
                    manifest = json.load(stream.extractfile("package/package.json"))
                self.assertEqual((manifest["name"], manifest["version"]), (pin["name"], pin["version"]))
                self.assertEqual(manifest.get("dependencies", {}), pin["dependencies"])
                self.assertFalse(manifest.get("optionalDependencies"))
                self.assertTrue(all(name.startswith("@deepseek-ai/")
                                    for name in manifest.get("peerDependencies", {})))

    def test_stage_original_scoped_and_unscoped_packages_without_lifecycle(self):
        requested = {pin["name"]: pin["version"] for pin in RESEARCH_DEPENDENCY_PINS}
        with tempfile.TemporaryDirectory() as temp, patch.object(
                audit.subprocess, "Popen", side_effect=AssertionError("Lifecycle execution is forbidden")):
            directory = Path(temp)
            self.assertEqual(audit.stage_dependencies(directory, requested, RESEARCH_DEPENDENCY_PINS), requested)
            for pin in RESEARCH_DEPENDENCY_PINS:
                with self.subTest(name=pin["name"]), tarfile.open(audit.ROOT / pin["archive"]) as stream:
                    package = directory / "node_modules" / pin["name"]
                    manifest = audit.read_json(package / "package.json")
                    self.assertEqual((manifest["name"], manifest["version"]), (pin["name"], pin["version"]))
                    for member in stream:
                        if member.isfile():
                            self.assertEqual((package / member.name.removeprefix("package/")).read_bytes(),
                                             stream.extractfile(member).read(), member.name)
            self.assertEqual(audit.read_json(directory / "node_modules/dsh-table-ingest/package.json")
                             ["scripts"]["prepare"], "tsdown")


if __name__ == "__main__":
    unittest.main()
