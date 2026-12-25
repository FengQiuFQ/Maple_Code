import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import Schema from './vendor/schemastery.mjs';
import { pinnedModules } from './pinned-entry.mjs';

const healthDigests = {
  '0.1.8': '25149e97ed63869ecd00220718678eb4dd72e0401195c798d8d492d6c2eb4ad3',
  '0.1.10': '108fb3c43ec984dc7170343b136ea6fd4f170e1bb4694e6f8d7d1c7111a7d133',
};
const section = (source, begin, end) => {
  const start = source.indexOf(begin), stop = source.indexOf(end, start + begin.length);
  if (start < 0 || stop <= start) throw Error('Workflow release section missing: ' + begin);
  return source.slice(start, stop);
};
function replace(source, before, after) {
  if (source.indexOf(before) < 0 || source.indexOf(before) !== source.lastIndexOf(before)) {
    throw Error('Workflow release correction is not unique');
  }
  return source.replace(before, () => after);
}
export function workflowServices(ctx, names) {
  return names.every(name => {
    try { return Boolean(ctx[name]); } catch { return false; }
  });
}

// Only these exact releases are adapted, and only in memory. Full original
// activation remains available when its real host services are present.
export async function workflowsLoadHook(dir, manifest) {
  const modules = {};
  const module = async (file, digest, rewrite) => {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return false;
    const source = bytes.toString('utf8');
    modules[file] = { digest, replacements: [[source, rewrite(source)]] };
    return true;
  };
  const helper = JSON.stringify(import.meta.url);
  if (manifest.name === '@taxueseek/argo-dsh' && manifest.version === '2.29.0'
      && manifest.main === './dsh/index.js' && manifest.exports?.['.'] === './dsh/index.js') {
    if (!await module('dsh/index.js', '3fd2d870a2cf846f2ed9ecc4b54ba60cfd0a71162f0baae12f0200bbedd4a550', source => {
      source = `import { workflowServices, registerArgoIntel } from ${helper};\nimport { createIntelHub } from './intel-hub.js';\n` + source;
      source = replace(source, "export const inject = ['tools', 'subagents', 'systemPrompt', 'web']",
        "export const inject = { required: ['tools', 'systemPrompt'], optional: ['subagents', 'web', 'webServer'] }");
      source = replace(source, '  ctx.tools.register(createWideResearchTool(ctx, config, {',
        "  if (workflowServices(ctx, ['subagents'])) ctx.tools.register(createWideResearchTool(ctx, config, {");
      source = replace(source, "  const web = ctx.get?.('web') ?? ctx.web",
        "  const web = workflowServices(ctx, ['web']) ? ctx.web : undefined");
      source = replace(source, "  if (ctx.systemPrompt && typeof ctx.systemPrompt.section === 'function') {",
        "  if (workflowServices(ctx, ['subagents']) && ctx.systemPrompt && typeof ctx.systemPrompt.section === 'function') {");
      source = replace(source, 'settings.configure({ auto: false }, ctx.fiber)',
        "settings.configure({ auto: !workflowServices(ctx, ['webServer']) }, ctx.fiber)");
      source = replace(source, '  registerArgoWorkbench(ctx, config, () => readHostCredentials(ctx))',
        "  if (workflowServices(ctx, ['webServer'])) registerArgoWorkbench(ctx, config, () => readHostCredentials(ctx))\n" +
        '  registerArgoIntel(ctx, config, () => readHostCredentials(ctx), createIntelHub)');
      return source;
    })) return;
    if (!await module('dsh/runner.js', '59212221b9fa46af3c1a00a6545df0acb69ecce20de8a73a0c997e596a68805d', source =>
      replace(source, "reportDir: join(homedir(), '.dsh-research'),",
        'reportDir: ' + JSON.stringify(join(dir, '.maple-data', 'argo', 'research')) + ','))) return;
    if (!await module('dsh/intel-hub.js', '6e6046993c18cf5099b78007736e48a8ce4dd80f10dad324025c8dd5e4efcdc6', source =>
      replace(source, "  const base = process.env.ARGO_STATE_DIR || join(process.env.XDG_STATE_HOME || join(homedir(), '.local', 'state'), 'argo')",
        '  const base = process.env.ARGO_STATE_DIR || ' + JSON.stringify(join(dir, '.maple-data', 'argo'))))) return;
  } else if (manifest.name === 'dsh-craft-your-textbook' && manifest.version === '3.0.0'
      && manifest.main === './src/index.js' && manifest.exports?.['.'] === './src/index.js') {
    if (!await module('src/workflow.js', '3ddb044f971677e518c6b0422d6ae20a039c94f139279f5e9dcb4f0cb8913aa2', source => {
      const routes = section(source, '  const routes = [', '  for (const route of routes)');
      source = `import { workflowServices } from ${helper};\n` + source;
      source = replace(source, "export const inject = ['webServer', 'agents', 'subagents', 'sessions', 'sessionProjections', 'jobs']",
        "export const inject = { required: ['sessions'], optional: ['webServer', 'agents', 'subagents', 'sessionProjections', 'jobs'] }");
      source = replace(source, 'export function apply(ctx, config = {}) {', 'function originalApply(ctx, config = {}) {');
      return source + '\nexport function apply(ctx, config = {}) {\n' +
        "  if (workflowServices(ctx, ['webServer', 'agents', 'subagents', 'sessions', 'sessionProjections', 'jobs'])) return originalApply(ctx, config);\n" +
        routes + '\n  ctx.provide("textbookApi", { transport: createInProcessTransport(routes) });\n}\n';
    })) return;
    if (!await module('src/index.js', 'c75fc5cdd553f57ea15c676b21d3d4358029d3f376225665144e9fca28510a6b', source =>
      replace(source, 'export function apply(ctx) {\n  // node 半部无需业务逻辑：宿主能力在 ./workflow 与 ./mineru 两个子路径插件里。\n  void ctx\n}',
        `import { workflowServices } from ${helper};\n` +
        "export const inject = { required: [], optional: ['tools', 'skills', 'webServer', 'agents', 'subagents', 'sessions', 'sessionProjections', 'jobs'] };\nexport async function apply(ctx) {\n" +
        "  if (workflowServices(ctx, ['webServer', 'agents', 'subagents', 'sessions', 'sessionProjections', 'jobs'])) return;\n" +
        "  if (workflowServices(ctx, ['tools'])) await ctx.plugin(await import('./agent-tool.js'));\n" +
        "  if (workflowServices(ctx, ['skills'])) await ctx.plugin(await import('./skill-corpus.js'));\n}"))) return;
  } else if (manifest.name === '@yuhufe/dsh-health' && healthDigests[manifest.version]
      && manifest.exports?.['.'] === './index.js') {
    if (!await module('index.js', healthDigests[manifest.version], source => {
      const actions = section(source, '// src_host/routes/patients/add.ts', '// src_host/routes/patients/select.ts');
      const native = section(source, '// src_host/index.ts\nvar inject = [', 'function apply(ctx) {');
      source = `import { workflowServices, registerHealthPatients } from ${helper};\n` + source;
      source = replace(source, native, native.replace('var inject = [', 'var nativeInject = [') +
        'var inject = { required: [], optional: [...nativeInject, "tools", "settings"] };\n');
      source = replace(source, 'function apply(ctx) {\n\tctx.effect(() => initCtx(ctx), "health: Host context");',
        'function originalApply(ctx) {\n\tctx.effect(() => initCtx(ctx), "health: Host context");');
      return source + '\nfunction apply(ctx) {\n' +
        '  if (workflowServices(ctx, nativeInject)) return originalApply(ctx);\n' +
        '  if (!workflowServices(ctx, ["tools", "settings"])) return;\n' +
        '  return registerHealthPatients(ctx, { parsePatients, patientMutation,\n' +
        '    actions(writePatients, patientResult) {\n' + actions +
        '\nreturn { add: addPatient, rename: renamePatient, delete: deletePatient, list: listPatients, current: currentPatient }; }\n  });\n}\n';
    })) return;
  } else return;
  return pinnedModules(dir, modules);
}

