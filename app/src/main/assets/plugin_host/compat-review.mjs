import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';
import { validateJsonSchemaValue } from './vendor/dsh-tools.mjs';

const science = {
  'lib/index.js': 'a867634722f4c392c09ab37a858629ef4774c1eb88d28c9ed3678d9c20b2cf9e',
  'lib/review.js': 'f05f2120cbcfd0ba4a8982251d20fd7831abcceb138cca3cf18bb2b2b0e67314',
  'lib/local-review.js': '388efd5b1ea63ef413da955b72b84d78974d8551ae6d809179b7ffb3dc3fc52e',
  'lib/evidence-index.js': '72269456e2eb35157a20fbd46a527624844f7c9c98362714c5ac783a937b098e',
  'lib/numeric-repair.js': 'd9087f107f39769042960e2afc43724481fbeaaacf10f8684d541ddc887e737b',
  'lib/settings.js': '0cb5e9ba86258574f19754408abb9b54aacc547cecfd3b082d0461c1e283e1e5',
  'lib/presets.js': 'ec688929ffdd1c0ddcab415bad799a59338ff2d43c90f7f9513b114e86208289',
};
const automatic = {
  'lib/index.js': 'f5390adc4702925a2b5b479adb0c07f3e42b987bc0efd5ca02a966148a42dbf9',
  'lib/events-e-KomxOI.js': '2244f6c1b7466ac485db9b819e9cbf5d4cda346b507fa7ba3b351d80c54c18d5',
};

// General plugin LLM access is a read-only model catalog. Keep the original
// deterministic review and evidence validation, and expose model-ready inputs.
// The original web mounts, approval answerer and model runners are not mounted.
export async function reviewLoadHook(dir, manifest) {
  const isScience = manifest.name === 'dsh-science-review' && manifest.version === '0.4.1'
    && manifest.exports?.['.'] === './lib/index.js';
  const isAuto = manifest.name === 'dsh-auto-review' && manifest.version === '0.16.4'
    && manifest.exports?.['.']?.default === './lib/index.js';
  if ((!isScience && !isAuto) || manifest.main !== './lib/index.js') return;
  const digests = isScience ? science : automatic;
  const files = {};
  for (const [file, digest] of Object.entries(digests)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    files[file] = bytes.toString('utf8');
  }
  const source = files['lib/index.js'];
  const common = [
    "export const inject = ['tools'];",
    'export const Config = z.object({ enabled: z.boolean().default(true) });',
  ];
  if (isScience) {
    const entry = [
      "import z from '@deepseek-ai/schemastery';",
      "import { listTurns, explainTrigger, promptData, parseResponse, SYSTEM } from './review.js';",
      "import { localFactReview, runtimeEvidence } from './local-review.js';",
      "import { configuration, checks } from './settings.js';",
      'import { registerScienceReview } from ' + JSON.stringify(import.meta.url) + ';',
      "export const name = 'dsh-review';", ...common,
      'export function apply(ctx, config = {}) {',
      '  if (config.enabled !== false) registerScienceReview(ctx, { listTurns, explainTrigger, promptData, parseResponse, SYSTEM, localFactReview, runtimeEvidence, configuration, checks });',
      '}',
    ].join('\n');
    return pinnedModules(dir, {
      'lib/index.js': { digest: science['lib/index.js'], replacements: [[source, entry]] },
      'lib/review.js': { digest: science['lib/review.js'], replacements: [
        ['export async function reviewTurn(options) {',
          'export { promptData, parseResponse, SYSTEM };\nexport async function reviewTurn(options) {'],
      ] },
    });
  }
  const section = (begin, end) => {
    const start = source.indexOf(begin), stop = source.indexOf(end, start + begin.length);
    if (start < 0 || stop <= start) throw Error('Original auto-review section is missing');
    return source.slice(start, stop);
  };
  const entry = [
    "import z from '@deepseek-ai/schemastery';",
    "import { assertObjectJsonSchema } from '@deepseek-ai/dsh-tools';",
    "import { N as resolvePresentedCall, R as sessionEvents, I as readToolResult, L as toolResultText } from './events-e-KomxOI.js';",
    'import { registerAutoReview } from ' + JSON.stringify(import.meta.url) + ';',
    section('function isVolatile(value) {', '//#region src/phocinae.ts')
      .replace('const Config = z.object({', 'const OriginalConfig = z.object({'),
    // The transcript repeats tool arguments. Apply the same key-aware redaction as
    // the pending call, and never fall back to raw text for malformed JSON.
    section('function isReviewFailure(resolution) {', 'function buildPhocinaeEvidence(')
      .replace('const args = redactReviewerText(event.data.arguments);',
        'const args = sanitizedCallArguments(event.data.arguments)?.replace(/\\n\\s*/g, "") ?? REDACTED;'),
    "export const name = 'auto-review';", ...common,
    'export function apply(ctx, config = {}) {',
    '  if (config.enabled !== false) registerAutoReview(ctx, { resolveConfig, buildReviewPrompt, parseVerdict, VERDICT_SCHEMA });',
    '}',
  ].join('\n');
  return pinnedModules(dir, { 'lib/index.js': { digest: automatic['lib/index.js'], replacements: [[source, entry]] } });
}

