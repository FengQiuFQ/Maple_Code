import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedEntry } from './pinned-entry.mjs';

const digest = 'db361c9f0843a6cc3a2be8fb9c0b5d9b945e0404eb4ccc9c73d70b850ee8140a';

// Keep the release's Go adapter, discovery, quota reader and analytics. Substitute
// only the bootstrap that writes the desktop account and global provider stores.
export async function opencodeLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-opencode-go' || manifest.version !== '0.7.0' ||
      manifest.main !== './lib/index.js' || manifest.exports?.['.']?.default !== manifest.main) return;
  const bytes = await readFile(join(dir, manifest.main)).catch(() => null);
  if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
  const source = bytes.toString('utf8');
  const part = (begin, end) => {
    const start = source.indexOf(begin);
    const stop = source.indexOf(end, start + 1);
    if (start < 0 || stop <= start) throw Error('OpenCode Go section missing: ' + begin);
    return source.slice(start, stop);
  };
  const entry = [
    'import { registerUsage } from ' + JSON.stringify(import.meta.url) + ';',
    part('var Ti=Object.defineProperty', 'function cm(t,e){')
      .replace('ot(n.totals.costMicroCents,o)', '"—"').replace('ot(d.costMicroCents,o)', '"—"')
      .replace('import{ProxyAgent as ba,Socks5ProxyAgent as wa,buildConnector as va}from"undici";', 'let ba,wa,va,Ao;')
      .replace('import{WebSocket as Ao}from"undici";', '')
      .replace('var Ca=Ea(va({timeout:1e4})),Ie=', 'var Ca,Ie='),
    // One local route. Remove the cloud account selector and daily cost.
    'function usageView(R){const T=1;' + part('let E=[{type:"metric",label:R.usageSpend', ',"view"),D=On(')
      .replace('label:R.usageSpend,value:{$:"data.totals.cost"},caption:{$:"data.totals.dailyAvg"}',
        'label:R.usageSpend,value:"—"'),
    `export const Config = { type: 'object', properties: {
      apiKey: { type: 'string', writeOnly: true, format: 'password' },
      transport: { type: 'string', enum: ['http', 'websocket'], default: 'http' },
    } };
    export async function apply(ctx, options) {
      const raw = typeof options.apiKey === 'string' ? options.apiKey.trim() : '';
      let account;
      if (raw) {
        ({ ProxyAgent: ba, Socks5ProxyAgent: wa, buildConnector: va, WebSocket: Ao } = await import('undici'));
        Ca = Ea(va({ timeout: 1e4 }));
        const key = Wo(jn, raw);
        const config = uo({ transport: options.transport,
          accounts: [{ id: 'primary', name: 'Go', apiKeyEnv: jn }] });
        po(config);
        const resolveApiKey = async () => key;
        const changed = () => ctx.emit('llm/models-updated', ue);
        const unavailable = () => ctx.logger.warn('OpenCode Go catalog unavailable');
        const adapter = new mn({ config: () => config, resolveApiKey, onCatalogRefresh: changed, onFallback: unavailable });
        ctx.effect(() => () => adapter.dispose());
        adapter.accountHealth.reconcile(config);
        adapter.accountHealth.publish(jn, adapter.accountHealth.version(jn), { key });
        ctx.llm.registerAdapter([ue], adapter);
        const catalog = adapter.catalogOf(config);
        // A cold network lookup can outlast the host's initial bounded directory read.
        void catalog.snapshot().then(changed).catch(unavailable);
        const quota = new Rn(ctx, {
          baseURL: () => config.baseURL, transport: adapter.transport, resolveApiKey,
          activeRef: () => Ee(config), accountRefs: () => L(config).map(account => account.apiKeyEnv),
          onUsage(ref, credential, baseURL, usage) {
            if (baseURL === oe(config) && adapter.accountHealth.hasKey(ref, credential)) {
              adapter.accountHealth.load.update(ref, usage);
            }
          },
        });
        account = {
          quota: async lang => Ld(await quota.read(), lang, 'Go'),
          refresh: async signal => {
            const result = await catalog.snapshot(true, signal);
            signal.throwIfAborted();
            if (result.failure) throw result.failure;
            await changed();
          },
        };
      }
      registerUsage(ctx, q, { account, ranges:Rr, messages:F, language:V, scopes:xn,`,
    '  event:Ns, totals:Po, day:Sn, aggregate:Cd, csv:Td, validDate:we, chart:tu, summary:nu, format:ee, hitRate:Go,',
    '  rangeLabel:eu, textValue:Ae, boolValue:Pn, view:usageView, noticeStyle:nt, defaultProvider:ue }); }',
  ].join('\n');
  return pinnedEntry(dir, digest, [[source, entry]]);
}

