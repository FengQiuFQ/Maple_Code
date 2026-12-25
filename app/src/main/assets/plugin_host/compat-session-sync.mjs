import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { isAbsolute, join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const digests = {
  'index.mjs': '378861539983e44973bbdb1765c420dc8860bb5520eb536e15474ad37a9b2109',
  'lib/merge.mjs': 'de86b065d274889357a9ee5c8798dd5d5ed9cc73268bda679525aab773a76b09',
  'lib/projection.mjs': '4b321a0ff36cb99ae3be0c02408b09c87b55bca81219526740cef28ae5accbca',
  'lib/cwdmap.mjs': 'ea3db27a38827e38534883e4788b2ebed90d342cf247efa381c9508ce9c46db7',
  'lib/sessionlog.mjs': 'f3ec82acbd103c905bed2bb1e3262e48796c1450317daa0ff9b909b891180419',
  'lib/constants.mjs': '765141edef3f4a80e97000a371e6d9f50ff3be0478bccc415f8061cba658365e',
  'lib/paths.mjs': '8737313b60b742a5afa9f95dfab0ab88ab62ff6b57fc728309d1b76753c6aa73',
  'lib/errors.mjs': '79d3dcec232e1f3c7eb28ec6860a507c30c017f37704094221659f5de858154c',
};

// This release has no native panel. Its original mount operates the user's
// session directory and a git remote. Load only its byte-based merge/recovery
// planners; none of the original git, transport or live-session mount executes.
export async function sessionSyncLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-session-sync' || manifest.version !== '0.3.21'
      || manifest.main !== './index.mjs' || manifest.exports?.['.']?.default !== './index.mjs') return;
  const files = await Promise.all(Object.entries(digests).map(async ([file, digest]) => {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    return bytes && createHash('sha256').update(bytes).digest('hex') === digest ? bytes : null;
  }));
  if (files.some(bytes => bytes === null)) return;
  const entry = [
    "import Schema from '@deepseek-ai/schemastery';",
    "import { planMerge } from './lib/merge.mjs';",
    "import { planRestoreFile, canonicalizeProjectedFile } from './lib/projection.mjs';",
    "import { normalizeCwdMap } from './lib/cwdmap.mjs';",
    'import { registerSessionSync } from ' + JSON.stringify(import.meta.url) + ';',
    "export const name = 'session-sync';",
    "export const inject = ['tools'];",
    'export const Config = Schema.object({ enabled: Schema.boolean().default(true) });',
    'export function apply(ctx, config = {}) {',
    '  if (config.enabled === false) return;',
    '  registerSessionSync(ctx, { planMerge, planRestoreFile, canonicalizeProjectedFile, normalizeCwdMap });',
    '}',
  ].join('\n');
  return pinnedModules(dir, { 'index.mjs': { digest: digests['index.mjs'], replacements: [[files[0].toString('utf8'), entry]] } });
}

const text = { type: 'string', maxLength: 32768 };
const encoding = { type: 'string', enum: ['utf8', 'base64'] };
const object = (properties, required) => ({ type: 'object', additionalProperties: false, properties, required });
const plain = value => value !== null && typeof value === 'object' && !Array.isArray(value);
function keys(value, allowed) {
  if (!plain(value) || Object.keys(value).some(key => !allowed.includes(key))) throw Error('Invalid sync preview input');
}
function relativePath(value) {
  if (typeof value !== 'string' || !value.length || value.length > 1024
      || value.includes('\\') || value.includes('\0') || value.includes(':')
      || value.split('/').some(part => !part.length || part === '.' || part === '..')) throw Error('Invalid sync preview path');
  return value;
}
function decode(value, encoding) {
  if (typeof value !== 'string' || value.length > 32768) throw Error('Invalid sync preview bytes');
  if (encoding === 'base64') {
    const bytes = Buffer.from(value, 'base64');
    if (bytes.toString('base64') !== value) throw Error('Invalid sync preview base64');
    return bytes;
  }
  if (encoding !== 'utf8') throw Error('Invalid sync preview encoding');
  return Buffer.from(value, 'utf8');
}

