import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const specs = {
  speed: ['dshgo-speed-meter-0.1.0.tgz', 'sha512-Nh1rt5H8lRUZaZILlPe3OqaeJci5h6WAFZVWRPou2ISCHPwOML3oVXxEN0qjnkQw9fLF1GjBTGj6OsEvAPxhVw=='],
  peak: ['dsh-peak-usage-0.2.2.tgz', 'sha512-A7sIYpQooagDUAtvp4AyU3uOzcI3T5W9PrnDNLr8JDFFiViSWZg75fq++b6g7oQQaRb8g2bJ/9tsaBh6X5vgdg=='],
  cost: ['local-cost-strip-1.1.4.tgz', 'sha512-EsmtIT8lkivP+mfVIZ0oDnKve9n7V0P01uW8KcrYwmQ9LFTyB9Ez1mdM4phNqhlrNla23D1WpkBBCvi+qSVTVA=='],
  dial: ['dsh-model-dial-0.2.0.tgz', 'sha512-PEZZXg5X838katiB/4R+pewtL6R4aTPMyco1ISQCxErUQYThjxlQafwdzFyN3gl1gTtAH0d9f8C379NYWDqeww=='],
};
const reports = {};
const peakAt = Date.parse('2026-12-24T02:00:00Z'); // Thursday 10:00 in the original Beijing-time rule.
const offAt = Date.parse('2026-12-24T12:00:00Z');
const context = (sessionId, model = 'meter-flash') => ({ sessionId,
  model: { provider: 'meter-provider', id: model, contextWindow: 614400 }, contextTokens: 24000 });
const scope = sessionId => sessionId ? { sessionId } : {};

test.after(async () => {
  if (!process.env.MAPLE_METER_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_METER_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_METER_EVIDENCE_DIR, 'report.json'),
    JSON.stringify({ scope: 'fixed-original-offline-metadata-business', packages: reports }, null, 2) + '\n');
});

async function fixture(t, key, fileCount, issues = [], prepare) {
  const report = reports[key] = { package: specs[key], starts: [], transcript: [], verified: false };
  const host = await open(t, specs[key], async pkg => {
    report.originals = await originalHashes(pkg);
    assert.equal(Object.keys(report.originals).length, fileCount);
    report.dependencies = stageLocked(pkg);
    assert.deepEqual(report.dependencies, { roots: {}, closure: {} });
    await prepare?.(pkg, report);
  }, issues, { offlineImports: true });
  report.starts.push(host.init);
  assert.deepEqual(host.init.tools, []);
  assert.deepEqual(host.init.commands, []);
  const request = async (active, op, params = {}) => {
    try {
      const result = await active.request(op, params);
      report.transcript.push({ op, params, result });
      return result;
    } catch (error) {
      report.transcript.push({ op, params, error: error.message });
      throw error;
    }
  };
  const panel = (active, id, sessionId, locale = 'en') => request(active, 'view', {
    id, scope: scope(sessionId), locale, ...(sessionId && { hostContext: context(sessionId) }),
  });
  const feed = (active, id, sessionId) => request(active, 'feed', {
    surface: 'composer.strip', id, scope: scope(sessionId), locale: 'en',
    ...(sessionId && { hostContext: context(sessionId) }),
  });
  const invoke = (active, id, action, sessionId, extra = {}) => request(active, 'invoke', {
    surface: 'panel', id, action, scope: scope(sessionId), locale: 'en', ...extra,
    ...(sessionId && { hostContext: context(sessionId) }),
  });
  const usage = (active, sessionId, id, counts, model = 'meter-flash', atMs = peakAt) => request(active, 'event', {
    name: 'llm.usage', data: { sessionId, llm: { id, model, provider: 'meter-provider', atMs, usage: counts } },
  });
  const restart = async active => {
    await active.close();
    const next = await host.restart();
    report.starts.push(next.init);
    return next;
  };
  const finish = async active => {
    report.status = await request(active, 'status');
    await active.close();
    for (const [file, digest] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(host.pkg, file))), digest, file);
    report.originalFilesUnchanged = true;
    report.sandboxCloseChecksPassed = true;
    report.verified = true;
  };
  return { host, report, request, panel, feed, invoke, usage, restart, finish };
}

