import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { cp, mkdir, mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { PluginLoader, parsePatch, jsonSchema, publicConfig } from '../../app/src/main/assets/plugin_host/loader.mjs';
import { purgeLoadHook } from '../../app/src/main/assets/plugin_host/compat-purge.mjs';
import { NativeAdapter } from '../../app/src/main/assets/plugin_host/native-adapter.mjs';
import { SessionContext } from '../../app/src/main/assets/plugin_host/session-context.mjs';
import { UsageEvents } from '../../app/src/main/assets/plugin_host/usage-events.mjs';
import { eventSequence, registerSessionViews } from '../../app/src/main/assets/plugin_host/session-views.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const host = resolve(here, '../../app/src/main/assets/plugin_host/host.mjs');
const fixtures = join(here, 'plugin_host-fixtures');

async function open(t, name, config = {}, init = {}) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-plugin-host-'));
  const pkg = join(dir, 'package');
  if (name === 'context') await writeFile(join(dir, 'outside.txt'), 'private');
  await cp(join(fixtures, name), pkg, { recursive: true });
  const process = spawn(globalThis.process.execPath, ['--permission', '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg, host, pkg], { cwd: pkg, stdio: ['pipe', 'pipe', 'pipe'] });
  const pending = new Map();
  let next = 0, stderr = '';
  process.stderr.on('data', data => { stderr += data; });
  createInterface({ input: process.stdout }).on('line', line => {
    let response;
    try { response = JSON.parse(line); } catch { assert.fail('Non-protocol stdout: ' + line); }
    const request = pending.get(response.id);
    if (!request) return;
    pending.delete(response.id);
    clearTimeout(request.timer);
    if (response.error) request.reject(Error(response.error));
    else request.resolve(response.result);
  });
  const exit = new Promise(resolve => process.once('exit', resolve));
  process.once('exit', code => {
    for (const request of pending.values()) { clearTimeout(request.timer); request.reject(Error(`host exited ${code}: ${stderr}`)); }
    pending.clear();
  });
  const send = (op, params = {}, timeout = 10000) => {
    const id = ++next;
    const promise = new Promise((resolve, reject) => {
      const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, timeout);
      pending.set(id, { resolve, reject, timer });
      process.stdin.write(JSON.stringify({ id, op, params }) + '\n');
    });
    return { id, promise };
  };
  t.after(async () => { process.stdin.end(); await exit; await rm(dir, { recursive: true, force: true }); });
  const initialized = await send('init', { config, ...init }).promise;
  return { dir: pkg, init: initialized, send, request: (op, params) => send(op, params).promise, stderr: () => stderr };
}

const scope = { sessionId: 'maple-test-session' };

test('engine services reach JSONL with isolated sessions, actual usage and no configuration secrets', async t => {
  const p = await open(t, 'contributions', { token: 'secret-value', credentials: { one: 'secret-value' } });
  assert.equal(p.init.registeredPrompts, 2);
  assert.equal(p.init.registeredSkills, 1);
  assert.equal((await p.request('describe')).registeredSkills, 1);
  assert.equal((await p.request('status')).registeredPrompts, 2);
  assert.equal(p.init.schema.properties.token.writeOnly, true);
  assert.equal(p.init.schema.properties.credentials.writeOnly, true);
  assert.deepEqual(p.init.config, { prefix: 'Fixture', enabled: true });
  assert.ok(!JSON.stringify(p.init).includes('secret-value'));
  const hostContext = { ...scope, workspace: { label: 'Fixture Workspace' } };
  assert.equal(p.init.commands[0].hint, 'on | off');
  const command = args => p.request('command', { name: 'fixture', args, sessionId: scope.sessionId, hostContext });
  assert.equal((await command('  off\nmore')).text, scope.sessionId + ':  off\nmore');
  await assert.rejects(command(' fail'), /fixture error/);
  const read = () => p.request('prompts', { scope, hostContext, toolStep: 3 });
  assert.equal((await read()).sections[0].text, 'Fixture:maple-test-session:3');
  assert.deepEqual((await read()).context, []);
  const llm = { id: 'turn:1', model: 'test', usage: { inputTokens: 120, outputTokens: 4 }, apiKey: 'private' };
  await p.request('event', { name: 'llm.usage', data: { ...scope, llm, text: 'private' }, hostContext });
  await p.request('event', { name: 'agent.toolDone', data: { ...scope, turnId: 'turn', callId: 'call', toolName: 'echo', arguments: 'private' } });
  await p.request('event', { name: 'turn.completed', data: { ...scope, turnId: 'turn', reason: 'completed' } });
  const state = JSON.parse((await read()).context[0].text);
  assert.deepEqual(state.events.map(e => e.type), ['turn/start', 'request/context', 'assistant/message', 'tool/result', 'turn/end']);
  assert.equal(state.events[1].data.model, 'test');
  assert.ok(state.events.every(e => e.data.turn === 1 && e.turn === 'turn'));
  assert.equal(state.events[2].data.step, 1);
  assert.deepEqual(state.events[2].data.usage, llm.usage);
  assert.deepEqual(state.events.at(-1).data.reason, { kind: 'completed' });
  assert.equal(state.event, 'turn/end');
  assert.ok(state.cwd.startsWith(p.dir) && state.cwd.endsWith('Fixture Workspace'));
  assert.ok(!JSON.stringify(state).includes('private'));
  assert.deepEqual((await p.request('prompts', { scope: { sessionId: 'other' } })).context, []);
  const list = (await p.request('skills.list')).skills;
  assert.equal(list[0].name, 'example');
  assert.equal(list[0].content, undefined);
  assert.equal((await p.request('skills.get', { name: 'example' })).content, 'Example body');
  await assert.rejects(p.request('skills.get', { name: 'missing' }), /Unknown/);
});

test('schema validation keeps the form but never starts an invalid plugin or echoes a rejected secret', async t => {
  const p = await open(t, 'contributions', { token: { invalid: 'secret-input' } });
  assert.equal(p.init.schema.properties.token.writeOnly, true);
  assert.equal(p.init.registeredPrompts, 0);
  assert.deepEqual(p.init.commands, []);
  assert.ok(p.init.issues.includes('Invalid plugin configuration: token'));
  assert.ok(!JSON.stringify(p.init).includes('secret-input'));
  assert.ok(!p.stderr().includes('secret-input'));
});

test('Purge compatibility edits only the pinned 1.8.24 module bytes', { skip: !process.env.MAPLE_PURGE_ARCHIVE }, async () => {
  const archive = resolve(process.env.MAPLE_PURGE_ARCHIVE);
  assert.equal(createHash('sha256').update(await readFile(archive)).digest('hex'),
    '8d2a5ee76a25b97692bbbf2815fdeef2a2afe0af5ccbe310ab367586cad87b71');
  const read = file => {
    const result = spawnSync('tar', ['-xOf', archive, 'package/' + file]);
    assert.equal(result.status, 0, result.stderr.toString());
    return result.stdout;
  };
  const manifest = JSON.parse(read('package.json'));
  const load = purgeLoadHook(fixtures, manifest);
  assert.equal(purgeLoadHook(fixtures, { ...manifest, version: '1.8.25' }), undefined);
  for (const [file, correction] of [
    ['lib/identity.js', 'if (desc?.configurable === false) return NOOP_DISPOSE;'],
    ['lib/index.js', 'readInstalledVersion: () => updater.localVersion(),'],
  ]) {
    const url = pathToFileURL(join(fixtures, file)).href;
    const source = read(file);
    const original = { format: 'module', source };
    const changed = { format: 'module', source: Buffer.concat([source, Buffer.from(' ')]) };
    assert.ok(load(url, {}, () => original).source.includes(correction));
    assert.equal(load(url, {}, () => changed), changed);
    assert.equal(load(url + '?other', {}, () => original), original);
  }
});

test('market YAML supports inline data and block strings, not executable tags or shared references', () => {
  const patch = parsePatch('- insert:\n  - name: demo\n    config:\n      items: [one, two]\n      defaults: { enabled: true, value: 1 }\n      text: |\n        hello # data\n');
  assert.deepEqual(patch[0].insert[0].config, { items: ['one', 'two'], defaults: { enabled: true, value: 1 }, text: 'hello # data\n' });
  for (const text of ['- insert: &x [one]', '- insert: !!js code', '- insert: { __proto__: bad }', '- insert: { a: 1, a: 2 }']) {
    assert.throws(() => parsePatch(text));
  }
});

test('bundle constants select the local platform and private home without evaluating JS', () => {
  const home = join(tmpdir(), 'private', '.maple-data', '.dsh');
  const patch = parsePatch([
    "bash: !!js process.platform === 'win32'",
    "pwsh: !!js process.platform !== 'win32'",
    "command: !!js process.execPath",
    "dataDir: !!js dshHomePath('dsh-remote-bridge')",
    "quoted: '!!js process.execPath'",
  ].join('\n'), home);
  assert.deepEqual(patch, {
    bash: process.platform === 'win32', pwsh: process.platform !== 'win32',
    command: process.execPath, dataDir: join(home, 'dsh-remote-bridge'), quoted: '!!js process.execPath',
  });
  assert.throws(() => parsePatch("value: !!js dshHomePath('plugin')"), /Unsupported/);
  for (const value of ["dshHomePath('..')", "dshHomePath('outside/data')", "process.env.HOME",
    "process.execPath + ''", "process.platform === 'win32' || true", "process.cwd()"]) {
    assert.throws(() => parsePatch('value: !!js ' + value, home), /Unsupported/);
  }
});

async function until(read, accept) {
  const deadline = Date.now() + 2500;
  let value;
  do { value = await read(); if (accept(value)) return value; await new Promise(resolve => setTimeout(resolve, 25)); } while (Date.now() < deadline);
  assert.fail('Expected state not reached: ' + JSON.stringify(value));
}

test('capabilities reflect native renderers and keep the canvas fallback panel usable', () => {
  const adapter = new NativeAdapter({}, 'test');
  const advertised = adapter.caps().forPlugin();
  assert.equal(advertised.surfaces.length, 25);
  assert.ok(advertised.surfaces.includes('composer.banner'));
  assert.ok(advertised.surfaces.includes('plugin'));
  assert.ok(!advertised.surfaces.includes('canvases'));
  assert.equal(advertised.components.length, 42);
  assert.deepEqual(adapter.caps({ surfaces: [] }).surfaces, []);
  assert.deepEqual(adapter.caps({ surfaces: ['canvases', 'panels', 'plugin'] }).surfaces, ['panels', 'plugin']);
  assert.deepEqual(adapter.caps({ components: ['chart', 'unknown'] }).components, ['chart']);
  const rec = { parsed: { capabilities: ['canvas'], items: {
    panels: [{ id: 'detail' }], canvases: [{ id: 'graph', fallbackPanel: 'detail' }],
  } } };
  const result = adapter.effects({ type: 'open', page: 'canvas:graph' }, rec, { userGesture: true }, {});
  assert.deepEqual(result.effects, [{ type: 'open', page: 'panel:detail' }]);
  const openPanel = params => adapter.effects({ type: 'open', page: 'panel:detail', params }, rec, { userGesture: true }, {});
  assert.deepEqual(openPanel({ tab: 'summary' }).effects, [{ type: 'open', page: 'panel:detail', params: { tab: 'summary' } }]);
  assert.deepEqual(openPanel({ tab: { nested: true } }).effects, []);
});

test('clipboard original npm package executes through native callback and patch', async t => {
  const p = await open(t, 'clipboard');
  assert.equal(p.init.native.contributes['composer.actions'][0].ready, true);
  const invoke = (id, surface, extra) => p.request('invoke', { id, surface, scope, userGesture: true, ...extra });
  const text = '{"标题":"🍁 & B","有效":true}';
  assert.equal((await invoke('clip-tools', 'composer.actions', { context: { clipboard: text } })).effects[0].page, 'panel:clipboard');
  const panel = await p.request('view', { id: 'clipboard', scope });
  assert.equal(panel.data.kind, 'JSON');
  assert.equal(panel.view.children.filter(node => node.type === 'actions').flatMap(node => node.items).length, 7);
  const result = await invoke('clipboard', 'panel', { action: 'json' });
  assert.equal(result.effects.find(effect => effect.type === 'copy').text, JSON.stringify(JSON.parse(text), null, 2));
  const patched = result.effects.find(effect => effect.type === 'patch');
  const changed = await until(() => p.request('feed', { id: 'clipboard', scope }), value => value.rev !== panel.rev);
  assert.equal(changed.data.resultText, patched.data.resultText);
  await invoke('clip-tools', 'composer.actions', { context: { clipboard: 'oops' } });
  assert.match((await invoke('clipboard', 'panel', { action: 'json' })).effects[0].text, /JSON/);
  await assert.rejects(p.request('invoke', { id: 'clip-tools', surface: 'composer.actions', scope, v: 2 }), /protocol/);
  await assert.rejects(p.request('asset', { path: '../../package.json' }), /asset/);
});

test('toolbox original row args, draft context, session actions and scoped notes', async t => {
  const p = await open(t, 'toolbox');
  const panel = await p.request('view', { id: 'picker', scope });
  const row = panel.view.items.find(item => item.action.args.id === 'review');
  const result = await p.request('invoke', { id: 'picker', surface: 'panel', action: row.action.id, value: row.action.args, scope });
  const draft = '🍁 ' + result.effects[0].text;
  const count = await p.request('invoke', { id: 'count', surface: 'composer.tools', context: { draft }, scope });
  assert.equal(count.effects[0].text, `输入框里有 ${[...draft].length} 个字`);
  await p.request('invoke', { id: 'mark', surface: 'session.actions', scope });
  assert.equal((await p.request('view', { id: 'about', scope })).view.children[0].value, '1');
  assert.equal((await p.request('feed', { id: 'turn', scope })).data['1'].text, '第 1 轮');
});

test('workbench original v2 controls submit with state, revisions and explicit v1 negotiation', async t => {
  const p = await open(t, 'workbench');
  assert.equal((await p.request('view', { id: 'workbench', scope, components: [] })).view.v, 1);
  const before = await p.request('view', { id: 'workbench', scope });
  assert.equal(before.view.v, 2);
  const changed = await p.request('invoke', { id: 'workbench', surface: 'panel', scope, action: 'change', value: { bind: 'data.form.level', value: 65 }, userGesture: false });
  assert.equal(changed.effects[0].data.form.level, 65);
  const values = Object.fromEntries(Object.entries(before.data.form).map(([key, value]) => ['data.form.' + key, value]));
  values['data.form.level'] = 65;
  values['data.form.name'] = '  Maple  ';
  const saved = await p.request('invoke', { id: 'workbench', surface: 'panel', scope, action: 'save', value: { values }, userGesture: true });
  assert.equal(saved.effects[0].data.form.name, 'Maple');
  assert.equal(saved.effects[0].data.saves, 1);
  const after = await until(() => p.request('feed', { id: 'workbench', scope }), value => value.data.saves === 1);
  assert.deepEqual(after.data, saved.effects[0].data);
});

test('unchanged styles and album examples load their live v2 views', async t => {
  for (const [pkg, id] of [['styles', 'focus'], ['album', 'album']]) {
    const p = await open(t, pkg);
    const view = await p.request('view', { id, scope });
    assert.equal(view.view.v, 2);
    assert.ok(view.stats.nodes > 5);
  }
});

test('album assets, action arguments and empty state match the native screenshot inputs', async t => {
  const p = await open(t, 'album', {}, { locale: 'zh-Hans' });
  const read = async () => (await p.request('view', { id: 'album', scope })).view;
  const invoke = (action, value) => p.request('invoke', { id: 'album', surface: 'panel', scope, action, value, userGesture: true });
  const fixture = async name => JSON.parse(await readFile(resolve(here, '../../app/src/test/resources/plugins', name + '.json'), 'utf8')).view;
  const view = await read();
  const items = view.children.find(n => n.type === 'gallery').items;
  assert.equal(items.length, 4);
  for (const item of items) {
    const path = item.src.slice('asset:'.length);
    const asset = await p.request('asset', { path });
    assert.equal(asset.mime, 'image/png');
    assert.deepEqual(Buffer.from(asset.data, 'base64'), await readFile(join(fixtures, 'album/assets', path)));
    // Replay the exact bytes offline in Compose, without a live PluginStore in the screenshot test.
    item.src = 'data:' + asset.mime + ';base64,' + asset.data;
  }
  assert.deepEqual(view, await fixture('album'));
  const pick = items[0].action;
  assert.deepEqual((await invoke(pick.id, pick.args)).effects[0], { type: 'insert', text: '[海]' });
  await invoke('clear');
  const empty = await read();
  assert.deepEqual(empty, await fixture('album-empty'));
  await invoke(empty.children.find(n => n.type === 'emptyState').action.action);
  assert.equal((await read()).children.find(n => n.type === 'gallery').items.length, 4);
});

test('unchanged files example receives selected bytes and returns actual digest', async t => {
  const p = await open(t, 'files');
  assert.ok(p.init.features.includes('files'));
  await p.request('view', { id: 'files', scope });
  const selected = await p.request('invoke', { id: 'files', surface: 'panel', scope, action: 'chooseFiles', userGesture: true });
  assert.deepEqual(selected.issues, []);
  const effect = selected.effects[0];
  assert.equal(effect.type, 'pickFile');
  const bytes = Buffer.from('Maple 文件 🍁\n');
  const begun = await p.request('picker.begin', { request: effect.request, name: 'leaf.txt', mediaType: 'text/plain', bytes: bytes.length });
  await p.request('picker.chunk', { upload: begun.upload, data: bytes.toString('base64') });
  const uploaded = await p.request('picker.end', { upload: begun.upload });
  assert.equal(uploaded.file.bytes, bytes.length);
  const done = await p.request('picker.complete', { request: effect.request, status: 'selected' });
  assert.equal(done.effects[0].data.files[0].subtitle, createHash('sha256').update(bytes).digest('hex'));
  await assert.rejects(p.request('picker.complete', { request: effect.request, status: 'selected' }), /active|selection|found/i);
});

test('tools command config events before-send prompt storage and cancellation are real', async t => {
  const p = await open(t, 'runtime', { secret: 'private', nested: { count: 7 } });
  assert.equal(p.init.config.prefix, 'Patch');
  assert.equal(p.init.config.secret, undefined);
  assert.equal(p.init.schema.properties.secret.format, 'password');
  assert.ok(p.init.issues.some(issue => issue.includes('notConnected')));
  assert.ok(p.stderr().includes('direct stdout stays off protocol'));
  const tool = p.init.tools.find(tool => tool.function.name === 'echo');
  assert.deepEqual(tool.function.parameters.required, ['text']);
  const output = await p.request('tool', { name: 'echo', arguments: { text: '中文\n🍁' }, sessionId: scope.sessionId, callId: 'one' });
  assert.equal(output.text, 'Patch:中文\n🍁');
  assert.deepEqual(output.meta['dsh-go/view'], { type: 'metric', label: 'Count', value: '7' });
  assert.equal((await p.request('command', { name: 'echo', args: 'hello world', sessionId: scope.sessionId })).text, 'Patch:hello world');
  assert.equal((await p.request('beforeSend', { text: 'draft', sessionId: '' })).modifiedText, 'Patch:draft');
  await p.request('view', { id: 'status', scope });
  await p.request('event', { name: 'turn.completed', data: { scope, reason: 'completed' } });
  assert.equal((await until(() => p.request('view', { id: 'status', scope }), value => value.data.turns === 1)).data.turns, 1);
  const deferred = await p.request('invoke', { id: 'status', surface: 'panel', scope, action: 'deferred', userGesture: true });
  assert.equal(deferred.deferred, true);
  assert.equal(deferred.effects[0].text, 'deferred result');
  const prompt = (await p.request('invoke', { id: 'status', surface: 'panel', scope, action: 'prompt', userGesture: true })).effects[0];
  assert.equal(prompt.type, 'prompt');
  const response = await p.request('invoke', { id: 'status', surface: 'panel', scope, action: prompt.action, promptId: prompt.promptId, value: { submitted: true, values: { name: 'Maple' } }, userGesture: true });
  assert.equal(response.effects[0].text, 'Maple');
  await p.request('invoke', { id: 'status', surface: 'panel', scope, action: 'save', userGesture: true });
  const stored = JSON.parse(await readFile(join(p.dir, '.maple-data/storage/_maple-plugin-runtime-fixture/global.json'), 'utf8'));
  assert.equal(stored.entries.count, 1);
  const settings = await p.request('feed', { id: 'settings.items', scope: {} });
  assert.equal(settings.data.enabled.checked, false);
  const long = p.send('tool', { name: 'cancel', arguments: {} });
  // Suppress the intentionally cancelled request's local test timeout.
  long.promise.catch(() => {});
  assert.equal((await p.request('cancel', { id: long.id })).cancelled, true);
  await new Promise(resolve => setTimeout(resolve, 450));
  await assert.rejects(stat(join(p.dir, 'cancel-side-effect.txt')), { code: 'ENOENT' });
  assert.equal((await p.request('tool', { name: 'echo', arguments: { text: 'after' } })).text, 'Patch:after');
});

test('weather original tool mounts without DSH engine and errors from actual execute', async t => {
  const p = await open(t, 'weather');
  assert.deepEqual(p.init.native, {});
  assert.equal(p.init.tools[0].function.name, 'weather_forecast');
  assert.equal(p.init.tools[0].function.parameters.properties.city.type, 'string');
  await assert.rejects(p.request('tool', { name: 'weather_forecast', arguments: { city: '' } }), /city is empty/);
});

test('manifest-only static plugins load without JS and describe switches locale in place', async t => {
  const p = await open(t, 'static');
  assert.equal(p.init.native.title, '静态');
  assert.equal(p.init.native.contributes.panels[0].ready, true);
  assert.equal((await p.request('view', { id: 'static', scope })).view.text, 'Manifest-only native view');
  assert.equal((await p.request('invoke', { id: 'insert', surface: 'composer.actions', scope, userGesture: true })).effects[0].text, 'Static text');
  assert.equal((await p.request('describe', { locale: 'en' })).native.title, 'Static');
  assert.equal((await p.request('describe', {})).native.title, 'Static');
  assert.deepEqual(p.init.registeredHooks, []);
  assert.equal(p.init.registeredBeforeSend, false);
});

test('micro emits actual revisions and overlay leases close the owning callback once', async t => {
  const p = await open(t, 'runtime');
  assert.ok(p.init.features.includes('micro'));
  assert.ok(p.init.features.includes('overlay'));
  const first = await p.request('micro', { id: 'caption', scope });
  assert.equal(first.data.text, 'Maple 原生字幕 🍁');
  assert.equal(first.data.progress, 0.25);
  const second = await until(() => p.request('micro', { id: 'caption', scope }), value => value.rev !== first.rev);
  assert.equal(second.data.progress, 0.75);
  const owner = await p.request('micro', { id: 'caption', scope, owner: 'second-view' });
  assert.equal(owner.rev, second.rev);
  await p.request('micro.close', { id: 'caption', scope, owner: 'second-view' });
  assert.equal((await p.request('micro', { id: 'caption', scope })).rev, second.rev);
  const shown = await p.request('invoke', { id: 'status', surface: 'panel', action: 'overlay', scope, userGesture: true });
  assert.deepEqual(shown.issues, []);
  const overlay = shown.effects[0];
  assert.match(overlay.lease, /^[A-Za-z0-9_-]{32}$/);
  assert.equal(overlay.id, p.init.native.contributes.overlays[0].id);
  const hidden = await p.request('invoke', { id: 'status', surface: 'panel', action: 'hide', scope, userGesture: true });
  assert.equal(hidden.effects[0].lease, overlay.lease);
  assert.equal((await p.request('capability.event', { lease: overlay.lease, event: 'overlay.closed', seq: 1, reason: 'user' })).accepted, true);
  assert.equal((await p.request('capability.event', { lease: overlay.lease, event: 'overlay.closed', seq: 2, reason: 'user' })).accepted, false);
  assert.equal((await p.request('view', { id: 'status', scope })).data.closed, 1);
  await p.request('micro.close', { id: 'caption', scope });
  const restarted = await p.request('micro', { id: 'caption', scope });
  assert.notEqual(restarted.rev, second.rev);
  assert.equal(restarted.data.progress, 0.25);
  await p.request('micro.close', { id: 'caption', scope });
});

test('original upstream overlay example reports its actual web-only implementation', async t => {
  const p = await open(t, 'overlay');
  assert.deepEqual(p.init.native, {});
  assert.ok(p.init.issues.some(issue => issue.includes('Web client')));
  await assert.rejects(p.request('micro', { id: 'caption', scope }), /no native manifest/);
});

test('explicit empty feature negotiation keeps native micro and overlay disabled', async t => {
  const p = await open(t, 'runtime', {}, { features: [] });
  assert.deepEqual(p.init.features, []);
  await assert.rejects(p.request('micro', { id: 'caption', scope }), /not negotiated/);
  const result = await p.request('invoke', { id: 'status', surface: 'panel', action: 'overlay', scope, userGesture: true });
  assert.deepEqual(result.effects, []);
  assert.ok(result.issues.some(issue => issue.message.includes('not supported')));
});

test('initialization failures return their original error without hanging stdio', async t => {
  await assert.rejects(open(t, 'broken'), /maple-missing-plugin-dependency/);
});

test('write-only and password fields stay out of public configuration and UI defaults', () => {
  for (const marker of [{ writeOnly: true }, { format: 'password' }, { meta: { role: 'secret' } }]) {
    const schema = jsonSchema({ type: 'object', properties: { token: {
      type: 'string', ...marker, default: 'sensitive', const: 'sensitive', enum: ['sensitive'],
    } } });
    assert.equal(schema.properties.token.writeOnly, true);
    assert.equal(JSON.stringify(schema).includes('sensitive'), false);
    assert.deepEqual(publicConfig(schema, { token: 'private' }), {});
  }
});

test('patch and configuration adapters reject unsupported data rather than invent mounting', () => {
  assert.deepEqual(parsePatch('- insert:\n    - id: one\n      name: pkg/entry\n      config:\n        enabled: true\n'), [{ insert: [{ id: 'one', name: 'pkg/entry', config: { enabled: true } }] }]);
  assert.throws(() => parsePatch('- insert: &alias\n'), /Unsupported/);
  assert.deepEqual(jsonSchema({ type: 'union', list: [{ type: 'const', value: 'a' }, { type: 'const', value: 'b' }] }), { enum: ['a', 'b'] });
});

test('private workspace mapping displays its real label without opening application files', async t => {
  const hostContext = { sessionId: scope.sessionId, workspace: { label: 'Research 项目', path: 'ignored-path' },
    model: { id: 'selected-model', provider: 'provider-id' }, token: 'ignored-secret' };
  const p = await open(t, 'context', {}, { hostContext });
  assert.equal(p.init.registeredSessionEvents, true);
  assert.equal(p.init.registeredLlmStream, true);
  assert.deepEqual(p.init.registeredHooks, []);
  const read = async (session = scope) => (await p.request('view', { id: 'context', scope: session })).view.children;
  const first = await read();
  assert.equal(first[0].text, 'Research 项目');
  assert.deepEqual(JSON.parse(first[1].text).files, []);
  assert.equal((await read({ sessionId: 'unrelated-session' }))[0].text, 'unmapped');
  const registryFile = join(p.dir, '.maple-data', '.dsh', 'storages', 'workspace.json');
  const before = await stat(registryFile);
  await p.request('view', { id: 'context', scope, hostContext });
  assert.equal((await stat(registryFile)).mtimeMs, before.mtimeMs);
  const registry = await readFile(registryFile, 'utf8');
  const [initialWorkspace] = Object.values(JSON.parse(registry).tables.workspaces);
  assert.equal(initialWorkspace.title, 'Research 项目');
  assert.deepEqual(initialWorkspace.sessionIds, ['session-' + scope.sessionId]);
  assert.equal(registry.includes('ignored-path'), false);
  assert.equal(registry.includes('ignored-secret'), false);
  const other = { sessionId: 'another-session' };
  await p.request('view', { id: 'context', scope: other, hostContext: { sessionId: other.sessionId, workspace: { label: 'Other' } } });
  assert.equal((await read(other))[0].text, 'Other');
  assert.equal((await read())[0].text, 'Research 项目');
  assert.match(p.stderr(), /Plugin host Node v\d+\./);
});

test('a workspace rename keeps the private workspace and does not duplicate session aliases', async t => {
  const sessionId = 'session-rename';
  const hostContext = { sessionId, workspace: { label: 'Initial', key: 'unique' } };
  const p = await open(t, 'context', {}, { hostContext });
  const registry = async () => Object.values(JSON.parse(await readFile(
    join(p.dir, '.maple-data', '.dsh', 'storages', 'workspace.json'), 'utf8')).tables.workspaces);
  const [before] = await registry();
  hostContext.workspace.label = 'Renamed';
  await p.request('view', { id: 'context', scope: { sessionId }, hostContext });
  assert.deepEqual(await registry(), [{ path: before.path, sessionIds: [sessionId], title: 'Renamed' }]);
});

test('turn note indexes restore the original run after a restart, drop expired keys and keep routes read-only', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'maple-turn-index-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const setup = () => Object.assign(new UsageEvents(new PluginLoader(dir, {}, assert.fail)), { noteDirectory: dir });
  let events = setup();
  const a = { sessionId: 'a', turnId: 'run-a' };
  await events.emit({ sessionId: 'a', llm: { id: 'run-a:1', provider: 'route', model: 'm', usage: { inputTokens: 3 } } });
  assert.deepEqual(events.catalog.listProviders(), [{ id: 'route', name: 'route' }]);
  assert.deepEqual(await events.catalog.listModels('route'), [{ id: 'm', name: 'm', provider: 'route' }]);
  assert.equal(events.catalog.stream, undefined);
  await events.lifecycle('turn.completed', a, { reason: 'completed' });
  events = setup();
  assert.equal(await events.start('a', 'run-b'), 2);
  assert.equal(await events.start('b', 'run-z'), 1);
  const data = { 1: { text: 'first' }, 2: { text: 'second' }, 88: { text: 'unknown' } };
  assert.deepEqual(Object.keys(events.notes('a', data)), ['run-a', 'run-b']);
  assert.deepEqual(Object.keys(events.notes('b', data)), ['run-z']);
  for (let i = 3; i <= 65; ++i) await events.start('a', 'run-' + i);
  assert.deepEqual(Object.keys(setup().notes('a', data)), ['run-b']);
  assert.deepEqual(Object.keys(data), ['1', '2', '88']);
});

