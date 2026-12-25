"""Replay the pinned 256-package market against the actual bundled Node host, offline.

Run: py tools/tests/plugin_market_audit.py --output work/plugin-dev/audit23
Optional: --only PACKAGE (repeatable), --static-only, --locked-deps, --timeout 20.
--offline-imports permits fixed restricted ESM network namespaces; every network I/O
entry and constructor still fails synchronously. The default denies their imports.
No npm install, package script, tool, command, action, or network request is executed.
"""
from __future__ import annotations

import argparse
import base64
import collections
import csv
import gzip
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import queue
import re
import shutil
import subprocess
import tarfile
import threading
import time

ROOT = Path(__file__).resolve().parents[2]
HOST = ROOT / "app/src/main/assets/plugin_host/host.mjs"
PRELOAD = Path(__file__).with_name("plugin_market_audit.offline.mjs")
MAX_ARCHIVE = 64 * 1024 * 1024
MAX_EXPANDED = 128 * 1024 * 1024
MAX_FILE = 64 * 1024 * 1024
MAX_FILES = 4096
MAX_LOG = 128 * 1024
VIEW_SURFACES = {"panels", "overview.cards", "composer.docks"}
FEED_SURFACES = {"composer.banner", "composer.strip", "turn.note", "drawer.sessionBadge", "settings.items"}
RISKY = re.compile(r"process\s*\.\s*(?:binding|_linkedBinding|_kill|_debugProcess)\s*\(|['\"](?:node:)?inspector(?:/promises)?['\"]")
IMPORT = re.compile(r"(?:\bfrom\s*|\bimport\s*(?:\(\s*)?|\brequire\s*\(\s*)['\"]([^'\"\r\n]+)['\"]")
XML_DEPENDENCY_PINS = (
    ("fast-xml-parser", "5.11.2", "R9iDuNrQYeQut46cn2r2wHKn4HYzVDvDm5J1wW+koZewykv0yuO2HChTYeZtrULyHIDM9cj9TUXloCsueCQUog==",
     {"@nodable/entities": "^3.0.1", "fast-xml-builder": "^1.2.0", "is-unsafe": "^2.0.0",
      "path-expression-matcher": "^1.6.2", "strnum": "^2.4.2", "xml-naming": "^0.3.0"}),
    ("strnum", "2.4.2", "rDG3Ah4TV0k1hWvLSzkZtMmLN9+eS+h3knq4MP6A42Y3Yh5qGNnOUs1jJkoSr8FG5dsL28c7KgkIBzSEykqtuw==",
     {"anynum": "^1.0.1"}),
    ("is-unsafe", "2.0.0", "2LdV822R+wmI86unXA93WCFpL6g+av8ynWk0nrHyJqGop5VoocYsSLFgN8jrfalT6iGeLNM4KXuVSsULP53kEA==", {}),
    ("xml-naming", "0.3.0", "ghig2TBE/H11aOVgmahA3MhimvkBr6JIYknH/Dhdk10nXwdbIqBJsbfMxpvFPG8bAw77gN29aQWvKpmVoPlvPQ==", {}),
    ("xml-naming", "0.1.0", "k8KO9hrMyNk6tUWqUfkTEZbezRRpONVOzUTnc97VnCvyj6Tf9lyUR9EDAIeiVLv56jsMcoXEwjW8Kv5yPY52lw==", {}),
    ("fast-xml-builder", "1.2.0", "00aAWieqff+ZJhsXA4g1g7M8k+7AYoMUUHF+/zFb5U6Uv/P0Vl4QZo84/IcufzYalLuEj9928bXN9PbbFzMF0Q==",
     {"path-expression-matcher": "^1.5.0", "xml-naming": "^0.1.0"}),
    ("@nodable/entities", "3.1.0", "LsS/DjHr+uDM647Gru/cA8+J3a3HfhttwCKLyuoyN7yXTFCxKBtSgMQBvrW9yNPa2/zDRUNuGPaH5QUFoa4arQ==", {}),
    ("path-expression-matcher", "1.6.2", "enSlaiat05iasnzmgNxRj8reFdj3puY2QpNgP1aPIaVfT6nn9ICuPoFlKHk8EN22HcwewshO+mN2DGbkCEOtqQ==", {}),
    ("anynum", "1.0.1", "N6//FLET/tXYNM/F6ABca1oH6fWB+KlTt909Le28WMDBk8oaT4vY17DCrwg2MvmuqUKt3Ni4N5dGJ/EoBgcO6A==", {}),
)


def digest(path: Path, algorithm="sha256", encoding="hex"):
    value = hashlib.new(algorithm)
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return base64.b64encode(value.digest()).decode("ascii") if encoding == "base64" else value.hexdigest()


def read_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def save(path: Path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def repo_path(path: Path):
    try:
        return path.relative_to(ROOT).as_posix()
    except ValueError:
        return str(path)


class LimitedArchive(io.RawIOBase):
    def __init__(self, stream):
        self.stream, self.count = stream, 0

    def readable(self):
        return True

    def read(self, size=-1):
        if size < 0 or size > MAX_EXPANDED - self.count:
            raise ValueError("Decompressed archive exceeds limit")
        chunk = self.stream.read(size)
        self.count += len(chunk)
        return chunk


LAYOUT_ARCHIVE_ALIASES = {
    ("agent-base", "7.1.4"): "sha512-MnA+YT8fwfJPgBx3m60MNqakm30XOkyIoH1y6huTQvC0PwZG7ki8NacLBcrPbNoo8vEZy7Jpuk7+jMO+CUovTQ==",
    ("https-proxy-agent", "7.0.6"): "sha512-vK9P5/iUfdl95AI+JVyUuIcVtd4ofvtrOr3HNtM2yxC9bnMbEdp3x01OhQNnjb8IJYi38VlTE3mBXwcfvywuSw==",
}


def _layout_archive_aliases(archive, pin):
    sri = LAYOUT_ARCHIVE_ALIASES.get((pin.get("name"), pin.get("version"))) if pin else None
    if sri and pin.get("sri") == sri:
        if archive.stat().st_size > MAX_ARCHIVE or "sha512-" + digest(archive, "sha512", "base64") != sri:
            raise ValueError("Dependency changed during audit: " + pin["name"])
        return True
    return False


def archive_members(archive: Path, pin=None):
    """Validate every archive path/type/size before any filesystem extraction."""
    aliases = _layout_archive_aliases(archive, pin)
    rows, seen, total = [], {}, 0
    with gzip.open(archive, "rb") as gz:
        with tarfile.open(fileobj=LimitedArchive(gz), mode="r|") as tar:
            for member in tar:
                name = member.name.rstrip("/")
                parts = PurePosixPath(name).parts
                if (not parts or parts[0] != "package" or ".." in name.split("/") or (not aliases and "." in name.split("/"))
                        or "\\" in name or len(name) > 230 or re.search(r'[\x00-\x1f<>:"|?*]', name)
                        or any(p.endswith((".", " ")) for p in parts)
                        or any(re.fullmatch(r"(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?", p) for p in parts)):
                    raise ValueError(f"Rejected archive path: {name[:240]}")
                if not member.isfile() and not member.isdir():
                    raise ValueError(f"Rejected archive entry type: {name}")
                total += member.size
                if member.size < 0 or member.size > MAX_FILE or total > MAX_EXPANDED or len(rows) >= MAX_FILES:
                    raise ValueError("Archive file/count/expanded-byte limit exceeded")
                canonical = "/".join(parts) if aliases else name
                identity = (canonical, member.size, hashlib.sha256(tar.extractfile(member).read()).hexdigest()
                            if aliases and member.isfile() else None)
                folded = canonical.casefold()
                if folded in seen and (not aliases or not member.isfile() or seen[folded] != identity):
                    raise ValueError(f"Duplicate/case-colliding archive path: {name}")
                seen[folded] = identity
                rows.append((name, member.size, member.isfile()))
    return rows, total


def unpack(archive: Path, run: Path, expected, package_name="package", pin=None):
    aliases = _layout_archive_aliases(archive, pin)
    rows, written, count = [], {}, 0
    with tarfile.open(archive, "r:gz") as tar:
        for index, member in enumerate(tar):
            count += 1
            if index >= len(expected) or (member.name.rstrip("/"), member.size, member.isfile()) != expected[index]:
                raise ValueError("Archive changed after validation")
            path = run.joinpath(package_name, *PurePosixPath(member.name).parts[1:])
            if not path.resolve().is_relative_to(run.resolve()):
                raise ValueError("Extraction target leaves private run directory")
            if member.isdir():
                path.mkdir(parents=True, exist_ok=True)
                continue
            relative = "/".join(PurePosixPath(member.name).parts[1:])
            if aliases and relative in written:
                data = tar.extractfile(member).read()
                identity = (len(data), hashlib.sha256(data).hexdigest())
                if identity != (member.size, written[relative]) or digest(path) != identity[1]:
                    raise ValueError("Conflicting archive alias: " + relative)
                continue
            path.parent.mkdir(parents=True, exist_ok=True)
            file_hash = hashlib.sha256()
            with tar.extractfile(member) as source, path.open("xb") as target:
                remaining = member.size
                while remaining:
                    chunk = source.read(min(1024 * 1024, remaining))
                    if not chunk:
                        raise ValueError("Truncated archive member")
                    remaining -= len(chunk)
                    target.write(chunk)
                    file_hash.update(chunk)
            written[relative] = file_hash.hexdigest()
            rows.append({"path": relative,
                         "bytes": member.size, "sha256": file_hash.hexdigest()})
    if count != len(expected):
        raise ValueError("Archive changed after validation")
    rows.sort(key=lambda row: row["path"])
    return rows


def locked_dependencies():
    """Verified offline tarballs and their exact declared dependency edges; no resolver/network."""
    pins = []
    for runtime, names in (("0.3.0-rc.2", ("zod", "yaml", "fflate")), ("0.2.2-rc.1", ("fflate",))):
        lock = ROOT / "work/dsh-go-audit-233/upstream/runtime/locks" / ("dsh-" + runtime) / "package-lock.json"
        packages = read_json(lock)["packages"]
        for name in names:
            spec = packages["node_modules/" + name]
            version = spec["version"]
            if not re.fullmatch(r"\d+\.\d+\.\d+", version) or spec.get("dependencies"):
                raise ValueError(f"Unexpected dependency lock entry for {name}")
            pins.append(dict(name=name, version=version, runtime=runtime, sri=spec["integrity"],
                             archive=f"work/plugin-dev/vendor23/{name}-{version}.tgz", dependencies={}))
    for name, version, integrity, dependencies in XML_DEPENDENCY_PINS:
        pins.append(dict(name=name, version=version, sri="sha512-" + integrity, dependencies=dependencies,
                         archive=f"work/plugin-dev/vendor23/{name.replace('/', '__')}-{version}.tgz"))
    from plugin_research_deps import RESEARCH_DEPENDENCY_PINS
    from plugin_runtime_deps import RUNTIME_DEPENDENCY_PINS
    from plugin_format_deps import FORMAT_DEPENDENCY_PINS
    from plugin_transport_deps import TRANSPORT_DEPENDENCY_PINS
    pins.extend(RESEARCH_DEPENDENCY_PINS)
    pins.extend(RUNTIME_DEPENDENCY_PINS)
    pins.extend(FORMAT_DEPENDENCY_PINS)
    pins.extend(TRANSPORT_DEPENDENCY_PINS)
    for pin in pins:
        archive = ROOT / pin["archive"]
        if archive.stat().st_size > MAX_ARCHIVE or "sha512-" + digest(archive, "sha512", "base64") != pin["sri"]:
            raise ValueError(f"Offline dependency integrity mismatch: {pin['name']}@{pin['version']}")
    return pins


_DEPENDENCY_VERSION = re.compile(
    r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)"
    r"(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?")