function effects(reply, expected) {
  assert.deepEqual(reply.issues, []);
  assert.deepEqual(reply.effects, expected);
}

test('speed meter counts exact usage per session, ignores duplicate requests, and resets process-only history on restart',
  { skip: !available(specs.speed) }, async t => {
    const f = await fixture(t, 'speed', 6);
    let host = f.host;
    const a = 'meter-speed-a', b = 'meter-speed-b';
    assert.deepEqual((await f.panel(host, 'tok-speed-panel', a)).data.recentRows, []);
    assert.equal((await f.feed(host, 'tok-speed-strip', a)).data.text, '⚡ -- tok/s');
    assert.deepEqual(await f.usage(host, a, 'speed-a:0', { inputTokens: 10, outputTokens: 40 }), { accepted: true });
    assert.deepEqual(await f.usage(host, a, 'speed-a:1', { inputTokens: 20, outputTokens: 60 }), { accepted: true });
    assert.deepEqual(await f.usage(host, b, 'speed-b:0', { inputTokens: 3, outputTokens: 7 }, 'meter-pro'), { accepted: true });
    const first = (await f.panel(host, 'tok-speed-panel', a)).data;
    assert.match(first.turnCap, /^100 tok · 2 calls/);
    assert.match(first.lastCap, /^60 tok · /);
    assert.deepEqual(first.recentRows.map(row => [row[1], row[3]]), [['meter-flash', '60 tok'], ['meter-flash', '40 tok']]);
    assert.equal(first.foot, 'self-contained · calibrated 0');
    const other = (await f.panel(host, 'tok-speed-panel', b)).data;
    assert.match(other.turnCap, /^7 tok · 1 calls/);
    assert.deepEqual(other.recentRows.map(row => row[3]), ['7 tok']);
    assert.match((await f.panel(host, 'tok-speed-panel')).data.lastCap, /^7 tok · /);
    assert.deepEqual(await f.usage(host, a, 'speed-a:1', { outputTokens: 999999 }), { accepted: false });
    assert.deepEqual((await f.panel(host, 'tok-speed-panel', a)).data.recentRows, first.recentRows);
    const zh = (await f.panel(host, 'tok-speed-panel', a, 'zh-Hans')).data;
    assert.match(zh.turnCap, /^100 tok · 2 次/);
    await assert.rejects(f.usage(host, a, 'speed-invalid:0', { outputTokens: -1 }), /Invalid usage outputTokens/);
    assert.equal((await f.request(host, 'status')).registeredLlmStream, true);
    host = await f.restart(host);
    const restored = (await f.panel(host, 'tok-speed-panel', a)).data;
    assert.deepEqual(restored.recentRows, []);
    assert.equal(restored.foot, 'Waiting for output…');
    assert.deepEqual(await f.usage(host, a, 'speed-a:1', { outputTokens: 11 }), { accepted: true });
    assert.match((await f.panel(host, 'tok-speed-panel', a)).data.turnCap, /^11 tok · 1 calls/);
    f.report.result = { sessionA: { calls: 2, outputTokens: 100 }, sessionB: { calls: 1, outputTokens: 7 },
      deduplicated: true, restartClearsHistory: true, textDeltaTimingOrThroughputVerified: false };
    await f.finish(host);
  });