export function registerArgoIntel(ctx, config, getCredentials, createIntelHub) {
  const hub = createIntelHub(ctx, config, getCredentials);
  ctx.tools.register({
    name: 'argo_intel_state',
    description: 'Manage Argo tracking topics and the digest template in plugin-owned local storage. Does not run a search, schedule a worker or generate a report.',
    parameters: { type: 'object', additionalProperties: false, required: ['action'], properties: {
      action: { type: 'string', enum: ['overview', 'add_topic', 'delete_topic', 'set_topic_enabled', 'save_digest_prompt'] },
      id: { type: 'string' }, enabled: { type: 'boolean' }, prompt: { type: 'string', maxLength: 16384 },
      topic: { type: 'object', additionalProperties: false, properties: {
        title: { type: 'string' }, query: { type: 'string' }, requirements: { type: 'string' },
        intervalMinutes: { type: 'integer' }, mode: { type: 'string' }, domain: { type: 'string' },
        template: { type: 'string' }, keywords: { type: 'array', items: { type: 'string' } },
        dimensions: { type: 'array', items: { type: 'string' } },
        enabled: { type: 'boolean' }, notifyOnChangeOnly: { type: 'boolean' },
      } },
    } },
    isConcurrencySafe: () => false,
    execute(args) {
      if (!args || Object.keys(args).some(k => !['action', 'id', 'enabled', 'prompt', 'topic'].includes(k))) throw Error('Invalid Argo state input');
      let result;
      switch (args.action) {
        case 'overview': {
          const { onboarding, ...state } = hub.getOverview();
          result = state;
          break;
        }
        case 'add_topic':
          if (!args.topic || typeof args.topic !== 'object' || Array.isArray(args.topic)) throw Error('Argo topic is required');
          result = hub.addTopic(args.topic); break;
        case 'delete_topic':
          if (typeof args.id !== 'string' || !args.id) throw Error('Argo topic ID is required');
          result = hub.deleteTopic(args.id); break;
        case 'set_topic_enabled':
          if (typeof args.id !== 'string' || !args.id || typeof args.enabled !== 'boolean') throw Error('Argo topic ID and enabled are required');
          result = hub.setTopicEnabled(args.id, args.enabled); break;
        case 'save_digest_prompt':
          if (typeof args.prompt !== 'string' || args.prompt.length > 16384) throw Error('Invalid Argo digest prompt');
          result = hub.saveDigestPrompt(args.prompt); break;
        default: throw Error('Unknown Argo state action');
      }
      return JSON.stringify({ ...result, scheduler: 'not-started-by-this-tool' });
    },
  });
}