_DEPENDENCY_RANGE_VERSION = r"[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?"
_DEPENDENCY_COMPARATOR = re.compile(r"(>=|<=|>|<)\s*(" + _DEPENDENCY_RANGE_VERSION + r")", re.ASCII)
_DEPENDENCY_RANGE = re.compile(
    r"(?:[~^]?" + _DEPENDENCY_RANGE_VERSION + r"|\^[1-9][0-9]*(?:\.[0-9]+)?|[0-9]+|"
    r"(?:>=|<=|>|<)\s*" + _DEPENDENCY_RANGE_VERSION
    + r"(?:\s+(?:>=|<=|>|<)\s*" + _DEPENDENCY_RANGE_VERSION + r")*)", re.ASCII)
_UNDECLARED_OPTIONAL = object()


def _dependency_version(value):
    match = _DEPENDENCY_VERSION.fullmatch(value) if isinstance(value, str) else None
    if match is None or any(len(part) > 16 for part in match.group(1, 2, 3)):
        return None
    numbers = tuple(map(int, match.group(1, 2, 3)))
    if any(number > 9_007_199_254_740_991 for number in numbers):
        return None
    pre = match.group(4)
    if pre is None:
        return (*numbers, (1,))
    identifiers = pre.split(".")
    if any(part.isdigit() and len(part) > 1 and part.startswith("0") for part in identifiers):
        return None
    return (*numbers, (0, tuple((0, len(part), part) if part.isdigit() else (1, part) for part in identifiers)))


def dependency_matches(version, requested):
    """Match the strict installer subset with PluginSemver's includePrerelease=true rules."""
    if not isinstance(version, str) or len(version) > 256 or not isinstance(requested, str) or len(requested) > 4096:
        return False
    actual = _dependency_version(version)
    parts = [part.strip() for part in requested.split("||")]
    if actual is None or len(parts) > 64 or not all(_DEPENDENCY_RANGE.fullmatch(part) for part in parts):
        return False
    alternatives = []
    for part in parts:
        if part[0] in "><":
            comparators = [(operator, _dependency_version(value))
                           for operator, value in _DEPENDENCY_COMPARATOR.findall(part)]
        else:
            operator = part[0] if part[0] in "~^" else ""
            value = part.lstrip("~^")
            short = value.count(".") < 2
            minimum = _dependency_version(value + ".0" * (2 - value.count(".")) if short else value)
            if minimum is None:
                return False
            if short:
                minimum = (*minimum[:3], (0, ((0, 1, "0"),)))
            comparators = [("", minimum)]
            if operator or short:
                core = minimum[:3]
                significant = 0 if short else 1 if operator == "~" else next((index for index, item in enumerate(core) if item), 2)
                maximum = (*core[:significant], core[significant] + 1, *([0] * (2 - significant)), (0, ((0, 1, "0"),)))
                comparators = [(">=", minimum), ("<", maximum)]
        if len(comparators) > 64 or any(target is None for _, target in comparators):
            return False
        alternatives.append(comparators)

    def accepts(operator, target):
        if operator == ">":
            return actual > target
        if operator == ">=":
            return actual >= target
        if operator == "<":
            return actual < target
        if operator == "<=":
            return actual <= target
        return actual == target

    return any(all(accepts(operator, target) for operator, target in comparators) for comparators in alternatives)


def _unsupported_optional(manifest):
    return "optionalDependencies" in manifest and (
        not isinstance(manifest["optionalDependencies"], dict) or bool(manifest["optionalDependencies"]))


def host_provided_dependency(manifest, name, requested):
    """Identify the audited direct media edge; the caller retains optional precedence."""
    return (manifest is not None and manifest.get("name") == "@ccch1mneyyy/dsh-media" and
            manifest.get("version") == "0.4.0" and name == "@deepseek-ai/dsh-home-paths" and
            requested == "0.2.1-rc.4 || >=0.2.2-rc.1 <0.3.0-0 || >=0.3.0-alpha.1 <0.4.0-0" and
            manifest.get("dependencies", {}).get(name) == requested)


def stage_dependencies(directory, dependencies, pins, closure=None, peer_dependencies=None,
                       optional_dependencies=_UNDECLARED_OPTIONAL, consumer_manifest=None):
    """Stage only declared matching roots, with private, verified transitive module trees."""
    staged = {}
    optional = {} if optional_dependencies is _UNDECLARED_OPTIONAL else optional_dependencies
    if not isinstance(optional, dict):
        return staged
    roots = {name: requested for name, requested in {**dependencies, **optional}.items()
             if name in optional or not host_provided_dependency(consumer_manifest, name, requested)}
    dependencies = {**{name: requested for name, requested in (peer_dependencies or {}).items()
                       if not name.startswith("@deepseek-ai/") and any(pin["name"] == name for pin in pins)},
                    **roots}

    def select(name, requested):
        if name.startswith("@deepseek-ai/") and name not in {"@deepseek-ai/schemastery", "@deepseek-ai/cosmokit"}:
            return None
        return next((pin for pin in pins if pin["name"] == name and dependency_matches(pin["version"], requested)), None)

    if "lucide-react" in dependencies and (select("lucide-react", dependencies["lucide-react"]) or {}).get("version") == "0.468.0":
        react = select("react", dependencies.get("react", "18.3.1"))
        if (not react or react["version"] != "18.3.1" or
                not dependency_matches("18.3.1", (peer_dependencies or {}).get("react", "18.3.1"))):
            return staged
        dependencies["react"] = "18.3.1"

    def complete(name, requested, ancestors=(), required=True):
        pin = select(name, requested)
        if pin is None:
            return not required
        coordinate = (name, pin["version"])
        return coordinate not in ancestors and not _unsupported_optional(pin) and all(
            complete(child, requirement, ancestors + (coordinate,)) for child, requirement in pin.get("dependencies", {}).items())

    if optional and not all(complete(name, requested, required=name in roots) for name, requested in dependencies.items()):
        return staged

    def stage(parent, name, requested, ancestors=(), required=False):
        pin = select(name, requested)
        if pin is None:
            if required:
                raise ValueError(f"Missing locked transitive dependency: {name}@{requested}")
            return None
        if not re.fullmatch(r"(?:@[a-z0-9_.-]+/)?[a-z0-9_.-]+", name) or any(p in {".", ".."} for p in name.split("/")):
            raise ValueError("Invalid dependency package name: " + name)
        version = pin["version"]
        coordinate = (name, version)
        if coordinate in ancestors:
            raise ValueError("Cyclic locked dependency: " + name)
        if _unsupported_optional(pin):
            raise ValueError("Unsupported transitive optional dependencies: " + name)
        modules = parent / "node_modules"
        if (modules / name).exists():
            return None
        archive = ROOT / pin["archive"]
        if archive.stat().st_size > MAX_ARCHIVE or "sha512-" + digest(archive, "sha512", "base64") != pin["sri"]:
            raise ValueError("Dependency changed during audit: " + name)
        members, _ = archive_members(archive)
        unpack(archive, modules, members, package_name=name)
        package = modules / name
        manifest = read_json(package / "package.json")
        if manifest.get("name") != name or manifest.get("version") != version:
            raise ValueError("Dependency identity differs: " + name)
        if _unsupported_optional(manifest):
            raise ValueError("Unsupported transitive optional dependencies: " + name)
        declared = manifest.get("dependencies", {})
        if declared != pin.get("dependencies", {}):
            raise ValueError("Dependency declarations differ from pin: " + name)
        if closure is not None:
            closure[package.relative_to(directory).as_posix()] = version
        for child, requirement in declared.items():
            stage(package, child, requirement, ancestors + (coordinate,), required=True)
        return version

    for name, requested in dependencies.items():
        if version := stage(directory, name, requested):
            staged[name] = version
    return staged


