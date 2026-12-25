import { createHash } from 'node:crypto';
import { readFile, realpath } from 'node:fs/promises';
import { isAbsolute, join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const indexDigest = '15f2497b537f26935a622b7dd76dbe0f6dfe4f03f3e75b38ff4a9aea511c0c77';
const engineDigest = 'ee2c39f3ba3c9351cf8405f5272e9c126bdb2f693666146fe7b91d28587f9413';

// The original generation tools require credentials, approval and owned jobs.
// Keep their Config and pure request/reference validation, without registering
// a producer or reporting a prepared request as a generated media result.
export async function mediaLoadHook(dir, manifest) {
  if (manifest.name !== '@ccch1mneyyy/dsh-media' || manifest.version !== '0.4.0'
      || manifest.main !== 'src/index.js' || manifest.exports?.['.'] !== './src/index.js') return;
  const files = await Promise.all(['src/index.js', 'src/media-engine.js'].map(file =>
    readFile(join(dir, file)).catch(() => null)));
  if (files.some((bytes, i) => !bytes || createHash('sha256').update(bytes).digest('hex') !== [indexDigest, engineDigest][i])) return;
  const [index, engine] = files.map(bytes => bytes.toString('utf8'));
  const section = (source, start, end) => {
    const a = source.indexOf(start), b = source.indexOf(end, a + start.length);
    if (a < 0 || b <= a) throw Error('Media release section missing: ' + start);
    return source.slice(a, b);
  };
  const entry = [
    "import { isAbsolute } from 'node:path';",
    "import { Config, CATALOG, resolveServiceModel, runtimeSnapshot } from './config.js';",
    "import { parseGenerationMessage, formatGenerationMessage } from './header.js';",
    "import { readReferences, validateReferencePins } from './media-engine.js';",
    "import { inspectImage } from './core.js';",
    "import { MediaError } from './errors.js';",
    'import { registerLocalMedia } from ' + JSON.stringify(import.meta.url) + ';',
    'export { Config }; export const name = "dsh-media"; export const inject = ["tools", "workingDirectory"];',
    section(index, 'const ALLOWED_ARGS = ', '/**\n * The dependency argument'),
    'export function apply(ctx, config) { registerLocalMedia(ctx, config, { CATALOG, resolveServiceModel,',
    '  runtimeSnapshot, parseGenerationMessage, formatGenerationMessage, readReferences, validateReferencePins, inspectImage, selectedRequest }); }',
  ].join('\n');
  const reader = [
    section(engine, "import { constants } from 'node:fs';", "import { setTimeout as sleep }"),
    "import { inspectImage } from './core.js';",
    "import { checkAbort, fail } from './errors.js';",
    section(engine, 'const within = ', '\nfunction storageFailure'),
    section(engine, 'export async function readReferences(', '\nexport function mediaMeta('),
  ].join('\n');
  return pinnedModules(dir, {
    'src/index.js': { digest: indexDigest, replacements: [[index, entry]] },
    'src/media-engine.js': { digest: engineDigest, replacements: [[engine, reader]] },
  });
}

export function registerLocalMedia(ctx, config, api) {
  async function inspect(path, exec) {
    if (typeof path !== 'string' || !isAbsolute(path) || path.length > 2048) throw Error('Invalid media reference path');
    if (!exec.agent?.session) throw Error('Media reference requires a current chat');
    const authorizeWorkspace = async () => {
      exec.signal?.throwIfAborted();
      const cwd = await ctx.workingDirectory.ensure(exec.agent, exec.signal);
      if (!isAbsolute(cwd) || await realpath(cwd) !== cwd) throw Error('Invalid current media workspace');
      return { cwd, workspaceRoot: cwd, mode: 'workspace-write' };
    };
    const pins = [];
    const [source] = await api.readReferences([path], {
      signal: exec.signal, authorizeWorkspace, captureReference: pin => pins.push(pin),
    });
    await api.validateReferencePins(pins);
    const bytes = Buffer.from(source.slice(source.indexOf(',') + 1), 'base64');
    return { path, ...api.inspectImage(bytes), bytes: bytes.length };
  }
  ctx.tools.register({
    name: 'media_inspect_reference',
    description: 'Inspect a PNG, JPEG or WebP reference in the current chat workspace using the installed media plugin. Returns container dimensions and size; does not upload or decode pixels.',
    parameters: { type: 'object', additionalProperties: false, required: ['path'],
      properties: { path: { type: 'string', description: 'Absolute path in the current chat workspace.' } } },
    isConcurrencySafe: () => true,
    async execute(args, exec) {
      if (!args || Object.keys(args).some(key => key !== 'path')) throw Error('Invalid media inspection input');
      return JSON.stringify(await inspect(args.path, exec));
    },
  });
  ctx.tools.register({
    name: 'media_prepare_request',
    description: 'Validate a generation message against the installed media catalog and enabled service configuration. Checks any local references. Returns a local request preview; credentials are not checked and no provider request is submitted.',
    parameters: { type: 'object', additionalProperties: false, required: ['message'], properties: {
      message: { type: 'string', maxLength: 6144 },
      refs: { type: 'array', maxItems: 1, items: { type: 'string' } },
    } },
    isConcurrencySafe: () => true,
    async execute(args, exec) {
      if (!args || Object.keys(args).some(key => !['message', 'refs'].includes(key))
          || typeof args.message !== 'string' || args.message.length > 6144
          || (args.refs !== undefined && (!Array.isArray(args.refs) || args.refs.length > 1))) throw Error('Invalid media preparation input');
      const parsed = api.parseGenerationMessage(args.message);
      if (!parsed) throw Error('Generation header is required');
      const snapshot = api.runtimeSnapshot(config);
      const refs = args.refs ?? [];
      const tool = parsed.kind === 'video' ? 'generate_video' : refs.length ? 'edit_image' : 'generate_image';
      const selected = { prompt: parsed.prompt, refs };
      for (const key of ['aspect', 'n', 'seconds']) if (parsed[key] !== undefined) selected[key] = parsed[key];
      if (parsed.quality !== undefined) selected[parsed.kind === 'video' ? 'resolution' : 'quality'] = parsed.quality;
      if (parsed.model) {
        const choices = snapshot.services.flatMap(service => service.modelIds.map(id => ({ service, model: api.resolveServiceModel(service, id) })))
          .filter(({ service, model }) => model?.kind === parsed.kind && model.label === parsed.model.label
            && (parsed.model.id === undefined || model.id === parsed.model.id && service.id === parsed.model.serviceId));
        if (choices.length !== 1) throw Error('Media model selection must match one enabled service and model');
        selected.serviceId = choices[0].service.id;
        selected.modelId = choices[0].model.id;
      }
      const { request } = api.selectedRequest(selected, snapshot, snapshot.services, tool);
      const references = [];
      for (const path of refs) references.push(await inspect(path, exec));
      const { service, model, ...parameters } = request;
      return JSON.stringify({ status: 'prepared', submitted: false, credentials: 'not-checked', tool,
        message: api.formatGenerationMessage(parsed),
        request: { ...parameters, service: { id: service.id, provider: service.provider, profile: service.profile },
          model: { id: model.id, label: model.label, kind: model.kind } }, references,
        catalogRevision: api.CATALOG.revision });
    },
  });
}
