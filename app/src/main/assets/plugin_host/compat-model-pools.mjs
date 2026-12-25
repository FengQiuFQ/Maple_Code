import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

// TokenWorks and Relay Pool already use the launcher's private HOME and can
// register their native panels directly. Their network clients need no hook.
const releases = {
  'dsh-modelscope-pool@0.11.1': {
    'package.json': 'f68cc3e05882e4c548121130e1bd7463c7822fce4bea0412e8f3a11e958b8751',
    'cordis.patch.yml': '1148285cf1508ee858bb013f33d97de8ea41c0ff2b96bd8dd78890e74410e53d',
    'lib/index.js': 'ca081ae6c42526b7ed6b0057aeb5d1ef88026bb4b63ad59c12fdba69faa1d786',
    'lib/provider.js': 'ae4c819d25191e850b8df1aa0918c947f10ab8d6e282625bb371de73326bb198',
    'lib/proxy.js': 'bf975577366858cdb48bd145100956877cb76bc4198aef6f542387a935191cb6',
  },
  'dsh-cnb2api@0.9.22': {
    'package.json': '42b1e62f61d467f0179f1d8c24458391ed7c41065978c568f82b6dc82c5818f5',
    'cordis.patch.yml': '7567ebf0fc905f5223dd28da9d5f5f00086bcf7a531995142423c8ca75f414cc',
    'index.js': '9ab03ea5cc63bbec5747cd10b1cc4ae2066f4b56aee1dcec53cd86b6ea816dc7',
    'lib/index.mjs': '82ae0127a715cf1713e8389231c60b609b408af353f663398bc94f407a40deaa',
    'lib/gateway.mjs': '9f80aa705d56d6ff7997e4446dd7244c8de81766c0c82bf9bf67e5ce5238386c',
    'lib/dshgo.mjs': '8db3ccf3e946b94279430f4b948e377a247b3a99ab61292cb66530e997ecdff7',
  },
};

function modelScope(source) {
  // The original admin route and loopback proxy share a webServer injection.
  // The adapter and proxy share one in-memory password when none is configured.
  // The generated value must stay out of the original plugin's config.json.
  const probe = source.slice(source.indexOf('const HOST_ROOTS ='), source.indexOf('const asVolatile ='));
  return [
    ["import { createRequire } from 'node:module'", "import { randomUUID } from 'node:crypto'\nimport z from '@deepseek-ai/schemastery'"],
    [probe, ''],
    ['      note: asVolatile(', "      gatewayKey: z.string().role('secret'),\n      note: asVolatile("],
    ['export function apply(ctx) {', `export function apply(ctx, options = {}) {
  const password = options.gatewayKey?.trim()
  const gatewayKey = password || randomUUID()`],
    ['    started\n      .then(async () => {', `    return started
      .then(async (port) => {
        if (!port) return`],
    ['          getModels: () => visibleModels().map((entry) => entry.id),\n          getEntries: () => visibleModels(),',
      '          getEntries: () => pool.keys.length ? visibleModels() : [],'],
    ['    return catalog.list({ force }).then(() => {\n      refreshPanel()', `    const previous = catalog.entries
    return catalog.list({ force }).then((entries) => {
      if (entries !== previous) void ctx.emit('llm/models-updated')
      refreshPanel()
      return entries`],
    ['            models: async (force) => catalog.list({ force }),', '            models: refreshCatalog,'],
    ['      const stopWatch = pool.startWatch(() => {', `      let regions = ''
      pool.onChange = () => {
        const current = [...new Set(pool.keys.map(k => k.region || '?'))].sort().join(',')
        if (current !== regions) void ctx.emit('llm/models-updated')
        regions = current
      }
      pool.onChange()
      const stopWatch = pool.startWatch(() => {
        pool.onChange()`],
    ['    refreshPanel = () => {', '    refreshPanel = () => {\n      pool?.onChange?.()'],
    ["  ctx.inject(['webServer'], (webCtx) => {", "  ctx.inject(['dshGo'], (webCtx) => {"],
    ['          config,\n          router,', '          config: Object.assign(Object.create(config), { apiKey: gatewayKey, privateGateway: !password }),\n          router,'],
    ['          getKey: () => config.apiKey,', '          getKey: () => gatewayKey,'],
  ];
}

