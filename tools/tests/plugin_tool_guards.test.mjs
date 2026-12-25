import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import test from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { businessEnv, preload } from './plugin_business_helpers.mjs';

const host = resolve(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/plugin_host/host.mjs');
const name = 'maple-tool-guards-fixture';
const fixture = String.raw`
import { defineTool } from '@deepseek-ai/dsh-tools';
export function apply(ctx) {
  const state = { trace: [], executed: [], observations: [], body: null, projections: 0 };
  ctx.tools.guard(exec => {
    state.trace.push('first:' + exec.name);
    state.observations.push({ name: exec.name, callId: exec.callId, rootCallId: exec.rootCallId,
      sessionId: exec.agent?.session?.id, definition: exec.definition?.name,
      parentName: exec.parent?.name, parentCallId: exec.parent?.callId,
      inheritedAgent: exec.parent ? exec.agent === exec.parent.agent : undefined,
      frozen: Object.isFrozen(exec) && Object.isFrozen(exec.arguments) &&
        (!exec.arguments.nested || Object.isFrozen(exec.arguments.nested)) });
    if (exec.arguments.mode === 'string') return 'FIRST_DENIAL';
  });
  ctx.tools.guard(exec => {
    state.trace.push('second:' + exec.name);
    switch (exec.arguments.mode) {
      case 'structured': return { reason: 'STRUCTURED_DENIAL', info: { policy: 'fixture', detail: { rule: 7 } } };
      case 'async': return Promise.resolve(undefined);
      case 'async-reject': return Promise.reject(Error('ASYNC_GUARD_REJECTION'));
      case 'throw': throw Error('GUARD_THROW');
      case 'null': return null;
      case 'false': return false;
      case 'number': return 1;
      case 'empty': return '';
      case 'blank': return '  ';
      case 'array': return ['denial'];
      case 'missing-reason': return {};
      case 'reason-type': return { reason: 7 };
      case 'info-null': return { reason: 'denial', info: null };
      case 'info-array': return { reason: 'denial', info: [] };
      case 'info-cycle': { const info = {}; info.self = info; return { reason: 'denial', info }; }
      case 'info-large': return { reason: 'denial', info: { text: 'x'.repeat(8192) } };
    }
  });
  ctx.tools.guard(exec => {
    state.trace.push('third:' + exec.name);
    if (exec.arguments.mode === 'last') return 'LAST_DENIAL';
  });
  const child = ctx.plugin(childCtx => {
    childCtx.tools.guard(exec => {
      state.trace.push('child:' + exec.name);
      if (exec.name === 'scoped_value') return 'SCOPED_DENIAL';
    });
  });
  ctx.tools.register({ name: 'legacy_value', execute(_args, exec) {
    state.executed.push('legacy_value');
    state.body = { name: exec.name, sessionId: exec.sessionId, rootCallId: exec.rootCallId,
      parentName: exec.parent?.name, parentCallId: exec.parent?.callId,
      inheritedAgent: exec.parent ? exec.agent === exec.parent.agent : undefined };
    return 'LEGACY_ALLOWED';
  } });
  ctx.tools.register(defineTool({
    name: 'typed_value', description: 'Independent typed guard fixture', parameters: {},
    output: { schema: { type: 'object', additionalProperties: false, properties: { ok: { type: 'boolean', required: true } } },
      render() { state.projections++; return [{ type: 'text', text: 'TYPED_ALLOWED' }]; },
      presentationMeta() { state.projections++; return { projected: true }; } },
    execute() { state.executed.push('typed_value'); return { ok: true }; },
  }));
  ctx.tools.register({ name: 'scoped_value', execute() { state.executed.push('scoped_value'); return 'SCOPED_ALLOWED'; } });
  ctx.tools.register({ name: 'outer_call', async execute(args) {
    state.executed.push('outer_call');
    await Promise.resolve();
    return JSON.stringify(await ctx.tools.call('legacy_value', { mode: args.childMode },
      { callId: 'nested-call' }));
  } });
  ctx.command('state').action(() => JSON.stringify(state));
  ctx.command('reset').action(() => { state.trace.length = state.executed.length = state.observations.length = 0; state.body = null; state.projections = 0; return 'reset'; });
  ctx.command('drop-child').action(async () => { await child.dispose(); return 'disposed'; });
}
`;

async function open(t, { files = { 'index.mjs': fixture }, mounts = [{ name }], patch = [{ insert: mounts }], config = {} } = {}) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-tool-guards-'));
  const pkg = join(dir, 'package');
  let close = async () => {};
  t.after(async () => { try { await close(); } finally { await rm(dir, { recursive: true, force: true }); } });
  await mkdir(pkg);
  await writeFile(join(pkg, 'package.json'), JSON.stringify({ name, version: '1.0.0', type: 'module',
    main: 'index.mjs', dsh: { bundle: { patch: 'cordis.patch.yml' } } }));
  // JSON is a YAML subset: the fixture exercises the actual patch parser without a second serializer.
  await writeFile(join(pkg, 'cordis.patch.yml'), JSON.stringify(patch));
  for (const [path, content] of Object.entries(files)) await writeFile(join(pkg, path), content);
  const child = spawn(process.execPath, ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
    '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href, host, pkg],
  { cwd: pkg, env: businessEnv(pkg), stdio: ['pipe', 'pipe', 'pipe'] });
  const pending = new Map();
  let serial = 0, stderr = '', closing;
  child.stderr.on('data', data => { stderr += data; });
  const exit = new Promise(resolve => child.once('exit', resolve));
  const fail = error => {
    for (const item of pending.values()) { clearTimeout(item.timer); item.reject(error); }
    pending.clear();
  };
  child.once('error', fail);
  child.once('exit', code => fail(Error('host exited ' + code + ': ' + stderr)));
  createInterface({ input: child.stdout }).on('line', line => {
    let response;
    try { response = JSON.parse(line); } catch { fail(Error('Non-protocol stdout: ' + line)); return; }
    const item = pending.get(response.id);
    if (!item) return;
    pending.delete(response.id);
    clearTimeout(item.timer);
    if (response.error) item.reject(Error(response.error)); else item.resolve(response.result);
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(op + ' timed out: ' + stderr)); }, 10000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  close = () => closing ??= (async () => { child.stdin.end(); await exit; })();
  const init = await request('init', { config });
  const command = name => request('command', { name });
  return { init, request, command, state: async () => JSON.parse((await command('state')).text),
    tool: (name, args = {}) => request('tool', { name, arguments: args, callId: 'root-call', sessionId: 'guard-session' }),
    guard: (args = {}, extra = {}) => request('tools.guard', { name: 'external_tool', arguments: args,
      callId: 'external-call', rootCallId: 'root-call', sessionId: 'guard-session', expectedGuardCount: 4, ...extra }) };
}

