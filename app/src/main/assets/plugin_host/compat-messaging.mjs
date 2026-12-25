import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const releases = {
  '@xmanrui/dsh-im@5.14.1': {
    manifest: 'f2c2dd4d2e564933069bfac826e994ecd4cfa3021b0145e4d6062d343daa5dec', main: './lib/index.js',
    files: {
      'lib/index.js': 'bca2652687d0173bdd2216e89111106ac04a588ef1d0b910d7c01979804e26e1',
      'src/channels/shared/group-history-access.mjs': 'e21fd9afe59494efa89aef166ab9869978b52081939ec66ed4cec88af8aeefa8',
      'src/channels/shared/session-log.mjs': '8f3addff8c908847f3870410f526a57e14da4008b5bf044fd5358ce32b3d7998',
      'src/channels/shared/conversation/route.mjs': 'd13761c212c331bacafd6e3bc6c9554eb881fa46b6fd0b7f29cd533ca848240f',
    },
  },
  'dsh-go-qq-agent-status@1.0.0': {
    manifest: '369e24fe56f0b4802c7f8416e28b5ab40f44faf4cbfda687c3b4ed76c21e546e', main: 'lib/index.js',
    files: { 'lib/index.js': '32f35a53a4b852255c90178658c69a4139b8b4b41dac58fbea96b98fdf3b49f3' },
  },
  'dsh-go-connect-mika@1.5.2': {
    manifest: 'e94b11cb22321dc47ebb4579e4bbc3d71d2a9d3cedc748e779942b8744e8d15a', main: 'lib/index.js',
    files: { 'lib/index.js': 'e8a60fa0778f18f5f0833df6586dc50085066b566b488dd36be364a5fa067ade' },
  },
  'dshgo-connect-madao@0.5.1': {
    manifest: '3e9c8a34cb710d2315c1dd5f798b98765a10434617f3e6f939302638e68575e0', main: 'lib/index.js',
    files: {
      'lib/index.js': '0a5bc3fa356946ca4cc272f0fa1910aa18240b94aa9585d1e3a655f7f654906e',
      'lib/efforts.js': '8a0eebf24547dfd635e4966abc7daf4c22b846ddf7959f36dcb0556f7d64f42e',
      'lib/bridge.js': '89707f9c152d584b7135924f0f42d4052896c77147ae026935880694eeac68d6',
    },
  },
  'dsh-magpie-hub@0.2.10': {
    manifest: '7d3307c870c1e62e9cdf2fc70613d17a1c3c335972866506b341a470ed615455', main: 'src/index.js',
    files: {
      'src/index.js': '2a21ad21310d65f9ebe65d1e52efd54be4b6179ea81a4ca216e08a945ff3aee7',
      'src/surfaces.js': '42038ea6b11eb844f55615325c64aa5fc5854a48b2e5343dec9a9cb24ca299f5',
    },
  },
  'dsh-webdemo-chatds@0.13.1': {
    manifest: 'b77854a9a9a3a9f3878d691f32f26294a81edb9b54ea7b852902450c27651234', main: 'lib/index.js',
    files: {
      'lib/index.js': '8030e70b2ecdbe027dbf757429cb865ce42186339c708121c9765dca63ab4d88',
      'lib/host-Y_OFyemG.js': '1dba7a7e918b178e367d804273c37c3fab42894d8afc9434a4abd64c8be76cbc',
      'lib/profile-BgS-SBdC.js': 'ca41ebf11376643c9136b79a25445e16c8915f145cf991d5d42b40eb10de069a',
    },
  },
};
releases['dshgo-connect-madao@0.4.1'] = {
  ...releases['dshgo-connect-madao@0.5.1'],
  manifest: '8dc52e9b163cec2f5672ae06ae3845abe1fde0f94845630d319d34180ef15c80',
};

const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const bridgeImport = 'import { registerMessaging } from ' + JSON.stringify(import.meta.url) + ';';
const schemaImport = "import Schema from '@deepseek-ai/schemastery';";
function section(source, start, end) {
  const a = source.indexOf(start), b = source.indexOf(end, a + start.length);
  if (a < 0 || b <= a || source.indexOf(start, a + start.length) >= 0) throw Error('Messaging release section differs: ' + start);
  return source.slice(a, b);
}

