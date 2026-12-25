import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const tier = { type: 'string', enum: ['strong', 'cheap'] };
const effort = { type: 'string', enum: ['off', 'low', 'high', 'max'] };
const identity = { type: 'string', minLength: 1, maxLength: 256 };
const timestamp = { type: 'integer', minimum: 0, maximum: Number.MAX_SAFE_INTEGER };
const parameters = {
  type: 'object', additionalProperties: false, required: ['input'],
  properties: {
    input: {
      type: 'object', additionalProperties: false, required: ['text'],
      properties: {
        text: { type: 'string', maxLength: 60000 },
        toolNames: { type: 'array', maxItems: 200, items: identity },
        hasImage: { type: 'boolean' },
        messageCount: { type: 'integer', minimum: 0, maximum: 1000000 },
        cwd: { type: 'string', maxLength: 4000 },
      },
    },
    config: { type: 'object' },
    mode: { type: 'string', enum: ['auto', 'strong', 'cheap', 'delegated', 'off'] },
    state: {
      type: 'object', additionalProperties: false,
      properties: {
        planActive: { type: 'boolean' }, appliedTier: tier,
        appliedSource: { type: 'string', enum: ['manual', 'escalation', 'plan-mode', 'fallback', 'rule', 'posterior', 'judge', 'default'] },
      },
    },
    failures: {
      type: 'array', maxItems: 100,
      items: { type: 'object', additionalProperties: false, required: ['at', 'signature'],
        properties: { at: timestamp, signature: identity } },
    },
    now: timestamp,
    base: {
      type: 'object', additionalProperties: false, required: ['provider', 'model'],
      properties: {
        provider: identity, model: identity, reasoningEffort: effort,
        temperature: { type: 'number', minimum: 0, maximum: 2 },
        maxTokens: { type: 'integer', minimum: 1, maximum: Number.MAX_SAFE_INTEGER },
        stop: { type: 'array', maxItems: 16, items: { type: 'string', maxLength: 4000 } },
      },
    },
  },
};

// The pinned tool validator checks types, enums and property membership. Its
// schema subset treats length and numeric bounds as annotations.
function checkBounds(schema, value, path = 'arguments') {
  if (value === undefined) return;
  const size = typeof value === 'string' || Array.isArray(value) ? value.length : undefined;
  if (size !== undefined && (size < (schema.minLength ?? 0) || size > (schema.maxLength ?? schema.maxItems ?? Infinity))
      || typeof value === 'number' && (value < (schema.minimum ?? -Infinity) || value > (schema.maximum ?? Infinity))) {
    throw Error('Invalid autotier evaluation: ' + path + ' is outside its declared bounds');
  }
  if (schema.type === 'object') {
    for (const [key, child] of Object.entries(schema.properties ?? {})) checkBounds(child, value[key], path + '.' + key);
  } else if (schema.type === 'array') {
    for (let index = 0; index < value.length; index++) checkBounds(schema.items, value[index], path + '[' + index + ']');
  }
}

// This added tool evaluates caller-supplied facts with the original release's
// rules and route methods. Creating its router is deliberately avoided: that
// constructor mounts session listeners, model selection and asynchronous judges.
export function registerAutotierEvaluation(ctx, config, original) {
  const defaults = original.resolveConfig(config);
  ctx.tools.register({
    name: 'autotier_evaluate',
    description: 'Evaluate caller-supplied intent, rules and model routing with the original local autotier policy. Returns a proposal and shared model-catalog membership; does not apply model selection or call a model.',
    parameters,
    isConcurrencySafe: () => true,
    async execute(args, exec) {
      exec?.signal?.throwIfAborted();
      const { validateJsonSchemaValue } = await import('./vendor/dsh-tools.mjs');
      const violations = validateJsonSchemaValue(parameters, args, '');
      if (violations.length) throw Error('Invalid autotier evaluation: ' + violations.join('; '));
      checkBounds(parameters, args);
      const resolved = original.resolveConfig(args.config ?? defaults);
      const input = { toolNames: [], hasImage: false, messageCount: 0, cwd: '', ...args.input };
      const rules = original.compileRules(resolved.intent.rules);
      const intent = original.classifyIntent(input, { rules, scenarios: resolved.intent.scenarios });
      const rule = original.evaluateRules(rules, input);
      const state = Object.assign(original.createRouteState(), args.state, { input, decision: intent });
      const now = args.now ?? Date.now();
      let lastAt = 0;
      for (const failure of args.failures ?? []) {
        if (failure.at < lastAt || failure.at > now) throw Error('Failure timestamps must be ordered and no later than now');
        original.noteFailure(state, failure.signature, resolved, failure.at);
        lastAt = failure.at;
      }
      const mode = args.mode ?? resolved.routingMode;
      state.override = mode === 'auto' ? undefined : mode;
      // Only these synchronous original methods run. The facade has no context,
      // agent, session, model selector, request hook or remote service.
      const router = Object.create(original.AutotierRouter.prototype);
      router.service = { rules: () => rules };
      const active = mode !== 'off' && mode !== 'delegated';
      const decision = active ? router.decideFromInput(resolved, state, now) : null;
      const route = decision ? router.routeFor(decision.tier, resolved, intent, state, now, args.base) : null;
      const request = args.base ? route ? original.resolveRoute(args.base, route) : args.base : null;
      const catalog = ctx.get('llm');
      const modelInCatalog = route && typeof catalog?.isModelInCatalog === 'function'
        ? await catalog.isModelInCatalog(route.provider, route.model) : null;
      exec?.signal?.throwIfAborted();
      return {
        kind: 'autotier-evaluation', inputSource: 'caller-supplied', mode,
        intent, rule, decision, route, request, modelInCatalog,
        judge: { needed: active && mode === 'auto' && original.judgeNeeded(resolved, state, intent, rule, now), called: false },
        applied: false, automaticRouting: false,
      };
    },
  });
}

export async function autotierLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-autotier' || manifest.version !== '0.2.32'
      || manifest.main !== './lib/index.js' || manifest.exports?.['.']?.default !== './lib/index.js') return;
  const hashes = {
    'lib/index.js': 'd41daff3afc5ff2f4c1aa7fcc426e67ea02cb5d6982eb853507b9aa107d56e42',
    'lib/wire-BUAqiYaz.js': '49ab0a325eedddf9b35f2a35ae5d9807b9170001ab922c5b9b4950c1c2b95e9e',
  };
  let source;
  for (const [file, digest] of Object.entries(hashes)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    if (file === 'lib/index.js') source = bytes.toString('utf8');
  }
  const start = source.indexOf('async function apply(ctx, config = {}) {');
  const end = source.indexOf('\n//#endregion\nexport {', start);
  if (start < 0 || end < 0) return;
  const apply = `import { registerAutotierEvaluation } from ${JSON.stringify(import.meta.url)};
async function apply(ctx, config = {}) {
  registerAutotierEvaluation(ctx, config, { resolveConfig, compileRules, classifyIntent,
    evaluateRules, createRouteState, noteFailure, AutotierRouter, resolveRoute, judgeNeeded });
}`;
  return pinnedModules(dir, {
    'lib/index.js': { digest: hashes['lib/index.js'], replacements: [
      ['const inject = [\n\t"settings",\n\t"llm",\n\t"tools",\n\t"commands",\n\t"sessions"\n];', 'const inject = ["tools"];'],
      [source.slice(start, end), apply],
    ] },
    'lib/wire-BUAqiYaz.js': { digest: hashes['lib/wire-BUAqiYaz.js'], replacements: [] },
  });
}