const denied = (reason, info) => ({ isError: true, text: 'Error: ' + reason,
  error: { message: reason, ...(info === undefined ? {} : { info }) } });
const info = { policy: 'fixture', detail: { rule: 7 } };

test('guards deny both legacy and typed calls before execute or output projection, then allow real execution', async t => {
  const p = await open(t);
  assert.deepEqual(p.init.issues, []);
  assert.equal(p.init.registeredToolGuards, 4);
  for (const tool of ['legacy_value', 'typed_value']) {
    await p.command('reset');
    assert.deepEqual(await p.tool(tool, { mode: 'string', nested: { value: 1 } }), denied('FIRST_DENIAL'));
    const state = await p.state();
    assert.deepEqual(state.trace, ['first:' + tool]);
    assert.deepEqual(state.executed, []);
    assert.equal(state.projections, 0);
    assert.deepEqual(state.observations, [{ name: tool, callId: 'root-call', rootCallId: 'root-call',
      sessionId: 'guard-session', definition: tool, frozen: true }]);
  }
  assert.deepEqual(await p.tool('legacy_value'), { text: 'LEGACY_ALLOWED' });
  assert.deepEqual(await p.tool('typed_value'), { text: 'TYPED_ALLOWED', meta: { projected: true } });
  assert.deepEqual((await p.state()).executed, ['legacy_value', 'typed_value']);
  assert.equal((await p.state()).projections, 2);
});