export function registerSessionSync(ctx, api) {
  ctx.tools.register({
    name: 'sync_conflict_plan',
    description: 'Preview the original session-sync keep-both three-way merge for explicitly supplied UTF-8 or base64 bytes. Missing sides represent deletion. Returns a plan; reads no sessions, writes no files and performs no synchronization.',
    parameters: object({ encoding, conflicts: { type: 'array', minItems: 1, maxItems: 32,
      items: object({ path: { type: 'string', minLength: 1, maxLength: 1024 }, base: text, ours: text, theirs: text }, ['path']) } }, ['conflicts']),
    isConcurrencySafe: () => true,
    execute(args) {
      keys(args, ['encoding', 'conflicts']);
      const mode = args.encoding ?? 'utf8';
      if (!['utf8', 'base64'].includes(mode) || !Array.isArray(args.conflicts)
          || !args.conflicts.length || args.conflicts.length > 32) throw Error('Invalid sync conflict preview');
      const paths = new Set();
      const conflicts = args.conflicts.map(item => {
        keys(item, ['path', 'base', 'ours', 'theirs']);
        const path = relativePath(item.path);
        if (paths.has(path)) throw Error('Duplicate sync preview path');
        paths.add(path);
        return { path, ...Object.fromEntries(['base', 'ours', 'theirs'].filter(key => Object.hasOwn(item, key))
          .map(key => [key, decode(item[key], mode)])) };
      });
      return JSON.stringify({ mode: 'preview', source: 'supplied-bytes', ...api.planMerge(conflicts) });
    },
  });
  ctx.tools.register({
    name: 'sync_restore_preview',
    description: 'Preview original session-sync recovery path/header projection for an explicitly supplied JSONL or zstd session file. Returns base64 bytes and optional reverse-projection bytes. No session is restored or synchronized and no path is read or written.',
    parameters: object({ path: { type: 'string', minLength: 1, maxLength: 1024 }, content: text,
      encoding, sessionRoot: { type: 'string', minLength: 1, maxLength: 1024 },
      cwdMap: { type: 'array', maxItems: 16, items: object({ from: { type: 'string', minLength: 1, maxLength: 1024 },
        to: { type: 'string', minLength: 1, maxLength: 1024 } }, ['from', 'to']) },
      localContent: text }, ['path', 'content', 'sessionRoot']),
    isConcurrencySafe: () => true,
    execute(args) {
      keys(args, ['path', 'content', 'encoding', 'sessionRoot', 'cwdMap', 'localContent']);
      const mirrorRel = relativePath(args.path), mode = args.encoding ?? 'utf8';
      const content = decode(args.content, mode);
      if (typeof args.sessionRoot !== 'string' || args.sessionRoot.length > 1024
          || args.sessionRoot.includes('\0') || !isAbsolute(args.sessionRoot)) throw Error('Invalid sync preview session root');
      if (args.cwdMap !== undefined && (!Array.isArray(args.cwdMap) || args.cwdMap.length > 16)) throw Error('Invalid sync preview cwd map');
      const cwdMap = api.normalizeCwdMap(args.cwdMap ?? []);
      const plan = api.planRestoreFile({ content, mirrorRel, sessionRoot: args.sessionRoot, cwdMap });
      const output = { mode: 'preview', source: 'supplied-bytes', kind: plan.kind,
        path: plan.rel, contentBase64: plan.content.toString('base64'), ...(plan.entry ? { projection: plan.entry } : {}) };
      if (Object.hasOwn(args, 'localContent')) {
        const localContent = decode(args.localContent, mode);
        const canonical = plan.entry && api.canonicalizeProjectedFile({ entry: plan.entry, localContent, mirrorContent: content });
        output.canonicalContentBase64 = canonical ? canonical.toString('base64') : null;
      }
      return JSON.stringify(output);
    },
  });
}