test('peak usage folds scoped metadata into model and peak/off-peak estimates and returns real copy effects',
  { skip: !available(specs.peak) }, async t => {
    const f = await fixture(t, 'peak', 6);
    let host = f.host;
    const a = 'meter-peak-a', b = 'meter-peak-b';
    assert.equal((await f.panel(host, 'dspanel', a)).data.tokens, '0');
    assert.equal((await f.panel(host, 'dspanel', b)).data.tokens, '0');
    effects(await f.invoke(host, 'dspanel', 'copy', a), [{ type: 'toast', text: 'No usage yet' }]);
    const call1 = { inputTokens: 1000000, cacheReadTokens: 500000, cacheWriteTokens: 100000, outputTokens: 200000 };
    assert.deepEqual(await f.usage(host, a, 'peak-a:0', call1), { accepted: true });
    assert.deepEqual(await f.usage(host, a, 'peak-a:1',
      { inputTokens: 200000, cacheReadTokens: 100000, outputTokens: 100000 }, 'meter-flash', offAt), { accepted: true });
    assert.deepEqual(await f.usage(host, a, 'peak-second:0',
      { inputTokens: 100000, cacheReadTokens: 100000, cacheWriteTokens: 100000, outputTokens: 100000 }, 'meter-pro'), { accepted: true });
    assert.deepEqual(await f.usage(host, b, 'peak-b:0',
      { inputTokens: 10, cacheReadTokens: 20, cacheWriteTokens: 30, outputTokens: 40 }, 'meter-pro', offAt), { accepted: true });
    const dataB = (await f.panel(host, 'dspanel', b)).data;
    assert.equal(dataB.tokens, '100');
    assert.equal(dataB.cost, '¥0.0007');
    assert.equal(dataB.cacheHit, '33%');
    const data = (await f.panel(host, 'dspanel', a)).data;
    assert.equal(data.tokens, '2.6M');
    assert.equal(data.cost, '¥8.95');
    assert.equal(data.cacheHit, '32%');
    assert.deepEqual(data.breakdown, [['uncached input', '1,300,000'], ['cache read', '700,000'],
      ['cache write', '200,000'], ['output', '400,000']]);
    assert.deepEqual(data.modelRows, [['meter-pro', '400K', '¥4.53'], ['meter-flash', '2.2M', '¥4.42']]);
    assert.deepEqual(data.tiers, [['peak tokens', '2.2M'], ['off-peak tokens', '400K'], ['billed requests', '3'], ['cache saving', '¥1.95']]);
    assert.equal(data.balance, '—');
    assert.equal(data.contextText, 'waiting for a request');
    assert.equal(data.contextPct, 0);
    const copied = await f.invoke(host, 'dspanel', 'copy', a);
    assert.deepEqual(copied.issues, []);
    assert.equal(copied.effects.find(effect => effect.type === 'toast').text, 'Copied');
    const text = copied.effects.find(effect => effect.type === 'copy').text;
    assert.match(text, /Cost：¥8\.95 CNY/);
    assert.match(text, /Tokens：2,600,000（in 1,300,000 \/ cache 700,000 \/ out 400,000）/);
    assert.match(text, /Peak \/ off-peak tokens：2,200,000 \/ 400,000/);
    assert.match(text, /Billed requests：3/);
    await f.request(host, 'event', { name: 'turn.completed', data: { sessionId: a, turnId: 'peak-second', reason: 'completed',
      usage: { inputTokens: 1300000, cacheReadTokens: 700000, cacheWriteTokens: 200000, outputTokens: 400000 } } });
    assert.equal((await f.invoke(host, 'dspanel', 'copy', b)).effects.find(effect => effect.type === 'toast').text, 'Copied');
    assert.equal((await f.panel(host, 'dspanel', a)).data.tokens, '2.6M');
    assert.deepEqual(await f.usage(host, a, 'peak-a:0', { inputTokens: 999999999 }), { accepted: false });
    effects(await f.invoke(host, 'dspanel', 'refresh', a), [{ type: 'refresh', id: 'dspanel' }]);
    assert.equal((await f.panel(host, 'dspanel', a)).data.tokens, '2.6M');
    assert.equal((await f.panel(host, 'dspanel', b)).data.tokens, '100');
    host = await f.restart(host);
    assert.equal((await f.panel(host, 'dspanel', a)).data.tokens, '0');
    assert.equal((await f.panel(host, 'dspanel', b)).data.tokens, '0');
    assert.deepEqual(await f.usage(host, a, 'peak-a:0', call1), { accepted: true });
    assert.equal((await f.panel(host, 'dspanel', a)).data.tokens, '1.8M');
    f.report.result = { sessionA: { tokens: 2600000, billedRequests: 3, peakTokens: 2200000,
      offPeakTokens: 400000, estimatedCny: 8.952, cacheSavingCny: 1.948 }, sessionB: { tokens: 100, estimatedCny: 0.000723 },
      copyEffectVerified: true, cumulativeTurnEndNotDoubleCounted: true, balanceServiceAvailable: false, contextWindowInUsageEventsAvailable: false,
      restartClearsUsageHistory: true, originalPriceRuleOnly: true };
    await f.finish(host);
  });

