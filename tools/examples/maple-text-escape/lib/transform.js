import { readFileSync } from 'node:fs';

const entities = JSON.parse(readFileSync(new URL('./html-entities.json', import.meta.url), 'utf8'));
const escaped = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
export const operations = ['json-encode', 'json-decode', 'html-encode', 'html-decode', 'url-encode', 'url-decode'];
export const changesText = text => /[\u0000-\u0008\u000b-\u001f\u007f]/u.test(text);

function decodeHtml(text) {
  return text.replace(/&(#(?:[xX][0-9a-fA-F]+|[0-9]+)|[A-Za-z][A-Za-z0-9]+);/g, (whole, name) => {
    if (!name.startsWith('#')) return Object.hasOwn(entities.named, name) ? entities.named[name] : whole;
    const hex = /^#[xX]/.test(name);
    const point = Number.parseInt(name.slice(hex ? 2 : 1), hex ? 16 : 10);
    if (point === 0 || point > 0x10ffff || point >= 0xd800 && point <= 0xdfff) throw Error('htmlInvalid');
    return entities.numeric[point] ?? String.fromCodePoint(point);
  });
}

export function transform(operation, text) {
  let result;
  switch (operation) {
    case 'json-encode': result = JSON.stringify(text); break;
    case 'json-decode': {
      try { result = JSON.parse(text); } catch { throw Error('jsonInvalid'); }
      if (typeof result !== 'string') throw Error('jsonExpectedString');
      break;
    }
    case 'html-encode': result = text.replace(/[&<>"']/g, value => escaped[value]); break;
    case 'html-decode': result = decodeHtml(text); break;
    case 'url-encode':
    case 'url-decode':
      try { result = operation === 'url-encode' ? encodeURIComponent(text) : decodeURIComponent(text); }
      catch { throw Error('urlInvalid'); }
      break;
    default: throw Error('unknownOperation');
  }
  // Native text effects normalize CR and remove other controls. Keep the source on error.
  if (changesText(result)) throw Error('outputControl');
  return result;
}
