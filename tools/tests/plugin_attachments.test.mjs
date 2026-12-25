import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, mkdtemp, readFile, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { createAttachments } from '../../app/src/main/assets/plugin_host/attachments.mjs';
import { NativeAdapter } from '../../app/src/main/assets/plugin_host/native-adapter.mjs';
import { normalize } from '../../app/src/main/assets/plugin_host/native/effects.js';
import { LIMITS } from '../../app/src/main/assets/plugin_host/native/limits.js';

const CHUNK_BYTES = 24 * 1024;

function fixture(t, limits = {}) {
  const pkg = 'maple-attachment-fixture', listeners = new Set();
  const rec = { pkg, uid: {}, stamp: '1', parsed: { capabilities: ['attach'], wants: [],
    items: { panels: [{ id: 'files' }] } } };
  const panel = { token: {}, def: { actions: {} } };
  const core = { limits: { ...LIMITS, ...limits },
    plugin: name => name === pkg ? rec : undefined,
    stateOf: () => 'ok',
    registration: (name, kind, id) => name === pkg && kind === 'panels' && id === 'files' ? panel : undefined,
    onChanged: fn => { listeners.add(fn); return () => listeners.delete(fn); },
    admitInvoke: () => () => {}, success() {}, violation() {},
  };
  const attachments = createAttachments(core, pkg);
  const adapter = new NativeAdapter(core, pkg);
  adapter.attachments = attachments;
  t.after(() => attachments.dispose());
  function bind(result, options = {}) {
    const norm = normalize(result, { panels: new Set(['files']), source: 'files', userGesture: true,
      capabilities: { declared: rec.parsed.capabilities, features: attachments.features }, ...options });
    norm.effects = attachments.bind(norm.effects, rec, norm.issues);
    return norm;
  }
  return { core, rec, adapter, attachments, panel, bind,
    stage: (body, extra = {}) => core.stageAttachmentFn(pkg, { name: 'result.bin', body, ...extra }),
    changed: () => { for (const fn of listeners) fn(); } };
}

function consume(adapter, src) {
  const chunks = [];
  let offset = 0, reply;
  do {
    reply = adapter.readAttachment({ src, offset, maxBytes: CHUNK_BYTES });
    assert.equal(reply.offset, offset);
    const chunk = Buffer.from(reply.data, 'base64');
    assert.ok(chunk.length > 0 && chunk.length <= CHUNK_BYTES);
    chunks.push(chunk);
    offset += chunk.length;
    assert.equal(reply.eof, offset === reply.bytes);
  } while (!reply.eof);
  return { ...reply, body: Buffer.concat(chunks) };
}

async function assets(t, f) {
  const root = await mkdtemp(join(tmpdir(), 'maple-attachments-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  f.rec.parsed.assetsDir = join(root, 'assets');
  await mkdir(f.rec.parsed.assetsDir);
  const body = await readFile(new URL('./plugin_host-fixtures/album/assets/stickers/sunset.png', import.meta.url));
  await writeFile(join(f.rec.parsed.assetsDir, 'picture.png'), body);
  return { root, body, file: join(f.rec.parsed.assetsDir, 'picture.png') };
}

test('staged bytes are immutable, bound to an action and consumed by ordered 24 KiB chunks', t => {
  const f = fixture(t);
  const body = Buffer.from('Maple Code attachment\n'.repeat(4000));
  const expected = Buffer.from(body);
  const src = f.stage(body, { name: 'private/path/original.bin', mediaType: 'text/plain' });
  body.fill(0);
  assert.throws(() => f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
  const norm = f.bind({ type: 'attach', src, name: 'private/device/结果.txt' });
  assert.deepEqual(norm.issues, []);
  assert.deepEqual(norm.effects, [{ type: 'attach', src, name: '结果.txt', mediaType: 'text/plain', bytes: expected.length }]);
  const reply = consume(f.adapter, src);
  assert.equal(reply.name, '结果.txt');
  assert.equal(reply.mediaType, 'text/plain');
  assert.deepEqual(reply.body, expected);
  assert.throws(() => f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
  assert.equal(f.bind({ type: 'attach', src, name: 'again' }).effects.length, 0);
});

test('invalid, oversized, skipped and replayed chunks do not advance the consumer', t => {
  const f = fixture(t);
  const src = f.stage(Buffer.alloc(CHUNK_BYTES + 5, 9));
  f.bind({ type: 'attach', src, name: 'bytes.bin' });
  for (const params of [
    { offset: -1, maxBytes: CHUNK_BYTES }, { offset: 1, maxBytes: CHUNK_BYTES },
    { offset: 0, maxBytes: CHUNK_BYTES + 1 }, { offset: 0, maxBytes: 0 },
    { offset: '0', maxBytes: CHUNK_BYTES }, { offset: 0, maxBytes: 1.5 },
  ]) assert.throws(() => f.adapter.readAttachment({ src, ...params }), /Invalid attachment chunk/);
  const first = f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES });
  assert.equal(first.eof, false);
  assert.equal(Buffer.from(first.data, 'base64').length, CHUNK_BYTES);
  assert.throws(() => f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES }), /Invalid attachment chunk/);
  assert.equal(f.adapter.readAttachment({ src, offset: CHUNK_BYTES, maxBytes: CHUNK_BYTES }).eof, true);
});

