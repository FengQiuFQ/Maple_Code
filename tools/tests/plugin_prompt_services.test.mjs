import assert from 'node:assert/strict';
import test from 'node:test';
import { PromptServices } from '../../app/src/main/assets/plugin_host/prompt-services.mjs';

function fixture(options = {}) {
  const disposers = [], changes = [], issues = [];
  const loader = {
    events: new Map(), closed: false,
    own(dispose) { let active = true; const off = () => { if (active) { active = false; return dispose(); } }; disposers.push(off); return off; },
    async emit(name) { changes.push(name); },
    report(message) { issues.push(message); },
  };
  const prompts = new PromptServices(loader, options);
  const on = callback => {
    const handlers = loader.events.get('system-prompt/assemble') ?? new Set();
    handlers.add(callback);
    loader.events.set('system-prompt/assemble', handlers);
    return loader.own(() => handlers.delete(callback));
  };
  return { loader, prompts, service: prompts.service, changes, issues, on,
    run: (params = {}, signal) => prompts.assemble({ scope: { sessionId: 'session-A' }, ...params }, signal),
    close: async () => { loader.closed = true; for (const off of disposers.reverse()) await off(); prompts.close(); },
  };
}

test('session metadata stays lazy and live across interleaved event keys and model changes', async () => {
  let reads = 0, model = 'one';
  const events = [];
  const f = fixture({ context: () => ({ model: { id: model } }), snapshotEvents(id) {
    assert.equal(id, 's');
    reads++;
    return structuredClone(events);
  } });
  const project = () => f.prompts.projection({ scope: { sessionId: 's' } }).session;
  const session = project();
  assert.equal(reads, 0);
  assert.equal(session.seq, 0);
  events.push({ seq: 4, type: 'turn/start' }, { seq: 6, type: 'assistant/message', surfaceOp: 'append' });
  const captured = session.readEvents(4, 7);
  events.push({ seq: 9, type: 'tool/result', surfaceOp: 'append' });
  model = 'two';
  assert.equal(session, project());
  assert.equal(session.seq, 10);
  assert.equal(session.eventAt(5), undefined);
  session.eventAt(6).type = 'mutated';
  assert.deepEqual((await captured).map(e => e.seq), [4, 6]);
  assert.deepEqual(session.snapshotEvents(5, 9).map(e => e.type), ['assistant/message']);
  assert.deepEqual(session.surface.nodes, [6, 9]);
  assert.equal(session.events.length, 3);
  await f.close();
});

test('pre-step exposes only a content-free turn marker and keeps ordinary inbox text for the current run', async () => {
  const f = fixture();
  let calls = 0;
  f.loader.events.set('agent/pre-step', new Set([async (input, next) => {
    calls++;
    assert.ok(!JSON.stringify(input).includes('private'));
    const decision = await next();
    if (input.turn === 1) {
      const item = { role: 'user', content: [{ type: 'text', text: 'reminder' }] };
      input.agent.inbox.prepend('next-step', item);
      assert.deepEqual(input.agent.inbox.nextStep, [item]);
    }
    return decision;
  }]));
  const run = (turnId, toolStep) => f.run({ scope: { sessionId: 'session-A', turnId }, toolStep, messages: ['private'] });
  assert.equal(f.prompts.count, 1);
  assert.equal((await f.run()).user, undefined);
  for (const step of [0, 0, 1]) assert.deepEqual((await run('one', step)).user.map(p => p.text), ['reminder']);
  assert.equal((await run('two', 0)).user, undefined);
  assert.equal(calls, 3);
});

test('pre-step cannot promote added text to a system role, inject tools or replace the host prompt', async () => {
  const f = fixture();
  f.service.section({ name: 'retained', order: 1, text: 'registered' });
  for (const message of [
    { role: 'system', content: [{ type: 'text', text: 'invalid' }] },
    { role: 'user', content: [{ type: 'tool_call', name: 'invalid' }] },
    { role: 'user', content: [{ type: 'text', text: 'x'.repeat(65537) }] },
  ]) {
    f.loader.events.set('agent/pre-step', new Set([async () => ({ kind: 'enter', messages: [message] })]));
    const result = await f.run({ scope: { sessionId: 'session-A', turnId: 'turn' } });
    assert.equal(result.user, undefined);
    assert.equal(result.sections[0].text, 'registered');
  }
  assert.equal(f.issues.length, 3);
});

