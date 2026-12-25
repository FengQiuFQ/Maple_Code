import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm } from 'node:fs/promises';
import { registerHooks } from 'node:module';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { pathToFileURL, fileURLToPath } from 'node:url';
import { PluginLoader } from '../../app/src/main/assets/plugin_host/loader.mjs';
import { SessionContext } from '../../app/src/main/assets/plugin_host/session-context.mjs';
import { registerSessionViews } from '../../app/src/main/assets/plugin_host/session-views.mjs';
import { UsageEvents } from '../../app/src/main/assets/plugin_host/usage-events.mjs';

const base = new URL('../../app/src/main/assets/plugin_host/', import.meta.url);
const hook = registerHooks({ resolve(specifier, context, next) {
  if (!specifier.startsWith('@deepseek-ai/')) return next(specifier, context);
  const name = specifier.slice('@deepseek-ai/'.length);
  return { url: new URL('vendor/' + name + '.mjs', base).href, shortCircuit: true };
} });
const { SessionDataService } = await import(new URL('vendor/dsh-session-data.mjs', base));
const { SessionProjectionRegistry } = await import(new URL('vendor/dsh-session-projection.mjs', base));
test.after(() => hook.deregister());

async function fixture(t, manifest = { name: 'projection-test' }) {
  const root = await mkdtemp(join(tmpdir(), 'maple-projections-'));
  const issues = [];
  const loader = new PluginLoader(root, manifest, message => issues.push(message));
  t.after(async () => { await loader.close(); await rm(root, { recursive: true, force: true }); });
  await mkdir(join(root, '.maple-data'));
  const context = new SessionContext(root);
  await context.update({ sessionId: 'a', contextTokens: 20, model: { id: 'selected', contextWindow: 100 } });
  await context.update({ sessionId: 'b' });
  const usage = new UsageEvents(loader);
  registerSessionViews(loader, context, usage, { SessionDataService, SessionProjectionRegistry });
  loader.projectAgent = id => ({ session: loader.sessionView(id, { id }), options: { model: context.get(id)?.model?.id } });
  let uid = 0;
  const scope = () => {
    const state = { effects: [], disposed: false };
    state.dispose = async () => { state.disposed = true; for (const off of state.effects.reverse()) await off(); };
    const ctx = loader.context({ fiber: { uid: ++uid } }, value => value, state);
    return { ctx, service: ctx.get('sessionProjections'), dispose: state.dispose };
  };
  return { root, loader, context, usage, issues, scope, service: loader.services.get('sessionProjections'),
    session: id => loader.agent(id).session,
    emit: (id, type = 'test/tick', data = {}) => loader.sessionEvent(id, type, data),
  };
}

const jsonSchema = { parse: value => structuredClone(value) };
const definition = (key, extra = {}) => ({ key, stateVersion: 1, stateSchema: jsonSchema,
  init: () => [], apply: (state, event) => [...state, event.seq],
  wire: { viewSchema: jsonSchema, view: state => state }, ...extra });

test('initiators stay local to one request, including concurrent work, cancellation and detached callbacks', async t => {
  const { loader } = await fixture(t);
  const agents = loader.readViews.get('agents');
  const current = () => agents.currentInitiator()?.session.id;
  assert.equal(loader.services.has('agents'), false);
  assert.equal(current(), undefined);
  const gate = Promise.withResolvers();
  let delayed;
  await Promise.all(['a', 'b'].map(id => loader.withInitiator(id, undefined, async () => {
    await Promise.resolve();
    assert.equal(current(), id);
    assert.equal(loader.execution.getStore(), undefined);
    await loader.withInitiator(undefined, undefined, () => assert.equal(current(), undefined));
    assert.equal(current(), id);
    if (id === 'a') delayed = gate.promise.then(current);
  })));
  gate.resolve();
  assert.equal(await delayed, undefined);
  const controller = new AbortController();
  await loader.withInitiator('b', controller.signal, () => {
    assert.equal(current(), 'b');
    controller.abort();
    assert.equal(current(), undefined);
  });
  await assert.rejects(loader.withInitiator('a', undefined, () => { throw Error('exit'); }), /exit/);
  assert.equal(current(), undefined);
});