test('capability, negotiation, plugin and connection bindings are enforced', t => {
  const f = fixture(t), other = fixture(t);
  const src = f.stage(Buffer.from('private bytes'));
  assert.equal(other.bind({ type: 'attach', src, name: 'other.bin' }).effects.length, 0);
  assert.equal(f.bind({ type: 'attach', src, name: 'no gesture' }, { userGesture: false }).effects.length, 0);
  assert.equal(f.bind({ type: 'attach', src, name: 'not negotiated' }, {
    capabilities: { declared: ['attach'], features: [] },
  }).effects.length, 0);
  f.bind({ type: 'attach', src, name: 'mine.bin' });
  assert.throws(() => f.adapter.readAttachment({ pkg: 'another-plugin', src, offset: 0, maxBytes: CHUNK_BYTES }), /Package does not match/);
  assert.throws(() => f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES, features: [] }), /not supported/);
  assert.equal(f.bind({ type: 'attach', src, name: 'duplicate.bin' }).effects.length, 0);
  f.rec.parsed.capabilities = [];
  assert.throws(() => f.stage(Buffer.from('x')), /must declare the attach capability/);
  assert.throws(() => f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES }), /not supported/);
});

test('attachment limits cover retained chunks and release their budget at EOF', t => {
  const f = fixture(t, { attachmentBytes: 8, attachmentPoolBytes: 10, attachmentPerPlugin: 2 });
  assert.throws(() => f.stage(Buffer.alloc(0)), /1..8 bytes/);
  assert.throws(() => f.stage(Buffer.alloc(9)), /1..8 bytes/);
  const first = f.stage(Buffer.alloc(6));
  f.bind({ type: 'attach', src: first, name: 'first' });
  f.adapter.readAttachment({ src: first, offset: 0, maxBytes: 3 });
  assert.throws(() => f.stage(Buffer.alloc(5)), /pool budget/);
  const second = f.stage(Buffer.alloc(4));
  assert.throws(() => f.stage(Buffer.alloc(1)), /at most 2/);
  f.adapter.readAttachment({ src: first, offset: 3, maxBytes: 3 });
  assert.match(f.stage(Buffer.alloc(6)), /^stage:/);
  assert.match(second, /^stage:/);
});