test('canonical placements and order/name sorting match the verified upstream service', async () => {
  const f = fixture(), sp = f.service;
  assert.equal(sp.getSectionOrder('HARNESS_IDENTITY'), -1000);
  assert.equal(sp.getSectionOrder('DEPLOYMENT_PERSONA_PREFIX'), 0);
  assert.equal(sp.getSectionOrder('PLAN_POLICY'), 500);
  assert.equal(sp.getSectionOrder('TEAM_POLICY'), 600);
  assert.equal(sp.getSectionOrder('TOOL_BASH'), 1000);
  assert.equal(sp.getSectionOrder('TOOL_SUBAGENT'), 2800);
  assert.equal(sp.getSectionOrder('DEPLOYMENT_PERSONA_SUFFIX'), 10200);
  assert.equal(sp.getContextOrder('WORKING_DIRECTORY'), 100);
  assert.equal(sp.getContextOrder('WEB_SURFACE'), 210);
  for (const name of ['unknown', '__proto__', 'constructor']) assert.equal(sp.getSectionOrder(name), undefined);
  for (const [name, order] of [['late', 10200], ['z', 1], ['A', 1], ['first', -1000]]) sp.section({ name, order, text: `  ${name}  ` });
  sp.context({ name: 'second-context', order: 250, text: 'second' });
  sp.context({ name: 'first-context', order: 100, text: 'first' });
  const result = await f.run();
  assert.deepEqual(result.sections.map(x => x.name), ['first', 'A', 'z', 'late']);
  assert.deepEqual(result.context.map(x => x.text), ['first', 'second']);
  assert.equal(result.sections[0].text, 'first');
  assert.equal(f.prompts.count, 6);
  assert.equal(f.changes.length, 6);
});

test('same-name sections reveal the previous registration after exact idempotent disposal', async () => {
  const f = fixture(), sp = f.service;
  const old = sp.section({ name: 'session-prompt', order: 1, text: 'old' });
  const replacement = sp.section({ name: 'session-prompt', order: 2, text: 'new' });
  assert.equal((await f.run()).sections[0].text, 'new');
  old(); old();
  assert.equal((await f.run()).sections[0].text, 'new');
  replacement(); replacement();
  assert.deepEqual((await f.run()).sections, []);
  const first = sp.section({ name: 'snapshot', order: 1, text: 'first' });
  const second = sp.section({ name: 'snapshot', order: 2, text: 'second' });
  second();
  assert.equal((await f.run()).sections[0].text, 'first');
  first();
  const context = sp.context({ name: 'facts', order: 1, text: '' });
  assert.throws(() => sp.context({ name: 'facts', order: 2, text: '' }), /already registered/);
  context();
  sp.context({ name: 'facts', order: 2, text: 'replacement' });
  assert.equal((await f.run()).context[0].text, 'replacement');
});

test('session callbacks receive stable read-only identity and approved metadata only', async () => {
  const f = fixture({ context: id => ({ cwd: '/plugin-owned/' + id, model: { id: 'synthetic-model', provider: 'synthetic-provider', token: 'private' }, messages: ['private'], systemPrompt: 'private', credentials: 'private' }) });
  const contexts = [];
  f.service.section({ name: 'session', order: 1, text(context) { contexts.push(context); return context.agent.session.id; } });
  await f.run({ toolStep: 2, draft: 'hidden draft', messages: ['hidden history'], systemPrompt: 'hidden base', token: 'hidden credential', context: { cwd: '/actual-project' } });
  await f.run();
  await f.run({ scope: { sessionId: 'session-B' } });
  const c = contexts[0];
  assert.deepEqual(Object.keys(c).sort(), ['agent', 'scope', 'session', 'signal', 'toolStep']);
  assert.equal(c.session, c.agent.session);
  assert.equal(c.session, contexts[1].session);
  assert.notEqual(c.session, contexts[2].session);
  assert.deepEqual(c.session.header, { id: 'session-A', cwd: '/plugin-owned/session-A' });
  assert.deepEqual(c.agent.options, { model: 'synthetic-model', provider: 'synthetic-provider' });
  assert.equal(c.toolStep, 2);
  assert.deepEqual(c.scope, { sessionId: 'session-A' });
  assert.equal(JSON.stringify(c).includes('hidden'), false);
  assert.equal(JSON.stringify(c).includes('private'), false);
  assert.equal(c.agent.ctx, undefined);
  assert.equal(c.session.deriveMessages, undefined);
  assert.throws(() => { c.session.header.cwd = '/different'; }, TypeError);
  assert.throws(() => { c.agent.session = {}; }, TypeError);
  assert.throws(() => { c.scope.sessionId = 'session-B'; }, TypeError);
});

