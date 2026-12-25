import { Console } from 'node:console';
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import { readFile, realpath } from 'node:fs/promises';
import { registerHooks, syncBuiltinESMExports } from 'node:module';
import { basename, dirname, join, resolve } from 'node:path';
import { StringDecoder } from 'node:string_decoder';
import { pathToFileURL } from 'node:url';
import { NativeCore } from './native/core.js';
import { effectiveLimits, LIFECYCLE_EVENTS, PKG } from './native/limits.js';
import { isPlainObject, normalizeScope } from './native/util.js';
import { NativeAdapter, bounded, checkedJson } from './native-adapter.mjs';
import { PluginLoader, jsonSchema, publicConfig } from './loader.mjs';
import { PluginSettings } from './plugin-settings.mjs';
import { createAttachments } from './attachments.mjs';
import { queryMentions } from './mentions.mjs';
import { renderFence } from './fences.mjs';
import { createPicker } from './picker.mjs';
import { createMicro } from './micro.mjs';
import { SessionContext } from './session-context.mjs';
import { UsageEvents } from './usage-events.mjs';
import { registerSessionViews } from './session-views.mjs';
import { PromptServices } from './prompt-services.mjs';
import { PluginSkillServices, parseSkill } from './skill-services.mjs';
import { mountResearchEvidence } from './research-evidence.mjs';
import { createLaunchEnvironmentSnapshot } from './compat-launch-environment.mjs';
import { balanceLoadHook } from './compat-balance.mjs';
import { printableLoadHook } from './compat-printable.mjs';
import { skillsManagerLoadHook, withSkillWorkspace } from './compat-skills-manager.mjs';
import { managerLoadHook } from './compat-mcp-manager.mjs';
import { notesLoadHook } from './compat-notes.mjs';
import { panelLoadHook } from './compat-panels.mjs';
import { calendarLoadHook } from './compat-calendar.mjs';
import { batchLoadHook } from './compat-batch.mjs';
import { rewriterLoadHook } from './compat-rewriter.mjs';
import { historyLoadHook, readHistoryImport } from './compat-history.mjs';
import { prepareTranscriptTools, transcriptLoadHook } from './compat-transcript.mjs';
import { sessionListLoadHook } from './compat-session-list.mjs';
import { reportsLoadHook } from './compat-reports.mjs';
import { aliasLoadHook, withAliasCatalog } from './compat-alias.mjs';
import { riceMeterLoadHook } from './compat-rice-meter.mjs';
import { localAiLoadHook } from './compat-local-ai.mjs';
import { routerSettingsLoadHook } from './compat-router-settings.mjs';
import { translateLoadHook } from './compat-translate.mjs';
import { usageOrbLoadHook } from './compat-usageorb.mjs';
import { codeartsLoadHook } from './compat-codearts.mjs';
import { lspLoadHook } from './compat-lsp.mjs';
import { mementoLoadHook } from './compat-memento.mjs';
import { purgeLoadHook } from './compat-purge.mjs';
import { anysearchLoadHook } from './compat-anysearch.mjs';
import { skymoniLoadHook } from './compat-skymoni.mjs';
import { xiaoyuLoadHook } from './compat-xiaoyu.mjs';
import { autotierLoadHook } from './compat-autotier.mjs';
import { layoutGuardLoadHook } from './compat-layout-guard.mjs';
import { opencodeLoadHook } from './compat-opencode.mjs';
import { composerHistoryLoadHook } from './compat-composer-history.mjs';
import { compactManagerLoadHook } from './compat-compact-manager.mjs';
import { sessionSyncLoadHook } from './compat-session-sync.mjs';
import { mediaLoadHook } from './compat-media.mjs';
import { locatorLoadHook } from './compat-locator.mjs';
import { modLoadHook } from './compat-mod.mjs';
import { shenceLoadHook, shenceContributions } from './compat-shence.mjs';
import { communityLoadHook, communityContributions } from './compat-community.mjs';
import { assistLoadHook } from './compat-assist.mjs';
import { contextLoadHook } from './compat-context.mjs';
import { observersLoadHook } from './compat-observers.mjs';
import { chatdemoLoadHook } from './compat-chatdemo.mjs';
import { modelPoolsLoadHook } from './compat-model-pools.mjs';
import { buddyLoadHook } from './compat-workbuddy.mjs';
import { live2dLoadHook } from './compat-live2d.mjs';
import { remoteServicesLoadHook } from './compat-remote-services.mjs';
import { screenConfirmLoadHook, screenConfirmDecision, screenConfirmResult } from './compat-screen-confirm.mjs';
import { developerLoadHook } from './compat-developer.mjs';
import { suitesLoadHook } from './compat-suites.mjs';
import { bridgePanelsLoadHook } from './compat-bridge-panels.mjs';
import { communicationsLoadHook } from './compat-communications.mjs';
import { messagingLoadHook } from './compat-messaging.mjs';
import { createPluginText } from './plugin-text.mjs';
import { completePluginModel, pluginModels } from './plugin-model-runtime.mjs';

