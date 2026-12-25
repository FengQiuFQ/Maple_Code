import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedEntry } from './pinned-entry.mjs';

const hashes = {
  'lib/index.js': '3912c3e1af08dcafb83a781cf35e37832ba8814d8b664b225e71b42dbe0d1145',
  'lib/config.js': '375714a30c0c17846c6712d806c675b33dd91a2e4652bc86835b1691ebae7541',
  'lib/native.js': '971adb364637c6f91e24c5506f7ee797ee4820f7bf1f625b378538648c1d6aa0',
  'lib/threshold.js': '3bc7a7b3cdfe0d7633c09cbac9ecd75bf99202d46a0fab331b7ef00fcb29bca9',
  'lib/controller.js': 'f18a86eaf7d723e3bf44cd9ac87592c6f5d7a8e57c2c02f2de492f3c0239a588',
  'lib/ledger/schema-envelope.js': '99c53ebae2b851c74420a2c0c8ebcd15e5e94f3de48aecabf4a3b625a7bee6d8',
};
export const compactManagerLabelDefaults = Object.freeze({
  enabled: '自动压缩辅助', mode: '模型压缩方式', provider: '压缩模型服务商', model: '压缩模型',
  reasoningEffort: '压缩模型思考强度', fallbackProvider: '备用模型服务商', fallbackModel: '备用模型',
  fallbackReasoningEffort: '备用模型思考强度', rescueAfterFailures: '失败后救援次数',
  thresholdOverride: '覆盖自动压缩阈值', thresholdRatio: '触发比例', headroomTokens: '预留空间 tokens',
  retainRatio: '保留原文比例', ingress: '入境定形', snapImages: '图像快照', imagePixelBudget: '图像像素预算',
  minSnapTokens: '摘录起始 tokens', savingsRatio: '摘录保留比例', confirmFold: '机械压缩二次确认',
  replaceDefault: '默认使用机械压缩', engine: '默认压缩引擎',
  status_unavailable: '机械折页需要会话账本，请选择模型压缩。',
  manual: '模型压缩使用当前会话模型，进度和结果在聊天中显示。规则仅用于预览。',
  no_session: '请在要压缩的对话中打开此面板。',
  error_empty: '请选择要保存的压缩规则。', error_field: '压缩规则字段无效：{field}',
  error_engine: '请选择有效的压缩引擎和方式。', error_model_pair: '模型服务商与模型名称需要同时填写。',
  saved: '压缩规则已保存', context_label: '已上报上下文', window_label: '已上报模型窗口',
  preview_label: '阈值预览', reserved_label: '输出预留', events_label: '已观察事件', unreported: '未上报',
  reserved_unknown: '未上报，预览按 0 计算', events_count: '{count}（最近最多 128 条）',
  waiting: '等待当前会话上报上下文用量。', rules_title: '已保存的压缩规则', save: '保存规则',
  command_description: '用当前会话模型压缩上下文，或输入 status 查看规则。',
  threshold_no_window: '当前模型尚未上报上下文容量', threshold_headroom: '预留空间已占满消息预算',
  threshold_reserved: '输出预留已超过模型窗口', threshold_unknown: '阈值计算参数不足', tokens: 'tokens',
  option_mode_rescue: '失败后救援', option_mode_direct: '直接使用配置模型',
  option_engine_auto: '自动选择', option_engine_ledger: '机械折页', option_engine_saviour: '专用模型',
});

function localizedLabels(labels) {
  const words = { ...compactManagerLabelDefaults };
  for (const item of Array.isArray(labels) ? labels : []) {
    if (typeof item !== 'string') continue;
    const split = item.indexOf('=');
    const key = item.slice(0, split);
    if (split > 0 && Object.hasOwn(words, key) && item.length > split + 1) words[key] = item.slice(split + 1);
  }
  return words;
}