test('guards keep registration order, stop on the first denial and preserve structured info on RPC and dispatch', async t => {
  const p = await open(t);
  for (const [mode, expected, steps] of [['structured', { denied: true, reason: 'STRUCTURED_DENIAL', info }, 2],
    ['last', { denied: true, reason: 'LAST_DENIAL' }, 3], ['allow', { denied: false }, 4]]) {
    await p.command('reset');
    assert.deepEqual(await p.guard({ mode }), expected);
    assert.deepEqual((await p.state()).trace, ['first', 'second', 'third', 'child'].slice(0, steps).map(x => x + ':external_tool'));
    assert.deepEqual((await p.state()).executed, []);
  }
  assert.deepEqual(await p.tool('typed_value', { mode: 'structured' }), denied('STRUCTURED_DENIAL', info));
  assert.deepEqual((await p.state()).executed, []);
  assert.equal((await p.state()).projections, 0);
});

test('nested ctx.tools.call applies guards with the child name and correlation before its execute', async t => {
  const p = await open(t);
  assert.deepEqual(JSON.parse((await p.tool('outer_call', { childMode: 'structured' })).text), denied('STRUCTURED_DENIAL', info));
  const state = await p.state();
  assert.deepEqual(state.executed, ['outer_call']);
  assert.equal(state.body, null);
  assert.deepEqual(state.trace, ['first:outer_call', 'second:outer_call', 'third:outer_call', 'child:outer_call',
    'first:legacy_value', 'second:legacy_value']);
  assert.deepEqual(state.observations[1], { name: 'legacy_value', callId: 'nested-call', rootCallId: 'root-call',
    sessionId: 'guard-session', definition: 'legacy_value', parentName: 'outer_call', parentCallId: 'root-call',
    inheritedAgent: true, frozen: true });
  assert.deepEqual(JSON.parse((await p.tool('outer_call', { childMode: 'allow' })).text), { text: 'LEGACY_ALLOWED' });
  assert.deepEqual((await p.state()).executed, ['outer_call', 'outer_call', 'legacy_value']);
  assert.deepEqual((await p.state()).body, { name: 'legacy_value', sessionId: 'guard-session', rootCallId: 'root-call',
    parentName: 'outer_call', parentCallId: 'root-call', inheritedAgent: true });
});

test('async, throwing and malformed guards fail closed without running a tool body', async t => {
  const p = await open(t);
  const cases = [['async', /Tool guards must be synchronous/], ['async-reject', /Tool guards must be synchronous/],
    ['throw', /GUARD_THROW/], ...['null', 'false', 'number', 'empty', 'blank', 'array', 'missing-reason',
      'reason-type', 'info-null', 'info-array'].map(mode => [mode, /Invalid tool guard decision/]),
    ...['info-cycle', 'info-large'].map(mode => [mode, /Tool guard denial must be JSON within 8192 bytes/])];
  for (const [mode, error] of cases) {
    await p.command('reset');
    await assert.rejects(p.tool('legacy_value', { mode }), error, mode);
    await assert.rejects(p.guard({ mode }), error, mode + ' RPC');
    const state = await p.state();
    assert.deepEqual(state.executed, [], mode);
    assert.equal(state.projections, 0, mode);
    assert.deepEqual(state.trace, ['first:legacy_value', 'second:legacy_value', 'first:external_tool', 'second:external_tool'], mode);
  }
  assert.deepEqual(await p.tool('legacy_value'), { text: 'LEGACY_ALLOWED' });
});

test('expectedGuardCount rejects stale registration snapshots and child disposal unregisters only its guard', async t => {
  const p = await open(t);
  for (const op of ['status', 'describe']) assert.equal((await p.request(op)).registeredToolGuards, 4);
  assert.deepEqual(await p.tool('scoped_value'), denied('SCOPED_DENIAL'));
  await p.command('reset');
  await assert.rejects(p.guard({}, { expectedGuardCount: 3 }), /Tool guard registration changed/);
  assert.deepEqual((await p.state()).trace, []);
  await p.command('drop-child');
  await p.command('drop-child');
  for (const op of ['status', 'describe']) assert.equal((await p.request(op)).registeredToolGuards, 3);
  await assert.rejects(p.guard(), /Tool guard registration changed/);
  assert.deepEqual(await p.guard({}, { expectedGuardCount: 3 }), { denied: false });
  assert.deepEqual(await p.tool('scoped_value'), { text: 'SCOPED_ALLOWED' });
  assert.deepEqual(await p.tool('legacy_value', { mode: 'string' }), denied('FIRST_DENIAL'));
  assert.deepEqual((await p.state()).executed, ['scoped_value']);
});

