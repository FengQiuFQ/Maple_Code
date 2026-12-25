// Declarative message-fence adapter; upstream protocol primitives: see NOTICE.md.
import { createHash } from 'node:crypto';
import { bounded, checkedJson } from './native-adapter.mjs';
import { FENCE_LANGUAGE, RESERVED_FENCE_LANGUAGES } from './native/limits.js';
import { call, isPlainObject, viewStats, withoutNulls } from './native/util.js';

const states = new WeakMap();

/** Runs only a declared custom-language renderer, never a generic code block. */
export async function renderFence(adapter, params, signal) {
  checkedJson(params, 32768, 'Fence request');
  if (params.v !== 1) throw Error('Unsupported fence protocol version');
  if (params.pkg !== adapter.pkg) throw Error('Package does not match this process');
  if (typeof params.language !== 'string' || !FENCE_LANGUAGE.test(params.language) || RESERVED_FENCE_LANGUAGES.has(params.language)) throw Error('Invalid or reserved fence language');
  const limits = adapter.core.limits;
  if (typeof params.content !== 'string' || Buffer.byteLength(params.content) > limits.fenceContentBytes) throw Error('Fence content exceeds limit');
  const { rec, item, scope } = adapter.target(params, { 'message.fences': ['fences', 'fence'] });
  const caps = adapter.caps(params);
  if (!caps.surfaces.includes('message.fences') || !(item.requires ?? []).every(feature => caps.features.includes(feature))) throw Error('Fence requires unsupported host capabilities');
  if (!item.languages.includes(params.language)) throw Error('Fence does not declare this language');
  const reg = adapter.core.registration(adapter.pkg, 'fences', params.id);
  if (!reg) throw Error('Fence handler is unavailable');
  const current = () => adapter.current(rec, 'fences', params.id, reg);
  const requireCurrent = () => { if (!current()) throw Error('Fence registration expired'); };
  let state = states.get(adapter);
  if (!state) { state = { cache: new Map(), pending: new Map() }; states.set(adapter, state); }
  const hash = createHash('sha256').update(params.content).digest('hex');
  const key = JSON.stringify([rec.uid, rec.stamp, params.id, params.language, caps.locale, scope.key, hash]);
  if (params.refresh === true) state.cache.delete(key);
  const cached = state.cache.get(key);
  if (cached?.token === reg.token && current()) {
    state.cache.delete(key);
    state.cache.set(key, cached);
    return checkedJson(cached.value, limits.fenceBytes + limits.dataBytes + 4096, 'Fence response');
  }
  const pending = state.pending.get(key);
  if (pending?.token === reg.token) return pending.promise;
  if (state.pending.size >= 8) throw Error('Fence request limit reached');
  const task = (async () => {
    try {
      const result = await bounded(s => call(reg.def,
        { language: params.language, content: params.content }, { ...scope.scope },
        { surface: 'message.fences', id: params.id, locale: caps.locale, signal: s }), signal, limits.fenceTimeoutMs);
      requireCurrent();
      const rawView = isPlainObject(result) && isPlainObject(result.view) ? result.view : result;
      const view = checkedJson(rawView, limits.fenceBytes, 'Fence view');
      if (!isPlainObject(view)) throw Error('Fence view must be an object');
      let data = null;
      if (isPlainObject(result) && result.view !== undefined && result.data !== undefined && result.data !== null) {
        if (!isPlainObject(result.data)) throw Error('Fence data must be an object');
        data = withoutNulls(checkedJson(result.data, limits.dataBytes, 'Fence data'));
      }
      const stats = { bytes: Buffer.byteLength(JSON.stringify(view)), ...viewStats(view) };
      const issues = [];
      if (stats.nodes > limits.fenceNodes || stats.depth > limits.fenceDepth) issues.push({
        path: `/runtime/${params.id}`, code: 'too-many', severity: 'warn',
        message: `Fence view exceeds ${limits.fenceNodes} nodes or depth ${limits.fenceDepth}`,
      });
      const value = checkedJson({ v: 1, pkg: adapter.pkg, id: params.id, view, data, rev: null, live: false, stats, issues }, limits.fenceBytes + limits.dataBytes + 4096, 'Fence response');
      requireCurrent();
      adapter.core.success(adapter.pkg);
      state.cache.delete(key);
      state.cache.set(key, { token: reg.token, value });
      while (state.cache.size > limits.fenceCacheEntries) state.cache.delete(state.cache.keys().next().value);
      return value;
    } catch (error) {
      if (!signal?.aborted && current()) adapter.core.violation(adapter.pkg, error?.timeout ? 'timeout' : 'invalid-view', `fence(${params.id}): ${String(error?.message ?? error)}`);
      throw error?.timeout ? Error('Fence renderer timed out') : error;
    } finally {
      if (state.pending.get(key)?.token === reg.token) state.pending.delete(key);
    }
  })();
  state.pending.set(key, { token: reg.token, promise: task });
  return task;
}
