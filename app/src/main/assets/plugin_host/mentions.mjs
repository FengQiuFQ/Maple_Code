// composer.mentions adapter. Protocol and sanitizers follow native/routes.js; see NOTICE.md.
import { ICON, MENTION_PREFIX, PROTOCOL } from './native/limits.js';
import { call, chars, cleanBlock, cleanLine, errorText, isPlainObject, LOCALE, matchesBackend, truncateChars, utf8Bytes } from './native/util.js';
import { bounded } from './native-adapter.mjs';

const buckets = new WeakMap();

/** Query registered sources without exposing any surrounding composer text. */
export async function queryMentions(core, adapter, params, signal) {
  if (params.v !== PROTOCOL) throw Error('Unsupported mention protocol version');
  if (typeof params.query !== 'string' || chars(params.query) > 128) throw Error('Mention query exceeds 128 characters');
  if (params.prefix !== undefined && params.prefix !== '' && (typeof params.prefix !== 'string' || !MENTION_PREFIX.test(params.prefix))) throw Error('Invalid mention prefix');
  const rec = adapter.record(params);
  const scope = adapter.scope(params);
  if (!scope.scope.sessionId) throw Error('Mention queries require a session');
  const caps = adapter.caps(params);
  const locale = typeof params.locale === 'string' && params.locale.length <= 35 && LOCALE.test(params.locale) ? params.locale : '';
  const L = core.limits;
  const now = performance.now();
  const bucket = buckets.get(core) ?? { tokens: L.mentionBurst, at: now };
  bucket.tokens = Math.min(L.mentionBurst, bucket.tokens + (now - bucket.at) / 1000 * L.mentionPerSecond);
  bucket.at = now;
  buckets.set(core, bucket);
  if (bucket.tokens < 1) throw Error('Too many mention queries');
  bucket.tokens -= 1;
  signal?.throwIfAborted();

  const sources = (rec.parsed.items['composer.mentions'] ?? []).flatMap(item => {
    if (!caps.surfaces.includes('composer.mentions') || params.prefix && item.prefix !== params.prefix ||
      !matchesBackend(item.backends, scope.scope.backend) || (item.requires ?? []).some(feature => !caps.features.includes(feature))) return [];
    const reg = core.registration(rec.pkg, 'mentions', item.id);
    return reg ? [{ item, reg }] : [];
  });
  const timedOut = new Set(), issues = [];
  const perSource = await Promise.all(sources.map(async ({ item, reg }) => {
    let raw;
    try {
      raw = await bounded(s => call(reg.def, params.query, { ...scope.scope }, {
        surface: 'composer.mentions', id: item.id, prefix: item.prefix, locale, signal: s,
      }), signal, L.mentionTimeoutMs);
    } catch (error) {
      if (signal?.aborted) throw error;
      if (adapter.current(rec, 'mentions', item.id, reg)) {
        if (error?.timeout) timedOut.add(rec.pkg);
        else issues.push({ id: item.id, message: errorText(error) });
        core.violation(rec.pkg, error?.timeout ? 'timeout' : 'plugin-error', `mention(${item.id}): ${errorText(error)}`);
      }
      return [];
    }
    signal?.throwIfAborted();
    if (!adapter.current(rec, 'mentions', item.id, reg)) return [];
    if (!Array.isArray(raw)) {
      const message = `mention(${item.id}) did not return an array`;
      core.violation(rec.pkg, 'bad-data', message);
      issues.push({ id: item.id, message });
      return [];
    }
    const rows = [];
    for (const entry of raw.slice(0, L.mentionItemsPerSource)) {
      if (!isPlainObject(entry) || typeof entry.label !== 'string' || typeof entry.insertText !== 'string') continue;
      const label = cleanLine(entry.label), insertText = cleanBlock(entry.insertText);
      if (!label || !insertText || chars(insertText) > L.mentionInsertChars) continue;
      const row = { pkg: rec.pkg, id: item.id, prefix: item.prefix,
        label: truncateChars(label, L.textChars.mentionItemLabel), insertText };
      if (typeof entry.detail === 'string' && cleanLine(entry.detail)) row.detail = truncateChars(cleanLine(entry.detail), L.textChars.mentionDetail);
      if (typeof entry.icon === 'string' && ICON.test(entry.icon)) row.icon = entry.icon;
      rows.push(row);
    }
    core.success(rec.pkg);
    return rows;
  }));
  signal?.throwIfAborted();
  const result = { v: PROTOCOL, items: [], ...(timedOut.size ? { timedOut: [...timedOut] } : {}), ...(issues.length ? { issues } : {}) };
  let bytes = utf8Bytes(JSON.stringify(result));
  outer: for (const rows of perSource) for (const row of rows) {
    const size = utf8Bytes(JSON.stringify(row)) + (result.items.length ? 1 : 0);
    if (bytes + size > L.mentionResponseBytes) break outer;
    bytes += size;
    result.items.push(row);
  }
  return result;
}
