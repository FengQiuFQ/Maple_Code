import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { Script, createContext } from 'node:vm';
import { pinnedEntry } from './pinned-entry.mjs';

const indexDigest = '90f64fee85490b4c90d70b88fb171a03b403058517e8261187f0ec41f5b91df7';
const clientDigest = 'fd1bb635f06439a740ec634ed2813bc19c17b9c04f065769b3b90c0d31fe60ba';
const checked = new WeakMap();
let activeOriginal;
const keys = ['shen_zhe_day_v1', 'shen_zhe_day_v1_stats', 'story_ch'];
const hash = value => createHash('sha256').update(value).digest('hex');
const text = html => String(html).replace(/<br\s*\/?\s*>|<\/p>|<\/div>|<\/h4>/gi, '\n')
  .replace(/<[^>]*>/g, '').replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/\n{3,}/g, '\n\n').trim();

export async function shenceLoadHook(dir, manifest) {
  if (manifest.name !== '@twilightrain/dsh-shence' || manifest.version !== '0.1.0'
      || manifest.main !== './lib/index.js' || manifest.exports?.['.'] !== './lib/index.js'
      || manifest.exports?.['./client'] !== './lib/client.js') return;
  const [index, client] = await Promise.all(['index', 'client'].map(name => readFile(join(dir, 'lib', name + '.js'))));
  if (hash(index) !== indexDigest || hash(client) !== clientDigest) return;
  const encoded = client.toString().match(/const GAME_HTML_B64 = "([A-Za-z0-9+/=]+)";/)?.[1];
  const html = encoded && Buffer.from(encoded, 'base64').toString('utf8');
  const script = html?.match(/<script>([\s\S]*?)<\/script>/)?.[1];
  if (!script || hash(Buffer.from(html)) !== '09426518aa07d644fa536c71e6bd60d29ccd00f6bbeb358efbc8a29b0ae7e72f') return;
  activeOriginal = { html, script, title: client.toString().match(/const PANEL_LABEL = "([^"]+)";/)?.[1] };
  checked.set(manifest, activeOriginal);
  return pinnedEntry(dir, indexDigest, [["export function apply() {}",
    `import { mountShence } from ${JSON.stringify(import.meta.url)};\nexport function apply(ctx) { return mountShence(ctx); }`]]);
}

export function shenceContributions(manifest, labels) {
  const original = checked.get(manifest);
  if (!original) return;
  const fromElement = id => text(original.html.match(new RegExp('id="' + id + '"[^>]*>([^<]*)'))?.[1] ?? '');
  original.labels = labels ?? { title: original.title, previous: fromElement('st-prev'), next: fromElement('st-next') };
  // This exact release owns one browser panel. Only its text and existing
  // event handlers are projected; neither HTML nor scripts reach the app.
  return { panels: [{ id: 'dsh-shence', title: original.labels.title, icon: 'book-open' }] };
}

