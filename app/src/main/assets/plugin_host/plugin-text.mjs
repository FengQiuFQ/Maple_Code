import { AsyncLocalStorage } from 'node:async_hooks';
import { ModelCatalog } from './model-catalog.mjs';

// A single Android invocation owns its route, permission, retry budget and reply.
// No inference method is installed in the general read-only model catalog.
export function createPluginText(send, { rewrite = false } = {}) {
  const active = new AsyncLocalStorage();
  const pending = new Map();
  const catalog = new ModelCatalog({ models: () => [active.getStore()?.model] }).service;

  async function* stream(options) {
    const owner = active.getStore();
    const message = options?.messages?.[0];
    const part = message?.content?.[0];
    const error = { type: 'finish', reason: { kind: 'error', failure: { code: 'model-unavailable', message: 'Model unavailable' } } };
    if (!owner?.allowed || owner.attempt >= 2 || pending.has(owner.id) ||
        options?.provider !== owner.model.provider || options?.model !== owner.model.id ||
        !Array.isArray(options.messages) || options.messages.length !== 1 || message?.role !== 'user' ||
        !Array.isArray(message.content) || message.content.length !== 1 || part?.type !== 'text' ||
        typeof part.text !== 'string' || !part.text || typeof options.system !== 'string' ||
        Buffer.byteLength(part.text) + Buffer.byteLength(options.system) > 256 * 1024 ||
        !Number.isSafeInteger(options.maxTokens) || options.maxTokens < 1 || options.maxTokens > 8192 ||
        !(options.signal instanceof AbortSignal) ||
        Object.keys(options).some(key => !['provider', 'model', 'messages', 'system', 'maxTokens', 'signal'].includes(key))) {
      yield error;
      return;
    }

    const signal = AbortSignal.any([owner.signal, options.signal]);
    const attempt = ++owner.attempt;
    let abort;
    try {
      const reply = await new Promise(resolve => {
        if (signal.aborted) return resolve();
        abort = () => resolve();
        signal.addEventListener('abort', abort, { once: true });
        pending.set(owner.id, { attempt, resolve });
        send({ id: owner.id, modelCall: { attempt, provider: options.provider, model: options.model,
          system: options.system, input: part.text, maxTokens: options.maxTokens } });
      });
      if (signal.aborted || !owner.allowed) {
        yield { type: 'finish', reason: { kind: 'aborted', failure: { code: 'aborted', message: 'Cancelled' } } };
      } else if (reply?.error || typeof reply?.text !== 'string' || !['stop', 'max-tokens'].includes(reply.reason)) {
        yield error;
      } else {
        // The provider's final value may revise earlier deltas. Emit it exactly once.
        yield { type: 'block-start', index: 0, blockType: 'text' };
        yield { type: 'text-delta', index: 0, text: reply.text };
        yield { type: 'block-end', index: 0, block: { type: 'text', text: reply.text } };
        yield { type: 'finish', reason: { kind: reply.reason } };
      }
    } finally {
      if (abort) signal.removeEventListener('abort', abort);
      pending.delete(owner.id);
    }
  }

  function prepareCall(config, signal) {
    const owner = active.getStore();
    signal.throwIfAborted();
    if (!owner?.allowed || owner.signal.aborted || config?.provider !== owner.model.provider ||
        config.model !== owner.model.id || Object.keys(config).some(key => !['provider', 'model', 'maxTokens'].includes(key))) {
      throw Error('Model unavailable');
    }
    return { config, stream({ sessionId, ...options }) {
      if (active.getStore() !== owner || (sessionId !== undefined && sessionId !== owner.session)) {
        throw Error('Session unavailable');
      }
      return stream(options);
    } };
  }

  return {
    service: Object.freeze({ ...catalog, ...(rewrite ? { prepareCall } : { stream }) }),
    reply(id, params) {
      const call = pending.get(id);
      if (call && call.attempt === params?.attempt) call.resolve(params);
    },
    async run({ id, op, params = {} }, signal, work) {
      const session = params.scope?.sessionId;
      const model = typeof session === 'string' && session.trim() && session === params.hostContext?.sessionId
        ? params.hostContext.model : undefined;
      const action = rewrite
        ? params.v === 1 && params.pkg === 'dsh-prompt-rewriter' && params.surface === 'composer.actions' &&
          params.id === 'rewrite-draft' && !('action' in params) && !('value' in params) && !('sessionId' in params) &&
          typeof params.context?.draft === 'string' && !!params.context.draft.trim()
        : params.surface === 'panel' && params.id === 'batch' && params.action === 'organize';
      const allowed = !!model && op === 'invoke' && action && params.userGesture === true &&
        params.modelText === true && !('promptId' in params);
      const owner = { id, session, model, allowed, signal, attempt: 0 };
      try { return await active.run(owner, work); }
      finally {
        owner.allowed = false;
        pending.get(id)?.resolve();
      }
    },
  };
}
