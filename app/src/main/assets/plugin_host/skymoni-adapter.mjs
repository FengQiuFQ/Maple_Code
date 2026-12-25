import { attributionHeaders, LlmError } from './vendor/dsh-llm.mjs';

function history(messages, responses) {
  return messages.flatMap(({ role, content, toolCallId }) => {
    const text = content.filter(block => block.type === 'text').map(block => block.text).join('');
    if (role === 'tool') return responses
      ? [{ type: 'function_call_output', call_id: toolCallId, output: text }]
      : [{ role, tool_call_id: toolCallId, content: text }];
    const calls = content.filter(block => block.type === 'tool-call').map(block => ({
      call_id: block.id, name: block.name,
      arguments: typeof block.arguments === 'string' ? block.arguments : JSON.stringify(block.arguments),
    }));
    const message = { role, content: text };
    if (!responses && role === 'assistant') {
      const reasoning = content.filter(block => block.type === 'reasoning').map(block => block.text).join('');
      if (reasoning) message.reasoning_content = reasoning;
    }
    if (!calls.length) return [message];
    if (responses) return [...(text ? [message] : []), ...calls.map(call => ({ type: 'function_call', ...call }))];
    message.tool_calls = calls.map(({ call_id, ...fn }) => ({ id: call_id, type: 'function', function: fn }));
    return [message];
  });
}

const invalid = () => new LlmError('Invalid Skymoni response', 'INVALID_RESPONSE');

// Never forward a server response body or redirected request to the application.
async function* frames(response) {
  if (!response.ok || !response.body) {
    await response.body?.cancel();
    throw new LlmError('Skymoni HTTP ' + response.status, 'HTTP_ERROR');
  }
  const json = response.headers.get('content-type')?.includes('application/json');
  let pending = '', bytes = 0;
  for await (const text of response.body.pipeThrough(new TextDecoderStream())) {
    bytes += Buffer.byteLength(text);
    if (bytes > 8 * 1024 * 1024) throw invalid();
    pending += text;
    if (json) continue;
    const lines = pending.split(/\r?\n/u);
    pending = lines.pop();
    for (const line of lines) {
      if (!line.startsWith('data:')) continue;
      const data = line.slice(5).trim();
      if (data === '[DONE]') return;
      if (data) yield JSON.parse(data);
    }
  }
  if (json) yield JSON.parse(pending);
  else if (pending.startsWith('data:') && pending.slice(5).trim() !== '[DONE]') yield JSON.parse(pending.slice(5));
}

function usageChunk(usage) {
  const input = usage.input_tokens ?? usage.prompt_tokens;
  const output = usage.output_tokens ?? usage.completion_tokens;
  const cached = usage.input_tokens_details?.cached_tokens ?? usage.prompt_tokens_details?.cached_tokens ?? 0;
  if (![input, output, cached].every(value => Number.isSafeInteger(value) && value >= 0) || input < cached) throw invalid();
  return { type: 'usage', usage: { inputTokens: input - cached, outputTokens: output, cacheReadTokens: cached } };
}