test('a local-session-prompt shaped provider reads only the exact requested session', async () => {
  const f = fixture();
  const sessions = new Map([['session-A', 'A only'], ['session-B', 'B only']]);
  f.service.section({ name: 'dsh-go:session-prompt', order: 1, text(context) {
    const id = context?.agent?.session?.id ?? context?.agent?.id;
    return sessions.get(id) ?? '';
  } });
  assert.equal((await f.run()).sections[0].text, 'A only');
  assert.equal((await f.run({ scope: { sessionId: 'session-B' } })).sections[0].text, 'B only');
  sessions.set('session-A', 'next turn');
  assert.equal((await f.run({ toolStep: 1 })).sections[0].text, 'next turn');
  sessions.delete('session-A');
  assert.deepEqual((await f.run()).sections, []);
  assert.deepEqual((await f.service.assemble()).sections, []);
});

test('empty conditional providers disappear and required runtime contexts survive suppression', async () => {
  const f = fixture(), sp = f.service;
  sp.section({ name: 'conditional', order: 1, text: ({ toolStep }) => toolStep === 2 ? 'active' : '  \n ' });
  sp.context({ name: 'optional', order: 1, text: 'optional' });
  sp.context({ name: 'required', order: 2, required: true, text: 'required' });
  assert.deepEqual((await f.run()).sections, []);
  assert.equal((await f.run({ toolStep: 2 })).sections[0].text, 'active');
  const a = sp.suppressRuntimeContext(), b = sp.suppressRuntimeContext();
  a();
  assert.deepEqual((await f.run()).context.map(x => x.name), ['required']);
  b();
  assert.deepEqual((await f.run()).context.map(x => x.name), ['optional', 'required']);
  assert.deepEqual((await f.run({ includeRuntimeContext: false })).context.map(x => x.name), ['required']);
});

test('variables expand once while literal prompt content stays data', async () => {
  const f = fixture(), sp = f.service;
  sp.variable('session', context => context.session.id);
  sp.variable('nested', () => '{{missing}}');
  sp.section({ name: 'expanded', order: 1, text: '{{session}} {{nested}} trailing {{' });
  const literal = '<script>globalThis.promptShouldNotExecute = true</script> {{secret}}';
  sp.context({ name: 'literal', order: 1, interpolate: false, text: literal });
  const result = await f.run();
  assert.equal(result.sections[0].text, 'session-A {{missing}} trailing {{');
  assert.equal(result.context[0].text, literal);
  assert.equal(globalThis.promptShouldNotExecute, undefined);
  assert.throws(() => sp.variable('session', () => ''), /already registered/);
  assert.throws(() => sp.variable('__proto__', () => ''), /Invalid/);
  assert.throws(() => sp.variable('constructor', () => ''), /Invalid/);
  assert.throws(() => sp.variable('Invalid Name', () => ''), /Invalid/);
  for (const [text, error] of [['{{missing}}', /Unknown/], ['{{ session }}', /Malformed/], ['{{a{{b}}', /Malformed/]]) {
    const off = sp.section({ name: 'broken', order: 3, text });
    await assert.rejects(f.run(), error);
    off();
  }
  sp.variable('unset', () => undefined);
  sp.section({ name: 'unset', order: 3, text: '{{unset}}' });
  await assert.rejects(f.run(), /has no value/);
});

