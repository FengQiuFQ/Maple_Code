import { LlmAdapter } from './vendor/dsh-llm.mjs';

function message({ role, content, toolCallId }) {
  const text = type => content.filter(part => part.type === type).map(part => part.text).join('');
  const result = { role: role === 'developer' ? 'system' : role, content: text('text') };
  if (role === 'tool') result.tool_call_id = toolCallId;
  if (role === 'assistant') {
    const calls = content.filter(part => part.type === 'tool-call');
    if (calls.length) result.tool_calls = calls.map(call => ({
      type: 'function', id: call.id, function: { name: call.name,
        arguments: typeof call.arguments === 'string' ? call.arguments : JSON.stringify(call.arguments) },
    }));
    const reasoning = text('reasoning');
    if (reasoning) result.reasoning_content = reasoning;
  }
  return result;
}

async function* chunks(response) {
  let buffer = '', bytes = 0;
  for await (const fragment of response.body.pipeThrough(new TextDecoderStream())) {
    if ((bytes += Buffer.byteLength(fragment)) > 8 * 1024 * 1024) throw Error('WorkBuddy response exceeds limit');
    const lines = (buffer + fragment).split(/\r?\n/u);
    buffer = lines.pop();
    for (const line of lines) {
      if (!line.startsWith('data:')) continue;
      const data = line.slice(5).trim();
      if (data === '[DONE]') return;
      if (data) yield JSON.parse(data);
    }
  }
  if (buffer.startsWith('data:') && buffer.slice(5).trim() !== '[DONE]') yield JSON.parse(buffer.slice(5));
}

class BuddyAdapter extends LlmAdapter {
  rows = new Map();

  constructor(api) {
    super();
    this.api = api;
  }

  providerInfo(id) {
    return { id, name: { workbuddy: 'WorkBuddy', 'workbuddy-optimize': 'WorkBuddy Optimize', 'workbuddy-zft': 'WorkBuddy ZFT' }[id] };
  }

  listModels(provider) {
    return [...this.rows].map(([id, { model, slot }]) => ({
      provider, id, name: (model.name || model.id) + (slot === 'global' ? ' · Global' : ''), inputModalities: ['text'],
    }));
  }

  resolveModel(provider, id, signal) {
    signal?.throwIfAborted();
    const row = this.rows.get(id);
    if (!row) throw Error('WorkBuddy model unavailable');
    const { model, settings } = row;
    const tiers = this.api.levels.filter(level => level !== 'off' && model.reasoning?.supportedEfforts?.includes(level));
    const efforts = model.reasoning?.canDisableThinking === true ? ['off', ...tiers] : tiers;
    const preferred = [settings.defaultThinkingEfforts?.[model.id], model.reasoning?.defaultEffort]
      .find(level => tiers.includes(level)) ?? tiers[Math.floor(tiers.length / 2)];
    return { provider, id, name: model.name || model.id, inputModalities: ['text'],
      ...(Number.isSafeInteger(model.contextWindow) && model.contextWindow > 0 && { context: { contextWindow: model.contextWindow } }),
      ...(tiers.length && { reasoning: { efforts: efforts.map(id => ({ id, name: id })), defaultEffort: preferred } }),
    };
  }

