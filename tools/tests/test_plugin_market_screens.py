import json
import tempfile
import unittest
from pathlib import Path

from plugin_market_screens import export


class MarketScreensTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.output = self.root / "out"

    def report(self, name, views, digest="host"):
        path = self.root / f"{name}.json"
        plugin = dict(name=name, version="1.0.0", integrity=dict(verified=True),
                      originalPackageFilesUnchanged=True, views=views)
        execution = dict(hostConsistent=True, network="blocked", hostFiles={"host.mjs": digest})
        path.write_text(json.dumps(dict(execution=execution, plugins=[plugin])), encoding="utf-8")
        return path

    @staticmethod
    def panel(scope, text):
        result = dict(pkg="demo", id="board", title="Board", view={"type": "tabs"}, data={"text": text})
        return dict(ok=True, surface="panels", id="board", scope=scope, result=result)

    def test_equal_frames_keep_both_origins_without_fabricating_failed_views(self):
        views = [self.panel("global", "ok"), self.panel("session", "ok"),
                 dict(ok=False, surface="panels", scope="session", id="missing", error="offline")]
        summary = export([self.report("demo", views)], self.output)
        self.assertEqual(summary, dict(packages=1, panels=3, unique=1, failed=1))
        sources = json.loads((self.output / "panel-sources.json").read_bytes())["sources"]
        self.assertEqual(sources[0]["fixture"], sources[1]["fixture"])
        self.assertNotIn("fixture", sources[2])
        self.assertEqual(json.loads(next((self.output / "market").glob("*.json")).read_bytes()), views[0]["result"])

    def test_distinct_state_and_stale_screens_do_not_merge(self):
        report = self.report("demo", [self.panel("global", "A"), self.panel("session", "B")])
        self.assertEqual(export([report], self.output)["unique"], 2)
        with self.assertRaisesRegex(ValueError, "fresh"):
            export([report], self.output)

    def test_other_host_or_wrong_owner_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Mixed APK"):
            export([self.report("first", []), self.report("second", [], "other")], self.output)
        with self.assertRaisesRegex(ValueError, "identity"):
            export([self.report("other", [self.panel("global", "ok")])], self.output)
