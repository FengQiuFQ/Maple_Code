import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const rice = ['dsh-go-rice-meter-1.2.1.tgz',
  'sha512-LLtJTIktbwQcNMIBF5VZscPS6oIiKt148hxCrNnfjKEAWxJkmBO4aHrOdDON8R/5zgJm/0lBOi4earlsSEepYA=='];
const issues = ['Web client contributions require the original web host'];
const reports = {};
const peakAt = Date.parse('2026-12-24T02:00:00Z');
const offAt = Date.parse('2026-12-24T12:00:00Z');
const calls = [
  { id: 'rice-turn-a:0', model: 'rice-flash', atMs: peakAt,
    usage: { inputTokens: 1000000, cacheReadTokens: 500000, cacheWriteTokens: 100000, outputTokens: 200000 },
    hit: { seq: 1, ts: peakAt, cost: 3.82, model: 'rice-flash', hit: 500000, miss: 1100000, out: 200000, peak: true, saved: 0.98 } },
  { id: 'rice-turn-b:0', model: 'rice-flash', atMs: offAt,
    usage: { inputTokens: 200000, cacheReadTokens: 100000, outputTokens: 100000 },
    hit: { seq: 2, ts: offAt, cost: 0.602, model: 'rice-flash', hit: 100000, miss: 200000, out: 100000, peak: false, saved: 0.098 } },
  { id: 'rice-turn-a:1', model: 'rice-pro', atMs: peakAt,
    usage: { inputTokens: 100000, cacheReadTokens: 100000, cacheWriteTokens: 100000, outputTokens: 100000 },
    hit: { seq: 3, ts: peakAt, cost: 4.53, model: 'rice-pro', hit: 100000, miss: 200000, out: 100000, peak: true, saved: 0.87 } },
];

test.after(async () => {
  if (!process.env.MAPLE_WEBUSAGE_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_WEBUSAGE_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_WEBUSAGE_EVIDENCE_DIR, 'report.json'),
    JSON.stringify({ scope: 'fixed-original-offline-rice-command-business', packages: reports }, null, 2) + '\n');
});

function checkToday(snapshot, expected) {
  const day = new Date(snapshot.now + 8 * 3600 * 1000).toISOString().slice(0, 10);
  assert.equal(snapshot.today.day, day);
  assert.deepEqual(snapshot.today, day === '2026-12-24' ? { day, ...expected } :
    { day, spent: 0, calls: 0, hit: 0, miss: 0, out: 0, saved: 0 });
}