// These entries mount original independent modules and actual host callbacks.
// No account discovery, provider bootstrap, server listener or installer runs.
export async function messagingLoadHook(dir, manifest) {
  const spec = releases[manifest?.name + '@' + manifest?.version];
  if (!spec || manifest.main !== spec.main) return;
  const names = ['package.json', ...Object.keys(spec.files)];
  const bytes = await Promise.all(names.map(file => readFile(join(dir, file)).catch(() => null)));
  if (bytes.some((value, i) => !value || hash(value) !== (i ? spec.files[names[i]] : spec.manifest))) return;
  const source = Object.fromEntries(names.map((file, i) => [file, bytes[i].toString('utf8')]));
  const file = spec.main.replace(/^\.\//, '');
  const original = source[file];
  let entry;
  if (manifest.name === '@xmanrui/dsh-im') {
    entry = [bridgeImport,
      "import { installGroupHistoryTools, groupHistoryAccess } from '../src/channels/shared/group-history-access.mjs';",
      "import { buildConversationRoute, encodeConversationRouteKey } from '../src/channels/shared/conversation/route.mjs';",
      "export const name = 'dsh-im-host'; export const inject = ['tools', 'systemPrompt'];",
      'export function apply(ctx) {',
      '  installGroupHistoryTools(ctx);',
      // Expose the original authority registry, never a model-controlled open tool.
      "  ctx.provide('dshImGroupHistoryAccess', groupHistoryAccess);",
      "  registerMessaging('im', ctx, {}, { buildConversationRoute, encodeConversationRouteKey });",
      '}',
    ].join('\n');
  } else if (manifest.name === 'dsh-go-qq-agent-status') {
    entry = original
      .replace("import fs from 'node:fs';\nimport path from 'node:path';\nimport os from 'node:os';", schemaImport)
      .replace(section(original, 'const DSH_GO = ', '\nlet panelEmit = '),
        "export const Config = Schema.object({ url: Schema.string().default('http://127.0.0.1:3210') }).volatile();\nlet readConfig;\n")
      .replace(section(original, 'function statusUrl() {', 'async function getRaw('),
        "function statusUrl() { return readConfig().url.replace(/\\/+$/, ''); }\n")
      .replace('export function apply(ctx) {',
        "export function apply(ctx, config) {\n  readConfig = () => ctx.fiber.entry.options.config ?? config;")
      .replace('if (!force && cache.at && Date.now() - cache.at < 5000) return cache;',
        'const url = statusUrl();\n  if (!force && cache.url === url && cache.at && Date.now() - cache.at < 5000) return cache;')
      .replace('`${statusUrl()}/api/status`', '`${url}/api/status`')
      .replace('cache = { at: Date.now(), raw, error };', 'cache = { at: Date.now(), raw, error, url };');
  } else if (manifest.name === 'dsh-go-connect-mika') {
    entry = [schemaImport, bridgeImport, "import http from 'node:http';", "import { randomUUID } from 'node:crypto';",
      "export const name = 'dsh-go-connect-mika'; export const inject = ['tools'];",
      "export const Config = Schema.object({ enabled: Schema.boolean().default(false), endpoint: Schema.string().default('http://127.0.0.1:8765/mcp'),",
      "  token: Schema.string().role('secret').default(''), pollMs: Schema.number().min(1000).max(30000).default(4000),",
      '  maxWaitSec: Schema.number().min(30).max(600).default(600) }).volatile();',
      'let readConfig, endpointKey; let rpcSeq = 0, sessionId = "", initialized = false;',
      'function mkReadCfg() {',
      '  const c = readConfig(); if (!c.enabled) throw Error("Mika connection is disabled");',
      '  const url = new URL(c.endpoint);',
      '  if (url.protocol !== "http:" || url.username || url.password || url.hash) throw Error("Expected an HTTP MCP endpoint without URL credentials");',
      '  const key = JSON.stringify([url.href, c.token]);',
      '  if (key !== endpointKey) { endpointKey = key; sessionId = ""; initialized = false; Object.assign(mkLive, { ok: false, checkedAt: 0, error: "", server: "", version: "", tools: 0 }); }',
      '  return { host: url.hostname, port: Number(url.port || 80), path: url.pathname + url.search, pollMs: c.pollMs, maxWaitSec: c.maxWaitSec };',
      '}',
      'function mkReadToken() { const token = readConfig().token; if (typeof token !== "string" || /[\\r\\n]/.test(token)) throw Error("Invalid Mika token"); return token; }',
      section(original, 'function rpcOnce(', 'export function apply(ctx) {').replace(/^let pending(?:Token|Addr).*\n/gm, ''),
      'export function apply(ctx, config) {',
      '  readConfig = () => ctx.fiber.entry.options.config ?? config;',
      "  registerMessaging('mika', ctx, config, { probe: () => { mkReadCfg(); return probe(); }, state: () => {",
      '    try { mkReadCfg(); return mkLive; } catch (error) { return { ...mkLive, checkedAt: 0, ok: false, error: error.message }; } },',
      '    registerTools: scope => registerTools({ tools: { register: def => scope.tools.register({ ...def,',
      '      execute(args, exec) { if (!exec?.agent?.session) throw Error("A current chat is required"); exec.signal?.throwIfAborted(); mkReadCfg(); return def.execute(args, exec); } }) } }) });',
      '}',
    ].join('\n');
  } else if (manifest.name === 'dshgo-connect-madao') {
    entry = [schemaImport, bridgeImport, "import { effortsFor, normalizeStrengths, describeEfforts } from './efforts.js';",
      "export const name = 'dshgo-connect-madao'; export const inject = ['tools'];",
      "export const Config = Schema.object({ enabled: Schema.boolean().default(false), endpoint: Schema.string().default('http://127.0.0.1:8766'),",
      "  bridgeToken: Schema.string().role('secret').default('bridge-local') }).volatile();",
      "export function apply(ctx, config) { registerMessaging('madao', ctx, config, { effortsFor, normalizeStrengths, describeEfforts }); }",
    ].join('\n');
  } else if (manifest.name === 'dsh-magpie-hub') {
    entry = [schemaImport, bridgeImport,
      "import { noteLine, stripLine, currentProviderId } from './surfaces.js';",
      "export const name = 'magpie-hub'; export const inject = ['sessions'];",
      'export const Config = Schema.object({ showStrip: Schema.boolean().default(true), showNote: Schema.boolean().default(true) }).volatile();',
      "export function apply(ctx, config) { registerMessaging('magpie', ctx, config, { noteLine, stripLine, currentProviderId }); }",
    ].join('\n');
  } else if (manifest.name === 'dsh-webdemo-chatds') {
    const host = source['lib/host-Y_OFyemG.js'];
    entry = [bridgeImport, 'import { S as eventsToWireMessages } from "./profile-BgS-SBdC.js";',
      'export const name = "chat-workspace-main"; export const inject = ["sessions", "tools"];',
      section(host, 'function buildChatDSOverviewView(', '/**\n* 封装带 `dsh-go/view`'),
      section(host, 'function buildHandover(', '/** 会话日志写一条导入来源'),
      "export function apply(ctx) { registerMessaging('chatds', ctx, {}, { buildChatDSOverviewView, buildHandover, handoverText }); }",
    ].join('\n');
  }
  return pinnedModules(dir, { [file]: { digest: spec.files[file], replacements: [[original, entry]] } });
}

const object = (properties = {}, required = []) => ({ type: 'object', additionalProperties: false, properties, required });
const currentConfig = (ctx, fallback) => () => ctx.fiber.entry.options.config ?? fallback;
const localized = (caps, zh, en) => String(caps?.locale ?? 'zh').startsWith('zh') ? zh : en;
const actions = items => ({ type: 'actions', items });
function requireChat(exec) {
  if (!exec?.agent?.session) throw Error('A current chat is required');
  exec.signal?.throwIfAborted();
  return exec.agent.session;
}
function eventsOf(session) { return session?.snapshotEvents?.() ?? []; }
function observe(ctx, read, feeds) {
  return (scope, emit, caps) => {
    const push = () => emit(read(scope, caps));
    const stop = ctx.on('session/event', session => { if (session?.id === scope?.sessionId) push(); });
    const settings = ctx.on('loader/volatile-update', push);
    feeds?.add(push);
    push();
    return () => { feeds?.delete(push); stop?.(); settings?.(); };
  };
}

async function getJson(endpoint, path, headers, signal) {
  const url = new URL(endpoint);
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.hash) throw Error('Invalid service endpoint');
  url.pathname = url.pathname.replace(/\/+$/, '') + path;
  url.search = '';
  const response = await fetch(url, { headers, redirect: 'error', signal: signal
    ? AbortSignal.any([signal, AbortSignal.timeout(8000)]) : AbortSignal.timeout(8000) });
  if (!response.ok) { await response.body?.cancel(); throw Error('HTTP ' + response.status); }
  const chunks = [];
  let size = 0;
  try {
    for await (const chunk of response.body) {
      size += chunk.length;
      if (size > 256 * 1024) throw Error('Service JSON exceeds 256 KiB');
      chunks.push(chunk);
    }
  } catch (error) { await response.body?.cancel().catch(() => {}); throw error; }
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}

