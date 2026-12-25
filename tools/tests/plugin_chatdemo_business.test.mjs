import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const spec = ['dsh-chatdemo-preset-0.1.1.tgz',
  'sha512-sL9WBRuzAiUzzwVUTb2QUVxhT/UsNGHelRCs5qa59qJTkD0jQs5OKW+fvz5tiyBbP3cbCtZro9ZKcCzjiPgodg=='];
const record = { package: spec, verified: false, originalFilesUnchanged: false,
  hostPresetAvailable: false, networkInvoked: false,
  scope: 'unmodified original release contracts with synthetic inputs; no inference or real chat state',
  gaps: ['application-wide inference route', 'agents with mutable agent.model.current/select',
    'agentPresets projection and agent-preset/selected event',
    'preset child plugin scopes including tools.restrict and persona/compaction mounts'] };

// A test-only event harness drives the original model plugin; it is never
// installed in the host or presented as a working provider implementation.
function modelFixture(plugin, { fallback } = {}) {
  const events = new Map(), disposers = [], selections = [], live = new Map();
  let selectedPreset = 'chatdemo';
  const services = {
    agents: { get: id => live.get(id), list: () => [...live.values()] },
    agentPresets: { presetForSession: () => selectedPreset },
    agentDefaultModel: { currentSelection: () => fallback },
  };
  function agent(id, initial, header) {
    let current = initial, request = header;
    return { session: { id, meta: { agentPreset: 'standard' }, requestHeader: () => request },
      model: { current: () => current, select: value => { current = value; selections.push({ id, value }); } },
      setCurrent: value => { current = value; }, setHeader: value => { request = value; } };
  }
  plugin.apply({ get: name => services[name], on: (name, handler) => events.set(name, handler),
    effect: factory => { const dispose = factory(); if (dispose) disposers.push(dispose); } });
  return { agent, live, selections, selectPreset: value => { selectedPreset = value; },
    emit: (name, ...args) => events.get(name)?.(...args),
    close: () => disposers.forEach(dispose => dispose()) };
}

