import assert from 'node:assert/strict';

// Only the final HTTP hop is simulated. There is no fallback to the network.
export async function modelFetch(input, init = {}) {
  try {
    return await fixture(input, init);
  } catch (error) {
    // Providers map transport errors to a category. Preserve assertion details in tests.
    if (error.name !== 'AbortError') console.error('[model-wire]', error.message);
    throw error;
  }
}

async function fixture(input, init) {
  const url = String(input);
  const headers = new Headers(init.headers);
  assert.equal(init.redirect, 'error');
  assert.equal(headers.has('authorization'), false);
  assert.equal(headers.has('cookie'), false);
  init.signal?.throwIfAborted();
  if (url === 'http://127.0.0.1:11434/api/tags') {
    assert.equal(init.method ?? 'GET', 'GET');
    return Response.json({ models: [{ name: 'fixture-model', model: 'fixture-model', size: 123, digest: 'a'.repeat(64) }] });
  }
  assert.equal(init.method, 'POST');
  const body = JSON.parse(init.body);
  if (url === 'http://127.0.0.1:11434/api/show') {
    assert.equal(body.name, 'fixture-model');
    return Response.json({ capabilities: ['completion', 'tools'], model_info: { 'fixture.context_length': 16384 } });
  }
  assert.equal(body.stream, true);
  if (url === 'http://127.0.0.1:11434/api/chat') {
    assert.equal(headers.has('x-api-key'), false);
    assert.equal(init.credentials, 'omit');
    assert.equal(body.model, 'fixture-model');
    assert.equal(body.options.num_predict, 71);
    assert.equal(body.messages[0].role, 'system');
    const last = body.messages.at(-1);
    const tool = last.content === 'call-tool';
    if (tool) assert.equal(body.tools[0].function.name, 'lookup');
    if (last.role === 'tool') {
      assert.equal(last.tool_name, 'lookup');
      assert.deepEqual(body.messages.at(-2).tool_calls[0].function.arguments, { city: '杭州' });
    } else assert.equal(last.role, 'user');
    const frames = tool
      ? [{ tool_calls: [{ function: { name: 'lookup', arguments: { city: '杭州' } } }] }]
      : [{ thinking: 'plan' }, { content: 'response:' }, { content: last.content }];
    const lines = frames.map(message => ({ message: { role: 'assistant', ...message }, done: false }));
    if (last.content !== 'truncate') lines.push({ done: true, done_reason: tool ? 'tool_calls' : 'stop',
      message: { role: 'assistant', content: '' }, prompt_eval_count: 8, eval_count: 3 });
    return new Response(lines.map(value => JSON.stringify(value) + '\n').join(''),
      { headers: { 'content-type': 'application/x-ndjson' } });
  }
  assert.equal(url, 'https://api.deepseek.com/anthropic/v1/messages');
  assert.equal(headers.get('x-api-key'), 'fixture-chat-key');
  assert.equal(body.model, 'deepseek-flash');
  assert.deepEqual(body.messages.map(value => value.role), ['user', 'assistant', 'latest_reminder', 'user']);
  assert.equal(body.tools.some(tool => tool.name === 'lookup'), false);
  assert.match(JSON.stringify(body.messages.at(-1)), /\[Tool result call-1\].*answer.*follow up/);
  const events = [{ type: 'message_start', message: { usage: { input_tokens: 8 } } },
    { type: 'content_block_start', index: 0, content_block: { type: 'text', text: 'Hello' } },
    { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: ' fixture' } },
    { type: 'content_block_stop', index: 0 },
    { type: 'message_delta', delta: { stop_reason: 'end_turn' }, usage: { output_tokens: 3 } },
    { type: 'message_stop' }];
  return new Response(events.map(value => 'data: ' + JSON.stringify(value) + '\n\n').join(''),
    { headers: { 'content-type': 'text/event-stream' } });
}
