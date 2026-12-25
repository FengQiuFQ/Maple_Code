import assert from 'node:assert/strict';
import { mkdir, readFile, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { usageOrbLoadHook } from '../../app/src/main/assets/plugin_host/compat-usageorb.mjs';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const archive = ['dsh-go-usageorb-0.5.2.tgz',
  'sha512-8feLb/TJwvq92DgyBk3Pk6VlKiK3bUE8ynM24znUROfxaaQya9T79TdLzjfsFdU4boygBoqfouv3gbpWM+8PkQ=='];
const digest = 'ad5684787f108ea92fb0525d8db9652c3dd208f6100bfeb06ab80061153fc879';
const issues = ['Web client contributions require the original web host'];
const report = { package: archive, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false };

test.after(async () => {
  const directory = process.env.MAPLE_USAGEORB_EVIDENCE_DIR;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'business.json'), JSON.stringify(report, null, 2) + '\n');
});

function checkHook(pkg, manifest, source) {
  const hook = usageOrbLoadHook(pkg, manifest);
  const url = pathToFileURL(join(pkg, 'index.js')).href;
  const original = { format: 'module', source };
  const run = (target = url, value = original) => hook(target, {}, () => value);
  const changed = run();
  assert.notEqual(changed, original);
  assert.match(changed.source, /const next = fileCache/);
  assert.match(changed.source, /const fresh = null/);
  assert.doesNotMatch(changed.source, /await readBudget\(ctx\)/);
  assert.doesNotMatch(changed.source, /await listSessionFiles\(\)/);
  assert.doesNotMatch(changed.source, /await fsp.readFile\(file\)/);
  assert.doesNotMatch(changed.source, /ctx.webServer.register/);
  // Exact original conversion and aggregation bodies survive verbatim.
  for (const [start, end] of [
    ["    if (!rec || rec.type !== 'assistant/message'", '\n  return recs'],
    ['  const seen = new Set()', '\nasync function snapshot(ctx)'],
    ['function dayKey(ms)', '\nasync function readKey(ctx)'],
  ]) assert.ok(changed.source.includes(source.slice(source.indexOf(start), source.indexOf(end))));
  for (const variation of [{ name: 'different-package' }, { version: '0.5.3' },
    { exports: { '.': './other.js' } }, { main: './other.js' }])
    assert.equal(usageOrbLoadHook(pkg, { ...manifest, ...variation }), undefined);
  for (const target of [url + '?q', url + '#fragment', url + '.copy']) assert.equal(run(target), original);
  for (const value of [{ format: 'commonjs', source }, { format: 'module', source: null },
    { format: 'module', source: source + '\n' }]) assert.equal(run(url, value), value);
  assert.equal(run(url, { format: 'module', source: Buffer.from(source) }).source, changed.source);
  return { exactManifestPathAndDigest: true, derivedSourceSha256: sha256(changed.source),
    originalParserFoldAndFormattingPreserved: true };
}