test('turn events use per-session numbering and keep the same turn through tools, retries and completion', async t => {
  const p = await open(t, 'contributions');
  const send = (sessionId, turnId, name, extra) => p.request('event', { name, data: { sessionId, turnId, ...extra } });
  const events = async sessionId => JSON.parse((await p.request('prompts', { scope: { sessionId } })).context[0].text).events;
  await send('a', 'x', 'turn.started');
  await send('b', 'x', 'turn.started');
  await send('a', 'x', 'turn.started');
  const call = { callId: 'id', toolName: 'edit', step: 1, arguments: 'private' };
  await send('a', 'x', 'agent.toolStarted', call);
  await send('a', 'x', 'agent.toolDone', call);
  for (const step of [1, 1, 2]) {
    await send('a', 'x', 'llm.usage', { llm: { id: 'x:' + step, model: 'm', usage: { outputTokens: 12 } } });
  }
  await send('a', 'x', 'turn.completed', { reason: 'stopped' });
  await send('a', 'x', 'turn.completed', { reason: 'stopped' });
  await send('a', 'y', 'turn.started');
  await send('b', 'x', 'turn.completed', { reason: 'failed' });
  const a = await events('a'), b = await events('b');
  assert.deepEqual(a.map(e => e.type), ['turn/start', 'tool/call', 'tool/result', 'request/context',
    'assistant/message', 'request/context', 'assistant/message', 'turn/end', 'turn/start']);
  assert.deepEqual(a.map(e => e.data.turn), [1, 1, 1, 1, 1, 1, 1, 1, 2]);
  assert.equal(a[1].data.id, 'id');
  assert.equal(a[1].data.step, 1);
  assert.equal(a[2].data.callId, 'id');
  assert.equal(a[7].data.reason.kind, 'aborted');
  assert.deepEqual(b.map(e => e.data.turn), [1, 1]);
  assert.equal(b.at(-1).data.reason.kind, 'error');
  assert.ok(!JSON.stringify(a).includes('private'));
});

