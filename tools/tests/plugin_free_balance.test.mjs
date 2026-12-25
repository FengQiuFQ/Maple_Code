import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { setTimeout } from 'node:timers/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { balanceLoadHook } from '../../app/src/main/assets/plugin_host/compat-balance.mjs';
import { available, open } from './plugin_business_helpers.mjs';

const balance = ['dsh-free-balance-display-0.1.0.tgz',
  'sha512-vy5y7QaXww0itim2Ujz9OE7G0KsEFYnS0n048Xyox0gqP5HMw92piuN78++Q7UIe/5mIZFZPBwaqOG1RCjJtOw=='];
const archive = fileURLToPath(new URL('../../work/dsh-go-audit-233/packages/' + balance[0], import.meta.url));
const sourceHash = 'a399ccb570ae429960fdd13d26c035b7a887eb3f274769c59e124125c7b1c69f';
const manifest = { name: 'dsh-free-balance-display', version: '0.1.0' };
const evidence = new URL('../../work/plugin-dev/audit23/round37/balance/', import.meta.url);
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const missingServices = ['connection', 'credentials', 'deepseekAccount', 'deepseekAuth']
  .map(name => 'Unsupported host service: ' + name).sort();

async function originalSource() {
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), balance[1]);
  const matrix = await readFile(new URL('../../docs/DSH_PLUGIN_MATRIX.csv', import.meta.url), 'utf8');
  assert.ok(matrix.split(/\r?\n/).find(row => row.startsWith('dsh-free-balance-display,0.1.0,'))?.endsWith(',' + balance[1]));
  const extracted = spawnSync('tar', ['-xOf', archive, 'package/lib/index.js'], { encoding: 'utf8' });
  assert.equal(extracted.status, 0, extracted.stderr);
  assert.equal(sha(extracted.stdout), sourceHash);
  return extracted.stdout;
}

const moduleFrom = source => import('data:text/javascript;base64,' +
  Buffer.from(source + '\nexport { fetchAll, buildData };').toString('base64'));
const absent = () => undefined;
const noConnection = async () => { throw Error('connection unavailable'); };

async function hashes(directory) {
  const result = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) result.push(...await hashes(path));
    else result.push([path, sha(await readFile(path))]);
  }
  return result;
}

function unavailable(data, en = true) {
  assert.match(data.summary, en ? /^0\/3 channels readable/ : /^0\/3 个渠道可读/);
  assert.deepEqual(data.items.map(item => item.title),
    [en ? 'DeepSeek account' : 'DeepSeek 账号', 'DeepSeek API', 'Our Free Model']);
  assert.deepEqual(data.items.map(item => item.trailing), ['—', '—', '—']);
  assert.ok(data.items.every(item => item.tone === 'muted'));
  assert.deepEqual(data.items.map(item => item.subtitle), en
    ? ['Account service unavailable', 'No API key', 'Channel query failed: connection unavailable']
    : ['账号服务不可用', '未配置 API Key', '渠道查询失败：connection unavailable']);
  assert.equal(data.checkin, en ? 'Auto check-in: unavailable' : '自动签到：状态不可用');
}

async function ready(p, scope, locale = 'en') {
  let view;
  for (let i = 0; i < 30; i++) {
    view = await p.request('view', { id: 'balances', scope, locale });
    if (view.data?.items?.length === 3) return view;
    await setTimeout(25);
  }
  assert.fail('Balance feed did not emit its completed service-absence snapshot: ' + JSON.stringify(view));
}

test('balance import adaptation only matches the exact package, entry, format and source digest',
  { skip: !available(balance) }, async () => {
    const source = await originalSource();
    const dir = fileURLToPath(new URL('./balance-synthetic-package/', import.meta.url));
    const url = pathToFileURL(join(dir, 'lib/index.js')).href;
    const context = { format: 'module' };
    for (const other of [{ ...manifest, name: 'another-package' }, { ...manifest, version: '0.1.1' }])
      assert.equal(balanceLoadHook(dir, other), undefined);
    const hook = balanceLoadHook(dir, manifest);
    const run = (target, result) => {
      let calls = 0;
      const value = hook(target, context, (nextUrl, nextContext) => {
        calls++;
        assert.equal(nextUrl, target);
        assert.equal(nextContext, context);
        return result;
      });
      assert.equal(calls, 1);
      return value;
    };
    const result = { format: 'module', source, shortCircuit: false };
    const patched = run(url, result);
    assert.notEqual(patched, result);
    assert.equal(patched.source, source.replace('i < results.length;', 'i < results.length - 1;'));
    assert.equal(patched.shortCircuit, false);
    assert.equal(result.source, source);
    assert.equal(run(url, { format: 'module', source: Buffer.from(source) }).source, patched.source);
    for (const target of [url + '?query', url + '#fragment', url.replace('/lib/index.js', '/other/index.js'), url + '.copy'])
      assert.equal(run(target, result), result);
    for (const changed of [
      { format: 'commonjs', source }, { format: 'module', source: null },
      { format: 'module', source: source + '\n// same version, different source\n' },
      { format: 'module', source: patched.source },
    ]) assert.equal(run(url, changed), changed);
  });

