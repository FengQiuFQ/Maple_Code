import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { isPlainObject } from './native/util.js';
import { pinnedEntry } from './pinned-entry.mjs';

export const composerHistoryDigests = {
  'lib/index.js': '5a63677cc1161b5d7f2735b7e36ee0e704914d19a3d8e1768476adedd757e6c7',
  'lib/client.js': '450a8ce2f49e27cc5956431481568a37accc1b2fe9acdf3a17a431445cf44b12',
};
const configFields = ['includeKinds', 'maxHistory', 'maxPersisted', 'persistSensitive', 'searchCaseSensitive'];
const fields = ['action', 'nodes', 'query', 'limit'];

// The release's browser input controller has no native keyboard counterpart.
// Reuse its pure extraction, exact-text store, sensitive filter and search over
// explicit input only. No browser, draft reader or send observer is installed.
export async function composerHistoryLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-composer-history' || manifest.version !== '0.8.32'
      || manifest.type !== 'module' || manifest.main !== './lib/index.js'
      || manifest.exports?.['.']?.default !== './lib/index.js') return;
  const sources = {};
  for (const [file, digest] of Object.entries(composerHistoryDigests)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    sources[file] = bytes.toString('utf8');
  }
  const client = sources['lib/client.js'];
  const part = (begin, end) => {
    const start = client.indexOf(begin), stop = client.indexOf(end, start + begin.length);
    if (start < 0 || stop <= start || start !== client.lastIndexOf(begin)) {
      throw Error('Composer history section missing: ' + begin);
    }
    return client.slice(start, stop);
  };
  const pure = [
    part('const DEFAULT_EXTRACT =', '\t\tconst WORD_CHAR ='),
    part('\t\t//#region src/client/search.ts', '\t\t//#region src/client/search-overlay.ts'),
    part('\t\t//#region src/client/sensitive.ts', '\t\t//#region src/client/snippets.ts'),
  ].join('\n');
  return pinnedEntry(dir, composerHistoryDigests['lib/index.js'], [
    ['const Config = Schema.object(Object.fromEntries(Object.entries(FIELDS).map(([field, schema]) => [field, schema.volatile()])));',
      'const Config = Schema.object(Object.fromEntries(Object.entries(FIELDS).filter(([field]) => '
        + JSON.stringify(configFields) + '.includes(field)).map(([field, schema]) => [field, schema.volatile()])));'],
    [`function apply(ctx, _config) {
\tctx.inject(["settings"], (settingsCtx) => {
\t\tsettingsCtx.effect(() => settingsCtx.settings.configure({ auto: true }, ctx.fiber));
\t});
}`,
    `import { registerComposerHistory } from ${JSON.stringify(import.meta.url)};
${pure}
async function apply(ctx, config) {
  const options = () => resolveConfig(Object.fromEntries(Object.entries(config ?? {}).map(([key, value]) =>
    [key, value && typeof value.get === 'function' ? value.get() : value])));
  return registerComposerHistory(ctx, options, {
    key: STORE_KEY, loadEntries, saveEntries, appendEntries, scrubSensitiveHistory,
    extractHistory, filterSearchEntries,
  });
}`],
  ]);
}

function validateInput(input) {
  if (!isPlainObject(input) || Object.keys(input).some(key => !fields.includes(key))
      || !['append', 'list', 'search', 'clear'].includes(input.action)) {
    throw Error('Composer history action must be append, list, search or clear');
  }
  const accepted = input.action === 'append' ? ['action', 'nodes']
    : input.action === 'search' ? ['action', 'query', 'limit']
    : input.action === 'list' ? ['action', 'limit'] : ['action'];
  if (Object.keys(input).some(key => !accepted.includes(key))) throw Error('Unexpected composer history argument');
  if (input.action === 'append' && (!Array.isArray(input.nodes) || !input.nodes.length || input.nodes.length > 64
      || input.nodes.some(node => !isPlainObject(node)
        || Object.keys(node).some(key => !['kind', 'texts'].includes(key))
        || typeof node.kind !== 'string' || !/^[A-Za-z][A-Za-z0-9_-]{0,39}$/.test(node.kind)
        || !Array.isArray(node.texts) || node.texts.length > 32
        || node.texts.some(text => typeof text !== 'string'))
      || Buffer.byteLength(JSON.stringify(input.nodes)) > 48 * 1024)) {
    throw Error('Composer history append needs 1 to 64 supplied text nodes within 48 KiB');
  }
  if (input.action === 'search' && (typeof input.query !== 'string' || input.query.length > 1024)) {
    throw Error('Composer history search needs a query of at most 1024 characters');
  }
  if (input.limit !== undefined && (!Number.isInteger(input.limit) || input.limit < 1 || input.limit > 50)) {
    throw Error('Composer history limit must be an integer from 1 to 50');
  }
}

