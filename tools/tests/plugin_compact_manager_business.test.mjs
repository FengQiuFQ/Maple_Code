import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { createInterface } from 'node:readline';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { compactManagerLabelDefaults, compactManagerLoadHook } from '../../app/src/main/assets/plugin_host/compat-compact-manager.mjs';
import { available, businessEnv, open, originalHashes, preload, sha256 } from './plugin_business_helpers.mjs';

const archive = ['dsh-compact-manager-1.0.6.tgz',
  'sha512-yqBdUfys6gXtqae7eRfMQAVHMRE/3lYxx8O3UAT0+aX2EHijusJ04NTP+80HpaBAh60mTvIOoqPCBuO+55QdLA=='];
const record = { package: archive, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false, networkInvoked: false, modelInvoked: false, pluginSubprocessInvoked: false };
const nodes = value => value && typeof value === 'object' ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = value => value.effects.find(effect => effect.type === 'toast')?.text;
const resources = {};

test('compact manager resources align across three locales and Chinese fallback matches the Android resource', async () => {
  for (const locale of ['values', 'values-b+zh+Hans', 'values-b+zh+Hant']) {
    const source = await readFile(new URL('../../app/src/main/res/' + locale + '/strings_maple_plugin_compact.xml', import.meta.url), 'utf8');
    const body = source.match(/<string-array name="maple_plugin_compact_labels">([\s\S]*?)<\/string-array>/)?.[1];
    assert.ok(body, locale);
    assert.doesNotMatch(body, /(?<!\\)'|&(?!amp;|lt;|gt;|quot;|apos;)/, 'Android text must escape apostrophes and XML entities');
    const labels = [...body.matchAll(/<item>([^<]*)<\/item>/g)].map(match => match[1]
      .replaceAll('&amp;', '&').replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&quot;', '"').replaceAll('&apos;', "'"));
    const entries = labels.map(item => [item.slice(0, item.indexOf('=')), item.slice(item.indexOf('=') + 1)]);
    assert.equal(new Set(entries.map(([key]) => key)).size, entries.length, locale);
    const words = Object.fromEntries(entries);
    assert.deepEqual(Object.keys(words).toSorted(), Object.keys(compactManagerLabelDefaults).toSorted(), locale);
    assert.ok(entries.every(([key, value]) => key && value), locale);
    resources[locale] = { labels, words };
  }
  assert.deepEqual(resources['values-b+zh+Hans'].words, compactManagerLabelDefaults);
  assert.ok(Object.values(resources.values.words).every(value => !/\p{Script=Han}/u.test(value)));
  record.localization = { locales: Object.keys(resources), keyCount: Object.keys(compactManagerLabelDefaults).length,
    keysAligned: true, fallbackEqualsSimplifiedChineseResource: true, xmlAndAndroidEscapesChecked: true };
});

async function verifyEnglishHost(t, pkg, workspaceRoot) {
  const host = fileURLToPath(new URL('../../app/src/main/assets/plugin_host/host.mjs', import.meta.url));
  const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
    '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + workspaceRoot, '--allow-fs-write=' + workspaceRoot,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href, host, pkg, workspaceRoot],
  { cwd: pkg, env: businessEnv(pkg), stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
  const pending = new Map();
  let serial = 0, stderr = '', closing;
  child.stderr.on('data', data => { stderr += data; });
  const exit = new Promise(resolve => child.once('exit', code => {
    for (const item of pending.values()) { clearTimeout(item.timer); item.reject(Error('English host exited ' + code + ': ' + stderr)); }
    pending.clear();
    resolve(code);
  }));
  const close = () => closing ??= (async () => { child.stdin.end(); assert.equal(await exit, 0, stderr); })();
  t.after(close);
  createInterface({ input: child.stdout }).on('line', line => {
    const response = JSON.parse(line), item = pending.get(response.id);
    if (!item) return;
    clearTimeout(item.timer); pending.delete(response.id);
    record.transcript.push({ locale: 'en', op: item.op, params: item.params,
      ...(response.error ? { error: response.error } : { result: response.result }) });
    if (response.error) item.reject(Error(response.error)); else item.resolve(response.result);
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const timer = setTimeout(() => { pending.delete(id); reject(Error('English ' + op + ' timed out: ' + stderr)); }, 10000);
    pending.set(id, { op, params, timer, resolve, reject });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  try {
  const words = resources.values.words;
  const init = await request('init', { compactLabels: resources.values.labels });
  record.starts.push(init);
  assert.equal(init.native.state, 'ok');
  assert.deepEqual(init.issues, ['Web client contributions require the original web host']);
  assert.equal(init.commands[0].description, words.command_description);
  const sessionId = 'compact-english-fixture';
  const panel = hostContext => request('view', { id: 'compact-panel', surface: 'panels', scope: { sessionId },
    locale: 'en', ...(hostContext && { hostContext }) });
  const initial = await panel();
  assert.equal(initial.data.execution.reason, words.manual);
  assert.equal(initial.view.children[0].text, words.manual);
  assert.equal(initial.view.children[1].text, words.waiting);
  for (const node of nodes(initial.view).filter(node => node.bind?.startsWith('data.config.'))) {
    const key = node.bind.slice('data.config.'.length);
    assert.equal(node.label, words[key]);
    for (const option of node.options ?? []) assert.equal(option.label, words['option_' + key + '_' + option.value]);
  }
  assert.equal(nodes(initial.view).find(node => node.type === 'form').submitLabel, words.save);
  assert.equal(nodes(initial.view).find(node => node.type === 'collapsible').title, words.rules_title);
  assert.ok(nodes(initial.view).some(node => node.action === 'model' && node.label === '模型压缩'), 'the original native strings stay intact');
  const measured = await panel({ sessionId, contextTokens: 140000,
    model: { provider: 'fixture', id: 'english-model', contextWindow: 200000 } });
  assert.deepEqual(measured.view.children[1].items, [
    [words.context_label, '140000 tokens'], [words.window_label, 200000], [words.preview_label, '130000 tokens'],
    [words.reserved_label, words.reserved_unknown], [words.events_label, '0 (latest 128 events)'],
  ]);
  const unknown = await panel({ sessionId, contextTokens: 99, model: { id: 'unknown-window' } });
  assert.equal(unknown.view.children[1].items[2][1], words.threshold_no_window);
  const action = async (action, value) => {
    await delay(270);
    return request('invoke', { id: 'compact-panel', surface: 'panel', scope: { sessionId }, locale: 'en',
      action, userGesture: true, ...(value && { value }) });
  };
  assert.equal(toast(await action('rules-save', { values: { 'data.config.enabled': false } })), words.saved);
  assert.equal(toast(await action('rules-save', { values: { 'data.config.engine': 'invalid' } })), Array.from(words.error_engine).slice(0, 40).join(''));
  const invalid = await panel();
  assert.equal(invalid.data.settingsError, words.error_engine);
  assert.ok(nodes(invalid.view).some(node => node.type === 'callout' && node.text === words.error_engine));
  assert.equal(toast(await action('fold')), Array.from(words.status_unavailable).slice(0, 40).join(''));
  assert.equal((await panel()).data.execution.applied, false);
  Object.assign(record.localization, { englishHostInitializationVerified: true, translatedSettingsAndOptions: true,
    translatedStatusAndErrors: true, translatedThresholdPreview: true, originalNativeStringsPreserved: true });
  } finally {
    await close();
  }
}

test.after(async () => {
  if (!process.env.MAPLE_COMPACT_MANAGER_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_COMPACT_MANAGER_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_COMPACT_MANAGER_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
});

test('fixed compact manager keeps its original panel, persists original rules and previews real shared context without claiming a compaction',
  { skip: !available(archive), timeout: 35_000 }, async t => {
    const first = await open(t, archive, async pkg => {
      record.originals = await originalHashes(pkg);
      assert.equal(record.originals['lib/index.js'], '3912c3e1af08dcafb83a781cf35e37832ba8814d8b664b225e71b42dbe0d1145');
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      const hook = await compactManagerLoadHook(pkg, manifest);
      assert.equal(typeof hook, 'function');
      for (const change of [{ name: 'fixture' }, { version: '1.0.7' }, { type: 'commonjs' },
        { main: './lib/index.js' }, { exports: { '.': './other.js' } }]) {
        assert.equal(await compactManagerLoadHook(pkg, { ...manifest, ...change }), undefined);
      }
      const url = pathToFileURL(join(pkg, manifest.main)).href;
      const source = await readFile(join(pkg, manifest.main), 'utf8');
      const original = { format: 'module', source };
      const derived = hook(url, {}, () => original);
      assert.notEqual(derived, original);
      assert.match(derived.source, /import \{ attachNative \} from "\.\/native.js"/);
      assert.match(derived.source, /import \{ resolveThreshold \} from "\.\/threshold.js"/);
      assert.ok(derived.source.includes(source.slice(source.indexOf('export function parseCommand('), source.indexOf('export function apply('))));
      const controller = await readFile(join(pkg, 'lib/controller.js'), 'utf8');
      assert.ok(derived.source.includes(controller.slice(controller.indexOf('  chooseFor(config, explicit) {'), controller.indexOf('\n  configured('))));
      assert.doesNotMatch(derived.source, /new Controller|requestAndWait|PressureMeter|shapeCurrentTurnIngress|webServer|probeModel/);
      for (const target of [url + '?fixture', url + '#fixture', url + '.copy']) assert.equal(hook(target, {}, () => original), original);
      for (const altered of [{ ...original, source: source + '\n' }, { ...original, format: 'commonjs' },
        { ...original, source: null }]) assert.equal(hook(url, {}, () => altered), altered);
      record.pinning = { exactManifestPathAndDigest: true, supportingModulesVerifiedBeforeActivation: true,
        derivedSourceSha256: sha256(derived.source), originalNativeFileUsedIntact: true,
        originalConfigAndThresholdUsedIntact: true, originalCommandGrammarAndEnginePolicy: true };
    }, ['Web client contributions require the original web host'], {
      offlineImports: true,
      modelCall() { assert.fail('Compaction must never request model inference'); },
    });
    let active = first;
    const a = 'compact-fixture-a', b = 'compact-fixture-b';
    const start = () => {
      const init = active.init;
      record.starts.push(init);
      assert.equal(init.native.state, 'ok');
      assert.deepEqual(init.tools, []);
      assert.deepEqual(init.commands.map(item => item.name), ['compact-manager']);
      assert.equal(init.registeredSessionEvents, true);
      assert.equal(init.registeredLlmStream, false);
      assert.equal(init.registeredPreStep, false);
      assert.equal(init.native.contributes.panels.find(item => item.id === 'compact-panel').ready, true);
      assert.equal(init.native.contributes['composer.actions'].find(item => item.id === 'compact').ready, true);
    };
    const request = async (op, params = {}) => {
      try {
        const result = await active.request(op, params);
        record.transcript.push({ op, params, result });
        if (result.issues) assert.deepEqual(result.issues, []);
        return result;
      } catch (error) {
        record.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const context = (sessionId, contextTokens, contextWindow = 200000) => ({ sessionId, contextTokens,
      model: { provider: 'compact-provider', id: 'compact-' + sessionId, contextWindow } });
    const view = (sessionId, hostContext) => request('view', { id: 'compact-panel', surface: 'panels',
      scope: sessionId ? { sessionId } : {}, ...(hostContext && { hostContext }) });
    const invoke = async (action, value, sessionId = a) => {
      await delay(270);
      const result = await request('invoke', { id: 'compact-panel', surface: 'panel', action,
        scope: sessionId ? { sessionId } : {}, userGesture: true, ...(value && { value }) });
      await delay(270); // Preserve the native feed/invocation rate limits.
      return result;
    };
    const save = patch => invoke('rules-save', { values: Object.fromEntries(Object.entries(patch).map(([key, value]) => ['data.config.' + key, value])) });
    const usage = (sessionId, id, counts) => request('event', { name: 'llm.usage', data: {
      sessionId, llm: { id, provider: 'compact-provider', model: 'compact-' + sessionId, usage: counts },
    } });
    const command = (args, sessionId = a) => request('command', { name: 'compact-manager', args, sessionId });
    start();
    const global = await view();
    assert.equal(global.data.context ?? null, null);
    assert.equal(global.data.threshold.known, false);
    assert.equal(global.data.threshold.reason, 'no-window');
    assert.equal(global.data.execution.available, false);
    assert.equal(global.data.config.thresholdRatio, 0.8);
    assert.equal(global.data.config.confirmFold, true);
    assert.equal(global.data.engine, 'ledger');
    assert.equal(Object.keys(global.data.config).length, 21);
    const fields = nodes(global.view).filter(node => node.bind?.startsWith('data.config.'));
    assert.deepEqual(fields.map(node => node.bind.slice('data.config.'.length)).toSorted(), Object.keys(global.data.config).toSorted());
    assert.deepEqual(nodes(global.view).flatMap(node => node.items ?? []).filter(item => item.action).map(item => item.action), ['model', 'fold']);
    assert.deepEqual((await request('invoke', { id: 'compact', surface: 'composer.actions', scope: { sessionId: a },
      userGesture: true })).effects, [{ type: 'open', page: 'panel:compact-panel' }]);

    let reportA = (await view(a, context(a, 140000))).data;
    assert.deepEqual(reportA.context, { source: 'host-context', usedTokens: 140000, contextWindow: 200000 });
    assert.equal(reportA.threshold.thresholdTokens, 134464);
    assert.equal(reportA.threshold.cappedBy, 'headroom');
    assert.equal(reportA.threshold.wouldTrigger, true);
    assert.equal(reportA.threshold.previewOnly, true);
    assert.equal(reportA.threshold.reservedTokensKnown, false);
    assert.equal(reportA.events.count, 0);
    assert.equal((await view(b, context(b, 20, 1000000))).data.threshold.wouldTrigger, false);
    const unknown = (await view('compact-capacity-unknown', { sessionId: 'compact-capacity-unknown', contextTokens: 77,
      model: { id: 'unknown-window' } })).data;
    assert.equal(unknown.context.usedTokens, 77);
    assert.equal(unknown.context.contextWindow ?? null, null);
    assert.equal(unknown.threshold.known, false);
    assert.equal(unknown.threshold.wouldTrigger ?? null, null);

    assert.deepEqual(await usage(a, 'compact-a:0', { inputTokens: 1000000, outputTokens: 40 }), { accepted: true });
    assert.deepEqual(await usage(a, 'compact-a:1', { inputTokens: 200, cacheReadTokens: 30, outputTokens: 10 }), { accepted: true });
    assert.deepEqual(await usage(b, 'compact-b:0', { inputTokens: 5, outputTokens: 2 }), { accepted: true });
    reportA = (await view(a)).data;
    assert.equal(reportA.context.usedTokens, 140000, 'reported context is independent of cumulative usage');
    assert.equal(reportA.events.count, 5);
    assert.deepEqual(reportA.events.usage, { inputTokens: 200, cacheReadTokens: 30, outputTokens: 10 });
    assert.equal(reportA.events.request.model, 'compact-' + a);
    assert.equal((await view(b)).data.events.count, 3);
    assert.deepEqual(await usage(a, 'compact-a:1', { inputTokens: 99999999 }), { accepted: false });
    assert.equal((await view(a)).data.events.count, 5);

    const edited = { enabled: false, mode: 'direct', provider: 'compact-provider', model: 'configured-model',
      reasoningEffort: 'high', fallbackProvider: 'compact-provider', fallbackModel: 'fallback-model',
      fallbackReasoningEffort: 'low', rescueAfterFailures: 3, thresholdOverride: false, thresholdRatio: 0.65,
      headroomTokens: 30720, retainRatio: 0.1, ingress: false, snapImages: true, imagePixelBudget: 900000,
      minSnapTokens: 4000, savingsRatio: 0.75, confirmFold: false, replaceDefault: false, engine: 'saviour' };
    assert.match(toast(await save(edited)), /规则已保存/);
    const saved = (await view(a)).data;
    assert.deepEqual(saved.config, edited);
    assert.equal(saved.engine, 'saviour');
    assert.equal(saved.threshold.thresholdTokens, 130000);
    assert.equal(saved.threshold.cappedBy, 'ratio');
    assert.equal(saved.threshold.retainTokens, 20000);
    assert.equal(saved.execution.applied, false);
    assert.match(toast(await save({ thresholdRatio: 1 })), /at most|less than|0\.95/);
    assert.match(toast(await save({ engine: 'imaginary' })), /有效的压缩引擎/);
    assert.match(toast(await save({ provider: '' })), /同时填写/);
    assert.match(toast(await save({ enabled: 'true' })), /字段无效/);
    assert.match(toast(await save({ unrelated: 1 })), /字段无效/);
    assert.match((await view(a)).data.settingsError, /字段无效/);
    assert.deepEqual((await view(a)).data.config, edited);
    await save({ replaceDefault: true });
    assert.equal((await view(a)).data.engine, 'ledger', 'upstream replaceDefault overrides configured engine');
    await save({ replaceDefault: false });

    const before = (await view(a)).data;
    const manual = [{ type: 'command', name: 'compact' }];
    assert.deepEqual((await invoke('model')).effects, manual);
    assert.equal((await view(a)).data.done, false, 'dispatch is not a completed compaction');
    for (const args of ['', 'auto', 'saviour']) assert.deepEqual((await command(args)).effects, manual);
    assert.equal(toast(await invoke('model', undefined, '')), compactManagerLabelDefaults.no_session);
    await assert.rejects(command('saviour', ''), /要压缩的对话/);
    const result = await invoke('fold');
    assert.equal(result.deferred, true);
    assert.equal(toast(result), compactManagerLabelDefaults.status_unavailable);
    const panel = await view(a);
    assert.equal(panel.data.running ?? null, null);
    assert.equal(panel.data.done, true);
    assert.equal(panel.data.execution.applied, false);
    assert.equal(panel.data.context.usedTokens, before.context.usedTokens);
    assert.equal(panel.data.events.count, before.events.count);
    assert.equal(nodes(panel.view).some(node => node.type === 'progress'), false, 'no fabricated before/after measurement');
    assert.ok(nodes(panel.view).some(node => node.type === 'callout' && node.tone === 'bad' && node.text.includes('会话账本')));
    const status = JSON.parse((await command('status')).text);
    assert.deepEqual(status.config, edited);
    assert.deepEqual(status.context, before.context);
    assert.equal(status.execution.applied, false);
    await assert.rejects(command('mechanical'), /会话账本/);
    await assert.rejects(command('ledger'), /会话账本/);
    await assert.rejects(command('unknown'), /用法：/);
    assert.equal((await view(b)).data.context.usedTokens, 20);

    await active.close();
    active = await first.restart();
    start();
    const restored = (await view(a)).data;
    assert.deepEqual(restored.config, edited);
    assert.equal(restored.engine, 'saviour');
    assert.equal(restored.context ?? null, null);
    assert.equal(restored.events.count, 0);
    assert.equal(restored.done, false);
    assert.equal(restored.execution.applied, false);
    assert.equal((await view(a, context(a, 900000, 1000000))).data.threshold.thresholdTokens, 650000);
    assert.equal((await view(a)).data.context.usedTokens, 900000);
    await active.close();
    await verifyEnglishHost(t, first.pkg, dirname(first.workspace));
    for (const [file, hash] of Object.entries(record.originals)) assert.equal(sha256(await readFile(join(first.pkg, file))), hash, file);
    record.originalFilesUnchanged = true;
    record.sandboxCloseChecksPassed = true;
    record.result = { originalPanelAndComposerAction: true, originalConfigFields: Object.keys(edited).length,
      rulesSavedAndRestoredByPluginSettings: true, originalThresholdResolverAndEngineSelection: true,
      contextSource: 'host-reported-contextPressure', usageNotUsedAsContextPressure: true,
      sessionIsolation: true, duplicateUsageIgnored: true, eventHistoryClearedOnRestart: true,
      thresholdsArePreviews: true, outputReservationUnavailableAndDisclosed: true,
      writableSessionLedgerAvailable: false, manualModelCommandDispatched: true,
      modelCompactionPerformed: false, mechanicalFoldPerformed: false,
      automaticRulesAppliedToRuntime: false, fullPackageCompatibilityClaimed: false };
    record.verified = true;
  });