// stdout belongs exclusively to the protocol, including during plugin imports.
const protocolWrite = process.stdout.write.bind(process.stdout);
globalThis.console = new Console({ stdout: process.stderr, stderr: process.stderr });
process.stdout.write = process.stderr.write.bind(process.stderr);
const send = value => {
  const text = JSON.stringify(value);
  if (Buffer.byteLength(text) > 2 * 1024 * 1024) throw Error('Plugin response exceeds limit');
  protocolWrite(text + '\n');
};
const errors = new Set();
const report = message => { if (!errors.has(message)) { errors.add(message); console.error(message); } };

// Market plugins probe optional parent directories with existsSync. Keep
// inaccessible paths indistinguishable from absent files in this process.
const existsSync = fs.existsSync;
fs.existsSync = path => {
  try { return existsSync(path); }
  catch (error) {
    if (error.code === 'ERR_ACCESS_DENIED' && error.permission === 'FileSystemRead') return false;
    throw error;
  }
};
syncBuiltinESMExports();

// Prefer package-local dependencies. The host also supplies the peers pinned by the DSH lock.
const compatPeers = new Set(['dsh-tools', 'dsh-settings', 'dsh-session-title', 'dsh-credentials', 'dsh-launch-environment', 'dsh-web', 'dsh-subprocess', 'dsh-agent']);
const peers = new Set([
  'schemastery', 'cosmokit', 'cordis', 'dsh-brand', 'dsh-error', 'dsh-timeout',
  'dsh-scope', 'dsh-session', 'dsh-skill', 'dsh-llm', 'dsh-typert-protocol', 'dsh-util-crypto', 'dsh-util-values',
  'dsh-storage', 'dsh-storage-domain', 'dsh-storage-json',
  'dsh-session-data', 'dsh-session-projection', 'dsh-session-store', 'dsh-compaction', 'dsh-commands', 'dsh-attachment',
  'dsh-llm/message', 'dsh-tools/pipeline', 'dsh-home-paths', 'dsh-fs', 'dsh-atomic-write', 'dsh-skill-filesystem', ...compatPeers,
]);
const homePathsPeer = new URL('./compat-home-paths.mjs', import.meta.url);
const skillFilesystemPeer = new URL('./compat-skill-filesystem.mjs', import.meta.url);
const mcpToolPeer = new URL('./compat-mcp-client.mjs', import.meta.url).href;
const httpFetchPeer = new URL('./vendor/dsh-web-fetch-http.mjs', import.meta.url).href;
let atomicStore, vendorStore, packageLoad, pluginText, managerRuntime, transcript, prepareImport, sessionList;
let alias, aliasQueue = Promise.resolve();
registerHooks({ load(url, context, next) {
  return packageLoad ? packageLoad(url, context, next) : next(url, context);
}, resolve(specifier, context, next) {
  if (specifier === 'undici' && context.parentURL === httpFetchPeer) {
    return { url: new URL('./web-tools.mjs', import.meta.url).href, shortCircuit: true };
  }
  if (specifier === 'node:fs/promises' && vendorStore && context.parentURL === vendorStore) {
    return { url: new URL('./vendor-store-fs.mjs', import.meta.url).href, shortCircuit: true };
  }
  if (specifier === 'node:fs' && atomicStore && context.parentURL === atomicStore) {
    return { url: new URL('./atomic-store-fs.mjs', import.meta.url).href, shortCircuit: true };
  }
  // The tool adapter must validate results with the manager's own SDK.
  if (managerRuntime && context.parentURL === mcpToolPeer && specifier === '@modelcontextprotocol/client') {
    return next(specifier, { ...context, parentURL: managerRuntime });
  }
  const name = specifier.startsWith('@deepseek-ai/') && specifier.slice('@deepseek-ai/'.length);
  const mcpTool = managerRuntime && context.parentURL === managerRuntime && name === 'dsh-mcp-client';
  if (!mcpTool && !peers.has(name)) return next(specifier, context);
  try { return next(specifier, context); } catch (error) {
    if (!['ERR_MODULE_NOT_FOUND', 'MODULE_NOT_FOUND'].includes(error.code)) throw error;
  }
  if (mcpTool) return { url: mcpToolPeer, shortCircuit: true };
  if (name === 'dsh-web' && webProvider) return { url: new URL('./vendor/dsh-web.mjs', import.meta.url).href, shortCircuit: true };
  if (compatPeers.has(name)) {
    return { url: new URL('./compat-' + name.slice(4) + '.mjs', import.meta.url).href, shortCircuit: true };
  }
  if (name === 'dsh-llm/message') return { url: new URL('./vendor/dsh-llm/message.js', import.meta.url).href, shortCircuit: true };
  if (name === 'dsh-tools/pipeline') return { url: new URL('./vendor/dsh-tools-pipeline.mjs', import.meta.url).href, shortCircuit: true };
  if (name === 'dsh-home-paths') return { url: homePathsPeer.href, shortCircuit: true };
  if (name === 'dsh-skill-filesystem') return { url: skillFilesystemPeer.href, shortCircuit: true };
  const extension = name === 'schemastery' && context.conditions.includes('require') ? '.cjs' : '.mjs';
  return { url: new URL('./vendor/' + name + extension, import.meta.url).href, shortCircuit: true };
} });

