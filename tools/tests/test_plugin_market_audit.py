import copy
import csv
import io
import json
import shutil
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import plugin_market_audit as audit


class PluginMarketAuditTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.enterContext(patch.object(audit, "ROOT", self.root))

    def pin(self, name, version, dependencies=None, scripts=None, optional=None, prefix="package", extra=()):
        archive = self.root / f"{name.replace('/', '__')}-{version}.tgz"
        manifest = {"name": name, "version": version}
        if dependencies is not None:
            manifest["dependencies"] = dependencies
        if scripts is not None:
            manifest["scripts"] = scripts
        if optional is not None:
            manifest["optionalDependencies"] = optional
        data = json.dumps(manifest).encode()
        with tarfile.open(archive, "w:gz") as stream:
            entry = tarfile.TarInfo(prefix + "/package.json")
            entry.size = len(data)
            stream.addfile(entry, io.BytesIO(data))
            for path, contents in extra:
                entry = tarfile.TarInfo(prefix + "/" + path)
                entry.size = len(contents)
                stream.addfile(entry, io.BytesIO(contents))
        pin = dict(name=name, version=version, archive=archive.name, dependencies=dependencies or {},
                   sri="sha512-" + audit.digest(archive, "sha512", "base64"))
        if optional is not None:
            pin["optionalDependencies"] = optional
        return pin

    def layout(self, pins, paths, manifest=None):
        manifest = manifest or {"name": "fixture", "version": "1.0.0", "dependencies": {"parent": "1.0.0"}}
        audit.save(self.root / "package.json", manifest)
        vendor = self.root / "work/plugin-dev/vendor23"
        vendor.mkdir(parents=True, exist_ok=True)
        for pin in pins:
            name, version = pin["name"], pin["version"]
            filename = ("cosmokit-1.10.1.tgz" if (name, version) == ("@deepseek-ai/cosmokit", "1.10.1")
                        else f"{name.replace('/', '__')}-{version}.tgz")
            shutil.copyfile(self.root / pin["archive"], vendor / filename)
        catalog = {"layouts": {manifest["name"]: {"version": manifest["version"],
                   "manifestSha256": audit.digest(self.root / "package.json"), "paths": paths}},
                   "pins": [{key: value for key, value in pin.items() if key != "archive"} for pin in pins]}
        return manifest, catalog

    def test_exact_layout_stages_hoisted_nested_optional_and_scoped_originals(self):
        pins = [self.pin("parent", "1.0.0", {"child": "^1.0.0"}, optional={"addon": "^1.0.0"}),
                self.pin("child", "1.1.0"), self.pin("child", "2.0.0"), self.pin("addon", "1.0.0"),
                self.pin("peer", "1.0.0"), self.pin("@deepseek-ai/cosmokit", "1.10.1")]
        paths = {"parent": "1.0.0", "child": "2.0.0", "parent/node_modules/child": "1.1.0", "addon": "1.0.0",
                 "peer": "1.0.0", "@deepseek-ai/cosmokit": "1.10.1"}
        manifest, catalog = self.layout(pins, paths, {"name": "fixture", "version": "1.0.0",
            "dependencies": {"parent": "1.0.0"}, "optionalDependencies": {"addon": "1.0.0"},
            "peerDependencies": {"peer": "1.0.0"}})
        vendor = self.root / "work/plugin-dev/vendor23"
        before = {path: audit.digest(path) for path in vendor.iterdir()}
        closure = {}
        with (patch.object(audit.subprocess, "run", side_effect=AssertionError("lifecycle execution")),
              patch.object(audit.subprocess, "Popen", side_effect=AssertionError("lifecycle execution"))):
            self.assertEqual(audit.stage_dependency_layout(self.root, manifest, catalog, closure),
                             {"parent": "1.0.0", "addon": "1.0.0", "peer": "1.0.0"})
        self.assertEqual(closure, {"node_modules/" + path: version for path, version in paths.items()})
        for path, version in closure.items():
            self.assertEqual(audit.read_json(self.root / path / "package.json")["version"], version)
        self.assertEqual(before, {path: audit.digest(path) for path in vendor.iterdir()})

    def test_exact_layout_requires_name_version_and_original_manifest_bytes(self):
        manifest, catalog = self.layout([self.pin("parent", "1.0.0")], {"parent": "1.0.0"})
        for changed in ({**manifest, "name": "other"}, {**manifest, "version": "1.0.1"}):
            self.assertIsNone(audit.stage_dependency_layout(self.root, changed, catalog))
        with (self.root / "package.json").open("ab") as stream:
            stream.write(b" ")
        self.assertIsNone(audit.stage_dependency_layout(self.root, manifest, catalog))
        self.assertIsNone(audit.stage_dependency_layout(self.root, manifest, None))
        self.assertFalse((self.root / "node_modules").exists())

    def test_exact_layout_rejects_invalid_paths_missing_pins_and_duplicate_coordinates(self):
        manifest, catalog = self.layout([self.pin("parent", "1.0.0")], {"parent": "1.0.0"})
        for path in ("../parent", "parent/../../outside", "parent/./child", "parent\\child", "node_modules/parent",
                     "/parent", "missing/node_modules/parent"):
            changed = copy.deepcopy(catalog)
            changed["layouts"]["fixture"]["paths"] = {path: "1.0.0"}
            with self.subTest(path=path), self.assertRaisesRegex(ValueError, "Invalid dependency layout"):
                audit.stage_dependency_layout(self.root, manifest, changed)
        changed = copy.deepcopy(catalog)
        changed["layouts"]["fixture"]["paths"]["parent"] = "2.0.0"
        with self.assertRaisesRegex(ValueError, "Missing dependency layout pin"):
            audit.stage_dependency_layout(self.root, manifest, changed)
        catalog["pins"].append(catalog["pins"][0])
        with self.assertRaisesRegex(ValueError, "Invalid dependency layout"):
            audit.stage_dependency_layout(self.root, manifest, catalog)
        self.assertFalse((self.root / "node_modules").exists())

    def test_exact_layout_rechecks_sri_identity_and_both_dependency_maps(self):
        for field in ("sri", "name", "dependencies", "optionalDependencies"):
            directory = self.root / field
            directory.mkdir()
            with patch.object(self, "root", directory), patch.object(audit, "ROOT", directory):
                pin = self.pin("parent", "1.0.0", {"child": "^1.0.0"}, optional={"addon": "^1.0.0"})
                manifest, catalog = self.layout([pin], {"parent": "1.0.0"})
                if field == "sri":
                    (directory / "work/plugin-dev/vendor23/parent-1.0.0.tgz").write_bytes(b"changed")
                    expected = "Dependency changed"
                elif field == "name":
                    pin = self.pin("other", "1.0.0")
                    shutil.copyfile(directory / pin["archive"], directory / "work/plugin-dev/vendor23/parent-1.0.0.tgz")
                    catalog["pins"][0]["sri"] = pin["sri"]
                    expected = "identity differs"
                else:
                    catalog["pins"][0][field] = {}
                    expected = "declarations differ"
                with self.subTest(field=field), self.assertRaisesRegex(ValueError, expected):
                    audit.stage_dependency_layout(directory, manifest, catalog)

    def test_archive_layout_exceptions_require_exact_coordinate_and_sri(self):
        pin = self.pin("fixture", "1.0.0", extra=(("./index.js", b"same"), ("index.js", b"same")))
        archive = self.root / pin["archive"]
        with self.assertRaisesRegex(ValueError, "Rejected archive path"):
            audit.archive_members(archive, pin=pin)
        with patch.dict(audit.LAYOUT_ARCHIVE_ALIASES, {("fixture", "1.0.0"): pin["sri"]}):
            for changed in ({**pin, "sri": "sha512-changed"}, {**pin, "version": "2.0.0"}):
                with self.assertRaisesRegex(ValueError, "Rejected archive path"):
                    audit.archive_members(archive, pin=changed)
            members, _ = audit.archive_members(archive, pin=pin)
            rows = audit.unpack(archive, self.root / "extracted", members, pin=pin)
            self.assertEqual({row["path"] for row in rows}, {"package.json", "index.js"})
            self.assertEqual(audit.read_json(self.root / "extracted/package/package.json")["name"], "fixture")
            with archive.open("ab") as stream:
                stream.write(b"changed")
            with self.assertRaisesRegex(ValueError, "Dependency changed"):
                audit.archive_members(archive, pin=pin)

    def test_original_alias_rule_rejects_conflicts_case_collisions_traversal_and_limits(self):
        for extras, limit in [((("./index.js", b"a"), ("index.js", b"b")), None),
                              ((("./index.js", b"a"), ("INDEX.js", b"a")), None),
                              ((("../index.js", b"a"),), None),
                              ((("./index.js", b"a"), ("index.js", b"a")), 2)]:
            pin = self.pin("fixture", "1.0.0", extra=extras)
            archive = self.root / pin["archive"]
            with (patch.dict(audit.LAYOUT_ARCHIVE_ALIASES, {("fixture", "1.0.0"): pin["sri"]}),
                  patch.object(audit, "MAX_FILES", limit or audit.MAX_FILES), self.assertRaises(ValueError)):
                audit.archive_members(archive, pin=pin)

    def test_exact_layout_retains_sri_bound_bundled_files_and_records_their_versions(self):
        bundled = self.pin("bundled", "2.0.0", extra=(("index.js", b"original bundled bytes"),))
        members, _ = audit.archive_members(self.root / bundled["archive"])
        audit.unpack(self.root / bundled["archive"], self.root / "node_modules", members, package_name="bundled")
        manifest, catalog = self.layout([self.pin("parent", "1.0.0")], {"parent": "1.0.0"})
        layout = catalog["layouts"]["fixture"]
        layout.update(bundled={"bundled": "2.0.0"}, bundleSri="sha512-original-plugin")
        before = {path: audit.digest(path) for path in (self.root / "node_modules/bundled").rglob("*") if path.is_file()}
        for sri in (None, "sha512-other-plugin"):
            with self.assertRaisesRegex(ValueError, "Bundled dependency archive integrity differs"):
                audit.stage_dependency_layout(self.root, manifest, catalog, consumer_sri=sri)
        layout["bundled"]["bundled"] = "2.0.1"
        with self.assertRaisesRegex(ValueError, "Bundled dependency identity differs"):
            audit.stage_dependency_layout(self.root, manifest, catalog, consumer_sri=layout["bundleSri"])
        layout["bundled"]["bundled"] = "2.0.0"
        closure = {}
        self.assertEqual(audit.stage_dependency_layout(self.root, manifest, catalog, closure, layout["bundleSri"]),
                         {"parent": "1.0.0"})
        self.assertEqual(closure, {"node_modules/bundled": "2.0.0", "node_modules/parent": "1.0.0"})
        self.assertEqual(before, {path: audit.digest(path) for path in before})

    def test_reviewed_service_name_needs_exact_bytes_package_version_and_path(self):
        raw = b'ctx.get("inspector")\r\n'
        def scan(source, name="sample", version="1", path="main.js"):
            (self.root / path).write_bytes(source)
            return audit.scan(self.root, {"name": name, "version": version},
                              [{"path": path, "bytes": len(source)}])["highRiskReasons"]

        def reviewed(source):
            return {("sample", "1", "main.js"): audit.hashlib.sha256(source).hexdigest()}

        self.assertTrue(scan(raw))
        with patch.dict(audit.REVIEWED_INSPECTOR_SOURCES, reviewed(raw)):
            self.assertEqual(scan(raw), [])
            self.assertTrue(scan(raw.replace(b"\r\n", b"\n")))
            self.assertTrue(scan(raw, name="other"))
            self.assertTrue(scan(raw, version="2"))
            self.assertTrue(scan(raw, path="other.js"))
            self.assertTrue(scan(raw + b'import "inspector"'))
        for suffix in (b'import "node:inspector"', b'require("inspector/promises")', b'process.binding("fs")'):
            with patch.dict(audit.REVIEWED_INSPECTOR_SOURCES, reviewed(raw + suffix)):
                self.assertTrue(scan(raw + suffix))

    def test_stage_only_matching_direct_dependencies(self):
        pins = [self.pin("zod", "4.6.6"), self.pin("fflate", "0.8.4"),
                self.pin("fflate", "0.8.3"), self.pin("yaml", "2.9.1")]
        for version in ("^3.0.0", "^4.6.7", "4.6.5", "*", "^4.0.0-beta.01"):
            with self.subTest(version=version):
                self.assertEqual(audit.stage_dependencies(self.root, {"zod": version}, pins), {})
        self.assertFalse((self.root / "node_modules").exists())
        self.assertEqual(audit.stage_dependencies(self.root / "prerelease", {"zod": "^4.0.0-beta.1"}, pins),
                         {"zod": "4.6.6"})
        deps = {"zod": "^4.0.0", "fflate": "0.8.3"}
        self.assertEqual(audit.stage_dependencies(self.root, deps, pins), {"zod": "4.6.6", "fflate": "0.8.3"})
        self.assertEqual(audit.stage_dependencies(self.root, {"fflate": "0.8.4"}, pins), {})
        self.assertEqual(audit.read_json(self.root / "node_modules/fflate/package.json")["version"], "0.8.3")

    def test_tilde_ranges_preserve_minor_and_patch_floor(self):
        for version, expected in [("0.11.1", False), ("0.11.2", True), ("0.11.9", True), ("0.12.0", False)]:
            self.assertEqual(audit.dependency_matches(version, "~0.11.2"), expected)
        self.assertFalse(audit.dependency_matches("1.2.3", "~1.2"))

    def test_disjunction_requires_each_branch_to_be_supported(self):
        self.assertTrue(audit.dependency_matches("4.0.0", "^3.0.0 || ^4.0.0"))
        self.assertFalse(audit.dependency_matches("5.0.0", "^3.0.0 || ^4.0.0"))
        for invalid in ("^4.0.0 || *", "4.0 || ^4.0.0", "^4.0.0 ||", "||".join(["4.0.0"] * 65)):
            self.assertFalse(audit.dependency_matches("4.0.0", invalid))

    def test_caret_ranges_respect_zero_major_compatibility(self):
        cases = [("0.2.18", "^0.2.1", True), ("0.3.0", "^0.2.1", False),
                 ("0.0.2", "^0.0.1", False), ("0.0.1", "^0.0.1", True),
                 ("1.0.0", "^0.0.0", False), ("0.0.0", "^0.0.0", True),
                 ("3.1.0", "^3.0.1", True), ("0.1.0", "^0.3.0", False),
                 ("0.8.4", "^0.8.3", True), ("4.6.6", "*", False)]
        for version, requested, expected in cases:
            with self.subTest(version=version, requested=requested):
                self.assertEqual(audit.dependency_matches(version, requested), expected)

    def test_transitive_closure_keeps_incompatible_versions_private(self):
        pins = [self.pin("fast-xml-parser", "5.11.2", {"builder": "^1.2.0", "xml-naming": "^0.3.0",
                                                     "@nodable/entities": "^3.0.1"}),
                self.pin("builder", "1.2.0", {"xml-naming": "^0.1.0"}),
                self.pin("xml-naming", "0.3.0"), self.pin("xml-naming", "0.1.0"),
                self.pin("@nodable/entities", "3.1.0"), self.pin("unrelated", "1.0.0")]
        before = {pin["archive"]: audit.digest(self.root / pin["archive"]) for pin in pins}
        closure = {}
        self.assertEqual(audit.stage_dependencies(self.root, {"fast-xml-parser": "5.11.2"}, pins, closure),
                         {"fast-xml-parser": "5.11.2"})
        prefix = "node_modules/fast-xml-parser"
        self.assertEqual(closure, {prefix: "5.11.2", prefix + "/node_modules/builder": "1.2.0",
                                   prefix + "/node_modules/builder/node_modules/xml-naming": "0.1.0",
                                   prefix + "/node_modules/xml-naming": "0.3.0",
                                   prefix + "/node_modules/@nodable/entities": "3.1.0"})
        for path, version in closure.items():
            self.assertEqual(audit.read_json(self.root / path / "package.json")["version"], version)
        self.assertFalse((self.root / "node_modules/unrelated").exists())
        self.assertEqual(before, {pin["archive"]: audit.digest(self.root / pin["archive"]) for pin in pins})

    def test_only_allowlisted_ordinary_peers_and_direct_declarations_win(self):
        pins = [self.pin("@perrylink/dsh-research-core", "0.1.19"),
                self.pin("@deepseek-ai/dsh-tools", "0.3.0")]
        peers = {"@perrylink/dsh-research-core": "^0.1.0", "@deepseek-ai/dsh-tools": "^0.3.0",
                 "unknown-peer": "1.0.0"}
        self.assertEqual(audit.stage_dependencies(self.root, {"@perrylink/dsh-research-core": "0.1.18"}, pins,
                                                 peer_dependencies=peers), {})
        self.assertEqual(audit.stage_dependencies(self.root, {}, pins, peer_dependencies=peers),
                         {"@perrylink/dsh-research-core": "0.1.19"})
        self.assertFalse((self.root / "node_modules/@deepseek-ai").exists())
        self.assertFalse((self.root / "node_modules/unknown-peer").exists())

    def test_missing_transitive_pin_fails_before_host_execution(self):
        pin = self.pin("parent", "1.0.0", {"missing": "^2.0.0"})
        with self.assertRaisesRegex(ValueError, "Missing locked transitive dependency: missing"):
            audit.stage_dependencies(self.root, {"parent": "1.0.0"}, [pin])

    def test_recheck_transitive_archive_before_extraction(self):
        pins = [self.pin("parent", "1.0.0", {"child": "^2.0.0"}), self.pin("child", "2.1.0")]
        (self.root / pins[1]["archive"]).write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "Dependency changed during audit: child"):
            audit.stage_dependencies(self.root, {"parent": "1.0.0"}, pins)
        self.assertFalse((self.root / "node_modules/parent/node_modules").exists())

    def test_manifest_dependency_edges_must_equal_pin(self):
        pin = self.pin("parent", "1.0.0", {"child": "^2.0.0"})
        pin["dependencies"] = {}
        with self.assertRaisesRegex(ValueError, "declarations differ from pin"):
            audit.stage_dependencies(self.root, {"parent": "1.0.0"}, [pin])

    def test_unpack_never_executes_lifecycle_scripts(self):
        scripts = {name: "node -e process.exit(79)" for name in ("preinstall", "install", "postinstall", "prepare")}
        pin = self.pin("lifecycle", "1.0.0", scripts=scripts)
        with (patch.object(audit.subprocess, "run", side_effect=AssertionError("lifecycle execution")),
              patch.object(audit.subprocess, "Popen", side_effect=AssertionError("lifecycle execution"))):
            self.assertEqual(audit.stage_dependencies(self.root, {"lifecycle": "1.0.0"}, [pin]), {"lifecycle": "1.0.0"})
        self.assertEqual(audit.read_json(self.root / "node_modules/lifecycle/package.json")["scripts"], scripts)

    def test_reject_dependency_name_that_leaves_private_tree(self):
        pin = self.pin("fixture", "1.0.0")
        pin["name"] = "../outside"
        with self.assertRaisesRegex(ValueError, "Invalid dependency package name"):
            audit.stage_dependencies(self.root, {"../outside": "1.0.0"}, [pin])

    def test_recheck_archive_before_extraction(self):
        pin = self.pin("zod", "4.6.6")
        (self.root / pin["archive"]).write_bytes(b"changed")
        with self.assertRaisesRegex(ValueError, "Dependency changed"):
            audit.stage_dependencies(self.root, {"zod": "4.6.6"}, [pin])
        self.assertFalse((self.root / "node_modules").exists())

    def test_reject_mismatched_manifest_even_with_matching_digest(self):
        pin = self.pin("yaml", "2.9.1")
        pin["version"] = "2.9.2"
        with self.assertRaisesRegex(ValueError, "identity differs"):
            audit.stage_dependencies(self.root, {"yaml": "2.9.2"}, [pin])

    def test_host_failure_still_checks_originals_after_shutdown(self):
        pin = self.pin("fixture", "1.0.0")
        archive = self.root / pin["archive"]
        audit.save(archive.with_suffix(".json"), {"bytes": archive.stat().st_size, "sri": pin["sri"]})
        audit.save(self.root / "index.json", {"plugins": [{"name": "fixture", "versions": [{"version": "1.0.0"}]}]})
        audit.save(self.root / "meta.json", {"plugins": {"fixture": {"version": "1.0.0", "integrity": pin["sri"]}}})
        out = self.root / "work/plugin-dev/audit23/run"
        host = out.parent / "host/host.mjs"
        host.parent.mkdir(parents=True)
        host.touch()
        args = ["audit", "--only", "fixture", "--host", str(host), "--output", str(out), "--packages", str(self.root),
                "--index", str(self.root / "index.json"), "--metadata", str(self.root / "meta.json")]

        def close():
            (out / ".runs/001/package/package.json").unlink()
            return ""

        with (patch.object(sys, "argv", args), patch.object(audit, "HOST", host),
              patch.object(audit, "sandbox_check", return_value={}), patch.object(audit.shutil, "which", return_value="node"),
              patch.object(audit.subprocess, "check_output", return_value="fixture"), patch.object(audit, "Channel") as channel,
              patch("builtins.print")):
            channel.return_value.request.side_effect = RuntimeError("Host stdout closed")
            channel.return_value.close.side_effect = close
            audit.main()
        row, = audit.read_json(out / "report.json")["plugins"]
        self.assertIn("--only 'fixture'", (out / "README.md").read_text(encoding="utf-8"))
        self.assertEqual(row["status"], "init-error")
        self.assertFalse(row["originalPackageFilesUnchanged"])
        self.assertEqual(row["modifiedOriginalFiles"], ["package.json"])

    def test_locked_cli_uses_mirrored_asset_and_reports_only_declared_roots(self):
        plugin = self.pin("fixture", "1.0.0", {"parent": "1.0.0"}, optional={"addon": "1.0.0"})
        archive = self.root / plugin["archive"]
        pins = [self.pin("parent", "1.0.0", {"transitive": "^1.0.0"}),
                self.pin("addon", "1.0.0"), self.pin("transitive", "1.0.0")]
        manifest, catalog = self.layout(pins, {"parent": "1.0.0", "addon": "1.0.0", "transitive": "1.0.0"},
            {"name": "fixture", "version": "1.0.0", "dependencies": {"parent": "1.0.0"},
             "optionalDependencies": {"addon": "1.0.0"}})
        with tarfile.open(archive, "r:gz") as stream:
            catalog["layouts"]["fixture"]["manifestSha256"] = audit.hashlib.sha256(
                stream.extractfile("package/package.json").read()).hexdigest()
        audit.save(archive.with_suffix(".json"), {"bytes": archive.stat().st_size, "sri": plugin["sri"]})
        audit.save(self.root / "index.json", {"plugins": [{"name": "fixture", "versions": [{"version": "1.0.0"}]}]})
        audit.save(self.root / "meta.json", {"plugins": {"fixture": {"version": "1.0.0", "integrity": plugin["sri"]}}})
        out = self.root / "work/plugin-dev/audit23/run"
        host = out.parent / "mirror/app/src/main/assets/plugin_host/host.mjs"
        host.parent.mkdir(parents=True)
        host.touch()
        asset = host.parent.parent / "plugin_dependency_layouts.json"
        audit.save(asset, catalog)
        repository_asset = self.root / "app/src/main/assets/plugin_dependency_layouts.json"
        repository_asset.parent.mkdir(parents=True)
        repository_asset.write_text("invalid repository asset", encoding="utf-8")
        args = ["audit", "--only", "fixture", "--locked-deps", "--host", str(host), "--output", str(out),
                "--packages", str(self.root), "--index", str(self.root / "index.json"),
                "--metadata", str(self.root / "meta.json")]
        with (patch.object(sys, "argv", args), patch.object(audit, "HOST", host),
              patch.object(audit, "sandbox_check", return_value={}), patch.object(audit.shutil, "which", return_value="node"),
              patch.object(audit.subprocess, "check_output", return_value="fixture"),
              patch.object(audit, "locked_dependencies", return_value=[{"name": "unused"}]),
              patch.object(audit, "stage_dependencies", side_effect=AssertionError("unexpected resolver")),
              patch.object(audit, "Channel") as channel, patch("builtins.print")):
            channel.return_value.request.return_value = {}
            channel.return_value.close.return_value = ""
            audit.main()
        report = audit.read_json(out / "report.json")
        row, = report["plugins"]
        self.assertEqual(report["execution"]["dependencyLayoutsSha256"], audit.digest(asset))
        self.assertTrue(row["dependencyLayout"])
        self.assertEqual(row["stagedDependencies"], {"parent": "1.0.0", "addon": "1.0.0"})
        self.assertEqual(row["stagedPeerDependencies"], {})
        self.assertEqual(row["stagedDependencyClosure"], {"node_modules/parent": "1.0.0",
                         "node_modules/addon": "1.0.0", "node_modules/transitive": "1.0.0"})
        self.assertTrue(row["originalPackageFilesUnchanged"])
        self.assertEqual(row["status"], "initialized-no-ready-surface")

    def test_selected_matrix_replaces_only_exact_replayed_versions(self):
        (self.root / "docs").mkdir()
        matrix = "DSH_PLUGIN_MATRIX.csv"
        (self.root / "docs" / matrix).write_text(
            "包名,精确版本,SHA512-SRI,宿主回放时间（UTC）,离线宿主,本轮限制或原因,验证深度\n"
            "a,1.0.0,sri1,old,非界面注册,,已验证\na,2.0.0,sri2,old,初始化失败,previous,未回放\n",
            encoding="utf-8")
        report = {"execution": {"hostConsistent": True, "selectedOnly": True}, "generatedAt": "new",
                  "plugins": [dict(name="a", version="2.0.0", integrity={"verified": True, "sri": "sri2"}, status="static-only")]}
        audit.export_matrix(self.root, report)
        with (self.root / matrix).open(encoding="utf-8-sig", newline="") as stream:
            prior, updated = csv.DictReader(stream)
        self.assertEqual((prior["宿主回放时间（UTC）"], prior["离线宿主"], prior["验证深度"]), ("old", "非界面注册", "已验证"))
        self.assertEqual((updated["宿主回放时间（UTC）"], updated["离线宿主"], updated["本轮限制或原因"]), ("new", "仅静态检查", ""))
        report["execution"]["selectedOnly"] = False
        audit.export_matrix(self.root, report)
        with (self.root / matrix).open(encoding="utf-8-sig", newline="") as stream:
            prior = next(csv.DictReader(stream))
        self.assertEqual((prior["宿主回放时间（UTC）"], prior["离线宿主"]), ("", "不在本次样本"))

    def test_guard_counts_keep_explicit_zero_separate_from_old_or_unexecuted_hosts(self):
        (self.root / "docs").mkdir()
        matrix = "DSH_PLUGIN_MATRIX.csv"
        (self.root / "docs" / matrix).write_text(
            "包名,精确版本,SHA512-SRI,验证深度\n" + "".join(f"{name},1.0.0,sri,保留\n" for name in "abcd"),
            encoding="utf-8")
        rows = [dict(name=name, version="1.0.0", integrity={"verified": True, "sri": "sri"},
                     status="registered", init={}, surfaces={}, tools=[], commands=[], registrations=registration)
                for name, registration in zip("abc", ({"registeredToolGuards": 2}, {"registeredToolGuards": 0}, {}))]
        rows.append(dict(name="d", version="1.0.0", integrity={"verified": True, "sri": "sri"}, status="static-only"))
        report = {"execution": {"hostConsistent": True}, "plugins": rows}
        self.assertEqual(audit.summary(report)["toolGuardsRegistered"], 2)
        audit.export_matrix(self.root, report)
        with (self.root / matrix).open(encoding="utf-8-sig", newline="") as stream:
            self.assertEqual([row["工具守卫注册数"] for row in csv.DictReader(stream)], ["2", "0", "", ""])

    def test_matrix_preserves_manual_checks_and_distinguishes_no_execution(self):
        (self.root / "docs").mkdir()
        matrix = "DSH_PLUGIN_MATRIX.csv"
        (self.root / "docs" / matrix).write_text(
            "包名,精确版本,SHA512-SRI,验证深度,待验收项\na,1.0.0,sri,已回放,真机\nb,1.0.0,sri,未回放,安装\n", encoding="utf-8")
        rows = [dict(name=name, version="1.0.0", integrity={"verified": True, "sri": "sri"}, status=status)
                for name, status in (("a", "static-only"), ("b", "dependency-error"))]
        rows[1]["error"] = "Dependency changed during audit: zod"
        rows[1]["stagedPeerDependencies"] = {"@sample/core": "2.0.1"}
        rows[1]["stagedDependencyClosure"] = {
            "node_modules/@sample/core": "2.0.1", "node_modules/@sample/core/node_modules/xml": "0.3.0",
            "node_modules/@sample/core/node_modules/xml/node_modules/@sample/codec": "1.4.0",
        }
        report = {"execution": {"hostConsistent": True}, "plugins": rows}
        audit.export_matrix(self.root, report)
        with (self.root / matrix).open(encoding="utf-8-sig", newline="") as stream:
            a, b = csv.DictReader(stream)
        self.assertEqual((a["离线宿主"], a["验证深度"], a["待验收项"]), ("仅静态检查", "已回放", "真机"))
        self.assertEqual((b["离线宿主"], b["本轮限制或原因"]), ("依赖准备失败", rows[1]["error"]))
        self.assertEqual(b["离线补齐普通 peer"], "@sample/core@2.0.1")
        self.assertEqual(b["离线补齐传递依赖"], "@sample/codec@1.4.0; xml@0.3.0")
        rows[0]["integrity"]["sri"] = "different"
        with self.assertRaisesRegex(ValueError, "Mismatched archive"):
            audit.export_matrix(self.root, report)


