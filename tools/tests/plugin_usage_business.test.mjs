import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const specs = {
  model: ['dsh-go-model-cost-1.0.0.tgz', 'sha512-J6We8rhx2p+WfUC1woecv0LqdqIcPHteCt2byZ4wRiRn0cY29UsH9p+gO3gZUWNYC2OgGM51rLhi9JIUFkywqQ=='],
  money: ['dsh-go-money-meter-0.1.9.tgz', 'sha512-CSfoq5y5VQte5dWLkjnS9IHyY7+1dMhFwVyX++3itoeEPiUgNbDTONqIOZUZbdgiRDMjtaNDgnKiymC87afe+Q=='],
  dock: ['dsh-usage-dock-1.0.0.tgz', 'sha512-6Rba9sRzcgNElHg4vK7QSHJDEbjVqz27qYQSNl5yrZHmE5gdF2DIZPoA3eeSDGDM6gY8i4zdAzfDOB16t51GrQ=='],
  weekly: ['dsh-weekly-goal-0.8.11.tgz', 'sha512-oHWf/fwdvaN3LEQ9bkhMGx8/ubPYFvyiwdfOo1WOis6M637V5fa40VPn5y+VcBG5Ateimbf1I/I/fmTU7DMpMw=='],
};
const issues = {
  model: [], money: [],
  dock: ['Unsupported host service: credentials', 'Unsupported injected services: webServer',
    'Web client contributions require the original web host'],
  weekly: ['Unsupported injected services: webServer', 'Web client contributions require the original web host'],
};
const finalIssues = {
  ...issues,
  dock: [...issues.dock, 'Unsupported host service: configEditor'],
  weekly: [...issues.weekly, 'Unsupported host service: web'],
};
const reports = {};
const scope = sessionId => sessionId ? { sessionId } : {};
const context = sessionId => ({ sessionId, model: {
  provider: 'usage-fixture', id: 'deepseek-flash', contextWindow: 307200,
} });
test.after(async () => {
  const directory = process.env.MAPLE_USAGE_EVIDENCE_DIR;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'report.json'), JSON.stringify({
    scope: 'fixed-original-offline-usage-and-native-persistence', packages: reports,
  }, null, 2) + '\n');
});

async function fixture(t, key, count, prepare) {
  const report = reports[key] = { package: specs[key], starts: [], transcript: [], verified: false };
  const host = await open(t, specs[key], async pkg => {
    report.originals = await originalHashes(pkg);
    assert.equal(Object.keys(report.originals).length, count);
    report.dependencies = stageLocked(pkg);
    assert.deepEqual(report.dependencies, { roots: {}, closure: {} });
    await prepare?.(pkg, report);
  }, issues[key], { offlineImports: true });
  report.starts.push(host.init);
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
  const panel = (active, id, sessionId) => request(active, 'view', {
    id, scope: scope(sessionId), locale: 'en', ...(sessionId && { hostContext: context(sessionId) }),
  });
  const invoke = (active, id, action, sessionId, value) => request(active, 'invoke', {
    surface: 'panel', id, action, scope: scope(sessionId), locale: 'en', ...(value !== undefined && { value }),
  });
  const feed = (active, surface, id, sessionId, turnId) => request(active, 'feed', {
    surface, id, scope: { ...scope(sessionId), ...(turnId && { turnId }) }, locale: 'en',
  });
  const usage = (active, sessionId, id, counts, model = 'deepseek-flash') => request(active, 'event', {
    name: 'llm.usage', data: { sessionId, llm: { id, provider: 'usage-fixture', model, usage: counts } },
  });
  const lifecycle = (active, name, sessionId, turnId, extra = {}) => request(active, 'event', {
    name, data: { sessionId, turnId, ...extra },
  });
  const restart = async active => {
    await active.close();
    const next = await host.restart();
    report.starts.push(next.init);
    return next;
  };
  const finish = async active => {
    report.status = await request(active, 'status');
    assert.deepEqual(report.status.issues.toSorted(), finalIssues[key].toSorted());
    await active.close();
    for (const [file, hash] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(host.pkg, file))), hash, file);
    report.originalFilesUnchanged = true;
    report.sandboxCloseChecksPassed = true;
    report.verified = true;
  };
  return { host, report, request, panel, invoke, feed, usage, lifecycle, restart, finish };
}
function effects(reply, expected) {
  assert.deepEqual(reply.issues, []);
  assert.deepEqual(reply.effects, expected);
}
function tree(node) { return [node, ...(node.children ?? []).flatMap(tree)]; }
async function eventually(read, ready) {
  for (let i = 0; i < 80; i++) {
    const value = await read();
    if (ready(value)) return value;
    await delay(25);
  }
  assert.fail('Expected private plugin state did not settle within two seconds');
}
const closeNumber = (actual, expected) => assert.ok(Math.abs(actual - expected) < 1e-9, `${actual} != ${expected}`);

