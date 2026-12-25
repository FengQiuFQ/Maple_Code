import { pinnedModules } from './pinned-entry.mjs';

const APPLY = 'export function apply(ctx, /** @type {PluginConfig} */ config = {}) {';

// dsh-memento@0.5.35. Keep the original tool, protocol and SQLite provider.
// Query-owned recall counters and audit rows retain the upstream behavior.
// No approval service, mutation tool, adapter, panel or capture hook is mounted.
export function mementoLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-memento' || manifest.version !== '0.5.35'
      || manifest.main !== './index.mjs' || manifest.exports?.['.']?.default !== './index.mjs') return;
  return pinnedModules(dir, {
    'index.mjs': {
      digest: '8001097b7f6bdb7180654758f8ee391b78e68b2765a8951f45be991c8c51ba10',
      replacements: [
        ["export const inject = ['tools', 'systemPrompt', 'approval']", "export const inject = ['tools']"],
        [`export const Config = Schema.object({
  enabled: Schema.boolean().default(true),
  ...SHARED_CONFIG_FIELDS,
  panel: liveField(panelField()),
})`, `export const Config = Schema.object({
  enabled: Schema.boolean().default(true),
  language: SHARED_CONFIG_FIELDS.language,
  maxEntriesPerQuery: SHARED_CONFIG_FIELDS.maxEntriesPerQuery,
})`],
        [APPLY, `${APPLY}
  {
    const settings = plainLiveConfig(config);
    if (settings.enabled === false) return;
    if (settings.dbPath) throw new Error('Memory queries use the private plugin store');
    const store = openMemoryStore(resolveDbPath());
    ctx.effect(() => () => store.close(), 'dsh-memento.store.close');
    const service = new MemoryService({
      store, budgets: DEFAULT_BUDGETS, writePolicy: 'off',
      maxEntriesPerQuery: settings.maxEntriesPerQuery ?? 20, commandListLimit: 50, commandAuditLimit: 10,
      language: settings.language === 'zh' ? 'zh' : 'en', sourceLabel: DEFAULT_SOURCE,
    });
    const original = makeMemoryTool(service, service.language);
    const fields = ['action', 'track', 'scope', 'text', 'limit'];
    const properties = Object.fromEntries(fields.map(key => [key, original.parameters.properties[key]]));
    properties.action = { ...properties.action, enum: ['query'], description: 'Query existing private memory entries.' };
    ctx.effect(() => ctx.tools.register({
      ...original,
      description: 'Query existing entries in the private bounded memory store.',
      parameters: { ...original.parameters, properties, additionalProperties: false },
      execute(args, exec) {
        if (args === null || typeof args !== 'object' || Array.isArray(args)
            || args.action !== 'query' || Object.keys(args).some(key => !fields.includes(key))) {
          throw new Error('Memory queries accept only query, track, scope, text and limit');
        }
        return original.execute(args, exec);
      },
    }), 'dsh-memento.query');
    return;
  }`],
      ],
    },
  });
}
