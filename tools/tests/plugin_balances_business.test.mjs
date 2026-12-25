import assert from 'node:assert/strict';
import { mkdir, readFile, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const specs = {
  aliyun: ['dsh-go-aliyun-quota-0.1.2.tgz', 'sha512-nEJ5ZPdsCskKdh7XLJp4xEEj0vygWx59sRj6xxfh1yH+a9QCZyvAcR4MP6FllFeN2fFFdntBPfvImNEgcl2DEQ=='],
  api: ['dsh-go-api-balance-0.7.9.tgz', 'sha512-Fekqfv8A0YIK5GOtFI87aFAcOpT6H1+ct5E+W2rdWodXHiUIwx68Ma96zLyQ4yVGxKOMI2Wc+2l7HsG8rUTYIg=='],
  opencode: ['dsh-go-opencode-usage-0.1.0.tgz', 'sha512-VJVxhj47hq199n4kqp6zAh/cGZDwazIsGa52mL7oQoqOjjirbp+jtUVonNmJMSKHO5DLOIRXHpVAlXkggFZS1w=='],
  whale: ['dsh-go-whale-balance-1.0.0.tgz', 'sha512-dAhVSz7gzaHDy/AO08uNr7VX9ml7BMJRJrCKNVHBeDwBaMVPPVdNoDsM0YbiEV49RePL0o1MOrIV9n9FTFN7fA=='],
  pro: ['dsh-go-whale-balance-pro-1.0.0.tgz', 'sha512-VX8tKYYoKnW8b7x9Wjhq0FUSAFzeLRDD/SgbgCgWNlRX775X71QPtohwRM+VaC+wcdci8BPjZCZ7bMbGDBjJXQ=='],
};
const reports = {};
test.after(async () => {
  const directory = process.env.MAPLE_BALANCES_EVIDENCE_DIR;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'report.json'), JSON.stringify({
    scope: 'fixed-original-offline-native-balances-without-credentials', packages: reports,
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
  }, [], { offlineImports: true });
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
  const scope = sessionId => ({ sessionId });
  const panel = (active, id, sessionId = 'balances-private-a') => request(active, 'view', {
    id, scope: scope(sessionId), locale: 'en',
  });
  const invoke = async (active, id, action, value, sessionId = 'balances-private-a') => {
    // Keep the longer form flow below the host's unchanged four-invocations/second limit.
    if (key === 'api') await delay(260);
    return request(active, 'invoke', {
      surface: 'panel', id, action, scope: scope(sessionId), locale: 'en', ...(value !== undefined && { value }),
    });
  };
  const feed = (active, id) => request(active, 'feed', {
    surface: 'composer.strip', id, scope: scope('balances-private-a'), locale: 'en',
  });
  const restart = async active => {
    await active.close();
    const next = await host.restart();
    report.starts.push(next.init);
    return next;
  };
  const finish = async active => {
    report.status = await request(active, 'status');
    assert.deepEqual(report.status.issues, []);
    await active.close();
    for (const [file, hash] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(host.pkg, file))), hash, file);
    report.originalFilesUnchanged = true;
    report.sandboxCloseChecksPassed = true;
    report.verified = true;
  };
  return { host, report, request, panel, invoke, feed, restart, finish };
}
function effects(reply, expected) {
  assert.deepEqual(reply.issues, []);
  assert.deepEqual(reply.effects, expected);
}
function toast(reply, text) {
  assert.deepEqual(reply.issues, []);
  assert.equal(reply.effects.find(effect => effect.type === 'toast')?.text, text);
}
function nodes(value) {
  if (Array.isArray(value)) return value.flatMap(nodes);
  if (!value || typeof value !== 'object') return [];
  return [value, ...Object.values(value).flatMap(nodes)];
}
async function eventually(read, ready) {
  for (let i = 0; i < 80; i++) {
    const result = await read();
    if (ready(result)) return result;
    await delay(25);
  }
  assert.fail('Expected private native state did not settle within two seconds');
}
const absent = path => assert.rejects(stat(path), error => error.code === 'ENOENT');

