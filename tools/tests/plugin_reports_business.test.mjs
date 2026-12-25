import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const packages = [
  { name: 'dsh-score', version: '0.2.41', domain: 'score', tool: 'score_report',
    tables: ['scores', 'leaderboards'], pointer: 'leaderboardId', ids: ['sc_mixed', 'sc_none', 'lb_saved', 'lb_other'],
    tools: ['score_badge', 'score_report'], files: 59,
    source: 'ec9fe583d8f26f39f0d538d475770a0fcd5043e0704efa8c9f90f663af4063be',
    archive: ['dsh-score-0.2.41.tgz', 'sha512-hK4U82eNBRpaHNQayXUkLkBseNJNCBupb2YrOnU+pGSreJ06tqlZ8qaL2OIn3VG2wsww8T+jpbAoVaez8mwfNQ=='] },
  { name: 'dsh-test-drive', version: '0.3.40', domain: 'test_drive', tool: 'drive_report',
    tables: ['runs', 'matrices'], pointer: 'matrixId', ids: ['tdr_resolved', 'tdr_legacy', 'tdm_saved', 'tdm_other'],
    tools: ['drive_report'], files: 60,
    source: 'e3c071ce2bb2c19ff0c919a92935e671142871e0423bb17338ea2940c03fd14e',
    archive: ['dsh-test-drive-0.3.40.tgz', 'sha512-/bowLQp86g5EjM5lz0SFjHUBn/Na4V6viMz5KHcVILnNXyNAoDj7aQIxBij0Swglp4YLLDBBOgmx49+7WxOVUg=='] },
];
const at = '2026-01-02T03:04:05.000Z';
const dimensions = ['install', 'maintenance', 'documentation', 'security', 'compliance'];
const labels = ['install', 'maintenance', 'docs', 'security', 'compliance'];
const records = [];

// PLUGIN_REPORTS_EVIDENCE names a directory; retain failed transcripts as well.
test.after(async () => {
  const directory = process.env.PLUGIN_REPORTS_EVIDENCE;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'business.json'), JSON.stringify({
    verified: records.length === packages.length && records.every(record => record.verified),
    scope: 'synthetic original-format stored reports through the real JSON backend', records,
    limits: ['The host exposes rendered text only; badge SVG and drive resolved-null are not separately observed.'],
  }, null, 2) + '\n');
});

function scoreFixture() {
  const mixed = { schema: 'dsh-score/v1', scoreId: 'sc_mixed', target: { kind: 'npm', spec: 'synthetic-report-mixed' },
    scoredAt: at, durationMs: 1250, pluginVersion: '0.2.41', total: 83, grade: 'B', verdict: 'synthetic stored verdict',
    dimensions: Object.fromEntries(dimensions.map((dimension, i) => [dimension, {
      dimension, status: ['pass', 'warn', 'pass', 'fail', 'no-evidence'][i],
      score: [100, 65, 90, 40, 0][i], weight: [30, 20, 20, 20, 10][i], summary: 'synthetic ' + dimension,
      evidence: i === 4 ? [] : [{ source: 'synthetic-fixture', detail: 'stored evidence ' + dimension, observedAt: at }],
    }])) };
  const none = { ...structuredClone(mixed), scoreId: 'sc_none', target: { kind: 'repo', spec: 'synthetic-report-none' },
    durationMs: 0, total: 0, grade: 'N/A', verdict: 'synthetic no evidence',
    dimensions: Object.fromEntries(dimensions.map(dimension => [dimension, {
      dimension, status: 'no-evidence', score: 0, weight: 20, summary: 'not observed', evidence: [],
    }])) };
  const rows = [
    { target: mixed.target.spec, kind: 'npm', total: 83, grade: 'B', verdict: mixed.verdict, durationMs: 1250,
      install: 'pass', maintenance: 'warn', documentation: 'pass', security: 'fail', compliance: 'no-evidence' },
    { target: 'synthetic-report-warning', kind: 'repo', total: 65, grade: 'C', verdict: 'stored warning', durationMs: 500,
      install: 'pass', maintenance: 'warn', documentation: 'warn', security: 'pass', compliance: 'pass' },
    { target: 'synthetic-report-failure', kind: 'npm', total: 20, grade: 'F', verdict: 'stored failure', durationMs: 60,
      install: 'fail', maintenance: 'fail', documentation: 'fail', security: 'fail', compliance: 'fail' },
    { target: none.target.spec, kind: 'repo', total: 0, grade: 'N/A', verdict: none.verdict, durationMs: 0,
      install: 'no-evidence', maintenance: 'no-evidence', documentation: 'no-evidence', security: 'no-evidence', compliance: 'no-evidence' },
  ];
  const saved = { schema: 'dsh-score/v1', id: 'lb_saved', createdAt: at, durationMs: 1810, rows,
    totals: { total: 4, pass: 1, warn: 1, fail: 1, noEvidence: 1 } };
  const other = { ...structuredClone(saved), id: 'lb_other', createdAt: '2026-12-01T00:00:00Z', rows: [],
    totals: { total: 0, pass: 0, warn: 0, fail: 0, noEvidence: 0 } };
  return { unit: { name: 'score', version: 1 }, global: { leaderboardId: saved.id, createdAt: at },
    tables: { scores: { sc_mixed: mixed, sc_none: none, 'synthetic_alias ': none },
      leaderboards: { lb_saved: saved, lb_other: other } } };
}