test('model dial reads live, complete session routes without a selection writer or usage fallback', async t => {
  const other = await fixture(t, { name: 'dsh-model-dial', version: '0.2.1' });
  assert.equal(other.loader.readViews.get('agents').get('a').model, undefined);
  const f = await fixture(t, { name: 'dsh-model-dial', version: '0.2.0' });
  const agents = f.loader.readViews.get('agents');
  const model = agents.get('a').model;
  assert.equal(agents.get('unknown'), undefined);
  assert.equal(model.current(), undefined);
  assert.equal(model.select, undefined);
  await f.context.update({ sessionId: 'a', model: { id: 'm', provider: 'p', contextWindow: 8192 } });
  const route = model.current();
  assert.deepEqual(route, { provider: 'p', model: 'm', contextWindow: 8192 });
  route.model = 'edited';
  assert.equal(model.current().model, 'm');
  assert.equal(agents.get('b').model.current(), undefined);
  await f.context.update({ sessionId: 'a', model: { id: 'n', provider: 'p' } });
  assert.equal(model.current(), undefined);
  await f.usage.emit({ sessionId: 'a', llm: { id: 'r:0', provider: 'p', model: 'm', usage: { inputTokens: 2 } } });
  assert.equal(model.current(), undefined);
});

test('only the fixed Refkeeper can inject event windows; anchors are scoped, bounded and cloned', async t => {
  for (const manifest of [{ name: 'other', version: '0.2.2' }, { name: 'dsh-refkeeper', version: '0.2.3' }]) {
    const { loader } = await fixture(t, manifest);
    assert.equal(loader.services.has('sessionQuery'), false);
    assert.equal(loader.readViews.get('sessionQuery').readEvent, undefined);
  }
  const f = await fixture(t, { name: 'dsh-refkeeper', version: '0.2.2' });
  const query = f.loader.services.get('sessionQuery');
  await f.emit('a', 'test/start', { count: 1 });
  await f.emit('b');
  await f.emit('a');
  const [first, last] = await query.listEvents('a');
  const [other] = await query.listEvents('b');
  assert.deepEqual(first, { seq: 1, type: 'test/start' });
  const anchor = { sessionId: 'a', seq: last.seq };
  const { events } = await query.readEvent({ ...anchor, before: 1 });
  assert.deepEqual(events.map(e => e.seq), [first.seq, last.seq]);
  events[0].data.count = 2;
  assert.equal((await query.readEvent({ sessionId: 'a', seq: first.seq })).events[0].data.count, 1);
  await assert.rejects(query.readEvent({ ...anchor, seq: other.seq }), /unavailable/);
  for (const bad of [{ seq: 0 }, { seq: '1' }, { before: -1 }, { before: 128 }, { before: 0.5 }]) {
    await assert.rejects(query.readEvent({ ...anchor, ...bad }), /Invalid session event window/);
  }
  await assert.rejects(query.listEvents('a', AbortSignal.abort()), { name: 'AbortError' });
  await assert.rejects(query.readEvent(anchor, AbortSignal.abort()), { name: 'AbortError' });
});

test('empty registry adds no event subscription and session readers preserve the metadata boundary', async t => {
  const f = await fixture(t);
  assert.equal(f.loader.hasSessionProjections(), false);
  assert.equal(f.loader.events.has('session/event'), false);
  const session = f.session('a');
  assert.equal(session, f.session('a'));
  assert.equal(session.readonlyView(), session);
  assert.deepEqual(session.requestContext(), { model: 'selected', contextWindow: 100 });
  assert.deepEqual(session.events, []);
  const snapshot = f.service.snapshot(session, ['contextPressure', 'turnOutline']);
  assert.deepEqual(snapshot.values.contextPressure, { pressureTokens: 20, contextWindow: 100 });
  assert.equal(snapshot.contextPressure, snapshot.values.contextPressure);
  assert.deepEqual(Object.keys(snapshot), ['asOfSeq', 'values', 'meta']);
  await f.usage.lifecycle('agent.toolStarted', { sessionId: 'a', turnId: 'run', callId: 'call' }, { toolName: 'tool', arguments: 'private' });
  await f.usage.lifecycle('agent.toolDone', { sessionId: 'a', turnId: 'run', callId: 'call' }, { toolName: 'tool', isError: true, result: 'private' });
  assert.deepEqual(session.events.at(-1).data.message.source, { kind: 'tool', callId: 'call' });
  assert.equal(session.events.at(-1).data.error, true);
  assert.deepEqual(Object.keys(session.events.at(-1).data.message), ['source']);
  assert.equal(JSON.stringify(session.events).includes('private'), false);
  assert.deepEqual(session.surface.nodes, [session.events.at(-1).seq]);
  assert.deepEqual(f.service.stateOf(session, 'turnOutline'), { turns: [{ turn: 1, seq: session.events[0].seq }] });
  assert.equal(session.getState('turnOutline').value.turns.length, 1);
  assert.equal(session.getStates(['contextPressure']).states.contextPressure.pressureTokens, 20);
});