const dateKey = date => date.getFullYear() + '-' + String(date.getMonth() + 1).padStart(2, '0') + '-' + String(date.getDate()).padStart(2, '0');
function charts(view) { return view.children.filter(node => node.type === 'chart'); }

test('local cost renders its original private ledger charts across restart while costMeter remains unavailable',
  { skip: !available(specs.cost) }, async t => {
    let ledgerFile, ledgerRaw;
    const f = await fixture(t, 'cost', 5, ['Unsupported injected services: costMeter'], async (pkg, report) => {
      const today = new Date();
      const days = {};
      for (const [offset, value] of [[0, { costCny: 2.123456, cost: 999 }], [1, { cost: 2 }],
        [6, { costCny: 0.004321 }], [8, { costCny: 19.999 }], [29, { costCny: 7.777 }], [30, { costCny: 500 }]]) {
        days[dateKey(new Date(today.getFullYear(), today.getMonth(), today.getDate() - offset))] = value;
      }
      ledgerRaw = JSON.stringify({ config: { currency: 'CNY', symbol: '¥', exchangeRate: 7.3 }, days });
      ledgerFile = join(pkg, '.maple-data', '.dsh', 'storages', 'cost-meter', 'ledger.json');
      await mkdir(join(ledgerFile, '..'), { recursive: true });
      await writeFile(ledgerFile, ledgerRaw);
      report.ledgerFixture = { kind: 'synthetic-plugin-private-ledger', anchorDate: dateKey(today), sha256: sha256(ledgerRaw) };
    });
    let host = f.host;
    const a = 'meter-cost-a', b = 'meter-cost-b';
    const initial = await f.panel(host, 'detail', a);
    assert.equal(initial.data, null);
    const initialCharts = charts(initial.view);
    assert.equal(initialCharts.length, 2);
    const [week, month] = initialCharts;
    assert.equal(week.caption, 'Last 7 days');
    assert.equal(week.unit, '¥');
    assert.deepEqual(week.series[0].values, [0.0043, 0, 0, 0, 0, 14.6, 2.1235]);
    assert.equal(month.caption, 'Last 30 days');
    assert.equal(month.series[0].values.length, 30);
    assert.equal(month.series[0].values[0], 7.78);
    assert.equal(month.series[0].values[21], 20);
    assert.equal(month.series[0].values[28], 14.6);
    assert.equal(month.series[0].values[29], 2.12);
    assert.equal(month.series[0].values.includes(500), false);
    assert.equal((await f.feed(host, 'cost', a)).data, null);
    assert.equal((await f.feed(host, 'cost', b)).data, null);
    effects(await f.request(host, 'invoke', { surface: 'composer.actions', id: 'open', scope: scope(a), locale: 'en' }),
      [{ type: 'open', page: 'panel:detail' }]);
    effects(await f.request(host, 'invoke', { surface: 'composer.strip', id: 'cost', scope: scope(a), locale: 'en' }),
      [{ type: 'open', page: 'panel:install' }]);
    const install = await f.panel(host, 'install', a);
    assert.equal(install.view.children.at(-1).items[0].action, 'install');
    effects(await f.invoke(host, 'install', 'cancel', a), []);
    await f.request(host, 'event', { name: 'turn.started', data: { sessionId: a, turnId: 'cost-turn' } });
    assert.deepEqual(await f.usage(host, a, 'cost-turn:0', { inputTokens: 3, outputTokens: 4 }), { accepted: true });
    await f.request(host, 'event', { name: 'turn.completed', data: { sessionId: a, turnId: 'cost-turn', reason: 'completed' } });
    assert.equal((await f.feed(host, 'cost', a)).data, null);
    assert.equal((await f.feed(host, 'cost', b)).data, null);
    assert.equal(await readFile(ledgerFile, 'utf8'), ledgerRaw);
    host = await f.restart(host);
    const restored = await f.panel(host, 'detail', a);
    assert.deepEqual(charts(restored.view), initialCharts);
    assert.equal(restored.data, null);
    assert.equal(await readFile(ledgerFile, 'utf8'), ledgerRaw);
    f.report.result = { privateLedgerReadVerified: true, sevenDayChart: week.series[0].values,
      thirtyDayChart: month.series[0].values, persistedLedgerSha256: sha256(ledgerRaw),
      ledgerSurvivesRestart: true, costMeterServiceAvailable: false, costMeterAmountsVerified: false,
      installActionExecuted: false, polledStripAfterTurn: null };
    await f.finish(host);
  });