test('plugin replacement, expiry and process disposal retire all attachment grants', async t => {
  const f = fixture(t, { attachmentTtlMs: 20 });
  const first = f.stage(Buffer.from('first'));
  f.bind({ type: 'attach', src: first, name: 'first' });
  f.rec.stamp = '2';
  f.changed();
  assert.throws(() => f.adapter.readAttachment({ src: first, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
  const next = f.stage(Buffer.from('expires'));
  f.bind({ type: 'attach', src: next, name: 'next' });
  await new Promise(resolve => setTimeout(resolve, 40));
  assert.throws(() => f.adapter.readAttachment({ src: next, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
  const last = f.stage(Buffer.from('dispose'));
  f.bind({ type: 'attach', src: last, name: 'last' });
  f.attachments.dispose();
  assert.equal(f.core.stageAttachmentFn, undefined);
  assert.throws(() => f.adapter.readAttachment({ src: last, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
});

test('asset attachments require an action grant and deliver an immutable safe image snapshot', async t => {
  const f = fixture(t), a = await assets(t, f);
  const src = 'asset:picture.png';
  assert.throws(() => f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
  const norm = f.bind({ type: 'attach', src, name: 'picture.png', mediaType: 'text/html' });
  assert.deepEqual(norm.issues, []);
  assert.equal(norm.effects[0].mediaType, 'image/png');
  assert.equal(norm.effects[0].bytes, a.body.length);
  await writeFile(a.file, Buffer.from('changed after the action'));
  assert.deepEqual(consume(f.adapter, src).body, a.body);
  assert.throws(() => f.adapter.readAttachment({ src, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
  assert.equal(f.bind({ type: 'attach', src: 'asset:../picture.png', name: 'bad.png' }).effects.length, 0);
  await writeFile(join(f.rec.parsed.assetsDir, 'private.txt'), 'not an image');
  assert.equal(f.bind({ type: 'attach', src: 'asset:private.txt', name: 'bad.png' }).effects.length, 0);
  assert.equal(f.bind({ type: 'attach', src: 'asset:missing.png', name: 'missing.png' }).effects.length, 0);
});

test('asset snapshots share staging budgets and reject symlinks outside assets', async t => {
  const f = fixture(t, { attachmentPerPlugin: 1 }), a = await assets(t, f);
  const src = f.stage(Buffer.from('occupy slot'));
  assert.equal(f.bind({ type: 'attach', src: 'asset:picture.png', name: 'picture.png' }).effects.length, 0);
  f.bind({ type: 'attach', src, name: 'slot' });
  consume(f.adapter, src);
  assert.equal(f.bind({ type: 'attach', src: 'asset:picture.png', name: 'picture.png' }).effects.length, 1);
  consume(f.adapter, 'asset:picture.png');
  const outside = join(a.root, 'outside');
  await mkdir(outside);
  await writeFile(join(outside, 'secret.png'), a.body);
  try { await symlink(outside, join(f.rec.parsed.assetsDir, 'linked'), 'junction'); }
  catch (error) { if (['EPERM', 'EACCES'].includes(error.code)) return t.skip('Directory symlinks are unavailable'); throw error; }
  assert.equal(f.bind({ type: 'attach', src: 'asset:linked/secret.png', name: 'secret.png' }).effects.length, 0);
});

test('NativeAdapter binds dynamic, deferred and static invocation effects', async t => {
  const f = fixture(t), a = await assets(t, f);
  f.panel.def.actions.attach = () => ({ type: 'attach', src: f.stage(Buffer.from('from action')), name: 'action.txt' });
  const invoke = action => f.adapter.invoke({ surface: 'panel', id: 'files', action, userGesture: true, scope: {} });
  const first = await invoke('attach');
  assert.equal(consume(f.adapter, first.effects[0].src).body.toString(), 'from action');
  f.panel.def.actions.deferred = () => ({ pending: true, result: async () => ({ type: 'attach',
    src: f.stage(Buffer.from('from deferred')), name: 'deferred.txt' }) });
  const deferred = await invoke('deferred');
  assert.equal(deferred.deferred, true);
  assert.equal(consume(f.adapter, deferred.effects[0].src).body.toString(), 'from deferred');
  f.rec.parsed.items['composer.actions'] = [{ id: 'picture', effect: { type: 'attach', src: 'asset:picture.png', name: 'picture.png' } }];
  const fixed = await f.adapter.invoke({ surface: 'composer.actions', id: 'picture', scope: {} });
  assert.deepEqual(consume(f.adapter, fixed.effects[0].src).body, a.body);
});

test('real stdio host exposes attach and streams staged action bytes once', async t => {
  const host = fileURLToPath(new URL('../../app/src/main/assets/plugin_host/host.mjs', import.meta.url));
  const dir = await mkdtemp(join(tmpdir(), 'maple-attachment-host-'));
  await writeFile(join(dir, 'package.json'), JSON.stringify({ name: 'maple-attachment-stdio', version: '1.0.0',
    type: 'module', main: 'index.mjs', dshGo: { v: 1, capabilities: ['attach'], contributes: {
      panels: [{ id: 'attachments', title: 'Attachments', icon: 'folder', placement: ['chat.panel'] }],
    } } }));
  await writeFile(join(dir, 'index.mjs'), `export function apply(ctx) {
    ctx.inject(['dshGo'], ctx => ctx.dshGo.panel('attachments', { view: { type: 'text', text: 'Attachments' },
      actions: { download: () => ({ type: 'attach', name: 'export.txt', mediaType: 'text/plain',
        src: ctx.dshGo.stageAttachment({ name: 'export.txt', mediaType: 'text/plain', body: Buffer.from('stdio chunk\\n'.repeat(5000)) }) }) } }));
  }`);
  const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
    '--allow-fs-read=' + dir, '--allow-fs-write=' + dir, host, dir], { stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
  const exited = new Promise(resolve => child.once('exit', resolve));
  let sequence = 0, output = '', errors = '';
  const pending = new Map();
  child.stderr.on('data', data => { errors += data; });
  child.stdout.on('data', data => {
    output += data;
    let end;
    while ((end = output.indexOf('\n')) >= 0) {
      const message = JSON.parse(output.slice(0, end));
      output = output.slice(end + 1);
      const entry = pending.get(message.id);
      if (!entry) continue;
      pending.delete(message.id);
      clearTimeout(entry.timer);
      if (message.error) entry.reject(Error(message.error)); else entry.resolve(message.result);
    }
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++sequence;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(`Host request timed out: ${op}\n${errors}`)); }, 10000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  t.after(async () => {
    for (const entry of pending.values()) { clearTimeout(entry.timer); entry.reject(Error('Host closed')); }
    pending.clear();
    child.kill();
    await exited;
    await rm(dir, { recursive: true, force: true });
  });
  const initialized = await request('init');
  assert.ok(initialized.features.includes('attach'));
  assert.ok(initialized.native.capabilities.includes('attach'));
  const invoked = await request('invoke', { surface: 'panel', id: 'attachments', action: 'download', userGesture: true, scope: {} });
  assert.deepEqual(invoked.issues, []);
  const src = invoked.effects[0].src, chunks = [];
  let offset = 0, reply;
  do {
    reply = await request('attachment.read', { src, offset, maxBytes: CHUNK_BYTES });
    assert.equal(reply.offset, offset);
    const chunk = Buffer.from(reply.data, 'base64');
    chunks.push(chunk);
    offset += chunk.length;
  } while (!reply.eof);
  assert.equal(reply.bytes, offset);
  assert.equal(Buffer.concat(chunks).toString(), 'stdio chunk\n'.repeat(5000));
  await assert.rejects(request('attachment.read', { src, offset: 0, maxBytes: CHUNK_BYTES }), /No active attachment/);
});