test('aliyun quota exposes unconfigured native panels and rejects an empty form before verification',
  { skip: !available(specs.aliyun) }, async t => {
    const f = await fixture(t, 'aliyun', 9);
    let host = f.host;
    const quota = (await f.panel(host, 'quota')).data;
    assert.equal(quota.status, 'No AccessKey yet — open “Access key”');
    for (const field of ['usable', 'cash', 'coupon', 'availableCash', 'credit']) assert.equal(quota[field], '—');
    assert.deepEqual(quota.couponRows, []);
    const usage = (await f.panel(host, 'usage')).data;
    assert.equal(usage.monthSpend, '—');
    assert.deepEqual(usage.months.values, []);
    assert.deepEqual(usage.modelRows, []);
    const settings = (await f.panel(host, 'settings')).data;
    assert.equal(settings.status, 'No AccessKey configured');
    assert.deepEqual(settings.form, { ak: '', sk: '' });
    effects(await f.invoke(host, 'settings', 'save', { values: {} }), [{ type: 'toast', text: 'Fill in both ID and Secret' }]);
    for (const id of ['quota', 'usage']) {
      const refreshed = await f.invoke(host, id, 'refresh');
      assert.equal(refreshed.deferred, true);
      toast(refreshed, 'No AccessKey yet — open “Access key”');
      assert.equal(refreshed.effects.find(effect => effect.type === 'patch').data.status, quota.status);
      effects(await f.invoke(host, id, 'open-settings'), [{ type: 'open', page: 'panel:settings' }]);
    }
    effects(await f.invoke(host, 'quota', 'open-usage'), [{ type: 'open', page: 'panel:usage' }]);
    effects(await f.invoke(host, 'usage', 'open-quota'), [{ type: 'open', page: 'panel:quota' }]);
    assert.equal((await f.feed(host, 'strip-quota')).data.text, 'Aliyun: no key');
    await absent(join(host.home, 'dsh-aliyun-quota/config.json'));
    host = await f.restart(host);
    assert.deepEqual((await f.panel(host, 'quota')).data, quota);
    assert.deepEqual((await f.panel(host, 'settings')).data, settings);
    f.report.result = { explicitNoCredentialState: true, emptyFormRejectedBeforeVerification: true,
      deferredRefreshStopsBeforeNetwork: true, nativePanelNavigationVerified: true, credentialFileCreated: false,
      emptyStateSurvivesRestart: true, realBalanceOrBillingQueried: false };
    await f.finish(host);
  });