// Preserve the package's region filter, labels, context limits and discovery
// registration. Its desktop Pi-AI bridge is the only part that needs replacing.
function poolProvider(source) {
  const between = (start, end) => source.slice(source.indexOf(start), source.indexOf(end));
  const adapter = new URL('./modelscope-adapter.mjs', import.meta.url).href;
  return [
    [between('import { createRequire }', 'import { detectLang }'), `import { PoolAdapter } from ${JSON.stringify(adapter)}\n`],
    [between('const HOST_ROOTS =', 'const DEFAULT_CONTEXT_WINDOW'), ''],
    [between('const IMAGE_BUDGETS =', 'const NON_CHAT ='), ''],
    [between('const HOST_SPECIFIER =', 'const REGION_TAG ='), ''],
    [between('  globalThis.__poolProviderDeclared =', '  const entriesOf ='), ''],
    ['        baseUrl: baseUrl(),', ''],
    [between('  const provider = {', '  ctx.effect(() => ctx.llm.registerAdapter'),
      '  const adapter = new PoolAdapter(displayName, buildModels, getPort, getKey)\n'],
  ];
}

function cnb() {
  // All Web routes already use optional registration. Leave the original
  // monitor, account reconciliation, three tool handlers, and panel intact.
  return [
    ["export const inject = ['tools', 'webServer'];", "export const inject = ['tools', 'settings'];"],
    ['  gatewayHost: z.string().default(DEFAULT_HOST).volatile()', "  gatewayHost: z.const('127.0.0.1').default('127.0.0.1').volatile()"],
    ["    gatewayHost: String(unwrap(config?.gatewayHost) ?? '') || DEFAULT_HOST,", "    gatewayHost: '127.0.0.1',"],
    ...['token', 'proxyKey', 'gatewayKey', 'webdavPassword', 'backupPassword'].map(key =>
      [key + ': z.string()', key + ": z.string().role('secret')"]),
    ["    const editor = service('configEditor');", `    if (entry && ctx.settings.writable) {
      await ctx.settings.update(entry.options.id, { gatewayKey: key });
      return true;
    }
    const editor = service('configEditor');`],
  ];
}

export async function modelPoolsLoadHook(dir, manifest) {
  const hashes = releases[manifest?.name + '@' + manifest?.version];
  if (!hashes || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') return;
  const scope = manifest.name === 'dsh-modelscope-pool';
  if (scope ? manifest.main !== 'lib/index.js' : manifest.exports?.['.'] !== './index.js') return;
  const entry = scope ? 'lib/index.js' : 'lib/index.mjs';
  let source, provider;
  for (const [file, digest] of Object.entries(hashes)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    if (entry === file) source = bytes.toString('utf8');
    if (file === 'lib/provider.js') provider = bytes.toString('utf8');
  }
  const replacements = scope ? modelScope(source) : cnb();
  const modules = { [entry]: { digest: hashes[entry], replacements } };
  if (scope) {
    modules['lib/provider.js'] = { digest: hashes['lib/provider.js'], replacements: poolProvider(provider) };
    // Stop the original upstream fetch when the chat consumer cancels, even
    // before the first byte. A disconnected caller must not cause a retry.
    modules['lib/proxy.js'] = { digest: hashes['lib/proxy.js'], replacements: [
      // In internal-only mode, even health and key counts require the adapter password.
      ["    if (req.method === 'GET' && url.pathname === '/') {", `    const showStatus = !config.privateGateway || authorized(req)
    if (showStatus && req.method === 'GET' && url.pathname === '/') {`],
      ["    if (url.pathname === '/healthz') {", "    if (showStatus && url.pathname === '/healthz') {"],
      ['    while (attempts < maxAttempts) {', `    const disconnected = new AbortController()
    res.once('close', () => disconnected.abort())
    while (attempts < maxAttempts) {
      if (res.destroyed) return`],
      ['          signal: controller.signal,', '          signal: AbortSignal.any([controller.signal, disconnected.signal]),'],
      ['        lastStatus = 0', '        if (res.destroyed) return\n        lastStatus = 0'],
    ] };
  }
  return pinnedModules(dir, modules);
}
