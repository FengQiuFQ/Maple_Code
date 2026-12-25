"""Validate the Android dependency catalog without npm, network, or lifecycle execution."""
import base64
import io
import json
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import plugin_market_audit as audit
from plugin_format_deps import FORMAT_DEPENDENCY_PINS
from plugin_research_deps import RESEARCH_DEPENDENCY_PINS
from plugin_runtime_deps import RUNTIME_DEPENDENCY_PINS
from plugin_transport_deps import TRANSPORT_DEPENDENCY_PINS


ASSET = audit.ROOT / "app/src/main/assets/plugin_dependencies.json"
FIELDS = ("name", "version", "sri", "dependencies")
ROUND39 = audit.read_json(ASSET.parents[2] / "test/resources/plugin_round39_dependencies.json")
WS_OPTIONAL_PEERS = {"bufferutil": "^4.0.1", "utf-8-validate": ">=5.0.2"}
LOCKS = Path("work/dsh-go-audit-233/upstream/runtime/locks")
# The upstream locks are local audit inputs, so retain their four leaf entries for CI.
RUNTIME_PINS = {
    "0.3.0-rc.2": [
        ("zod", "4.6.6", "4UmzQUF5fxvfcYHlbjBmejU+w+hbDnWFx4aS8kBx7nPBHcO2SqPbpAG8snbdg+Xse4pRefR98hgjFgIMCI/UhA=="),
        ("yaml", "2.9.1", "3NxN8+78OdzbT7C/WjGsyfPAtJaN3FNDsWxv7Y7mcDsT/oOmgW8BpyQQFFBnvZE3j9Y2Sdz1ULFLezL7Eb2yFw=="),
        ("fflate", "0.8.4", "31zLjOeUJqsPvFbeH42HtJbWsD1yuoqmx8qkBr34rC7FbWbN8R8wdFydoXLcT2zM+LjOdXZxUQ6e7lcub5vuoQ=="),
    ],
    "0.2.2-rc.1": [
        ("fflate", "0.8.3", "tbZNuJrLwGUp3zshBtdy4W+ORxZuIh8a5ilyIEQDC5rY1f3U20JMry0Ll3WBzU58EZKsEuJFXhb5gwv8CsPvgA=="),
    ],
}


def source_pins():
    pins = [dict(name=name, version=version, runtime=runtime, sri="sha512-" + integrity,
                 archive=f"work/plugin-dev/vendor23/{name}-{version}.tgz", dependencies={})
            for runtime, rows in RUNTIME_PINS.items() for name, version, integrity in rows]
    pins.extend(dict(name=name, version=version, sri="sha512-" + integrity, dependencies=dependencies,
                     archive=f"work/plugin-dev/vendor23/{name.replace('/', '__')}-{version}.tgz")
                for name, version, integrity, dependencies in audit.XML_DEPENDENCY_PINS)
    return pins + RESEARCH_DEPENDENCY_PINS + RUNTIME_DEPENDENCY_PINS + FORMAT_DEPENDENCY_PINS + TRANSPORT_DEPENDENCY_PINS


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate JSON key: " + key)
        result[key] = value
    return result


class PluginDependencyPinsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pins = json.loads(ASSET.read_text(encoding="utf-8"), object_pairs_hook=unique_object)

    def test_asset_contains_only_portable_ordinary_dependency_metadata(self):
        self.assertIsInstance(self.pins, list)
        self.assertEqual(len(self.pins), 262)
        private_schemas = {"@deepseek-ai/schemastery": {"3.18.5", "3.20.0", "3.19.0"},
                           "@deepseek-ai/cosmokit": {"1.8.6", "1.10.1", "1.9.0"}}
        coordinates = set()
        for pin in self.pins:
            with self.subTest(name=pin.get("name"), version=pin.get("version")):
                self.assertEqual(set(pin), set(FIELDS))
                self.assertRegex(pin["name"], r"^(?:@[a-z0-9_.-]+/)?[a-z0-9_.-]+$")
                if pin["name"].startswith("@deepseek-ai/"):
                    self.assertIn(pin["version"], private_schemas[pin["name"]])
                if (pin["name"], pin["version"]) != ("onnxruntime-common", "1.31.0-dev.20260911-2a43ec07e"):
                    self.assertRegex(pin["version"], r"^\d+\.\d+\.\d+$")
                self.assertTrue(pin["sri"].startswith("sha512-"))
                self.assertEqual(len(base64.b64decode(pin["sri"][7:], validate=True)), 64)
                self.assertIsInstance(pin["dependencies"], dict)
                for name, requested in pin["dependencies"].items():
                    self.assertRegex(name, r"^(?:@[a-z0-9_.-]+/)?[a-z0-9_.-]+$")
                    if name.startswith("@deepseek-ai/"):
                        self.assertIn(name, private_schemas)
                    self.assertTrue(any(child["name"] == name and audit.dependency_matches(child["version"], requested)
                                        for child in self.pins), (pin["name"], name, requested))
                coordinate = (pin["name"], pin["version"])
                self.assertNotIn(coordinate, coordinates)
                coordinates.add(coordinate)
        self.assertEqual({v for n, v in coordinates if n == "fflate"}, {"0.8.3", "0.8.4"})
        self.assertEqual({v for n, v in coordinates if n == "xml-naming"}, {"0.1.0", "0.3.0"})
        self.assertEqual({v for n, v in coordinates if n == "pngjs"}, {"5.0.0", "7.0.0"})
        self.assertEqual([pin["version"] for pin in self.pins if pin["name"] == "undici"], ["7.30.5", "7.30.0", "8.10.0"])
        for name, versions in private_schemas.items():
            self.assertEqual({pin["version"] for pin in self.pins if pin["name"] == name}, versions)
        self.assertEqual({(pin["name"], pin["version"]) for pin in TRANSPORT_DEPENDENCY_PINS[:5]}, {
            ("ipaddr.js", "2.3.0"), ("parallel-web", "1.3.0"), ("eventsource-parser", "3.1.0"),
            ("@deepseek-ai/schemastery", "3.20.0"), ("@deepseek-ai/cosmokit", "1.10.1"),
        })
        self.assertEqual({(pin["name"], pin["version"]) for pin in TRANSPORT_DEPENDENCY_PINS[5:17]}, {
            ("@modelcontextprotocol/client", "2.4.0"), ("@modelcontextprotocol/core", "2.4.0"),
            ("cross-spawn", "7.1.2"), ("path-key", "3.1.1"), ("shebang-command", "2.0.0"),
            ("shebang-regex", "3.0.0"), ("which", "2.0.2"), ("isexe", "2.0.0"),
            ("eventsource", "3.0.7"), ("pkce-challenge", "5.0.2"), ("jose", "6.3.1"), ("commander", "15.1.0"),
        })
        self.assertEqual([(pin["name"], pin["version"]) for pin in TRANSPORT_DEPENDENCY_PINS[17:19]],
                         [("commander", "13.1.0"), ("zod", "4.6.7")])
        self.assertEqual(len(TRANSPORT_DEPENDENCY_PINS), 183)
        self.assertEqual([pin["version"] for pin in self.pins if pin["name"] == "zod"], ["4.6.6", "4.6.7", "4.4.3"])
        self.assertEqual([pin["version"] for pin in self.pins if pin["name"] == "commander"], ["15.1.0", "13.1.0"])
        self.assertTrue(set(WS_OPTIONAL_PEERS).isdisjoint(pin["name"] for pin in self.pins))

    def test_round39_append_order_preserves_existing_version_precedence(self):
        self.assertEqual([(pin["name"], pin["version"]) for pin in self.pins[98:162]],
                         [tuple(row) for row in ROUND39["pinCoordinates"]])
        self.assertEqual([(pin["name"], pin["version"]) for pin in TRANSPORT_DEPENDENCY_PINS[19:83]],
                         [tuple(row) for row in ROUND39["pinCoordinates"]])
        self.assertEqual({name: len(row["closure"]) for name, row in ROUND39["targets"].items()}, {
            "@liustack/modlens": 2, "dsh-tiaforge": 3, "dsh-refkeeper": 5,
            "dsh-finops-suite": 53, "dsh-contract-suite": 17, "dsh-check-pack": 53,
        })
        for name, requested, expected in (("undici", "^7.30.0", "7.30.5"), ("undici", "^8.10.0", "8.10.0"),
                ("zod", "^4.2.0", "4.6.6"), ("zod", "4.4.3", "4.4.3"),
                ("@deepseek-ai/schemastery", "^3.19.0", "3.20.0"), ("@deepseek-ai/schemastery", "~3.19.0", "3.19.0")):
            self.assertEqual(next(pin["version"] for pin in self.pins if pin["name"] == name and
                                  audit.dependency_matches(pin["version"], requested)), expected)
        self.assertTrue({"@huggingface/tokenizers", "onnxruntime-common"}.isdisjoint(pin["name"] for pin in self.pins[:260]))

    def test_round42_magic_append_preserves_baseline_and_exact_prerelease(self):
        import hashlib

        canonical = json.dumps(self.pins[:260], ensure_ascii=False, separators=(",", ":")).encode()
        self.assertEqual(hashlib.sha256(canonical).hexdigest(), "6f91987ce666fe20a79f25fba4756dcd6bf136b4985bd9f952fa8a0ffae27b8d")
        self.assertEqual([(pin["name"], pin["version"]) for pin in self.pins[260:]],
                         [("@huggingface/tokenizers", "0.2.0"), ("onnxruntime-common", "1.31.0-dev.20260911-2a43ec07e")])
        self.assertEqual(self.pins[260:], [{field: pin[field] for field in FIELDS}
                                         for pin in TRANSPORT_DEPENDENCY_PINS[181:]])
        self.assertEqual({(pin["name"], pin["version"]) for pin in self.pins if "-" in pin["version"]},
                         {("onnxruntime-common", "1.31.0-dev.20260911-2a43ec07e")})
        for version in ("1.31.0-dev.20260911-2a43ec07e", "1.31.0-dev.20260911-2a43ec07f", "1.31.0", "1.31.1"):
            self.assertEqual(audit.dependency_matches(version, "1.31.0-dev.20260911-2a43ec07e"),
                             version == "1.31.0-dev.20260911-2a43ec07e")

    def test_asset_matches_locked_dependencies_without_local_cache(self):
        # Exercise the real pin builder with only the absent audit inputs substituted.
        # Original archive bytes and upstream lock entries are checked separately below.
        expected = source_pins()
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for runtime, rows in RUNTIME_PINS.items():
                lock = root / LOCKS / ("dsh-" + runtime) / "package-lock.json"
                lock.parent.mkdir(parents=True)
                audit.save(lock, {"packages": {"node_modules/" + name: {
                    "version": version, "integrity": "sha512-" + integrity,
                } for name, version, integrity in rows}})
            integrity = {}
            for pin in expected:
                archive = root / pin["archive"]
                archive.parent.mkdir(parents=True, exist_ok=True)
                archive.touch()
                integrity[archive] = pin["sri"][7:]
            with (patch.object(audit, "ROOT", root),
                  patch.object(audit, "digest", side_effect=lambda path, *args: integrity[path])):
                pins = audit.locked_dependencies()
        self.assertEqual(self.pins, [{key: pin[key] for key in FIELDS} for pin in pins])

    def test_available_upstream_runtime_locks_match_ci_fixture(self):
        available = [(runtime, rows) for runtime, rows in RUNTIME_PINS.items()
                     if (audit.ROOT / LOCKS / ("dsh-" + runtime) / "package-lock.json").is_file()]
        if not available:
            self.skipTest("Original runtime locks are not cached; CI pin contract remains checked")
        for runtime, rows in available:
            packages = audit.read_json(audit.ROOT / LOCKS / ("dsh-" + runtime) / "package-lock.json")["packages"]
            for name, version, integrity in rows:
                with self.subTest(runtime=runtime, name=name):
                    self.assertEqual(packages["node_modules/" + name]["version"], version)
                    self.assertEqual(packages["node_modules/" + name]["integrity"], "sha512-" + integrity)
                    self.assertFalse(packages["node_modules/" + name].get("dependencies"))

    def test_available_original_archives_match_sha512_identity_and_declared_ranges(self):
        available = [pin for pin in source_pins() if (audit.ROOT / pin["archive"]).is_file()]
        if not available:
            self.skipTest("Original npm archives are not cached; schema, source pins, and staging remain checked")
        catalog = {(pin["name"], pin["version"]): pin for pin in self.pins}
        for pin in available:
            with self.subTest(name=pin["name"], version=pin["version"]):
                archive = audit.ROOT / pin["archive"]
                self.assertLessEqual(archive.stat().st_size, audit.MAX_ARCHIVE)
                self.assertEqual("sha512-" + audit.digest(archive, "sha512", "base64"), pin["sri"])
                members, _ = audit.archive_members(archive)
                self.assertEqual({name.split("/")[0] for name, _, _ in members}, {"package"})
                with tarfile.open(archive, "r:gz") as stream:
                    member = stream.getmember("package/package.json")
                    self.assertTrue(member.isfile())
                    self.assertLessEqual(member.size, 128 * 1024)
                    manifest = json.load(stream.extractfile(member))
                self.assertEqual((manifest["name"], manifest["version"]), (pin["name"], pin["version"]))
                self.assertEqual(manifest.get("dependencies", {}), pin["dependencies"])
                self.assertEqual(manifest.get("dependencies", {}), catalog[(pin["name"], pin["version"])]["dependencies"])
                self.assertFalse(manifest.get("optionalDependencies"))
                coordinate = (pin["name"], pin["version"])
                if coordinate == ("ws", "8.21.3"):
                    self.assertEqual(manifest.get("peerDependencies", {}), WS_OPTIONAL_PEERS)
                    self.assertEqual(manifest.get("peerDependenciesMeta", {}),
                                     {name: {"optional": True} for name in WS_OPTIONAL_PEERS})
                elif coordinate == ("lucide-react", "0.468.0"):
                    peers = manifest["peerDependencies"]
                    self.assertEqual(peers, {"react": "^16.5.1 || ^17.0.0 || ^18.0.0 || ^19.0.0-rc"})
                    self.assertTrue(audit.dependency_matches("18.3.1", peers["react"]))
                    self.assertFalse(manifest.get("peerDependenciesMeta"))
                elif coordinate == ("mysql2", "3.24.6"):
                    # The Node declarations are a build-time type peer, not an executable module.
                    self.assertEqual(manifest["peerDependencies"], {"@types/node": ">= 8"})
                    self.assertFalse(manifest.get("peerDependenciesMeta"))
                elif coordinate in SDK_COORDINATES:
                    self.assertEqual(manifest.get("peerDependencies", {}), SDK_ORDINARY_PEERS.get(coordinate, {}))
                    self.assertEqual(manifest.get("peerDependenciesMeta", {}), SDK_PEER_META.get(coordinate, {}))
                else:
                    self.assertTrue(all(name.startswith("@deepseek-ai/") for name in manifest.get("peerDependencies", {})))
                if pin["name"] == "undici":
                    self.assertEqual({name: command for name, command in manifest.get("scripts", {}).items()
                                      if name in {"preinstall", "install", "postinstall", "prepare"}},
                                     {"prepare": "husky && node ./scripts/platform-shell.js"})

    def test_catalog_stages_private_versions_and_scoped_peers_without_lifecycle(self):
        # Small manifest-only archives keep this test independent of the local npm cache.
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            pins = []
            for index, source in enumerate(self.pins):
                archive = root / f"{index}.tgz"
                manifest = {key: source[key] for key in ("name", "version", "dependencies")}
                manifest["scripts"] = {name: "node must-not-run.js" for name in
                                       ("preinstall", "install", "postinstall", "prepare")}
                if (source["name"], source["version"]) == ("ws", "8.21.3"):
                    manifest["peerDependencies"] = WS_OPTIONAL_PEERS
                    manifest["peerDependenciesMeta"] = {name: {"optional": True} for name in WS_OPTIONAL_PEERS}
                data = json.dumps(manifest).encode()
                with tarfile.open(archive, "w:gz") as stream:
                    member = tarfile.TarInfo("package/package.json")
                    member.size = len(data)
                    stream.addfile(member, io.BytesIO(data))
                pins.append(dict(source, archive=archive.name, sri="sha512-" + audit.digest(archive, "sha512", "base64")))
            with (patch.object(audit, "ROOT", root),
                  patch.object(audit.subprocess, "run", side_effect=AssertionError("Lifecycle execution")),
                  patch.object(audit.subprocess, "Popen", side_effect=AssertionError("Lifecycle execution"))):
                directory = root / "xml"
                closure = {}
                self.assertEqual(audit.stage_dependencies(directory, {"fast-xml-parser": "5.11.2"}, pins, closure),
                                 {"fast-xml-parser": "5.11.2"})
                parser = "node_modules/fast-xml-parser"
                builder = parser + "/node_modules/fast-xml-builder"
                self.assertEqual(closure, {
                    parser: "5.11.2", parser + "/node_modules/@nodable/entities": "3.1.0", builder: "1.2.0",
                    builder + "/node_modules/path-expression-matcher": "1.6.2",
                    builder + "/node_modules/xml-naming": "0.1.0", parser + "/node_modules/is-unsafe": "2.0.0",
                    parser + "/node_modules/path-expression-matcher": "1.6.2", parser + "/node_modules/strnum": "2.4.2",
                    parser + "/node_modules/strnum/node_modules/anynum": "1.0.1", parser + "/node_modules/xml-naming": "0.3.0",
                })
                for path, version in closure.items():
                    self.assertEqual(audit.read_json(directory / path / "package.json")["version"], version)
                self.assertFalse((directory / "node_modules/xml-naming").exists())
                for name, versions in (("fflate", ("0.8.3", "0.8.4")), ("undici", ("7.30.0", "7.30.5", "8.10.0"))):
                    for version in versions:
                        directory = root / name / version
                        self.assertEqual(audit.stage_dependencies(directory, {name: version}, pins), {name: version})
                        self.assertEqual(audit.read_json(directory / "node_modules" / name / "package.json")["version"], version)
                directory = root / "file-formats"
                closure = {}
                deps = {"qrcode": "^1.5.4", "pngjs": "^7.0.0", "xlsx": "0.18.5", "fontkit": "^3.1.1", "silk-wasm": "3.7.1"}
                self.assertEqual(set(audit.stage_dependencies(directory, deps, pins, closure)), set(deps))
                self.assertEqual(closure["node_modules/pngjs"], "7.0.0")
                self.assertEqual(closure["node_modules/qrcode/node_modules/pngjs"], "5.0.0")
                self.assertEqual(closure["node_modules/xlsx/node_modules/ssf/node_modules/frac"], "1.1.2")
                self.assertEqual(closure["node_modules/fontkit/node_modules/fflate"], "0.8.4")
                directory = root / "undici-caret"
                self.assertEqual(audit.stage_dependencies(directory, {"undici": "^7.30.0"}, pins), {"undici": "7.30.5"})
                self.assertEqual(audit.stage_dependencies(directory, {"undici": "7.30.0"}, pins), {})
                self.assertEqual(audit.read_json(directory / "node_modules/undici/package.json")["version"], "7.30.5")
                directory = root / "watcher"
                closure = {}
                self.assertEqual(audit.stage_dependencies(directory, {"chokidar": "^5.0.0"}, pins, closure),
                                 {"chokidar": "5.0.0"})
                self.assertEqual(closure, {"node_modules/chokidar": "5.0.0",
                                           "node_modules/chokidar/node_modules/readdirp": "5.1.1"})
                directory = root / "websocket"
                self.assertEqual(audit.stage_dependencies(directory, {"ws": "8.21.3"}, pins), {"ws": "8.21.3"})
                self.assertFalse((directory / "node_modules/ws/node_modules").exists())
                for name in WS_OPTIONAL_PEERS:
                    self.assertFalse((directory / "node_modules" / name).exists())
                directory = root / "peer"
                self.assertEqual(audit.stage_dependencies(directory, {}, pins, peer_dependencies={
                    "@perrylink/dsh-research-core": "^0.1.0", "@deepseek-ai/cordis": "^4.0.0", "unlocked": "1.0.0",
                    "@deepseek-ai/schemastery": "~3.18.5", "@deepseek-ai/cosmokit": "~1.8.6",
                }), {"@perrylink/dsh-research-core": "0.1.19"})
                self.assertFalse((directory / "node_modules/@deepseek-ai").exists())
                self.assertFalse((directory / "node_modules/unlocked").exists())
                closure = {}
                audit.stage_dependencies(root / "private", {"@deepseek-ai/schemastery": "~3.18.5"}, pins, closure)
                self.assertEqual(closure, {
                    "node_modules/@deepseek-ai/schemastery": "3.18.5",
                    "node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit": "1.8.6",
                    "node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec": "1.1.0",
                })
                for index, requested in enumerate(("3.20.0", "^3.19.0", "~3.20.0")):
                    closure = {}
                    self.assertEqual(audit.stage_dependencies(root / f"updated-{index}", {
                        "@deepseek-ai/schemastery": requested,
                    }, pins, closure), {"@deepseek-ai/schemastery": "3.20.0"})
                    self.assertEqual(closure, {
                        "node_modules/@deepseek-ai/schemastery": "3.20.0",
                        "node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit": "1.10.1",
                        "node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec": "1.1.0",
                    })
                directory = root / "updated-host-peers"
                self.assertEqual(audit.stage_dependencies(directory, {}, pins, peer_dependencies={
                    "@deepseek-ai/schemastery": "^3.19.0", "@deepseek-ai/cosmokit": "~1.10.0",
                }), {})
                self.assertFalse(directory.exists())
                for index, (name, row) in enumerate(ROUND39["targets"].items()):
                    directory = root / f"round39-{index}"
                    manifest = row["manifest"]
                    closure = {}
                    self.assertEqual(audit.stage_dependencies(directory, manifest.get("dependencies", {}), pins, closure,
                        peer_dependencies=manifest.get("peerDependencies", {}),
                        optional_dependencies=manifest.get("optionalDependencies", {})), row["stagedRoots"])
                    self.assertEqual(closure, row["closure"])
                    for path, version in closure.items():
                        installed = audit.read_json(directory / path / "package.json")
                        self.assertEqual(installed["version"], version)
                        self.assertEqual(installed["scripts"]["prepare"], "node must-not-run.js")

    def test_available_original_transport_packages_stage_exact_private_closures_without_lifecycle(self):
        schema = {
            "node_modules/@deepseek-ai/schemastery": "3.20.0",
            "node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec": "1.1.0",
            "node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit": "1.10.1",
        }
        legacy_schema = {
            "node_modules/@deepseek-ai/schemastery": "3.18.5",
            "node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec": "1.1.0",
            "node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit": "1.8.6",
        }
        client = "node_modules/@modelcontextprotocol/client"
        spawn = client + "/node_modules/cross-spawn"
        mcp = {
            client: "2.4.0", spawn: "7.1.2", spawn + "/node_modules/path-key": "3.1.1",
            spawn + "/node_modules/shebang-command": "2.0.0",
            spawn + "/node_modules/shebang-command/node_modules/shebang-regex": "3.0.0",
            spawn + "/node_modules/which": "2.0.2", spawn + "/node_modules/which/node_modules/isexe": "2.0.0",
            client + "/node_modules/eventsource": "3.0.7",
            client + "/node_modules/eventsource/node_modules/eventsource-parser": "3.1.0",
            client + "/node_modules/eventsource-parser": "3.1.0", client + "/node_modules/jose": "6.3.1",
            client + "/node_modules/pkce-challenge": "5.0.2", client + "/node_modules/zod": "4.6.6",
            client + "/node_modules/@modelcontextprotocol/core": "2.4.0",
            client + "/node_modules/@modelcontextprotocol/core/node_modules/zod": "4.6.6", "node_modules/zod": "4.6.6",
        }
        cases = [
            ("@parallel-web/dsh-web-search", "0.1.0", {
                "@deepseek-ai/schemastery": "3.20.0", "eventsource-parser": "3.1.0", "ipaddr.js": "2.3.0", "parallel-web": "1.3.0",
            }, {**schema, "node_modules/eventsource-parser": "3.1.0", "node_modules/ipaddr.js": "2.3.0", "node_modules/parallel-web": "1.3.0"}),
            ("dsh-plugin-vscode", "1.4.0", {"@deepseek-ai/schemastery": "3.20.0"}, schema),
            # The auditor stages available roots; Android leaves this mixed, bundled tree to npm.
            ("@mist-rill/dsh-remote-dshgo", "1.6.0-dshgo.1",
             {"@deepseek-ai/schemastery": "3.20.0", "yaml": "2.9.1", "iconv-lite": "0.7.3"},
             {**schema, "node_modules/yaml": "2.9.1", "node_modules/iconv-lite": "0.7.3",
              "node_modules/iconv-lite/node_modules/safer-buffer": "2.1.2"}),
            ("local-mcp-manager", "0.9.1", {"@modelcontextprotocol/client": "2.4.0", "zod": "4.6.6"}, mcp),
            ("dsh-go-skills-manager", "1.0.8", {"commander": "15.1.0", "yaml": "2.9.1"},
             {"node_modules/commander": "15.1.0", "node_modules/yaml": "2.9.1"}),
            ("dsh-realtime-assistant", "0.2.1", {"@deepseek-ai/schemastery": "3.18.5", "ws": "8.21.3"},
             {**legacy_schema, "node_modules/ws": "8.21.3"}),
            ("@taxueseek/argo-dsh", "2.29.0", {"@deepseek-ai/schemastery": "3.20.0"}, schema),
            ("@liustack/modsearch", "5.10.17", {"commander": "13.1.0", "undici": "7.30.5"},
             {"node_modules/commander": "13.1.0", "node_modules/undici": "7.30.5"}),
            ("dsh-dida", "0.2.15", {"zod": "4.6.7"}, {"node_modules/zod": "4.6.7"}),
        ]
        cases.extend((name, row["version"], row["stagedRoots"], row["closure"])
                     for name, row in ROUND39["targets"].items())
        packages = audit.ROOT / "work/dsh-go-audit-233/packages"
        archives = {name: packages / f"{name.replace('/', '__')}-{version}.tgz" for name, version, _, _ in cases}
        pins = source_pins()
        if not all(archive.is_file() for archive in archives.values()) or not all((audit.ROOT / pin["archive"]).is_file() for pin in pins):
            self.skipTest("Original transport market/dependency archives are not cached")
        catalog = {(pin["name"], pin["version"]): pin for pin in pins}
        before = {pin["archive"]: audit.digest(audit.ROOT / pin["archive"]) for pin in pins}
        for name, version, expected, expected_closure in cases:
            with self.subTest(name=name), tempfile.TemporaryDirectory() as temp:
                archive = archives[name]
                sidecar = audit.read_json(archive.with_suffix(".json"))
                self.assertEqual("sha512-" + audit.digest(archive, "sha512", "base64"), sidecar["sri"])
                members, _ = audit.archive_members(archive)
                run = Path(temp)
                original_files = audit.unpack(archive, run, members)
                directory = run / "package"
                manifest_bytes = (directory / "package.json").read_bytes()
                manifest = json.loads(manifest_bytes)
                self.assertEqual((manifest["name"], manifest["version"]), (name, version))
                closure = {}
                with (patch.object(audit.subprocess, "run", side_effect=AssertionError("Lifecycle execution")),
                      patch.object(audit.subprocess, "Popen", side_effect=AssertionError("Lifecycle execution"))):
                    staged = audit.stage_dependencies(directory, manifest.get("dependencies", {}), pins, closure,
                                                      peer_dependencies=manifest.get("peerDependencies", {}),
                                                      optional_dependencies=manifest.get("optionalDependencies", {}))
                self.assertEqual(staged, expected)
                self.assertEqual(closure, expected_closure)
                self.assertEqual((directory / "package.json").read_bytes(), manifest_bytes)
                for row in original_files:
                    self.assertEqual(audit.digest(directory / row["path"]), row["sha256"], row["path"])
                for path, selected_version in closure.items():
                    package = directory / path
                    installed = audit.read_json(package / "package.json")
                    self.assertEqual(installed["version"], selected_version)
                    pin = catalog[installed["name"], selected_version]
                    with tarfile.open(audit.ROOT / pin["archive"]) as stream:
                        for member in stream:
                            if member.isfile():
                                self.assertEqual((package / member.name.removeprefix("package/")).read_bytes(),
                                                 stream.extractfile(member).read(), member.name)
                for host_peer in manifest.get("peerDependencies", {}):
                    if host_peer.startswith("@deepseek-ai/"):
                        self.assertNotIn("node_modules/" + host_peer, closure)
        self.assertEqual(before, {pin["archive"]: audit.digest(audit.ROOT / pin["archive"]) for pin in pins})