const text = maxLength => ({ type: 'string', maxLength });
const object = (properties, required = []) => ({ type: 'object', additionalProperties: false, properties, required });
const events = { type: 'array', maxItems: 256, items: object({
  type: { type: 'string', minLength: 1, maxLength: 96 },
  seq: { type: 'integer', minimum: 0, maximum: Number.MAX_SAFE_INTEGER },
  time: { type: 'integer', minimum: 0, maximum: 8640000000000000 },
  data: { type: 'object', additionalProperties: true },
  surfaceOp: { type: 'object', additionalProperties: true },
  sourceEventSeqs: { type: 'array', items: { type: 'integer', minimum: 0 }, maxItems: 256 },
  ignorable: { type: 'boolean' },
}, ['type', 'seq', 'data']) };
function checked(schema, args) {
  const issues = validateJsonSchemaValue(schema, args, '');
  if (issues.length) throw Error('Invalid review input: ' + issues.join('; '));
  if (Buffer.byteLength(JSON.stringify(args)) > 96 * 1024) throw Error('Review input exceeds size limit');
  const bounds = (schema, value) => {
    if (value === undefined) return;
    if (typeof value === 'string' && (value.length > (schema.maxLength ?? Infinity) || value.length < (schema.minLength ?? 0))
        || Array.isArray(value) && (value.length > (schema.maxItems ?? Infinity) || value.length < (schema.minItems ?? 0))
        || typeof value === 'number' && (value < (schema.minimum ?? -Infinity) || value > (schema.maximum ?? Infinity))) {
      throw Error('Review input is outside its declared bounds');
    }
    for (const [key, child] of Object.entries(schema.properties ?? {})) bounds(child, value[key]);
    if (Array.isArray(value) && schema.items) for (const item of value) bounds(schema.items, item);
  };
  bounds(schema, args);
  let previous = -1;
  for (const event of args.events) {
    if (event.seq <= previous) throw Error('Review event positions must increase');
    previous = event.seq;
  }
}