export function registerUsage(ctx, Schema, api) {
  ctx.tools.register({
    name: 'opencode_usage_csv',
    description: 'Aggregate supplied OpenCode Go usage export CSV by model and UTC day. Costs are exact microcents. Does not read files or access the account.',
    parameters: { type: 'object', additionalProperties: false, required: ['csv'], properties: {
      csv: { type: 'string', minLength: 1, maxLength: 65536 },
      range: { type: 'string', enum: api.ranges },
      through: { type: 'string', description: 'Last UTC day, YYYY-MM-DD (defaults to today).' },
    } },
    isConcurrencySafe: () => true,
    execute(args) {
      const { csv, range = '7d', through = api.day(Date.now()) } = args ?? {};
      if (typeof csv !== 'string' || !csv.length || csv.length > 65536 || !api.ranges.includes(range) ||
          !api.validDate(through) || Object.keys(args).some(k => !['csv', 'range', 'through'].includes(k))) {
        throw Error('Invalid OpenCode usage input');
      }
      const rows = api.csv(csv);
      const generatedAt = Date.parse(through + 'T23:59:59.999Z');
      const { totals, byDay, byModel } = api.aggregate({ rows, generatedAt, day: through }, { range, includeDays: true });
      return JSON.stringify({ source: 'supplied-csv', timeZone: 'UTC', range, through, totals, byDay, byModel });
    },
  });
  const settings = ctx.settings.register('opencode-go', Schema.object({
    provider: Schema.string().default(api.defaultProvider),
    showComposerQuota: Schema.boolean().default(true),
  }));
  const events = scope => ctx.sessions.get(scope.sessionId)?.snapshotEvents() ?? [];
  const providers = scope => [...new Set([api.defaultProvider, settings.get().provider,
    ...events(scope).filter(e => e.type === 'request/context').map(e => e.data.provider).filter(Boolean)])];
  const local = (lang, scope) => !scope.sessionId
    ? (lang === 'zh' ? '打开会话查看本机用量' : 'Open a chat to see local usage')
    : (lang === 'zh' ? '最近 128 条会话事件中有完整用量的请求，非云端账单' :
      'Requests with reported token counts in the latest 128 chat events, not a cloud statement');
  const sourceLabel = lang => lang === 'zh' ? '本机统计来源' : 'Local usage source';
  const subscribers = api.scopes(ctx, () => ({ range: '7d' }), sub => sub.emit(sub.read()));
  const data = read => (scope, emit, caps) => subscribers.subscribe({
    scope, emit, read: () => read(scope, api.language(caps?.locale)),
  });
  const report = scope => {
    const { range } = subscribers.stateFor(scope);
    const { provider } = settings.get();
    const now = Date.now();
    const rows = [];
    for (const event of events(scope)) {
      const source = event.data?.message?.source;
      if (event.time > now || (source?.provider !== provider &&
          !(provider === api.defaultProvider && source?.provider === 'plugin-provider:' + provider))) continue;
      // The app may use a local provider id. Only the explicitly selected
      // route is projected to the original plugin's canonical provider id.
      const item = api.event({ ...event, data: { ...event.data, message: {
        source: { ...source, provider: api.defaultProvider },
      } } });
      if (!item?.usage) continue;
      const totals = api.totals();
      totals.requests = 1n;
      for (const field of ['inputTokens', 'outputTokens', 'cacheReadTokens', 'cacheWriteTokens']) {
        totals[field] = BigInt(item.usage[field]);
        totals.tokens += totals[field];
      }
      rows.push({ provider, model: item.model, day: api.day(event.time), totals });
    }
    return api.aggregate({ rows, generatedAt: now, day: api.day(now) }, { range, includeDays: true });
  };
  const usage = (scope, lang) => {
    const r = report(scope), t = r.totals, words = api.messages[lang];
    const format = value => api.format(value, lang);
    return {
      accountLabel: settings.get().provider, range: r.period,
      rangeOptions: api.ranges.map(value => ({ value, label: api.rangeLabel(value, lang) })),
      notice: local(lang, scope), noticeStyle: api.noticeStyle('gray'),
      totals: { tokens: format(t.tokens), requests: format(t.requests), cacheHit: api.hitRate(t).toFixed(1) + '%' },
      chart: api.chart(r.byDay, lang),
      tokenBreakdown: [[words.usageInputOutput, format(t.inputTokens) + ' / ' + format(t.outputTokens)],
        [words.usageCacheReadWrite, format(t.cacheReadTokens) + ' / ' + format(t.cacheWriteTokens)]],
      rows: r.byModel.slice(0, 8).map(m => [m.model, format(m.requests), format(m.tokens), '—']),
      generated: words.usageGenerated,
    };
  };
  const go = ctx.dshGo;
  go.panel('go-usage', {
    view: (scope, caps) => {
      const lang = api.language(caps?.locale);
      return api.view({ ...api.messages[lang], usageAccount: sourceLabel(lang) });
    },
    data: data(usage),
    actions: {
      'usage-range'(scope, event) {
        const range = api.textValue(event, 'value');
        if (!api.ranges.includes(range)) throw Error('Invalid usage range');
        subscribers.stateFor(scope).range = range;
        subscribers.notify(scope);
      },
      'usage-refresh'(scope) { subscribers.notify(scope); return { refresh: true }; },
      'usage-copy'(scope, event) {
        const r = report(scope), lang = api.language(event.locale), words = api.messages[lang];
        if (r.totals.requests === '0') return { toast: words.usageCopyEmpty };
        const text = api.summary(settings.get().provider, r.period, r, lang) + '\n' + local(lang, scope);
        return [{ type: 'copy', text }, { type: 'toast', text: words.usageCopied }];
      },
    },
  });
  const account = (scope, caps) => {
    const lang = api.language(caps?.locale);
    return { v: 2, type: 'stack', accent: 'app', children: [
      ...(api.account ? [{ type: 'actions', items: [
        { label: api.messages[lang].refreshQuota, action: 'quota-refresh' },
        { label: lang === 'zh' ? '刷新模型' : 'Refresh models', action: 'models-refresh' },
      ] }] : [{ type: 'callout', tone: 'info', text: lang === 'zh'
        ? '在插件配置中填写 API Key 后，可查询额度并在聊天中选用模型。'
        : 'Set the API key in plugin settings to check quota and select Go models in chat.' }]),
      { type: 'select', label: sourceLabel(lang), options: { $: 'data.providers' },
        bind: 'data.provider', onChange: 'usage-provider' },
      { type: 'toggle', label: lang === 'zh' ? '显示会话用量条' : 'Show chat usage strip',
        bind: 'data.showComposerQuota', onChange: 'settings-strip' },
      { type: 'actions', items: [{ label: api.messages[lang].usageByModel, action: 'open-usage', icon: 'chart' }] },
    ] };
  };
  const controls = {
    view: account,
    data: data(scope => ({ ...settings.get(), providers: providers(scope).map(value => ({ value, label: value })) })),
    actions: {
      ...(api.account && {
        'quota-refresh': (_scope, event) => {
          const lang = api.language(event.locale);
          return {
            pending: { label: api.messages[lang].refreshQuota, timeoutMs: 15000 },
            result: async () => ({ toast: await api.account.quota(lang) }),
          };
        },
        'models-refresh': (_scope, event) => ({
          pending: { label: api.messages[api.language(event.locale)].usageRefresh, timeoutMs: 20000 },
          result: async signal => { await api.account.refresh(signal); return { refresh: true }; },
        }),
      }),
      async 'usage-provider'(scope, event) {
        const provider = api.textValue(event, 'value');
        if (!providers(scope).includes(provider)) throw Error('Unknown usage provider');
        await settings.update({ provider });
        return { refresh: true };
      },
      async 'settings-strip'(scope, event) {
        const showComposerQuota = api.boolValue(event);
        if (showComposerQuota === undefined) throw Error('Invalid usage strip setting');
        await settings.update({ showComposerQuota });
        return { refresh: true };
      },
      'open-usage': () => ({ open: 'panel:go-usage' }),
    },
  };
  go.panel('go-accounts', controls);
  go.panel('go-console', {
    view: (scope, caps) => {
      const lang = api.language(caps?.locale);
      return { v: 2, type: 'stack', accent: 'app', children: [
        { type: 'metric', label: api.messages[lang].usageTokens, value: { $: 'data.tokens' }, caption: { $: 'data.period' } },
        { type: 'text', text: local(lang, scope), tone: 'muted' },
        { type: 'actions', items: [{ label: sourceLabel(lang), action: 'open-source' },
          { label: api.messages[lang].usageByModel, action: 'open-usage' }] },
      ] };
    },
    data: data((scope, lang) => {
      const r = report(scope);
      return { tokens: api.format(r.totals.tokens, lang), period: api.rangeLabel(r.period, lang) };
    }),
    actions: { 'open-source': () => ({ open: 'panel:go-accounts' }), 'open-usage': controls.actions['open-usage'] },
  });
  go.strip('go-quota', data((scope, lang) => {
    if (!settings.get().showComposerQuota || !scope.sessionId) return { text: null };
    const r = report(scope);
    return { text: 'Go · ' + api.format(r.totals.tokens, lang, true) + ' tokens' };
  }));
  settings.watch(() => subscribers.notify());
  ctx.on('session/event', (session, event) => {
    if (event.type === 'assistant/message') subscribers.notify({ sessionId: session.id });
  });
}