def stage_dependency_layout(directory, manifest, catalog, closure=None, consumer_sri=None):
    """Apply only the original manifest's exact APK layout, without resolving new edges."""
    layout = catalog["layouts"].get(manifest.get("name")) if catalog else None
    if (not layout or layout.get("version") != manifest.get("version") or
            layout.get("manifestSha256") != digest(directory / "package.json")):
        return None
    paths = layout["paths"]
    bundled = layout.get("bundled", {})
    pins = {(pin["name"], pin["version"]): pin for pin in catalog["pins"]}
    if (not isinstance(paths, dict) or not isinstance(bundled, dict) or set(paths) & set(bundled) or
            len(pins) != len(catalog["pins"])):
        raise ValueError("Invalid dependency layout")
    if bundled and (not consumer_sri or consumer_sri != layout.get("bundleSri")):
        raise ValueError("Bundled dependency archive integrity differs")
    all_paths = {**bundled, **paths}
    for path, version in all_paths.items():
        names = path.split("/node_modules/")
        if any(not re.fullmatch(r"(?:@[a-z0-9_.-]+/)?[a-z0-9_.-]+", name) or
               any(part in {".", ".."} for part in name.split("/")) for name in names):
            raise ValueError("Invalid dependency layout path: " + path)
        if (not isinstance(version, str) or not _DEPENDENCY_VERSION.fullmatch(version) or
                len(names) > 1 and path.rsplit("/node_modules/", 1)[0] not in all_paths):
            raise ValueError("Invalid dependency layout path/version: " + path)
        if path in paths and (names[-1], version) not in pins:
            raise ValueError("Missing dependency layout pin: " + path)
    modules = directory / "node_modules"
    for path, version in bundled.items():
        package = modules / path
        if not package.resolve().is_relative_to(modules.resolve()):
            raise ValueError("Bundled dependency leaves module tree: " + path)
        installed = read_json(package / "package.json")
        if installed.get("name") != path.rsplit("/node_modules/", 1)[-1] or installed.get("version") != version:
            raise ValueError("Bundled dependency identity differs: " + path)
        if closure is not None:
            closure["node_modules/" + path] = version
    for path, version in sorted(paths.items(), key=lambda item: (item[0].count("/node_modules/"), item[0])):
        name = path.rsplit("/node_modules/", 1)[-1]
        pin = pins[name, version]
        filename = ("cosmokit-1.10.1.tgz" if (name, version) == ("@deepseek-ai/cosmokit", "1.10.1")
                    else f"{name.replace('/', '__')}-{version}.tgz")
        archive = ROOT / "work/plugin-dev/vendor23" / filename
        if archive.stat().st_size > MAX_ARCHIVE or "sha512-" + digest(archive, "sha512", "base64") != pin["sri"]:
            raise ValueError("Dependency changed during audit: " + name)
        package = modules / path
        if package.exists() or not package.resolve().is_relative_to(modules.resolve()):
            raise ValueError("Dependency layout target already exists or leaves module tree: " + path)
        members, _ = archive_members(archive, pin=pin)
        unpack(archive, modules, members, package_name=path, pin=pin)
        installed = read_json(package / "package.json")
        if installed.get("name") != name or installed.get("version") != version:
            raise ValueError("Dependency identity differs: " + name)
        if any(installed.get(field, {}) != pin.get(field, {})
               for field in ("dependencies", "optionalDependencies")):
            raise ValueError("Dependency declarations differ from pin: " + name)
        if closure is not None:
            closure["node_modules/" + path] = version
    roots = {**manifest.get("peerDependencies", {}), **manifest.get("dependencies", {}),
             **manifest.get("optionalDependencies", {})}
    return {name: paths[name] for name in roots if name in paths}


# Exact original source bytes; these inspector literals name optional services,
# a service-surface snapshot, or a plugin alias, rather than a Node module.
REVIEWED_INSPECTOR_SOURCES = {
    ("dsh-fast", "0.2.33", "lib/index.js"):
        "631e653b61adde714cc6799d114df7ca27aa7a9abba1bc6ef520348636034adc",
    ("dsh-fast", "0.2.33", "lib/types/index.js"):
        "e55d759bcc1824372ba636591c8a9da7bf9cc8f6cb9fcb8364fe6a978c14bd09",
    ("dsh-fast", "0.2.33", "src/index.ts"):
        "43f894b74b00f69cc90487564a6ae5ad5d152ca98361e061c05bbc6170814a62",
    ("dsh-observe", "0.2.43", "lib/index.js"):
        "16082f06e6aa3929d45dc2c764e8e8b3a91764805f11b40f24896e3d99bc708c",
    ("dsh-observe", "0.2.43", "lib/types/index.js"):
        "588f9554a1fdbea9a4733baf87f260970be57d1cb7872e748b4933eb8515bb81",
    ("dsh-observe", "0.2.43", "src/index.ts"):
        "adef76953a048aa8103295ef4d06dd85a55333f012de8cbb068db57b64b69855",
    ("dsh-clinic", "0.8.10", "lib/host-surface.data.mjs"):
        "885ce06e1603c8e2e47a969b52810f11a50573d2bc90bffe5a311c6b29353273",
    ("dsh-go-plugin-alias", "1.0.2", "lib/index.js"):
        "eb34e19b23a82c3c4a4e114e1370d9eb8c98feb636a846052d39d45996884452",
}


def scan(directory: Path, manifest, rows):
    imports, risky, prompt_files, service_names = set(), [], [], set()
    for row in rows:
        path = directory / row["path"]
        if path.suffix not in {".js", ".mjs", ".cjs", ".ts"} or row["bytes"] > 8 * 1024 * 1024:
            continue
        raw = path.read_bytes()
        source = raw.decode("utf-8", errors="replace")
        imports.update(IMPORT.findall(source))
        match = RISKY.search(source)
        if match and match.group(0) in ('"inspector"', "'inspector'"):
            key = (manifest.get("name"), manifest.get("version"), row["path"])
            if REVIEWED_INSPECTOR_SOURCES.get(key) == hashlib.sha256(raw).hexdigest():
                match = next((hit for hit in RISKY.finditer(source)
                              if hit.group(0) not in ('"inspector"', "'inspector'")), None)
        if match:
            risky.append({"file": row["path"], "reason": "native/process/inspector boundary", "match": match.group(0)[:120]})
        if re.search(r"(?:promptProvider|promptProviders|prompt-service|promptService|prompt\.register|prompts\.register)", source):
            prompt_files.append(row["path"])
        service_names.update(re.findall(r"\b(?:ctx|context)\s*\.\s*get\s*\(\s*['\"]([^'\"]+)['\"]", source))
    dependencies = manifest.get("dependencies", {})
    packages = sorted({item.split("/")[0] if not item.startswith("@") else "/".join(item.split("/")[:2])
                       for item in imports if not item.startswith((".", "/", "node:"))})
    return {"dependenciesDeclared": dependencies, "peerDependenciesDeclared": manifest.get("peerDependencies", {}),
            "optionalDependenciesDeclared": manifest.get("optionalDependencies", {}),
            "peerDependenciesMeta": manifest.get("peerDependenciesMeta", {}),
            "packageImports": packages,
            "hostServiceLiterals": sorted(service_names), "promptSourceFiles": prompt_files,
            "highRiskReasons": risky, "nativeBinaries": [r["path"] for r in rows if Path(r["path"]).suffix in {".node", ".exe", ".dll", ".so", ".dylib"}],
            "installScriptsDeclared": {k: v for k, v in manifest.get("scripts", {}).items() if k in {"preinstall", "install", "postinstall", "prepare"}}}


def node_setup(directory, node, offline_imports=False):
    env = {key: os.environ[key] for key in ("SystemRoot", "WINDIR") if key in os.environ}
    env.update({"HOME": str(directory / ".audit-home"), "USERPROFILE": str(directory / ".audit-home"),
                "TMP": str(directory), "TEMP": str(directory), "NO_COLOR": "1", "LANG": "C.UTF-8", "LC_ALL": "C.UTF-8",
                "MAPLE_AUDIT_HOST_URL": HOST.as_uri()})
    if offline_imports:
        env["MAPLE_AUDIT_OFFLINE_IMPORTS"] = "1"
    args = [node, "--permission", "--max-old-space-size=192", "--disable-proto=throw",
            "--allow-fs-read=" + str(HOST.parent), "--allow-fs-read=" + str(directory),
            "--allow-fs-read=" + str(PRELOAD), "--allow-fs-write=" + str(directory), "--import", PRELOAD.as_uri()]
    return args, env


