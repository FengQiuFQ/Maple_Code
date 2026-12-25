import { isAbsolute } from 'node:path';
import { isPlainObject } from './native/util.js';
import { pinnedModules } from './pinned-entry.mjs';

export const layoutGuardEntryDigest = 'f0b64f3e039dd243e0cd9ea554e2f5a594e98e576fbded8a0b5e5ed3c78556ca';
const ruleFields = ['rootWhitelist', 'rootWhitelistAdd', 'factPaths', 'dshGoDirExceptions', 'dshGoFileExts'];
const rulesSchema = {
  type: 'object', additionalProperties: false,
  description: 'Original layout rules; omitted fields retain the original defaults.',
  properties: Object.fromEntries(ruleFields.map(key => [key, { type: 'array', items: { type: 'string' } }])),
};
export const layoutGuardConfig = {
  type: 'object', additionalProperties: false, properties: { rules: rulesSchema },
};

function rulesInput(value) {
  if (!isPlainObject(value) || Object.keys(value).some(key => !ruleFields.includes(key))) {
    throw Error('Layout rules accept only rootWhitelist, rootWhitelistAdd, factPaths, dshGoDirExceptions and dshGoFileExts');
  }
  return value;
}

// dsh-go-layout-guard@0.1.7 (MIT). Use only its original pure functions.
// The upstream apply() is an after-turn nudge, never an admission denial.
// A plan check cannot prove that a write succeeded, its target still exists,
// or that a suggested directory exists. Do not register a tools.guard callback.
export function registerLayoutChecks(ctx, config, original) {
  const defaults = rulesInput(config.rules ?? {});
  return ctx.effect(() => ctx.tools.register({
    name: 'layout_guard_check',
    description: 'Check caller-supplied planned tool writes against the original layout rules. No tool execution, filesystem access or turn-end nudges.',
    parameters: {
      type: 'object', additionalProperties: false, required: ['cwd', 'calls'],
      properties: {
        cwd: { type: 'string', description: 'Absolute plan base, interpreted with host-platform path semantics; never opened.' },
        calls: {
          type: 'array', minItems: 1, maxItems: 64,
          items: {
            type: 'object', additionalProperties: false, required: ['name', 'arguments'],
            properties: {
              name: { type: 'string' },
              arguments: { oneOf: [{ type: 'object', additionalProperties: true }, { type: 'string' }] },
            },
          },
        },
        rules: { ...rulesSchema, description: 'Overrides the configured rules field by field for this plan only.' },
      },
    },
    execute(input, exec) {
      exec.signal?.throwIfAborted();
      if (!isPlainObject(input) || Object.keys(input).some(key => !['cwd', 'calls', 'rules'].includes(key))
          || typeof input.cwd !== 'string' || !input.cwd.trim() || !isAbsolute(input.cwd)
          || /[\u0000-\u001f\u007f]/u.test(input.cwd)
          || !Array.isArray(input.calls) || !input.calls.length || input.calls.length > 64
          || input.calls.some(call => !isPlainObject(call)
            || Object.keys(call).some(key => !['name', 'arguments'].includes(key))
            || typeof call.name !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/u.test(call.name)
            || (!isPlainObject(call.arguments) && typeof call.arguments !== 'string'))) {
        throw Error('Expected an absolute cwd and 1 to 64 planned calls containing only name and arguments');
      }
      const rules = original.normalizeRules({ ...defaults, ...rulesInput(input.rules ?? {}) });
      const calls = input.calls.map(call => {
        const targets = original.writeTargets(call.name, call.arguments).map(target => {
          const path = original.toRel(input.cwd, target);
          if (path === null) return { target, path: null };
          const verdict = original.checkPath(path, rules);
          return { target, path, matchesLayoutRule: verdict.ok,
            ...(verdict.where === undefined ? {} : { where: verdict.where }) };
        });
        return { name: call.name, recognizedTargets: targets.length > 0, targets };
      });
      return JSON.stringify({ mode: 'caller-supplied-plan-check', rules, calls,
        fileExistenceVerified: false, turnStoppingConnected: false, blocksTools: false,
        limitations: [
          'Only statically recognized targets are checked; an empty list does not prove that a call has no writes.',
          'Layout mismatches are plan candidates. The original nudge also requires the target to exist at turn end.',
          'No workspace rules file or directory list is read, and no directory-existence suggestions or nudge deduplication are performed.',
        ] });
    },
  }), 'layout-guard.plan-check');
}

// Exact original archive SRI:
// sha512-8uigHm2sNd9HZ1sXtpEVSxWw7hYFk1GsVZA+yQXfIubwpyWdwXwAcVgGtzu2yvsvP56PXn0BJB8WjXQD4iUZeA==
// The on-disk release is unchanged. Remove its filesystem import and replace
// only activation; its parser, normalization and verdict functions remain intact.
export function layoutGuardLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-go-layout-guard' || manifest.version !== '0.1.7'
      || manifest.type !== 'module' || manifest.main !== './lib/index.js'
      || manifest.exports?.['.'] !== './lib/index.js') return;
  return pinnedModules(dir, {
    'lib/index.js': {
      digest: layoutGuardEntryDigest,
      replacements: [
        ["import { appendFileSync, existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'\n", ''],
        ['export const inject = []', `import { layoutGuardConfig, registerLayoutChecks } from ${JSON.stringify(import.meta.url)};
export const Config = layoutGuardConfig;
export const inject = ['tools']`],
        ['export function apply(ctx) {', `export function apply(ctx, config = {}) {
  return registerLayoutChecks(ctx, config, { normalizeRules, writeTargets, toRel, checkPath });`],
      ],
    },
  });
}