test('pinned registry folds sparse event keys once and exposes the same cut through handles and wire views', async t => {
  const f = await fixture(t);
  await f.emit('a');
  await f.emit('b');
  const owner = f.scope();
  const handle = await owner.service.register(definition('custom'));
  assert.equal(f.loader.hasSessionProjections(), true);
  assert.deepEqual(handle.stateOf(f.session('a')), [1]);
  const read = handle.readerFor(f.session('a'));
  await f.emit('a');
  await f.emit('b');
  await f.emit('a');
  assert.deepEqual(read(), [1, 3, 5]);
  const snapshot = f.service.getProjections(f.session('a'), ['custom']);
  assert.equal(snapshot.asOfSeq, 5);
  assert.deepEqual(snapshot.values.custom, [1, 3, 5]);
  assert.deepEqual(snapshot.meta.custom, { seq: 5, stateVersion: 1, registered: true, error: false });
  assert.deepEqual(f.session('a').getState('custom').value, [1, 3, 5]);
  assert.equal(f.session('a').getStates(['custom']).meta.custom.seq, 5);
  assert.throws(() => handle.stateOf({ id: 'unknown' }), /unavailable/);
  assert.deepEqual(f.issues, []);
});

test('shared keys, scope release and retained handles follow pinned generation semantics', async t => {
  const f = await fixture(t);
  const one = f.scope(), two = f.scope();
  const first = await one.service.register(definition('shared'));
  const second = await two.service.register(definition('shared', { init: () => ['ignored'] }));
  await f.emit('a');
  assert.deepEqual(second.stateOf(f.session('a')), [1]);
  await one.dispose();
  await f.emit('a');
  assert.deepEqual(second.stateOf(f.session('a')), [1, 2]);
  await two.dispose();
  assert.equal(f.loader.hasSessionProjections(), false);
  assert.deepEqual(f.service.snapshot(f.session('a'), ['shared']).values, {});
  assert.equal(f.session('a').getState('shared').meta.registered, false);
  await f.emit('a');
  assert.deepEqual(f.session('a').getState('shared').value, [1, 2]);
  assert.deepEqual(first.stateOf(f.session('a')), [1, 2, 3]);
  const three = f.scope();
  const replacement = await three.service.register(definition('shared', { init: () => ['new'] }));
  assert.deepEqual(replacement.stateOf(f.session('a')), ['new', 1, 2, 3]);
  assert.deepEqual(first.stateOf(f.session('a')), [1, 2, 3]);
});

test('registration rejects invalid definitions and preserves version and summary conflicts', async t => {
  const f = await fixture(t);
  const owner = f.scope();
  for (const key of ['__proto__', 'constructor', 'contextPressure', '', '\nkey']) {
    assert.throws(() => owner.service.register(definition(key)), /Invalid session projection key/);
  }
  await owner.service.register(definition('version'));
  await assert.rejects(Promise.resolve(owner.service.register(definition('version', { stateVersion: 2 }))), /stateVersion/);
  await assert.rejects(Promise.resolve(owner.service.register(definition('bad', { stateVersion: -1 }))), /non-negative integer/);
  await assert.rejects(Promise.resolve(owner.service.register(definition('version', {
    wire: { viewSchema: jsonSchema, view: state => state, summary: false },
  }))), /summary/);
  assert.equal(f.loader.hasSessionProjections(), true);
});

test('a stopped fold reports its accepted prefix and leaves other units driving', async t => {
  const f = await fixture(t);
  const owner = f.scope();
  const failure = Error('transition failed');
  const failed = await owner.service.register(definition('failed', {
    apply: (state, event) => { if (event.data.fail) throw failure; return [...state, event.seq]; },
  }));
  const healthy = await owner.service.register(definition('healthy'));
  await f.emit('a');
  await f.emit('b');
  await f.emit('a', 'test/tick', { fail: true });
  await f.emit('a');
  const snapshot = f.service.snapshot(f.session('a'), ['failed', 'healthy']);
  assert.deepEqual(snapshot.values.failed, [1]);
  assert.equal(snapshot.meta.failed.seq, 1);
  assert.equal(snapshot.meta.failed.error, true);
  assert.equal(snapshot.error, failure);
  assert.throws(() => failed.stateOf(f.session('a')), error => error === failure);
  assert.deepEqual(healthy.stateOf(f.session('a')), [1, 3, 4]);
  assert.deepEqual(f.issues, []);
});