test('Cordis disable selectors skip matching local imports without disabling a replacement or a host service', async t => {
  const p = await open(t, {
    patch: [
      { id: 'active', name: 'retired-package', disabled: true },
      { id: 'old', disabled: true },
      { name: 'tools', disabled: true },
      { insert: [
        { id: 'active', name },
        { id: 'old', name: name + '/removed.mjs' },
        { name: 'cordis:group', group: true, config: [
          { name: name + '/removed-child.mjs' },
          { id: 'retired', name: name + '/other.mjs' },
        ] },
      ] },
      { name: name + '/removed-child.mjs', disabled: true },
      { id: 'retired', name: name + '/other.mjs', disabled: true },
    ],
    files: { 'index.mjs': "export function apply(ctx) { ctx.tools.register({ name: 'remaining', execute: () => 'ok' }); }" },
  });
  assert.deepEqual(p.init.issues, []);
  assert.deepEqual(await p.tool('remaining'), { text: 'ok' });
});

test('incomplete or unsupported disable operations stay diagnostic and do not suppress valid mounts', async t => {
  const p = await open(t, {
    patch: [{ disabled: true }, { name, disabled: false }, { name, disabled: true, scope: 'session' }, { insert: { name } }],
    files: { 'index.mjs': "export function apply(ctx) { ctx.command('active').action(() => 'ok'); }" },
  });
  assert.ok(p.init.issues.includes('Unsupported engine patch operation: disabled'));
  assert.ok(p.init.issues.includes('Unsupported engine patch operation: scope'));
  assert.equal((await p.command('active')).text, 'ok');
});

test('cordis:group expands nested local mounts and guards while disabled, scoped, external and config.plugins entries stay unmounted', async t => {
  const group = (id, config, extra = {}) => ({ id, name: 'cordis:group', group: true, config, ...extra });
  const local = file => ({ name: name + '/' + file + '.mjs' });
  const dataOnly = [local('data-only')];
  const files = {
    'first.mjs': `export function apply(ctx) {
      ctx.tools.guard(exec => exec.name === 'group_target' ? 'GROUP_DENIAL' : undefined);
      ctx.tools.register({ name: 'group_first', execute: () => 'first' });
    }`,
    'second.mjs': `export function apply(ctx) {
      ctx.tools.guard(() => undefined);
      ctx.tools.register({ name: 'group_second', execute: () => 'second' });
    }`,
    'index.mjs': `export function apply(ctx, config) {
      let hits = 0;
      ctx.tools.register({ name: 'group_target', execute: () => String(++hits) });
      ctx.command('state').action(() => JSON.stringify({ hits, config }));
    }`,
  };
  for (const file of ['disabled-parent', 'disabled-child', 'scoped', 'data-only']) {
    files[file + '.mjs'] = `throw Error('UNEXPECTED_MOUNT:${file}');`;
  }
  const p = await open(t, { files, mounts: [
    group('enabled', [local('first'), group('nested', [local('second')]), { name: 'external-fixture' },
      { ...local('disabled-child'), disabled: true }]),
    group('disabled-parent', [local('disabled-parent')], { disabled: true }),
    group('unsupported-scope', [local('scoped')], { scope: 'session' }),
    { name, config: { plugins: dataOnly } },
  ] });
  assert.deepEqual(p.init.issues, ['Unsupported external patch mount: external-fixture', 'Unsupported patch group options: scope']);
  assert.equal(p.init.registeredToolGuards, 2);
  assert.deepEqual(p.init.tools.map(tool => tool.function.name), ['group_first', 'group_second', 'group_target']);
  assert.deepEqual(await p.tool('group_first'), { text: 'first' });
  assert.deepEqual(await p.tool('group_second'), { text: 'second' });
  assert.deepEqual(await p.tool('group_target'), denied('GROUP_DENIAL'));
  assert.deepEqual(await p.state(), { hits: 0, config: { plugins: dataOnly } });
});