test('model cost records token-only calls as unreported and restores separate original private ledger amounts',
  { skip: !available(specs.model) }, async t => {
    const seeded = 'usage-model-saved', a = 'usage-model-a', b = 'usage-model-b', turn = 'model-turn-a';
    let ledgerFile;
    const f = await fixture(t, 'model', 7, async (pkg, report) => {
      const entry = { reported: 1.25, estimated: 0.5, hasReported: true, hasEstimated: true,
        unknownCalls: 0, calls: 2, inputTokens: 100, outputTokens: 50, currency: 'USD', mixed: false, updatedAt: 1 };
      const ledger = { version: 1, sessions: { [seeded]: { turns: { 1: entry }, updatedAt: 1 } } };
      ledgerFile = join(pkg, '.maple-data/.dsh/storages/dsh-go-model-cost/ledger.json');
      await mkdir(join(ledgerFile, '..'), { recursive: true });
      await writeFile(ledgerFile, JSON.stringify(ledger));
      report.seededLedger = { kind: 'synthetic-plugin-private-ledger', ledger };
    });
    let host = f.host;
    assert.equal((await f.panel(host, 'cost-panel', seeded)).data.total, '≈US$1.75');
    assert.deepEqual((await f.panel(host, 'cost-panel', a)).data.turns, []);
    effects(await f.request(host, 'invoke', { surface: 'session.actions', id: 'cost-open', scope: scope(a), locale: 'en' }),
      [{ type: 'open', page: 'panel:cost-panel' }]);
    await f.lifecycle(host, 'turn.started', a, turn);
    assert.deepEqual(await f.usage(host, a, turn + ':0', { inputTokens: 10, outputTokens: 20 }), { accepted: true });
    assert.deepEqual(await f.usage(host, a, turn + ':1', { inputTokens: 30, outputTokens: 40 }), { accepted: true });
    assert.deepEqual(await f.usage(host, b, 'model-turn-b:0', { inputTokens: 3, outputTokens: 4 }), { accepted: true });
    assert.deepEqual(await f.usage(host, a, turn + ':1', { outputTokens: 999999 }), { accepted: false });
    await f.lifecycle(host, 'turn.completed', a, turn, { reason: 'completed', usage: { inputTokens: 40, outputTokens: 60 } });
    const panelA = (await f.panel(host, 'cost-panel', a)).data;
    assert.equal(panelA.total, 'Not reported');
    assert.deepEqual(panelA.turns, [{ title: 'Turn 1', subtitle: '2 calls · 2 not reported', trailing: 'Unknown', tone: 'muted' }]);
    assert.match((await f.panel(host, 'cost-panel', b)).data.turns[0].subtitle, /^1 call · 1 not reported$/);
    assert.deepEqual((await f.feed(host, 'turn.note', 'cost', a, turn)).data,
      { [turn]: { text: '費用未回傳', tone: 'muted' } });
    const saved = await eventually(async () => JSON.parse(await readFile(ledgerFile, 'utf8')),
      data => data.sessions[a]?.turns?.['1']?.calls === 2 && data.sessions[b]?.turns?.['1']?.calls === 1);
    assert.equal(saved.sessions[a].turns['1'].inputTokens, 40);
    assert.equal(saved.sessions[a].turns['1'].outputTokens, 60);
    f.report.persistedLedger = saved;
    host = await f.restart(host);
    assert.deepEqual((await f.panel(host, 'cost-panel', a)).data, panelA);
    assert.equal((await f.panel(host, 'cost-panel', seeded)).data.total, '≈US$1.75');
    assert.deepEqual((await f.feed(host, 'turn.note', 'cost', a, turn)).data,
      { [turn]: { text: '費用未回傳', tone: 'muted' } });
    f.report.result = { tokenOnlyCalls: { sessionA: 2, sessionB: 1 }, unknownAmountsNotInvented: true,
      syntheticSavedAmountUsd: 1.75, providerAmountCaptureVerified: false, adapterMutationVerified: false,
      sessionIsolationVerified: true, duplicateUsageIgnored: true, cumulativeTurnNotDoubleCounted: true,
      ledgerAndTurnNotesSurviveRestart: true };
    await f.finish(host);
  });