// Keep the release's native panel, Config and pure threshold/engine policy.
// Manual model compaction is an immediate composer command. Only the app owns
// the transaction and its outcome; the plugin sees usage, never chat history.
export async function compactManagerLoadHook(dir, manifest, labels) {
  if (manifest.name !== 'dsh-compact-manager' || manifest.version !== '1.0.6'
      || manifest.type !== 'module' || manifest.main !== 'lib/index.js'
      || manifest.exports?.['.'] !== './lib/index.js') return;
  const originals = {};
  for (const [file, digest] of Object.entries(hashes)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    originals[file] = bytes.toString('utf8');
  }
  const section = (file, begin, end) => {
    const source = originals[file], start = source.indexOf(begin), stop = source.indexOf(end, start + begin.length);
    if (start < 0 || stop <= start) throw Error('Compact manager section missing: ' + begin);
    return source.slice(start, stop);
  };
  const entry = [
    'import { Config, FIELDS, ENGINES, MODES, NS, settingsSchema } from "./config.js";',
    'import { attachNative } from "./native.js";',
    'import { resolveThreshold } from "./threshold.js";',
    'import { registerCompactManager } from ' + JSON.stringify(import.meta.url) + ';',
    'export { Config }; export const name = NS; export const inject = ["settings", "commands"];',
    section('lib/index.js', 'export function parseCommand(', 'export function apply('),
    'const policy = { ' + section('lib/controller.js', '  chooseFor(config, explicit) {', '\n  configured(') + ' };',
    'export function apply(ctx) { registerCompactManager(ctx, { FIELDS, ENGINES, MODES, NS,',
    '  settingsSchema, attachNative, resolveThreshold, parseCommand, chooseFor: policy.chooseFor,',
    '  labels: ' + JSON.stringify(localizedLabels(labels)) + ' }); }',
  ].join('\n');
  return pinnedEntry(dir, hashes['lib/index.js'], [[originals['lib/index.js'], entry]]);
}