test('api balance restores private cached results, switches native forms, and persists confirmed deletion without queries',
  { skip: !available(specs.api) }, async t => {
    const a = 'p_cacheaaa', b = 'p_cachebbb';
    let configFile, resultsFile;
    const f = await fixture(t, 'api', 16, async (pkg, report) => {
      const directory = join(pkg, '.maple-data/.dsh/cache/dsh-go-api-balance');
      configFile = join(directory, 'config.json');
      resultsFile = join(directory, 'results.json');
      const provider = { preset: 'custom', url: 'https://balances-fixture.invalid/balance',
        balancePath: 'balance', enriched: true, symbol: 'U', divisor: 100, multiplier: 1, decimals: 2,
        usageFields: [{ label: 'Fixture usage', path: 'usage' }] };
      const config = { v: 1, settings: { refreshOnOpen: false, timeoutMs: 12000 }, providers: [
        { ...provider, id: a, name: 'Private cached fixture', enabled: true },
        { ...provider, id: b, name: 'Private disabled fixture', enabled: false },
      ] };
      const results = { v: 1, results: {
        [a]: { id: a, ok: true, balance: 12345, fetchedAt: 1,
          details: [{ label: 'Fixture count', value: 42, kind: 'count' }],
          usage: [{ label: 'Fixture usage', value: 37 }], extra: [] },
        [b]: { id: b, ok: false, fetchedAt: 1, error: 'Private synthetic cached error' },
      } };
      await mkdir(directory, { recursive: true });
      await writeFile(configFile, JSON.stringify(config));
      await writeFile(resultsFile, JSON.stringify(results));
      report.seed = { kind: 'synthetic-metadata-and-cache-without-secret-fields', config, results };
    });
    let host = f.host;
    const initial = (await eventually(() => f.panel(host, 'balance'), reply => reply.data.cards?.length === 2)).data;
    assert.equal(initial.cards[0].balance, 'U123.45');
    assert.match(initial.cards[0].status, /^OK ·/);
    assert.equal(initial.cards[1].balance, '—');
    assert.equal(initial.cards[1].status, 'Disabled');
    assert.equal(initial.cards[1].error, '');
    const diskBefore = await readFile(configFile, 'utf8');
    await f.invoke(host, 'balance', 'card-menu', { id: a });
    assert.ok(nodes((await f.panel(host, 'balance')).view).some(node => node.title === 'Fixture count' && node.trailing === '42'));
    await f.invoke(host, 'balance', 'card-edit', { id: a });
    const editing = (await f.panel(host, 'balance')).data;
    assert.equal(editing.formOpen, true);
    assert.equal(editing.form.secret, '');
    // The original providerForm marks every existing row as set, even without a secret.
    assert.equal(editing.form.secretSet, true);
    toast(await f.invoke(host, 'balance', 'save', { values: { 'data.form.name': 'Private renamed fixture' } }), '请填密钥/令牌');
    assert.equal(await readFile(configFile, 'utf8'), diskBefore);
    await f.invoke(host, 'balance', 'form-cancel');
    await f.invoke(host, 'balance', 'add');
    const picker = await f.panel(host, 'balance');
    assert.equal(nodes(picker.view).filter(node => node.action?.id === 'choose-template').length, 7);
    await f.invoke(host, 'balance', 'choose-template', { preset: 'newapi' });
    assert.equal((await f.panel(host, 'balance')).data.form.preset, 'newapi');
    await f.invoke(host, 'balance', 'auto-unit', { values: {
      'data.form.name': 'Private unsaved relay', 'data.form.siteBase': 'https://balances-fixture.invalid',
    } });
    const manual = (await f.panel(host, 'balance')).data.form;
    assert.equal(manual.autoUnit, false);
    assert.equal(manual.name, 'Private unsaved relay');
    await f.invoke(host, 'balance', 'preset-change', { value: 'oneapi' });
    const switched = (await f.panel(host, 'balance')).data.form;
    assert.equal(switched.preset, 'oneapi');
    assert.equal(switched.name, manual.name);
    assert.equal(switched.autoUnit, false);
    await f.invoke(host, 'balance', 'form-cancel');
    assert.equal(await readFile(configFile, 'utf8'), diskBefore);
    assert.equal((await f.panel(host, 'balance', 'balances-private-b')).data.formOpen, false);
    await f.invoke(host, 'balance', 'card-delete', { id: a });
    await f.invoke(host, 'balance', 'card-delete-confirm', { id: b });
    assert.equal(await readFile(configFile, 'utf8'), diskBefore);
    await f.invoke(host, 'balance', 'card-delete', { id: b });
    await f.invoke(host, 'balance', 'card-delete-cancel', { id: b });
    assert.equal(await readFile(configFile, 'utf8'), diskBefore);
    await f.invoke(host, 'balance', 'card-delete', { id: b });
    toast(await f.invoke(host, 'balance', 'card-delete-confirm', { id: b }), 'Deleted');
    const savedConfig = JSON.parse(await readFile(configFile, 'utf8'));
    const savedResults = JSON.parse(await readFile(resultsFile, 'utf8'));
    assert.deepEqual(savedConfig.providers.map(row => row.id), [a]);
    assert.equal(savedConfig.settings.refreshOnOpen, false);
    assert.ok(savedConfig.providers.every(row => row.secret === ''));
    assert.deepEqual(Object.keys(savedResults.results), [a]);
    f.report.persistedAfterDeletion = { config: savedConfig, results: savedResults };
    host = await f.restart(host);
    const restored = (await eventually(() => f.panel(host, 'balance'), reply => reply.data.cards?.length === 1)).data;
    assert.equal(restored.cards[0].balance, 'U123.45');
    await f.invoke(host, 'balance', 'card-delete', { id: a });
    toast(await f.invoke(host, 'balance', 'card-delete-confirm', { id: a }), 'Deleted');
    assert.deepEqual(JSON.parse(await readFile(configFile, 'utf8')).providers, []);
    assert.deepEqual(JSON.parse(await readFile(resultsFile, 'utf8')).results, {});
    const empty = await f.panel(host, 'balance');
    assert.deepEqual(empty.data.cards, []);
    assert.ok(nodes(empty.view).some(node => node.type === 'emptyState' && node.title === 'No services yet'));
    const refreshed = await f.invoke(host, 'balance', 'refresh');
    assert.equal(refreshed.deferred, true);
    toast(refreshed, 'No services yet');
    host = await f.restart(host);
    assert.deepEqual((await f.panel(host, 'balance')).data.cards, []);
    f.report.result = { syntheticCachedDisplay: 'U123.45', realBalanceQueried: false, credentialValuesConstructed: false,
      autoRefreshDisabled: true, enabledProviderManualRefreshInvoked: false, disabledCacheHidden: true,
      nativeMenuAndEditVerified: true, emptySecretRejectedBeforeQuery: true, templatePickerCount: 7,
      existingRowSecretSetIsUnconditional: true,
      autoUnitAndPresetSwitchPreserveDraft: true, unsavedDraftDoesNotChangeDisk: true,
      mismatchedDeleteIgnored: true, cancelledDeleteIgnored: true, confirmedDeletePersistsConfigAndCache: true,
      cachedResultSurvivesRestart: true, emptyStateSurvivesRestart: true, emptyRefreshStopsBeforeQuery: true };
    await f.finish(host);
  });

