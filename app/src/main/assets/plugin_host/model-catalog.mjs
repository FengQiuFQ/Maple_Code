const text = value => typeof value === 'string' && value.trim() && value.length <= 256 && !/[\u0000-\u001f\u007f]/u.test(value);

// Read only routes already shared through host context or request events. The
// 0.3.0-rc.2 LLM API keeps context capacity in resolveModelInfo, not listModels.
export class ModelCatalog {
  constructor({ models = () => [], events = () => [] } = {}) {
    const snapshot = () => {
      const providers = new Map();
      const add = (provider, id, contextWindow) => {
        if (!text(provider) || !text(id)) return;
        const entries = providers.get(provider) ?? new Map();
        providers.set(provider, entries);
        const info = entries.get(id) ?? { provider, id, name: id };
        if (Number.isSafeInteger(contextWindow) && contextWindow > 0) info.context = { contextWindow };
        entries.set(id, info);
      };
      for (const event of events()) add(event?.provider, event?.model);
      for (const model of models()) add(model?.provider, model?.id, model?.contextWindow);
      return providers;
    };
    this.service = Object.freeze({
      listProviders: () => [...snapshot().keys()].map(id => ({ id, name: id })),
      listModels: async provider => [...snapshot().get(provider)?.values() ?? []]
        .map(({ provider, id, name }) => ({ id, name, provider })),
      isModelInCatalog: async (provider, model) => snapshot().get(provider)?.has(model) ?? false,
      resolveModelInfo: async (provider, model, signal) => {
        signal?.throwIfAborted();
        const info = snapshot().get(provider)?.get(model);
        if (!info) throw Error('Model metadata is unavailable for the requested route');
        return info;
      },
    });
  }
}