test('money meter prices real usage with private overrides and restores native settings and its computed ledger',
  { skip: !available(specs.money) }, async t => {
    const f = await fixture(t, 'money', 13);
    let host = f.host;
    const a = 'usage-money-a', b = 'usage-money-b', turnA = 'money-turn-a', turnB = 'money-turn-b';
    const initial = await f.panel(host, 'money', a);
    assert.equal(initial.data.balance, '—');
    assert.equal(initial.data.session, '¥0.00');
    effects(await f.invoke(host, 'money', 'setPrice', a, 'custom'), [
      { type: 'patch', id: 'money', data: { priceSource: 'custom' } },
      { type: 'toast', text: '没有可用的 prices.json，仍按内置价估算' },
    ]);
    const priceTable = { flash: { off: { hit: 2, miss: 3, out: 5 }, peak: { hit: 2, miss: 3, out: 5 } },
      pro: { off: { hit: 7, miss: 11, out: 13 }, peak: { hit: 7, miss: 11, out: 13 } } };
    const priceFile = join(host.home, 'dsh-go/dsh-go-money-meter.prices.json');
    await writeFile(priceFile, JSON.stringify(priceTable));
    const selections = [['setPrice', 'custom', 'priceSource'], ['setMode', 'compact', 'mode'],
      ['setThreshold', '10', 'lowBalance'], ['setDailyBudget', '5', 'dailyBudget'],
      ['setMonthlyBudget', '50', 'monthlyBudget'], ['setTrend', '30', 'trendRange']];
    for (const [action, value, field] of selections) {
      const reply = await f.invoke(host, 'money', action, a, value);
      assert.deepEqual(reply.issues, []);
      assert.equal(reply.effects.find(effect => effect.type === 'patch').data[field], value);
    }
    assert.deepEqual((await f.panel(host, 'prices', a)).view.children[0].rows, [
      ['deepseek-flash', '谷时', '¥2', '¥3', '¥5'], ['deepseek-flash', '峰时', '¥2', '¥3', '¥5'],
      ['deepseek-v4-pro', '谷时', '¥7', '¥11', '¥13'], ['deepseek-v4-pro', '峰时', '¥7', '¥11', '¥13'],
    ]);
    await f.lifecycle(host, 'turn.started', a, turnA);
    assert.deepEqual(await f.usage(host, a, turnA + ':0',
      { inputTokens: 1000000, cacheReadTokens: 500000, cacheWriteTokens: 100000, outputTokens: 200000 }), { accepted: true });
    assert.deepEqual(await f.usage(host, a, turnA + ':1',
      { inputTokens: 200000, cacheReadTokens: 100000, outputTokens: 100000 }), { accepted: true });
    await f.lifecycle(host, 'turn.started', b, turnB);
    assert.deepEqual(await f.usage(host, b, turnB + ':0',
      { inputTokens: 100000, cacheReadTokens: 100000, cacheWriteTokens: 100000, outputTokens: 100000 }, 'deepseek-v4-pro'), { accepted: true });
    assert.deepEqual(await f.usage(host, a, turnA + ':1', { outputTokens: 999999 }), { accepted: false });
    await f.lifecycle(host, 'turn.completed', a, turnA, { reason: 'completed', usage: { inputTokens: 1200000, outputTokens: 300000 } });
    await f.lifecycle(host, 'turn.completed', b, turnB, { reason: 'completed' });
    const dataA = (await f.panel(host, 'money', a)).data, dataB = (await f.panel(host, 'money', b)).data;
    assert.equal(dataA.session, '¥6.50');
    assert.equal(dataB.session, '¥3.80');
    assert.equal(dataA.today, '¥10.30');
    assert.equal(dataA.budgetTone, 'bad');
    assert.equal(dataA.balance, '—');
    assert.equal(dataA.trendValues.length, 30);
    assert.deepEqual((await f.feed(host, 'turn.note', 'money-turn', a, turnA)).data,
      { [turnA]: { text: '¥6.50', tone: 'warn' } });
    assert.deepEqual((await f.feed(host, 'turn.note', 'money-turn', b, turnB)).data,
      { [turnB]: { text: '¥3.80', tone: 'warn' } });
    assert.equal((await f.feed(host, 'composer.strip', 'money-strip', a)).data.tone, 'bad');
    const conversations = (await f.panel(host, 'conversations', a)).data;
    assert.equal(conversations.count, '2');
    const rowB = conversations.items.find(row => row.action.args.sessionId === b);
    effects(await f.invoke(host, 'conversations', rowB.action.id, a, rowB.action.args), [{ type: 'open', page: 'panel:chat-detail' }]);
    assert.equal((await f.panel(host, 'chat-detail', a)).data.cny, '¥3.80');
    await host.close();
    const ledger = JSON.parse(await readFile(join(host.home, 'dsh-go/dsh-go-money-meter.ledger.json'), 'utf8'));
    closeNumber(ledger.totals.cny, 10.3);
    closeNumber(ledger.totals.saved, 1);
    assert.equal(ledger.totals.calls, 3);
    f.report.persistedLedger = ledger;
    f.report.persistedSettings = JSON.parse(await readFile(join(host.home, 'dsh-go/dsh-go-money-meter.settings.json'), 'utf8'));
    host = await f.restart(host);
    const restored = (await f.panel(host, 'money', a)).data;
    for (const [field, value] of Object.entries({ session: '¥6.50', today: '¥10.30', mode: 'compact',
      lowBalance: '10', dailyBudget: '5', monthlyBudget: '50', priceSource: 'custom', trendRange: '7' }))
      assert.equal(restored[field], value, field);
    assert.equal((await f.panel(host, 'money', b)).data.session, '¥3.80');
    f.report.result = { estimatedCny: { sessionA: 6.5, sessionB: 3.8, total: 10.3, cacheSaved: 1 },
      missingCustomPriceFallsBack: true, privatePriceTable: priceTable,
      nativeSelectionsVerified: selections.map(([name]) => name), persistentSettingCount: 5, trendResetsOnRestart: true,
      ledgerSurvivesRestart: true, duplicateUsageIgnored: true, cumulativeTurnNotDoubleCounted: true,
      turnNotesVerified: true, conversationsOpenDetailVerified: true, balanceQueryVerified: false,
      sessionHistoryFilesProvided: false, pricingRule: 'original-package-with-synthetic-local-price-table' };
    await f.finish(host);
  });

