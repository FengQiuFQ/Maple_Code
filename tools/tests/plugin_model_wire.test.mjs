import assert from 'node:assert/strict';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const local = ['dsh-local-ai-0.2.44.tgz',
  'sha512-8naZShjIrwo7pRtmgEN6vEfSXXCSfRGjpEITzMnEFqRs4Bil0ZMKAWSx/r+DPEiYjbCgDBHC2vFL04EhLWnQdA=='];
const demo = ['dsh-chatdemo-preset-0.1.1.tgz',
  'sha512-sL9WBRuzAiUzzwVUTb2QUVxhT/UsNGHelRCs5qa59qJTkD0jQs5OKW+fvz5tiyBbP3cbCtZro9ZKcCzjiPgodg=='];
const tools = [{ type: 'function', function: { name: 'lookup', description: 'Find a city',
  parameters: { type: 'object', properties: { city: { type: 'string' } } } } }];
const localParams = content => ({ provider: 'ollama', model: 'fixture-model', maxTokens: 71,
  messages: [{ role: 'system', content: 'fixture' }, { role: 'user', content }] });

test('Ollama original adapter through JSONL: model discovery, tools, ACK isolation, cancel and recovery',
  { skip: !available(local), timeout: 40000 }, async t => {
    const p = await open(t, local, undefined, [], { modelFixture: true });
    assert.deepEqual(p.init.modelRoutes.map(row => [row.provider, row.id]), [['ollama', 'fixture-model']]);
    assert.deepEqual((await p.request('models.list')).modelRoutes, p.init.modelRoutes);
    const run = async (host, input) => {
      const frames = [];
      const result = await host.request('model.complete', localParams(input), frame => frames.push(frame));
      assert.deepEqual(frames.map(({ seq, kind, delta }) => [seq, kind, delta]),
        [[1, 'thinking', 'plan'], [2, 'text', 'response:'], [3, 'text', input]]);
      assert.equal(result.message.content, 'response:' + input);
      assert.equal(result.message.reasoning_content, 'plan');
      assert.equal(result.message.finish_reason, 'stop');
      assert.equal(result.usage.inputTokens, 8);
      assert.equal(result.usage.outputTokens, 3);
    };
    await Promise.all([run(p, 'first'), run(p, '第二次')]);
    const params = { ...localParams('call-tool'), tools };
    const { message } = await p.request('model.complete', params);
    assert.equal(message.finish_reason, 'tool_calls');
    const [call] = message.tool_calls;
    assert.ok(call.id);
    assert.equal(call.function.name, 'lookup');
    assert.deepEqual(JSON.parse(call.function.arguments), { city: '杭州' });
    const next = await p.request('model.complete', { ...params, messages: [...params.messages, message,
      { role: 'tool', tool_call_id: call.id, content: 'sunny' }] }, () => {});
    assert.equal(next.message.content, 'response:sunny');
    await assert.rejects(p.request('model.complete', { ...params, model: 'unknown' }), /unavailable/i);
    await assert.rejects(p.request('model.complete', localParams('truncate'), () => {}), /STREAM_CLOSED|stream ended/i);
    await assert.rejects(p.request('model.complete', localParams('cancel'), () => { throw Error('cancel now'); }), /cancel now/);
    await run(p, 'after-cancel');
    await p.close();
    const restarted = await p.restart();
    assert.deepEqual(restarted.init.modelRoutes, p.init.modelRoutes);
    await run(restarted, 'restored');
  });

test('ChatDemo original SSE and private plugin key through host: text-only tool history and model metadata',
  { skip: !available(demo), timeout: 30000 }, async t => {
    const p = await open(t, demo, undefined, [], { modelFixture: true, initConfig: { apiKey: 'fixture-chat-key' } });
    assert.equal(JSON.stringify(p.init).includes('fixture-chat-key'), false);
    const routes = p.init.modelRoutes;
    assert.deepEqual(routes.map(row => row.id), ['chatdemo-flash', 'chatdemo-flash-nosearch']);
    assert.deepEqual(routes[0].efforts, ['off', 'high']);
    assert.equal(routes[0].contextWindow, 1048576);
    const frames = [];
    const result = await p.request('model.complete', { provider: 'chatdemo', model: routes[0].id, tools,
      messages: [{ role: 'user', content: 'hello' },
        { role: 'assistant', tool_calls: [{ id: 'call-1', function: { name: 'lookup', arguments: '{}' } }] },
        { role: 'tool', tool_call_id: 'call-1', content: 'answer' }, { role: 'user', content: 'follow up' }],
    }, frame => frames.push(frame));
    assert.equal(result.message.content, 'Hello fixture');
    assert.equal(frames.map(frame => frame.delta).join(''), result.message.content);
    assert.equal(result.usage.inputTokens, 8);
    assert.equal(result.usage.outputTokens, 3);
  });
