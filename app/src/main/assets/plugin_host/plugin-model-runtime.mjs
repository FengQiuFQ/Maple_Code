// Keep adapter-owned endpoints, authentication, and replay state inside this plugin process.
export async function pluginModels(llm, signal) {
  const models = [];
  signal.throwIfAborted();
  for (const { id: provider, name: providerName } of llm.listProviders()) {
    for (const { id, name } of await llm.listModels(provider)) {
      signal.throwIfAborted();
      const { context, reasoning } = await llm.resolveModelInfo(provider, id, signal);
      models.push({ provider, providerName, id, name,
        ...(context && { contextWindow: context.contextWindow }),
        ...(reasoning && { efforts: reasoning.efforts.map(e => e.id), defaultEffort: reasoning.defaultEffort }),
      });
    }
  }
  signal.throwIfAborted();
  return models;
}

function textOf(content) {
  if (content == null) return '';
  if (typeof content === 'string') return content;
  if (Array.isArray(content) && content.every(block => block.type === 'text' && typeof block.text === 'string')) {
    return content.map(block => block.text).join('');
  }
  throw Error('Expected text content for plugin model');
}

function argumentsOf(value) {
  return typeof value === 'string' ? value : JSON.stringify(value ?? {});
}

function history(dsh, { provider, model, messages }) {
  const result = [];
  for (const message of messages) {
    const text = textOf(message.content);
    if (message.role === 'system' || message.role === 'developer') {
      result.push(dsh.createSystemMessage(text));
    } else if (message.role === 'assistant') {
      const content = [];
      if (message.reasoning_content) content.push({ type: 'reasoning', text: message.reasoning_content });
      if (text) content.push({ type: 'text', text });
      for (const { id, function: fn } of message.tool_calls ?? []) {
        const args = argumentsOf(fn.arguments);
        content.push(provider === 'chatdemo'
          ? { type: 'text', text: '\n[Tool call ' + id + '] ' + fn.name + '(' + args + ')' }
          : { type: 'tool-call', id, name: fn.name, arguments: args });
      }
      result.push(dsh.createAssistantMessage({ content, source: { provider, model } }));
    } else if (message.role === 'tool' && provider !== 'chatdemo') {
      result.push(dsh.createToolResultMessage({ callId: message.tool_call_id,
        content: [{ type: 'text', text }], isError: message.is_error === true }));
    } else if (message.role === 'user' || message.role === 'tool') {
      // ChatDemo accepts only user/assistant pairs and drops consecutive user turns.
      const value = message.role === 'tool' ? '[Tool result ' + message.tool_call_id + ']\n' + text : text;
      const previous = provider === 'chatdemo' && result.at(-1)?.role === 'user' ? result.pop() : null;
      const content = [...(previous?.content ?? []), { type: 'text', text: previous ? '\n\n' + value : value }];
      result.push(dsh.createUserMessage({ content, source: { kind: 'user' } }));
    } else throw Error('Invalid plugin model message role');
  }
  return result;
}

export async function completePluginModel(llm, params, signal, emit) {
  signal.throwIfAborted();
  const { provider, model, reasoningEffort, maxTokens } = params;
  const available = await llm.isModelInCatalog(provider, model);
  signal.throwIfAborted();
  if (!available) throw Error('Plugin model unavailable');
  // The host installs the vendored runtime's peer resolver before the first call.
  const dsh = await import('./vendor/dsh-llm.mjs');
  const messages = history(dsh, params);
  const tools = provider === 'chatdemo' ? [] : (params.tools ?? []).map(({ function: fn }) => ({
    name: fn.name, description: fn.description ?? '', parameters: fn.parameters ?? { type: 'object', properties: {} },
  }));
  const call = await llm.prepareCall({ provider, model,
    ...(reasoningEffort && { reasoningEffort }),
    ...(Number.isSafeInteger(maxTokens) && maxTokens > 0 && { maxTokens }),
  }, signal);
  const stream = new dsh.BlockAssembler();
  let finish;
  for await (const chunk of call.stream({ ...call.config, messages, ...(tools.length && { tools }), signal })) {
    signal.throwIfAborted();
    stream.push(chunk);
    if (chunk.type === 'finish') finish = chunk.reason;
    if ((chunk.type === 'text-delta' || chunk.type === 'reasoning-delta') && chunk.text) {
      await emit({ kind: chunk.type === 'text-delta' ? 'text' : 'thinking', index: chunk.index, delta: chunk.text });
    }
  }
  signal.throwIfAborted();
  if (!finish) throw Error('Plugin model stream ended unexpectedly');
  if (finish.kind === 'aborted') throw new DOMException('Plugin model call cancelled', 'AbortError');
  if (finish.kind === 'error') {
    // Provider response bodies can echo credentials. Only export the failure category.
    const code = finish.failure?.code;
    throw Error('Plugin model request failed' + (Object.hasOwn(dsh.LLM_FAILURE_CODES, code) ? ': ' + code : ''));
  }
  if (!['stop', 'tool-calls', 'max-tokens'].includes(finish.kind)) throw Error('Invalid plugin model finish reason');

  // Closed blocks supersede partial deltas; the assembler also drops truncated calls.
  const blocks = stream.blocks();
  const joined = type => blocks.filter(b => b.type === type).map(b => b.text).join('');
  const calls = blocks.filter(b => b.type === 'tool-call').map(b => ({
    id: b.id, type: 'function', function: { name: b.name, arguments: argumentsOf(b.arguments) },
  }));
  if (calls.length && !tools.length) throw Error('Unexpected plugin model tool call');
  if (!calls.length && finish.kind === 'tool-calls' && provider !== 'chatdemo') throw Error('Missing plugin model tool call');
  const reasoning = joined('reasoning');
  const message = { role: 'assistant', content: joined('text'),
    ...(reasoning && { reasoning_content: reasoning }),
    ...(calls.length && { tool_calls: calls }),
    finish_reason: finish.kind === 'max-tokens' ? 'length' : calls.length ? 'tool_calls' : 'stop',
  };
  if (!stream.usage) return { message };
  const { inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens } = stream.usage;
  return { message, usage: { inputTokens, outputTokens, cacheReadTokens, cacheWriteTokens } };
}