const dayKey = ms => {
  const d = new Date(ms);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

test('usage orb folds received metadata with original token rules, global day/month totals, formatting and restart reset',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    const first = await open(t, archive, async pkg => {
      report.originals = await originalHashes(pkg);
      assert.equal(Object.keys(report.originals).length, 9);
      assert.equal(report.originals['index.js'], digest);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      report.pinning = checkHook(pkg, manifest, await readFile(join(pkg, 'index.js'), 'utf8'));
      report.dependencies = stageLocked(pkg);
      assert.deepEqual(report.dependencies, { roots: {}, closure: {} });
    }, issues, { offlineImports: true });
    let active = first;
    const a = 'usage-orb-private-a', b = 'usage-orb-private-b';
    const start = () => {
      report.starts.push(active.init);
      assert.deepEqual(active.init.commands.map(command => command.name), ['usage-orb']);
      assert.deepEqual(active.init.tools, []);
      assert.equal(active.init.registeredSessionEvents, true);
    };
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
    let lastWindow;
    const snapshot = async sessionId => {
      const reply = await request('command', { name: 'usage-orb', sessionId });
      assert.ok(!reply.text.includes(a) && !reply.text.includes(b));
      const value = JSON.parse(reply.text);
      assert.deepEqual(Object.keys(value).sort(), ['at', 'budget', 'tokens', 'window']);
      assert.equal(value.budget, null);
      assert.ok(Number.isSafeInteger(value.at));
      assert.deepEqual(Object.keys(value.tokens).sort(),
        ['all', 'allText', 'messages', 'month', 'monthText', 'today', 'todayText']);
      lastWindow = value.window;
      assert.deepEqual(Object.keys(lastWindow).sort(), ['completeHistory', 'events', 'maxEventsPerSession',
        'maxSessions', 'sessions', 'source', 'totalsScope', 'truncated']);
      assert.equal(lastWindow.source, 'received-session-events');
      assert.equal(lastWindow.totalsScope, 'retained-event-window');
      assert.equal(lastWindow.maxSessions, 64);
      assert.equal(lastWindow.maxEventsPerSession, 128);
      assert.equal(lastWindow.completeHistory, false);
      assert.ok(lastWindow.sessions <= 64 && lastWindow.events <= 64 * 128);
      return value.tokens;
    };
    const usage = (sessionId, id, atMs, usage) => request('event', { name: 'llm.usage', data: {
      sessionId, llm: { id, model: 'usage-orb-model', provider: 'usage-orb-fixture', atMs, usage },
    } });
    const empty = { today: 0, month: 0, all: 0, messages: 0, todayText: '0', monthText: '0', allText: '0' };
    start();
    assert.deepEqual(await snapshot(a), empty);
    assert.deepEqual(lastWindow, { source: 'received-session-events', totalsScope: 'retained-event-window',
      maxSessions: 64, maxEventsPerSession: 128, sessions: 0, events: 0, truncated: false, completeHistory: false });
    const now = new Date();
    const today = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 12).getTime();
    const month = new Date(now.getFullYear(), now.getMonth(), 1, 12).getTime();
    const previous = new Date(now.getFullYear(), now.getMonth() - 1, 1, 12).getTime();
    assert.deepEqual(await usage(a, 'orb-today:0', today,
      { inputTokens: 8000, outputTokens: 1000, cacheReadTokens: 3000, cacheWriteTokens: 500 }), { accepted: true });
    assert.deepEqual(await snapshot(a), {
      today: 12000, month: 12000, all: 12000, messages: 1,
      todayText: '1.2万', monthText: '1.2万', allText: '1.2万',
    });
    assert.deepEqual(await usage(b, 'orb-month:0', month,
      { inputTokens: 200, outputTokens: 100, cacheReadTokens: 100 }), { accepted: true });
    assert.deepEqual(await usage(a, 'orb-previous:0', previous,
      { inputTokens: 123, outputTokens: 456 }), { accepted: true });
    const populated = await snapshot(a);
    assert.equal(populated.today, dayKey(month) === dayKey(today) ? 12400 : 12000);
    assert.equal(populated.month, 12400);
    assert.equal(populated.all, 12979);
    assert.equal(populated.messages, 3);
    assert.equal(populated.allText, '1.3万');
    assert.deepEqual(await snapshot(b), populated);
    assert.deepEqual(await usage(a, 'orb-today:0', today, { outputTokens: 999999 }), { accepted: false });
    await request('event', { name: 'turn.completed', data: { sessionId: a, turnId: 'orb-today',
      reason: 'completed', usage: { inputTokens: 8000, outputTokens: 1000, cacheReadTokens: 3000 } } });
    assert.deepEqual(await snapshot(a), populated);
    assert.deepEqual(await usage(a, 'orb-large:0', today, { inputTokens: 100000000 }), { accepted: true });
    assert.equal((await snapshot(a)).allText, '1.0亿');
    assert.deepEqual(await usage(b, 'orb-cache-only:0', today, { cacheWriteTokens: 1000 }), { accepted: true });
    const withZero = await snapshot(a);
    assert.equal(withZero.messages, 5);
    assert.equal(withZero.all, 100012979);
    await active.close();
    active = await first.restart();
    start();
    assert.deepEqual(await snapshot(a), empty);
    assert.equal(lastWindow.truncated, false);
    assert.deepEqual(await usage(b, 'orb-restarted:0', Date.now(), { inputTokens: 7, outputTokens: 2 }), { accepted: true });
    assert.deepEqual(await snapshot(a), {
      today: 9, month: 9, all: 9, messages: 1, todayText: '9', monthText: '9', allText: '9',
    });
    // One start plus two metadata events per request: 70 calls produce 141
    // real events, so the last 128 contain exactly 64 assistant messages.
    for (let index = 0; index < 70; index++)
      assert.deepEqual(await usage(a, 'orb-window:' + index, Date.now(), { inputTokens: 1, outputTokens: 1 }),
        { accepted: true });
    const bounded = await snapshot(a);
    assert.equal(bounded.all, 137);
    assert.equal(bounded.messages, 65);
    assert.equal(lastWindow.events, 131);
    assert.equal(lastWindow.sessions, 2);
    assert.equal(lastWindow.truncated, true);
    // Refresh B, then the 65th retained session evicts A by activity. The
    // 64-session window retains B's two calls and 63 fresh three-token calls.
    assert.deepEqual(await usage(b, 'orb-refreshed:0', Date.now(), { inputTokens: 4 }), { accepted: true });
    for (let index = 0; index < 63; index++)
      assert.deepEqual(await usage('orb-lru-' + index, 'orb-lru-call:0', Date.now(), { inputTokens: 3 }),
        { accepted: true });
    const lru = await snapshot(b);
    assert.equal(lru.all, 202);
    assert.equal(lru.messages, 65);
    assert.equal(lastWindow.events, 195);
    assert.equal(lastWindow.sessions, 64);
    assert.equal(lastWindow.truncated, true);
    report.window = lastWindow;
    report.status = await request('status');
    assert.deepEqual(report.status.issues, issues);
    await active.close();
    for (const [file, hash] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), hash, file);
    await assert.rejects(stat(join(first.home, 'sessions')), { code: 'ENOENT' });
    report.originalFilesUnchanged = true;
    report.result = { usageSource: 'received-llm.usage-to-session/event-metadata',
      usageScope: 'most-recent-128-events-per-session-most-recent-64-active-sessions', fullHistoricalTotalsClaimed: false,
      originalRecordTupleAndTokenRulesVerified: true, cacheWriteTokensExcludedByOriginalRule: true,
      originalDayMonthAndAllTotalsVerified: true, originalLargeNumberFormattingVerified: true,
      zeroTokenMessageCountVerified: true, duplicateUsageIgnored: true, cumulativeTurnNotDoubleCounted: true,
      restartClearsMemory: true, postRestartUsageVerified: true, persistenceClaimed: false,
      originalTokenShapePreserved: true, explicitBoundedWindowMetadataVerified: true,
      recentEventEvictionVerified: true, activeSessionLruEvictionVerified: true, budgetUnavailableIsNull: true,
      credentialsResolved: false, networkInvoked: false, externalProgramsInvokedByPlugin: false,
      userHistoryRead: false, syntheticSessionLogsWritten: false, webServerSupplied: false,
      browserClientLoaded: false, fullPackageCompatibilityClaimed: false };
    report.sandboxCloseChecksPassed = true;
    report.verified = true;
  });