test('waterfall middleware replaces only this plugin presentation and exposes no app prompt', async () => {
  const f = fixture();
  f.service.section({ name: 'own', order: 1, text: 'plugin text' });
  const calls = [];
  f.on(async (assembly, context, next) => {
    calls.push('outer:start');
    assert.deepEqual(Object.keys(assembly).sort(), ['contexts', 'sections', 'variables']);
    assert.equal(JSON.stringify(assembly).includes('app base'), false);
    assert.equal(context.session.id, 'session-A');
    const result = await next();
    calls.push('outer:end');
    return { ...result, tools: [{ name: 'invented' }], sections: [{ name: 'style', order: 0, text: 'style only' }] };
  });
  f.on(async (_assembly, _context, next) => { calls.push('inner'); return next(); });
  assert.equal(f.prompts.count, 3);
  const result = await f.run({ systemPrompt: 'app base', tools: [{ name: 'app tool' }] });
  assert.deepEqual(result, { sections: [{ name: 'style', order: 0, text: 'style only' }], context: [] });
  assert.deepEqual(calls, ['outer:start', 'inner', 'outer:end']);
});

test('waterfall contexts keep upstream name/text form and local variable changes', async () => {
  const f = fixture();
  f.service.context({ name: 'facts', order: 210, text: 'original' });
  f.on(async (_a, _c, next) => ({ ...await next(), contexts: [
    { name: 'facts', text: '{{local}}' }, { name: 'appended', text: 'literal {{unknown}}', interpolate: false },
  ], variables: { local: 'updated' } }));
  assert.deepEqual((await f.run()).context, [
    { name: 'facts', order: 210, text: 'updated' }, { name: 'appended', order: 0, text: 'literal {{unknown}}' },
  ]);
});

test('complete prompt sections affect plugin contributions and never cross into base state', async () => {
  const f = fixture(), sp = f.service;
  sp.section({ name: 'ordinary', order: 1, text: 'ordinary' });
  sp.section({ name: 'complete', order: 2, complete: true, text: 'complete own' });
  sp.context({ name: 'runtime', order: 1, text: 'runtime' });
  f.on(async (_a, _c, next) => ({ ...await next(), sections: [{ name: 'middleware', order: 3, text: 'ignored' }] }));
  assert.deepEqual((await f.run()).sections, [{ name: 'complete', order: 2, text: 'complete own' }]);
  assert.equal((await f.run()).context[0].text, 'runtime');
  const off = sp.section({ name: 'second-complete', order: 3, complete: true, text: 'duplicate' });
  await assert.rejects(f.run(), /Multiple complete/);
  off();
  sp.section({ name: 'retired', order: 4, retire: true, text: 'retired own' });
  assert.equal((await f.run()).sections.length, 1);
});

test('malformed middleware output and repeated continuation reject the assembly', async () => {
  for (const middleware of [
    () => undefined,
    () => ({ sections: [], contexts: [], variables: { 'bad name': 'value' } }),
    () => ({ sections: [{ name: 'bad', order: 1, text: {} }], contexts: [], variables: {} }),
    () => ({ sections: [{ name: 'same', order: 1, text: 'a' }, { name: 'same', order: 2, text: 'b' }], contexts: [], variables: {} }),
    async (_a, _c, next) => { await next(); return next(); },
  ]) {
    const f = fixture();
    f.on(middleware);
    await assert.rejects(f.run(), /Invalid|must be|Duplicate|already consumed/);
  }
});

test('scope and input validation happens before any provider callback', async () => {
  let calls = 0;
  const f = fixture();
  f.service.section({ name: 'check', order: 1, text: () => { calls++; return ''; } });
  for (const params of [{ v: 2 }, { scope: {} }, { scope: { sessionId: 'bad\u0000id' } }, { toolStep: -1 }, { toolStep: 1.1 }, { includeRuntimeContext: 'true' }]) await assert.rejects(f.run(params), /Invalid|requires/);
  assert.equal(calls, 0);
  for (const value of [{ name: '', order: 1, text: '' }, { name: 'constructor', order: 1, text: '' }, { name: 'x', order: Infinity, text: '' }, { name: 'x', order: 1, text: 4 }, { name: 'x', order: 1, text: '', complete: 'yes' }]) assert.throws(() => f.service.section(value), /Invalid|must be/);
});