test('real per-request usage reaches original stream middleware once with only known fields', async t => {
  const p = await open(t, 'context');
  assert.equal((await p.request('view', { id: 'context', scope })).data.usageCount, 0);
  const data = { sessionId: scope.sessionId, llm: { id: 'run:1', model: 'actual-model', provider: 'actual-provider',
    usage: { inputTokens: 250, outputTokens: 12, cacheReadTokens: 20, internalSecret: 'hidden' },
    atMs: 123456789, apiKey: 'hidden' }, message: 'hidden' };
  assert.deepEqual(await p.request('event', { name: 'llm.usage', data }), { accepted: true });
  assert.deepEqual(await p.request('event', { name: 'llm.usage', data }), { accepted: false });
  const refreshed = await p.request('view', { id: 'context', scope });
  assert.equal(refreshed.data.usageCount, 1);
  const state = JSON.parse(refreshed.view.children[1].text);
  assert.equal(state.usageCount, 1);
  assert.equal(state.sessionEvents, 3);
  assert.deepEqual(state.lastUsage, { inputTokens: 250, outputTokens: 12, cacheReadTokens: 20 });
  assert.deepEqual(state.lastOptions, { sessionId: scope.sessionId, model: 'actual-model', provider: 'actual-provider', atMs: 123456789 });
  for (const usage of [{}, { inputTokens: -1 }, { outputTokens: 1.5 }, { cacheReadTokens: '5' }, { cacheWriteTokens: null }]) {
    await assert.rejects(p.request('event', { name: 'llm.usage', data: { ...data, llm: { ...data.llm, id: 'invalid', usage } } }), /usage|Usage/);
  }
  const describe = await p.request('describe');
  assert.equal(describe.registeredLlmStream, true);
  assert.equal(describe.registeredSessionEvents, true);
});

