// Native protocol adapter. Upstream protocol primitives: see NOTICE.md.
import { readFile, realpath, stat } from 'node:fs/promises';
import { extname, relative, isAbsolute } from 'node:path';
import { normalize as normalizeEffects, splitPending } from './native/effects.js';
import { parseBeforeSendBody } from './native/hooks-runtime.js';
import { ID, PROTOCOL, SURFACES } from './native/limits.js';
import { insidePackage, panelTitle } from './native/manifest.js';
import { call, isPlainObject, matchesBackend, normalizeScope, toJson, viewStats, withTimeout } from './native/util.js';

export const COMPONENTS = ['stack', 'row', 'text', 'metric', 'chart', 'compare', 'steps', 'callout', 'options', 'confirm', 'list', 'keyValue', 'progress', 'table', 'actions', 'image', 'textField', 'number', 'stepper', 'toggle', 'slider', 'select', 'segmented', 'chips', 'date', 'time', 'rating', 'form', 'tabs', 'collapsible', 'accordion', 'carousel', 'timeline', 'grid', 'badge', 'tag', 'avatar', 'codeBlock', 'divider', 'spacer', 'emptyState', 'gallery'];
export const FEATURES = ['hooks', 'before-send', 'open-params'];
const NATIVE_SURFACES = [...SURFACES.filter(name => name !== 'canvases'), 'plugin'];
const VIEW_KINDS = { panels: ['panels', 'panel'], 'overview.cards': ['overviewCards', 'overviewCard'], 'composer.docks': ['docks', 'dock'] };
const FEED_KINDS = { ...VIEW_KINDS, 'composer.banner': ['banners', 'banner'], 'composer.strip': ['strips', 'strip'], 'turn.note': ['notes', 'note'], 'drawer.sessionBadge': ['sessionBadges', 'sessionBadge'], 'settings.items': ['settings', 'settings'] };
const CALLBACK_KINDS = { ...VIEW_KINDS, 'composer.banner': ['banners', 'banner'] };
const CONTEXT = { 'composer.actions': ['draft', 'clipboard'], 'composer.tools': ['draft', 'clipboard'], 'composer.commands': ['draft', 'clipboard'], 'message.actions': ['message'], 'diff.actions': ['diff'] };
const ACTION_SURFACES = new Set(['panel', 'overview.cards', 'composer.docks', 'composer.banner', 'message.fences']);
const IMAGE_TYPES = { '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp': 'image/webp', '.gif': 'image/gif' };

export function checkedJson(value, limit, label = 'result') {
  const json = toJson(value);
  if (!json || json.bytes > limit) throw Error(`${label} must be JSON within ${limit} bytes`);
  return json.value;
}

export async function bounded(fn, signal, ms) {
  signal?.throwIfAborted();
  const controller = new AbortController();
  const abort = () => controller.abort(signal?.reason);
  signal?.addEventListener('abort', abort, { once: true });
  let onAbort, completed = false;
  try {
    const result = await withTimeout(Promise.race([
      Promise.resolve().then(() => fn(controller.signal)),
      new Promise((_, reject) => {
        onAbort = () => reject(controller.signal.reason ?? Error('Request cancelled'));
        controller.signal.addEventListener('abort', onAbort, { once: true });
      }),
    ]), ms);
    completed = true;
    return result;
  } finally {
    signal?.removeEventListener('abort', abort);
    controller.signal.removeEventListener('abort', onAbort);
    if (!completed) controller.abort();
  }
}

export class NativeAdapter {
  constructor(core, pkg, options = {}) {
    this.core = core;
    this.pkg = pkg;
    this.options = options;
  }

  caps(params = {}) {
    const versions = params.v === undefined ? [1] : Array.isArray(params.v) ? params.v : [params.v];
    if (!versions.includes(PROTOCOL)) throw Error(`Unsupported protocol version: ${versions.join(',')}`);
    const { app = '2.3.3', locale = 'zh-Hans' } = { ...this.options, ...params };
    const surfaces = (params.surfaces ?? this.options.surfaces ?? NATIVE_SURFACES).filter(name => NATIVE_SURFACES.includes(name));
    const components = (params.components ?? this.options.components ?? COMPONENTS).filter(name => COMPONENTS.includes(name));
    const available = [...FEATURES, ...(this.picker?.features ?? []), ...(this.micro?.features ?? []), ...(this.attachments?.features ?? [])];
    const features = (params.features ?? this.options.features ?? available).filter(f => available.includes(f));
    return { versions, app, locale, surfaces, components, features,
      key: JSON.stringify([versions, app, locale, surfaces, components, features]),
      forPlugin: () => ({ protocol: 1, app, locale, surfaces: [...surfaces], components: [...components], features: [...features] }),
    };
  }