export function registerHealthPatients(ctx, api) {
  // This namespace contains only records explicitly submitted to the local
  // tool. It does not inspect a checkout, authorization record or medical file.
  const settings = ctx.settings.register('health-local-patients', Schema.object({
    records: Schema.array(Schema.any()).default([]),
    current: Schema.string().default(''),
    receipts: Schema.dict(Schema.string()).default({}),
  }));
  let pending = Promise.resolve();
  const repository = { id: 'local' };
  const result = (_repository, patients) => ({ ok: true, source: 'local', githubSync: false,
    patients, current: patients.find(p => p.key === settings.get().current) ?? null });
  const actions = api.actions(async (state, operation, update) => {
    const mutation = api.patientMutation({ state: { receipts: state.receipts } }, operation);
    if (mutation.completed) return state.patients;
    const patients = update(state.patients, mutation.key, mutation.name);
    api.parsePatients(JSON.stringify(patients));
    await settings.update({ records: patients,
      current: patients.some(p => p.key === settings.get().current) ? settings.get().current : '',
      receipts: { ...state.receipts, [mutation.id]: mutation.fingerprint } });
    return patients;
  }, result);
  ctx.tools.register({
    name: 'health_local_patients',
    description: 'List, add, rename, select or delete explicitly supplied local patient labels. Uses the installed Health parser and mutation rules, with persistent plugin settings. Does not import reports, bind a repository, diagnose or synchronize with GitHub.',
    parameters: { type: 'object', additionalProperties: false, required: ['action'], properties: {
      action: { type: 'string', enum: ['list', 'current', 'add', 'rename', 'delete', 'select'] },
      key: { type: 'string', maxLength: 128 }, name: { type: 'string', maxLength: 256 },
      operationId: { type: 'string', maxLength: 128, description: 'Required stable operation identifier for add, rename and delete.' },
    } },
    isConcurrencySafe: () => false,
    execute(args) {
      const run = pending.then(async () => {
        if (!args || Object.keys(args).some(k => !['action', 'key', 'name', 'operationId'].includes(k))
            || (args.name !== undefined && (typeof args.name !== 'string' || args.name.length > 256))
            || (args.key !== undefined && (typeof args.key !== 'string' || args.key.length > 128))) throw Error('Invalid local Health input');
        const saved = settings.get();
        const patients = api.parsePatients(JSON.stringify(saved.records));
        const state = { repository, patients, receipts: saved.receipts };
        if (args.action === 'select') {
          if (!patients.some(p => p.key === args.key)) throw Error('patientMissing');
          await settings.update({ current: args.key });
          return JSON.stringify(result(repository, patients));
        }
        const action = Object.hasOwn(actions, args.action) && actions[args.action];
        if (typeof action !== 'function') throw Error('Unknown local Health action');
        return JSON.stringify(await action(state, args));
      });
      pending = run.catch(() => {});
      return run;
    },
  });
}
