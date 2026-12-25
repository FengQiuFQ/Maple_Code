import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

export const skymoniEntryDigest = '3f4254240d488009ddbf9b0735aa72ba16cce44f176c33facdc0647424c62e6b';
const digests = {
  'package.json': '8be18bed59893a1bc635de1c9882be985080cab0bd4da6f7c6a2e45725551566',
  'cordis.patch.yml': '5e0b1979482ee17cb2675c26361b50e4580efe0edf4b2c85ea7cdb267aec625a',
  'lib/index.js': skymoniEntryDigest,
  'lib/account.js': '78743c4303e102c5b9e224105c720c8e05b39289a89727c173959c8fa7cd998f',
  'lib/commands.js': 'e55d8e0fbb5cd1d6ce7832f07d5d04357e0b884efa2917c37f527fcc2cc5cfb6',
  'lib/panels.js': '41b3234cd90eafe764a41c16b26460b1495078ce5f00a13a70a9a07708d15581',
  'lib/protocol.js': 'af27bf1246edb840f3c1fed1fb3a3c9c6142a315ec8da0399d38d1d5c7090839',
  'lib/model-labels.js': 'a4e21c2be6c713685fc94b54441dbe49835db231975a0b76f4a1ba0df604ad0e',
  'lib/provider.js': 'c7a402e58ad972013169c1cc894c6d6a8c1e40f91327725e96d5dad999ea8818',
  'lib/usage.js': '24ed7e1040aff38570c96ba1a3968cdfe3625b65f8419acfce0418a17ea2abfa',
};

function section(source, start, end) {
  const a = source.indexOf(start), b = source.indexOf(end, a + start.length);
  if (a < 0 || b <= a) throw Error('Unexpected Skymoni module layout');
  return source.slice(a, b);
}

// Use this installation's private, atomically written native KV. The original
// account and usage services serialize updates for each of their own keys.
const localStore = `  const storage = ctx.dshGo.storage;
  const account = new Account({ store: {
    read: () => storage.get('skymoni/session'),
    write: record => storage.set('skymoni/session', record),
    clear: () => storage.delete('skymoni/session'),
  } });
  const history = createUsageHistory({
    read: key => storage.get(key),
    async update(key, build) {
      const value = build(await storage.get(key));
      // Respect the native per-value quota and expose retention to the original usage view.
      let bytes = 128;
      const end = value.rows.findIndex(row => (bytes += Buffer.byteLength(JSON.stringify(row)) + 1) > 65536);
      if (end >= 0) {
        value.evictedAt = Math.max(value.evictedAt, value.rows[end].time);
        value.rows.length = end;
      }
      await storage.set(key, value);
    },
  });
`;

export function skymoniLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-go-plugin-skymoni' || manifest.version !== '0.1.1'
      || manifest.main !== 'lib/index.js' || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') return;
  const sources = {};
  try {
    for (const [file, digest] of Object.entries(digests)) {
      const bytes = readFileSync(join(dir, file));
      if (createHash('sha256').update(bytes).digest('hex') !== digest) return;
      sources[file] = bytes.toString('utf8');
    }
  } catch { return; }
  const entry = sources['lib/index.js'], provider = sources['lib/provider.js'];
  const adapter = new URL('./skymoni-adapter.mjs', import.meta.url).href;
  return pinnedModules(dir, {
    'lib/index.js': { digest: skymoniEntryDigest, replacements: [
      ["import { credentialKey } from '@deepseek-ai/dsh-credentials';\n", ''],
      ["export const inject = ['credentials', 'llm'];", "export const inject = ['dshGo', 'commands'];"],
      [section(entry, '  const key = credentialKey(', '  const catalog ='), localStore],
      ['const provider = createProvider(ctx, account, config, history, catalog);',
        'const provider = ctx.llm?.registerAdapter && createProvider(ctx, account, config, history, catalog);'],
      ['provider.dispose();', 'provider?.dispose();'],
      // An expired session or slow restoration must not prevent panel registration.
      [entry.slice(entry.indexOf('  let windows;')), `  installPanels(ctx, account, actions);
  ctx.commands.register(skymoniCommand(account, actions));
  void account.start();
}
`],
    ] },
    'lib/provider.js': { digest: digests['lib/provider.js'], replacements: [
      [section(provider, 'import { LlmAdapter', 'import { ORIGIN'), `import { LlmAdapter, LlmError, resolveRetryPolicy } from '@deepseek-ai/dsh-llm';
import { streamSkymoni } from ${JSON.stringify(adapter)};
`],
      [section(provider, '// Exact Skymoni routes', '// Local planning budgets'), ''],
      [section(provider, '// pi-ai requires', 'export function createProvider'), ''],
      [section(provider, '  const customVisionModels', '  const metadata ='), `  let profiles = new Map(), registration, signature = '', disposed = false;
  const authorities = new WeakMap();
`],
      [section(provider, '    providerRetryPolicy(route)', '    async listModels(route)'), '    providerRetryPolicy(route) { return profiles.get(route)?.retryPolicy; }\n'],
      ['const models = await delegate.listModels(route);', `const profile = profiles.get(route);
      if (!profile) return [];
      const models = [...profile.models.values()];`],
      ['if (epoch !== account.authority().epoch) return [];', 'if (epoch !== account.authority().epoch || profiles.get(route) !== profile) return [];'],
      ['async resolveModel(...args) { return metadata(await delegate.resolveModel(...args)); }', `resolveModel(route, id, signal) {
      signal?.throwIfAborted();
      const model = profiles.get(route)?.models.get(id);
      if (!model) throw new LlmError('Skymoni model unavailable', 'MISSING_MODEL');
      return metadata(model);
    }`],
      ['const prepared = await delegate.prepareCall(route, model, signal);', `const selected = this.resolveModel(route, model, signal);
      const prepared = { model: selected, stream: options => {
        if (profiles.get(route) !== profile) throw new LlmError('Skymoni model unavailable', 'MISSING_MODEL');
        return streamSkymoni(ORIGIN, selected.protocol, account.peekKey(authority.epoch), options);
      } };`],
      ['model: metadata(prepared.model), stream:', 'stream:'],
      [section(provider, '      const chat = openAICompletionsApi()', '      authorities.set(profile,'), `      const profile = {
        models: new Map(state.models.map(({ id, protocol }) => [id, {
          id, protocol, name: id, provider: PROVIDER, inputModalities: ['text'],
          context: { contextWindow: contextBudget(id, config) }, defaultMaxTokens: config.maxTokens,
        }])),
        retryPolicy: resolveRetryPolicy({ mode: 'normal', maxRetries: 0 }, '小云账户'),
      };
`],
    ] },
  });
}
