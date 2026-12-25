import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { cp, mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as delay } from 'node:timers/promises';
import { test } from 'node:test';
import { NativeAdapter } from '../../app/src/main/assets/plugin_host/native-adapter.mjs';
import { LIMITS } from '../../app/src/main/assets/plugin_host/native/limits.js';
import { queryMentions } from '../../app/src/main/assets/plugin_host/mentions.mjs';

function fixture(callback, limits = {}) {
  const pkg = 'fixture-mentions';
  const rec = { pkg, uid: {}, stamp: '1', parsed: { items: { 'composer.mentions': [
    { id: 'memo', prefix: 'memo' }, { id: 'docs', prefix: 'docs' },
  ] } } };
  const violations = [], calls = [];
  let current = { def: (...args) => { calls.push(args); return callback(...args); }, token: {} };
  const core = { limits: { ...LIMITS, ...limits }, plugin: () => rec, stateOf: () => 'ok',
    registration: (_, kind, id) => kind === 'mentions' && id === 'memo' ? current : undefined,
    violation: (...args) => violations.push(args), success() {},
  };
  const adapter = new NativeAdapter(core, pkg);
  return { core, adapter, calls, violations, rec,
    run: (params = {}, signal) => queryMentions(core, adapter, { v: 1, query: 'actual-query',
      scope: { sessionId: 'session-A' }, locale: 'zh-Hans', ...params }, signal),
    replace: () => { current = { ...current, token: {} }; },
  };
}

test('registered callback gets only query plus exact session and declared context', async () => {
  const f = fixture((query, scope, context) => [{ label: query, insertText: 'actual result', detail: scope.sessionId }]);
  const result = await f.run({ prefix: 'memo', draft: 'must never be forwarded' });
  assert.equal(result.items[0].insertText, 'actual result');
  assert.equal(f.calls.length, 1);
  assert.equal(f.calls[0][0], 'actual-query');
  assert.deepEqual(f.calls[0][1], { sessionId: 'session-A' });
  assert.deepEqual(Object.keys(f.calls[0][2]).sort(), ['id', 'locale', 'prefix', 'signal', 'surface']);
  assert.equal(JSON.stringify(f.calls).includes('must never be forwarded'), false);
  assert.equal((await f.run({ prefix: 'docs' })).items.length, 0);
});

test('protocol/session validation and Unicode query budgets run before callbacks', async () => {
  const f = fixture(query => [{ label: 'Result', insertText: query }]);
  await assert.rejects(f.run({ v: 2 }), /protocol version/);
  await assert.rejects(f.run({ scope: {} }), /require a session/);
  await assert.rejects(f.run({ prefix: 'FILE' }), /Invalid mention prefix/);
  await assert.rejects(f.run({ query: '😀'.repeat(129) }), /128/);
  assert.equal(f.calls.length, 0);
  assert.equal((await f.run({ query: '😀'.repeat(128) })).items.length, 1);
});

test('unnegotiated surfaces, unsupported requirements and other backends are not queried', async () => {
  const f = fixture(() => []);
  assert.deepEqual((await f.run({ surfaces: [] })).items, []);
  f.rec.parsed.items['composer.mentions'][0].requires = ['missing-feature'];
  assert.deepEqual((await f.run()).items, []);
  f.rec.parsed.items['composer.mentions'][0].requires = [];
  f.rec.parsed.items['composer.mentions'][0].backends = ['external'];
  assert.deepEqual((await f.run()).items, []);
  assert.equal(f.calls.length, 0);
});

test('responses follow upstream text, insertion, source and count limits', async () => {
  const rows = [
    { label: '  Hello\n\u0000world ', insertText: 'a\r\nb\u0000c', detail: 'detail\nline', icon: 'document' },
    { label: 'too long', insertText: '😀'.repeat(257) },
    { label: '   ', insertText: 'empty label' },
    ...Array.from({ length: 12 }, () => ({ label: '😀'.repeat(50), insertText: 'valid' })),
  ];
  const f = fixture(() => rows);
  const result = await f.run();
  assert.equal(result.items.length, 8);
  assert.deepEqual(result.items[0], { pkg: 'fixture-mentions', id: 'memo', prefix: 'memo', label: 'Hello world',
    insertText: 'a\nbc', detail: 'detail line', icon: 'document' });
  assert.equal([...result.items[1].label].length, 40);
  assert.ok(Buffer.byteLength(JSON.stringify(result)) <= LIMITS.mentionResponseBytes);
});

test('registration replacement retires the awaited callback result', async () => {
  let finish;
  const f = fixture(() => new Promise(resolve => { finish = resolve; }));
  const pending = f.run();
  await delay(0);
  f.replace();
  finish([{ label: 'late', insertText: 'stale' }]);
  assert.deepEqual((await pending).items, []);
});

test('timeout aborts the plugin signal and keeps the timeout outcome', async () => {
  let callbackSignal;
  const f = fixture((_, __, context) => { callbackSignal = context.signal; return new Promise(() => {}); }, { mentionTimeoutMs: 15 });
  const keepingNodeAlive = delay(100);
  const result = await f.run();
  assert.deepEqual(result.timedOut, ['fixture-mentions']);
  assert.equal(callbackSignal.aborted, true);
  assert.equal(f.violations[0][1], 'timeout');
  await keepingNodeAlive;
});

test('request cancellation propagates to the callback without reporting a plugin error', async () => {
  let callbackSignal;
  const f = fixture((_, __, context) => { callbackSignal = context.signal; return new Promise(() => {}); });
  const controller = new AbortController();
  const pending = f.run({}, controller.signal);
  await delay(0);
  controller.abort(Error('selection moved'));
  await assert.rejects(pending, /selection moved/);
  assert.equal(callbackSignal.aborted, true);
  assert.deepEqual(f.violations, []);
});

test('plugin errors are visible and the rate bucket bounds callbacks', async () => {
  const f = fixture(() => { throw Error('actual source failure'); }, { mentionBurst: 1, mentionPerSecond: 0 });
  const result = await f.run();
  assert.equal(result.issues[0].message, 'actual source failure');
  await assert.rejects(f.run(), /Too many mention queries/);
  assert.equal(f.calls.length, 1);
});

test('real stdio host loads both declared sources and returns their actual computed insertions', async () => {
  const host = fileURLToPath(new URL('../../app/src/main/assets/plugin_host/host.mjs', import.meta.url));
  const temporary = await mkdtemp(join(tmpdir(), 'maple-mentions-host-'));
  const dir = join(temporary, 'package');
  await cp(fileURLToPath(new URL('./plugin_host-fixtures/mentions', import.meta.url)), dir, { recursive: true });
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
    const timer = setTimeout(() => { pending.delete(id); reject(Error(`RPC timed out: ${errors}`)); }, 5000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  try {
    const initialized = await request('init', { config: {}, locale: 'en', app: '2.3.3' });
    assert.equal(initialized.native.contributes['composer.mentions'].filter(item => item.ready).length, 2);
    const params = { v: 1, query: '中文😀', scope: { sessionId: 'real-session' }, locale: 'en' };
    const filtered = await request('mentions', { ...params, prefix: 'memo' });
    assert.equal(filtered.items.length, 1);
    assert.equal(filtered.items[0].insertText, 'Selected(中文😀)');
    assert.equal(filtered.items[0].detail, 'real-session|memo|en|composer.mentions');
    const all = await request('mentions/query', params);
    assert.deepEqual(all.items.map(item => item.insertText), ['Selected(中文😀)', 'Document(中文😀)']);
  } finally {
    child.stdin.end();
    await exited;
    await rm(temporary, { recursive: true, force: true });
  }
});