function driveFixture() {
  const stage = { status: 'pass', exitCode: 0, durationMs: 10, attempts: 1, summary: 'synthetic stored stage', outputTail: '' };
  const resolved = { schema: 'dsh-test-drive/v1',
    run: { runId: 'tdr_resolved', startedAt: at, finishedAt: at, durationMs: 1250, harnessVersion: 'synthetic-harness',
      pluginVersion: '0.3.40', platform: 'synthetic-platform', node: 'synthetic-node' },
    target: { kind: 'npm', spec: 'synthetic-drive-resolved',
      resolved: { packageName: 'synthetic-installed', packageVersion: '1.2.3', hasBundleManifest: false } },
    isolation: { tempDshHome: true, tempWorkspace: true, tempStore: true, hostHomeTouched: false },
    stages: { install: { ...stage, allowBuildsNeeded: false }, config: { ...stage, patchEffective: true, layers: ['synthetic-layer'] },
      smoke: { ...stage, bootFailed: false, taskCompleted: true },
      capability: { ...stage, status: 'observed', capabilityKind: 'tool', name: 'synthetic_probe', expectMatched: true, detail: 'stored observation' },
      uninstall: stage, cleanup: { status: 'pass', quarantined: true, removed: true, summary: 'synthetic stored cleanup' } },
    verdict: 'pass', verdictReason: 'synthetic saved success' };
  const legacy = structuredClone(resolved);
  legacy.run.runId = 'tdr_legacy';
  legacy.target = { kind: 'path', spec: './synthetic-drive-legacy' };
  legacy.verdict = 'fail';
  legacy.verdictReason = 'synthetic saved install failure';
  legacy.stages.install = { ...stage, status: 'fail', exitCode: 7, allowBuildsNeeded: false, outputTail: 'SYNTHETIC_INSTALL_TAIL' };
  delete legacy.stages.capability;
  const saved = { schema: 'dsh-test-drive/v1', id: 'tdm_saved', createdAt: at, durationMs: 2500,
    rows: [
      { target: 'synthetic-drive-resolved', kind: 'npm', verdict: 'pass', install: 'pass', smoke: 'pass', durationMs: 1250, summary: 'stored pass' },
      { target: './synthetic-drive-legacy', kind: 'path', verdict: 'fail', install: 'fail', smoke: 'skipped', durationMs: 40, summary: 'stored failure' },
      { target: 'synthetic-drive-partial', kind: 'repo', verdict: 'partial', install: 'pass', smoke: 'boot-ok', durationMs: 2000, summary: 'stored partial' },
      { target: 'synthetic-drive-unknown.tgz', kind: 'tarball', verdict: 'unknown', install: 'skipped', smoke: 'skipped', durationMs: 0, summary: 'stored unknown' },
    ], totals: { total: 4, pass: 1, fail: 1, partial: 1, unknown: 1 } };
  const other = { ...structuredClone(saved), id: 'tdm_other', createdAt: '2026-12-01T00:00:00Z', rows: [],
    totals: { total: 0, pass: 0, fail: 0, partial: 0, unknown: 0 } };
  return { unit: { name: 'test_drive', version: 1 }, global: { matrixId: saved.id, createdAt: at },
    tables: { runs: { tdr_resolved: resolved, tdr_legacy: legacy }, matrices: { tdm_saved: saved, tdm_other: other } } };
}

