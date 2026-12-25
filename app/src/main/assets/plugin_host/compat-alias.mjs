import { AsyncLocalStorage } from 'node:async_hooks';
import { createHash } from 'node:crypto';
import { PKG } from './native/limits.js';
import { pinnedModules } from './pinned-entry.mjs';

const requests = new AsyncLocalStorage();
const pages = new Map();
const pageSize = 6; // Keep even long npm names within the native view and data limits.

// Copy only the launcher-provided read projection; never retain a prior grant.
export async function withAliasCatalog(catalog, callback) {
  let snapshot;
  if (catalog !== undefined) {
    if (!Array.isArray(catalog) || catalog.length > 512) throw Error('Invalid plugin catalog');
    const seen = new Set();
    snapshot = Object.freeze(catalog.map(row => {
      if (row === null || typeof row !== 'object' || Array.isArray(row)
          || Object.keys(row).length !== 2 || !Object.hasOwn(row, 'name') || !Object.hasOwn(row, 'enabled')
          || typeof row.name !== 'string' || row.name.length > 214 || !PKG.test(row.name)
          || typeof row.enabled !== 'boolean' || seen.has(row.name)) throw Error('Invalid plugin catalog');
      seen.add(row.name);
      return Object.freeze({ name: row.name, enabled: row.enabled });
    }));
  }
  const request = { catalog: snapshot, active: true };
  try {
    return await requests.run(request, callback);
  } finally {
    request.active = false;
    request.catalog = undefined;
  }
}

// Imported by the pinned original, including its asynchronous callbacks.
export function aliasCatalog() {
  const request = requests.getStore();
  if (request && !request.active) throw Error('Plugin catalog request expired');
  return request?.catalog;
}

// The original replaces every separator with an underscore: a-b and a.b
// would otherwise share one form value. Preserve ordinary keys where unique.
export function aliasField(name) {
  const key = 'sw_' + name.replace(/[^A-Za-z0-9]/g, '_');
  const catalog = aliasCatalog();
  if (!catalog || (key.length <= 48 && !key.startsWith('sw_maple_') && !key.endsWith('_name') &&
      !catalog.some(row => row.name !== name && 'sw_' + row.name.replace(/[^A-Za-z0-9]/g, '_') === key))) return key;
  return 'sw_maple_' + createHash('sha256').update(name).digest('hex').slice(0, 24);
}

export function aliasPage(scope, rows, controls) {
  const key = scope.sessionId ?? '';
  if (!aliasCatalog() || rows.length <= pageSize) {
    pages.delete(key);
    return rows;
  }
  const last = Math.ceil(rows.length / pageSize) - 1;
  const page = Math.min(last, pages.get(key) ?? 0);
  const items = [page - 1, page + 1].filter(i => i >= 0 && i <= last).map(i => ({
    label: (i < page ? '‹ ' : '') + (i + 1) + '/' + (last + 1) + (i > page ? ' ›' : ''),
    action: { id: 'catalogPage', args: { page: i } },
  }));
  controls?.push({ type: 'actions', items });
  return rows.slice(page * pageSize, (page + 1) * pageSize);
}

export function catalogPage(scope, event) {
  const page = event.value?.page;
  if (!Number.isSafeInteger(page) || page < 0 || page * pageSize >= (aliasCatalog()?.length ?? 0)) {
    throw Error('Invalid plugin catalog page');
  }
  const key = scope.sessionId ?? '';
  pages.delete(key);
  pages.set(key, page);
  if (pages.size > 64) pages.delete(pages.keys().next().value);
  return { refresh: 'aliases' };
}

export function aliasLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-go-plugin-alias' || manifest.version !== '1.0.2'
      || manifest.main !== 'lib/index.js' || Object.hasOwn(manifest, 'exports')) return;
  return pinnedModules(dir, {
    'lib/index.js': {
      digest: 'eb34e19b23a82c3c4a4e114e1370d9eb8c98feb636a846052d39d45996884452',
      replacements: [
        ["export const name = 'dsh-go-plugin-alias'",
          `import { aliasCatalog, aliasField, aliasPage, catalogPage } from ${JSON.stringify(import.meta.url)};\nexport const name = 'dsh-go-plugin-alias'`],
        ...['fieldOf', 'fieldFromPkg'].map(fn => [
          "function " + fn + "(pkg) {\n  return 'sw_' + pkg.replace(/[^A-Za-z0-9]/g, '_')\n}",
          'const ' + fn + ' = aliasField',
        ]),
        ['for (const r of all) {', 'for (const r of aliasPage(scope, all, children)) {'],
        // The catalog grants read access only. Leave the original Plugins link
        // in place and route enablement changes through the host settings.
        ["items: [\n                        on\n", "items: [\n                        ...(aliasCatalog() ? [] : [on\n"],
        ["id: 'enable', args: { pkg: r.pkg } }, style: 'plain' },",
          "id: 'enable', args: { pkg: r.pkg } }, style: 'plain' }]),"],
        ["开关点了立刻生效。'", "' + (aliasCatalog() ? '' : '开关点了立刻生效。')"],
        [" Switches apply at once.'", "' + (aliasCatalog() ? '' : ' Switches apply at once.')"],
        ['actions: {', 'actions: { catalogPage,'],
        ["const STORE = join(DIR, 'aliases.json')",
          "const STORE = join(DIR, 'aliases.json')\nconst storeFile = () => aliasCatalog() === undefined ? STORE : join(DIR, 'catalog-aliases.json')"],
        ["readFile(STORE, 'utf8')", "readFile(storeFile(), 'utf8')"],
        ["writeFile(STORE, JSON.stringify(obj, null, 2), 'utf8')", "writeFile(storeFile(), JSON.stringify(obj, null, 2), 'utf8')"],
        ['async function installedBundles() {',
          `async function installedBundles() {
  const catalog = aliasCatalog()
  if (catalog !== undefined) return catalog.filter(row => !isOfficial(row.name)).map(row => row.name)`],
        ['async function pkgInstalled(pkg) {',
          `async function pkgInstalled(pkg) {
  const catalog = aliasCatalog()
  if (catalog !== undefined) return catalog.some(row => row.name === pkg)`],
        ['const manager = () => {',
          `const manager = () => {
      if (aliasCatalog() !== undefined) return Object.freeze({ listPlugins: () => aliasCatalog() ?? [] })`],
        ['data: (scope, emit) => {', 'data: async (scope, emit) => {'],
        [`const out = { aliases }
            for (const r of buildRows(aliases, await installedBundles())) {`,
          `const rows = aliasPage(scope, buildRows(aliases, await installedBundles()))
            const visible = aliasCatalog() === undefined ? aliases : Object.fromEntries(rows.filter(row => Object.hasOwn(aliases, row.pkg)).map(row => [row.pkg, aliases[row.pkg]]))
            const out = { aliases: visible }
            for (const r of rows) {`],
        [`forceNext = () => { void push(true) }
        push()
        const timer = setInterval(push, 10_000)
        return () => {
          stopped = true
          clearInterval(timer)
        }`,
          `await push(true)
        return () => { stopped = true }`],
      ],
    },
  });
}
