import { createHash } from 'node:crypto';
import { lstat, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const releases = {
  '@liustack/modsearch': {
    version: '5.10.17',
    hashes: {
      'package.json': 'd4f089bd8860c9369d72a159b3fd31473a8ce23a9f8e88a3ddbbda0280abde07',
      'dsh/index.js': '578c15ee27315df7da8b550686a33c1f09bbb80787614500e89202f2c15ab2fc',
      'dist/main.js': 'aecd5106116a1dbc3625ad2f182cdafaaede92d654778fedf46d1f772961d0d7',
      'dsh/search-schema.json': 'c4f36bd35d4b27d3b4c36748ff1d7bec06fbeeb347905abc7f315f46d7693709',
      'dsh/fetch-schema.json': '21d3a5242b6c8b84c00cccb584e85389a595a42039b23b8cec0aac44be9b0a4a',
    },
  },
  '@liustack/modlens': {
    version: '3.28.1',
    hashes: {
      'package.json': 'f410ea853955b11b4b7a0d79e12ac5704cf64f5d8fe80c1927bc3c5c2086a26b',
      'dsh/index.js': 'a069bd8f7f2b61f0690a9054c483299a9d0bebb4da9e85e38c96105797a17ea3',
      'dist/main.js': '17ab34bc7dcbec2a24dfbb7e9a075f0e1b72736a7694ec046d130dab7169d39b',
      'dsh/vision-schema.json': 'a285449e24f92ca734a45dbcefeb615681419c292d659945f7b2ec539768d47b',
    },
  },
};
const searchEngines = ['firecrawl', 'keenable', 'youcom', 'tavily', 'exa', 'local'];
const visionEngines = ['gemini-api', 'openai', 'anthropic'];

// The audited bundles contain the original callable engines before Commander.
// Keep those functions and schemas, omit CLI activation, and bridge the original
// DSH tools directly to them. No process permission or HTTP server is installed.
export async function modLoadHook(dir, manifest) {
  const release = releases[manifest.name];
  if (!release || manifest.version !== release.version || manifest.exports?.['.'] !== './dsh/index.js'
      || manifest.exports?.['./dsh'] !== './dsh/index.js') return;
  const source = {};
  for (const [file, digest] of Object.entries(release.hashes)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    source[file] = bytes.toString('utf8');
  }
  const lens = manifest.name === '@liustack/modlens';
  const home = JSON.stringify(join(dir, '.maple-data'));
  let entry = source['dsh/index.js'], engine = source['dist/main.js'];
  const replace = (text, before, after) => {
    if (text.indexOf(before) < 0 || text.indexOf(before) !== text.lastIndexOf(before))
      throw Error('Mod release anchor changed: ' + before.slice(0, 80));
    return text.replace(before, () => after);
  };
  const section = (text, start, end) => {
    const a = text.indexOf(start), b = text.indexOf(end, a + start.length);
    if (a < 0 || b <= a) throw Error('Mod release section missing: ' + start);
    return text.slice(a, b);
  };
  entry = entry.replaceAll('homedir()', home);
  engine = engine.replaceAll('os.homedir()', home);
  engine = replace(engine, 'import { Command } from "commander";\n', '');
  const importHelpers = `import { registerModSettings, runModSearch, modImageInput, runModVision } from ${JSON.stringify(import.meta.url)};\nimport * as mapleEngine from '../dist/main.js';\n`;
  entry = replace(entry, lens ? "import { spawnHidden } from './spawnHidden.js'\n" : "import { spawnHidden } from './spawnHidden.js';\n", importHelpers);
  // Leave no reachable process launcher, including debugging/config helpers.
  entry = `const spawnHidden = () => { throw Error('This Mod entry uses in-process HTTP engines'); };\n` + entry;
  if (lens) {
    const tail = engine.indexOf('const program = new Command();');
    if (tail < 0) throw Error('ModLens CLI boundary missing');
    engine = engine.slice(0, tail);
    engine = replace(engine, 'async function runProvider(provider, model, options, resolvedInput, timeoutMs, settings, warnings, apiKeySecrets = []) {',
      'async function runProvider(provider, model, options, resolvedInput, timeoutMs, settings, warnings, apiKeySecrets = []) {\n  if (!provider.execute) throw Error("This ModLens entry uses configured HTTP vision providers");');
    engine += '\nexport { analyzeImage, loadConfigFile, resolveProvider, buildCooldownController };\n';
    entry = replace(entry, "export const inject = ['tools', 'agents', 'attachments', 'llm']", "export const inject = ['tools', 'commands', 'fs', 'workingDirectory']");
    const prefix = section(entry, 'export function apply(ctx, config = {}) {', '  const readImageTool = (toolName) => ({');
    entry = replace(entry, prefix, `export function apply(ctx, config = {}) {\n  if (config.enabled === false) return;\n  const toolReadCache = new Map();\n  const attachmentRefs = new Map();\n  registerModSettings(ctx, 'modlens', __config);\n`);
    entry = replace(entry, '      const sourceKey = toolReadSourceKey(args.path)',
      '      const input = await modImageInput(ctx, args.path, exec)\n      const sourceKey = input.key');
    entry = replace(entry, '        return parseCliResult(await run(process.execPath, cliArgs, undefined))',
      `        return (await runModVision(mapleEngine, input, focus, exec.signal, ${JSON.stringify(dir)})).result`);
  } else {
    const tail = engine.indexOf('if (process.env.MODSEARCH_NESTED) {');
    if (tail < 0) throw Error('ModSearch CLI boundary missing');
    engine = engine.slice(0, tail);
    engine = replace(engine, 'async function callEngine(engine, request, killAfterMs) {',
      'async function callEngine(engine, request, killAfterMs) {\n  if (!engine.execute) throw Error("This ModSearch entry uses HTTP engines");');
    engine = replace(engine, 'const usable = (engine) => engine.isAvailable(settingsFor(engine.name), env, role);',
      'const usable = (engine) => typeof engine.execute === "function" && engine.isAvailable(settingsFor(engine.name), env, role);');
    engine += '\nexport { runSearch, loadConfigFile, buildCooldownController };\n';
    entry = replace(entry, "export const inject = ['tools', 'web'];", "export const inject = ['tools', 'commands', 'web'];");
    const apply = section(entry, 'export function apply(ctx, config = {}) {', '/**\n * The web seam\'s search capability');
    entry = replace(entry, apply, `export function apply(ctx, config = {}) {\n  if (config.enabled === false) return;\n  if (config.searchProvider !== false) registerSearchProvider(ctx, config);\n  if (config.fetchProvider !== false) registerFetchProvider(ctx, config);\n  if (config.xSearch !== false) registerXSearchTool(ctx);\n  if (config.readPage !== false) registerReadPageTool(ctx);\n  registerModSettings(ctx, 'modsearch', __config);\n}\n\n`);
    const launch = section(entry, '  const cli = cliPath();\n  const { stdout, stderr, code } = await run(', '  const entry = Array.isArray(parsed.results)');
    entry = replace(entry, launch, '  const parsed = await runModSearch(mapleEngine, args, signal);\n');
  }
  return pinnedModules(dir, {
    'dsh/index.js': { digest: release.hashes['dsh/index.js'], replacements: [[source['dsh/index.js'], entry]] },
    'dist/main.js': { digest: release.hashes['dist/main.js'], replacements: [[source['dist/main.js'], engine]] },
  });
}

export function registerModSettings(ctx, name, original) {
  const allowedEngines = name === 'modsearch' ? searchEngines : visionEngines;
  const keys = name === 'modsearch' ? ['engine', 'fetchEngine', 'target', 'apiKey', 'baseURL', 'model', 'enabled']
    : ['provider', 'engine', 'apiKey', 'baseUrl', 'model', 'proxyMode', 'proxy'];
  ctx.commands.register({
    name: name + '-settings',
    description: 'Show private engine settings, or save one JSON settings patch using the installed plugin configuration handler',
    handler({ rawInput, signal }) {
      signal?.throwIfAborted();
      if (rawInput.trim()) {
        if (Buffer.byteLength(rawInput) > 32 * 1024) throw Error('Mod settings patch exceeds limit');
        const patch = JSON.parse(rawInput);
        if (!patch || Array.isArray(patch) || typeof patch !== 'object' || Object.keys(patch).some(key => !keys.includes(key)))
          throw Error('Unexpected Mod settings field');
        for (const key of name === 'modsearch' ? ['engine', 'fetchEngine', 'target'] : ['provider', 'engine'])
          if (patch[key] !== undefined && patch[key] !== '' && !allowedEngines.includes(patch[key]))
            throw Error('Select a supported HTTP engine: ' + allowedEngines.join(', '));
        if (name === 'modsearch' && patch.enabled !== undefined
            && (!patch.enabled || Array.isArray(patch.enabled) || typeof patch.enabled !== 'object'
              || Object.keys(patch.enabled).some(key => !allowedEngines.includes(key)))) throw Error('Unexpected Mod engine');
        (original.applyCardSettings ?? original.applyEngineSettings)(patch);
      }
      const summary = original.engineSummary();
      summary.engines = Object.fromEntries(Object.entries(summary.engines ?? {}).filter(([key]) => allowedEngines.includes(key)));
      for (const key of ['keyed', 'models', 'fetchable', 'keyless']) if (Array.isArray(summary[key]))
        summary[key] = summary[key].filter(engine => allowedEngines.includes(engine));
      if (name === 'modlens') delete summary.reuse;
      return { kind: 'success', text: JSON.stringify(summary) };
    },
  });
}

export async function runModSearch(api, args, signal) {
  signal?.throwIfAborted();
  const flags = new Map();
  for (let i = 0; i < args.length; i += 2) {
    if (!['-q', '-u', '--source', '--timeout', '--deadline', '--max-results', '--start', '--max-length'].includes(args[i])
        || typeof args[i + 1] !== 'string') throw Error('Unexpected ModSearch engine argument');
    flags.set(args[i], args[i + 1]);
  }
  const numeric = (key, minimum = 1) => {
    if (!flags.has(key)) return undefined;
    const number = /^\d+$/.test(flags.get(key)) ? Number(flags.get(key)) : NaN;
    if (!Number.isSafeInteger(number) || number < minimum) throw Error('Invalid ModSearch ' + key);
    return number;
  };
  const config = api.loadConfigFile();
  config.engines = { ...config.engines, ...Object.fromEntries(
    ['antigravity-cli', 'antigravity', 'agy', 'grok-cli', 'grok'].map(name => [name, { enabled: false }])) };
  for (const field of ['engine', 'fetchEngine']) if (config[field] && !searchEngines.includes(config[field]))
    throw Error('Select a supported HTTP engine in modsearch-settings');
  const result = await api.runSearch({ query: flags.get('-q'), url: flags.get('-u'), sources: flags.get('--source'),
    timeoutMs: numeric('--timeout'), deadlineMs: numeric('--deadline'), maxResults: numeric('--max-results'),
    startIndex: numeric('--start', 0), maxLength: numeric('--max-length'), config,
    cooldown: api.buildCooldownController(config), env: {} });
  signal?.throwIfAborted();
  return result;
}

export async function modImageInput(ctx, source, exec) {
  exec.signal?.throwIfAborted();
  source = source.trim();
  if (/^https?:\/\//i.test(source)) return { source, key: 'remote:' + source };
  if (!exec.agent?.session) throw Error('ModLens local image requires a current chat');
  const cwd = await ctx.workingDirectory.ensure(exec.agent, exec.signal);
  const target = await ctx.fs.resolve(source, { cwd, signal: exec.signal });
  const bytes = await ctx.fs.readBytes(target, exec.signal, 5 * 1024 * 1024);
  return { bytes, key: 'local:' + createHash('sha256').update(bytes).digest('hex') };
}

export async function runModVision(api, input, prompt, signal, directory) {
  signal?.throwIfAborted();
  const config = api.loadConfigFile();
  const provider = config.provider || visionEngines.find(name => {
    const entry = config.providers?.[name];
    return typeof entry?.apiKey === 'string' && entry.apiKey.trim();
  });
  if (!provider || !visionEngines.includes(provider) || !api.resolveProvider(provider).execute)
    throw Error('Configure an HTTP vision engine with modlens-settings');
  let snapshot;
  try {
    let source = input.source;
    if (input.bytes) {
      const root = join(directory, '.maple-data');
      await mkdir(root, { recursive: true, mode: 0o700 });
      if (!(await lstat(root)).isDirectory() || (await lstat(root)).isSymbolicLink()) throw Error('Invalid ModLens private directory');
      snapshot = await mkdtemp(join(root, 'modlens-image-'));
      source = join(snapshot, 'image');
      await writeFile(source, input.bytes, { flag: 'wx', mode: 0o600 });
    }
    const result = await api.analyzeImage({ input: source, prompt, provider, timeoutMs: 120_000, config,
      cooldown: api.buildCooldownController(config) });
    signal?.throwIfAborted();
    return result;
  } finally {
    if (snapshot) await rm(snapshot, { recursive: true, force: true });
  }
}