class PluginMarketAuditOfflineBoundaryTest(unittest.TestCase):
    def row(self, blocked=None, kinds=None):
        return dict(name="fixture", version="1.0.0", status="ready", stderr="Original stderr retained",
                    init={}, surfaces={}, registrations={}, tools=[], commands=[],
                    integrity={"verified": True, "sri": "sri"},
                    views=[dict(surface="panels", id="fixture", scope="session", ok=True, result={"original": True})],
                    observations={"offline-import": [{"module": "http"}], "blocked": blocked or [],
                                  "offline-boundary": [{"kind": kind} for kind in kinds or []]})

    def test_static_import_does_not_claim_business_verification(self):
        row = self.row()
        audit.annotate_offline_boundary(row, True)
        self.assertEqual(row["status"], "ready")
        self.assertEqual(row["offlineBoundary"]["state"], "restricted-static-import-only")
        self.assertFalse(row["offlineBoundary"]["businessBehaviorVerified"])
        self.assertFalse(row["offlineBoundary"]["denied"])

    def test_caught_io_denial_overrides_ready_and_keeps_original_results(self):
        row = self.row(["http.createServer"], ["network-io-denied"])
        original = copy.deepcopy(row)
        audit.annotate_offline_boundary(row, True)
        audit.annotate_offline_boundary(row, True)
        self.assertEqual(row["status"], "sandbox-network-blocked")
        self.assertEqual(row["lifecycleStatus"], "ready")
        self.assertEqual(row["views"], original["views"])
        self.assertEqual(row["stderr"], original["stderr"])

    def test_strict_module_denial_and_caught_process_denial_are_separate(self):
        row = self.row(["import node:net"])
        row["observations"]["offline-import"] = []
        audit.annotate_offline_boundary(row)
        self.assertEqual(row["status"], "sandbox-module-blocked")
        self.assertEqual(row["offlineBoundary"]["mode"], "strict-import-denial")
        row = self.row(["child_process.spawn"])
        audit.annotate_offline_boundary(row, True)
        self.assertEqual(row["status"], "sandbox-operation-blocked")

    def test_unsupported_named_export_keeps_original_link_error(self):
        row = self.row()
        row["error"] = "The requested module 'node:http' does not provide an export named 'globalAgent'"
        audit.annotate_offline_boundary(row, True)
        self.assertEqual(row["status"], "sandbox-export-blocked")
        self.assertEqual(row["offlineBoundary"]["unsupportedExportError"], row["error"])

    def test_report_and_matrix_explicitly_describe_intercepted_return(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "docs").mkdir()
            (root / "docs/DSH_PLUGIN_MATRIX.csv").write_text(
                "包名,精确版本,SHA512-SRI,验证深度\nfixture,1.0.0,sri,保留人工检查\n", encoding="utf-8")
            report = dict(generatedAt="synthetic", execution=dict(hostConsistent=True, selectedOnly=True, offlineImports=True),
                          plugins=[self.row(["http.createServer"], ["network-io-denied"])])
            with patch.object(audit, "ROOT", root):
                audit.write_report(root, report)
                audit.export_matrix(root, report)
            saved = json.loads((root / "report.json").read_text(encoding="utf-8"))
            self.assertEqual(saved["summary"]["offlineBoundaryDenied"], 1)
            with (root / "DSH_PLUGIN_MATRIX.csv").open(encoding="utf-8-sig", newline="") as stream:
                row, = csv.DictReader(stream)
            self.assertEqual(row["离线宿主"], "离线环境拒绝网络行为")
            self.assertIn("网络 I/O 拒绝", row["离线拦截环境"])
            self.assertIn("存在拒绝", row["面板与数据回放"])
            self.assertIn("http.createServer", row["本轮限制或原因"])
            self.assertEqual(row["验证深度"], "保留人工检查")