test('opencode usage keeps explicit no-key quota and refresh state across restart',
  { skip: !available(specs.opencode) }, async t => {
    const f = await fixture(t, 'opencode', 5);
    let host = f.host;
    const initial = (await f.panel(host, 'quota-panel')).data;
    assert.equal(initial.note, 'No key found. Add OpenCode Go in Settings › Models');
    for (const field of ['rolling', 'weekly', 'monthly'])
      assert.deepEqual(initial[field], { percent: 0, reset: '—' });
    assert.equal((await f.feed(host, 'quota')).data.text, 'Usage unavailable');
    effects(await f.invoke(host, 'quota-panel', 'refresh'), [{ type: 'refresh', id: 'quota-panel' }]);
    assert.deepEqual((await f.panel(host, 'quota-panel')).data, initial);
    host = await f.restart(host);
    assert.deepEqual((await f.panel(host, 'quota-panel')).data, initial);
    f.report.result = { explicitNoKeyNote: true, emptyRingsDoNotRepresentFetchedQuota: true,
      nativeRefreshVerified: true, emptyStateSurvivesRestart: true, realQuotaQueried: false };
    await f.finish(host);
  });

test('whale balance retains no-key amounts after native refresh and restart',
  { skip: !available(specs.whale) }, async t => {
    const f = await fixture(t, 'whale', 5);
    let host = f.host;
    const initial = (await f.panel(host, 'balance')).data;
    assert.equal(initial.statusText, 'No key');
    for (const field of ['totalText', 'toppedText', 'grantedText', 'currency']) assert.equal(initial[field], '—');
    assert.equal((await f.feed(host, 'whale-strip')).data.text, 'Whale: no API key');
    effects(await f.invoke(host, 'balance', 'refresh'), [{ type: 'toast', text: 'Refreshing balance' }]);
    assert.deepEqual((await f.panel(host, 'balance')).data, initial);
    await absent(join(host.pkg, 'config.json'));
    host = await f.restart(host);
    assert.deepEqual((await f.panel(host, 'balance')).data, initial);
    f.report.result = { explicitNoKeyAmounts: true, nativeRefreshStopsBeforeFetch: true,
      emptyStateSurvivesRestart: true, credentialFileCreated: false, realBalanceQueried: false };
    await f.finish(host);
  });

test('whale pro ignores a synthetic stale ledger without accounts and preserves nonsecret config across restart',
  { skip: !available(specs.pro) }, async t => {
    let configFile, stateFile, configBytes, stateBytes;
    const f = await fixture(t, 'pro', 5, async (pkg, report) => {
      const directory = join(pkg, '.maple-data/.dsh/dsh-go');
      configFile = join(directory, 'whale-balance-pro.json');
      stateFile = join(directory, 'whale-balance-pro-state.json');
      const config = { accounts: [], lowBalance: 9, refreshMinutes: 2 };
      const state = { day: '2000-01-01', baseline: 20, last: 18, dailyUsed: 2, updatedAt: 1 };
      configBytes = JSON.stringify(config);
      stateBytes = JSON.stringify(state);
      await mkdir(directory, { recursive: true });
      await writeFile(configFile, configBytes);
      await writeFile(stateFile, stateBytes);
      report.seed = { kind: 'nonsecret-empty-account-config-and-synthetic-stale-state', config, state };
    });
    let host = f.host;
    const check = async () => {
      const data = (await f.panel(host, 'balance-pro')).data;
      assert.equal(data.statusText, 'No key');
      assert.equal(data.totalText, '—');
      assert.equal(data.dailyText, '—');
      assert.equal(data.countText, '0');
      assert.equal(data.accountsText, '');
      assert.equal(data.thresholdText, '—');
      assert.equal(await readFile(configFile, 'utf8'), configBytes);
      assert.equal(await readFile(stateFile, 'utf8'), stateBytes);
    };
    await check();
    assert.equal((await f.feed(host, 'whale-pro-strip')).data.text, 'Whale Pro: no key');
    effects(await f.invoke(host, 'balance-pro', 'refresh'), [{ type: 'toast', text: 'Refreshing…' }]);
    await check();
    host = await f.restart(host);
    await check();
    f.report.result = { explicitNoAccountState: true, syntheticStaleStateNotShownAsBalance: true,
      noAccountRefreshLeavesLedgerUntouched: true, nonsecretConfigSurvivesRestart: true,
      emptyStateSurvivesRestart: true, realBalanceQueried: false, spendLedgerUpdateVerified: false };
    await f.finish(host);
  });