test('read-only projections isolate sessions, distinguish selected from used models and do not double count retries', async t => {
  const p = await open(t, 'context');
  const read = (sessionId, hostContext) => p.request('command', { name: 'inspect', sessionId, hostContext }).then(r => r.text);
  assert.equal(await read('missing'), 'unknown');
  const context = { sessionId: 'a', contextTokens: 2048, model: { id: 'next', provider: 'selected', contextWindow: 8192, key: 'private' } };
  const empty = JSON.parse(await read('a', context));
  assert.equal(empty.same, true);
  assert.equal(empty.mutable, false);
  assert.equal(empty.canRegister, true);
  assert.deepEqual(empty.models, [{ id: 'next', name: 'next', provider: 'selected' }]);
  assert.deepEqual(empty.selected, { ...empty.models[0], context: { contextWindow: 8192 } });
  assert.deepEqual(empty.request, { model: 'next', provider: 'selected', contextWindow: 8192 });
  assert.deepEqual(empty.pressure, { pressureTokens: 2048, contextWindow: 8192 });
  assert.deepEqual(empty.records, []);
  assert.deepEqual(empty.events, []);
  assert.equal(empty.values.tokenUsage, undefined);
  assert.equal(empty.values.contextBreakdown, undefined);
  const send = (sessionId, step, inputTokens) => p.request('event', { name: 'llm.usage', data: { sessionId,
    llm: { id: 'run:' + step, provider: 'used', model: 'actual', atMs: 1234, usage: { inputTokens, cacheReadTokens: 50,
      outputTokens: 10, cacheWriteTokens: 2, private: true } } } });
  await send('a', 1, 10);
  await send('a', 1, 99);
  await send('b', 1, 40);
  await send('a', 2, 20);
  const first = JSON.parse(await read('a'));
  assert.deepEqual(first.values.tokenUsage, { uncachedInputTokens: 30, cacheReadTokens: 100, outputTokens: 20, cacheWriteTokens: 4 });
  assert.deepEqual(first.values.modelSelection, { next: first.agent, lastUsed: { model: 'actual', provider: 'used' } });
  assert.deepEqual(first.values.contextPressure, first.pressure);
  assert.deepEqual(first.values.turnBoundary, { lastTurn: 1, openTurnStartSeq: first.events[0].seq });
  assert.deepEqual(first.values.turnOutline.turns.map(t => [t.turn, t.seq]), [[1, first.events[0].seq]]);
  assert.equal(first.events[0].data.turn, 1);
  assert.equal(first.events.length, 5);
  assert.deepEqual(first.records.map(r => r.header.id).sort(), ['a', 'b']);
  assert.ok(first.records.every(r => r.header.createdAt === 1234));
  assert.ok(!JSON.stringify(first).includes('private'));
  await p.request('event', { name: 'turn.completed', data: { sessionId: 'a', turnId: 'run', reason: 'completed' } });
  const reset = JSON.parse(await read('a', { sessionId: 'a', model: { id: 'new' } }));
  assert.equal(reset.values.turnBoundary.openTurnStartSeq, null);
  assert.deepEqual(reset.request, { model: 'new' });
  assert.equal(reset.values.contextPressure, undefined);
  const second = JSON.parse(await read('b'));
  assert.equal(second.values.tokenUsage.uncachedInputTokens, 40);
  assert.equal(second.values.contextPressure, undefined);
  assert.equal(second.events.length, 3);
});