export function registerMessaging(kind, ctx, config, api = {}) {
  const read = currentConfig(ctx, config);
  if (kind === 'im') {
    ctx.tools.register({
      name: 'dsh_im_route_key',
      description: 'Encode an explicitly supplied Matrix or Feishu conversation route with the installed IM plugin. Does not grant group-history access or send a message.',
      parameters: object({ channel: { type: 'string', enum: ['matrix', 'feishu'] }, chatId: { type: 'string', minLength: 1, maxLength: 512 },
        senderId: { type: 'string', maxLength: 512 }, botId: { type: 'string', maxLength: 128 }, threadId: { type: 'string', maxLength: 512 },
        kind: { type: 'string', enum: ['dm', 'direct', 'group'] } }, ['channel', 'chatId']),
      isConcurrencySafe: () => true,
      execute(args) {
        if (!args || !['matrix', 'feishu'].includes(args.channel) || Object.keys(args).some(key =>
          !['channel', 'chatId', 'senderId', 'botId', 'threadId', 'kind'].includes(key))) throw Error('Invalid IM route');
        for (const field of ['chatId', 'senderId', 'botId', 'threadId']) {
          if (args[field] !== undefined && (typeof args[field] !== 'string' || args[field].length > (field === 'botId' ? 128 : 512)
              || /[\u0000-\u001f\u007f]/.test(args[field]))) throw Error('Invalid IM route field');
        }
        if (args.kind !== undefined && !['dm', 'direct', 'group'].includes(args.kind)) throw Error('Invalid IM route kind');
        const route = api.buildConversationRoute(args);
        if (route.scope === 'dm' && !route.senderId) throw Error('A direct route requires senderId');
        return JSON.stringify({ route, key: api.encodeConversationRouteKey(route) });
      },
    });
    return;
  }
  if (kind === 'mika') {
    const feeds = new Set();
    api.registerTools(ctx);
    ctx.inject(['dshGo'], child => {
      const go = child.dshGo;
      go.on('mikaOpen', () => ({ open: 'panel:mika' }));
      go.panel('mika', {
        view: (scope, caps) => ({ type: 'stack', title: 'Mika', children: [
          { type: 'keyValue', items: ['endpoint', 'state', 'server', 'tools', 'checkedAt'].map(key => ({ label: key, value: { $: 'data.' + key } })) },
          { type: 'text', text: { $: 'data.error' }, tone: 'muted' },
          actions([{ label: localized(caps, '检测连接', 'Check connection'), action: 'probe', icon: 'refresh' }]),
        ] }),
        data: observe(child, () => {
          const s = api.state();
          return { endpoint: read().endpoint, state: !s.checkedAt ? 'Not checked' : s.ok ? 'Connected' : 'Failed',
            server: s.server || '—', tools: s.checkedAt && s.ok ? String(s.tools) : '—',
            checkedAt: s.checkedAt ? new Date(s.checkedAt).toISOString() : '—', error: s.error };
        }, feeds),
        actions: { async probe() { try { await api.probe(); } finally { for (const push of feeds) push(); } return { refresh: true }; } },
      });
    });
    return;
  }
  if (kind === 'madao') {
    let snapshot, checkedAt = 0, error = '', snapshotKey;
    const feeds = new Set();
    const key = () => JSON.stringify([read().enabled, read().endpoint, read().bridgeToken]);
    const state = () => snapshotKey === key() ? { snapshot, checkedAt, error } : { checkedAt: 0, error: '' };
    const headers = () => {
      const value = read();
      if (!value.enabled) throw Error('Madao bridge connection is disabled');
      if (typeof value.bridgeToken !== 'string' || !value.bridgeToken || /[\r\n]/.test(value.bridgeToken)) throw Error('Madao bridge token is required');
      return { authorization: 'Bearer ' + value.bridgeToken };
    };
    const query = async signal => {
      const requestedKey = key();
      try { snapshot = await getJson(read().endpoint, '/v1/status', headers(), signal); error = ''; }
      catch (cause) { snapshot = undefined; error = String(cause.message ?? cause); throw cause; }
      finally { checkedAt = Date.now(); snapshotKey = requestedKey; for (const push of feeds) push(); }
      return snapshot;
    };
    ctx.tools.register({
      name: 'madao_model_efforts', description: 'Read the configured Madao bridge model list with its bridge authorization and normalize the reported reasoning strengths using the original plugin.',
      parameters: object(), isConcurrencySafe: () => true,
      async execute(args, exec) {
        requireChat(exec);
        if (args && Object.keys(args).length) throw Error('This tool takes no arguments');
        const result = await getJson(read().endpoint, '/v1/models', headers(), exec.signal);
        if (!Array.isArray(result.data)) throw Error('Madao bridge returned no model list');
        return JSON.stringify({ models: result.data.slice(0, 100).map(model => ({ id: model.id, name: model.name,
          strengths: api.normalizeStrengths(model.strengths), efforts: api.effortsFor(model.strengths), description: api.describeEfforts(model.strengths) })) });
      },
    });
    ctx.inject(['dshGo'], child => {
      const go = child.dshGo;
      go.panel('madao', {
        view: (scope, caps) => ({ type: 'stack', title: 'Madao', children: [
          { type: 'keyValue', items: ['endpoint', 'state', 'stage', 'models', 'checkedAt'].map(key => ({ label: key, value: { $: 'data.' + key } })) },
          { type: 'text', text: { $: 'data.error' }, tone: 'muted' },
          actions([{ label: localized(caps, '读取桥状态', 'Read bridge status'), action: 'refresh', icon: 'refresh' },
            { label: localized(caps, '连接信息', 'Connection'), action: 'connection' }]),
        ] }),
        data: observe(child, () => {
          const result = state(), s = result.snapshot;
          return { endpoint: read().endpoint, state: !result.checkedAt ? 'Not checked' : s?.ok === true ? 'Ready' : result.error ? 'Failed' : 'Not ready',
            stage: s?.stage ?? '—', models: s?.models === undefined ? '—' : String(s.models),
            checkedAt: result.checkedAt ? new Date(result.checkedAt).toISOString() : '—', error: result.error || s?.error || '' };
        }, feeds),
        actions: { async refresh() { try { await query(); } catch { /* The real failure is in panel data. */ } return { refresh: true }; },
          connection: () => ({ open: 'panel:creds' }) },
      });
      go.panel('creds', {
        view: () => ({ type: 'stack', title: 'Madao', children: [
          { type: 'keyValue', items: [{ label: 'Endpoint', value: { $: 'data.endpoint' } },
            { label: 'Bridge authorization', value: { $: 'data.authorization' } }] },
          actions([{ label: 'Madao', action: 'state' }]),
        ] }),
        data: observe(child, () => ({ endpoint: read().endpoint, authorization: read().bridgeToken ? 'Configured' : 'Not configured' })),
        actions: { state: () => ({ open: 'panel:madao' }) },
      });
      go.strip('state', observe(child, () => {
        const result = state(), s = result.snapshot;
        return { text: !result.checkedAt ? 'Madao · —' : s?.ok ? 'Madao · Ready' : 'Madao · ' + (result.error ? 'Failed' : s?.stage ?? '—'),
          icon: 'globe', tone: s?.ok ? 'good' : 'muted' };
      }, feeds));
    });
    return;
  }
  if (kind === 'magpie') {
    const rows = scope => eventsOf(ctx.sessions.get(scope.sessionId)).filter(event => event.type === 'assistant/message' && event.data?.usage)
      .map(event => ({ provider: event.data.message?.source?.provider, model: event.data.message?.source?.model,
        turnId: event.turn, tokens: ['inputTokens', 'outputTokens', 'cacheReadTokens', 'cacheWriteTokens']
          .reduce((total, key) => total + (Number.isSafeInteger(event.data.usage[key]) ? event.data.usage[key] : 0), 0) }));
    ctx.inject(['dshGo'], child => {
      const go = child.dshGo;
      go.panel('magpie', {
        view: () => ({ type: 'stack', title: 'Magpie', children: [
          { type: 'text', text: 'Current chat · observed requests', tone: 'muted' },
          { type: 'table', columns: ['Provider', 'Model', 'Tokens'], rows: { $: 'data.rows' } },
          actions([{ label: 'Refresh', action: 'refresh', icon: 'refresh' }]),
        ] }),
        data: observe(child, scope => ({ rows: rows(scope).slice(-8).map(row => [row.provider ?? '—', row.model ?? '—', api.noteLine(row)]) })),
        actions: { refresh: () => ({ refresh: true }) },
      });
      go.strip('magpie-strip', observe(child, scope => {
        const latest = rows(scope), provider = api.currentProviderId({}, latest);
        return { text: read().showStrip && provider ? api.stripLine({}, provider, 'en') : '', icon: 'coin' };
      }));
      go.turnNote('magpie-note', observe(child, scope => {
        if (!read().showNote) return {};
        const totals = new Map();
        for (const row of rows(scope)) if (typeof row.turnId === 'string') totals.set(row.turnId, (totals.get(row.turnId) ?? 0) + row.tokens);
        return Object.fromEntries([...totals].map(([id, tokens]) => [id, { text: api.noteLine({ tokens }) }]));
      }));
    });
    return;
  }
  if (kind === 'chatds') {
    const handover = session => {
      const events = eventsOf(session);
      // Actual usage-only notifications have no message id/content. They are
      // absent from ChatDS's message projection rather than invented messages.
      const messages = events.filter(event => !['assistant/message', 'user/message'].includes(event.type)
        || event.type === 'assistant/message' && event.data?.message?.id && Array.isArray(event.data.message.content)
        || event.type === 'user/message' && event.data?.source?.kind === 'user' && event.data.id && Array.isArray(event.data.content));
      const summary = api.buildHandover(session.id, session.header?.title ?? session.id, messages, []);
      return { source: 'current-chat-event-window', capturedEvents: events.length, summary, text: api.handoverText(summary) };
    };
    ctx.tools.register({
      name: 'chatds_handover', description: 'Build the original ChatDS deterministic handover from this chat event window. Includes user and assistant messages; no archive, account or model request is accessed.',
      parameters: object(), isConcurrencySafe: () => true,
      execute(args, exec) {
        if (args && Object.keys(args).length) throw Error('This tool takes no arguments');
        return JSON.stringify(handover(requireChat(exec)));
      },
    });
    ctx.inject(['dshGo'], child => child.dshGo.panel('chatds-overview', {
      view: scope => {
        const present = Boolean(ctx.sessions.get(scope.sessionId));
        const view = api.buildChatDSOverviewView({ version: '0.13.1', pagePath: '—', sessionCount: present ? 1 : 0 });
        view.children[0].text = 'Current chat handover · event window';
        view.children[1].items = view.children[1].items.filter(item => ['Version', 'Sessions'].includes(item.label))
          .map(item => item.label === 'Sessions' ? { ...item, label: 'Current chat' } : item);
        view.children.push({ type: 'text', text: { $: 'data.text' } },
          actions([{ label: 'Copy handover', action: 'copy' }, { label: 'Refresh', action: 'refresh', icon: 'refresh' }]));
        return view;
      },
      data: observe(child, scope => {
        const session = ctx.sessions.get(scope.sessionId);
        return session ? { text: handover(session).text } : { text: 'Open a chat to build its handover.' };
      }),
      actions: { refresh: () => ({ refresh: true }), copy(scope) {
        const session = ctx.sessions.get(scope.sessionId);
        if (!session) throw Error('A current chat is required');
        return { copy: handover(session).text };
      } },
    }));
  }
}