test('chatdemo original provider, wire, preset restore and silence contracts expose the exact host gap',
  { skip: !available(spec), timeout: 20000 }, async t => {
    t.mock.method(globalThis, 'fetch', () => {
      record.networkInvoked = true;
      throw Error('Offline chatdemo contract test blocked fetch');
    });
    t.after(async () => {
      const output = process.env.MAPLE_CHATDEMO_EVIDENCE_DIR;
      if (!output) return;
      await mkdir(output, { recursive: true });
      await writeFile(join(output, 'business.json'), JSON.stringify(record, null, 2) + '\n');
    });
    let originals;
    const p = await open(t, spec, async pkg => { originals = await originalHashes(pkg); });
    record.originals = originals;
    record.host = { issues: p.init.issues, tools: p.init.tools,
      registeredPrompts: p.init.registeredPrompts };
    assert.equal(Object.keys(originals).length, 22);
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands.map(command => command.name).sort(), ['chatdemo-flash', 'chatdemo-flash-nosearch']);
    assert.equal(p.init.schema.properties.apiKey.writeOnly, true);
    assert.equal(Object.hasOwn(p.init.config, 'apiKey'), false);
    await assert.rejects(p.request('command', { name: 'chatdemo-flash', args: 'test' }), /configure apiKey/);
    assert.equal(p.init.registeredPrompts, 0);
    assert.deepEqual(await p.request('prompts', { scope: { sessionId: 'chatdemo-fixture' } }),
      { sections: [], context: [] });
    const load = file => import(pathToFileURL(join(p.pkg, 'src', file + '.js')).href);
    const [provider, config, wire, streams, model, silence, sse] = await Promise.all(
      ['index', 'config', 'wire', 'stream-map', 'model', 'silence', 'sse'].map(load));

    await t.test('configuration validates original fields and restores original defaults', () => {
      assert.deepEqual(config.resolveConfig({}), config.DEFAULTS);
      const custom = config.resolveConfig({ apiKeyEnv: 'FIXTURE_KEY', auth: 'api-key', idleTimeoutMs: 1500 });
      assert.equal(Object.isFrozen(custom), true);
      assert.equal(custom.idleTimeoutMs, 1500);
      for (const value of [{ unknown: 1 }, { auth: 'unknown' }, { apiKeyEnv: 'lowercase' },
        { idleTimeoutMs: 999 }, { idleTimeoutMs: 3600001 }, { idleTimeoutMs: 1.5 }, []]) {
        assert.throws(() => config.resolveConfig(value), error => error.code === 'INVALID_CONFIG'
          && error.failure.code === error.code);
      }
      assert.deepEqual(config.resolveConfig({}), config.DEFAULTS);
      record.config = { originalDefaults: config.DEFAULTS, invalidCases: 7, immutable: true };
    });

    await t.test('original provider offers two model routes independent of the application catalog', async () => {
      let adapter, providers;
      provider.apply({ llm: { registerAdapter: (ids, value) => { providers = ids; adapter = value; } } });
      assert.deepEqual(providers, ['chatdemo']);
      const models = await adapter.listModels();
      assert.deepEqual(models.map(value => value.id), ['chatdemo-flash', 'chatdemo-flash-nosearch']);
      assert.deepEqual(models[0].reasoning.efforts.map(value => value.id), ['off', 'high']);
      assert.deepEqual(models[0].inputModalities, ['text', 'image']);
      assert.equal(models[0].context.contextWindow, 1048576);
      assert.equal((await adapter.prepareCall('chatdemo', 'chatdemo-flash')).model.id, 'chatdemo-flash');
      await assert.rejects(adapter.resolveModel('chatdemo', 'missing'), error => error.code === 'UNKNOWN_MODEL');
      await assert.rejects(adapter.prepareCall('chatdemo', 'missing'), error => error.code === 'UNKNOWN_MODEL');
      record.providerContract = { modelIds: models.map(value => value.id), metadataVerified: true,
        adapterStreamCalled: false, retryPolicy: adapter.providerRetryPolicy() };
    });

    await t.test('original request keeps signed read-link replay and removes client tool history', () => {
      const reminder = wire.createReminder({ now: new Date(2026, 11, 25, 12), locale: 'en-US' });
      assert.equal(reminder, '2026-12-25,Friday,,Web,English');
      const use = { type: 'server_tool_use', id: 'read-1', name: 'deepseek_read_url', kind: 'read_link', input: { url: 'https://fixture.invalid' } };
      const result = { type: 'web_fetch_tool_result', tool_use_id: 'read-1', kind: 'read_link', signature: 'fixture-signature' };
      const built = wire.buildMessages({ reminder, messages: [
        { role: 'user', content: [{ type: 'text', text: 'first' }] },
        { role: 'assistant', content: [{ type: 'reasoning', text: 'omitted thinking' }, { type: 'text', text: 'answer' },
          { type: 'tool-call', name: 'client-tool', input: {} }],
          source: { replayState: { response: { kind: wire.REPLAY_KIND, version: 1, reminder, readLinks: [{ use, result }] } } } },
        { role: 'user', content: [{ type: 'text', text: 'unanswered' }] },
        { role: 'assistant', content: [{ type: 'reasoning', text: 'no answer' }] },
        { role: 'user', content: [{ type: 'text', text: 'current' }] },
      ] });
      assert.equal(built.system, wire.SYSTEM_PROMPT);
      assert.deepEqual(built.messages.map(value => value.role), ['latest_reminder', 'user', 'assistant', 'user']);
      assert.deepEqual(built.messages[2].content, [use, result, { type: 'text', text: 'answer' }]);
      const body = wire.buildBody({ ...built });
      assert.equal(body.model, 'deepseek-flash');
      assert.deepEqual(body.tools.map(value => value.name), ['deepseek_read_url', 'deepseek_web_search']);
      assert.deepEqual(body.safety_check, { level: 'high' });
      for (const key of ['max_tokens', 'temperature', 'output_config']) assert.equal(key in body, false);
      const noSearch = wire.buildBody({ ...built, thinking: false, search: false });
      assert.deepEqual(noSearch.thinking, { type: 'disabled' });
      assert.deepEqual(noSearch.tools.map(value => value.name), ['deepseek_read_url']);
      record.wire = { historyRoles: built.messages.map(value => value.role), signedReplayRetained: true,
        clientToolsOmitted: true, searchAndThinkingVariants: true };
    });

    await t.test('original SSE reader and stream mapper preserve text, usage and replay', async () => {
      const events = [{ type: 'message_start', message: { usage: { input_tokens: 8 } } },
        { type: 'content_block_start', index: 0, content_block: { type: 'text', text: 'Hello' } },
        { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: ' fixture' } },
        { type: 'content_block_stop', index: 0 },
        { type: 'message_delta', delta: { stop_reason: 'end_turn' }, usage: { output_tokens: 3 } },
        { type: 'message_stop' }];
      const encoded = new TextEncoder().encode(events.map(value => 'data: ' + JSON.stringify(value) + '\n\n').join(''));
      const input = new ReadableStream({ start(controller) {
        for (let i = 0; i < encoded.length; i += 7) controller.enqueue(encoded.slice(i, i + 7));
        controller.close();
      } });
      const chunks = await Array.fromAsync(streams.mapEvents(sse.readSse(input), { model: 'chatdemo-flash', reminder: 'fixture' }));
      assert.equal(chunks.find(value => value.type === 'block-end').block.text, 'Hello fixture');
      assert.deepEqual(chunks.find(value => value.type === 'usage').usage,
        { inputTokens: 8, outputTokens: 3, totalTokens: 11 });
      assert.equal(chunks.at(-1).reason.kind, 'stop');
      assert.equal(chunks.at(-1).replayState.response.reminder, 'fixture');
      await assert.rejects(Array.fromAsync(streams.mapEvents(events.slice(0, -1), {})),
        error => error.code === 'STREAM_CLOSED');
      record.stream = { splitInputBytes: 7, text: 'Hello fixture', totalTokens: 11, incompleteStreamRejected: true };
    });

    await t.test('original preset selects lazily, restores selection and preserves later user choice', () => {
      const initial = { provider: 'fixture', model: 'original', reasoningEffort: 'high' };
      const f = modelFixture(model);
      try {
        f.emit('agent-preset/selected', 'a', 'chatdemo');
        const a = f.agent('a', initial);
        f.live.set('a', a);
        f.emit('agent/created', { agent: a, source: 'startup' });
        assert.deepEqual(a.model.current(), { provider: 'chatdemo', model: 'chatdemo-flash' });
        a.setCurrent(initial);
        f.emit('session/event', a.session, { type: 'model/selection', data: initial });
        assert.equal(a.model.current().provider, 'chatdemo');
        f.selectPreset('standard');
        f.emit('agent-preset/selected', 'a', 'standard');
        assert.deepEqual(a.model.current(), initial);
        f.selectPreset('chatdemo');
        f.emit('agent-preset/selected', 'a', 'chatdemo');
        a.setHeader({ config: { provider: 'chatdemo' } });
        const manual = { provider: 'fixture', model: 'manual' };
        a.setCurrent(manual);
        f.emit('session/event', a.session, { type: 'model/selection', data: manual });
        assert.deepEqual(a.model.current(), manual);
        f.selectPreset('standard');
        f.emit('agent-preset/selected', 'a', 'standard');
        assert.deepEqual(a.model.current(), manual);
        f.emit('agent/disposed', { agent: a });
      } finally { f.close(); }
      const reloaded = modelFixture(model, { fallback: initial });
      try {
        const b = reloaded.agent('b', { provider: 'chatdemo', model: 'chatdemo-flash' });
        reloaded.live.set('b', b);
        reloaded.emit('agent/created', { agent: b, source: 'resume' });
        reloaded.selectPreset('standard');
        reloaded.emit('agent-preset/selected', 'b', 'standard');
        assert.deepEqual(b.model.current(), initial);
      } finally { reloaded.close(); }
      record.preset = { lazyAgentSelected: true, preRequestCorrection: true, previousSelectionRestored: true,
        laterManualSelectionPreserved: true, deploymentDefaultAfterReload: true };
    });

    await t.test('original silence registers scoped tool restriction and empty cwd, then disposes both', () => {
      const values = [], released = [], effects = [];
      silence.apply({ tools: { restrict: value => { values.push({ tools: value }); return () => released.push('tools'); } },
        systemPrompt: { context: value => { values.push({ context: value }); return () => released.push('context'); } },
        effect: factory => effects.push(factory()) }, { allow: [] });
      assert.deepEqual(values, [{ tools: { allow: [] } },
        { context: { name: 'working-directory:current', order: 0, text: '', interpolate: false } }]);
      effects.reverse().forEach(dispose => dispose());
      assert.deepEqual(released, ['context', 'tools']);
      record.silence = { restriction: 'allow empty', cwdContextEmpty: true, bothDisposersCalled: true,
        scopeImplementedByHost: false };
    });
    for (const [file, digest] of Object.entries(originals)) {
      assert.equal(sha256(await readFile(join(p.pkg, file))), digest, file);
    }
    await p.close();
    assert.equal(record.networkInvoked, false);
    record.originalFilesUnchanged = true;
    record.verified = true;
  });