test('model dial reads explicit scoped routes and windows while keeping sliders read-only and compaction effect-only',
  { skip: !available(specs.dial) }, async t => {
    const f = await fixture(t, 'dial', 6);
    let host = f.host;
    const a = 'meter-dial-a', b = 'meter-dial-b', c = 'meter-dial-history-only';
    const route = (sessionId, provider, id, contextWindow) => ({ sessionId, model: { provider, id, contextWindow } });
    const routeA = route(a, 'dial-provider-a', 'dial-model-a', 307200);
    const routeB = route(b, 'dial-provider-b', 'dial-model-b', 614400);
    const nextModel = route(a, routeA.model.provider, 'dial-model-a-next', 1048576);
    const nextProvider = route(a, 'dial-provider-next', nextModel.model.id, 614400);
    const show = (sessionId, hostContext, locale = 'en') => f.request(host, 'view', {
      id: 'dial', scope: scope(sessionId), locale, ...(hostContext !== undefined && { hostContext }),
    });
    const action = (id, sessionId, value) => f.request(host, 'invoke', {
      surface: 'panel', id: 'dial', action: id, scope: scope(sessionId), locale: 'en',
      ...(value !== undefined && { value }),
    });
    const sliders = node => [
      ...(node.type === 'slider' ? [node] : []), ...(node.children ?? []).flatMap(sliders),
    ];
    const empty = reply => {
      assert.deepEqual(reply.data, { hasModel: false });
      assert.equal(reply.view.children[0].title, 'No model selected');
    };
    const selected = (reply, metadata, ctxLevel, ctxValue) => {
      assert.equal(reply.view.children[0].text, metadata.model.provider + ' · ' + metadata.model.id);
      assert.deepEqual(reply.data, { hasModel: true, ctxLevel, ctxValue,
        ctxNote: 'This provider fixes its context window', effortIndex: 0, effortMax: 1,
        effortName: '—', effortNote: 'This model exposes no levels' });
      assert.deepEqual(sliders(reply.view).map(({ bind, readOnly }) => [bind, readOnly]),
        [['data.ctxLevel', true], ['data.effortIndex', true]]);
    };
    empty(await show(a));
    assert.deepEqual((await show(a, undefined, 'zh-Hans')).data, { hasModel: false });
    effects(await f.request(host, 'invoke', { surface: 'composer.actions', id: 'open-dial', scope: scope(a), locale: 'en' }),
      [{ type: 'open', page: 'panel:dial' }]);

    selected(await show(a, routeA), routeA, 0, '300K');
    selected(await show(b, routeB), routeB, 1, '600K');
    selected(await show(a), routeA, 0, '300K');
    empty(await show());
    empty(await show(c));
    assert.deepEqual(await f.usage(host, a, 'dial-other-route:0', { inputTokens: 2, outputTokens: 3 }, 'meter-pro'),
      { accepted: true });
    assert.deepEqual(await f.usage(host, c, 'dial-history-only:0', { inputTokens: 4, outputTokens: 5 }, 'meter-pro'),
      { accepted: true });
    selected(await show(a), routeA, 0, '300K');
    selected(await show(b), routeB, 1, '600K');
    empty(await show(c));

    selected(await show(a, nextModel), nextModel, 2, '1M');
    selected(await show(b), routeB, 1, '600K');
    selected(await show(a, nextProvider), nextProvider, 1, '600K');
    selected(await show(a, routeA), routeA, 0, '300K');
    effects(await action('ctx', a, { bind: 'data.ctxLevel', value: 2 }), [
      { type: 'toast', text: 'This provider’s window is fixed' },
      { type: 'patch', id: 'dial', data: { ctxLevel: 0, ctxValue: '300K' } },
    ]);
    effects(await action('effort', a, { bind: 'data.effortIndex', value: 1 }),
      [{ type: 'toast', text: 'That level is unavailable' }]);
    selected(await show(a), routeA, 0, '300K');
    effects(await action('compact', a), [
      { type: 'toast', text: 'Compacting context' }, { type: 'command', name: 'compact' },
    ]);
    selected(await show(a), routeA, 0, '300K');

    // The unmodified package caches successful metadata by route for 60 seconds.
    const resizedA = route(a, routeA.model.provider, routeA.model.id, 1048576);
    const cachedResize = await show(a, resizedA);
    selected(cachedResize, resizedA, 2, '1M');
    const smallerB = route(b, routeA.model.provider, routeA.model.id, 307200);
    selected(await show(b, smallerB), smallerB, 0, '300K');
    selected(await show(a), resizedA, 2, '1M');
    effects(await action('ctx', a, { bind: 'data.ctxLevel', value: 0 }), [
      { type: 'toast', text: 'This provider’s window is fixed' },
      { type: 'patch', id: 'dial', data: { ctxLevel: 2, ctxValue: '1M' } },
    ]);
    selected(await show(b), smallerB, 0, '300K');
    selected(await show(b, routeB), routeB, 1, '600K');
    empty(await show(a, { sessionId: a, model: { id: routeA.model.id, contextWindow: 307200 } }));
    empty(await show(a, { sessionId: a, model: { provider: routeA.model.provider, id: routeA.model.id } }));
    empty(await show(a, { sessionId: a }));
    empty(await show(a, { sessionId: a, lastModelRequest: { provider: 'meter-provider', model: 'meter-pro' } }));
    empty(await show(undefined, route('', 'dial-global-provider', 'dial-global-model', 1048576)));
    selected(await show(b), routeB, 1, '600K');
    for (const action of ['ctx', 'effort', 'compact']) {
      effects(await f.request(host, 'invoke', { surface: 'panel', id: 'dial', action, scope: scope(a), locale: 'en',
        ...(action !== 'compact' && { value: { bind: action === 'ctx' ? 'data.ctxLevel' : 'data.effortIndex', value: 1 } }) }),
        [{ type: 'toast', text: 'Open a chat first' }]);
    }
    host = await f.restart(host);
    empty(await show(a));
    empty(await show(b));
    empty(await show());
    selected(await show(a, resizedA), resizedA, 2, '1M');
    selected(await show(b, routeB), routeB, 1, '600K');
    selected(await show(a), resizedA, 2, '1M');
    effects(await action('ctx', a, { bind: 'data.ctxLevel', value: 0 }), [
      { type: 'toast', text: 'This provider’s window is fixed' },
      { type: 'patch', id: 'dial', data: { ctxLevel: 2, ctxValue: '1M' } },
    ]);
    f.report.result = { agentModelCurrentAvailable: true, scopedRoutesVerified: [routeA, routeB, nextModel, nextProvider],
      sessionIsolationVerified: true, windowsVerified: [307200, 614400, 1048576],
      missingProviderHasNoSelection: true, missingWindowHasNoSelection: true, globalHasNoSelection: true,
      clearedContextHasNoSelection: true, usageHistoryDoesNotSelectRoute: true, lastRequestDoesNotSelectRoute: true,
      readOnlySlidersVerified: ['data.ctxLevel', 'data.effortIndex'], rejectedWritesVerified: ['ctx', 'effort'],
      compactEffects: [{ type: 'toast', text: 'Compacting context' }, { type: 'command', name: 'compact' }],
      modelSelectionWrittenByPlugin: false, providerSettingsWritten: false, compactionExecuted: false,
      restartClearsSessionMetadata: true, resuppliedRouteRestoresWindow: true,
      sameRouteWindowChange: { supplied: 1048576, renderedBeforeRestart: cachedResize.data.ctxValue,
        renderedAfterRestart: '1M', staleWithinOriginalInfoCache: false, originalCacheTtlMs: 60000 },
      declaredEngineRange: '>=0.2.1-rc.2 <0.3.0-0', fullPackageCompatibilityClaimed: false };
    await f.finish(host);
  });