SDK_ORDINARY_PEERS = {
    ("@modelcontextprotocol/sdk", "1.32.2"): {"@cfworker/json-schema": "^4.1.1", "zod": "^3.25 || ^4.0"},
    ("ajv-formats", "3.0.1"): {"ajv": "^8.0.0"},
    ("@hono/node-server", "2.0.5"): {"hono": "^4"},
    ("express-rate-limit", "8.2.1"): {"express": ">= 4.11"},
    ("zod-to-json-schema", "3.25.1"): {"zod": "^3.25 || ^4"},
}
SDK_PEER_META = {
    ("@modelcontextprotocol/sdk", "1.32.2"): {
        "@cfworker/json-schema": {"optional": True}, "zod": {"optional": False}},
    ("ajv-formats", "3.0.1"): {"ajv": {"optional": True}},
    ("debug", "4.4.3"): {"supports-color": {"optional": True}},
}
SDK_COORDINATES = {(pin["name"], pin["version"]) for pin in TRANSPORT_DEPENDENCY_PINS[83:170]}


def node_peer_package(root, package, name):
    """Search only real installed positions, in Node's nearest-first order."""
    for parent in (package, *package.parents):
        if not parent.is_relative_to(root):
            break
        if parent.name != "node_modules":
            candidate = parent / "node_modules" / name
            if (candidate / "package.json").is_file():
                return candidate
    return None


