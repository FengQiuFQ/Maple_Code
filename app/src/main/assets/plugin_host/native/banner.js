// Maple extension for the market's composer.banner feed; not part of dsh-Go v2.3.3.
import { ICON, ID, LIMITS, TONES } from './limits.js';
import { chars, isPlainObject, toJson, truncateChars } from './util.js';

/** Banner data -> {text, note?, icon?, tone?, actions} | null, or undefined if malformed. */
export function sanitizeBanner(data, handlers = {}) {
  if (data === null || data === undefined) return null;
  if (!isPlainObject(data)) return undefined;
  const json = toJson(data);
  if (!json || json.bytes > LIMITS.dataBytes) return undefined;
  if (typeof data.text !== 'string' || (data.note !== undefined && typeof data.note !== 'string')) return undefined;
  if (data.actions !== undefined && !Array.isArray(data.actions)) return undefined;
  const trim = (value, max) => chars(value.trim()) > max ? truncateChars(value.trim(), max) : value.trim();
  const text = trim(data.text, LIMITS.textChars.bannerText);
  if (!text) return null;
  const out = { text, actions: [] };
  if (data.note?.trim()) out.note = trim(data.note, LIMITS.textChars.bannerNote);
  if (typeof data.icon === 'string' && ICON.test(data.icon)) out.icon = data.icon;
  if (TONES.includes(data.tone)) out.tone = data.tone;
  const seen = new Set();
  for (const action of data.actions ?? []) {
    if (!isPlainObject(action) || typeof action.id !== 'string' || !ID.test(action.id) || typeof action.label !== 'string') return undefined;
    if (!Object.hasOwn(handlers, action.id) || typeof handlers[action.id] !== 'function' || seen.has(action.id)) continue;
    const label = trim(action.label, LIMITS.textChars.bannerAction);
    if (!label || out.actions.length >= LIMITS.bannerActions) continue;
    seen.add(action.id);
    out.actions.push({ id: action.id, label });
  }
  return out;
}