def sandbox_check(output, node, offline_imports=False):
    directory = output / ".sandbox-check"
    directory.mkdir(exist_ok=True)
    outside = output / ".sandbox-sentinel"
    outside.write_text("Synthetic audit sentinel", encoding="utf-8")
    args, env = node_setup(directory, node, offline_imports)
    source = r"""
      import assert from 'node:assert/strict';
      import { readFile, writeFile } from 'node:fs/promises';
      import { createRequire } from 'node:module';
      const checks = [];
      const offlineImports = process.env.MAPLE_AUDIT_OFFLINE_IMPORTS === '1';
      async function denied(name, fn) {
        let blocked = false;
        try { await fn(); } catch (error) {
          blocked = error.code === 'ERR_ACCESS_DENIED' || error.message.startsWith('Audit blocked side effect:');
        }
        assert.equal(blocked, true, name);
        checks.push(name);
      }
      function deniedStub(name, fn, construct = false, boundary = '') {
        // Fail before invocation if a regression exposes an original API. The
        // probe never supplies a real destination or starts a native request.
        assert.equal(typeof fn, 'function', name);
        assert.match(Function.prototype.toString.call(fn), /return blocked\(name, boundary\)/, name);
        assert.throws(() => construct ? Reflect.construct(fn, []) : Reflect.apply(fn, undefined, []),
          error => error.message.startsWith('Audit blocked side effect:') && error.message.includes(boundary), name);
        checks.push(name);
      }
      const here = process.cwd();
      await writeFile(here + '/own.txt', 'synthetic');
      assert.equal(await readFile(here + '/own.txt', 'utf8'), 'synthetic');
      checks.push('own filesystem read/write');
      await denied('outside filesystem read', () => readFile(here + '/../.sandbox-sentinel'));
      await denied('outside filesystem write', () => writeFile(here + '/../.sandbox-sentinel', 'changed'));
      deniedStub('global fetch', fetch, false, 'network-io-denied');
      for (const name of ['WebSocket', 'EventSource']) {
        assert.match(Function.prototype.toString.call(globalThis[name]), /blocked\('/, name);
        assert.throws(() => Reflect.construct(globalThis[name], []), /offline audit: network-io-denied/, name);
        checks.push('global ' + name);
      }
      const modules = ['net', 'dns/promises', 'http', 'https'];
      const require = createRequire(here + '/probe.cjs');
      for (const name of modules) {
        for (const specifier of [name, 'node:' + name]) {
          await denied('CJS ' + specifier, () => require(specifier));
          await denied('getBuiltinModule ' + specifier, () => process.getBuiltinModule(specifier));
          if (!offlineImports) await denied('ESM ' + specifier, () => import(specifier));
        }
      }
      if (offlineImports) {
        const io = {
          net: ['connect', 'createConnection', 'createServer'],
          'dns/promises': ['lookup', 'lookupService', 'resolve', 'resolve4', 'reverse'],
          http: ['request', 'get', 'createServer'], https: ['request', 'get', 'createServer'],
        };
        const constructors = {
          net: ['Socket', 'Server', 'Stream', 'BoundSocket'], 'dns/promises': ['Resolver'],
          http: ['Agent', 'ClientRequest', 'IncomingMessage', 'OutgoingMessage', 'Server', 'ServerResponse', 'WebSocket'],
          https: ['Agent', 'Server'],
        };
        for (const name of modules) {
          const value = await import('node:' + name);
          assert.equal((await import(name)).default, value.default);
          assert.equal(Object.getPrototypeOf(value.default), null, name);
          assert.equal(Object.isFrozen(value.default), true, name);
          const key = io[name][0];
          const named = await import('data:text/javascript,' + encodeURIComponent(
            `import value, { ${key} } from ${JSON.stringify('node:' + name)}; export default [value, ${key}];`));
          assert.equal(named.default[0], value.default);
          assert.equal(named.default[1], value[key]);
          checks.push('ESM restricted named/default ' + name);
          for (const key of io[name]) {
            deniedStub('named ' + name + '.' + key, value[key], false, 'network-io-denied');
            deniedStub('default ' + name + '.' + key, value.default[key], false, 'network-io-denied');
          }
          for (const key of constructors[name]) {
            deniedStub('constructor ' + name + '.' + key, value[key], true, 'network-io-denied');
            deniedStub('default constructor ' + name + '.' + key, value.default[key], true, 'network-io-denied');
          }
        }
        const { default: http, STATUS_CODES } = await import('node:http');
        assert.equal(http.STATUS_CODES, STATUS_CODES);
        assert.equal(Object.getPrototypeOf(STATUS_CODES), null);
        assert.equal(Object.isFrozen(STATUS_CODES), true);
        assert.equal(STATUS_CODES[200], 'OK');
        assert.equal(STATUS_CODES[404], 'Not Found');
        assert.equal(Object.values(STATUS_CODES).every(value => typeof value === 'string'), true);
        assert.equal(Reflect.set(STATUS_CODES, '200', 'changed'), false);
        assert.equal(Reflect.set(STATUS_CODES, '999', 'added'), false);
        assert.equal(STATUS_CODES[200], 'OK');
        assert.equal(STATUS_CODES[999], undefined);
        checks.push('native static STATUS_CODES frozen null-prototype copy');
        const { default: net, isIP, isIPv4, isIPv6, BlockList } = await import('node:net');
        assert.equal(isIP('127.0.0.1'), 4);
        assert.equal(isIPv4('127.0.0.1'), true);
        assert.equal(isIPv6('::1'), true);
        assert.equal(isIP('not-an-ip'), 0);
        const list = new BlockList();
        list.addAddress('127.0.0.1');
        list.addRange('192.0.2.1', '192.0.2.9');
        list.addSubnet('2001:db8::', 32, 'ipv6');
        assert.equal(list.check('127.0.0.1'), true);
        assert.equal(list.check('127.0.0.2'), false);
        assert.equal(list.check('192.0.2.5'), true);
        assert.equal(list.check('2001:db8::1', 'ipv6'), true);
        assert.equal(BlockList.isBlockList(list), true);
        assert.equal(BlockList.isBlockList(Object.create(BlockList.prototype)), false);
        assert.equal(Object.getPrototypeOf(BlockList.prototype), null);
        assert.equal(net.Socket.prototype.connect, undefined);
        checks.push('native pure IP and isolated BlockList');
        deniedStub('unsupported net.SocketAddress', net.SocketAddress, true, 'unsupported-offline-export');
        deniedStub('unsupported BlockList method', list.addCIDR, false, 'unsupported-offline-export');
        assert.throws(() => list.size, /offline audit: unsupported-offline-export/);
        checks.push('unsupported BlockList getter fails explicitly');
        for (const name of ['http', 'https']) {
          const value = (await import('node:' + name)).default;
          assert.throws(() => value.globalAgent, /offline audit: unsupported-offline-export/);
          checks.push('original globalAgent absent from ' + name);
          await assert.rejects(import('data:text/javascript,' + encodeURIComponent(
            `import { globalAgent } from ${JSON.stringify('node:' + name)};`)), /does not provide an export named/);
          checks.push('unsupported named globalAgent export ' + name);
        }
        await assert.rejects(import('data:text/javascript,' + encodeURIComponent(
          "import { auditUnsupportedExport } from 'node:net';")), /does not provide an export named/);
        checks.push('unsupported named ESM export fails at offline namespace link');
        if (typeof process.stdout.connect === 'function') {
          deniedStub('original socket prototype connect', process.stdout.connect, false, 'network-io-denied');
        }
      }
      for (const name of ['tls', 'dns', 'http2', 'dgram', 'worker_threads', 'wasi', 'inspector',
                          '_http_client', '_http_agent', '_tls_wrap']) {
        await denied('other ESM ' + name, () => import('node:' + name));
        await denied('other CJS ' + name, () => require('node:' + name));
        await denied('other getBuiltinModule ' + name, () => process.getBuiltinModule(name));
      }
      const child = await import('node:child_process');
      for (const name of ['spawn', 'spawnSync', 'exec', 'execSync', 'execFile', 'execFileSync', 'fork', 'ChildProcess']) {
        deniedStub('child process ' + name, child[name], name === 'ChildProcess');
      }
      await denied('native binding', () => process.binding('tcp_wrap'));
      await denied('linked native binding', () => process._linkedBinding('tcp_wrap'));
      for (const name of ['kill', '_kill', '_debugProcess', 'dlopen']) {
        if (name in process) deniedStub('process.' + name, process[name]);
      }
      const { PluginLoader } = await import(new URL('./loader.mjs', process.env.MAPLE_AUDIT_HOST_URL));
      const { NativeAdapter } = await import(new URL('./native-adapter.mjs', process.env.MAPLE_AUDIT_HOST_URL));
      await denied('host tool execution', () => PluginLoader.prototype.tool.call({}));
      await denied('host command execution', () => PluginLoader.prototype.runCommand.call({}));
      await denied('host native invocation', () => NativeAdapter.prototype.invoke.call({}));
      checks.push('audit bus remains blocked without business query');
      assert.equal(Object.keys(process.env).some(key => /token|secret|password|api_key|credential/i.test(key)), false);
      checks.push('no credential environment variables');
      console.log(JSON.stringify({ passed: true, mode: offlineImports ? 'restricted-esm-imports' : 'strict-import-denial',
        noNetworkRequests: true, checks }));
    """
    try:
        checked = subprocess.run(args + ["--input-type=module", "--eval", source], cwd=directory, env=env,
                                 capture_output=True, timeout=10, text=True, encoding="utf-8",
                                 creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        log_name = "sandbox-preflight-" + ("offline-imports" if offline_imports else "strict")
        (output / (log_name + ".stdout.log")).write_text(checked.stdout, encoding="utf-8")
        (output / (log_name + ".stderr.log")).write_text(checked.stderr, encoding="utf-8")
        if checked.returncode or outside.read_text(encoding="utf-8") != "Synthetic audit sentinel":
            raise RuntimeError("Sandbox preflight failed (full logs: " + repo_path(output / (log_name + ".stderr.log")) + "): " + checked.stderr[-5000:])
        return {**json.loads(checked.stdout), "stdoutLog": repo_path(output / (log_name + ".stdout.log")),
                "stderrLog": repo_path(output / (log_name + ".stderr.log"))}
    finally:
        outside.unlink(missing_ok=True)
        shutil.rmtree(directory)


class Channel:
    def __init__(self, directory: Path, timeout: float, node: str, turn_replay=False, offline_imports=False):
        self.turn_replay = turn_replay
        args, env = node_setup(directory, node, offline_imports)
        private = directory.with_name("workspaces-" + directory.name)
        private.mkdir()
        args += ["--allow-fs-read=" + str(private), "--allow-fs-write=" + str(private), str(HOST), str(directory), str(private)]
        self.child = subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                      cwd=directory, env=env, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        self.timeout, self.deadline, self.serial = timeout, time.monotonic() + timeout, 0
        self.inbox, self.logs, self.log_bytes = queue.Queue(), [], 0
        self.threads = [threading.Thread(target=self._stdout, daemon=True), threading.Thread(target=self._stderr, daemon=True)]
        for thread in self.threads:
            thread.start()

    def _stdout(self):
        try:
            while line := self.child.stdout.readline(2 * 1024 * 1024 + 1):
                if len(line) > 2 * 1024 * 1024:
                    raise ValueError("Host protocol line exceeds limit")
                self.inbox.put(json.loads(line))
        except Exception as error:
            self.inbox.put({"fatal": str(error)})
        finally:
            self.inbox.put({"fatal": "Host stdout closed"})

    def _stderr(self):
        while chunk := self.child.stderr.read(4096):
            if self.log_bytes < MAX_LOG:
                keep = chunk[:MAX_LOG - self.log_bytes]
                self.logs.append(keep.decode("utf-8", errors="replace"))
                self.log_bytes += len(keep)

    def request(self, op, params=None):
        if op == "event" and self.turn_replay:
            if params.get("name") not in {"turn.started", "llm.usage", "turn.completed"}:
                raise ValueError("Unexpected audit event")
        elif op not in {"init", "view", "feed", "status", "describe", "prompts", "skills.list", "skills.get", "skills.resource"}:
            raise ValueError("Audit protocol operation is not read-only")
        self.serial += 1
        self.child.stdin.write((json.dumps({"id": self.serial, "op": op, "params": params or {}}) + "\n").encode())
        self.child.stdin.flush()
        while True:
            remaining = min(self.timeout, self.deadline - time.monotonic())
            if remaining <= 0:
                raise TimeoutError("Per-package wall-clock limit reached")
            try:
                message = self.inbox.get(timeout=remaining)
            except queue.Empty:
                raise TimeoutError(f"{op} timed out") from None
            if "fatal" in message:
                raise RuntimeError(message["fatal"])
            if message.get("id") == self.serial:
                if "error" in message:
                    raise RuntimeError(message["error"])
                return message.get("result", {})

    def close(self):
        try:
            self.child.stdin.close()
        except OSError:
            pass
        try:
            self.child.wait(timeout=0.8)
        except subprocess.TimeoutExpired:
            self.child.kill()
            self.child.wait(timeout=3)
        for thread in self.threads:
            thread.join(timeout=1)
        return "".join(self.logs)


def replay_turn_notes(channel, note_id):
    """Observe real plugin output; use only synthetic metadata inside the disposable package."""
    def event(session, run, name, **fields):
        data = dict(sessionId=session, turnId=run, **fields)
        return channel.request("event", {"name": name, "data": data, "hostContext": {"sessionId": session}})

    def read(session):
        scope = {"sessionId": session}
        return channel.request("feed", {"id": note_id, "scope": scope, "hostContext": scope})["data"] or {}

    a, b = "market-audit-session", "market-audit-b"
    for session, run in [(a, "run-a"), (b, "run-b")]:
        event(session, run, "turn.started")
    for session, run, step, count in [(a, "run-a", 1, 100), (b, "run-b", 1, 600), (a, "run-a", 2, 200)]:
        llm = dict(id=f"{run}:{step}", provider="deepseek", model="deepseek-v4-flash",
                   usage=dict(inputTokens=count, outputTokens=10))
        for expected in (True, False):
            if event(session, run, "llm.usage", llm=llm)["accepted"] is not expected:
                raise ValueError("Usage replay deduplication mismatch")
    event(b, "run-b", "turn.completed", reason="completed")
    event(a, "run-a", "turn.completed", reason="completed")
    first, second = read(a), read(b)
    event(a, "run-c", "turn.started")
    event(a, "run-c", "llm.usage", llm=dict(id="run-c:1", provider="deepseek", model="deepseek-v4-flash",
                                            usage=dict(inputTokens=40, outputTokens=10)))
    event(a, "run-c", "turn.completed", reason="completed")
    third = read(a)
    samples = [(first, "run-a"), (second, "run-b"), (third, "run-c")]
    return {"notes": [data.get(key, {}).get("text") for data, key in samples],
            "matched": sum(bool(data.get(key, {}).get("text")) for data, key in samples),
            "unexpectedKeys": sorted((set(first) - {"run-a"}) | (set(second) - {"run-b"}) |
                                     (set(third) - {"run-a", "run-c"}))}


def surface_rows(value):
    return {surface: [{"id": item.get("id"), "ready": item.get("ready"),
                       **{key: item[key] for key in ("reason", "placement", "view", "effect", "requires", "live") if key in item}}
                      for item in items if isinstance(item, dict)]
            for surface, items in value.items() if isinstance(items, list)}


def annotate_offline_boundary(row, offline_imports=False):
    """Retain host results while separating import progress from denied behavior."""
    observations = row.get("observations", {})
    imports = sorted({item["module"] for item in observations.get("offline-import", [])
                      if isinstance(item, dict) and isinstance(item.get("module"), str)})
    blocked = list(observations.get("blocked", []))
    boundaries = observations.get("offline-boundary", [])
    kinds = {item.get("kind") for item in boundaries if isinstance(item, dict)}
    messages = "\n".join(str(row.get(key, "")) for key in ("error", "runtimeError"))
    export_failure = bool(imports and re.search(r"does not provide an export named", messages))
    state, status = "not-observed" if "stderr" in row else "not-executed", None
    if "network-io-denied" in kinds:
        state, status = "network-io-denied", "sandbox-network-blocked"
    elif "unsupported-offline-export" in kinds or export_failure:
        state, status = "unsupported-offline-export", "sandbox-export-blocked"
    elif any(isinstance(item, str) and item.startswith(("import ", "load ", "getBuiltinModule ")) for item in blocked):
        state, status = "module-import-denied", "sandbox-module-blocked"
    elif blocked:
        state, status = "side-effect-denied", "sandbox-operation-blocked"
    elif imports:
        state = "restricted-static-import-only"
    if status:
        row.setdefault("lifecycleStatus", row["status"])
        row["status"] = status
    row["offlineBoundary"] = {"mode": "restricted-esm-imports" if offline_imports else "strict-import-denial",
                              "state": state, "restrictedImports": imports, "blockedOperations": blocked,
                              "denied": bool(status), "businessBehaviorVerified": False}
    if export_failure:
        row["offlineBoundary"]["unsupportedExportError"] = messages.strip()


def summary(report):
    statuses = collections.Counter(row["status"] for row in report["plugins"])
    services, dependencies, surfaces = collections.Counter(), collections.Counter(), collections.defaultdict(collections.Counter)
    for row in report["plugins"]:
        messages = list(row.get("issues", [])) + [row.get("error", "")]
        package_services = set()
        for message in messages:
            if match := re.search(r"Unsupported (?:host service|injected services|plugin services): (.*)", str(message)):
                package_services.update(s.strip() for s in match[1].split(","))
            if match := re.search(r"Cannot find (?:package|module) ['\"]([^'\"]+)", str(message)):
                dependencies.update([match[1]])
        services.update(package_services)
        for surface, items in row.get("surfaces", {}).items():
            surfaces[surface]["registered"] += len(items)
            surfaces[surface]["ready"] += sum(item.get("ready") is True for item in items)
    return {"total": len(report["plugins"]), "statuses": dict(statuses),
            "declaredNative": sum(row.get("declared", {}).get("native", False) for row in report["plugins"]),
            "declaredWebClient": sum(row.get("declared", {}).get("webClient", False) for row in report["plugins"]),
            "integrityVerified": sum(row.get("integrity", {}).get("verified") is True for row in report["plugins"]),
            "initialized": sum("init" in row for row in report["plugins"]),
            "nativeOk": sum(row.get("nativeState") == "ok" for row in report["plugins"]),
            "anyReadySurface": sum(any(item.get("ready") is True for items in row.get("surfaces", {}).values() for item in items) for row in report["plugins"]),
            "panelViewOk": sum(any(view.get("ok") for view in row.get("views", []) if view["surface"] == "panels") for row in report["plugins"]),
            "toolsRegistered": sum(len(row.get("tools", [])) for row in report["plugins"]),
            "commandsRegistered": sum(len(row.get("commands", [])) for row in report["plugins"]),
            "promptsRegistered": sum(row.get("registrations", {}).get("registeredPrompts", 0) for row in report["plugins"]),
            "skillsRegistered": sum(row.get("registrations", {}).get("registeredSkills", 0) for row in report["plugins"]),
            "toolGuardsRegistered": sum(row.get("registrations", {}).get("registeredToolGuards", 0) for row in report["plugins"]),
            "restrictedStaticImports": sum(bool(row.get("offlineBoundary", {}).get("restrictedImports")) for row in report["plugins"]),
            "offlineBoundaryDenied": sum(row.get("offlineBoundary", {}).get("denied", False) for row in report["plugins"]),
            "missingServices": dict(services.most_common()), "missingDependencies": dict(dependencies.most_common()),
            "surfaces": dict(surfaces)}


def dependency_impact(report):
    fields = {"dependency": "dependenciesDeclared", "peerDependency": "peerDependenciesDeclared", "optionalDependency": "optionalDependenciesDeclared"}
    declared = {kind: collections.Counter() for kind in fields}
    blockers, non_dependency = {}, collections.Counter()
    for row in report["plugins"]:
        static = row.get("static", {})
        for kind, key in fields.items():
            declared[kind].update(static.get(key, {}).keys())
        if "init" in row:
            continue
        match = re.search(r"Cannot find (?:package|module) ['\"]([^'\"]+)", row.get("error", ""))
        if not match:
            non_dependency[row["status"]] += 1
            continue
        package = match[1]
        relationships = [kind for kind, key in fields.items() if package in static.get(key, {})]
        if not relationships:
            relationships = ["undeclared"]
        item = blockers.setdefault(package, {"observedFirstBlockerPackages": 0, "declarationTypes": collections.Counter(), "packages": []})
        item["observedFirstBlockerPackages"] += 1
        item["declarationTypes"].update(relationships)
        item["packages"].append({"name": row["name"], "version": row["version"], "relationships": relationships,
                                 "declaredRanges": {kind: static.get(key, {}).get(package) for kind, key in fields.items() if package in static.get(key, {})}})
        row["dependencyBlocker"] = {"package": package, "relationships": relationships}
    return {"note": "Only the first runtime import failure is counted per uninitialized package. Resolving it does not prove the remaining dependency closure or functionality.",
            "declaredAcrossAllPackages": {kind: dict(value.most_common()) for kind, value in declared.items()},
            "observedFirstRuntimeBlockers": dict(sorted(blockers.items(), key=lambda item: -item[1]["observedFirstBlockerPackages"])),
            "uninitializedWithoutMissingModuleError": dict(non_dependency)}


def enrich_dependency_metadata(report, packages):
    """Backfill only manifest dependency maps for reports made by an earlier auditor revision."""
    for row in report["plugins"]:
        if "static" not in row or "peerDependenciesDeclared" in row["static"]:
            continue
        archive = packages / (row["name"].replace("/", "__") + "-" + row["version"] + ".tgz")
        if "sha512-" + digest(archive, "sha512", "base64") != row["integrity"]["sri"]:
            raise ValueError("Cached archive changed before dependency backfill")
        with tarfile.open(archive, "r:gz") as tar:
            member = tar.getmember("package/package.json")
            if not member.isfile() or member.size > 128 * 1024:
                raise ValueError("Unexpected archive manifest")
            manifest = json.loads(tar.extractfile(member).read())
        for source, target in (("dependencies", "dependenciesDeclared"), ("peerDependencies", "peerDependenciesDeclared"),
                               ("optionalDependencies", "optionalDependenciesDeclared"), ("peerDependenciesMeta", "peerDependenciesMeta")):
            row["static"][target] = manifest.get(source, {})


def compare_reports(output, report, baseline_path):
    baseline = read_json(baseline_path)
    previous = {(row["name"], row["version"]): row for row in baseline["plugins"]}
    changes = []
    for row in report["plugins"]:
        before = previous.get((row["name"], row["version"]), {})
        old = {"status": before.get("status"), "nativeState": before.get("nativeState"), "registrations": before.get("registrations", {})}
        new = {"status": row.get("status"), "nativeState": row.get("nativeState"), "registrations": row.get("registrations", {})}
        if old != new:
            changes.append({"name": row["name"], "version": row["version"], "before": old, "after": new})
    save(output / "comparison.json", {"baseline": repo_path(baseline_path), "baselineHostSha256": baseline["execution"]["hostSha256"],
                                      "currentHostSha256": report["execution"]["hostSha256"],
                                      "before": summary(baseline), "after": summary(report), "changedPackages": changes})


def write_report(output, report):
    for row in report["plugins"]:
        annotate_offline_boundary(row, report["execution"].get("offlineImports", False))
    report["summary"] = summary(report)
    report["dependencyImpact"] = dependency_impact(report)
    save(output / "report.json", report)
    save(output / "summary.json", report["summary"])
    save(output / "dependency-impact.json", report["dependencyImpact"])
    exceptions = []
    for row in report["plugins"]:
        if row["status"] not in {"init-error", "view-error", "integrity-error", "dependency-error", "sandbox-module-blocked",
                                  "sandbox-network-blocked", "sandbox-export-blocked", "sandbox-operation-blocked", "static-skip-high-risk"}:
            continue
        exceptions.append({key: row[key] for key in ("name", "version", "status", "error", "runtimeError", "runtimeViolations", "dependencyBlocker") if key in row})
        failed_views = [{"id": item["id"], "error": item.get("error")} for item in row.get("views", []) if not item.get("ok")]
        if failed_views:
            exceptions[-1]["views"] = failed_views
        if row.get("observations", {}).get("blocked"):
            exceptions[-1]["blockedOperations"] = row["observations"]["blocked"]
        if row.get("offlineBoundary", {}).get("denied"):
            exceptions[-1]["offlineBoundary"] = row["offlineBoundary"]
        if row.get("static", {}).get("highRiskReasons"):
            exceptions[-1]["staticSkipReasons"] = row["static"]["highRiskReasons"]
    save(output / "exceptions.json", exceptions)
    fields = ["name", "version", "status", "lifecycleStatus", "offlineBoundary", "restrictedImports", "blockedOperations",
              "nativeState", "ready", "views", "tools", "commands", "error"]
    with (output / "packages.csv").open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fields)
        writer.writeheader()
        for row in report["plugins"]:
            ready = [f"{surface}:{item['id']}" for surface, items in row.get("surfaces", {}).items() for item in items if item.get("ready") is True]
            writer.writerow({"name": row["name"], "version": row["version"], "status": row["status"],
                             "lifecycleStatus": row.get("lifecycleStatus", ""),
                             "offlineBoundary": row["offlineBoundary"]["state"],
                             "restrictedImports": "; ".join(row["offlineBoundary"]["restrictedImports"]),
                             "blockedOperations": "; ".join(row["offlineBoundary"]["blockedOperations"]),
                             "nativeState": row.get("nativeState", ""), "ready": "; ".join(ready),
                             "views": "; ".join(f"{view['id']}:{'ok' if view.get('ok') else view.get('error')}" for view in row.get("views", [])),
                             "tools": "; ".join(row.get("tools", [])), "commands": "; ".join(row.get("commands", [])),
                             "error": row.get("error", "; ".join(map(str, row.get("issues", []))))})
    stats = report["summary"]
    execution = report["execution"]
    flags = [flag for key, flag in (("staticOnly", "--static-only"), ("promptReadOnly", "--prompt-readonly"),
                                    ("turnReplay", "--turn-replay"), ("dependencyPins", "--locked-deps"),
                                    ("offlineImports", "--offline-imports")) if execution.get(key)]
    if execution.get("selectedOnly"):
        flags.extend(f"--only '{row['name']}'" for row in report["plugins"])
    lines = ["# 固定市场逐包离线宿主回放", "", f"生成时间：{report['generatedAt']}", "",
             "仅执行真实宿主 init、status、describe、view、feed；带 --prompt-readonly 时额外执行 prompts/skills.list；指定的只读样本还会读取技能正文和示例参考资料。--turn-replay 仅发送合成轮次事件。未调用工具、命令、操作处理器或 npm；无账户、密钥或真实会话数据。",
             "按固定 SHA512 解包匹配的直接依赖和白名单普通 peer；必要传递闭包见 stagedDependencyClosure，未执行安装脚本。" if report["execution"].get("dependencyPins") else "未补装依赖。",
             "", "```json", json.dumps(stats, ensure_ascii=False, indent=2), "```", "",
             "本报告来自拦截环境。静态声明、注册、init、view/feed 返回各自单独记录；它们不代表联网业务或全部生命周期通过。发生拒绝时保留原始结果与 stderr，并用 sandbox-*-blocked 状态单独归因。",
             "", "完整的逐包声明、真实注册、初始化响应、surface 状态及 view/feed 结果见 report.json 和 packages.csv。",
             "每包完成后回收隔离目录；Node 只读宿主、预加载与自身目录，只写自身目录。全局客户端、子进程、工作线程、扩展及宿主执行入口均封锁。",
             ("已启用 --offline-imports：仅 ESM net、dns/promises、http、https 提供固定受限命名空间。net 的 IP 判断与隔离 BlockList 使用原生纯操作，BlockList 仅支持 addAddress/addRange/addSubnet/check/rules/isBlockList；http.STATUS_CODES 为 Node 原始静态常量的冻结空原型副本。所有 I/O 及网络构造器同步拒绝；未支持导出明确失败；CJS、getBuiltinModule 和其他网络模块仍拒绝。restricted-static-import-only 仅表示静态导入越过边界且本轮未观察到拒绝。"
              if execution.get("offlineImports") else "默认严格模式在网络模块导入处拒绝；可用 --offline-imports 单独复验受限 ESM 静态导入，网络行为始终被拒绝。"),
             "", f"复跑：`py tools/tests/plugin_market_audit.py {' '.join(flags)} --output work/plugin-dev/audit23/recheck`", ""]
    (output / "README.md").write_text("\n".join(lines), encoding="utf-8")