let loader, core, adapter, picker, micro, attachments, manifest, initialization, sessionContext, usageEvents, prompts, skills;
let closed = false, projectRevision;
let webProvider = false;
const requests = new Map();
const modelAcks = new Map();
let modelRuntime;

function listModels(signal) {
  return bounded(s => pluginModels(modelRuntime, s), signal, 4000);
}

async function runPluginModel(id, params, signal) {
  if (!modelRuntime || !adapter || closed) throw Error('Plugin model service unavailable');
  let seq = 0;
  return completePluginModel(modelRuntime, params, signal, async ({ kind, index, delta }) => {
    signal.throwIfAborted();
    // Keep at most one unconsumed delta per request, even for concurrent sessions.
    const { promise, resolve, reject } = Promise.withResolvers();
    const abort = () => reject(signal.reason);
    signal.addEventListener('abort', abort, { once: true });
    modelAcks.set(id, { seq: ++seq, resolve });
    try {
      send({ id, modelDelta: { seq, kind, index, delta } });
      await promise;
    } finally {
      signal.removeEventListener('abort', abort);
      modelAcks.delete(id);
    }
  });
}

async function mountStorage(loader, root) {
  // The pinned modules import their peers through the resolver installed above.
  const { BackendRegistry } = await import('./vendor/dsh-storage.mjs');
  const { DomainFacility } = await import('./vendor/dsh-storage-domain.mjs');
  const { JsonStorageBackend } = await import('./vendor/dsh-storage-json.mjs');
  const backend = new BackendRegistry();
  const json = new JsonStorageBackend(root);
  backend.register('json', json);
  const domain = new DomainFacility({
    storage: { backend }, logger: loader.logger('storage'), emit: loader.emit.bind(loader),
  }, { backend: 'json' });
  loader.services.set('storageDomain', domain);
  loader.own(() => json.close());
  loader.own(() => domain.closeAll());
}

function registeredHooks(native) {
  const regs = core.regs.get(manifest.name);
  const active = native.state === 'ok';
  return {
    registeredHooks: active && native.capabilities?.includes('hooks') ? [...new Set([...(regs?.events.values() ?? [])].map(reg => reg.def.event))] : [],
    registeredBeforeSend: Boolean(active && native.capabilities?.includes('before-send') && regs?.beforeSend.size),
    registeredSessionEvents: Boolean(loader.events.get('session/event')?.size || loader.hasSessionProjections?.()),
    registeredLlmStream: Boolean(loader.events.get('llm/stream')?.size),
    registeredPreStep: Boolean(loader.events.get('agent/pre-step')?.size),
    registeredToolGuards: loader.toolGuards.size,
    registeredPrompts: prompts.count,
    registeredSkills: skills.count,
  };
}