// The release's Account validates the account epoch and the authorized model
// list before dispatch. Only the ephemeral inference key reaches this transport.
export async function* streamSkymoni(origin, protocol, key, { model, messages, tools, maxTokens, signal }) {
  signal?.throwIfAborted();
  const responses = protocol === 'responses';
  const body = { model, stream: true, [responses ? 'input' : 'messages']: history(messages, responses) };
  if (responses) body.store = false;
  else body.stream_options = { include_usage: true };
  if (maxTokens) body[responses ? 'max_output_tokens' : 'max_tokens'] = maxTokens;
  if (tools?.length) body.tools = tools.map(({ name, description, parameters }) => responses
    ? { type: 'function', name, description, parameters }
    : { type: 'function', function: { name, description, parameters } });
  const response = await fetch(origin + (responses ? '/v1/responses' : '/v1/chat/completions'), {
    method: 'POST', signal, redirect: 'error', credentials: 'omit',
    headers: { ...attributionHeaders(), 'content-type': 'application/json', authorization: 'Bearer ' + key },
    body: JSON.stringify(body),
  });

  let finish;
  const calls = new Map();
  // A compact response.completed may carry only status and usage. Retain
  // streamed items, letting final fields replace (not duplicate) their deltas.
  const texts = new Map(), indices = new Map();
  function capture(item, index) {
    if (item.id) indices.set(item.id, index);
    if (item.type === 'message') {
      for (const [i, part] of (item.content ?? []).entries()) {
        if (part.type === 'output_text') texts.set(index + ':' + i, part.text);
      }
    } else if (item.type === 'function_call') {
      const previous = calls.get(index);
      calls.set(index, { id: item.call_id ?? previous?.id, name: item.name ?? previous?.name,
        arguments: item.arguments ?? previous?.arguments ?? '' });
    }
  }
  for await (const frame of frames(response)) {
    signal?.throwIfAborted();
    if (frame.error) throw invalid();
    if (responses) {
      const index = indices.get(frame.item_id ?? frame.item?.id) ?? frame.output_index ?? 0;
      if (frame.type === 'response.output_item.added' || frame.type === 'response.output_item.done') {
        capture(frame.item, index);
      } else if (frame.type === 'response.function_call_arguments.delta' || frame.type === 'response.function_call_arguments.done') {
        const call = calls.get(index) ?? { arguments: '' };
        if (frame.type === 'response.function_call_arguments.delta') call.arguments += frame.delta;
        else call.arguments = frame.arguments;
        calls.set(index, call);
      } else if (frame.type === 'response.output_text.delta' || frame.type === 'response.output_text.done') {
        const part = index + ':' + (frame.content_index ?? 0);
        if (frame.type === 'response.output_text.delta') {
          texts.set(part, (texts.get(part) ?? '') + frame.delta);
          yield { type: 'text-delta', index: 1, text: frame.delta };
        } else texts.set(part, frame.text);
      } else if (frame.type === 'response.reasoning_summary_text.delta') {
        yield { type: 'reasoning-delta', index: 0, text: frame.delta };
      } else if (frame.type === 'response.completed' || frame.type === 'response.incomplete' || frame.object === 'response') {
        const result = frame.response ?? frame;
        if (result.status === 'completed') finish = 'stop';
        else if (result.incomplete_details?.reason === 'max_output_tokens') finish = 'length';
        else throw invalid();
        if (result.usage) yield usageChunk(result.usage);
        for (const [i, item] of (result.output ?? []).entries()) capture(item, indices.get(item.id) ?? i);
        if (texts.size) yield { type: 'block-end', index: 1, block: { type: 'text', text: [...texts.values()].join('') } };
      } else if (frame.type === 'response.failed' || frame.type === 'error') throw invalid();
      continue;
    }
    if (frame.usage) yield usageChunk(frame.usage);
    const choice = frame.choices?.[0];
    if (!choice) continue;
    const part = choice.delta ?? choice.message ?? {};
    if (part.reasoning_content) yield { type: 'reasoning-delta', index: 0, text: part.reasoning_content };
    if (part.content) yield { type: 'text-delta', index: 1, text: part.content };
    for (const [i, fragment] of (part.tool_calls ?? []).entries()) {
      const index = fragment.index ?? i;
      const call = calls.get(index) ?? { id: '', name: '', arguments: '' };
      if (fragment.id) call.id = fragment.id;
      call.name += fragment.function?.name ?? '';
      call.arguments += fragment.function?.arguments ?? '';
      calls.set(index, call);
    }
    if (choice.finish_reason) finish = choice.finish_reason;
  }
  if (!['stop', 'length', 'tool_calls'].includes(finish) || (finish === 'tool_calls' && !calls.size)) throw invalid();
  if (finish !== 'length') {
    let index = 2;
    for (const call of calls.values()) {
      if (!call.id || !call.name || typeof call.arguments !== 'string') throw invalid();
      yield { type: 'block-end', index: index++, block: { type: 'tool-call', ...call } };
    }
  }
  yield { type: 'finish', reason: { kind: finish === 'length' ? 'max-tokens' : calls.size ? 'tool-calls' : 'stop' } };
}