// The pinned entry is the only caller. A manifest-bound original is selected
// during package loading; no RPC accepts code, a path, or a DOM operation.
export function mountShence(ctx) {
  const original = activeOriginal;
  if (!original?.labels) throw Error('Game labels are missing');
  return ctx.inject(['dshGo'], async ctx => {
    const store = ctx.dshGo.storage;
    const values = Object.create(null);
    for (const key of keys) {
      const value = await store.get(key);
      if (typeof value === 'string') values[key] = value;
    }
    const elements = new Map();
    function element(id) {
      if (id !== undefined && elements.has(id)) return elements.get(id);
      let content = '', children = [];
      const classes = new Set();
      const node = { style: {}, disabled: false, onclick: undefined,
        classList: { add: value => classes.add(value), remove: value => classes.delete(value), contains: value => classes.has(value) },
        get children() { return children; }, get firstChild() { return children[0] ?? element(id + '-inner'); },
        get innerHTML() { return content + children.map(child => child.innerHTML).join(''); },
        set innerHTML(value) { content = String(value); children = []; },
        get textContent() { return text(this.innerHTML); }, set textContent(value) { this.innerHTML = value; },
        appendChild(child) { children.push(child); }, removeChild(child) { children.splice(children.indexOf(child), 1); },
      };
      if (id !== undefined) elements.set(id, node);
      return node;
    }
    for (const match of original.html.matchAll(/<([a-z0-9]+)\b[^>]*\bid="([^"]+)"[^>]*>([^<]*)/gi)) {
      element(match[2]).textContent = match[3];
    }
    element('pb3').style.display = element('pb4').style.display = 'none';
    const document = { body: element('body'), getElementById: element,
      querySelector: element, createElement: () => element() };
    const localStorage = { getItem: key => values[key] ?? null,
      setItem(key, value) { if (!keys.includes(key)) throw Error('Unknown game storage key'); values[key] = String(value); },
      removeItem(key) { if (!keys.includes(key)) throw Error('Unknown game storage key'); delete values[key]; } };
    const vm = createContext({ document, localStorage, window: Object.freeze({}) },
      { codeGeneration: { strings: false, wasm: false } });
    // Audio is absent; all simulation, random tables and original handlers
    // execute from the exact package script. There is no browser or network API.
    new Script(original.script).runInContext(vm, { timeout: 1000 });
    const buttons = ['b1', 'b30', 'b360', 'bJoke', 'bEv', 'achi', 'stampBtn', 'zhuChip', 'statsToggle'];
    let page = 0;
    const pageSize = 4000;
    const visible = id => {
      if (id.startsWith('st-')) return element('story').classList.contains('on') && !element(id).disabled;
      if (['pb2', 'pb3', 'pb4'].includes(id)) return !element('story').classList.contains('on')
        && element('pop').classList.contains('on') && element(id).style.display !== 'none';
      return !element('story').classList.contains('on') && !element('pop').classList.contains('on') && buttons.includes(id);
    };
    const body = () => {
      if (element('story').classList.contains('on')) return ['st-title', 'st-src', 'st-idx', 'st-body'].map(id => element(id).textContent).join('\n');
      if (element('pop').classList.contains('on')) return ['pt', 'pb'].map(id => element(id).textContent).join('\n');
      return ['date', 'life', 'achi', 'stats', element('body').classList.contains('raw-on') ? 'rawpane' : 'log']
        .map(id => element(id).textContent).join('\n');
    };
    const controls = () => element('story').classList.contains('on') ? ['st-prev', 'st-next', 'st-exit']
      : element('pop').classList.contains('on') ? ['pb2', 'pb3', 'pb4'] : buttons;
    const actions = Object.fromEntries([...buttons, 'st-prev', 'st-next', 'st-exit', 'pb2', 'pb3', 'pb4'].map(id => [id, async () => {
      if (!visible(id)) throw Error('Game action is not visible');
      vm.mapleButton = id;
      new Script('document.getElementById(mapleButton).onclick()').runInContext(vm, { timeout: 1000 });
      delete vm.mapleButton;
      for (const key of keys) {
        if (Object.hasOwn(values, key)) await store.set(key, values[key]);
        else await store.delete(key);
      }
      page = 0;
      return { refresh: true };
    }]));
    actions.previous = () => { page = Math.max(0, page - 1); return { refresh: true }; };
    actions.next = () => { page = Math.min(Math.ceil(body().length / pageSize) - 1, page + 1); return { refresh: true }; };
    ctx.dshGo.panel('dsh-shence', {
      view() {
        const content = body();
        const pages = Math.max(1, Math.ceil(content.length / pageSize));
        page = Math.max(0, Math.min(page, pages - 1));
        return { type: 'stack', children: [
          { type: 'text', text: content.slice(page * pageSize, (page + 1) * pageSize) },
          { type: 'actions', items: controls().filter(visible).map(id => ({ label: element(id).textContent, action: id })) },
          ...(pages > 1 ? [{ type: 'text', text: (page + 1) + ' / ' + pages }, { type: 'actions', items: [
            ...(page > 0 ? [{ label: original.labels.previous, action: 'previous' }] : []),
            ...(page + 1 < pages ? [{ label: original.labels.next, action: 'next' }] : []),
          ] }] : []),
        ] };
      }, actions,
    });
  });
}