async function initialize(params, signal) {
  if (initialization) throw Error('Plugin process is already initialized');
  initialization = true;
  try {
    if (typeof process.permission?.has !== 'function') throw Error('Node permission support is required');
    console.error(`Plugin host Node ${process.version}`);
    if (!process.argv[2]) throw Error('Plugin directory argument is required');
    const dir = await realpath(resolve(process.argv[2]));
    const raw = await readFile(join(dir, 'package.json'), 'utf8');
    if (Buffer.byteLength(raw) > 128 * 1024) throw Error('Package manifest exceeds limit');
    manifest = JSON.parse(raw);
    if (!isPlainObject(manifest) || typeof manifest.name !== 'string' || !PKG.test(manifest.name)) throw Error('Invalid package name');
    const batch = await batchLoadHook(dir, manifest);
    const rewriter = await rewriterLoadHook(dir, manifest);
    transcript = transcriptLoadHook(dir, manifest);
    sessionList = sessionListLoadHook(dir, manifest);
    alias = aliasLoadHook(dir, manifest);
    const printable = printableLoadHook(dir, manifest);
    const locator = await locatorLoadHook(dir, manifest);
    const mod = await modLoadHook(dir, manifest);
    const shence = await shenceLoadHook(dir, manifest);
    const community = await communityLoadHook(dir, manifest);
    const purge = purgeLoadHook(dir, manifest);
    // These two adapters import locked peers that require the resolver above.
    const review = ['dsh-auto-review', 'dsh-science-review'].includes(manifest.name)
      ? await (await import('./compat-review.mjs')).reviewLoadHook(dir, manifest) : undefined;
    const workflow = ['@taxueseek/argo-dsh', 'dsh-craft-your-textbook', '@yuhufe/dsh-health'].includes(manifest.name)
      ? await (await import('./compat-workflows.mjs')).workflowsLoadHook(dir, manifest) : undefined;
    const peerSync = manifest.name === 'dsh-peer-sync'
      ? await (await import('./compat-peer-sync.mjs')).peerSyncLoadHook(dir, manifest) : undefined;
    const contributes = shenceContributions(manifest, params.shenceLabels) ?? communityContributions(manifest);
    webProvider = ['@anysearch/anysearch-dsh', '@parallel-web/dsh-web-search', '@keenable/dsh-keenable', 'dsh-qwen-websearch-fallback',
      '@liustack/modsearch', '@taxueseek/argo-dsh'].includes(manifest.name);
    packageLoad = batch ?? rewriter ?? printable ?? balanceLoadHook(dir, manifest) ?? skillsManagerLoadHook(dir, manifest) ??
      notesLoadHook(dir, manifest) ?? calendarLoadHook(dir, manifest) ?? panelLoadHook(dir, manifest) ??
      historyLoadHook(dir, manifest, params.historyImport === true) ?? transcript ?? sessionList ?? reportsLoadHook(dir, manifest) ??
      alias ?? riceMeterLoadHook(dir, manifest) ?? localAiLoadHook(dir, manifest) ??
      anysearchLoadHook(dir, manifest) ?? skymoniLoadHook(dir, manifest) ??
      codeartsLoadHook(dir, manifest) ?? lspLoadHook(dir, manifest) ?? mementoLoadHook(dir, manifest) ??
      routerSettingsLoadHook(dir, manifest) ?? await translateLoadHook(dir, manifest) ?? usageOrbLoadHook(dir, manifest) ??
      xiaoyuLoadHook(dir, manifest) ?? layoutGuardLoadHook(dir, manifest) ?? await autotierLoadHook(dir, manifest) ??
      await opencodeLoadHook(dir, manifest) ?? await composerHistoryLoadHook(dir, manifest) ??
      await compactManagerLoadHook(dir, manifest, params.compactLabels) ?? await sessionSyncLoadHook(dir, manifest) ??
      await mediaLoadHook(dir, manifest) ?? locator ?? mod ?? shence ?? community ?? purge ??
      await assistLoadHook(dir, manifest) ?? await contextLoadHook(dir, manifest) ??
      await observersLoadHook(dir, manifest) ?? review ?? await chatdemoLoadHook(dir, manifest) ??
      await modelPoolsLoadHook(dir, manifest) ?? await screenConfirmLoadHook(dir, manifest) ??
      await buddyLoadHook(dir, manifest) ?? await remoteServicesLoadHook(dir, manifest) ?? await live2dLoadHook(dir, manifest) ??
      await developerLoadHook(dir, manifest) ?? await suitesLoadHook(dir, manifest) ??
      await bridgePanelsLoadHook(dir, manifest) ?? await communicationsLoadHook(dir, manifest) ??
      workflow ?? peerSync ?? await messagingLoadHook(dir, manifest);
    const config = checkedJson(params.config ?? {}, 128 * 1024, 'Plugin configuration');
    if (!isPlainObject(config)) throw Error('Plugin configuration must be an object');
    const store = new Map([
      ['dsh-go-study@0.4.1', 'lib/store.mjs'],
      ['dsh-selfnote@0.16.27', 'lib/atomic.js'],
    ]).get(manifest.name + '@' + manifest.version);
    if (store) atomicStore = pathToFileURL(join(dir, store)).href;
    if (manifest.name === 'dsh-go-imagegen' && manifest.version === '0.7.5') {
      vendorStore = pathToFileURL(join(dir, 'lib/vendors.mjs')).href;
    }
    if (manifest.name === 'local-mcp-manager' && manifest.version === '0.9.1') {
      managerRuntime = pathToFileURL(join(dir, 'lib/runtime.js')).href;
      packageLoad = managerLoadHook(dir);
    }
    const { Fiber } = await import('./vendor/cordis.mjs');
    loader = new PluginLoader(dir, manifest, report, Fiber);
    // Only the launcher's locale and output flags, never arbitrary environment or .env files.
    const values = {};
    for (const key of ['LANG', 'LC_ALL', 'NO_COLOR']) {
      if (process.env[key] !== undefined) values[key] = process.env[key];
    }
    loader.services.set('launchEnvironment', createLaunchEnvironmentSnapshot([{ source: 'process', values }]));
    const anysearch = manifest.name === '@anysearch/anysearch-dsh' && manifest.version === '0.2.0';
    const moss = manifest.name === 'dsh-realtime-assistant' && manifest.version === '0.2.1';
    if (anysearch || moss) {
      // Only the key entered for this installation, never Android account or model credentials.
      const reference = moss ? 'DSH_MOSS_LIVE_API_KEY' : (typeof config.apiKeyEnv === 'string' && config.apiKeyEnv.trim()) || 'ANYSEARCH_API_KEY';
      const source = moss ? config.credentials : config;
      const value = typeof source?.apiKey === 'string' ? source.apiKey.trim() : '';
      if (isPlainObject(source)) delete source.apiKey;
      loader.services.set('credentials', Object.freeze({
        async resolve(ref) { if (value && ref === reference) return { value }; },
      }));
    }
    // Only the launcher chooses this sibling. No JSON request supplies a filesystem path.
    const workspaces = process.argv[3] && await realpath(resolve(process.argv[3]));
    if (workspaces && workspaces !== join(dirname(dir), 'workspaces-' + basename(dir))) throw Error('Invalid private workspace directory');
    sessionContext = new SessionContext(dir, workspaces);
    await sessionContext.prepare();
    homePathsPeer.searchParams.set('home', sessionContext.home);
    skillFilesystemPeer.searchParams.set('directory', dir);
    await mountStorage(loader, await sessionContext.directory('.maple-data', 'domains'));
    await sessionContext.update(params.hostContext);
    usageEvents = new UsageEvents(loader, {
      models: () => [...sessionContext.contexts.values()].flatMap(c => c.model ? [c.model] : []),
    });
    loader.readViews.set('llm', usageEvents.catalog);
    if (['dsh-chatdemo-preset', 'dsh-go-tokenworks', 'dsh-modelscope-pool', 'dsh-go-plugin-skymoni',
        'dsh-opencode-go', 'dsh-local-ai', 'dsh-go-workbuddy', 'dsh-go-workbuddy-optimize',
        'dsh-go-workbuddy-zft'].includes(manifest.name)) {
      // A separate registry for this installation: only adapters registered by
      // the package, never the application's provider or account repositories.
      const { LlmRuntime } = await import('./vendor/dsh-llm.mjs');
      modelRuntime = await loader.mountRuntime('llm', LlmRuntime);
      let refresh;
      const modelsChanged = () => {
        clearTimeout(refresh);
        refresh = setTimeout(() => { if (!closed) send({ id: 0, modelsChanged: true }); }, 200);
        refresh.unref();
      };
      modelRuntime.ctx.on('llm/adapters-updated', modelsChanged);
      modelRuntime.ctx.on('llm/models-updated', modelsChanged);
    } else if (batch || rewriter) {
      pluginText = createPluginText(send, { rewrite: !!rewriter });
      loader.services.set('llm', pluginText.service);
    } else if (manifest.dshGo?.contributes?.['turn.note']?.length) {
      // These observers only see routing metadata and the existing usage stream.
      // No inference, credentials or mutable Kotlin provider adapters are exposed.
      loader.services.set('llm', usageEvents.catalog);
    }
    prompts = new PromptServices(loader, { snapshotEvents: id => usageEvents.snapshot(id),
      sessionView: (id, header) => loader.sessionView?.(id, header),
      requestHeader: id => sessionContext.requestHeader(id),
      requestContext: id => sessionContext.requestContext(id), context: id => ({
      cwd: sessionContext.workingDirectory.get({ id }), model: sessionContext.get(id)?.model,
    }) });
    loader.projectAgent = sessionId => prompts.projection({ scope: { sessionId } }, undefined, true).agent;
    // The pinned suite registers its sole member skill directly from this file.
    const memberSkill = manifest.name === 'dsh-check-pack' && manifest.version === '0.2.18'
      ? 'node_modules/dsh-gongwen-word-check/skills/gongwen-word-check' : undefined;
    skills = new PluginSkillServices(dir, { report, memberSkill });
    loader.services.set('workingDirectory', sessionContext.workingDirectory);
    if (purge) loader.readViews.set('profileContext', Object.freeze({ dir: sessionContext.home }));
    // Only these audited readers use the read-only subset. Other clients probe
    // for fs to switch to write/approval APIs that the host does not implement.
    const readOnlyTools = locator || (mod && manifest.name === '@liustack/modlens');
    if (readOnlyTools || (manifest.name === 'dsh-library' && manifest.version === '0.4.10')) {
      const { privateFileReader } = await import('./private-files.mjs');
      (readOnlyTools ? loader.services : loader.readViews).set('fs', privateFileReader(sessionContext));
    }
    const { SessionDataService } = await import('./vendor/dsh-session-data.mjs');
    const { SessionProjectionRegistry } = await import('./vendor/dsh-session-projection.mjs');
    // This release selects transcript replacement (deriveMessages + append)
    // solely by probing register(). Keep its read-only prompt provider active.
    const needsMutableHistory = manifest.name === 'solopup-memory' && manifest.version === '0.32.0';
    registerSessionViews(loader, sessionContext, usageEvents,
      needsMutableHistory ? undefined : { SessionDataService, SessionProjectionRegistry });
    loader.services.set('systemPrompt', prompts.service);
    loader.services.set('skills', skills);
    // A bundle export may resolve inside a private workspace with its own
    // package.json. Native declarations belong to the installed root package.
    const manifestPath = join(dir, 'package.json');
    const packages = {
      packageOf(name, baseUrl) {
        if (baseUrl === pathToFileURL(manifestPath).href && (name === manifest.name || name.startsWith(manifest.name + '/'))) {
          return { name: manifest.name, manifestPath, dir };
        }
      },
    };
    const context = { get: name => name === 'pluginPackages' ? packages : loader.services.get(name), logger: loader.logger('native') };
    core = new NativeCore(context, effectiveLimits({}), '0.5.0', {
      storageRoot: join(dir, '.maple-data', 'storage'),
      nativeOverlay: contributes && { path: manifestPath, source: raw, contributes },
    });
    loader.settings = new PluginSettings(loader, { storage: core.storage.forPlugin(manifest.name), jsonSchema });
    loader.services.set('settings', loader.settings);
    loader.services.set('dshGo', core.service);
    adapter = new NativeAdapter(core, manifest.name, params);
    attachments = createAttachments(core, manifest.name);
    adapter.attachments = attachments;
    picker = createPicker(core);
    adapter.picker = picker;
    micro = createMicro(core, adapter);
    adapter.micro = micro;
    context.pluginContext = await bounded(async initSignal => {
      await mountResearchEvidence(loader, () => sessionContext.directory('.maple-data', 'research-rep'));
      initSignal.throwIfAborted();
      const webRuntime = webProvider ? (await import('./vendor/dsh-web.mjs')).WebRuntime : undefined;
      const plugin = await loader.start(config, sessionContext.home, webRuntime);
      if (webRuntime) {
        const { mountWebTools } = await import('./web-tools.mjs');
        await mountWebTools(loader, loader.services.get('web'));
      }
      return plugin;
    }, signal, 15000);
    if (transcript) prepareImport = prepareTranscriptTools(loader.tools);
    const native = adapter.row();
    // This version deploys a copy into its private DSH_HOME, without registering
    // the skill. Read only the fixed original; never scan the deployment root.
    if (printable && native.contributes?.panels?.some(item => item.id === 'printdoc' && item.ready)) {
      try {
        const path = join(dir, 'payload', 'SKILL.md');
        const raw = await skills.read(path, signal);
        if (createHash('sha256').update(raw).digest('hex') !== '530d75a382fef63bdf31f7a4bc772acabc0875123d08a935715834d61c18f2a9') {
          throw Error('Unexpected printable-doc skill content');
        }
        loader.own(skills.register(parseSkill(raw, path)));
      } catch (error) {
        signal.throwIfAborted();
        report(`Printable skill unavailable: ${error.message}`);
      }
    }
    if (native.contributes?.['turn.note']?.some(item => item.ready) &&
        (loader.events.get('session/event')?.size || loader.hasSessionProjections?.() || loader.events.get('llm/stream')?.size)) {
      usageEvents.noteDirectory = await sessionContext.directory('.maple-data', 'turns');
    }
    const supported = new Set(['hooks', 'before-send', ...(picker?.features ?? []), ...micro.features, ...attachments.features]);
    for (const capability of native.capabilities ?? []) if (!supported.has(capability)) report(`Unsupported native capability: ${capability}`);
    for (const issue of native.issues ?? []) if (issue.message) report(issue.message);
    if (manifest.dsh?.client && !contributes) report('Web client contributions require the original web host');
    if (core.regs.get(manifest.name)?.mcpServers.size) report('Plugin-registered MCP servers require a separate MCP connection');
    const commands = [...loader.commands].filter(([name, definition]) => typeof definition.execute === 'function').map(([name, definition]) => ({
      name, description: definition.description ?? '',
      ...(typeof definition.input?.hint === 'string' ? { hint: definition.input.hint } : {}),
    }));
    const schema = loader.schema();
    const modelRoutes = modelRuntime ? await listModels(signal).catch(() => {
      signal.throwIfAborted();
      report('Plugin model directory unavailable');
      return [];
    }) : [];
    return { native, tools: loader.toolSchemas(), commands, features: adapter.caps().features,
      ...(modelRuntime && { modelRoutes }),
      ...registeredHooks(native),
      schema, config: publicConfig(schema, loader.config), issues: [...errors] };
  } catch (error) {
    await dispose(false);
    throw error;
  }
}

