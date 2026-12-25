import assert from 'node:assert/strict';
import test from 'node:test';
import { createPluginText } from '../../app/src/main/assets/plugin_host/plugin-text.mjs';

function setup() {
  const controller = new AbortController();
  const sessionId = 'roadmap';
  const sent = [];
  const bridge = createPluginText(message => sent.push(message));
  const params = {
    id: 'batch', surface: 'panel', action: 'organize', userGesture: true, modelText: true,
    scope: { sessionId }, hostContext: { sessionId, model: { provider: 'p', id: 'm' } },
  };
  const options = {
    provider: 'p', model: 'm', system: 'format', maxTokens: 8192, signal: new AbortController().signal,
    messages: [{ role: 'user', content: [{ type: 'text', text: 'text' }] }],
  };
  const run = work => bridge.run({ id: 4, op: 'invoke', params }, controller.signal, work);
  const collect = extra => Array.fromAsync(bridge.service.stream({ ...options, ...extra }));
  return { run, collect, bridge, sent, params, controller };
}

test('text stream matches the request and attempt, emits the final value once and bounds corrective retries', async () => {
  const { run, collect, bridge, sent } = setup();
  await run(async () => {
    const result = collect();
    assert.deepEqual(sent, [{ id: 4, modelCall: { attempt: 1, provider: 'p', model: 'm', system: 'format', input: 'text', maxTokens: 8192 } }]);
    assert.equal((await collect()).at(-1).reason.kind, 'error');
    bridge.reply(5, { attempt: 1, text: 'other', reason: 'stop' });
    bridge.reply(4, { attempt: 2, text: 'later', reason: 'stop' });
    bridge.reply(4, { attempt: 1, text: 'first', reason: 'max-tokens' });
    assert.deepEqual(await result, [
      { type: 'block-start', index: 0, blockType: 'text' },
      { type: 'text-delta', index: 0, text: 'first' },
      { type: 'block-end', index: 0, block: { type: 'text', text: 'first' } },
      { type: 'finish', reason: { kind: 'max-tokens' } },
    ]);
    const second = collect();
    bridge.reply(4, { attempt: 1, text: 'replayed', reason: 'stop' });
    bridge.reply(4, { attempt: 2, error: 'private detail', text: 'leaked', reason: 'stop' });
    const failed = await second;
    assert.equal(failed.length, 1);
    assert.equal(failed[0].reason.kind, 'error');
    assert.doesNotMatch(JSON.stringify(failed), /private|leaked/);
    assert.equal((await collect()).at(-1).reason.kind, 'error');
    assert.equal(sent.length, 2);
  });
  assert.deepEqual(bridge.service.listProviders(), []);
});

test('text stream rejects unrelated callbacks, route substitutions, history, extra payloads and tools before dispatch', async () => {
  for (const change of [{ surface: 'composer.actions' }, { action: 'split' }, { id: 'other' },
    { promptId: 'prompt' }, { userGesture: 'true' }, { modelText: 1 }, { scope: { sessionId: 'other' } }]) {
    const { run, collect, params, sent } = setup();
    Object.assign(params, change);
    assert.equal((await run(collect)).at(-1).reason.kind, 'error');
    assert.equal(sent.length, 0);
  }
  const { run, collect, sent } = setup();
  for (const change of [{ messages: [{}, {}] }, { messages: [{ role: 'user', content: [{ type: 'image' }] }] },
    { tools: [] }, { provider: 'unrelated' }, { model: 'other' }, { maxTokens: 8193 },
    { system: 'x'.repeat(262144) }, { reasoningEffort: 'high' }]) {
    assert.equal((await run(() => collect(change))).at(-1).reason.kind, 'error');
  }
  assert.equal(sent.length, 0);
});

test('text stream settles on either cancellation signal and ignores late results', async () => {
  for (const owner of [true, false]) {
    const { run, collect, bridge, controller, sent } = setup();
    const caller = new AbortController();
    await run(async () => {
      const answer = collect({ signal: caller.signal });
      (owner ? controller : caller).abort();
      const chunks = await answer;
      assert.equal(chunks.length, 1);
      assert.equal(chunks[0].reason.kind, 'aborted');
      bridge.reply(4, { attempt: 1, text: 'late', reason: 'stop' });
      assert.equal(sent.length, 1);
    });
  }
});

test('draft and batch bridges cannot reuse each other’s grant or a prepared call from a different session', async () => {
  const { bridge: batch, params, controller } = setup();
  const rewrite = createPluginText(() => assert.fail('unexpected dispatch'), { rewrite: true });
  const draft = {
    v: 1, pkg: 'dsh-prompt-rewriter', id: 'rewrite-draft', surface: 'composer.actions',
    context: { draft: 'review this' }, scope: params.scope, hostContext: params.hostContext,
    modelText: true, userGesture: true,
  };
  const run = (bridge, params, work) => bridge.run({ id: 1, op: 'invoke', params }, controller.signal, work);
  const config = { provider: 'p', model: 'm', maxTokens: 1000 };
  const prepare = extra => rewrite.service.prepareCall({ ...config, ...extra }, controller.signal);
  assert.equal(batch.service.prepareCall, undefined);
  assert.equal(rewrite.service.stream, undefined);
  await run(batch, draft, async () => {
    assert.equal((await Array.fromAsync(batch.service.stream({}))).at(-1).reason.kind, 'error');
  });
  await run(rewrite, params, () => assert.throws(() => prepare(), /Model unavailable/));
  const call = await run(rewrite, draft, () => {
    for (const invalid of [{ model: 'other' }, { provider: 'other' }, { tools: [] }]) {
      assert.throws(() => prepare(invalid), /Model unavailable/);
    }
    const call = prepare();
    assert.throws(() => call.stream({ sessionId: 'other' }), /Session unavailable/);
    return call;
  });
  await run(rewrite, draft, () => assert.throws(() => call.stream({}), /Session unavailable/));
});