export async function registerComposerHistory(ctx, options, original) {
  const storage = ctx.dshGo.storage;
  const settings = () => typeof options === 'function' ? options() : options;
  let raw = await storage.get(original.key);
  const face = value => ({ getItem: () => value.raw ?? null, setItem: (_key, next) => { value.raw = next; } });
  const startup = { raw: typeof raw === 'string' ? raw : null };
  if (original.scrubSensitiveHistory(face(startup), original.key, settings().persistSensitive)) {
    await storage.set(original.key, startup.raw);
  }
  raw = startup.raw;
  let pending = Promise.resolve();
  const run = operation => {
    const task = pending.then(operation);
    pending = task.catch(() => {});
    return task;
  };
  return ctx.tools.register({
    name: 'composer_history',
    description: 'Append explicitly supplied text nodes to private input history; list, search or clear that stored history. Does not read drafts or capture sent messages. History is shared across this plugin’s sessions.',
    parameters: {
      type: 'object', additionalProperties: false, required: ['action'],
      properties: {
        action: { type: 'string', enum: ['append', 'list', 'search', 'clear'] },
        nodes: { type: 'array', minItems: 1, maxItems: 64, items: {
          type: 'object', additionalProperties: false, required: ['kind', 'texts'], properties: {
            kind: { type: 'string', pattern: '^[A-Za-z][A-Za-z0-9_-]{0,39}$' },
            texts: { type: 'array', maxItems: 32, items: { type: 'string' } },
          },
        } },
        query: { type: 'string', maxLength: 1024 },
        limit: { type: 'integer', minimum: 1, maximum: 50 },
      },
    },
    isConcurrencySafe: () => false,
    execute(input, exec = {}) {
      validateInput(input);
      return run(async () => {
        exec.signal?.throwIfAborted();
        const config = settings(), staged = { raw }, local = face(staged);
        if (input.action !== 'clear') original.scrubSensitiveHistory(local, original.key, config.persistSensitive);
        const commit = async () => {
          if (staged.raw !== raw) {
            await storage.set(original.key, staged.raw);
            raw = staged.raw;
          }
        };
        if (input.action === 'append') {
          const texts = original.extractHistory(input.nodes, { kinds: config.includeKinds, max: 0 });
          const added = original.appendEntries(local, original.key, texts, config.maxPersisted, config.persistSensitive);
          await commit();
          return JSON.stringify({ action: 'append', extracted: texts.length, added: added.length,
            skipped: texts.length - added.length, retained: original.loadEntries(local, original.key).length });
        }
        if (input.action === 'clear') {
          const removed = original.loadEntries(local, original.key).length;
          original.saveEntries(local, original.key, []);
          await commit();
          return JSON.stringify({ action: 'clear', removed, retained: 0 });
        }
        const stored = original.loadEntries(local, original.key);
        const history = config.maxHistory > 0 ? stored.slice(-config.maxHistory) : stored;
        const entries = original.filterSearchEntries(history.map(text => ({ text, source: 'history' })),
          input.action === 'search' ? input.query : '', config.searchCaseSensitive);
        const returned = entries.toReversed().slice(0, input.limit ?? 20).map(entry => entry.text);
        await commit();
        return JSON.stringify({ action: input.action, total: entries.length, retained: stored.length,
          returned: returned.length, order: 'newest-first', entries: returned });
      });
    },
  });
}