async function dispatch(op, params, signal) {
  if (op === 'init') return initialize(params, signal);
  if (!loader || !adapter || closed) throw Error('Plugin is not initialized');
  if (op === 'models.list' && modelRuntime) return { modelRoutes: await listModels(signal) };
  if (alias && ['view', 'feed', 'invoke', 'command'].includes(op)) {
    // The original alias table uses read/modify/write. A native feed cache key
    // contains the UI scope, but not the per-request catalog grant.
    const { pluginCatalog, ...action } = params;
    const task = aliasQueue.then(() => withAliasCatalog(pluginCatalog, async () => {
      signal.throwIfAborted();
      try {
        return await runOperation(op, action, signal);
      } finally {
        for (const feed of core.feeds.values()) if (feed.id === 'aliases') feed.stop();
      }
    }));
    aliasQueue = task.catch(() => {});
    return task;
  }
  if (manifest.name === 'dsh-go-skills-manager' && op.startsWith('skills.')) {
    return withSkillWorkspace(params.hostContext?.workspace, () => runOperation(op, params, signal));
  }
  return runOperation(op, params, signal);
}

async function runOperation(op, params, signal) {
  const contextChange = await sessionContext.update(params.hostContext);
  // The Android host publishes one read-only projection, never an application path.
  if (manifest.name === 'dsh-ddj-go' && params.projectLabel !== undefined) {
    const name = params.projectLabel;
    if (typeof name !== 'string' || !name || name === '.' || name === '..' || /[\\/\u0000-\u001f]/u.test(name)) {
      throw Error('Invalid project label');
    }
    const root = join(import.meta.dirname, 'project', name);
    if (root !== process.env.DSH_WORKSPACE_ROOT || params.projectRevision !== projectRevision) {
      process.env.DSH_WORKSPACE_ROOT = root;
      projectRevision = params.projectRevision;
      for (const feed of core.feeds.values()) feed.notifyStale();
    }
  }
  if (contextChange?.workspaceChanged || contextChange?.usageChanged) staleFeeds(contextChange.sessionId);
  if (contextChange?.globalChanged) staleFeeds('');
  switch (op) {
    case 'view':
    case 'feed': {
      const sessionId = params.scope?.sessionId;
      const note = op === 'feed' && usageEvents.noteDirectory && typeof sessionId === 'string' && sessionId &&
        normalizeScope(params.scope) &&
        core.registration(manifest.name, 'notes', params.id);
      if (note) {
        const { ended } = usageEvents.index(sessionId);
        // Some plugins emit only the requested last completed turn, not a table.
        if (ended) params = { ...params, scope: { ...params.scope, turnId: String(ended) } };
      }
      const result = await (op === 'view' ? adapter.view(params, signal) : adapter.feed(params));
      if (note) result.data = usageEvents.notes(sessionId, result.data);
      if (params.scope?.sessionId && usageEvents.readers.has(params.scope.sessionId)) result.observesUsage = true;
      return result;
    }
    case 'micro':
    case 'micro.close':
    case 'capability.event': return micro.request(op, params);
    case 'invoke': return adapter.invoke(params, signal);
    case 'asset': return adapter.asset(params);
    case 'attachment.read': return adapter.readAttachment(params);
    case 'tools.guard': return loader.guardDecision(params, signal);
    case 'history.read': return readHistoryImport(params, signal);
    case 'screen.confirm': return screenConfirmDecision(loader, params, signal);
    case 'screen.result': return screenConfirmResult(loader, params, signal);
    case 'tool':
    case 'command': {
      if (transcript && (op !== 'tool' || params.transcriptPreview !== true)) throw Error('Transcript preview not granted');
      // This private parse result goes to the native transaction, never to the tool renderer.
      if (transcript && params.transcriptImport === true) {
        if (params.name !== 'transcript_import' || params.arguments?.dryRun !== false) throw Error('Invalid transcript import');
        return { transcriptImport: await prepareImport(params.arguments, signal) };
      }
      const directory = sessionList && params.name === 'session_list' ? params.sessionDirectory : undefined;
      const result = await loader.withInitiator(params.sessionId, signal, () =>
        op === 'tool' ? loader.tool(params, signal, directory) : loader.runCommand(params, signal));
      if (params.sessionId && usageEvents.readers.has(params.sessionId)) result.observesUsage = true;
      return result;
    }
    case 'prompts': return bounded(s => loader.withInitiator(params.scope?.sessionId, s, () =>
      prompts.assemble(params, s)), signal, 900);
    case 'skills.list': return bounded(async s => ({ skills: await skills.list({ signal: s }) }), signal, 1500);
    case 'skills.get': return bounded(async s => {
      const item = await skills.get(params.name, { signal: s });
      if (!item) throw Error('Unknown plugin skill');
      const resources = await skills.listResources(params.name, { signal: s });
      return { name: item.name, content: item.content, resources };
    }, signal, 2500);
    case 'skills.resource': return bounded(s => skills.readResource(params.name, params.path, { signal: s }), signal, 2500);
    case 'beforeSend': return adapter.beforeSend(params);
    case 'mentions':
    case 'mentions/query': return queryMentions(core, adapter, params, signal);
    case 'fence':
    case 'fence/render': return renderFence(adapter, params, signal);
    case 'event': {
      if (params.name === 'llm.usage') {
        const result = await bounded(() => usageEvents.emit(params.data), signal, core.limits.eventTimeoutMs);
        if (result.accepted) staleFeeds(params.data.sessionId);
        return result;
      }
      const internal = params.name === 'turn.started' || params.name === 'agent.toolStarted';
      if (!internal && !LIFECYCLE_EVENTS.includes(params.name)) throw Error(`Unsupported lifecycle event: ${params.name}`);
      const data = isPlainObject(params.data) ? params.data : {};
      const rawScope = data.scope ?? Object.fromEntries(['sessionId', 'turnId', 'messageId', 'callId', 'backend'].filter(key => typeof data[key] === 'string').map(key => [key, data[key]]));
      const scope = normalizeScope(rawScope);
      if (!scope) throw Error('Invalid lifecycle scope');
      if (internal || params.name === 'agent.toolDone' || params.name === 'turn.completed') {
        await bounded(() => usageEvents.lifecycle(params.name, scope.scope, data), signal, core.limits.eventTimeoutMs);
        if (internal) return {};
        if (params.name === 'turn.completed' && scope.scope.sessionId) staleFeeds(scope.scope.sessionId);
      }
      core.hooks.emitEvent(params.name, { ...data, scope: scope.scope });
      await loader.emit(params.name, { ...data, scope: scope.scope });
      return {};
    }
    case 'status': {
      const native = adapter.row();
      return { native, ...registeredHooks(native), tools: loader.toolSchemas(), issues: [...errors] };
    }
    case 'describe': {
      if (params.locale !== undefined) adapter.options.locale = params.locale;
      const native = adapter.row(params);
      return { native, ...registeredHooks(native) };
    }
    default:
      if (op.startsWith('picker.') && picker) return picker.request(op, params);
      throw Error(`Unsupported plugin operation: ${op}`);
  }
}