test('original balance aggregation reproduces both faults while memory adaptation preserves check-in metadata',
  { skip: !available(balance) }, async () => {
    const source = await originalSource();
    const dir = fileURLToPath(new URL('./balance-synthetic-package/', import.meta.url));
    const adapted = balanceLoadHook(dir, manifest)(pathToFileURL(join(dir, 'lib/index.js')).href,
      {}, () => ({ format: 'module', source })).source;
    const original = await moduleFrom(source);
    const corrected = await moduleFrom(adapted);
    const raw = await original.fetchAll(noConnection, absent, true);
    assert.equal(raw.rows.length, 4);
    assert.equal(raw.rows.at(-1), null);
    assert.throws(() => original.buildData(raw, true, false, '', ''), /null.*name|name.*null/);
    assert.throws(() => raw.rows.filter(row => row.kind === 'ofm' && !row.error), /null.*kind|kind.*null/);
    const fixed = await corrected.fetchAll(noConnection, absent, true);
    unavailable(corrected.buildData(fixed, true, false, '', ''));
    assert.deepEqual(fixed.rows.filter(row => row.kind === 'ofm' && !row.error), []);
    // Pure function input only: no host connection or account service is registered.
    const checkin = { enabled: false, lastDate: '2026-06-02', ranToday: true,
      lastResult: 'synthetic metadata', lastAt: 123, channels: [] };
    const rpc = async method => {
      if (method === 'provider.status') return { statuses: {} };
      if (method === 'usage.autoCheckin') return { autoCheckin: checkin };
      assert.fail('Unexpected pure-function RPC input: ' + method);
    };
    const rawMetadata = await original.fetchAll(rpc, absent, true);
    const rawData = original.buildData(rawMetadata, true, false, '', '');
    assert.equal(rawData.items.length, 3);
    assert.equal(rawData.items.at(-1).title, undefined);
    assert.match(rawData.summary, /^0\/3 channels readable/);
    const fixedMetadata = await corrected.fetchAll(rpc, absent, true);
    const fixedData = corrected.buildData(fixedMetadata, true, false, '', '');
    assert.deepEqual(fixedMetadata.checkin, checkin);
    assert.equal(fixedData.items.length, 2);
    assert.ok(fixedData.items.every(row => typeof row.title === 'string'));
    assert.match(fixedData.summary, /^0\/2 channels readable/);
    assert.equal(fixedData.checkin, 'Auto check-in: off · today synthetic metadata');
  });

test('original archive with compatibility adaptation keeps balance actions usable through missing services and restart',
  { skip: !available(balance) }, async t => {
    let originals;
    const p = await open(t, balance, async pkg => { originals = await hashes(pkg); }, [], { offlineImports: true });
    assert.equal(sha(await readFile(join(p.pkg, 'lib/index.js'))), sourceHash);
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands, []);
    assert.equal(p.init.native.state, 'ok');
    assert.equal(p.init.native.contributes.panels.find(panel => panel.id === 'balances').ready, true);
    const composer = await p.request('invoke', { id: 'balance', surface: 'composer.actions',
      scope: {}, locale: 'en', userGesture: true });
    assert.deepEqual(composer.issues, []);
    assert.deepEqual(composer.effects, [{ type: 'open', page: 'panel:balances' }]);
    const global = await ready(p, {});
    assert.equal(global.live, true);
    assert.deepEqual(global.issues, []);
    unavailable(global.data);
    const scope = { sessionId: 'balance-synthetic' };
    const session = await ready(p, scope);
    unavailable(session.data);
    const action = (name, locale = 'en') => p.request('invoke', { id: 'balances', surface: 'panel',
      action: name, scope, locale, userGesture: true });
    const refresh = await action('refresh');
    assert.deepEqual(refresh.issues, []);
    assert.equal(refresh.deferred, true);
    unavailable(refresh.effects.find(effect => effect.type === 'patch').data);
    const claim = await action('claim');
    assert.deepEqual(claim.issues, []);
    assert.equal(claim.deferred, true);
    const claimData = claim.effects.find(effect => effect.type === 'patch').data;
    unavailable(claimData);
    assert.match(claimData.claim, /Nothing to claim today$/);
    assert.deepEqual(claim.effects.filter(effect => effect.type === 'toast'),
      [{ type: 'toast', text: 'Nothing to claim today' }]);
    const localized = await action('refresh', 'zh-Hans');
    unavailable(localized.effects.find(effect => effect.type === 'patch').data, false);
    const status = await p.request('status');
    assert.equal(status.native.state, 'ok');
    assert.deepEqual(status.issues.sort(), missingServices);
    await p.close();
    const restarted = await p.restart();
    const restored = await ready(restarted, {});
    unavailable(restored.data);
    assert.equal(restored.data.claim, '', 'the original check-in summary is memory-only');
    await restarted.close();
    for (const [path, hash] of originals) assert.equal(sha(await readFile(path)), hash, path);
    await mkdir(evidence, { recursive: true });
    await writeFile(new URL('adapted-host.json', evidence), JSON.stringify({
      mode: 'Exact import-memory adaptation; original archive and extracted package files unchanged',
      spec: balance, sourceSha256: sourceHash, originalFiles: originals.length,
      hostSha256: sha(await readFile(new URL('../../app/src/main/assets/plugin_host/host.mjs', import.meta.url))),
      adapterSha256: sha(await readFile(new URL('../../app/src/main/assets/plugin_host/compat-balance.mjs', import.meta.url))),
      init: p.init, composer, global, session, refresh, claim, localized, status, restarted: restored,
      limits: ['No account, key, provider or connection service was registered',
        'No real balance or check-in was queried', 'Claim follows the original empty-target branch',
        'All network I/O and child processes were blocked by the existing offline harness'],
    }, null, 2) + '\n');
    t.diagnostic('The compatibility hook only changed imported source in memory; every original package file still matches its initial SHA256.');
  });
