import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const digests = {
  'lib/index.js': '4a99324335044ab207e23692449e37663da5782dea50210ed1c9ca5624f491dd',
  'lib/tools.js': '533fa45f2debf4aa421826b987bcb984beacb1d9deb525401ed0b0587742796a',
  'lib/find.js': '550a38702088904e603f5bb397bfed02be4dca571b24a5b3e740b5c07fb404b3',
  'lib/symbols.js': '8503184f89b614f76ac8089f2a1785e5462b8fe621dc3b191b7fe6c6c71a22f0',
  'lib/scope.js': '23d0d12ddcfc008fbaa5cdadf550b85bd901c16bfdf1e90ce38b2936d32fda44',
  'lib/reveal.js': 'ca3bf574a90486469610f9d9466aeb3879cec66f92e048a581f02495030ece47',
};

// dsh-locator@0.24.8: retain its dependency-free extractor and original outline
// tool. The Go name index, content DB, workers, HTTP and process hooks stay out
// of this entry. Every source byte is checked before granting the reader.
export async function locatorLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-locator' || manifest.version !== '0.24.8'
      || manifest.main !== './lib/index.js' || manifest.exports?.['.']?.default !== './lib/index.js') return;
  const files = Object.keys(digests);
  const bytes = await Promise.all(files.map(file => readFile(join(dir, file)).catch(() => null)));
  if (bytes.some((data, index) => !data || createHash('sha256').update(data).digest('hex') !== digests[files[index]])) return;
  const source = Object.fromEntries(files.map((file, index) => [file, bytes[index].toString('utf8')]));
  const section = (file, start, end) => {
    const text = source[file], a = text.indexOf(start), b = text.indexOf(end, a + start.length);
    if (a < 0 || b <= a) throw Error('Locator release section missing: ' + start);
    return text.slice(a, b);
  };
  const entry = [
    "import Schema from '@deepseek-ai/schemastery';",
    "import { makeOutlineTool } from './tools.js';",
    "import { extractSymbolsForPath } from './symbols.js';",
    'import { registerLocatorOutline } from ' + JSON.stringify(import.meta.url) + ';',
    'export const name = "dsh-locator"; export const inject = ["tools", "fs", "workingDirectory"];',
    'export const Config = Schema.object({ enabled: Schema.boolean().default(true) });',
    'export function apply(ctx, config) { if (config.enabled !== false) registerLocatorOutline(ctx, { makeOutlineTool, extractSymbolsForPath }); }',
  ].join('\n');
  const tools = [
    "import { defineTool } from '@deepseek-ai/dsh-tools';",
    "import { resolveWithinRoots } from './reveal.js';",
    "import { applyOutputBudget, DEFAULT_OUTPUT_BUDGET_CHARS, ERROR_INFO_SCHEMA, errorInfoOf } from './scope.js';",
    section('lib/find.js', 'export const BUDGET_SCHEMA = ', 'const CONTEXT_MAX_FILE_BYTES = '),
    section('lib/tools.js', 'const SYMBOL_SCHEMA = ', 'const SYMBOL_HIT_SCHEMA = '),
    section('lib/tools.js', 'const OUTLINE_OUTPUT = ', 'const SYMBOL_OUTPUT = '),
    section('lib/tools.js', 'function contentStateOf(', '/** A file-level evidence ref'),
    section('lib/tools.js', 'export function makeOutlineTool(', '/** Build locator_symbol:'),
  ].join('\n');
  return pinnedModules(dir, {
    'lib/index.js': { digest: digests['lib/index.js'], replacements: [[source['lib/index.js'], entry]] },
    'lib/tools.js': { digest: digests['lib/tools.js'], replacements: [[source['lib/tools.js'], tools]] },
  });
}

export function registerLocatorOutline(ctx, api) {
  const describe = api.makeOutlineTool({ outline: () => [], formatsFor: () => new Map() });
  ctx.tools.register({
    ...describe,
    description: 'Locate code declarations and their line numbers in one named file in the current chat private workspace, using the installed locator symbol extractor.',
    async execute(args, exec) {
      if (!args || typeof args.path !== 'string' || !args.path.trim()
          || Object.keys(args).some(key => !['path', 'maxSymbols'].includes(key))
          || args.maxSymbols !== undefined && (!Number.isInteger(args.maxSymbols) || args.maxSymbols < 1 || args.maxSymbols > 200)) {
        throw Error('Expected path and optional maxSymbols (1-200)');
      }
      if (!exec?.agent?.session) throw Error('Locator outline requires a current chat');
      const cwd = await ctx.workingDirectory.ensure(exec.agent, exec.signal);
      const target = await ctx.fs.resolve(args.path.trim(), { cwd, signal: exec.signal });
      const text = await ctx.fs.readText(target, exec.signal);
      exec.signal?.throwIfAborted();
      const symbols = api.extractSymbolsForPath(target.targetKey, text);
      const tool = api.makeOutlineTool({ outline: () => symbols, formatsFor: () => new Map() }, undefined, [cwd]);
      return tool.execute({ ...args, path: target.targetKey }, exec);
    },
  });
}