function staleFeeds(sessionId) {
  for (const feed of core.feeds.values()) if ((feed.scope.sessionId ?? '') === sessionId) {
    feed.mapleStale = true;
    feed.notifyStale();
  }
}

async function dispose(abortRequests = true) {
  if (closed) return;
  closed = true;
  if (abortRequests) for (const request of requests.values()) request.abort(Error('Plugin process closed'));
  picker?.dispose();
  micro?.dispose();
  attachments?.dispose();
  core?.dispose();
  await loader?.close();
  prompts?.close();
  await skills?.close();
}

function receive(line) {
  let message;
  try {
    message = JSON.parse(line);
    if (!isPlainObject(message) || !Number.isSafeInteger(message.id) || typeof message.op !== 'string' || (message.params !== undefined && !isPlainObject(message.params))) throw Error('Expected {id:integer,op:string,params:object}');
    if (message.op === 'model.result') {
      pluginText?.reply(message.id, message.params);
      return;
    }
    if (message.op === 'model.ack') {
      const ack = modelAcks.get(message.id);
      if (ack && ack.seq === message.params?.seq) ack.resolve();
      return;
    }
    if (requests.has(message.id)) throw Error('Duplicate active request id');
    if (message.op === 'cancel') {
      const request = requests.get(message.params?.id);
      request?.abort(Error('Request cancelled'));
      send({ id: message.id, result: { cancelled: Boolean(request) } });
      return;
    }
    const controller = new AbortController();
    requests.set(message.id, controller);
    const work = () => message.op === 'model.complete'
      ? runPluginModel(message.id, message.params ?? {}, controller.signal)
      : dispatch(message.op, message.params ?? {}, controller.signal);
    Promise.resolve().then(() => pluginText ? pluginText.run(message, controller.signal, work) : work()).then(result => {
      if (!controller.signal.aborted) send({ id: message.id, result: checkedJson(result ?? {}, 2 * 1024 * 1024 - 100, 'Plugin response') });
    }).catch(error => {
      if (!controller.signal.aborted) send({ id: message.id, error: String(error?.message ?? error).slice(0, 4000) });
    }).finally(() => requests.delete(message.id));
  } catch (error) {
    send({ id: Number.isSafeInteger(message?.id) ? message.id : null, error: String(error.message) });
  }
}