@unittest.skipUnless(shutil.which("node"), "Node is required for the offline audit preflight")
class PluginMarketAuditOfflinePreflightTest(unittest.TestCase):
    def test_status_codes_copy_and_global_network_denials(self):
        with tempfile.TemporaryDirectory() as directory:
            checked = audit.sandbox_check(Path(directory), shutil.which("node"), True)
            self.assertTrue(checked["passed"])
            self.assertTrue(checked["noNetworkRequests"])
            self.assertIn("native static STATUS_CODES frozen null-prototype copy", checked["checks"])
            logs = Path(checked["stderrLog"]).read_text(encoding="utf-8")
        prefix = "[market-audit:offline-boundary] "
        boundaries = [json.loads(line[len(prefix):]) for line in logs.splitlines() if line.startswith(prefix)]
        for name in ("fetch", "WebSocket", "EventSource"):
            with self.subTest(client=name):
                self.assertIn({"kind": "network-io-denied", "operation": name}, boundaries)
                row = dict(status="registered", stderr=logs,
                           observations={"blocked": [name], "offline-boundary": [
                               item for item in boundaries if item["operation"] == name]})
                audit.annotate_offline_boundary(row, True)
                self.assertEqual(row["status"], "sandbox-network-blocked")
        for specifier in ("http", "node:http"):
            self.assertIn("CJS " + specifier, checked["checks"])
            self.assertIn("getBuiltinModule " + specifier, checked["checks"])

    def test_business_bus_opt_in_requires_exact_preload_query_and_keeps_io_denied(self):
        source = r"""
          import assert from 'node:assert/strict';
          import { createRequire } from 'node:module';
          const { PluginLoader } = await import(new URL('./loader.mjs', process.env.MAPLE_AUDIT_HOST_URL));
          const { NativeAdapter } = await import(new URL('./native-adapter.mjs', process.env.MAPLE_AUDIT_HOST_URL));
          const selected = process.argv[1] === '?business';
          for (const [target, key] of [[PluginLoader.prototype, 'tool'], [PluginLoader.prototype, 'runCommand'],
                                      [NativeAdapter.prototype, 'invoke']]) {
            assert.equal(/return blocked\('host\./.test(target[key].toString()), !selected);
          }
          assert.equal(/emit\('registry'/.test(PluginLoader.prototype.start.toString()), !selected);
          function denied(fn, marker) {
            assert.match(Function.prototype.toString.call(fn), /return blocked\(name, boundary\)/);
            assert.throws(() => Reflect.apply(fn, undefined, []), error => error.message.includes(marker));
          }
          denied(fetch, 'network-io-denied');
          const net = await import('node:net');
          denied(net.connect, 'network-io-denied');
          const child = await import('node:child_process');
          denied(child.spawn, 'Audit blocked side effect:');
          assert.throws(() => createRequire(process.cwd() + '/probe.cjs')('node:http'), /Audit blocked side effect:/);
          await assert.rejects(import('node:worker_threads'), /Audit blocked side effect:/);
          console.log(JSON.stringify({ passed: true }));
        """
        for query in ("?business", "?business=1", "?other"):
            with self.subTest(query=query), tempfile.TemporaryDirectory() as directory:
                args, env = audit.node_setup(Path(directory), shutil.which("node"), True)
                args[args.index("--import") + 1] += query
                checked = audit.subprocess.run(args + ["--input-type=module", "--eval", source, query],
                                               cwd=directory, env=env, capture_output=True, timeout=10,
                                               text=True, encoding="utf-8",
                                               creationflags=getattr(audit.subprocess, "CREATE_NO_WINDOW", 0))
                self.assertEqual(checked.returncode, 0, checked.stderr)
                prefix = "[market-audit:sandbox] "
                sandbox, = [json.loads(line[len(prefix):]) for line in checked.stderr.splitlines() if line.startswith(prefix)]
                self.assertEqual(sandbox["businessTest"], query == "?business")
                self.assertEqual(sandbox["tools"], "business-test" if query == "?business" else "blocked")
                self.assertEqual(sandbox["commands"], sandbox["tools"])
                self.assertEqual(sandbox["invokes"], sandbox["tools"])
