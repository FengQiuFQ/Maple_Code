#!/usr/bin/env python3
"""Build deterministic builtin Skill archives and their lazy-loading index."""
import argparse
import ast
import hashlib
import io
import json
from pathlib import Path
import re
import zipfile


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "tools/builtin_skills"
ASSETS = ROOT / "app/src/main/assets"
LEGACY_IDS = ("skill-creator", "apk-reverse", "skill-installer")
LEGACY_GROUPS = {"skill-creator": "workflow", "apk-reverse": "mobile", "skill-installer": "workflow"}
GROUP_IDS = {"workflow", "documents", "research", "mobile", "software", "web", "graphics", "ungrouped"}
COMPATIBILITY = "Android；Maple_Code 文件工具、Linux 终端与已启用的 MCP"
METADATA = {"bundle-version": "1", "runtime": "android-linux"}


def frontmatter(raw):
    if not raw.startswith("---\n"):
        raise ValueError("SKILL.md must start with YAML frontmatter")
    block, marker, _ = raw[4:].partition("\n---")
    if not marker:
        raise ValueError("Unterminated SKILL.md frontmatter")
    fields = {}
    for line in block.splitlines():
        if line.startswith(" "):
            continue
        key, sep, value = line.partition(":")
        if sep:
            fields[key] = value.strip().strip('"')
    return fields


def render_skill(skill):
    lines = [
        "---",
        f"name: {skill['id']}",
        f"description: {skill['description']}",
        f"compatibility: {COMPATIBILITY}",
        "metadata:",
        *(f"  {key}: {value}" for key, value in METADATA.items()),
        "---",
        "",
        f"# {skill['title']}",
        "",
        "使用本次执行上下文给出的工作区路径。文件读写复用现有文件工具；Linux 命令通过 `terminal` 在所选环境执行，耗时操作使用 `terminal_job`。先核对命令版本或已启用 MCP 目录，再使用对应能力。",
        "",
    ]
    if skill.get("dependencies"):
        lines.extend([f"依赖：{skill['dependencies']}。", ""])
    if skill.get("note"):
        lines.extend([skill["note"], ""])
    lines.extend(["## 执行", ""])
    lines.extend(f"{index}. {step}" for index, step in enumerate(skill["steps"], 1))
    lines.append("")
    if skill.get("commands"):
        lines.extend(["命令中的输入名替换为当前任务文件，输出写入任务目录：", "", "```sh"])
        lines.extend(skill["commands"])
        lines.extend(["```", ""])
    if skill.get("reference"):
        path = skill["reference"]
        lines.extend([f"需要资源导出方式、参数及结果解释时，按需读取 [{path}]({path})。", ""])
    lines.extend(["## 交付", "", skill["deliverable"], ""])
    return "\n".join(lines).encode("utf-8")


def resource_files(skill_id):
    folder = SOURCE / skill_id
    if not folder.exists():
        return {}
    output = {}
    for path in sorted(folder.rglob("*")):
        if path.is_symlink():
            raise ValueError(f"Symlink is not a packaged resource: {path}")
        if path.is_dir():
            continue
        relative = path.relative_to(folder).as_posix()
        if path.suffix in {".pyc", ".jks", ".keystore", ".ps1"} or "__pycache__" in path.parts:
            raise ValueError(f"Unexpected packaged resource: {path}")
        data = path.read_bytes()
        if path.suffix == ".py":
            ast.parse(data.decode("utf-8"), filename=relative)
        output[relative] = data
    return output


def archive_bytes(files):
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_STORED) as archive:
        for name, data in sorted(files.items()):
            entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, data)
    return output.getvalue()


def flags(paths):
    return {
        "hasScripts": any(path.startswith("scripts/") for path in paths),
        "hasReferences": any(path.startswith("references/") for path in paths),
        "hasAssets": any(path.startswith("assets/") for path in paths),
        "hasEvals": any(path.startswith("evals/") for path in paths),
    }