const decoder = new StringDecoder('utf8');
let input = '', dropping = false;
process.stdin.on('data', chunk => {
  input += decoder.write(chunk);
  let end;
  while ((end = input.indexOf('\n')) >= 0) {
    const line = input.slice(0, end).replace(/\r$/, '');
    input = input.slice(end + 1);
    if (dropping) dropping = false;
    else if (Buffer.byteLength(line) > 1024 * 1024) send({ id: null, error: 'Plugin request exceeds limit' });
    else if (line.trim()) receive(line);
  }
  if (Buffer.byteLength(input) > 1024 * 1024) { input = ''; if (!dropping) send({ id: null, error: 'Plugin request exceeds limit' }); dropping = true; }
});
async function shutdown() {
  // Some dispose hooks initiate a final asynchronous write without returning
  // its promise. Let pending I/O drain; a leaked recurring timer must not hang EOF.
  process.exitCode = 0;
  setTimeout(() => process.exit(0), 750).unref();
  await dispose();
}
process.stdin.on('end', () => {
  if (input.trim() && !dropping) receive(input + decoder.end());
  void shutdown();
});
for (const name of ['SIGTERM', 'SIGINT']) process.on(name, shutdown);
process.on('uncaughtException', error => { console.error(error); process.exit(1); });
process.on('unhandledRejection', error => { console.error(error); process.exit(1); });