test('market rice command reads the original global hit store with exact prices, cursor paging, private identifiers and a real process restart',
  { skip: !available(rice), timeout: 30_000 }, async t => {
    const report = reports.rice = { package: rice, starts: [], transcript: [], verified: false };
    const catalogPath = join(root, 'app/src/main/assets/plugin_dependencies.json');
    const catalog = await readFile(catalogPath);
    const matrix = (await readFile(join(root, 'docs/DSH_PLUGIN_MATRIX.csv'), 'utf8')).split(/\r?\n/)
      .find(line => line.startsWith('dsh-go-rice-meter,'));
    assert.equal(matrix?.split(',')[1], '1.2.1');
    assert.ok(matrix.endsWith(',' + rice[1]));
    const first = await open(t, rice, async pkg => {
      report.originals = await originalHashes(pkg);
      assert.equal(report.originals['lib/index.js'], '42238cd78ad2f3d4510d252d44ab5f2ad757146a1308ab9a6b932bdec734033c');
      report.dependencies = stageLocked(pkg);
      assert.deepEqual(report.dependencies, { roots: {}, closure: {} });
    }, issues, { offlineImports: true });
    let active = first;
    const a = 'rice-private-session-a', b = 'rice-private-session-b';
    const checkStart = () => {
      report.starts.push(active.init);
      assert.deepEqual(active.init.commands.map(command => command.name), ['rice-meter']);
      assert.deepEqual(active.init.tools, []);
      assert.equal(active.init.registeredLlmStream, true);
    };
    checkStart();
    const request = async (op, params = {}) => {
      try {
        const result = await active.request(op, params);
        report.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        report.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const snapshot = async (sessionId, args = '') => {
      const reply = await request('command', { name: 'rice-meter', args, sessionId });
      assert.ok(!reply.text.includes(a) && !reply.text.includes(b));
      const value = JSON.parse(reply.text);
      assert.deepEqual(Object.keys(value).sort(), ['ok', 'now', 'seq', 'hits', 'recent', 'today', 'market'].sort());
      assert.equal(value.ok, true);
      assert.equal(Object.hasOwn(value, 'balance'), false);
      assert.equal(Object.hasOwn(value, 'live'), false);
      for (const item of value.hits.concat(value.recent))
        assert.deepEqual(Object.keys(item).sort(), ['seq', 'ts', 'cost', 'model', 'hit', 'miss', 'out', 'peak', 'saved'].sort());
      return value;
    };
    const usage = (sessionId, call) => request('event', { name: 'llm.usage', data: {
      sessionId, llm: { id: call.id, model: call.model, provider: 'rice-provider', atMs: call.atMs, usage: call.usage },
    } });
    const initial = await snapshot(a);
    assert.equal(initial.seq, 0);
    assert.deepEqual(initial.hits, []);
    assert.deepEqual(initial.recent, []);
    await assert.rejects(request('command', { name: 'rice-meter', args: '-1', sessionId: a }), /bad after/);
    await assert.rejects(request('command', { name: 'rice-meter', args: 'invalid', sessionId: a }), /bad after/);

    assert.deepEqual(await usage(a, calls[0]), { accepted: true });
    assert.deepEqual(await usage(b, calls[1]), { accepted: true });
    assert.deepEqual(await usage(a, calls[2]), { accepted: true });
    const populated = await snapshot(a);
    assert.equal(populated.seq, 3);
    assert.deepEqual(populated.hits, calls.map(call => call.hit));
    assert.deepEqual(populated.recent, calls.map(call => call.hit).reverse());
    checkToday(populated, { spent: 8.952, calls: 3, hit: 700000, miss: 1500000, out: 400000, saved: 1.948 });
    assert.deepEqual((await snapshot(b)).hits, populated.hits, 'the upstream store is global to the plugin process');
    assert.deepEqual((await snapshot(a, '1.9')).hits, calls.slice(1).map(call => call.hit));
    assert.deepEqual((await snapshot(a, '3')).hits, []);
    assert.deepEqual(await usage(a, calls[2]), { accepted: false });
    await request('event', { name: 'turn.completed', data: {
      sessionId: a, turnId: 'rice-turn-a', reason: 'completed',
      usage: { inputTokens: 1100000, cacheReadTokens: 600000, cacheWriteTokens: 200000, outputTokens: 300000 },
    } });
    assert.deepEqual((await snapshot(a)).hits, populated.hits);

    await active.close();
    active = await first.restart();
    checkStart();
    const restarted = await snapshot(a);
    assert.equal(restarted.seq, 0);
    assert.deepEqual(restarted.hits, []);
    assert.deepEqual(restarted.recent, []);
    checkToday(restarted, { spent: 0, calls: 0, hit: 0, miss: 0, out: 0, saved: 0 });
    // A fixed past date only checks empty buckets on later days. At 20:00
    // Beijing time the original tariff is off-peak even on holiday schedules.
    const day = restarted.today.day;
    const atMs = Date.parse(day + 'T20:00:00+08:00');
    assert.deepEqual(await usage(a, { ...calls[1], atMs }), { accepted: true });
    const fresh = await snapshot(b);
    assert.deepEqual(fresh.hits, [{ ...calls[1].hit, seq: 1, ts: atMs }]);
    if (fresh.today.day === day) {
      assert.deepEqual(fresh.today, { day, spent: 0.602, calls: 1, hit: 100000, miss: 200000, out: 100000, saved: 0.098 });
    }
    report.status = await request('status');
    assert.deepEqual(report.status.issues, issues);
    await active.close();
    for (const [file, digest] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    assert.equal(sha256(await readFile(catalogPath)), sha256(catalog));
    report.result = {
      originalFilesUnchanged: true, originalFileCount: Object.keys(report.originals).length,
      dependencyCatalogUnchanged: true, dependencyCatalogSha256: sha256(catalog),
      originalPricingAndStoreVerified: true, compatibilityCommand: 'rice-meter',
      usageScope: 'all-received-sessions-in-this-process', perSessionIsolationClaimed: false,
      costsCny: calls.map(call => call.hit.cost), totalCny: 8.952, cacheSavingCny: 1.948,
      cursorPagingVerified: true, sessionIdentifiersOmitted: true, messageContentOmitted: true,
      duplicateUsageIgnored: true, cumulativeTurnEndNotDoubleCounted: true,
      restartClearsOriginalMemoryStore: true, postRestartUsageVerified: true,
      persistenceClaimed: false, nativeUiClaimed: false, liveTextStreamTimingClaimed: false,
      balancePathInvoked: false, credentialsResolved: false, networkInvoked: false,
      webServerSupplied: false, browserClientLoaded: false, fullPackageCompatibilityClaimed: false,
    };
    report.sandboxCloseChecksPassed = true;
    report.verified = true;
  });