def ordinary_peer_matches(version, requested):
    # This one published peer comparator uses an omitted patch component.
    # Its lower bound is 4.11.0; package declarations remain byte-for-byte intact.
    return audit.dependency_matches(version, ">=4.11.0" if requested == ">= 4.11" else requested)


class SdkCatalogTest(unittest.TestCase):
    def assert_installed_peers(self, directory, closure):
        rows = []
        for local, version in closure.items():
            package = directory / local
            manifest = audit.read_json(package / "package.json")
            coordinate = (manifest["name"], version)
            self.assertEqual(manifest["version"], version)
            peers = manifest.get("peerDependencies", {})
            self.assertEqual(peers, SDK_ORDINARY_PEERS.get(coordinate, {}))
            self.assertEqual(manifest.get("peerDependenciesMeta", {}), SDK_PEER_META.get(coordinate, {}))
            for name, requested in peers.items():
                optional = manifest.get("peerDependenciesMeta", {}).get(name, {}).get("optional") is True
                target = node_peer_package(directory, package, name)
                if target is None:
                    self.assertTrue(optional, (local, "required peer missing", name, requested))
                    rows.append((local, name, "optional-unselected", None))
                    continue
                installed = audit.read_json(target / "package.json")
                self.assertEqual(installed["name"], name)
                self.assertTrue(ordinary_peer_matches(installed["version"], requested),
                                (local, name, requested, target, installed["version"]))
                relative = target.relative_to(directory).as_posix()
                self.assertIn(relative, closure, "peer must be part of the actual ordinary installation")
                self.assertEqual(closure[relative], installed["version"])
                rows.append((local, name, "optional-satisfied" if optional else "required-satisfied", relative))
        return rows

    def test_sdk_append_preserves_all_162_baseline_entries_and_source_order(self):
        import hashlib

        pins = audit.read_json(ASSET)
        self.assertEqual(len(pins), 262)
        canonical = json.dumps(pins[:162], ensure_ascii=False, separators=(",", ":")).encode()
        self.assertEqual(hashlib.sha256(canonical).hexdigest(), "a8501285edff96a6cfa4d35e4c1122939b1fe098dedc42a6e6a5ff03bbda8d10")
        self.assertEqual(pins[162:249], [{field: pin[field] for field in FIELDS}
                                     for pin in TRANSPORT_DEPENDENCY_PINS[83:170]])
        self.assertEqual(len(SDK_COORDINATES), 87)
        for name, requested, version in (("zod", "^3.25 || ^4.0", "4.6.6"),
                ("@hono/node-server", "^1.19.9 || ^2.0.5", "2.0.5"),
                ("vary", "^1", "1.1.2"), ("object-assign", "^4", "4.0.0"),
                ("wrappy", "1", "1.0.0"), ("safer-buffer", ">= 2.1.2 < 3.0.0", "2.1.2")):
            self.assertEqual(next(pin["version"] for pin in pins if pin["name"] == name and
                                  audit.dependency_matches(pin["version"], requested)), version)

    def test_original_sdk_trees_resolve_required_and_optional_peers_at_real_positions(self):
        pins = source_pins()
        roots = (("dsh-image-designer", "0.1.3"), ("dsh-image-editor", "0.2.0"))
        archives = [audit.ROOT / "work/dsh-go-audit-233/packages" / f"{name}-{version}.tgz"
                    for name, version in roots]
        if not all(archive.is_file() for archive in archives) or not all((audit.ROOT / pin["archive"]).is_file() for pin in pins):
            self.skipTest("Original SDK/market archives are not cached")
        for (name, version), archive in zip(roots, archives):
            with self.subTest(name=name), tempfile.TemporaryDirectory() as temp:
                members, _ = audit.archive_members(archive)
                original = audit.unpack(archive, Path(temp), members)
                directory = Path(temp) / "package"
                manifest = audit.read_json(directory / "package.json")
                self.assertEqual((manifest["name"], manifest["version"]), (name, version))
                closure = {}
                with (patch.object(audit.subprocess, "run", side_effect=AssertionError("Lifecycle execution")),
                      patch.object(audit.subprocess, "Popen", side_effect=AssertionError("Lifecycle execution"))):
                    staged = audit.stage_dependencies(directory, manifest["dependencies"], pins, closure)
                self.assertEqual(staged, {"@modelcontextprotocol/sdk": "1.32.2"})
                self.assertEqual(len(closure), 715)
                self.assertEqual(len({(audit.read_json(directory / local / "package.json")["name"], value)
                                      for local, value in closure.items()}), 98)
                rows = self.assert_installed_peers(directory, closure)
                self.assertEqual(sum(row[2] == "required-satisfied" for row in rows), 4)
                self.assertEqual(sum(row[2] == "optional-satisfied" for row in rows), 1)
                self.assertEqual(sum(row[2] == "optional-unselected" for row in rows), 1)
                self.assertEqual({row[1] for row in rows if row[2] == "optional-unselected"}, {"@cfworker/json-schema"})
                for row in original:
                    self.assertEqual(audit.digest(directory / row["path"]), row["sha256"])

    def test_peer_search_does_not_accept_an_unreachable_or_wrong_nearest_package(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            consumer = directory / "node_modules/express-rate-limit"
            consumer.mkdir(parents=True)
            audit.save(consumer / "package.json", {"name": "express-rate-limit", "version": "8.2.1",
                       "peerDependencies": {"express": ">= 4.11"}})
            unrelated = directory / "node_modules/unrelated/node_modules/express"
            unrelated.mkdir(parents=True)
            audit.save(unrelated / "package.json", {"name": "express", "version": "5.2.1"})
            with self.assertRaises(AssertionError):
                self.assert_installed_peers(directory, {"node_modules/express-rate-limit": "8.2.1"})
            nearest = consumer / "node_modules/express"
            nearest.mkdir(parents=True)
            audit.save(nearest / "package.json", {"name": "express", "version": "4.10.0"})
            outer = directory / "node_modules/express"
            outer.mkdir()
            audit.save(outer / "package.json", {"name": "express", "version": "5.2.1"})
            self.assertEqual(node_peer_package(directory, consumer, "express"), nearest)
            with self.assertRaises(AssertionError):
                self.assert_installed_peers(directory, {"node_modules/express-rate-limit": "8.2.1"})


if __name__ == "__main__":
    unittest.main()