export function registerScienceReview(ctx, api) {
  const parameters = object({ events, turnId: text(64),
    checks: { type: 'array', minItems: 1, maxItems: 9, items: { type: 'string', enum: api.checks } },
    coverage: { type: 'string', enum: ['key', 'all'] }, instructions: text(2000), response: text(32768),
  }, ['events']);
  ctx.tools.register({
    name: 'science_review',
    description: 'Review explicitly supplied native session events with the original scientific-review rules. Performs eligible date/model comparisons locally; otherwise prepares original reviewer materials. An optional supplied response is checked against exact quoted evidence and paragraph coverage. Does not call a model, read host sessions, modify files or apply fixes.',
    parameters,
    isConcurrencySafe: () => true,
    execute(args, exec) {
      exec?.signal?.throwIfAborted();
      checked(parameters, args);
      const turns = api.listTurns(args.events);
      const turn = args.turnId === undefined ? turns.at(-1) : turns.find(turn => turn.id === args.turnId);
      if (!turn) throw Error('No completed answer exists in the supplied events');
      const settings = api.configuration({ checks: args.checks, coverage: args.coverage, instructions: args.instructions });
      const source = { source: 'supplied-events', turnId: turn.id, modelInvoked: false };
      if (args.response === undefined) {
        const report = api.localFactReview(turn, settings);
        if (report) return JSON.stringify({ ...source, kind: 'local-review', report });
      }
      const inputTurn = { ...turn, evidence: [...turn.evidence, ...api.runtimeEvidence(turn)],
        limitations: [...turn.limitations, ...(turn.presentedPaths?.length
          ? ['Only supplied event text is available; workspace file snapshots were not read.'] : [])] };
      const input = api.promptData(inputTurn, settings);
      if (args.response !== undefined) {
        const result = api.parseResponse(args.response, input);
        return JSON.stringify({ ...source, kind: 'supplied-response-validation', ...result });
      }
      return JSON.stringify({ ...source, kind: 'prepared', trigger: api.explainTrigger(turn), system: api.SYSTEM, input });
    },
  });
}

export function registerAutoReview(ctx, api) {
  const parameters = object({ events, toolName: { type: 'string', minLength: 1, maxLength: 128 },
    callId: { type: 'string', minLength: 1, maxLength: 256 }, reason: text(4000), cwd: text(2048),
    mode: { type: 'string', enum: ['approval', 'supervision'] },
    reasonMaxChars: { type: 'integer', minimum: 1, maximum: 4000 },
    contextBudget: object({ turns: { type: 'integer', minimum: 0, maximum: 16 },
      maxChars: { type: 'integer', minimum: 1, maximum: 16000 } }),
    reviewerGuidance: text(2000), reviewerPolicyText: text(4000),
    response: { type: 'object', additionalProperties: true },
  }, ['events', 'toolName', 'callId']);
  ctx.tools.register({
    name: 'auto_review',
    description: 'Prepare the original auto-review prompt from explicitly supplied session events, pending call id and tool name, preserving argument redaction and transcript bounds. Optionally validate a supplied reviewer verdict with the original parser. Does not run a reviewer, settle approval, grant access, run tools or change host policy.',
    parameters,
    isConcurrencySafe: () => true,
    execute(args, exec) {
      exec?.signal?.throwIfAborted();
      checked(parameters, args);
      const config = api.resolveConfig({ reasonMaxChars: args.reasonMaxChars, contextBudget: args.contextBudget,
        reviewerGuidance: args.reviewerGuidance, reviewerPolicyText: args.reviewerPolicyText });
      // A data-only request supplies the original pure formatter's input shape.
      // No session, subagent, model or approval service is constructed.
      const request = { toolName: args.toolName, callId: args.callId, reason: args.reason,
        agent: { session: { header: { cwd: args.cwd } } } };
      const prompt = api.buildReviewPrompt(request, config, undefined, 'json', args.mode ?? 'approval', args.events);
      const output = { source: 'supplied-events', modelInvoked: false, approvalChanged: false,
        kind: 'prepared', prompt, responseSchema: api.VERDICT_SCHEMA };
      if (args.response !== undefined) {
        const verdict = api.parseVerdict(args.response, config.reasonMaxChars);
        output.kind = 'supplied-response-validation';
        output.valid = verdict !== undefined;
        output.verdict = verdict ?? null;
      }
      return JSON.stringify(output);
    },
  });
}
