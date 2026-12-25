import { createHash } from 'node:crypto';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

export const sourceDigest = '30ea67329dd1de9456dfc9f10f7d45f7222ac991fbba602ca69489a64d059674';

export function readonlyOllamaFetch(input, init = {}, transport = globalThis.fetch) {
  return ollamaFetch(input, init, transport, false);
}

// Only the adapter registered for explicit chat selection can call /api/chat.
export function ollamaModelFetch(input, init = {}) {
  return ollamaFetch(input, init, globalThis.fetch, true);
}

async function ollamaFetch(input, init, transport, chat) {
  init.signal?.throwIfAborted();
  const url = new URL(input);
  const method = String(init.method ?? 'GET').toUpperCase();
  const allowed = method === 'GET' && ['/api/tags', '/api/ps'].includes(url.pathname)
    || method === 'POST' && (url.pathname === '/api/show' || (chat && url.pathname === '/api/chat'));
  const headers = new Headers(init.headers);
  if (!['http:', 'https:'].includes(url.protocol) || !['127.0.0.1', '[::1]'].includes(url.hostname)
      || url.username || url.password || url.search || url.hash || !allowed
      || headers.has('authorization') || headers.has('cookie') || headers.has('proxy-authorization')) {
    throw Error('Local Ollama query unavailable for this endpoint');
  }
  return transport(url.href, { ...init, redirect: 'error', credentials: 'omit' });
}

const matchesRelease = manifest => manifest?.name === 'dsh-local-ai' && manifest.version === '0.2.44'
  && manifest.main === './lib/index.js';

// Keep the release's adapter and list/show tools. Do not launch desktop commands.
export function rewriteLocalAi(manifest, path, raw) {
  if (!matchesRelease(manifest) || path !== 'lib/index.js') return;
  const bytes = Buffer.from(raw);
  if (createHash('sha256').update(bytes).digest('hex') !== sourceDigest) return;
  const source = bytes.toString('utf8');
  const configStart = source.indexOf('const Config = z.object({');
  const configEnd = source.indexOf('\n/** Throw unless `value` is a positive safe integer. */', configStart);
  const start = source.indexOf('/**\n* Mount the plugin: resolve config (fail loud), register the Ollama adapter,');
  const end = source.indexOf('\n//#endregion\nexport {', start);
  const list = source.indexOf('\tctx.tools.register(defineTool({\n\t\tname: "ollama_list",', start);
  const pull = source.indexOf('\tctx.tools.register(defineTool({\n\t\tname: "ollama_pull",', list);
  const queries = source.slice(list, pull);
  const apply = `import { readonlyOllamaFetch, ollamaModelFetch } from ${JSON.stringify(import.meta.url)};\nfunction apply(ctx, config = {}) {\n`
    + '\tconst resolved = resolveConfig({ baseURL: config.baseURL, vision: false });\n'
    + '\tctx.llm.registerAdapter([OLLAMA_PROVIDER], new OllamaAdapter({ config: () => resolved, fetchImpl: ollamaModelFetch }));\n'
    + '\tconst fetchImpl = (input, init) => readonlyOllamaFetch(input, init);\n'
    + queries + '}\n';
  const schema = 'const Config = z.object({ baseURL: z.string().default("http://127.0.0.1:11434") });\n';
  return (source.slice(0, configStart) + schema + source.slice(configEnd, start) + apply + source.slice(end))
    .replace('const inject = [\n\t"llm",\n\t"tools",\n\t"subprocess",\n\t"commands"\n];', 'const inject = ["tools", "llm"];')
    .replace('const runningNames = new Set(running.map((model) => model.name));',
      'void ctx.emit("llm/models-updated"); const runningNames = new Set(running.map((model) => model.name));');
}

export function localAiLoadHook(dir, manifest) {
  if (!matchesRelease(manifest)) return;
  const entry = pathToFileURL(join(dir, 'lib/index.js')).href;
  return (url, context, next) => {
    const result = next(url, context);
    if (url !== entry || result.format !== 'module' || result.source == null) return result;
    const source = rewriteLocalAi(manifest, 'lib/index.js', result.source);
    return source === undefined ? result : { ...result, source };
  };
}
