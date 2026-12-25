import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { cp, mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const here = dirname(fileURLToPath(import.meta.url));
const host = resolve(here, '../../app/src/main/assets/plugin_host/host.mjs');
const pkg = 'maple-plugin-fence-fixture';
const scope = { sessionId: 'session-a', messageId: 'message-a', backend: 'dsh' };

async function open(t, options = {}) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-fence-'));
  await cp(join(here, 'plugin_host-fixtures/fences'), join(dir, 'package'), { recursive: true });
  const directory = join(dir, 'package');
  const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
    '--allow-fs-read=' + directory, '--allow-fs-write=' + directory, host, directory], { stdio: ['pipe', 'pipe', 'pipe'] });
  let serial = 0, stderr = '';
  const pending = new Map();
  child.stderr.on('data', value => { stderr += value; });
  createInterface({ input: child.stdout }).on('line', line => {
    const response = JSON.parse(line);
    const request = pending.get(response.id);
    if (!request) return;
    pending.delete(response.id);
    clearTimeout(request.timer);
    if (response.error) request.reject(Error(response.error));
    else request.resolve(response.result);
  });
  const exited = new Promise(resolve => child.once('exit', resolve));
  child.once('exit', () => {
    for (const request of pending.values()) { clearTimeout(request.timer); request.reject(Error(stderr)); }
    pending.clear();
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 7000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  t.after(async () => { child.stdin.end(); await exited; await rm(dir, { recursive: true, force: true }); });
  const initialized = await request('init', options);
  const fence = (content = 'original\n中文 😀', extra = {}) => request('fence', {
    v: 1, pkg, id: 'card', language: 'maple-card', content, scope, locale: 'zh-Hans', ...extra,
  });
  return { initialized, request, fence };
}

test('declared custom fence executes original content and callback with exact message scope', async t => {
  const p = await open(t);
  const declared = p.initialized.native.contributes['message.fences'];
  assert.equal(declared.length, 1);
  assert.equal(declared[0].ready, true);
  const source = 'original\n中文 😀';
  const view = await p.fence(source);
  assert.equal(view.view.children[0].value, source);
  assert.deepEqual(view.data.scope, scope);
  assert.equal(view.data.surface, 'message.fences');
  assert.equal(view.data.locale, 'zh-Hans');
  assert.equal(view.data.omitted, undefined);
  assert.equal(view.live, false);
  const reply = await p.request('invoke', { v: 1, pkg, id: 'card', surface: 'message.fences',
    action: 'copy', value: { text: source }, scope, userGesture: true });
  assert.equal(reply.effects[0].text, source);
});

test('ordinary languages, unlisted custom languages, invalid scope and large inputs never render', async t => {
  const p = await open(t);
  for (const language of ['json', 'python', 'html', 'dsh-ui', 'maple-unknown', 'MAPLE-CARD']) {
    await assert.rejects(p.fence('private', { language }), /language/);
  }
  await assert.rejects(p.fence('private', { pkg: 'other-package' }), /Package/);
  await assert.rejects(p.fence('private', { v: 2 }), /version/);
  await assert.rejects(p.fence('private', { scope: { sessionId: 12 } }), /scope/);
  await assert.rejects(p.fence('😀'.repeat(4097)), /limit|bytes/);
  assert.equal((await p.fence()).data.calls, 1);
});

test('fence cache coalesces requests and isolates source, message, locale and registration generation', async t => {
  const p = await open(t);
  const [first, duplicate] = await Promise.all([p.fence(), p.fence()]);
  assert.equal(first.data.calls, 1);
  assert.equal(duplicate.data.calls, 1);
  assert.equal((await p.fence()).data.calls, 1);
  assert.equal((await p.fence('different')).data.calls, 2);
  assert.equal((await p.fence(undefined, { scope: { ...scope, messageId: 'message-b' } })).data.calls, 3);
  assert.equal((await p.fence(undefined, { locale: 'en' })).data.calls, 4);
  assert.equal((await p.fence(undefined, { refresh: true })).data.calls, 5);
  await p.request('command', { name: 'replace' });
  assert.equal((await p.fence()).data.generation, 2);
  const stale = p.fence('expired');
  const rejection = assert.rejects(stale, /expired/);
  await new Promise(resolve => setTimeout(resolve, 25));
  await p.request('command', { name: 'replace' });
  await rejection;
});

test('fence invalid and oversized results fail while subsequent valid blocks still render', async t => {
  const p = await open(t);
  for (const content of ['invalid-view', 'oversized', 'invalid-data', 'oversized-data']) {
    await assert.rejects(p.fence(content), /object|bytes/);
    assert.equal((await p.fence('valid-' + content)).view.type, 'stack');
  }
  await assert.rejects(p.fence('slow'), /timed out/);
});

test('capability negotiation can disable fences explicitly', async t => {
  const p = await open(t, { surfaces: [] });
  await assert.rejects(p.fence(), /capabilities/);
});
