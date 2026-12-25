import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { spawn } from 'node:child_process';
import { cp, mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { createPicker } from '../../app/src/main/assets/plugin_host/picker.mjs';
import { NativeAdapter } from '../../app/src/main/assets/plugin_host/native-adapter.mjs';
import { normalize } from '../../app/src/main/assets/plugin_host/native/effects.js';
import { LIMITS } from '../../app/src/main/assets/plugin_host/native/limits.js';
import { apply } from './plugin_host-fixtures/files/lib/index.js';

function fixture() {
  const pkg = 'dsh-go-example-files';
  const listeners = new Set();
  const patches = [];
  const rec = { pkg, uid: {}, stamp: '1', parsed: { capabilities: ['files'], items: { panels: [{ id: 'files' }] } } };
  let panel, current;
  const core = { limits: LIMITS,
    plugin: name => name === pkg ? rec : undefined,
    stateOf: () => 'ok',
    registration: (name, kind, id) => name === pkg && kind === 'panels' && id === 'files' ? current : undefined,
    onChanged: fn => { listeners.add(fn); return () => listeners.delete(fn); },
    admitInvoke: () => () => {},
    success() {}, violation() {},
    patchFeed: (...args) => patches.push(args),
  };
  const ctx = { inject: (_, fn) => fn(ctx), dshGo: {
    panel: (_, definition) => { panel = definition; },
    readPickedFile: handle => core.pickedFileRead(pkg, handle),
  } };
  apply(ctx);
  current = { def: panel, token: {} };
  const picker = createPicker(core);
  const scope = { key: '{}', scope: {} };
  function bind(result, source = { id: 'files', surface: 'panel' }) {
    const captured = picker.capture(rec, { kind: 'panels', registration: current, panel: current,
      viewReg: { kind: 'panels', ...current } });
    const norm = normalize(result, { panels: new Set(['files']), source: 'files', userGesture: true,
      capabilities: { declared: ['files'], features: picker.features } });
    norm.effects = picker.bind(norm.effects, rec, scope, 'en', source, norm.issues, captured);
    return norm;
  }
  return { picker, core, rec, panel, bind, patches,
    replace: () => { current = { def: panel, token: {} }; for (const fn of listeners) fn(); } };
}

async function send(picker, request, bytes, name = 'snapshot.txt') {
  const start = await picker.request('picker.begin', { request, name, mediaType: 'text/plain', bytes: bytes.length });
  for (let offset = 0; offset < bytes.length; offset += start.chunkBytes) {
    await picker.request('picker.chunk', { upload: start.upload, data: bytes.subarray(offset, offset + start.chunkBytes).toString('base64') });
  }
  return picker.request('picker.end', { upload: start.upload });
}

test('unchanged upstream file example hashes real chunked bytes inside its exact callback', async () => {
  const f = fixture();
  try {
    const norm = f.bind(f.panel.actions.chooseFiles());
    assert.deepEqual(norm.issues, []);
    const effect = norm.effects[0];
    assert.match(effect.request, /^[A-Za-z0-9_-]{32}$/);
    assert.equal(effect.maxBytes, 8 * 1024 * 1024);
    const bytes = Buffer.from('Maple Code · real selected content\n'.repeat(3000));
    const uploaded = await send(f.picker, effect.request, bytes, 'private/device/path/中文.txt');
    assert.equal(uploaded.file.name, '中文.txt');
    assert.equal(uploaded.file.bytes, bytes.length);
    assert.throws(() => f.core.pickedFileRead(f.rec.pkg, uploaded.file.handle), /no longer readable/);
    const reply = await f.picker.request('picker.complete', { request: effect.request, status: 'selected' });
    assert.equal(reply.effects[0].type, 'patch');
    assert.equal(reply.effects[0].data.files[0].subtitle, createHash('sha256').update(bytes).digest('hex'));
    assert.equal(f.patches.length, 1);
    assert.throws(() => f.core.pickedFileRead(f.rec.pkg, uploaded.file.handle), /no longer readable/);
    await assert.rejects(f.picker.request('picker.complete', { request: effect.request, status: 'selected' }), /No active file selection/);
  } finally { f.picker.dispose(); }
});

test('cancel during an upload retires its callback and a later selection works', async () => {
  const f = fixture();
  try {
    const first = f.bind(f.panel.actions.chooseImages()).effects[0];
    const upload = await f.picker.request('picker.begin', { request: first.request, name: 'image.png', mediaType: 'image/png' });
    await f.picker.request('picker.chunk', { upload: upload.upload, data: Buffer.from([1, 2, 3]).toString('base64') });
    const cancelled = await f.picker.request('picker.complete', { request: first.request, status: 'cancelled' });
    assert.deepEqual(cancelled.effects, []);
    await assert.rejects(f.picker.request('picker.end', { upload: upload.upload }), /No active file upload/);
    const next = f.bind(f.panel.actions.chooseFiles()).effects[0];
    await send(f.picker, next.request, Buffer.alloc(0));
    const reply = await f.picker.request('picker.complete', { request: next.request, status: 'selected' });
    assert.equal(reply.effects[0].data.files[0].trailing, '0 B');
  } finally { f.picker.dispose(); }
});

test('invalid chunks and replaced registrations never deliver selected bytes', async () => {
  const f = fixture();
  try {
    const first = f.bind(f.panel.actions.chooseFiles()).effects[0];
    const upload = await f.picker.request('picker.begin', { request: first.request, name: 'file', mediaType: 'application/octet-stream' });
    await assert.rejects(f.picker.request('picker.chunk', { upload: upload.upload, data: '====' }), /Invalid file chunk/);
    await assert.rejects(f.picker.request('picker.chunk', { upload: upload.upload, data: Buffer.alloc(24577).toString('base64') }), /Invalid file chunk/);
    await f.picker.request('picker.complete', { request: first.request, status: 'error' });
    const next = f.bind(f.panel.actions.chooseFiles()).effects[0];
    await send(f.picker, next.request, Buffer.from('not delivered'));
    f.replace();
    await assert.rejects(f.picker.request('picker.complete', { request: next.request, status: 'selected' }), /No active file selection/);
    assert.equal(f.patches.length, 0);
  } finally { f.picker.dispose(); }
});

test('prompt continuation validates typed values and is consumed once', async () => {
  const f = fixture();
  f.panel.actions.answer = (_, event) => event.value;
  try {
    const prompt = f.bind({ type: 'prompt', action: 'answer', title: 'Details', fields: [
      { name: 'text', type: 'text', label: 'Text', required: true, maxLength: 5 },
      { name: 'n', type: 'number', label: 'Number', min: 0, max: 4 },
      { name: 'flag', type: 'toggle', label: 'Toggle' },
    ] }).effects[0];
    assert.ok(prompt.promptId);
    const body = { pkg: f.rec.pkg, id: 'files', surface: 'panel', action: 'answer', value: { submitted: true,
      values: { text: 'Hi😀', n: 3, flag: false, ignored: '/device/path' } } };
    assert.throws(() => f.picker.consume(prompt.promptId, { ...body, value: { submitted: true, values: { text: '' } } }), /required/);
    const consumed = f.picker.consume(prompt.promptId, body);
    assert.deepEqual(consumed.value, { submitted: true, values: { text: 'Hi😀', n: 3, flag: false } });
    assert.equal(await consumed.fn({}, { value: consumed.value }), consumed.value);
    assert.throws(() => f.picker.consume(prompt.promptId, body), /no active prompt/);
  } finally { f.picker.dispose(); }
});

test('gestureless selections are rejected before a picker is bound', () => {
  const f = fixture();
  try {
    const norm = normalize(f.panel.actions.chooseFiles(), { panels: new Set(['files']), source: 'files',
      capabilities: { declared: ['files'], features: f.picker.features } });
    assert.deepEqual(norm.effects, []);
    assert.equal(norm.violation, true);
  } finally { f.picker.dispose(); }
});

test('adapter prompt continuation retains original scope, locale and captured callback', async () => {
  const f = fixture();
  f.rec.parsed.wants = [];
  f.panel.actions.ask = () => ({ type: 'prompt', action: 'answer', title: 'Details', fields: [
    { name: 'text', type: 'text', label: 'Text', required: true },
  ] });
  f.panel.actions.answer = (scope, event) => ({ copy: `${scope.sessionId}|${event.locale}|${event.value.values.text}` });
  const adapter = new NativeAdapter(f.core, f.rec.pkg);
  adapter.picker = f.picker;
  try {
    const first = await adapter.invoke({ v: 1, pkg: f.rec.pkg, id: 'files', surface: 'panel',
      action: 'ask', userGesture: true, locale: 'en', scope: { sessionId: 'original-session' } });
    const promptId = first.effects[0].promptId;
    f.panel.actions.answer = () => ({ copy: 'replaced function must not run' });
    const result = await adapter.invoke({ v: 1, pkg: f.rec.pkg, id: 'files', surface: 'panel', action: 'answer',
      promptId, userGesture: true, locale: 'zh-Hans', scope: { sessionId: 'different-session' },
      value: { submitted: true, values: { text: 'actual typed value' } } });
    assert.deepEqual(result.effects, [{ type: 'copy', text: 'original-session|en|actual typed value' }]);
    await assert.rejects(adapter.invoke({ v: 1, pkg: f.rec.pkg, id: 'files', surface: 'panel', action: 'answer',
      promptId, value: { submitted: false }, scope: {} }), /no active prompt/);
  } finally { f.picker.dispose(); }
});

test('real stdio host loads the unchanged example and returns its file digest patch', async () => {
  const host = fileURLToPath(new URL('../../app/src/main/assets/plugin_host/host.mjs', import.meta.url));
  const temporary = await mkdtemp(join(tmpdir(), 'maple-picker-host-'));
  const dir = join(temporary, 'package');
  await cp(fileURLToPath(new URL('./plugin_host-fixtures/files', import.meta.url)), dir, { recursive: true });
  const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
    '--allow-fs-read=' + dir, '--allow-fs-write=' + dir, host, dir], { stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
  const exited = new Promise(resolve => child.once('exit', resolve));
  const pending = new Map();
  let next = 0, output = '', errors = '';
  child.stderr.on('data', data => { errors += data; });
  child.stdout.on('data', data => {
    output += data;
    let end;
    while ((end = output.indexOf('\n')) >= 0) {
      const response = JSON.parse(output.slice(0, end));
      output = output.slice(end + 1);
      const waiter = pending.get(response.id);
      pending.delete(response.id);
      clearTimeout(waiter?.timer);
      if (response.error) waiter?.reject(Error(response.error)); else waiter?.resolve(response.result);
    }
  });
  child.on('exit', code => {
    for (const waiter of pending.values()) { clearTimeout(waiter.timer); waiter.reject(Error(`Host exited ${code}: ${errors}`)); }
    pending.clear();
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++next;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(`RPC timed out ${op}: ${errors}`)); }, 5000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  try {
    const initialized = await request('init', { config: {}, locale: 'en', app: '2.3.3' });
    assert.equal(initialized.native.pkg, 'dsh-go-example-files');
    const view = await request('view', { id: 'files', scope: {} });
    assert.equal(view.view.type, 'stack');
    const invocation = await request('invoke', { v: 1, pkg: 'dsh-go-example-files', id: 'files', surface: 'panel',
      action: 'chooseFiles', scope: {}, userGesture: true });
    const effect = invocation.effects[0];
    assert.equal(effect.type, 'pickFile');
    assert.match(effect.request, /^[A-Za-z0-9_-]{32}$/);
    const content = Buffer.from('Selected through Maple stdio 🌲\n'.repeat(1000));
    const start = await request('picker.begin', { request: effect.request, name: '真实文件.txt', mediaType: 'text/plain', bytes: content.length });
    for (let offset = 0; offset < content.length; offset += start.chunkBytes) {
      await request('picker.chunk', { upload: start.upload, data: content.subarray(offset, offset + start.chunkBytes).toString('base64') });
    }
    await request('picker.end', { upload: start.upload });
    const result = await request('picker.complete', { request: effect.request, status: 'selected' });
    assert.deepEqual(result.issues, []);
    assert.equal(result.effects[0].data.files[0].subtitle, createHash('sha256').update(content).digest('hex'));
    assert.equal(result.effects[0].data.files[0].title, '真实文件.txt');
  } finally {
    child.stdin.end();
    await exited;
    await rm(temporary, { recursive: true, force: true });
  }
});