function checkReport(row, id, text) {
  const expected = {
    sc_mixed: ['# Score sc_mixed', '- Grade: **B** — total 83/100', '- Verdict: synthetic stored verdict',
      '| Maintenance | 🟠 warn | 65 | 20 | synthetic maintenance |', '| Security | ❌ fail | 40 | 20 | synthetic security |',
      '| Protocol compliance | ⬜ no-evidence | 0 | 10 | synthetic compliance |', '[synthetic-fixture @ ' + at + ']: stored evidence install'],
    sc_none: ['# Score sc_none', '- Grade: **N/A** — total 0/100', '- Verdict: synthetic no evidence'],
    lb_saved: ['# Score leaderboard lb_saved', '- Totals: 1 pass, 1 warn, 1 fail, 1 no-evidence (of 4)',
      '| 1 | `synthetic-report-mixed` | B | 83 | ✅ | 🟠 | ✅ | ❌ | ⬜ |', '- F `synthetic-report-failure`: stored failure'],
    lb_other: ['# Score leaderboard lb_other', '- Totals: 0 pass, 0 warn, 0 fail, 0 no-evidence (of 0)'],
    tdr_resolved: ['# Test drive tdr_resolved', '- Verdict: ✅ pass — synthetic saved success',
      '- Installed: synthetic-installed@1.2.3 (no dsh.bundle manifest)', 'patch effective: synthetic-layer', '| capability | ✅ observed |'],
    tdr_legacy: ['# Test drive tdr_legacy', '- Verdict: ❌ fail — synthetic saved install failure',
      '| capability | — | — | — | not asserted |', '## Install output (tail, sanitized)', 'SYNTHETIC_INSTALL_TAIL'],
    tdm_saved: ['# Test drive matrix tdm_saved', '- Totals: 1 pass, 1 fail, 1 partial, 1 unknown (of 4)',
      '🟡 boot-ok | 🟠 partial | 2.0 s | stored partial', '- ❌ `./synthetic-drive-legacy`: stored failure'],
    tdm_other: ['# Test drive matrix tdm_other', '- Totals: 0 pass, 0 fail, 0 partial, 0 unknown (of 0)'],
  };
  for (const part of expected[id]) assert.ok(text.includes(part), row.name + ' ' + id + ': ' + part);
  if (id === 'sc_none') assert.equal([...text.matchAll(/\| ⬜ no-evidence \|/g)].length, 5);
  if (id === 'tdr_legacy') assert.doesNotMatch(text, /- Installed:/);
}