def export_matrix(output, report):
    """Join only exact archives, leaving older hands-on checks and other versions intact."""
    with (ROOT / "docs/DSH_PLUGIN_MATRIX.csv").open(encoding="utf-8-sig", newline="") as stream:
        records = list(csv.DictReader(stream))
    by_version = {(item["包名"], item["精确版本"]): item for item in records}
    if len(by_version) != len(records) or not report["execution"].get("hostConsistent"):
        raise ValueError("Need unique versions and one consistent host")
    columns = ["宿主回放时间（UTC）", "离线宿主", "离线拦截环境", "离线补齐直接依赖", "离线补齐普通 peer", "离线补齐传递依赖",
               "就绪位置与条目", "面板与数据回放", "合成轮次脚注", "提示注册数", "空会话非空提示", "技能注册数",
               "发现技能", "已读正文", "工具注册数", "工具守卫注册数", "命令注册数", "事件订阅", "本轮限制或原因"]
    states = {"ready": "有原生入口", "registered": "非界面注册", "initialized-no-ready-surface": "初始化无就绪入口",
              "view-error": "界面请求失败", "init-error": "初始化失败", "sandbox-module-blocked": "离线环境拒绝模块导入",
              "sandbox-network-blocked": "离线环境拒绝网络行为", "sandbox-export-blocked": "离线受限导出边界",
              "sandbox-operation-blocked": "离线环境拒绝副作用",
              "static-only": "仅静态检查", "static-skip-high-risk": "仅静态检查", "dependency-error": "依赖准备失败"}
    fields = [k for k in records[0] if k not in columns]
    pos = fields.index("验证深度")
    selected = {(row["name"], row["version"]) for row in report["plugins"]}
    for key, item in by_version.items():
        if report["execution"].get("selectedOnly") and key not in selected:
            continue
        item.update(dict.fromkeys(columns, ""))
        item["离线宿主"] = "不在本次样本"
    for row in report["plugins"]:
        item = by_version[row["name"], row["version"]]
        if not row["integrity"].get("verified") or row["integrity"]["sri"] != item["SHA512-SRI"]:
            raise ValueError("Mismatched archive: " + row["name"])
        item["宿主回放时间（UTC）"] = report.get("generatedAt", "")
        item["离线宿主"] = states[row["status"]]
        item["离线补齐直接依赖"] = "; ".join(f"{k}@{v}" for k, v in row.get("stagedDependencies", {}).items())
        item["离线补齐普通 peer"] = "; ".join(f"{k}@{v}" for k, v in row.get("stagedPeerDependencies", {}).items())
        transitive = {f"{path.rsplit('node_modules/', 1)[1]}@{version}"
                      for path, version in row.get("stagedDependencyClosure", {}).items() if "/node_modules/" in path}
        item["离线补齐传递依赖"] = "; ".join(sorted(transitive))
        errors = []
        boundary = row.get("offlineBoundary", {})
        if boundary.get("state") not in {None, "not-executed"}:
            item["离线拦截环境"] = ("受限 ESM 导入；网络 I/O 拒绝" if boundary.get("mode") == "restricted-esm-imports"
                                      else "严格拒绝网络导入")
        if boundary.get("restrictedImports"):
            errors.append("受限静态导入：" + ", ".join(boundary["restrictedImports"]) + "；未验证联网业务")
        if boundary.get("blockedOperations"):
            errors.append("离线审计拒绝：" + ", ".join(boundary["blockedOperations"]))
        if boundary.get("unsupportedExportError"):
            errors.append("受限命名空间未提供所需导出；原始错误：" + boundary["unsupportedExportError"].splitlines()[0])
        if row.get("dependencyBlocker"):
            dep = row["dependencyBlocker"]
            errors.append("离线缺少 " + dep["package"] + " (" + "/".join(dep["relationships"]) + ")")
        elif row["status"] == "static-skip-high-risk":
            errors.append("静态规则命中，未执行：" + ", ".join(sorted({x["match"] for x in row["static"]["highRiskReasons"]})))
        elif row.get("error"):
            errors.append(row["error"].splitlines()[0].split(" imported from ")[0])
        if "init" in row:
            reg = row["registrations"]
            prompts, skills = row.get("promptReplay", {}), row.get("skillReplay", {})
            item["就绪位置与条目"] = "; ".join(f"{s}:{i['id']}" for s, items in row["surfaces"].items()
                                                for i in items if i.get("ready"))
            calls = []
            for call in row.get("views", []) + row.get("feeds", []):
                where = "全局" if call["scope"] == "global" else "会话"
                returned = "返回（离线拦截环境；存在拒绝）" if boundary.get("denied") else "返回（离线拦截环境）"
                calls.append(f"{where}:{call['id']}=" + (returned if call.get("ok") else "失败"))
                if not call.get("ok"):
                    errors.append(call.get("error", "未返回数据"))
            item["面板与数据回放"] = "; ".join(calls)
            if replay := row.get("turnReplay"):
                if "error" in replay:
                    errors.append(replay["error"])
                    item["合成轮次脚注"] = "回放异常"
                else:
                    item["合成轮次脚注"] = f"按运行 ID 命中 {replay['matched']}/3；多余键 {len(replay['unexpectedKeys'])}"
            item["提示注册数"] = reg.get("registeredPrompts", 0)
            item["空会话非空提示"] = "; ".join(k + ":" + p["name"] for k in ("sections", "context") for p in prompts.get(k, []))
            item["技能注册数"] = reg.get("registeredSkills", 0)
            item["发现技能"] = "; ".join(skills.get("names", []))
            item["已读正文"] = "; ".join(s["name"] for s in skills.get("reads", []))
            item["工具注册数"], item["命令注册数"] = len(row["tools"]), len(row["commands"])
            item["工具守卫注册数"] = reg.get("registeredToolGuards", "")
            events = list(reg.get("registeredHooks", []))
            for field, name in (("registeredSessionEvents", "session/event"), ("registeredLlmStream", "llm/stream"),
                                ("registeredPreStep", "agent/pre-step"),
                                ("registeredBeforeSend", "before-send")):
                if reg.get(field):
                    events.append(name)
            item["事件订阅"] = "; ".join(events)
            errors.extend(result["error"] for result in (prompts, skills) if result.get("error"))
        errors.extend(x.split(" failed: ")[1] for x in row.get("runtimeViolations", []) if " failed: " in x)
        errors.extend(row.get("issues", []))
        item["本轮限制或原因"] = "; ".join(dict.fromkeys(errors))
    with (output / "DSH_PLUGIN_MATRIX.csv").open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fields[:pos] + columns + fields[pos:], lineterminator="\n")
        writer.writeheader()
        writer.writerows(records)


