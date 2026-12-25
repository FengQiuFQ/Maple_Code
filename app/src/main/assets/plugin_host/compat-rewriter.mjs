import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

// Only this release's native entry and rule set may receive the text bridge.
export async function rewriterLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-prompt-rewriter' || manifest.version !== '1.14.0' ||
      manifest.exports?.['.'] !== './index.js' || manifest.main != null) return;
  const digest = '80ec5697a70e04f784a2213083c775db673a110aefb919b8da67306a1fc5f6b4';
  const files = {
    'index.js': digest,
    'intent-first-rules.mjs': '8b9384c0988aa1bf15f93211673ea5e999fa4881b954cf244a2bb2f0c1de8710',
    'legacy-rules.mjs': 'a9594b70b4030d55ab108f0a19c0d6793c80a1d39e84f5771a8ede6780880297',
    'prediction-rules.mjs': 'aaf8e677a2823113fed0b6230091fb00e727a385dfa426ffccd02bd384ed299f',
    'workbuddy-rules.mjs': '0c097bf9b65045327066cda6cbfb14d1d3a2191384447ba56c0542d3ff0e8fd0',
  };
  let source;
  for (const [name, hash] of Object.entries(files)) {
    const bytes = await readFile(join(dir, name)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== hash) return;
    if (name === 'index.js') source = bytes.toString('utf8');
  }
  // Keep the original lifetime, both native handlers and settings. The web
  // routes and slash command are outside the native gesture's grant.
  const web = source.indexOf('\tctx.effect(\n', source.indexOf('export function apply('));
  const native = source.indexOf("\tctx.inject(['llm', 'dshGo']");
  const commands = source.indexOf("\tctx.inject(['llm', 'commands']");
  return pinnedModules(dir, {
    'index.js': { digest, replacements: [
      ["export const inject = ['connection'];", "export const inject = ['llm', 'dshGo'];"],
      [source.slice(web, native), ''],
      [source.slice(commands), '}\n'],
      ['const MAX_OUTPUT_CEILING = 16000;', 'const MAX_OUTPUT_CEILING = 8192;'],
      ['const MAX_BUDGET_ATTEMPTS = 3;', 'const MAX_BUDGET_ATTEMPTS = 2;'],
    ] },
  });
}