export function registerCompactManager(ctx, api) {
  const words = { ...compactManagerLabelDefaults, ...api.labels };
  const unavailable = words.status_unavailable;
  const settings = { get: () => api.settingsSchema(ctx.settings.get(api.NS)) };
  // The original web settings page is absent; expose all original fields here
  // and suppress its otherwise duplicated generic form.
  ctx.effect(() => ctx.settings.configure({ auto: false }));
  const subscribers = new Set();
  let settingsError = '';
  ctx.effect(() => () => subscribers.clear());
  const read = scope => {
    const session = scope.sessionId ? ctx.sessions.get(scope.sessionId) : undefined;
    const config = settings.get();
    const pressure = session && ctx.tokenMeter.contextPressure(session);
    const events = session?.snapshotEvents() ?? [];
    const request = events.findLast(event => event.type === 'request/context');
    const usage = events.findLast(event => event.type === 'assistant/message' && event.data?.usage);
    const reserved = session?.requestHeader()?.config?.maxTokens;
    const reservedTokensKnown = Number.isSafeInteger(reserved) && reserved >= 0;
    const threshold = api.resolveThreshold(pressure?.contextWindow, reservedTokensKnown ? reserved : 0, config);
    return {
      config, engine: api.chooseFor(config), settingsError,
      execution: { available: Boolean(scope.sessionId), applied: false,
        reason: scope.sessionId ? words.manual : words.no_session },
      context: pressure ? { source: 'host-context', usedTokens: pressure.pressureTokens,
        contextWindow: pressure.contextWindow ?? null } : null,
      threshold: { ...threshold, previewOnly: true, reservedTokensKnown,
        wouldTrigger: pressure && threshold.known ? pressure.pressureTokens >= threshold.thresholdTokens : null },
      events: { source: 'latest-128-received-session-events', count: events.length,
        lastSeq: events.at(-1)?.seq ?? null, request: request?.data ?? null, usage: usage?.data?.usage ?? null },
    };
  };
  const refresh = sessionId => {
    ctx.dshGo.refresh('compact-panel', sessionId ? { sessionId } : {});
    for (const item of subscribers) if (!sessionId || item.scope.sessionId === sessionId) item.publish();
  };
  ctx.on('session/event', session => refresh(session.id));
  ctx.on('settings/document-updated', ns => { if (ns === api.NS) refresh(); });
  const fields = Object.entries(api.FIELDS).map(([key, field]) => {
    const options = key === 'engine' ? api.ENGINES : key === 'mode' ? api.MODES : undefined;
    return { type: options ? 'select' : field.type === 'boolean' ? 'toggle' : field.type === 'number' ? 'number' : 'textField',
      label: words[key], bind: 'data.config.' + key,
      ...(options ? { options: options.map(value => ({ value, label: words['option_' + key + '_' + value] })) } : {}),
      ...Object.fromEntries(['min', 'max', 'step'].filter(name => field.meta[name] !== undefined).map(name => [name, field.meta[name]])) };
  });
  const saveRules = async (_scope, event) => {
    const values = event?.value?.values;
    if (!values || typeof values !== 'object' || Array.isArray(values) || !Object.keys(values).length) throw Error(words.error_empty);
    const patch = {};
    for (const [bind, value] of Object.entries(values)) {
      const key = bind.startsWith('data.config.') ? bind.slice('data.config.'.length) : '';
      if (!Object.hasOwn(api.FIELDS, key) || typeof value !== api.FIELDS[key].type
          || typeof value === 'number' && !Number.isFinite(value)) throw Error(words.error_field.replace('{field}', bind));
      patch[key] = value;
    }
    const next = { ...settings.get(), ...patch };
    if (!api.ENGINES.includes(next.engine) || !api.MODES.includes(next.mode)) throw Error(words.error_engine);
    if ((!next.provider) !== (!next.model) || (!next.fallbackProvider) !== (!next.fallbackModel)) throw Error(words.error_model_pair);
    await ctx.settings.update(api.NS, patch);
    return { toast: words.saved, refresh: true };
  };
  const save = async (scope, event) => {
    try {
      const result = await saveRules(scope, event);
      settingsError = '';
      refresh();
      return result;
    } catch (error) {
      settingsError = error instanceof Error ? error.message : String(error);
      refresh();
      return { toast: Array.from(settingsError).slice(0, 40).join(''), refresh: true };
    }
  };
  api.attachNative({
    on: (...args) => ctx.dshGo.on(...args), refresh: (...args) => ctx.dshGo.refresh(...args),
    panel(id, original) {
      ctx.dshGo.panel(id, {
        ...original,
        view(scope) {
          const view = original.view(scope), report = read(scope), { context, threshold } = report;
          const children = [{ type: 'callout', tone: 'info', text: report.execution.reason }];
          if (settingsError) children.push({ type: 'callout', tone: 'bad', text: settingsError });
          const thresholdReason = { 'no-window': words.threshold_no_window, 'headroom-over-budget': words.threshold_headroom,
            'reserved-over-window': words.threshold_reserved }[threshold.reason] ?? words.threshold_unknown;
          if (context) children.push({ type: 'keyValue', items: [
            [words.context_label, context.usedTokens + ' ' + words.tokens], [words.window_label, context.contextWindow ?? words.unreported],
            [words.preview_label, threshold.known ? threshold.thresholdTokens + ' ' + words.tokens : thresholdReason],
            [words.reserved_label, threshold.reservedTokensKnown ? threshold.reservedTokens + ' ' + words.tokens : words.reserved_unknown],
            [words.events_label, words.events_count.replace('{count}', report.events.count)],
          ] });
          else children.push({ type: 'text', tone: 'muted', text: words.waiting });
          children.push(...view.children, { type: 'collapsible', title: words.rules_title, children: [
            { type: 'form', submit: 'rules-save', submitLabel: words.save, children: fields },
          ] });
          return { ...view, v: 2, children };
        },
        data(scope, emit) {
          let state;
          const publish = () => emit({ ...state, ...read(scope) });
          const off = original.data(scope, value => { state = value; publish(); });
          const item = { scope, publish };
          subscribers.add(item);
          return () => { subscribers.delete(item); off(); };
        },
        actions: { ...original.actions, 'rules-save': save,
          model: scope => scope.sessionId ? { command: 'compact' } : { toast: words.no_session },
        },
      });
    },
  }, { settings, controller: { chooseFor: api.chooseFor }, ctx,
    runCompaction: async ({ signal }) => { signal?.throwIfAborted(); return { kind: 'error', text: unavailable }; } });
  ctx.effect(() => ctx.commands.register({
    name: 'compact-manager', description: words.command_description,
    input: { hint: 'ledger | saviour | auto | status' },
    handler(invocation) {
      const parsed = api.parseCommand(invocation.rawInput);
      if (parsed.op === 'error') return { kind: 'error', text: parsed.text };
      const sessionId = invocation.session?.id;
      if (parsed.op === 'status') return { kind: 'success', text: JSON.stringify(read({ sessionId })) };
      if (!sessionId) return { kind: 'error', text: words.no_session };
      const config = settings.get();
      if (parsed.engine === 'ledger' || parsed.engine !== 'saviour' && (config.replaceDefault || config.engine === 'ledger')) {
        return { kind: 'error', text: unavailable };
      }
      return { command: 'compact' };
    },
  }));
}