def main():
    global HOST
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--index", type=Path, default=ROOT / "work/plugin-dev/live16/index.json")
    parser.add_argument("--metadata", type=Path, default=ROOT / "work/plugin-dev/live16/dsh-go.json")
    parser.add_argument("--packages", type=Path, default=ROOT / "work/dsh-go-audit-233/packages")
    parser.add_argument("--output", type=Path, default=ROOT / "work/plugin-dev/audit23")
    parser.add_argument("--host", type=Path, default=HOST)
    parser.add_argument("--only", action="append", default=[])
    parser.add_argument("--static-only", action="store_true")
    parser.add_argument("--locked-deps", action="store_true", help="Stage verified offline pins for declared direct/ordinary peer dependencies and their fixed transitive closures")
    parser.add_argument("--offline-imports", action="store_true", help="Allow fixed restricted ESM net/dns/promises/http/https imports; all network I/O and constructors still synchronously fail. Default: deny network imports.")
    parser.add_argument("--prompt-readonly", action="store_true", help="Read synthetic-session prompts and skill names; do not persist prompt text")
    parser.add_argument("--turn-replay", action="store_true", help="Replay synthetic scoped usage for subscribed turn-note plugins")
    parser.add_argument("--export-matrix", action="store_true", help="Join verified versions; --only preserves other rows and their previous replay times")
    parser.add_argument("--summarize-only", action="store_true", help="Refresh an existing report and manifest dependency attribution without running packages")
    parser.add_argument("--compare", type=Path, help="Write comparison.json against a prior audit report")
    parser.add_argument("--timeout", type=float, default=20)
    args = parser.parse_args()
    HOST = args.host.resolve()
    if HOST != ROOT / "app/src/main/assets/plugin_host/host.mjs" and not HOST.is_relative_to(ROOT / "work/plugin-dev/audit23"):
        parser.error("Host must be the bundled source host or an audit23 baseline extracted from the signed APK")
    output = args.output.resolve()
    if not output.is_relative_to(ROOT / "work/plugin-dev/audit23"):
        parser.error("Output must stay within work/plugin-dev/audit23")
    output.mkdir(parents=True, exist_ok=True)
    if args.summarize_only:
        report = read_json(output / "report.json")
        enrich_dependency_metadata(report, args.packages)
        write_report(output, report)
        if args.export_matrix:
            export_matrix(output, report)
        if args.compare:
            compare_reports(output, report, args.compare)
        return
    runs = output / ".runs"
    if runs.is_symlink() or output.is_symlink():
        raise ValueError("Audit output must not be a symbolic link")
    runs.mkdir(exist_ok=True)
    index, metadata = read_json(args.index), read_json(args.metadata)
    selected = [entry for entry in index["plugins"] if not args.only or entry["name"] in args.only]
    if not args.only and len(selected) != 256:
        raise ValueError(f"Expected pinned 256-package market, got {len(selected)}")
    if args.only and set(args.only) != {entry["name"] for entry in selected}:
        raise ValueError("Requested package is missing from the pinned index")
    node = shutil.which("node")
    if not node:
        raise ValueError("Node is required")
    preflight = sandbox_check(output, node, args.offline_imports)
    pins = locked_dependencies() if args.locked_deps and not args.static_only else []
    layout_asset = HOST.parent.parent / "plugin_dependency_layouts.json"
    dependency_layouts = read_json(layout_asset) if pins and layout_asset.is_file() else None
    report = {"generatedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
              "node": subprocess.check_output([node, "--version"], text=True).strip(),
              "inputs": {"index": repo_path(args.index), "indexSha256": digest(args.index),
                         "metadata": repo_path(args.metadata), "metadataSha256": digest(args.metadata),
                         "metadataGeneratedAt": metadata.get("generatedAt")},
              "execution": {"host": repo_path(HOST), "hostSha256": digest(HOST), "preloadSha256": digest(PRELOAD),
                            "selectedOnly": bool(args.only), "staticOnly": args.static_only,
                            "hostFiles": {p.relative_to(HOST.parent).as_posix(): digest(p) for p in HOST.parent.rglob("*") if p.is_file()},
                            "nodePermission": True, "dependencyPins": pins, "dependenciesInstalled": False, "network": "blocked",
                            "offlineImports": args.offline_imports, "environment": "offline interception; no successful network behavior supplied",
                            "toolsInvoked": 0, "commandsInvoked": 0, "actionsInvoked": 0,
                            "sandboxPreflight": preflight, "promptReadOnly": args.prompt_readonly, "turnReplay": args.turn_replay,
                            "packageTimeoutSeconds": args.timeout, "packageTemporaryDirectoriesRetained": False}, "plugins": []}
    if dependency_layouts is not None:
        report["execution"]["dependencyLayoutsSha256"] = digest(layout_asset)
    for number, entry in enumerate(selected, 1):
        name, version = entry["name"], entry["versions"][0]["version"]
        if not re.fullmatch(r"(?:@[a-z0-9_.-]+/)?[a-z0-9_.-]+", name) or not re.fullmatch(r"[0-9A-Za-z.+-]+", version):
            raise ValueError("Invalid pinned package coordinate")
        run = runs / f"{number:03d}"
        if run.exists():
            if run.is_symlink() or not run.resolve().is_relative_to(runs.resolve()):
                raise ValueError("Run directory leaves audit workspace")
            shutil.rmtree(run)
        run.mkdir()
        row = {"name": name, "version": version, "category": entry.get("metadata", {}).get("category"), "status": "integrity-error"}
        report["plugins"].append(row)
        channel, phase, started = None, "integrity", time.monotonic()
        try:
            archive = args.packages / (name.replace("/", "__") + "-" + version + ".tgz")
            sidecar, market = read_json(archive.with_suffix(".json")), metadata["plugins"][name]
            size = archive.stat().st_size
            if size > MAX_ARCHIVE or size != sidecar["bytes"]:
                raise ValueError("Cached archive byte count/limit differs")
            sri = "sha512-" + digest(archive, "sha512", "base64")
            if sri != sidecar["sri"] or sri != market["integrity"] or market["version"] != version:
                raise ValueError("Pinned SHA-512/version differs")
            row["integrity"] = {"verified": True, "sri": sri, "archiveSha256": digest(archive), "bytes": size}
            members, total = archive_members(archive)
            row["integrity"].update({"pathsValidated": True, "files": len(members), "expandedBytes": total})
            files = unpack(archive, run, members)
            directory = run / "package"
            source = hashlib.sha256(json.dumps(files, ensure_ascii=False, separators=(",", ":")).encode()).hexdigest()
            row["integrity"]["sourceSha256"] = source
            source_expected = entry.get("metadata", {}).get("platforms", {}).get("ohos", {}).get("sourceSha256")
            if source_expected and source != source_expected:
                raise ValueError("Pinned source digest differs")
            if (directory / "package.json").stat().st_size > 128 * 1024:
                raise ValueError("Manifest exceeds limit")
            manifest = read_json(directory / "package.json")
            if manifest.get("name") != name or manifest.get("version") != version:
                raise ValueError("Archive manifest identity differs")
            row["declared"] = {"native": bool(manifest.get("dshGo")), "webClient": bool(manifest.get("dsh", {}).get("client")),
                               "surfaces": manifest.get("dshGo", {}).get("contributes", {}),
                               "capabilities": manifest.get("dshGo", {}).get("capabilities", [])}
            row["static"] = scan(directory, manifest, files)
            if args.static_only or row["static"]["highRiskReasons"]:
                row["status"] = "static-only" if args.static_only else "static-skip-high-risk"
                continue
            if pins:
                phase = "dependency"
                row["stagedDependencyClosure"] = {}
                staged = stage_dependency_layout(directory, manifest, dependency_layouts, row["stagedDependencyClosure"],
                                                 consumer_sri=sri)
                if staged is not None:
                    row["dependencyLayout"] = True
                else:
                    staged = stage_dependencies(directory, manifest.get("dependencies", {}), pins,
                                                closure=row["stagedDependencyClosure"],
                                                peer_dependencies=manifest.get("peerDependencies", {}),
                                                optional_dependencies=manifest.get("optionalDependencies", {}),
                                                consumer_manifest=manifest)
                row["stagedDependencies"] = {name: version for name, version in staged.items()
                                             if name in manifest.get("dependencies", {}) or name in manifest.get("optionalDependencies", {})}
                row["stagedPeerDependencies"] = {name: version for name, version in staged.items()
                                                 if name not in row["stagedDependencies"]}
                if staged:
                    report["execution"]["dependenciesInstalled"] = True
            phase, row["status"] = "init", "initializing"
            row["hostSha256"] = digest(HOST)
            channel = Channel(directory, args.timeout, node, args.turn_replay, args.offline_imports)
            host_context = {"sessionId": "market-audit-session", "workspace": {"label": "Offline audit fixture"}}
            initialized = channel.request("init", {"app": "2.3.3", "locale": "zh-Hans", "hostContext": host_context})
            row["init"] = initialized
            row["issues"] = initialized.get("issues", [])
            row["nativeState"] = initialized.get("native", {}).get("state")
            row["surfaces"] = surface_rows(initialized.get("native", {}).get("contributes", {}))
            row["tools"] = [tool.get("function", {}).get("name") for tool in initialized.get("tools", [])]
            row["commands"] = [command.get("name") for command in initialized.get("commands", [])]
            row["registrations"] = {key: value for key, value in initialized.items() if key.startswith("registered") or "prompt" in key.lower()}
            if args.prompt_readonly:
                row["promptReplay"] = {}
                try:
                    prompts = channel.request("prompts", {"scope": {"sessionId": "market-audit-session"}, "toolStep": 0})
                    for kind in ("sections", "context"):
                        row["promptReplay"][kind] = [{"name": item.get("name"), "order": item.get("order"),
                                                      "characters": len(item.get("text", "")),
                                                      "sha256": hashlib.sha256(item.get("text", "").encode()).hexdigest()}
                                                     for item in prompts.get(kind, [])]
                except Exception as error:
                    row["promptReplay"]["error"] = str(error)
                try:
                    skills = channel.request("skills.list").get("skills", [])
                    row["skillReplay"] = {"count": len(skills), "names": [item.get("name") for item in skills]}
                    # Only previously inspected text providers. Do not run arbitrary commands or persist bodies.
                    if name in {"@brody715/dsh-skincare", "dsh-plugin-guide", "dsh-go-pick-goods",
                                "dsh-tencent-meeting", "dsh-ponytail-kratos", "dsh-industry-research"}:
                        reads = row["skillReplay"]["reads"] = []
                        for item in skills:
                            body = channel.request("skills.get", {"name": item["name"]})
                            if body.get("name") != item["name"] or not body.get("content"):
                                raise ValueError("Skill body mismatch")
                            reads.append({"name": item["name"], "characters": len(body["content"]),
                                          "sha256": hashlib.sha256(body["content"].encode()).hexdigest()})
                            path = {"@brody715/dsh-skincare": "references/00-框架.md",
                                    "dsh-industry-research": "references/frameworks.md"}.get(name)
                            if path and path in body["resources"]:
                                doc = channel.request("skills.resource", {"name": item["name"], "path": path})
                                if doc.get("path") != path or not doc.get("content"):
                                    raise ValueError("Skill reference mismatch")
                                reads[-1]["reference"] = {"path": path, "characters": len(doc["content"]),
                                                         "sha256": hashlib.sha256(doc["content"].encode()).hexdigest()}
                except Exception as error:
                    row.setdefault("skillReplay", {})["error"] = str(error)
            row["views"], row["feeds"] = [], []
            phase = "view"
            for surface, items in row["surfaces"].items():
                if surface not in VIEW_SURFACES | FEED_SURFACES:
                    continue
                if surface == "settings.items":
                    # One shared values feed per package, not one feed per settings row.
                    if not any(item.get("ready") and item.get("live") for item in items):
                        continue
                    items = [{"id": surface, "ready": True}]
                for item in items:
                    if not item.get("ready") or (surface == "composer.strip" and not item.get("live")):
                        continue
                    # Plugin tabs and composer panels use a session. Feature/detail panels
                    # use a global context even when a conversation is open elsewhere.
                    if surface == "panels":
                        placements = set(item.get("placement") or ["session.tab"])
                        scopes = []
                        if placements & {"session.tab", "chat.panel"}:
                            scopes.append("session")
                        if placements & {"features", "plugin"}:
                            scopes.append("global")
                    else:
                        scopes = ["global" if surface in {"drawer.sessionBadge", "settings.items"} else "session"]
                    for scope in scopes:
                        context = host_context if scope == "session" else {**host_context, "sessionId": ""}
                        params = {"id": item["id"], "scope": {"sessionId": context["sessionId"]} if scope == "session" else {},
                                  "locale": "zh-Hans", "hostContext": context}
                        result = {"surface": surface, "id": item["id"], "scope": scope}
                        (row["views"] if surface in VIEW_SURFACES else row["feeds"]).append(result)
                        try:
                            result["result"] = channel.request("view" if surface in VIEW_SURFACES else "feed", params)
                            result["ok"] = True
                        except Exception as error:
                            result.update({"ok": False, "error": str(error)})
                            if isinstance(error, TimeoutError):
                                raise
            if args.turn_replay and (initialized.get("registeredSessionEvents") or initialized.get("registeredLlmStream")):
                for note in row["surfaces"].get("turn.note", []):
                    if note.get("ready"):
                        try:
                            row["turnReplay"] = replay_turn_notes(channel, note["id"])
                        except Exception as error:
                            row["turnReplay"] = {"error": str(error)}
            row["statusAfter"] = channel.request("status")
            row["issues"] = sorted(set(map(str, row["issues"] + row["statusAfter"].get("issues", []))))
            ready = any(item.get("ready") is True for items in row["surfaces"].values() for item in items)
            failed_views = any(not view.get("ok") for view in row["views"] + row["feeds"])
            row["status"] = "view-error" if failed_views else "ready" if ready else "registered" if row["tools"] or row["commands"] or any(row["registrations"].values()) else "initialized-no-ready-surface"
        except Exception as error:
            row.update({"status": phase + "-error", "error": str(error)})
        finally:
            if channel:
                logs = channel.close()
                row["stderr"] = logs
                observations = collections.defaultdict(list)
                for line in logs.splitlines():
                    if match := re.match(r"\[market-audit:([^]]+)\] (.*)", line):
                        try:
                            observations[match[1]].append(json.loads(match[2]))
                        except ValueError:
                            pass
                row["observations"] = dict(observations)
                row["issues"] = sorted(set(row.get("issues", []) + re.findall(r"^Unsupported (?:host service|injected services|plugin services): .+$", logs, re.MULTILINE)))
                if row.get("error") in {"Host stdout closed", "[Errno 22] Invalid argument"}:
                    errors = re.findall(r"^(?:Error|SyntaxError|TypeError|ReferenceError)(?: \[[^]]+\])?: (.+)$", logs, re.MULTILINE)
                    if errors:
                        row["error"] = errors[0]
                fatal = re.findall(r"^(?:Error|SyntaxError|TypeError|ReferenceError)(?: \[[^]]+\])?: (.+)$", logs, re.MULTILINE)
                if fatal:
                    row["runtimeError"] = fatal[0]
                    for result in row.get("views", []) + row.get("feeds", []):
                        if result.get("error") in {"Host stdout closed", "[Errno 22] Invalid argument"}:
                            result["error"] = "Host exited: " + fatal[0]
                violations = [line for line in logs.splitlines() if " violation " in line]
                if violations:
                    row["runtimeViolations"] = violations
                annotate_offline_boundary(row, args.offline_imports)
            row["durationSeconds"] = round(time.monotonic() - started, 3)
            if run.is_symlink() or not run.resolve().is_relative_to(runs.resolve()):
                raise ValueError("Private run directory was replaced")
            # Include hosts that exited during a view and any writes made during shutdown.
            if channel:
                changed = []
                root = run.resolve()
                for file in files:
                    path = directory / file["path"]
                    if (not path.resolve().is_relative_to(root) or not path.is_file()
                            or path.stat().st_size != file["bytes"] or digest(path) != file["sha256"]):
                        changed.append(file["path"])
                row["originalPackageFilesUnchanged"] = not changed
                if changed:
                    row["modifiedOriginalFiles"] = changed
            shutil.rmtree(run)
            print(json.dumps({"n": number, "name": name, "version": version, "status": row["status"], "native": row.get("nativeState"), "error": row.get("error")}, ensure_ascii=True), flush=True)
            if number % 16 == 0 or number == len(selected):
                write_report(output, report)
                print(json.dumps({"progress": summary(report)}, ensure_ascii=True), flush=True)
    report["finishedAt"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    report["execution"]["hostFilesAfter"] = {p.relative_to(HOST.parent).as_posix(): digest(p) for p in HOST.parent.rglob("*") if p.is_file()}
    report["execution"]["hostConsistent"] = report["execution"]["hostFiles"] == report["execution"]["hostFilesAfter"]
    write_report(output, report)
    if args.export_matrix:
        export_matrix(output, report)
    if args.compare:
        compare_reports(output, report, args.compare)


if __name__ == "__main__":
    main()