def expected_outputs():
    catalog = json.loads((SOURCE / "catalog.json").read_text(encoding="utf-8"))
    skills = catalog["skills"]
    ids = [skill["id"] for skill in skills]
    if len(set(ids + list(LEGACY_IDS))) != len(ids) + len(LEGACY_IDS):
        raise ValueError("Builtin Skill ids must be unique across directories and archives")
    provenance = json.loads((SOURCE / "har-provenance.json").read_text(encoding="utf-8"))
    for record in provenance["files"]:
        path = SOURCE / "reverse-engineering-api" / record["path"]
        if hashlib.sha256(path.read_bytes()).hexdigest() != record["sha256"]:
            raise ValueError(f"Vendored HAR file differs from its recorded source: {path}")
    manifest = []
    outputs = {}
    for skill_id in LEGACY_IDS:
        folder = ASSETS / "builtin_skills" / skill_id
        raw = (folder / "SKILL.md").read_text(encoding="utf-8-sig").replace("\r\n", "\n")
        meta = frontmatter(raw)
        if meta["name"] != skill_id:
            raise ValueError(f"Legacy Skill id changed: {skill_id}")
        paths = [path.relative_to(folder).as_posix() for path in folder.rglob("*") if path.is_file()]
        manifest.append({
            "id": skill_id, "name": meta["name"], "description": meta["description"],
            "groupId": LEGACY_GROUPS[skill_id],
            "assetPath": f"builtin_skills/{skill_id}", **flags(paths),
        })
    for skill in skills:
        skill_id = skill["id"]
        if not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", skill_id):
            raise ValueError(f"Invalid Skill id: {skill_id}")
        group_id = skill.get("groupId")
        if not isinstance(group_id, str) or group_id not in GROUP_IDS:
            raise ValueError(f"Invalid Skill group id for {skill_id}: {group_id!r}")
        if not 1 <= len(skill["description"]) <= 160 or len(skill["steps"]) < 3:
            raise ValueError(f"Missing concise trigger or executable workflow: {skill_id}")
        resources = resource_files(skill_id)
        resources["SKILL.md"] = render_skill(skill)
        relative = f"builtin_skill_packages/{skill_id}.zip"
        packed = archive_bytes(resources)
        outputs[ASSETS / relative] = packed
        manifest.append({
            "id": skill_id, "name": skill_id, "description": skill["description"],
            "groupId": group_id,
            "assetPath": f"builtin_skills/{skill_id}", **flags(resources),
            "archiveAssetPath": relative,
            "archiveSha256": hashlib.sha256(packed).hexdigest(),
            "indexFromManifest": True,
            "compatibility": COMPATIBILITY,
            "metadata": METADATA,
        })
    outputs[ASSETS / "builtin_skills/manifest.json"] = (
        json.dumps({"version": 1, "skills": manifest}, ensure_ascii=False, indent=2) + "\n"
    ).encode("utf-8")
    return outputs


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify committed assets without writing files")
    args = parser.parse_args()
    outputs = expected_outputs()
    differences = []
    package_root = ASSETS / "builtin_skill_packages"
    obsolete = sorted(path for path in package_root.glob("*.zip") if path not in outputs)
    for path in obsolete:
        differences.append(path.relative_to(ROOT).as_posix() + " (obsolete)")
        if not args.check:
            path.unlink()
    for path, data in outputs.items():
        if path.exists() and path.read_bytes() == data:
            continue
        differences.append(path.relative_to(ROOT).as_posix())
        if not args.check:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    if args.check and differences:
        parser.exit(1, "Builtin Skill assets need rebuilding:\n" + "\n".join(differences) + "\n")
    archive_count = sum(path.suffix == ".zip" for path in outputs)
    total = len(LEGACY_IDS) + archive_count
    print(f"{'Verified' if args.check else 'Built'} {total} Skills ({len(LEGACY_IDS)} directories, {archive_count} lazy archives); {sum(len(data) for data in outputs.values())} asset bytes")


if __name__ == "__main__":
    main()