test('usage dock saves its native noncredential settings and retains actual empty channel results across restart',
  { skip: !available(specs.dock) }, async t => {
    const f = await fixture(t, 'dock', 33);
    let host = f.host;
    const a = 'usage-dock-a';
    const initial = await f.panel(host, 'settings', a);
    assert.equal(initial.data.form.enabled, true);
    assert.equal(initial.data.codexAccountCurrentLabel, 'Account status unavailable');
    const initialQuota = (await f.panel(host, 'quota', a)).data;
    assert.deepEqual(initialQuota.channels, {});
    assert.deepEqual(initialQuota.customRows, []);
    assert.equal(initialQuota.updated, 'No channels enabled');
    const values = Object.fromEntries(['enabled', 'deepseekEnabled', 'mimoEnabled', 'codexEnabled', 'opencodeGoEnabled']
      .map(field => ['data.form.' + field, false]));
    const saved = await f.invoke(host, 'settings', 'save', a, { values });
    assert.equal(saved.deferred, true);
    effects(saved, [{ type: 'toast', text: 'Saved' }, { type: 'patch', id: 'settings', data: { form: {
      enabled: false, opencodeGoEnabled: false, deepseekEnabled: false, codexEnabled: false, mimoEnabled: false,
    } } }]);
    const focused = await f.invoke(host, 'settings', 'policyToggle', a,
      { bind: 'data.form.policyDeepseekFocus', value: true });
    effects(focused, [{ type: 'refresh', id: 'settings' }]);
    const settings = await f.panel(host, 'settings', a);
    assert.equal(settings.data.form.enabled, false);
    assert.equal(settings.data.form.policyDeepseekFocus, true);
    for (const key of Object.keys(values)) assert.equal(settings.data.form[key.slice('data.form.'.length)], false);
    effects(await f.invoke(host, 'quota', 'refresh', a), [{ type: 'toast', text: 'Refreshing…' }]);
    const quota = (await eventually(() => f.panel(host, 'quota', a),
      reply => reply.data.updated === 'Usage dock is disabled')).data;
    assert.deepEqual(quota.channels, {});
    assert.deepEqual(quota.customRows, []);
    assert.equal(quota.updated, 'Usage dock is disabled');
    effects(await f.invoke(host, 'quota', 'settings', a), [{ type: 'open', page: 'panel:settings' }]);
    await f.usage(host, a, 'dock-turn:0', { inputTokens: 10, outputTokens: 20 });
    assert.deepEqual((await f.panel(host, 'quota', a)).data.channels, {});
    host = await f.restart(host);
    assert.deepEqual((await f.panel(host, 'settings', a)).data.form, settings.data.form);
    const restoredQuota = (await f.panel(host, 'quota', a)).data;
    assert.deepEqual(restoredQuota.channels, {});
    assert.equal(restoredQuota.updated, 'Usage dock is disabled');
    f.report.result = { nativeSaveVerified: true, deferredSaveVerified: true, privateSettingsPersistAcrossRestart: true,
      focusTogglePreservedAcrossRestart: true, builtinChannelsDisabledByNativeForm: true,
      nativeQuotaRefreshVerified: true,
      balancesFabricated: false, credentialServiceAvailable: false, webServerAvailable: false,
      liveQuotaCollectionAvailable: false, localUsageDoesNotInventQuota: true };
    await f.finish(host);
  });

