import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

// These two compatibility tools are new host entry points, not original
// translation tools. They run only the release's local preparation/validation
// functions. Neither activates Typert, reads a session, nor calls a model.
const localApply = `export function apply(ctx, config) {
  const defaults = resolveConfig(config)
  if (!defaults.enabled) return
  const parameters = {
    type: 'object',
    properties: {
      targetLang: { type: 'string', minLength: 2, maxLength: 35 },
      segments: { type: 'array', minItems: 1, maxItems: 200,
        items: { type: 'string', minLength: 1, maxLength: 4000 } },
      config: { type: 'object' },
      answer: { type: 'string' },
    },
    required: ['targetLang', 'segments'], additionalProperties: false,
  }
  for (const mode of ['prepare', 'validate']) {
    ctx.tools.register({
      name: 'translate_' + mode,
      description: mode === 'prepare'
        ? 'Prepare local translation batches and protected-term instructions. Does not translate or call a model.'
        : 'Validate a user-supplied translation answer and preserve source segments with damaged placeholders. Does not call a model.',
      parameters: { ...parameters, required: [...parameters.required, ...(mode === 'validate' ? ['answer'] : [])] },
      isConcurrencySafe: () => true,
      execute(args) {
        const resolved = resolveConfig({ ...defaults, ...args.config })
        const input = translateRequestSchema.parse({ targetLang: args.targetLang, segments: args.segments })
        let result
        if (mode === 'prepare') {
          result = { kind: 'translation-preparation', targetLang: input.targetLang,
            config: resolved, system: buildSystemPrompt(input.targetLang, resolved.glossary),
            batches: batchSegments(input.segments, resolved.maxSegments, resolved.maxChars) }
        } else {
          if (typeof args.answer !== 'string') throw new TypeError('answer must be a string')
          const parsed = parseArrayAnswer(args.answer)
          if (!Array.isArray(parsed) || parsed.length !== input.segments.length) {
            result = { translations: input.segments, failed: input.segments.map((_, index) => index),
              error: 'model answer is not a JSON array of the expected length' }
          } else {
            const failed = []
            const translations = input.segments.map((source, index) => {
              if (typeof parsed[index] === 'string' && placeholdersIntact(source, parsed[index])) return parsed[index]
              failed.push(index)
              return source
            })
            result = { translations, failed,
              error: failed.length ? 'segment ' + failed[0] + ' lost or changed a placeholder' : null }
          }
        }
        return result
      },
    })
  }
}`;

export async function translateLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-translate' || manifest.version !== '0.3.20'
      || manifest.main !== './index.mjs' || manifest.exports?.['.']?.default !== './index.mjs') return;
  const hashes = {
    'index.mjs': '2a254877b0fb149e7963da6198c3002112fdd5e222e6ad7057df9588dbb6f0d7',
    'lib/engine.mjs': '1d3ec8a297bc1a4e92b55a566a9eed65e229dd38ee588809fce5552dcefd337d',
    'lib/wire.mjs': '668501d64f1edf44d6965c558da1de2d37961df0cd0665ed7ee1417d75b0298e',
  };
  let source;
  for (const [file, digest] of Object.entries(hashes)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    if (file === 'index.mjs') source = bytes.toString('utf8');
  }
  const start = source.indexOf('export function apply(ctx, config) {');
  return pinnedModules(dir, {
    'index.mjs': { digest: hashes['index.mjs'], replacements: [
      ["import { TranslateService } from './lib/service.mjs'", "import { buildSystemPrompt, batchSegments, parseArrayAnswer, placeholdersIntact } from './lib/engine.mjs'\nimport { translateRequestSchema } from './lib/wire.mjs'"],
      ["export const inject = ['sessions']", "export const inject = ['tools']"],
      [source.slice(start), localApply + '\n'],
    ] },
    'lib/engine.mjs': { digest: hashes['lib/engine.mjs'], replacements: [] },
    'lib/wire.mjs': { digest: hashes['lib/wire.mjs'], replacements: [] },
  });
}
