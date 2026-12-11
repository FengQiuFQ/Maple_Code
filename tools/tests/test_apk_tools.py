import contextlib
import hashlib
import importlib.util
import io
import json
import sys
import tempfile
import unittest
import warnings
import zipfile
from pathlib import Path
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]
SCRIPTS = ROOT / "app/src/main/assets/linux/apk-analysis"
sys.dont_write_bytecode = True


def load(name):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


editor = load("file_editor")
cstool = load("cstool")


class FileEditorTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "input with spaces.bin"
        self.source.write_bytes(b"\x7fELF\x00\x01\x02\x03")
        self.target = self.root / "output.bin"

    def run_command(self, *args):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            result = editor.main(list(map(str, args)))
        return result, out.getvalue(), err.getvalue()

    def test_info_reports_actual_hash_and_format(self):
        code, out, _ = self.run_command("info", self.source)
        info = json.loads(out)
        self.assertEqual(0, code)
        self.assertEqual("elf", info["type"])
        self.assertEqual(hashlib.sha256(self.source.read_bytes()).hexdigest(), info["sha256"])
        self.assertEqual(8, info["size"])

    def test_info_recognizes_apk(self):
        with zipfile.ZipFile(self.source, "w") as archive:
            archive.writestr("AndroidManifest.xml", b"manifest")
        self.assertEqual("apk", json.loads(self.run_command("info", self.source)[1])["type"])

    def test_hex_uses_requested_offset(self):
        code, out, _ = self.run_command("hex", self.source, "--offset", "0x4", "--length", "2")
        self.assertEqual(0, code)
        self.assertIn("00000004  00 01", out)

    def test_hex_limits_output(self):
        self.assertEqual(1, self.run_command("hex", self.source, "--length", "0x100001")[0])

    def test_patch_creates_new_file_and_preserves_input(self):
        original = self.source.read_bytes()
        code, _, _ = self.run_command("patch", self.source, "--offset", "4", "--expect", "0001",
                                      "--replace", "aabb", "--output", self.target)
        self.assertEqual(0, code)
        self.assertEqual(original, self.source.read_bytes())
        self.assertEqual(original[:4] + b"\xaa\xbb" + original[6:], self.target.read_bytes())

    def test_patch_rejects_wrong_original_bytes(self):
        code, _, error = self.run_command("patch", self.source, "--expect", "ff", "--replace", "00",
                                          "--output", self.target)
        self.assertEqual(1, code)
        self.assertIn("do not match", error)
        self.assertFalse(self.target.exists())

    def test_patch_rejects_length_change_and_empty_patch(self):
        for before, after in (("7f", "aabb"), ("", "")):
            code, _, _ = self.run_command("patch", self.source, "--expect", before, "--replace", after,
                                          "--output", self.target)
            self.assertEqual(1, code)
            self.assertFalse(self.target.exists())

    def test_patch_rejects_offset_past_end(self):
        self.assertEqual(1, self.run_command("patch", self.source, "--offset", "100", "--expect", "00",
                                           "--replace", "01", "--output", self.target)[0])

    def test_patch_preserves_existing_output(self):
        self.target.write_bytes(b"existing")
        self.assertEqual(1, self.run_command("patch", self.source, "--expect", "7f", "--replace", "00",
                                           "--output", self.target)[0])
        self.assertEqual(b"existing", self.target.read_bytes())

    def test_patch_rejects_input_as_output(self):
        original = self.source.read_bytes()
        self.assertEqual(1, self.run_command("patch", self.source, "--expect", "7f", "--replace", "00",
                                           "--output", self.source)[0])
        self.assertEqual(original, self.source.read_bytes())

    def test_zip_extracts_only_to_explicit_destination(self):
        with zipfile.ZipFile(self.source, "w") as archive:
            archive.writestr("../outside.dex", b"dex\n035\x00")
        self.assertEqual(0, self.run_command("zip", self.source, "--entry", "../outside.dex",
                                           "--output", self.target)[0])
        self.assertEqual(b"dex\n035\x00", self.target.read_bytes())
        self.assertFalse((self.root.parent / "outside.dex").exists())

    def test_zip_lists_entries_without_extracting(self):
        with zipfile.ZipFile(self.source, "w") as archive:
            archive.writestr("name with spaces", b"abc")
        code, out, _ = self.run_command("zip", self.source)
        self.assertEqual(0, code)
        self.assertEqual("name with spaces", json.loads(out)["name"])
        self.assertEqual(1, len(list(self.root.iterdir())))

    def test_zip_rejects_ambiguous_or_missing_entry(self):
        with warnings.catch_warnings(), zipfile.ZipFile(self.source, "w") as archive:
            warnings.simplefilter("ignore", UserWarning)
            archive.writestr("same", b"a")
            archive.writestr("same", b"b")
        for entry in ("same", "missing"):
            self.assertEqual(1, self.run_command("zip", self.source, "--entry", entry,
                                               "--output", self.target)[0])
            self.assertFalse(self.target.exists())

    def test_zip_rejects_implicit_output(self):
        with zipfile.ZipFile(self.source, "w") as archive:
            archive.writestr("entry", b"a")
        self.assertEqual(1, self.run_command("zip", self.source, "--entry", "entry")[0])
        self.assertEqual(1, self.run_command("zip", self.source, "--output", self.target)[0])

    def test_elf_passes_literal_path_without_shell(self):
        with patch.object(editor.subprocess, "run") as run:
            run.return_value.returncode = 0
            self.assertEqual(0, self.run_command("elf", self.source)[0])
            args, options = run.call_args
            self.assertEqual(["readelf", "-W", "-h", "-l", "-S", "-d", "--", str(self.source)], args[0])
            self.assertNotIn("shell", options)


class BuiltinSkillTest(unittest.TestCase):
    def test_manifest_and_skill_match_real_commands(self):
        assets = ROOT / "app/src/main/assets"
        manifest = json.loads((assets / "builtin_skills/manifest.json").read_text(encoding="utf-8"))
        entry, = [item for item in manifest["skills"] if item["id"] == "apk-reverse"]
        skill = (assets / entry["assetPath"] / "SKILL.md").read_text(encoding="utf-8")
        self.assertIn("name: apk-reverse", skill)
        self.assertIn(entry["description"], skill)
        for command in ("apktool", "aapt2", "apksigner", "zipalign", "apkeditor", "smali", "baksmali", "cstool", "file_editor"):
            self.assertIn(command, skill)
        self.assertNotIn(".ps1", skill)
        self.assertNotIn("debug.keystore", skill)


@unittest.skipUnless(importlib.util.find_spec("capstone"), "Capstone smoke test requires its Python bindings")
class CapstoneTest(unittest.TestCase):
    def test_arm64_and_x86_disassemble_real_machine_code(self):
        for arch, code in (("arm64", "c0035fd6"), ("x64", "c3")):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                self.assertEqual(0, cstool.main([arch, code, "1000"]))
            self.assertIn("1000", out.getvalue())
            self.assertIn("ret", out.getvalue())

    def test_partial_decode_and_bad_hex_fail(self):
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(1, cstool.main(["arm64", "ff"]))
            self.assertEqual(1, cstool.main(["x64", "not-hex"]))


if __name__ == "__main__":
    unittest.main()
