import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const digests = {
  'package.json': '44f02ac98a2e8e1393e05335ab7dc81cece4effbcebb76f2166e2aa3a3e6e297',
  'cordis.patch.yml': 'bd5574f2f46ad35d3f10576184858ca0a86389de018c7ea02163eca18bc267eb',
  'src/index.js': 'dc9536d39600a2538ba16c58353d6913af04d163d97931b534e245d25ec39802',
  'src/auth.js': '71123c4e33d4306924a6fd312268e7cee7432ee18048e1b702d97afe73a4b91d',
  'src/config.js': '2e6bdf7b6eecff88556f6a6a9b8ba376fdbeb050b213c94569996afb781d44b6',
  'src/errors.js': 'fb01ed6f8a562e8f8a5cc31959b8801b161626aca96a853fbbfe59c91b28fd90',
  'src/sse.js': '4554d228d91714d1ac8b14d374dd6c33d065e3f8a9050b332cc7dda3abb8240e',
  'src/stream-map.js': '5a16f262e18eb52632819b422c02574975ccedc829bfd83f01ec8a15c05c308b',
  'src/wire.js': 'cfc16b044a295a023ea62386e99f875f59c43508f8231b121e7bcf1592781c6a',
};

// Slash commands send only their argument. A separate, explicit picker selection
// is needed to use the adapter as the conversation's model.
export async function registerChatDemo(ctx, provider, apiKey, reasoningEffort) {
  for (const { id, description } of await ctx.llm.listModels(provider)) {
    ctx.commands.register({
      name: id, description,
      async handler({ rawInput, signal }) {
        if (!rawInput?.trim()) throw Error('ChatDemo: missing message');
        if (!apiKey) throw Error('ChatDemo: configure apiKey in plugin settings');
        signal.throwIfAborted();
        const call = await ctx.llm.prepareCall({ provider, model: id, reasoningEffort }, signal);
        const messages = [{ role: 'user', content: [{ type: 'text', text: rawInput }] }];
        const blocks = [];
        let finish;
        try {
          for await (const event of call.stream({ ...call.config, messages, signal })) {
            signal.throwIfAborted();
            if (event.type === 'block-end' && event.block?.type === 'text') blocks.push(event.block.text);
            if (event.type === 'finish') finish = event.reason;
          }
        } catch (error) {
          signal.throwIfAborted();
          throw Error(String(error.message ?? error).replaceAll(apiKey, '[REDACTED]'));
        }
        if (!['stop', 'max-tokens'].includes(finish?.kind) || !blocks.join('').trim()) {
          throw Error('ChatDemo: ' + (finish?.kind ?? 'incomplete response') + ' without a usable answer');
        }
        return { text: blocks.join('').replaceAll(apiKey, '[REDACTED]') };
      },
    });
  }
}

export async function chatdemoLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-chatdemo-preset' || manifest.version !== '0.1.1'
      || manifest.type !== 'module' || manifest.exports?.['.'] !== './src/index.js'
      || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') return;
  for (const [file, digest] of Object.entries(digests)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
  }
  // Use the release's API-key path with this plugin's own write-only field.
  // Keep the original HTTP transport, wire format, SSE decoder and model flags.
  const hook = pinnedModules(dir, {
    'src/auth.js': { digest: digests['src/auth.js'], replacements: [
      ['function apiKeyAuth(token) {', 'export function apiKeyAuth(token) {'],
    ] },
    'src/index.js': { digest: digests['src/index.js'], replacements: [
      ["export const inject = ['llm']", `import { registerChatDemo } from ${JSON.stringify(import.meta.url)}
export const inject = ['commands', 'llm']
export const Config = { type: 'object', properties: {
  apiKey: { type: 'string', writeOnly: true, format: 'password' },
  reasoningEffort: { type: 'string', enum: ['off', 'high'], default: 'high' },
  idleTimeoutMs: { type: 'integer', minimum: 1000, maximum: 3600000, default: 300000 },
} }`],
      ['import { resolveAuth, MESSAGES_URL,', 'import { apiKeyAuth, MESSAGES_URL,'],
      ['const config = resolveConfig(rawConfig)', `const { apiKey, reasoningEffort, ...options } = rawConfig
  const key = typeof apiKey === 'string' ? apiKey.trim() : ''
  const config = resolveConfig({ ...options, auth: 'api-key' })`],
      ['const auth = await resolveAuth(ctx, config)', `if (!key) throw Error('ChatDemo: configure apiKey in plugin settings')
    const auth = apiKeyAuth(key)`],
      ['fetch(url, { ...init, signal: controller.signal })', "fetch(url, { ...init, redirect: 'error', signal: controller.signal })"],
      ['ctx.llm.registerAdapter([PROVIDER], adapter)', 'ctx.llm.registerAdapter([PROVIDER], adapter)\n  return registerChatDemo(ctx, PROVIDER, key, reasoningEffort)'],
    ] },
  });
  manifest.dsh = { ...manifest.dsh, bundle: { ...manifest.dsh.bundle, patch: [] } };
  return hook;
}