for (const row of packages) test(row.name + ' original stored reports reject writes and survive real storage restart',
  { skip: !available(row.archive), timeout: 60_000 }, async t => {
    const record = { package: row.archive, verified: false, starts: [], transcript: [] };
    records.push(record);
    const archive = new URL('../../work/dsh-go-audit-233/packages/' + row.archive[0], import.meta.url);
    record.archiveSha256 = sha256(await readFile(archive));
    const seed = row.domain === 'score' ? scoreFixture() : driveFixture();
    let originals, file;
    const first = await open(t, row.archive, async pkg => {
      originals = record.originalHashes = await originalHashes(pkg);
      assert.equal(Object.keys(originals).length, row.files);
      assert.equal(originals['lib/index.js'], row.source);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.equal(manifest.name, row.name);
      assert.equal(manifest.version, row.version);
      assert.equal(manifest.main, './lib/index.js');
      assert.equal(manifest.exports['.'].default, './lib/index.js');
      record.dependencies = stageLocked(pkg);
      assert.deepEqual(record.dependencies.roots, { zod: '4.6.6' });
      file = join(pkg, '.maple-data', 'domains', row.domain + '.json');
      await mkdir(join(file, '..'), { recursive: true });
      await writeFile(file, JSON.stringify(seed, null, 2) + '\n');
      record.syntheticSeed = seed;
    }, [], { offlineImports: true });
    let active = first;
    const start = host => {
      record.starts.push(host.init);
      assert.deepEqual(host.init.tools.map(tool => tool.function.name), row.tools);
      assert.deepEqual(host.init.commands, []);
      assert.equal(host.init.registeredSkills, 0);
      for (const tool of host.init.tools) {
        assert.deepEqual(Object.keys(tool.function.parameters.properties), ['id']);
        assert.equal(tool.function.parameters.properties.id.type, 'string');
        if (tool.function.name === 'score_badge') assert.deepEqual(tool.function.parameters.required, ['id']);
      }
    };
    const call = async (name, args = {}) => {
      try {
        const result = await active.tool(name, args);
        record.transcript.push({ start: record.starts.length, name, arguments: args, result });
        assert.equal(result.isError, undefined);
        return result.text;
      } catch (error) {
        record.transcript.push({ start: record.starts.length, name, arguments: args, error: error.message });
        throw error;
      }
    };
    const unchanged = async bytes => {
      assert.equal(await readFile(file, 'utf8'), bytes);
      assert.deepEqual(await originalHashes(join(file, '..')), { [row.domain + '.json']: sha256(bytes) });
    };
    const reopen = async value => {
      await active.close();
      if (value !== undefined) await writeFile(file, typeof value === 'string' ? value : JSON.stringify(value, null, 2) + '\n');
      active = await first.restart();
      start(active);
    };
    try {
      start(first);
      const initialBytes = await readFile(file, 'utf8');
      const rendered = {};
      for (const id of row.ids) {
        rendered[id] = await call(row.tool, { id });
        checkReport(row, id, rendered[id]);
      }
      assert.equal(await call(row.tool), rendered[row.ids[2]], 'latest follows saved global pointer, not newest timestamp');
      assert.equal(await call(row.tool, { id: '' }), rendered[row.ids[2]]);
      const badges = {};
      if (row.domain === 'score') for (const id of ['sc_mixed', 'sc_none', 'synthetic_alias ']) {
        const card = seed.tables.scores[id];
        badges[id] = await call('score_badge', { id });
        const match = /```json\n([\s\S]+?)\n```/.exec(badges[id]);
        assert.ok(match);
        const value = JSON.parse(match[1]);
        assert.deepEqual({ ...value, dimensions: undefined }, {
          schema: 'dsh-score/badge/v1', target: card.target, scoredAt: at, pluginVersion: '0.2.41',
          total: card.total, grade: card.grade, verdict: card.verdict, dimensions: undefined,
        });
        for (const [i, dimension] of dimensions.entries()) {
          const { dimension: key, evidence, ...summary } = card.dimensions[dimension];
          assert.deepEqual(value.dimensions[dimension], { label: labels[i], ...summary });
        }
        const embed = id === 'sc_mixed'
          ? '![dsh-score: B · 83/100](https://img.shields.io/badge/dsh--score-B_%C2%B7_83%2F100-green)'
          : '![dsh-score: N/A · 0/100](https://img.shields.io/badge/dsh--score-N%2FA_%C2%B7_0%2F100-lightgrey)';
        assert.ok(badges[id].includes(embed));
      }
      for (const name of row.tools) {
        for (const args of [{ id: 1 }, { id: null }, { id: {} }, { id: [] },
          { id: row.ids[0], target: 'synthetic-target' }, { id: row.ids[0], refresh: true },
          { id: row.ids[0], background: true }, { id: row.ids[0], extra: null }])
          await assert.rejects(call(name, args), /Stored reports accept only an id string/);
        for (const args of [[], 'synthetic', 42, true]) await assert.rejects(call(name, args), /Tool arguments must be an object/);
      }
      if (row.domain === 'score') {
        for (const args of [{}, { id: '' }, { id: ' \t ' }])
          await assert.rejects(call('score_badge', args), /Stored reports accept only an id string/);
        await assert.rejects(call('score_badge', { id: 'synthetic_alias' }), /no score recorded with id synthetic_alias$/);
      }
      for (const id of [row.ids[0].split('_')[0] + '_missing', row.ids[2].split('_')[0] + '_missing'])
        await assert.rejects(call(row.tool, { id }), /no (score|leaderboard|run|matrix) recorded with id/);
      await assert.rejects(call(row.tool, { id: 'unknown_report' }), /unknown report id unknown_report/);
      await unchanged(initialBytes);
      await reopen();
      for (const id of row.ids) assert.equal(await call(row.tool, { id }), rendered[id]);
      assert.equal(await call(row.tool), rendered[row.ids[2]]);
      for (const [id, text] of Object.entries(badges)) assert.equal(await call('score_badge', { id }), text);
      await unchanged(initialBytes);

      const empty = { unit: seed.unit, global: null, tables: Object.fromEntries(row.tables.map(table => [table, {}])) };
      const dangling = structuredClone(seed);
      dangling.global[row.pointer] = row.ids[2].split('_')[0] + '_missing';
      const badGlobal = structuredClone(seed);
      badGlobal.global[row.pointer] = 7;
      const badRecord = structuredClone(seed);
      badRecord.tables[row.tables[0]].synthetic_invalid = { schema: 'synthetic-invalid-record' };
      const wrongVersion = structuredClone(seed);
      wrongVersion.unit.version = 2;
      for (const [label, value, args, error] of [
        ['empty', empty, {}, /no (leaderboard|matrix) recorded yet/],
        ['dangling-latest', dangling, {}, /latest (leaderboard|matrix) .+ not found/],
        ['invalid-global', badGlobal, { id: row.ids[0] }, /stored global does not match its schema/],
        ['invalid-unrequested-record', badRecord, { id: row.ids[0] }, /stored record 'synthetic_invalid'.+does not match its schema/],
        ['version-mismatch', wrongVersion, {}, /stored version 2 is not accepted by version 1/],
        ['malformed-medium', '{"unit":', {}, /file is not valid JSON/],
      ]) {
        await reopen(value);
        const bytes = await readFile(file, 'utf8');
        record.transcript.push({ op: 'fixture-replaced-while-closed', label, sha256: sha256(bytes) });
        await assert.rejects(call(row.tool, args), error);
        await active.close();
        await unchanged(bytes);
      }
      await reopen(seed);
      assert.equal(await call(row.tool), rendered[row.ids[2]], 'valid storage recovers on a clean reopen');
      await active.close();
      await unchanged(initialBytes);
      for (const [path, digest] of Object.entries(originals))
        assert.equal(sha256(await readFile(join(first.pkg, path))), digest, path);
      assert.equal(sha256(await readFile(archive)), record.archiveSha256);
      Object.assign(record, { verified: true, originalFilesUnchanged: true, storedBytesUnchangedByTools: true,
        storedSha256: sha256(initialBytes), sandboxCloseChecksPassed: true });
    } catch (error) {
      record.failure = error.message;
      throw error;
    }
  });
