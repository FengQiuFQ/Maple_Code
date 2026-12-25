import json
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import plugin_market_audit as audit
from plugin_runtime_deps import RUNTIME_DEPENDENCY_PINS


@unittest.skipUnless(all((audit.ROOT / pin["archive"]).is_file() for pin in RUNTIME_DEPENDENCY_PINS),
                     "Original runtime dependency npm archives are not cached")
class PluginRuntimeDependenciesTest(unittest.TestCase):
    def test_original_archive_integrity_identity_and_declared_edges(self):
        for pin in RUNTIME_DEPENDENCY_PINS:
            with self.subTest(name=pin["name"], version=pin["version"]):
                archive = audit.ROOT / pin["archive"]
                self.assertEqual("sha512-" + audit.digest(archive, "sha512", "base64"), pin["sri"])
                members, _ = audit.archive_members(archive)
                self.assertFalse(any(Path(name).suffix == ".node" for name, _, _ in members))
                with tarfile.open(archive) as stream:
                    manifest = json.load(stream.extractfile("package/package.json"))
                self.assertEqual((manifest["name"], manifest["version"]), (pin["name"], pin["version"]))
                self.assertEqual(manifest.get("dependencies", {}), pin["dependencies"])
                self.assertFalse(manifest.get("optionalDependencies"))
                peers = manifest.get("peerDependencies", {})
                self.assertTrue(all(manifest.get("peerDependenciesMeta", {}).get(name, {}).get("optional")
                                    for name in peers))
                if pin["name"] == "ws":
                    self.assertEqual(peers, {"bufferutil": "^4.0.1", "utf-8-validate": ">=5.0.2"})

    def test_watcher_pins_match_existing_runtime_lock(self):
        lock = audit.read_json(audit.ROOT / "work/dsh-go-audit-233/upstream/runtime/locks"
                               / "dsh-0.3.0-rc.2/package-lock.json")["packages"]
        for pin in RUNTIME_DEPENDENCY_PINS:
            if pin["name"] in {"chokidar", "readdirp"}:
                with self.subTest(name=pin["name"]):
                    spec = lock["node_modules/" + pin["name"]]
                    self.assertEqual((spec["version"], spec["integrity"], spec.get("dependencies", {})),
                                     (pin["version"], pin["sri"], pin["dependencies"]))

    def test_fixed_plugin_manifests_select_original_byte_exact_closures_without_lifecycle(self):
        packages = audit.ROOT / "work/dsh-go-audit-233/packages"
        cases = [
            ("dsh-permission-rules", "0.10.2", {"chokidar": "5.0.0"},
             {"node_modules/chokidar": "5.0.0", "node_modules/chokidar/node_modules/readdirp": "5.1.1"}),
            ("dsh-opencode-go", "0.7.0", {"undici": "7.30.5"}, {"node_modules/undici": "7.30.5"}),
            ("dsh-xiaomi-tts", "5.8.1", {"undici": "7.30.0", "ws": "8.21.3"},
             {"node_modules/undici": "7.30.0", "node_modules/ws": "8.21.3"}),
        ]
        before = {pin["archive"]: audit.digest(audit.ROOT / pin["archive"]) for pin in RUNTIME_DEPENDENCY_PINS}
        for name, version, expected, expected_closure in cases:
            with self.subTest(name=name), tempfile.TemporaryDirectory() as temp:
                archive = packages / f"{name}-{version}.tgz"
                sidecar = audit.read_json(archive.with_suffix(".json"))
                self.assertEqual("sha512-" + audit.digest(archive, "sha512", "base64"), sidecar["sri"])
                with tarfile.open(archive) as stream:
                    manifest = json.load(stream.extractfile("package/package.json"))
                directory, closure = Path(temp), {}
                with (patch.object(audit.subprocess, "Popen", side_effect=AssertionError("Lifecycle execution is forbidden")),
                      patch.object(audit.subprocess, "run", side_effect=AssertionError("Lifecycle execution is forbidden"))):
                    staged = audit.stage_dependencies(directory, manifest["dependencies"], RUNTIME_DEPENDENCY_PINS, closure)
                self.assertEqual(staged, expected)
                self.assertEqual(closure, expected_closure)
                for module in closure:
                    package = directory / module
                    installed = audit.read_json(package / "package.json")
                    pin = next(pin for pin in RUNTIME_DEPENDENCY_PINS
                               if (pin["name"], pin["version"]) == (installed["name"], installed["version"]))
                    with tarfile.open(audit.ROOT / pin["archive"]) as stream:
                        for member in stream:
                            if member.isfile():
                                self.assertEqual((package / member.name.removeprefix("package/")).read_bytes(),
                                                 stream.extractfile(member).read(), member.name)
                    if installed["name"] == "undici":
                        self.assertEqual(installed["scripts"]["prepare"], "husky && node ./scripts/platform-shell.js")
                self.assertFalse((directory / "node_modules/bufferutil").exists())
                self.assertFalse((directory / "node_modules/utf-8-validate").exists())
        self.assertEqual(before, {pin["archive"]: audit.digest(audit.ROOT / pin["archive"])
                                  for pin in RUNTIME_DEPENDENCY_PINS})


if __name__ == "__main__":
    unittest.main()