  scope(params) {
    const scope = normalizeScope(params.scope ?? {});
    if (!scope) throw Error('Invalid plugin scope');
    return scope;
  }

  record(params = {}) {
    if (params.pkg !== undefined && params.pkg !== this.pkg) throw Error('Package does not match this process');
    const rec = this.core.plugin(this.pkg);
    if (!rec) throw Error('Plugin declares no native manifest');
    const state = this.core.stateOf(rec, this.caps(params));
    if (state !== 'ok') throw Error(`Native plugin is ${state}`);
    return rec;
  }

  current(rec, kind, id, registration) {
    const now = this.core.plugin(this.pkg);
    return now && this.core.stateOf(now) === 'ok' && now.uid === rec.uid && now.stamp === rec.stamp
      && (!registration || this.core.registration(this.pkg, kind, id)?.token === registration.token);
  }

  row(params = {}) {
    return this.core.contributions(this.caps(params)).plugins.find(row => row.pkg === this.pkg) ?? {};
  }

  target(params, kinds) {
    if (!ID.test(params.id)) throw Error('Invalid contribution id');
    const rec = this.record(params);
    const surface = params.id === 'settings.items' ? 'settings.items' : rec.parsed.ids.get(params.id);
    const kind = kinds[surface];
    const item = rec.parsed.items[surface]?.find(item => item.id === params.id);
    if (!kind || (surface !== 'settings.items' && !item)) throw Error(`No supported contribution ${params.id}`);
    const scope = this.scope(params);
    if (item && !matchesBackend(item.backends, scope.scope.backend)) throw Error('Contribution does not support this backend');
    if (['turn.note', 'composer.banner'].includes(surface) && !scope.scope.sessionId) throw Error('Contribution requires a session');
    if (['settings.items', 'drawer.sessionBadge'].includes(surface) && scope.key !== '{}') throw Error('Contribution requires global scope');
    return { rec, surface, item, scope, regKind: kind[0], feedKind: kind[1] };
  }

  async feed(params) {
    const { scope, feedKind, regKind } = this.target(params, FEED_KINDS);
    if (!this.core.registration(this.pkg, regKind, params.id)) throw Error(`No data handler for ${params.id}`);
    let feed = this.core.feed(this.pkg, params.id, feedKind, scope, this.caps(params).locale);
    if (!feed) throw Error('Plugin feed limit reached');
    // A polling consumer has no websocket on which to receive the upstream
    // stale notification. Retire that snapshot and re-run its real data source.
    if (feed.mapleStale) {
      feed.stop();
      feed = this.core.feed(this.pkg, params.id, feedKind, scope, this.caps(params).locale);
    }
    if (!feed.mapleNotifyStale) {
      feed.mapleNotifyStale = feed.notifyStale.bind(feed);
      feed.notifyStale = () => { feed.mapleStale = true; feed.mapleNotifyStale(); };
    }
    feed.pin();
    try { await feed.waitFirst(this.core.limits.firstDataWaitMs); }
    finally { feed.unpin(); }
    if (!feed.checkCurrent()) throw Error('Plugin feed expired');
    return { data: feed.data ?? null, rev: feed.rev, live: !feed.stopped };
  }

  async view(params, signal) {
    const { rec, item, scope, regKind } = this.target(params, VIEW_KINDS);
    const caps = this.caps(params);
    const reg = this.core.registration(this.pkg, regKind, params.id);
    let view;
    try {
      if (reg) view = typeof reg.def.view === 'function'
        ? await bounded(s => call(reg.def.view, { ...scope.scope }, { ...caps.forPlugin(), signal: s }), signal, this.core.limits.viewTimeoutMs)
        : reg.def.view;
      else if (item.viewFile) {
        const st = await stat(item.viewFile);
        if (!st.isFile() || st.size > this.core.limits.viewBytes) throw Error('Static view is too large');
        view = JSON.parse(await readFile(item.viewFile, 'utf8'));
      } else throw Error(`No view handler for ${params.id}`);
      if (!this.current(rec, regKind, params.id, reg)) throw Error('Plugin view expired');
      const value = checkedJson(view, this.core.limits.viewBytes, 'View');
      if (!isPlainObject(value)) throw Error('View must be an object');
      const stats = { bytes: Buffer.byteLength(JSON.stringify(value)), ...viewStats(value) };
      if (stats.nodes > this.core.limits.viewNodes || stats.depth > this.core.limits.viewDepth) throw Error('View node or depth limit exceeded');
      const live = typeof reg?.def.data === 'function' ? await this.feed(params) : { data: null, rev: null, live: false };
      this.core.success(this.pkg);
      return { v: 1, pkg: this.pkg, id: params.id, title: panelTitle(item, caps.locale, this.core.limits.textChars.panelTitle), view: value, ...live, stats, issues: [] };
    } catch (error) {
      if (!signal?.aborted) this.core.violation(this.pkg, error?.timeout ? 'timeout' : 'invalid-view', String(error.message));
      throw error;
    }
  }

