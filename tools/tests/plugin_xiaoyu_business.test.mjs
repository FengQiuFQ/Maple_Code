import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, stat, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { xiaoyuLoadHook } from '../../app/src/main/assets/plugin_host/compat-xiaoyu.mjs';
import { available, businessEnv, open, originalHashes, preload, sha256, stageLocked } from './plugin_business_helpers.mjs';

const archive = ['dsh-xiaoyu-go-1.0.1.tgz',
  'sha512-fC+YlKJ8nG983ormb7GBqi8o6swua2fy2zTDrXN4mUYkpcfaZRUXHH7o160F0/g0s4uvsf0xxdWNwFhv2vDPpg=='];
const digest = 'f47e2c303a6fac51fcc45d90094caa8299f2edd6602fc6709a7d346eaf57a02f';
const hookUrl = new URL('../../app/src/main/assets/plugin_host/compat-xiaoyu.mjs', import.meta.url);
const record = { package: archive, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false };
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const nodes = value => value && typeof value === 'object' ? [value, ...Object.values(value).flatMap(nodes)] : [];

test.after(async () => {
  if (!process.env.MAPLE_XIAOYU_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_XIAOYU_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_XIAOYU_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
});

function checkHook(pkg, manifest, source) {
  const hook = xiaoyuLoadHook(pkg, manifest);
  const url = pathToFileURL(join(pkg, 'lib/index.js')).href;
  const original = { format: 'module', source };
  const run = (target = url, value = original) => hook(target, {}, () => value);
  const derived = run();
  assert.notEqual(derived, original);
  assert.match(derived.source, /mount\(ctx, null, null\)/);
  assert.match(derived.source, /export const inject = \[\]/);
  assert.doesNotMatch(derived.source, /await import\('@deepseek-ai\/dsh-llm'\)/);
  // The original cloud and stream business bodies remain intact. Neither is
  // reached without the actual inference service, which this host lacks.
  const start = source.indexOf('  if (engine) {');
  assert.ok(derived.source.includes(source.slice(start, source.indexOf("\n  ctx.inject(['dshGo']", start))));
  for (const variation of [{ name: 'fixture' }, { version: '1.0.2' }, { main: 'lib/index.js' },
    { exports: { '.': './other.js' } }]) assert.equal(xiaoyuLoadHook(pkg, { ...manifest, ...variation }), undefined);
  for (const target of [url + '?fixture', url + '#fixture', url + '.copy']) assert.equal(run(target), original);
  for (const value of [{ format: 'commonjs', source }, { format: 'module', source: null },
    { format: 'module', source: source + '\n' }]) assert.equal(run(url, value), value);
  assert.equal(run(url, { format: 'module', source: Buffer.from(source) }).source, derived.source);
  return { exactManifestPathAndDigest: true, derivedSourceSha256: sha256(derived.source),
    originalRequestReplacementBodyPreservedButNotActivated: true };
}

function checkDisposal(pkg) {
  // Execute the genuine, pinned package under Node permissions and the existing
  // offline preload. The registration harness calls the original feed callbacks
  // directly so their returned disposers can be checked independently of polling.
  const script = `
    import assert from 'node:assert/strict';
    import { readFileSync } from 'node:fs';
    import { registerHooks } from 'node:module';
    import { join } from 'node:path';
    import { pathToFileURL } from 'node:url';
    import { xiaoyuLoadHook } from ${JSON.stringify(hookUrl.href)};
    const pkg = ${JSON.stringify(pkg)};
    const manifest = JSON.parse(readFileSync(join(pkg, 'package.json'), 'utf8'));
    registerHooks({ load: xiaoyuLoadHook(pkg, manifest) });
    const { apply } = await import(pathToFileURL(join(pkg, 'lib/index.js')).href);
    const events = new Map(), owned = [], registrations = {};
    const go = {
      on(id, callback) { registrations[id] = callback; },
      strip(id, callback) { registrations[id] = callback; },
      panel(id, definition) { registrations[id] = definition; },
    };
    await apply({
      on(name, callback) {
        events.set(name, callback);
        const off = () => events.delete(name);
        owned.push(off);
        return off;
      },
      inject(keys, callback) { assert.deepEqual(keys, ['dshGo']); callback({ dshGo: go }); },
    });
    assert.deepEqual([...events.keys()], ['session/event']);
    const scopes = { a: { sessionId: 'private-a' }, b: { sessionId: 'private-b' } };
    const output = { aStrip: [], aPanel: [], bStrip: [], bPanel: [], global: [] };
    const caps = { locale: 'en' };
    const offAStrip = registrations.status(scopes.a, value => output.aStrip.push(value), caps);
    const offAPanel = registrations.prompts.data(scopes.a, value => output.aPanel.push(value), caps);
    const offBStrip = registrations.status(scopes.b, value => output.bStrip.push(value), caps);
    const offBPanel = registrations.prompts.data(scopes.b, value => output.bPanel.push(value), caps);
    const offGlobal = registrations.status({}, value => output.global.push(value), caps);
    assert.deepEqual(output.global, [null]);
    const emit = (scope, model, type = 'request/context') => events.get('session/event')?.(
      { id: scope.sessionId }, { type, data: { model } });
    emit(scopes.a, 'MODEL-A');
    assert.equal(output.aPanel.at(-1).model, 'Last model: model-a');
    assert.equal(output.aStrip.length, 2);
    assert.equal(output.bStrip.length, 1);
    assert.equal(output.bPanel.length, 1);
    offAStrip();
    emit(scopes.a, 'MODEL-A-2');
    assert.equal(output.aStrip.length, 2);
    assert.equal(output.aPanel.at(-1).model, 'Last model: model-a-2');
    offAPanel();
    const stopped = JSON.stringify(output);
    emit(scopes.a, 'MODEL-A-CLOSED');
    assert.equal(JSON.stringify(output), stopped);
    emit(scopes.b, 'MODEL-B');
    assert.equal(output.bPanel.at(-1).model, 'Last model: model-b');
    assert.equal(output.aPanel.length, 3);
    const enabled = registrations.prompts.actions.enable(scopes.b, caps);
    assert.deepEqual(enabled, { toast: 'Prompt replacement is not connected' });
    assert.equal(output.bStrip.at(-1).tone, 'warn');
    assert.equal(output.bPanel.at(-1).model, 'Last model: model-b');
    assert.deepEqual(registrations.prompts.actions.disable(scopes.b, caps), { toast: 'Xiaoyu off' });
    assert.deepEqual(output.bStrip.at(-1), { text: 'Xiaoyu · Off', tone: 'muted' });
    assert.equal(output.bPanel.at(-1).model, 'Last model: model-b');
    const beforeIgnored = JSON.stringify(output);
    emit(scopes.b, 'IGNORED', 'assistant/message');
    assert.equal(JSON.stringify(output), beforeIgnored);
    offBStrip(); offBPanel(); offGlobal();
    for (const off of owned) off();
    assert.equal(events.size, 0);
    const closed = JSON.stringify(output);
    emit(scopes.b, 'AFTER-DISPOSE');
    assert.equal(JSON.stringify(output), closed);
    process.stdout.write(JSON.stringify({ originalFeedDisposersVerified: true,
      sessionIsolationVerified: true, contextDisposalRemovesObserver: true,
      modelSurvivesDisable: true, noInferenceServiceSupplied: true }));
  `;
  const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + pkg,
    '--allow-fs-read=' + dirname(fileURLToPath(hookUrl)), '--allow-fs-read=' + preload,
    '--import', pathToFileURL(preload).href, '--input-type=module', '--eval', script],
  { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

test('fixed Xiaoyu keeps original native feeds, observes received model metadata and reports its unconnected switch',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    const first = await open(t, archive, async pkg => {
      record.originals = await originalHashes(pkg);
      assert.equal(Object.keys(record.originals).length, 8);
      assert.equal(record.originals['lib/index.js'], digest);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      record.pinning = checkHook(pkg, manifest, await readFile(join(pkg, 'lib/index.js'), 'utf8'));
      record.dependencies = stageLocked(pkg);
      assert.deepEqual(record.dependencies, { roots: {}, closure: {} });
      record.feedDisposal = checkDisposal(pkg);
    }, [], { offlineImports: true, modelCall() { assert.fail('No model request may be made'); } });
    let active = first;
    const a = 'xiaoyu-private-a', b = 'xiaoyu-private-b';
    const start = () => {
      const init = active.init;
      record.starts.push(init);
      assert.equal(init.native.state, 'ok');
      assert.deepEqual(init.issues, []);
      assert.deepEqual(init.tools, []);
      assert.deepEqual(init.commands, []);
      assert.equal(init.registeredSessionEvents, true);
      assert.equal(init.registeredLlmStream, false);
      assert.equal(init.native.contributes.panels.find(item => item.id === 'prompts').ready, true);
    };
    const request = async (op, params = {}) => {
      const result = await active.request(op, params);
      record.transcript.push({ op, params, result });
      return result;
    };
    const panel = (sessionId, locale = 'en') => request('view', { id: 'prompts', surface: 'panels', locale,
      scope: sessionId ? { sessionId } : {} });
    const strip = (sessionId, locale = 'en') => request('feed', { id: 'status', surface: 'composer.strip', locale,
      scope: sessionId ? { sessionId } : {} });
    const invoke = async (sessionId, action, locale = 'en') => {
      await delay(260);
      const result = await request('invoke', { id: action === 'toggle' ? 'toggle' : 'prompts',
        surface: action === 'toggle' ? 'composer.actions' : 'panel',
        ...(action === 'toggle' ? {} : { action }), scope: sessionId ? { sessionId } : {}, locale, userGesture: true });
      await delay(260); // Native feeds flush at the unchanged limit of four updates per second.
      return result;
    };
    const usage = (sessionId, id, model) => request('event', { name: 'llm.usage', data: {
      sessionId, llm: { id, model, provider: 'xiaoyu-fixture', usage: { inputTokens: 2, outputTokens: 1 } },
    } });
    const off = { text: 'Xiaoyu · Off', tone: 'muted' };
    start();
    assert.deepEqual((await strip(a)).data, off);
    assert.deepEqual((await strip(b)).data, off);
    assert.equal((await strip()).data, null);
    const initial = await panel(a);
    assert.deepEqual(initial.data, { status: off.text, model: 'Last model: None yet' });
    assert.deepEqual(nodes(initial.view).flatMap(node => node.items ?? []).filter(item => item.action)
      .map(item => item.action), ['enable', 'disable']);
    assert.equal(nodes((await panel()).view).some(node => node.type === 'actions'), false);
    assert.equal(toast(await invoke(undefined, 'enable')), 'Open a chat first');
    assert.equal(toast(await invoke(a, 'enable')), 'Prompt replacement is not connected');
    assert.deepEqual((await strip(a)).data, { text: 'Xiaoyu · Not connected', tone: 'warn' });
    assert.deepEqual((await strip(b)).data, off);
    assert.equal((await panel(a)).data.model, 'Last model: None yet');
    assert.deepEqual(await usage(a, 'xiaoyu-a:0', 'MODEL-A'), { accepted: true });
    assert.equal((await panel(a)).data.model, 'Last model: model-a');
    assert.equal((await panel(b)).data.model, 'Last model: None yet');
    assert.deepEqual(await usage(b, 'xiaoyu-b:0', 'MODEL-B'), { accepted: true });
    assert.equal((await panel(b)).data.model, 'Last model: model-b');
    assert.equal((await panel(a)).data.model, 'Last model: model-a');
    assert.equal(toast(await invoke(a, 'disable')), 'Xiaoyu off');
    assert.deepEqual((await strip(a)).data, off);
    assert.equal((await panel(a)).data.model, 'Last model: model-a');
    assert.equal(toast(await invoke(a, 'toggle')), 'Prompt replacement is not connected');
    assert.equal(toast(await invoke(a, 'toggle')), 'Prompt replacement is not connected');
    assert.deepEqual(await usage(a, 'xiaoyu-a:0', 'DUPLICATE-MUST-NOT-APPEAR'), { accepted: false });
    assert.equal((await panel(a)).data.model, 'Last model: model-a');
    assert.equal(toast(await invoke(a, 'enable', 'zh-Hans')), '提示词替换尚未接通');
    assert.equal((await panel(a, 'zh-Hans')).data.status, '小鱼 · 提示词替换未接通');
    assert.equal((await panel(b)).data.model, 'Last model: model-b');
    await active.close();
    active = await first.restart();
    start();
    assert.deepEqual((await strip(a)).data, off);
    assert.deepEqual((await panel(a)).data, { status: off.text, model: 'Last model: None yet' });
    assert.deepEqual((await panel(b)).data, { status: off.text, model: 'Last model: None yet' });
    record.status = await request('status');
    assert.deepEqual(record.status.issues, []);
    assert.equal(record.status.registeredLlmStream, false);
    await active.close();
    for (const [file, hash] of Object.entries(record.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), hash, file);
    await assert.rejects(stat(join(first.home, 'dsh-go/xiaoyu')), { code: 'ENOENT' });
    record.originalFilesUnchanged = true;
    record.result = { nativePanelAndStripAvailable: true, source: 'received-session/event-request/context',
      nativeFeedsAndDisposersPreserved: true, modelMetadataIsReadOnly: true, isolatedBySession: true,
      disableRetainsObservedModel: true, restartClearsObservedModels: true, credentialsRead: false,
      cloudAccountResolved: false, cloudEntitlementClaimed: false, networkInvoked: false,
      pluginSubprocessInvoked: false, inferenceServiceSupplied: false, promptReplacementAvailable: false,
      modelRoutingChanged: false, fullPackageCompatibilityClaimed: false };
    record.sandboxCloseChecksPassed = true;
    record.verified = true;
  });