test('weekly goal saves native journal edits, preserves conflicting drafts, and restores disk content after restart',
  { skip: !available(specs.weekly) }, async t => {
    const f = await fixture(t, 'weekly', 15);
    let host = f.host;
    const a = 'usage-weekly-a', b = 'usage-weekly-b', date = '2026-12-23';
    const first = 'Round 43 private journal fixture: draft one.\n';
    const second = 'Round 43 private journal fixture: saved revision two.\n';
    const rejected = 'Round 43 private journal fixture: stale draft kept locally.\n';
    const document = join(host.workspace, '周报', date + '.md');
    const daily = async sessionId => {
      await f.panel(host, 'weekly', sessionId);
      await f.invoke(host, 'weekly', 'module', sessionId, { name: 'daily' });
      await f.panel(host, 'weekly-work', sessionId);
      await f.invoke(host, 'weekly-work', 'date', sessionId, { bind: 'data.date', value: date });
      return f.panel(host, 'weekly-work', sessionId);
    };
    const save = (sessionId, panel, content) => {
      const input = tree(panel.view).find(node => node.type === 'textField' && node.bind === 'data.body');
      assert.ok(input?.onChange?.args?.token);
      return f.invoke(host, 'weekly-work', 'save-day', sessionId,
        { ...input.onChange.args, bind: 'data.body', value: content });
    };
    const editorA = await daily(a);
    assert.equal(editorA.data.body, '');
    const saved = await save(a, editorA, first);
    assert.deepEqual(saved.issues, []);
    assert.equal(await readFile(document, 'utf8'), first);
    await eventually(() => f.panel(host, 'weekly-work', a), reply => reply.data.body === first);
    const staleB = await daily(b);
    assert.equal(staleB.data.body, first);
    await save(a, await f.panel(host, 'weekly-work', a), second);
    assert.equal(await readFile(document, 'utf8'), second);
    await save(b, staleB, rejected);
    const conflict = await eventually(() => f.panel(host, 'weekly-work', b),
      reply => reply.data.body === rejected && /文件有新版本/.test(reply.data.status));
    assert.equal(conflict.data.body, rejected);
    assert.match(conflict.data.status, /文件有新版本/);
    assert.equal(await readFile(document, 'utf8'), second);
    await f.invoke(host, 'weekly-work', 'reload-day', b, { organized: false });
    await eventually(() => f.panel(host, 'weekly-work', b), reply => reply.data.body === second);
    const files = await originalHashes(join(host.workspace, '周报'));
    assert.ok(Object.keys(files).some(file => file.startsWith('.backup/')));
    f.report.privateJournal = { date, content: second, sha256: sha256(second), files };
    host = await f.restart(host);
    const restored = await daily(a);
    assert.equal(restored.data.body, second);
    assert.equal(await readFile(document, 'utf8'), second);
    f.report.result = { manualNativeJournalSaveVerified: true, sharedPrivateWorkspaceReloadVerified: true,
      conflictPreservesDraft: true, conflictDoesNotOverwriteDisk: true, reloadDiskVersionVerified: true,
      originalBackupCreated: true, journalSurvivesRestart: true, modelCalled: false,
      aiReportsVerified: false, webServerAvailable: false };
    await f.finish(host);
  });