  async invoke(raw, signal) {
    const params = { ...raw, surface: raw.surface === 'panels' ? 'panel' : raw.surface };
    if (params.v !== undefined && params.v !== 1) throw Error('Unsupported protocol version');
    checkedJson(params, this.core.limits.invokeBytes, 'Invocation');
    const rec = this.record(params);
    let scope = this.scope(params);
    const surface = params.surface === 'panel' ? 'panels' : params.surface;
    if (surface === 'composer.banner' && !scope.scope.sessionId) throw Error('Contribution requires a session');
    const item = rec.parsed.items[surface]?.find(item => item.id === params.id);
    if (!item) throw Error(`No declared ${surface} contribution ${params.id}`);
    if (!matchesBackend(item.backends, scope.scope.backend)) throw Error('Contribution does not support this backend');
    const caps = this.caps(params);
    if (!(item.requires ?? []).every(feature => caps.features.includes(feature))) throw Error('Action requires unsupported host capabilities');
    const promptResult = params.promptId !== undefined;
    if (params.action !== undefined && ((!ACTION_SURFACES.has(params.surface) && !promptResult) || typeof params.action !== 'string' || !/^.{1,64}$/u.test(params.action))) throw Error('Invalid action for this contribution');
    if (params.value !== undefined) {
      if (!ACTION_SURFACES.has(params.surface) && !['settings.items', 'composer.commands'].includes(params.surface) && !promptResult) throw Error('This contribution does not accept a value');
      checkedJson(params.value, this.core.limits.invokeValueBytes, 'Action value');
    }
    const viewKind = CALLBACK_KINDS[surface]?.[0];
    const viewReg = viewKind ? this.core.registration(this.pkg, viewKind, params.id) : undefined;
    const fallback = this.core.registration(this.pkg, 'handlers', params.id);
    let handler = params.action && Object.hasOwn(viewReg?.def.actions ?? {}, params.action) ? viewReg : fallback;
    let kind = handler === viewReg ? viewKind : 'handlers';
    let fn = handler === viewReg ? viewReg?.def.actions?.[params.action] : handler?.def;
    let eventValue = params.value, locale = caps.locale;
    let captured;
    if (promptResult) {
      if (!this.picker) throw Error('Prompt continuation is unsupported');
      const consumed = this.picker.consume(params.promptId, { ...params, pkg: this.pkg });
      fn = consumed.fn;
      kind = consumed.kind;
      handler = { token: consumed.token };
      scope = consumed.scope;
      locale = consumed.locale;
      eventValue = consumed.value;
    } else if (handler && this.picker) {
      captured = this.picker.capture(rec, { kind, registration: handler, viewReg: viewReg ? { kind: viewKind, ...viewReg } : undefined, panel: params.surface === 'panel' ? viewReg : undefined, handler: fallback });
    }
    if (item.effect) return { v: 1, ...this.effects(item.effect, rec, params, scope) };
    if (typeof fn !== 'function') throw Error(`No handler for ${params.id}${params.action ? '/' + params.action : ''}`);
    const release = this.core.admitInvoke(this.pkg);
    if (!release) throw Error('Plugin invocation rate limit reached');
    try {
      const arg = { ...scope.scope };
      for (const key of CONTEXT[params.surface] ?? []) {
        if (!rec.parsed.wants.includes(key) || params.context?.[key] === undefined) continue;
        if (typeof params.context[key] !== 'string' || Buffer.byteLength(params.context[key]) > this.core.limits.contextFieldBytes) throw Error(`Invalid context.${key}`);
        arg[key] = params.context[key];
      }
      let result = await bounded(s => call(fn, arg, { surface: params.surface, id: params.id, locale, action: params.action, value: eventValue, signal: s }), signal, this.core.limits.handlerTimeoutMs);
      const deferred = splitPending(result);
      if (deferred) {
        if (!deferred.ok) throw Error(deferred.issues.map(issue => issue.message).join('; '));
        result = await bounded(s => typeof deferred.work === 'function' ? deferred.work(s) : deferred.work, signal, deferred.timeoutMs);
      }
      signal?.throwIfAborted();
      if (!this.current(rec, kind, params.id, handler)) throw Error('Plugin invocation expired');
      const norm = this.effects(result, rec, params, scope, deferred !== undefined);
      if (this.micro) norm.effects = this.micro.bind(norm.effects, rec, scope, locale, norm.issues);
      if (this.picker) norm.effects = this.picker.bind(norm.effects, rec, scope, locale, { ...params, pkg: this.pkg }, norm.issues, captured);
      if (norm.violation) this.core.violation(this.pkg, 'bad-effect', norm.issues.map(issue => issue.message).join('; '));
      else this.core.success(this.pkg);
      return { v: 1, effects: norm.effects, issues: norm.issues, ...(deferred ? { deferred: true } : {}) };
    } catch (error) {
      if (!signal?.aborted) this.core.violation(this.pkg, error?.timeout ? 'timeout' : 'plugin-error', error.message);
      throw error;
    } finally { release(); }
  }