  async *stream({ model, messages, tools, maxTokens, reasoningEffort, signal }) {
    const row = this.rows.get(model);
    if (!row) throw Error('WorkBuddy model unavailable');
    const body = { model: row.model.id, stream: true, messages: messages.map(message),
      ...(maxTokens && { max_tokens: maxTokens }),
      ...(reasoningEffort && { reasoning_effort: reasoningEffort }),
      ...(tools?.length && { tools: tools.map(({ name, description, parameters }) =>
        ({ type: 'function', function: { name, description, parameters } })) }),
    };
    const response = await this.api.buddyChat(row, body, signal);
    const calls = new Map();
    let finish, usage;
    for await (const chunk of chunks(response)) {
      signal.throwIfAborted();
      if (chunk.error) throw Error('WorkBuddy completion failed');
      if (chunk.usage) {
        const u = chunk.usage;
        usage = u;
        const cached = u.prompt_tokens_details?.cached_tokens ?? u.prompt_cache_hit_tokens ?? 0;
        if ([u.prompt_tokens, u.completion_tokens, cached].every(n => Number.isSafeInteger(n) && n >= 0)) {
          yield { type: 'usage', usage: { inputTokens: Math.max(0, u.prompt_tokens - cached),
            outputTokens: u.completion_tokens, cacheReadTokens: cached } };
        }
      }
      const choice = chunk.choices?.[0];
      if (!choice) continue;
      const part = choice.delta ?? {};
      const thought = part.reasoning_content ?? part.reasoning;
      if (typeof thought === 'string' && thought) yield { type: 'reasoning-delta', index: 0, text: thought };
      if (typeof part.content === 'string' && part.content) yield { type: 'text-delta', index: 1, text: part.content };
      for (const [i, fragment] of (part.tool_calls ?? []).entries()) {
        const index = fragment.index ?? i;
        const call = calls.get(index) ?? { id: '', name: '', argumentsDelta: '' };
        if (fragment.id) call.id = fragment.id;
        call.name += fragment.function?.name ?? '';
        call.argumentsDelta += fragment.function?.arguments ?? '';
        calls.set(index, call);
      }
      if (choice.finish_reason) finish = choice.finish_reason;
    }
    if (usage) this.api.recordUsage(usage, row.account, row.model.id);
    if (!['stop', 'length', 'tool_calls'].includes(finish)) throw Error('WorkBuddy stream ended unexpectedly');
    if (finish !== 'length') {
      let index = 2;
      for (const call of calls.values()) {
        if (!call.id || !call.name) throw Error('WorkBuddy tool call incomplete');
        yield { type: 'tool-call-delta', index: index++, ...call };
      }
    }
    yield { type: 'finish', reason: { kind: finish === 'length' ? 'max-tokens' : calls.size ? 'tool-calls' : 'stop' } };
  }
}

// The catalog belongs to this installation. Global models use the same prefix
// as the original bridge; session requests never pick a different region.
export function mountBuddy(ctx, provider, api) {
  const adapter = new BuddyAdapter(api);
  ctx.llm.registerAdapter([provider], adapter);
  let current, timer, disposed = false;
  async function read(cancel) {
    const signal = AbortSignal.any([cancel, AbortSignal.timeout(15000)]);
    const config = api.settings();
    const lists = await Promise.all(['cn', 'global'].map(async slot => {
      const settings = config.regions?.[slot] ?? {};
      if (settings.enabled === false) return [];
      const preferred = api.account(slot) || config.accounts?.[slot];
      const rows = await api.buddyModels(slot, preferred, signal, settings).catch(() => []);
      return rows.filter(({ model }) => typeof model.id === 'string' && model.id)
        .map(row => [(slot === 'global' ? 'global:' : '') + row.model.id, { ...row, settings }]);
    }));
    if (cancel.aborted) return;
    adapter.rows = new Map(lists.flat());
    await ctx.emit('llm/models-updated', provider);
  }
  function refresh(invalidate = true) {
    if (disposed) return;
    current?.abort();
    clearTimeout(timer);
    if (invalidate && adapter.rows.size) {
      adapter.rows.clear();
      void ctx.emit('llm/models-updated', provider);
    }
    timer = setTimeout(() => {
      current = new AbortController();
      void read(current.signal)
        .catch(() => ctx.logger.warn('WorkBuddy catalog unavailable'));
    }, 100);
  }
  ctx.on('settings/document-updated', ns => { if (ns === api.settingsNs) refresh(); });
  ctx.on('dispose', () => { disposed = true; clearTimeout(timer); current?.abort(); });
  refresh();
  return refresh;
}
