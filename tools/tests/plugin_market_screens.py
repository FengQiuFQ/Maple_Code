"""Export actual panel responses from offline market audits for PluginPanelScreenshotTest."""
import argparse
import hashlib
import json
from pathlib import Path


def export(reports, directory):
    fixtures = {}
    sources = []
    host = None
    seen = set()
    for report in reports:
        run = json.loads(report.read_bytes())
        execution = run["execution"]
        if not execution["hostConsistent"] or execution["network"] != "blocked":
            raise ValueError(f"Expected an offline replay from one host: {report}")
        if host is not None and host != execution["hostFiles"]:
            raise ValueError("Mixed APK hosts")
        host = execution["hostFiles"]
        for plugin in run["plugins"]:
            key = plugin["name"], plugin["version"]
            if key in seen or not plugin["integrity"]["verified"]:
                raise ValueError(f"Duplicate or unverified package: {key}")
            seen.add(key)
            for call in plugin.get("views", []):
                if call["surface"] != "panels":
                    continue
                source = dict(name=key[0], version=key[1], id=call["id"], scope=call["scope"])
                sources.append(source)
                if not call["ok"]:
                    source["error"] = call["error"]
                    continue
                result = call["result"]
                if (result["pkg"], result["id"]) != (key[0], call["id"]) or not plugin["originalPackageFilesUnchanged"]:
                    raise ValueError(f"Panel identity or package mismatch: {source}")
                # Identical rendered inputs in different scopes share a capture;
                # preserve both calls and their origins in the sidecar.
                visible = [result.get(field) for field in ("pkg", "id", "title", "icon", "view", "data")]
                digest = hashlib.sha256(json.dumps(visible, sort_keys=True).encode()).hexdigest()
                name = f"replay-{digest[:20]}"
                if name in fixtures and fixtures[name][0] != digest:
                    raise ValueError("Conflicting panel fixture key")
                fixtures.setdefault(name, (digest, result))
                source.update(fixture=name, visibleSha256=digest)
    output = directory / "market"
    output.mkdir(parents=True, exist_ok=True)
    if any(output.glob("replay-*.json")):
        raise ValueError("Choose a fresh screenshot directory")
    for name, (_, data) in fixtures.items():
        (output / (name + ".json")).write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    summary = dict(packages=len(seen), panels=len(sources), unique=len(fixtures),
                   failed=sum("error" in row for row in sources))
    (directory / "panel-sources.json").write_text(json.dumps(
        dict(summary=summary, hostFiles=host, sources=sources), ensure_ascii=False, indent=2), encoding="utf-8")
    return summary


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reports", nargs="+", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(export(args.reports, args.output))