test('text and aggregate byte budgets reject oversized contributions', async () => {
  const f = fixture();
  assert.throws(() => f.service.section({ name: 'static', order: 1, text: '😀'.repeat(16385) }), /exceeds/);
  const dynamic = f.service.context({ name: 'dynamic', order: 1, text: () => '😀'.repeat(16385) });
  await assert.rejects(f.run(), /exceeds/);
  dynamic();
  f.service.section({ name: 'one', order: 1, text: 'a'.repeat(65536) });
  f.service.context({ name: 'two', order: 1, text: 'b'.repeat(65536) });
  await assert.rejects(f.run(), /assembly exceeds/);
  const capped = fixture();
  for (let i = 0; i < 128; i++) capped.service.section({ name: 's' + i, order: i, text: '' });
  assert.throws(() => capped.service.section({ name: 'overflow', order: 129, text: '' }), /registration limit/);
});

test('cancellation reaches providers and a timeout retires the pending assembly', async () => {
  const f = fixture({ timeoutMs: 35 });
  let seenSignal, entered;
  const ready = new Promise(resolve => { entered = resolve; });
  f.service.section({ name: 'pending', order: 1, text(context) { seenSignal = context.signal; entered(); return new Promise(() => {}); } });
  const controller = new AbortController();
  const result = f.run({}, controller.signal);
  await ready;
  controller.abort(Error('cancelled by test'));
  await assert.rejects(result, /cancelled by test/);
  assert.equal(seenSignal.aborted, true);
  await assert.rejects(f.run(), /timeout|timed out/i);
  assert.equal(seenSignal.aborted, true);
  const aborted = new AbortController();
  aborted.abort(Error('already cancelled'));
  await assert.rejects(f.run({}, aborted.signal), /already cancelled/);
});

test('unregistering, replacing middleware or closing during awaits discards stale prompt data', async () => {
  for (const kind of ['unregister', 'middleware', 'close']) {
    const f = fixture();
    let resolve, enter;
    const ready = new Promise(done => { enter = done; });
    const off = f.service.section({ name: 'pending', order: 1, text: () => { enter(); return new Promise(done => { resolve = done; }); } });
    const result = f.run();
    await ready;
    if (kind === 'unregister') off();
    else if (kind === 'middleware') f.on((_a, _c, next) => next());
    else f.prompts.close();
    resolve('stale text');
    await assert.rejects(result, /changed during assembly|service is closed/);
  }
});

test('a cancelled provider never advances into later providers after resolving', async () => {
  const f = fixture();
  let enter, finish, laterCalls = 0;
  const ready = new Promise(resolve => { enter = resolve; });
  f.service.section({ name: 'first', order: 1, text: () => { enter(); return new Promise(resolve => { finish = resolve; }); } });
  f.service.section({ name: 'later', order: 2, text: () => { laterCalls++; return ''; } });
  const controller = new AbortController();
  const result = f.run({}, controller.signal);
  await ready;
  controller.abort(Error('cancelled'));
  await assert.rejects(result, /cancelled/);
  finish('old result');
  await Promise.resolve();
  await Promise.resolve();
  assert.equal(laterCalls, 0);
});

test('cleanup removes all registrations and prevents later callbacks', async () => {
  const f = fixture();
  f.service.section({ name: 'own', order: 1, text: 'owned' });
  f.service.context({ name: 'context', order: 1, text: 'context' });
  f.service.variable('local', () => 'value');
  f.service.suppressRuntimeContext();
  f.on((_a, _c, next) => next());
  assert.equal(f.prompts.count, 5);
  await f.run();
  await f.close();
  assert.equal(f.prompts.count, 0);
  assert.equal(f.prompts.sessions.size, 0);
  assert.equal(f.loader.events.has('system-prompt/assemble'), false);
  await assert.rejects(f.run(), /service is closed/);
  assert.throws(() => f.service.section({ name: 'late', order: 1, text: '' }), /service is closed/);
});
