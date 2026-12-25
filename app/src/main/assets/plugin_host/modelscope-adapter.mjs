import { LlmAdapter } from './vendor/dsh-llm.mjs';

function wireMessage({ role, content, toolCallId }) {
  const join = type => content.filter(block => block.type === type).map(block => block.text).join('');
  const message = { role: role === 'developer' ? 'system' : role, content: join('text') };
  if (role === 'tool') message.tool_call_id = toolCallId;
  if (role === 'assistant') {
    const reasoning = join('reasoning');
    if (reasoning) message.reasoning_content = reasoning;
    const calls = content.filter(block => block.type === 'tool-call');
    if (calls.length) message.tool_calls = calls.map(call => ({
      id: call.id, type: 'function', function: {
        name: call.name, arguments: typeof call.arguments === 'string' ? call.arguments : JSON.stringify(call.arguments),
      },
    }));
  }
  return message;
}

function eventData(event) {
  return event.split(/\r?\n/u).filter(line => line.startsWith('data:'))
    .map(line => line.slice(5).trimStart()).join('\n').trimEnd();
}

async function* completions(response) {
  if (!response.ok || !response.body) {
    await response.body?.cancel();
    throw Error('ModelScope gateway HTTP ' + response.status);
  }
  const json = response.headers.get('content-type')?.toLowerCase().includes('application/json');
  let pending = '', size = 0;
  for await (const text of response.body.pipeThrough(new TextDecoderStream())) {
    size += Buffer.byteLength(text);
    if (size > 8 * 1024 * 1024) throw Error('ModelScope response exceeds limit');
    pending += text;
    if (json) continue;
    const events = pending.split(/\r?\n\r?\n/u);
    pending = events.pop();
    for (const event of events) {
      const data = eventData(event);
      if (data === '[DONE]') return;
      if (data) yield JSON.parse(data);
    }
  }
  // Some upstreams close immediately after the last usage/finish record.
  const tail = json ? pending : eventData(pending);
  if (tail && tail !== '[DONE]') yield JSON.parse(tail);
}

// Only transport to the original plugin's bound loopback gateway. The pool
// continues to own upstream credentials, model aliases, quotas and retries.
export class PoolAdapter extends LlmAdapter {
  constructor(name, models, port, key) {
    super();
    this.name = name;
    this.models = models;
    this.port = port;
    this.key = key;
  }

  providerInfo(id) { return { id, name: this.name }; }

  listModels() {
    // The host resolves every listed model's limits immediately afterwards.
    // Use that same snapshot instead of rebuilding the full catalog per row.
    const models = this.models();
    this.catalog = new Map(models.map(row => [row.id, row]));
    return models.map(({ provider, id, name }) => ({ provider, id, name, inputModalities: ['text'] }));
  }

  resolveModel(provider, id, signal) {
    signal?.throwIfAborted();
    if (!this.catalog) this.listModels();
    const model = this.catalog.get(id);
    if (model?.provider !== provider) throw Error('ModelScope model unavailable');
    return { provider, id, name: model.name, inputModalities: ['text'], context: { contextWindow: model.contextWindow },
      ...(model.maxTokens && { defaultMaxTokens: model.maxTokens }) };
  }

  async *stream({ model, messages, tools, maxTokens, signal }) {
    const port = this.port(), key = this.key();
    if (!Number.isInteger(port) || port <= 0 || port > 65535 || !key) throw Error('ModelScope gateway unavailable');
    const response = await fetch('http://127.0.0.1:' + port + '/v1/chat/completions', {
      method: 'POST', signal, redirect: 'error',
      headers: { 'content-type': 'application/json', 'accept-encoding': 'identity', authorization: 'Bearer ' + key },
      body: JSON.stringify({ model, messages: messages.map(wireMessage), stream: true, stream_options: { include_usage: true },
        ...(maxTokens && { max_tokens: maxTokens }),
        ...(tools?.length && { tools: tools.map(({ name, description, parameters }) =>
          ({ type: 'function', function: { name, description, parameters } })) }),
      }),
    });
    let finish;
    const calls = new Map();
    for await (const result of completions(response)) {
      signal?.throwIfAborted();
      if (result.error) throw Error('ModelScope completion failed');
      if (Number.isSafeInteger(result.usage?.prompt_tokens) && Number.isSafeInteger(result.usage.completion_tokens)) {
        const usage = result.usage;
        const cache = usage.prompt_tokens_details?.cached_tokens ?? usage.prompt_cache_hit_tokens ?? 0;
        yield { type: 'usage', usage: { inputTokens: Math.max(0, usage.prompt_tokens - cache),
          outputTokens: usage.completion_tokens, cacheReadTokens: cache } };
      }
      const choice = result.choices?.[0];
      if (!choice) continue;
      const part = choice.delta ?? choice.message ?? {};
      const reasoning = part.reasoning_content ?? part.reasoning;
      if (typeof reasoning === 'string' && reasoning) yield { type: 'reasoning-delta', index: 0, text: reasoning };
      if (typeof part.content === 'string' && part.content) yield { type: 'text-delta', index: 1, text: part.content };
      for (const [i, fragment] of (part.tool_calls ?? []).entries()) {
        const index = fragment.index ?? i;
        const call = calls.get(index) ?? { id: '', name: '', argumentsDelta: '' };
        if (fragment.id) call.id = fragment.id;
        call.name += fragment.function?.name ?? '';
        const args = fragment.function?.arguments;
        if (args != null) call.argumentsDelta += typeof args === 'string' ? args : JSON.stringify(args);
        calls.set(index, call);
      }
      if (choice.finish_reason) finish = choice.finish_reason;
    }
    if (!['stop', 'length', 'tool_calls'].includes(finish)) throw Error('ModelScope completion incomplete');
    if (finish !== 'length') {
      let index = 2;
      for (const call of calls.values()) {
        if (!call.id || !call.name) throw Error('ModelScope tool call incomplete');
        yield { type: 'tool-call-delta', index: index++, ...call };
      }
    }
    yield { type: 'finish', reason: { kind: finish === 'length' ? 'max-tokens' : finish === 'tool_calls' ? 'tool-calls' : 'stop' } };
  }
}