  effects(result, rec, params, scope, deferred = false) {
    const norm = normalizeEffects(result, {
      panels: new Set(Object.keys(VIEW_KINDS).flatMap(key => (rec.parsed.items[key] ?? []).map(item => item.id))),
      canvases: new Set((rec.parsed.items.canvases ?? []).map(item => item.id)),
      canvasFallbacks: new Map((rec.parsed.items.canvases ?? []).filter(item => item.fallbackPanel).map(item => [item.id, item.fallbackPanel])),
      source: ACTION_SURFACES.has(params.surface) ? params.id : undefined,
      capabilities: { declared: rec.parsed.capabilities ?? [], features: this.caps(params).features,
        media: (rec.parsed.items.media ?? []).map(item => item.id), overlays: (rec.parsed.items.overlays ?? []).map(item => item.id) },
      userGesture: params.userGesture === true,
      deferred,
      promptResult: params.promptId !== undefined,
    });
    if (this.attachments) norm.effects = this.attachments.bind(norm.effects, rec, norm.issues);
    for (const effect of norm.effects) {
      if (effect.type === 'patch') this.core.patchFeed(this.pkg, effect.id, scope, effect.data);
      // An action can change the item to edit before reopening a cached panel.
      // Retain explicit patches; otherwise request a new snapshot in just this scope.
      const opened = effect.type === 'open' && effect.page.startsWith('panel:') &&
        (params.surface === 'panel' || params.surface?.startsWith('composer.'))
        ? effect.page.slice(6) : null;
      if (effect.type === 'refresh' || (opened && !norm.effects.some(e => e.type === 'patch' && e.id === opened))) {
        const service = Object.assign(Object.create(this.core.service), { ctx: this.core.ctx.pluginContext });
        service.refresh(opened ?? effect.id, scope.scope);
      }
    }
    return norm;
  }

  async beforeSend(params) {
    const parsed = parseBeforeSendBody({ v: 1, plugins: [this.pkg], text: params.text, scope: params.scope ?? (params.sessionId ? { sessionId: params.sessionId } : {}), locale: params.locale ?? this.options.locale ?? 'zh-Hans', attachments: params.attachments }, this.core.limits);
    if (parsed.error) throw Error(parsed.error);
    return this.core.hooks.runBeforeSend(parsed);
  }

  readAttachment(params) {
    const rec = this.record(params);
    if (!this.attachments || !this.caps(params).features.includes('attach') || !rec.parsed.capabilities?.includes('attach')) throw Error('Attachments are not supported');
    return this.attachments.read(params, rec);
  }

  async asset(params) {
    const rec = this.record();
    const path = params.path;
    if (typeof path !== 'string' || !rec.parsed.assetsDir) throw Error('No declared asset directory');
    const mime = IMAGE_TYPES[extname(path).toLowerCase()];
    if (!mime) throw Error('Unsupported plugin asset type');
    const candidate = insidePackage(rec.parsed.assetsDir, path);
    if (!candidate) throw Error('Invalid plugin asset path');
    const [dir, file] = await Promise.all([realpath(rec.parsed.assetsDir), realpath(candidate)]);
    const rel = relative(dir, file);
    if (!rel || rel.startsWith('..') || isAbsolute(rel)) throw Error('Invalid plugin asset path');
    const info = await stat(file);
    if (!info.isFile() || info.size > this.core.limits.assetBytes) throw Error('Plugin asset exceeds limit');
    const data = await readFile(file);
    if (data.length > this.core.limits.assetBytes) throw Error('Plugin asset exceeds limit');
    return { data: data.toString('base64'), mime };
  }
}
