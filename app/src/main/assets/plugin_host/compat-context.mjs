import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const contextDigest = '37e06ecf4488d7d7ce5e1971f3c17e213c5407baf6841b456bf9a22e801005ca';
const magicHashes = {
  'lib/index.js': 'c4f58363f63606a193690b1b74ea050d913181d2ff92b59cb156be5b02151cf1',
  'lib/dsh/seams.js': 'ee7221756c12492117402b012f3d3ed21c6cce14f9707e73d8e2ecca25cf9de4',
  'lib/core/compartments.js': 'cf3965277a260c295a703f9d2f117bacde6663ab42dcadd171c1909f18b9892a',
  'lib/core/types.js': '2ee3ec66ab5c2982b93bee99dca5709c909b51460ede06f1e9e4a17f9d60b6d2',
  'lib/core/policy.js': 'fb80626bc621410b112c09b331275f2b59d42a2c095d4a3efff2530936cf54f0',
};

// A compatibility entry over the original pure modules and actual host session.
// It does not mount the original disk corpus, historian, embedding, mutation or
// background LLM lanes. In particular, their absence never becomes an empty
// store or a successful compaction result. The two native panels still require
// their original mutable services; this entry does not claim to provide them.
const magicEntry = `import z from '@deepseek-ai/schemastery';
import { enumerateSurfaceNodes, readUsageFields, requestContextOf } from './dsh/seams.js';
import { estimateTokens, stripBaseline } from './core/compartments.js';
import { pressurePercent, totalInputTokens } from './core/policy.js';
export { parseHistorianOutput, renderBaseline, renderCompartment, renderMemoryUpdates,
  selectTier, findBaselineRange, stripBaseline } from './core/compartments.js';
export { DEFAULT_POLICY, decidePass, parseTagRanges } from './core/policy.js';
export const name = 'magic-context-dsh-poc';
export const inject = ['tools', 'systemPrompt'];
export const Config = z.object({ enabled: z.boolean().default(true) });
function inspectSession(session) {
  if (!session || typeof session.snapshotEvents !== 'function'
      || typeof session.requestContext !== 'function' || !Array.isArray(session.surface?.nodes)) {
    throw new Error('Host session context is unavailable');
  }
  const events = session.snapshotEvents();
  const nodes = enumerateSurfaceNodes(session);
  const route = requestContextOf(session);
  const latest = events.toReversed().map(readUsageFields).find(value => value !== undefined);
  // No transcript is copied into the prompt or tool output. These estimates
  // describe only the bounded event tail already delivered by the host.
  const estimatedSurfaceTokens = nodes.reduce((sum, node) => {
    const text = stripBaseline(node.text);
    return sum + (text.trim() ? estimateTokens(text) : 0);
  }, 0);
  const hasInputUsage = latest && ['inputTokens', 'cacheReadTokens', 'cacheWriteTokens']
    .some(key => typeof latest[key] === 'number');
  return {
    scope: 'host-delivered-session-tail', sessionId: session.id,
    route: Object.fromEntries(Object.entries(route).filter(([, value]) => value !== undefined)),
    events: events.length, surfaceNodes: nodes.length, estimatedSurfaceTokens,
    lastInputTokens: hasInputUsage ? totalInputTokens(latest) : null,
    pressurePercent: hasInputUsage ? pressurePercent(latest, route.contextWindow) ?? null : null,
  };
}
export function apply(ctx, config = {}) {
  if (config.enabled === false) return;
  // Compatibility-added tool; the original ctx_reduce/ctx_expand/ctx_memory
  // names are reserved for the original services that actually perform them.
  ctx.tools.register({
    name: 'magic_context_inspect',
    description: 'Inspect the initiating host session using the original Magic Context estimators. Returns only delivered-session metadata; no compaction or model call.',
    parameters: { type: 'object', properties: {}, additionalProperties: false },
    isConcurrencySafe: () => true,
    execute(_args, execution) { return inspectSession(execution.agent?.session); },
  });
  ctx.systemPrompt.context({
    name: 'magic-context:live-context', order: 300, interpolate: false,
    text: ({ session }) => session
      ? 'Host-delivered context measurements: ' + JSON.stringify(inspectSession(session)) : '',
  });
}
export default { name, inject, Config, apply };
`;

// Preserve the original timeline/header/activity folds and configured prompt
// prefix/suffix. The full original apply also starts disk history/cache scans,
// network price/version probes and workers; those facilities are not mounted.
const contextApply = `async function op(e,t){
  const projections=e.sessionProjections;
  await Promise.all([
    projections.register(Da(t,()=>false)),
    projections.register(ul()),
    projections.register(eo()),
  ]);
  ff(e,t);
  // Compatibility-added reader over the real registered projections. No
  // arbitrary session id or caller-supplied event log is accepted here.
  e.tools.register({
    name:'context_inspect',
    description:'Read the original context timeline, request headers and activity projections for the initiating host session.',
    parameters:{type:'object',properties:{},additionalProperties:false},
    isConcurrencySafe:()=>true,
    execute(_args,execution){
      const session=execution.agent?.session;
      if(!session)throw new Error('Host session context is unavailable');
      return projections.snapshot(session,['contextTimeline','contextHeaders','contextActivity']);
    },
  });
}`;

// Read only the installed original modules needed by this exact release.
// Source adapters never inspect the user's home, workspace or credentials.
async function verifiedSources(dir, hashes) {
  const result = {};
  for (const [file, digest] of Object.entries(hashes)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    result[file] = bytes.toString('utf8');
  }
  return result;
}

export async function contextLoadHook(dir, manifest) {
  if (manifest?.main !== 'lib/index.js' || manifest.exports?.['.']?.default !== './lib/index.js') return;
  if (manifest.name === '@elvisw/dsh-magic-context' && manifest.version === '0.18.15') {
    const sources = await verifiedSources(dir, magicHashes);
    if (!sources) return;
    return pinnedModules(dir, Object.fromEntries(Object.entries(magicHashes).map(([file, digest]) => [file, {
      digest, replacements: file === 'lib/index.js' ? [[sources[file], magicEntry]] : [],
    }])));
  }
  if (manifest.name !== 'dsh-context' || manifest.version !== '0.95.3') return;
  const sources = await verifiedSources(dir, { 'lib/index.js': contextDigest });
  if (!sources) return;
  const source = sources['lib/index.js'];
  const start = source.indexOf('function op(e,t){');
  const end = source.indexOf('export{Ut as Config,op as apply,ap as inject,ip as name,Es as startFoldWorkerChannel};', start);
  if (start < 0 || end < 0) return;
  return pinnedModules(dir, {
    'lib/index.js': { digest: contextDigest, replacements: [
      ['ap=[`sessionProjections`]', 'ap=[`sessionProjections`,`tools`]'],
      ['import{Worker as T,parentPort as E}from"node:worker_threads";', ''],
      [source.slice(start, end), contextApply],
      ['export{Ut as Config,op as apply,ap as inject,ip as name,Es as startFoldWorkerChannel};',
        'export{Ut as Config,op as apply,ap as inject,ip as name};'],
    ] },
  });
}