test('truncated event tails never masquerade as full histories and counters survive the replay limit', async t => {
  const root = await mkdtemp(join(tmpdir(), 'maple-history-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  await mkdir(join(root, '.maple-data'));
  const loader = new PluginLoader(root, {}, assert.fail);
  const usage = new UsageEvents(loader);
  registerSessionViews(loader, new SessionContext(root), usage);
  const query = loader.readViews.get('sessionQuery');
  const projections = loader.readViews.get('sessionProjections');
  for (let i = 0; i < 70; ++i) {
    await usage.emit({ sessionId: 'a', llm: { id: 'r' + i + ':0', model: 'm', usage: { inputTokens: 5 } } });
  }
  assert.equal(usage.snapshot('a').length, 128);
  assert.equal(projections.stateOf('a', 'turnOutline').length, 64);
  assert.equal(projections.stateOf('a', 'tokenUsage').uncachedInputTokens, 350);
  assert.deepEqual(await query.listSessions(), []);
  await assert.rejects(query.readSession('a'), /unavailable/);
  await assert.rejects(query.readSurface('unknown'), /unavailable/);
  await assert.rejects(query.listSessions(AbortSignal.abort()), { name: 'AbortError' });
  assert.equal(loader.services.has('sessionProjections'), false);
});

test('event sequence reserves past old ledgers, renews a full block and rejects invalid files', async t => {
  const root = await mkdtemp(join(tmpdir(), 'maple-sequence-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  await mkdir(join(root, '.maple-data', 'turns'), { recursive: true });
  const next = eventSequence(root);
  const start = next();
  assert.ok(start > 4096);
  for (let i = 1; i <= 4096; ++i) assert.equal(next(), start + i);
  assert.ok(eventSequence(root)() > start + 4096);
  await writeFile(join(root, '.maple-data', 'event-sequence'), 'invalid');
  assert.throws(eventSequence(root), /Invalid plugin event sequence/);
});

test('host contexts keep only approved metadata and reject invalid session ids', async () => {
  const context = new SessionContext('unused');
  await context.update({ sessionId: 'one', model: { id: 'real-model', provider: 'real-provider', token: 'hidden' }, password: 'hidden' });
  assert.deepEqual(context.get('one'), { sessionId: 'one', model: { id: 'real-model', provider: 'real-provider' } });
  assert.equal(context.get('other'), undefined);
  assert.throws(() => context.update({ sessionId: '\ninvalid' }), /Invalid host context/);
  assert.throws(() => context.update({ sessionId: 'one', workspace: { label: '' } }), /Invalid host context/);
  assert.throws(() => context.update({ sessionId: 'one', contextTokens: -1 }), /Invalid host context/);
  assert.throws(() => context.update({ sessionId: 'one', model: { id: 'm', contextWindow: 0 } }), /Invalid host context/);
});

test('host initialization requires the actual Node permission runtime', () => {
  const result = spawnSync(globalThis.process.execPath, [host, join(fixtures, 'context')], {
    input: JSON.stringify({ id: 1, op: 'init' }) + '\n', encoding: 'utf8', timeout: 10000,
  });
  assert.equal(result.status, 0);
  assert.match(result.stdout, /Node permission support is required/);
});

test('blank home scopes map only the explicitly supplied current workspace', async t => {
  const hostContext = { sessionId: '', workspace: { label: 'Current workspace' } };
  const p = await open(t, 'context', {}, { hostContext });
  const read = async extra => (await p.request('view', { id: 'context', scope: {}, ...extra })).view.children[0].text;
  const strip = async current => (await p.request('feed', { id: 'context-strip', scope: {}, hostContext: current })).data.text;
  assert.equal(await read(), 'Current workspace');
  assert.equal(await strip(hostContext), 'Current workspace');
  await p.request('view', { id: 'context', scope, hostContext: { sessionId: scope.sessionId, workspace: { label: 'Session workspace' } } });
  assert.equal(await read(), 'unmapped');
  assert.equal(await read({ hostContext }), 'Current workspace');
  assert.equal(await read({ hostContext: { sessionId: '', workspace: { label: 'New current workspace' } } }), 'New current workspace');
  assert.equal(await strip({ sessionId: '', workspace: { label: 'New current workspace' } }), 'New current workspace');
});

test('fresh context preparation clears only its own stale registry and preserves plugin files', async t => {
  const directory = await mkdtemp(join(tmpdir(), 'maple-context-reset-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const context = new SessionContext(directory);
  const previousHome = process.env.DSH_HOME;
  const previousRoot = process.env.DSH_WORKSPACE_ROOT;
  t.after(() => {
    if (previousHome === undefined) delete process.env.DSH_HOME; else process.env.DSH_HOME = previousHome;
    if (previousRoot === undefined) delete process.env.DSH_WORKSPACE_ROOT; else process.env.DSH_WORKSPACE_ROOT = previousRoot;
  });
  const previous = join(directory, '.maple-data', '.dsh', 'dsh-go');
  await mkdir(previous, { recursive: true });
  await writeFile(join(previous, 'settings.json'), 'existing');
  await context.prepare();
  assert.equal(await readFile(join(process.env.DSH_HOME, 'dsh-go', 'settings.json'), 'utf8'), 'existing');
  await context.update({ sessionId: '', workspace: { label: 'Previous workspace' } });
  const ownFile = join(context.home, 'plugin-owned.json');
  await writeFile(ownFile, 'preserved');
  await new SessionContext(directory).prepare();
  const registry = JSON.parse(await readFile(join(context.home, 'storages', 'workspace.json'), 'utf8'));
  assert.deepEqual(registry, { global: { workspaceIds: [] }, tables: { workspaces: {} } });
  assert.equal(await readFile(ownFile, 'utf8'), 'preserved');
});

test('activate restores plugin state before ready and deactivate runs exactly once', async () => {
  const loader = new PluginLoader('unused', { name: 'test' }, () => {});
  const seen = [];
  await loader.apply({
    apply(ctx) { seen.push('apply'); ctx.on('ready', () => seen.push('ready')); },
    async activate() { await Promise.resolve(); seen.push('restore'); },
    deactivate() { seen.push('stop'); },
  }, { fiber: { uid: 1 } }, {});
  await loader.emit('ready');
  await loader.close();
  await loader.close();
  assert.deepEqual(seen, ['apply', 'restore', 'ready', 'stop']);
});

test('the atomic store adapter checks real write lengths before publication', async t => {
  const fs = await import('../../app/src/main/assets/plugin_host/atomic-store-fs.mjs');
  const path = await mkdtemp(join(tmpdir(), 'maple-atomic-store-'));
  t.after(() => rm(path, { recursive: true, force: true }));
  const file = join(path, 'state.tmp');
  const fd = fs.openSync(file, 'wx', 0o600);
  try {
    const bytes = Buffer.from('actual contents');
    fs.writeSync(fd, bytes, 0, bytes.length);
    fs.fsyncSync(fd);
    assert.deepEqual(await readFile(file), bytes);
    fs.ftruncateSync(fd, 1);
    assert.throws(() => fs.fsyncSync(fd), /Incomplete temporary store file/);
  } finally { fs.closeSync(fd); }
  assert.throws(() => fs.openSync(file, 'wx'), /EEXIST/);
});

test('vendor store validates exclusive UTF-8 writes only for its own temporary names', async t => {
  const { open } = await import('../../app/src/main/assets/plugin_host/vendor-store-fs.mjs');
  const home = await mkdtemp(join(tmpdir(), 'maple-vendor-store-'));
  const previous = process.env.DSH_HOME;
  t.after(async () => {
    if (previous === undefined) delete process.env.DSH_HOME;
    else process.env.DSH_HOME = previous;
    await rm(home, { recursive: true, force: true });
  });
  process.env.DSH_HOME = home;
  const path = join(home, '.imagegen-vendors.json.10.20.1.tmp');
  const handle = await open(path, 'wx', 0o600);
  try {
    await assert.rejects(handle.sync(), /Incomplete vendor store write/);
    await handle.writeFile('中文🍁', 'utf8');
    await handle.sync();
    await assert.rejects(open(path, 'wx', 0o600), { code: 'EEXIST' });
    await writeFile(path, 'x');
    await assert.rejects(handle.sync(), /Incomplete vendor store write/);
  } finally { await handle.close(); }
  const other = await open(join(home, 'unrelated.tmp'), 'wx', 0o600);
  try { assert.equal(typeof other.fd, 'number'); } finally { await other.close(); }
});

test('nested service mounts wait for Cordis init, register on then and release only their own scope', async () => {
  const loader = new PluginLoader('unused', { name: 'test' }, () => {});
  const seen = [];
  let fiber;
  class Service {
    constructor(ctx, config) {
      this.value = config.value;
      ctx.reflect.provide('local-service', this);
      ctx.on('dispose', () => seen.push('disposed'));
    }
    async [Symbol.for('cordis.init')]() {
      await Promise.resolve();
      seen.push('initialized');
    }
  }
  await loader.apply(ctx => {
    ctx.provide('parent', true);
    fiber = ctx.plugin(Service, { value: 'from-child' });
    fiber.then(() => seen.push(ctx.get('local-service').value));
  }, { fiber: { uid: 1 } }, { visible: true });
  assert.deepEqual(loader.config, { visible: true });
  assert.deepEqual(seen, ['initialized', 'from-child']);
  await fiber.dispose();
  assert.equal(loader.services.has('local-service'), false);
  assert.equal(loader.services.get('parent'), true);
  await loader.close();
  assert.deepEqual(seen, ['initialized', 'from-child', 'disposed']);
});

test('child mount rejection fails parent init rather than terminating the host after init', async () => {
  const loader = new PluginLoader('unused', { name: 'test' }, () => {});
  await assert.rejects(loader.apply(ctx => {
    ctx.plugin(class Broken { constructor() { throw Error('child failed'); } }).then(() => assert.fail());
  }, { fiber: { uid: 1 } }, {}), /child failed/);
  await loader.close();
});

test('pinned peers validate typed tools and expose the actual LLM message subpath in the permission host', async t => {
  const p = await open(t, 'peers');
  const schema = p.init.tools[0].function.parameters;
  assert.deepEqual(schema.required, ['name']);
  await assert.rejects(p.request('tool', { name: 'peer_message', arguments: { name: 5 } }), /invalid arguments: .*name/);
  const result = await p.request('tool', { name: 'peer_message', arguments: { name: 'a'.repeat(131) } });
  assert.equal(result.text, '1:' + 'a'.repeat(119) + '…');
});

test('reopening a panel from another panel or the composer refreshes only its feed unless patched', () => {
  const calls = [];
  const adapter = new NativeAdapter({
    ctx: { pluginContext: {} }, service: { refresh: (id, scope) => calls.push({ id, scope }) },
    patchFeed: () => {},
  }, 'test');
  const rec = { parsed: { capabilities: [], items: { panels: [{ id: 'preview' }] } } };
  const effect = { type: 'open', page: 'panel:preview' };
  for (const surface of ['composer.actions', 'panel']) {
    const params = { userGesture: true, surface, id: 'source' };
    adapter.effects([effect], rec, params, { scope });
    assert.deepEqual(calls.splice(0), [{ id: 'preview', scope }]);
    adapter.effects([effect, { type: 'patch', id: 'preview', data: { input: 'new' } }], rec, params, { scope });
    assert.deepEqual(calls, []);
  }
});

test('usage stream middleware preserves waterfall order and consumes a continuation once', async () => {
  const loader = new PluginLoader('unused', { name: 'test' }, () => {});
  const seen = [];
  const wrap = name => (_options, next) => (async function* () {
    seen.push(name + ':start');
    for await (const chunk of next()) { seen.push(name + ':' + chunk.type); yield chunk; }
  })();
  loader.events.set('llm/stream', new Set([wrap('outer'), wrap('inner')]));
  await loader.observeUsage({ model: 'actual-model' }, { outputTokens: 1 });
  assert.deepEqual(seen, ['outer:start', 'inner:start', 'inner:usage', 'outer:usage']);
  loader.events.set('llm/stream', new Set([(_options, next) => { next(); return next(); }]));
  await assert.rejects(loader.observeUsage({}, { outputTokens: 1 }), /already consumed/);
});

const selection = (provider, model, reasoningEffort) => ({ provider, model,
  ...(reasoningEffort === undefined ? {} : { reasoningEffort }) });
const modelStep = (sessionId, modelSelection, lastModelRequest, extra = {}) => ({
  scope: { sessionId, turnId: 'model-turn' }, toolStep: 0,
  hostContext: { sessionId, model: { id: 'ui-next', provider: 'ui-provider' }, lastModelRequest },
  modelSelection, ...extra,
});
const inspectSelection = async (p, sessionId) => JSON.parse((await p.request('command', {
  name: 'model-selection-inspect', sessionId,
})).text);
const notices = result => (result.user ?? []).filter(part => part.name === 'model-selection');
const switchText = (from, to) => `[model changed: assistant turns above this point were generated by ${from}; the session continues with ${to}]`;

test('model selection first requests and effort-only changes keep completed routing separate from UI choice', async t => {
  const p = await open(t, 'model-selection');
  assert.equal(p.init.registeredPreStep, true);
  const actual = selection('actual-provider', 'actual-model');
  const first = await p.request('prompts', modelStep('first', actual, null));
  assert.deepEqual(notices(first), []);
  const initial = await inspectSelection(p, 'first');
  const next = selection('ui-provider', 'ui-next');
  assert.equal(initial.header, null);
  assert.equal(initial.headerReadonly, true);
  assert.deepEqual(initial.state, { lastUsed: null, pending: next });
  assert.deepEqual(initial.wire, { lastUsed: null, next });
  assert.deepEqual(initial.options, next);
  assert.deepEqual(initial.seen, { calls: 1, selection: actual, readonly: true });
  const previous = selection('actual-provider', 'actual-model', 'low');
  const current = selection('actual-provider', 'actual-model', 'high');
  assert.deepEqual(notices(await p.request('prompts', modelStep('effort', current, previous))), []);
  const effort = await inspectSelection(p, 'effort');
  assert.deepEqual(effort.header, previous);
  assert.deepEqual(effort.state, { lastUsed: previous, pending: next });
  assert.deepEqual(effort.wire, { lastUsed: previous, next });
  assert.deepEqual(effort.seen.selection, current);
});

test('model selection notices follow input and precede snapshots for model and provider switches', async t => {
  const p = await open(t, 'model-selection');
  for (const [sessionId, previous, actual, from, to] of [
    ['same-provider', selection('route', 'before'), selection('route', 'after'), 'before', 'after'],
    ['cross-provider', selection('old-provider', 'shared'), selection('new-provider', 'shared'), 'old-provider/shared', 'new-provider/shared'],
  ]) {
    await p.request('command', { name: 'model-selection-mode', sessionId, args: 'snapshots' });
    const result = await p.request('prompts', modelStep(sessionId, actual, previous));
    assert.deepEqual(result.user.map(part => part.name), ['fixture-input', 'model-selection', 'fixture-runtime', 'fixture-time']);
    assert.deepEqual(result.user.map(part => part.order), [0, 1, 2, 3]);
    assert.equal(notices(result)[0].text, switchText(from, to));
    const state = await inspectSelection(p, sessionId);
    assert.deepEqual(state.header, previous);
    assert.deepEqual(state.seen.selection, actual);
    assert.deepEqual(state.wire.next, selection('ui-provider', 'ui-next'));
  }
});

test('model selection retries and tool continuations retain one notice until the next turn', async t => {
  const p = await open(t, 'model-selection');
  const previous = selection('route', 'before'), actual = selection('route', 'after');
  const params = modelStep('steps', actual, previous);
  const first = await p.request('prompts', params);
  assert.equal(notices(first).length, 1);
  assert.deepEqual(await p.request('prompts', params), first);
  assert.equal((await inspectSelection(p, 'steps')).seen.calls, 1);
  const failedContinuation = await p.request('prompts', { ...params, toolStep: 1 });
  assert.equal(notices(failedContinuation).length, 1);
  assert.equal(notices(failedContinuation)[0].text, switchText('before', 'after'));
  const completedContinuation = await p.request('prompts', { ...params, toolStep: 2,
    hostContext: { ...params.hostContext, lastModelRequest: actual } });
  assert.equal(notices(completedContinuation).length, 1);
  assert.deepEqual(await p.request('prompts', { ...params, toolStep: 2,
    hostContext: { ...params.hostContext, lastModelRequest: actual } }), completedContinuation);
  assert.equal((await inspectSelection(p, 'steps')).seen.calls, 3);
  const following = await p.request('prompts', { ...params,
    scope: { sessionId: 'steps', turnId: 'following-turn' },
    hostContext: { ...params.hostContext, lastModelRequest: actual } });
  assert.deepEqual(notices(following), []);
});

test('model selection changes within the same turn and step replace stale cached route notices', async t => {
  const p = await open(t, 'model-selection');
  const previous = selection('route', 'before');
  const params = modelStep('reroute', selection('route', 'first-choice'), previous);
  assert.equal(notices(await p.request('prompts', params))[0].text, switchText('before', 'first-choice'));
  const changed = await p.request('prompts', { ...params, modelSelection: selection('other-provider', 'second-choice') });
  assert.equal(notices(changed).length, 1);
  assert.equal(notices(changed)[0].text, switchText('route/before', 'other-provider/second-choice'));
  assert.ok(!JSON.stringify(changed).includes('first-choice'));
  assert.deepEqual(notices(await p.request('prompts', { ...params, modelSelection: previous })), []);
  assert.equal((await inspectSelection(p, 'reroute')).seen.calls, 3);
});

test('model selection needs completed-request evidence and never promotes a failed selected route', async t => {
  const p = await open(t, 'model-selection');
  const failed = selection('route', 'failed-choice');
  const params = modelStep('failed', failed, null);
  assert.deepEqual(notices(await p.request('prompts', params)), []);
  const next = await p.request('prompts', { ...params, toolStep: 1, modelSelection: selection('route', 'retry-choice') });
  assert.deepEqual(notices(next), []);
  assert.equal((await inspectSelection(p, 'failed')).header, null);
  const completed = selection('route', 'completed-choice');
  assert.equal(notices(await p.request('prompts', { ...params, toolStep: 2,
    hostContext: { ...params.hostContext, lastModelRequest: completed } }))[0].text,
  switchText('completed-choice', 'failed-choice'));
  const cleared = await p.request('prompts', { ...params,
    scope: { sessionId: 'failed', turnId: 'no-evidence-turn' } });
  assert.deepEqual(notices(cleared), []);
  const state = await inspectSelection(p, 'failed');
  assert.equal(state.header, null);
  assert.equal(state.state.lastUsed, null);
  assert.equal(state.wire.lastUsed, null);
});

test('model selection sessions isolate completed evidence and expose null for missing UI routes', async t => {
  const p = await open(t, 'model-selection');
  const previous = selection('a-provider', 'a-used'), actual = selection('a-provider', 'a-next');
  const a = modelStep('session-a', actual, previous);
  assert.equal(notices(await p.request('prompts', a)).length, 1);
  assert.deepEqual(notices(await p.request('prompts', modelStep('session-b', actual, null))), []);
  const before = await inspectSelection(p, 'session-a');
  const b = await inspectSelection(p, 'session-b');
  assert.equal(b.header, null);
  assert.equal(b.state.lastUsed, null);
  assert.deepEqual((await inspectSelection(p, 'session-a')), before);
  await p.request('prompts', modelStep('no-ui', actual, null, {
    hostContext: { sessionId: 'no-ui', lastModelRequest: null },
  }));
  const empty = await inspectSelection(p, 'no-ui');
  assert.equal(empty.header, null);
  assert.deepEqual(empty.state, { lastUsed: null, pending: null });
  assert.deepEqual(empty.wire, { lastUsed: null, next: null });
});

test('model selection read-only routes strip secrets and helper disposal removes only its listener', async t => {
  const p = await open(t, 'model-selection');
  const previous = selection('route', 'before', 'low'), actual = selection('route', 'after', 'high');
  const params = modelStep('readonly', { ...actual, apiKey: 'model-selection-secret' }, previous);
  params.hostContext.model.apiKey = 'model-selection-secret';
  params.hostContext.lastModelRequest = { ...previous, token: 'model-selection-secret', messages: ['model-selection-secret'] };
  params.hostContext.credentials = { token: 'model-selection-secret' };
  params.messages = [{ role: 'user', content: 'model-selection-secret' }];
  const result = await p.request('prompts', params);
  assert.equal(notices(result).length, 1);
  const state = await inspectSelection(p, 'readonly');
  assert.deepEqual(state.header, previous);
  assert.equal(state.headerReadonly, true);
  assert.equal(state.seen.readonly, true);
  assert.deepEqual(state.seen.selection, actual);
  assert.ok(!JSON.stringify({ result, state, init: p.init }).includes('model-selection-secret'));
  assert.ok(!p.stderr().includes('model-selection-secret'));
  const dispose = () => p.request('command', { name: 'model-selection-dispose' });
  assert.equal((await dispose()).text, 'disposed');
  const once = await p.request('status');
  assert.equal(once.registeredPrompts, p.init.registeredPrompts - 1);
  await dispose();
  assert.equal((await p.request('status')).registeredPrompts, once.registeredPrompts);
  const after = await p.request('prompts', { ...params, scope: { sessionId: 'readonly', turnId: 'after-dispose' } });
  assert.deepEqual(notices(after), []);
  assert.equal((await inspectSelection(p, 'readonly')).seen.calls, 2);
});

test('model selection empty first-step decisions add no switch notice', async t => {
  const p = await open(t, 'model-selection');
  await p.request('command', { name: 'model-selection-mode', sessionId: 'empty', args: 'empty' });
  const result = await p.request('prompts', modelStep('empty', selection('route', 'after'), selection('route', 'before')));
  assert.deepEqual(notices(result), []);
});