test('change feeds use external keys and summary selections stay stable until registration changes', async t => {
  const f = await fixture(t);
  const owner = f.scope(), changes = [], batches = [];
  const initial = f.service.summaryKeys();
  assert.equal(initial, f.service.summaryKeys());
  const handle = await owner.service.register(definition('count', {
    init: () => 0, apply: (state, event) => event.type === 'test/tick' ? state + 1 : state,
  }));
  await owner.service.register(definition('private-view', { wire: { viewSchema: jsonSchema, view: state => state, summary: false } }));
  assert.notEqual(initial, f.service.summaryKeys());
  assert.ok(f.service.summaryKeys().has('count'));
  assert.equal(f.service.summaryKeys().has('private-view'), false);
  owner.service.onChanged((session, key, value, seq) => { if (key === 'count') changes.push([session, key, value, seq]); });
  owner.service.onEventChanged((session, values, seq) => batches.push([session, values, seq]));
  await f.emit('b');
  await f.emit('a');
  await f.emit('a', 'test/ignored');
  await f.emit('a');
  assert.deepEqual(changes.map(([, key, value, seq]) => [key, value, seq]), [['count', 1, 1], ['count', 1, 2], ['count', 2, 4]]);
  assert.ok(changes.every(([session]) => session === f.session(session.id)));
  assert.ok(batches.some(([, values, seq]) => seq === 4 && values.some(change => change.key === 'count' && change.val === 2)));
  const count = changes.length;
  await owner.dispose();
  await f.emit('a');
  assert.equal(changes.length, count);
  assert.equal(f.service.summaryKeys().has('count'), false);
  assert.equal(handle.stateOf(f.session('a')), 3);
});

test('live folds survive a bounded event tail and a late registration reports missing history', async t => {
  const f = await fixture(t);
  const owner = f.scope();
  const handle = await owner.service.register(definition('counter', { init: () => 0, apply: count => count + 1 }));
  for (let i = 0; i < 145; i++) await f.emit('a');
  assert.equal(f.session('a').events.length, 128);
  assert.equal(handle.stateOf(f.session('a')), 145);
  assert.equal(f.service.snapshot(f.session('a'), ['counter']).values.counter, 145);
  const late = await owner.service.register(definition('late'));
  assert.throws(() => late.stateOf(f.session('a')), /history unavailable/);
  assert.equal(f.service.snapshot(f.session('a'), ['counter']).values.counter, 145);
});

test('original doublecheck fold accepts metadata-only tool results without inventing test evidence', async t => {
  const archive = fileURLToPath(new URL('../../work/dsh-go-audit-233/packages/dsh-doublecheck-0.9.46.tgz', import.meta.url));
  if (!existsSync(archive)) { t.skip('Pinned audit package is not installed'); return; }
  const integrity = 'sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64');
  assert.equal(integrity, 'sha512-M88BRbqsPf8VtydFv6gnUOQN/Z7QyxhQF3fLCqgE5whJ19G8Dk/50swV/LeR8Rn1bQy254hod72p2WkwFz09MQ==');
  const f = await fixture(t);
  execFileSync('tar', ['-xzf', archive, '-C', f.root]);
  const projection = await import(pathToFileURL(join(f.root, 'package/lib/domain/projection.js')));
  const evidence = await import(pathToFileURL(join(f.root, 'package/lib/domain/evidence.js')));
  const detection = evidence.compileDetection({ testToolNames: evidence.DEFAULT_TEST_TOOL_NAMES,
    testCommandPatterns: evidence.DEFAULT_TEST_COMMAND_PATTERNS, guardTools: evidence.DEFAULT_MUTATION_TOOLS,
    testFilePatterns: evidence.DEFAULT_TEST_FILE_PATTERNS });
  const owner = f.scope();
  const handle = await owner.service.register(definition('doublecheck', {
    init: projection.emptyDoublecheckState,
    apply: (state, event) => projection.applyDoublecheckEvent(state, event, detection),
    wire: { viewSchema: { parse(value) { assert.equal(typeof value, 'string'); assert.ok(value.length <= 120); return value; } }, view: projection.viewDoublecheck },
  }));
  await f.usage.lifecycle('agent.toolStarted', { sessionId: 'a', turnId: 'run', callId: 'call' }, { toolName: 'bash', arguments: 'private' });
  await f.usage.lifecycle('agent.toolDone', { sessionId: 'a', turnId: 'run', callId: 'call' }, { toolName: 'bash', isError: false, result: 'private' });
  assert.equal(handle.stateOf(f.session('a')).color, 'none');
  assert.equal(handle.stateOf(f.session('a')).editCount, 0);
  assert.match(f.service.snapshot(f.session('a'), ['doublecheck']).values.doublecheck, /test:none edits:0/);
  assert.deepEqual(f.issues, []);
});
