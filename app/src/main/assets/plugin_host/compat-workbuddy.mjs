import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const entry = 'lib/index.js';
const core = 'lib/core.js';
const bridge = 'bridge/bridge.mjs';
const runtime = 'lib/host-heartbeat-BxjdI1KZ.js';

const common = {
  'bridge/oauth.mjs': '7d9c475bbeee9d216f1c7ceec83055c269b05188e011c9f4aedef757e2764d03',
};
const releases = {
  'dsh-go-workbuddy@1.9.22': {
    'package.json': 'f1c640a81d41a880eae6e6f639be857474bd19d34a2a101baedf4f8fe8e783e2',
    'cordis.patch.yml': 'a27132750659b10df9a8d63b7576fe9b83c4d666994579c62442fbb4e9a7c6ce',
    [entry]: '5a4d2432560d2eeec580cd9f40c333fd7bb1941394a3ecb2a66bd8902a08594f',
    [core]: 'ffd4df08d91574f29e5c58fd687ed09dab7409c0df410f07c9b395a9eb73400e',
    [bridge]: 'f925648ad6acc2ad825e84fa8ea33679277a02d0b9969f1e479e98dc505391f7',
    [runtime]: '3fdcc49435040f4bcd3c851406a2a9d3a65ade201632c805cb403420ef3497ef',
  },
  'dsh-go-workbuddy-optimize@1.9.26': {
    'package.json': 'c6c766730db0f6f8c0eec919df955e03cc08e6225810a6d236db9b288f2bc140',
    'cordis.patch.yml': '86c53c52025a0b11a16ac860df073a9717c778ddd25bb10d8bb2f2ff5bad9ef6',
    [entry]: '3876c8358a8558b603a285d13c9fd9c6e9dd0f3a845ef3fd490e7dcf47863d1d',
    [core]: 'ca7bc43e465b56d686b787f15bed9462f5f551aa44ee911f73ee45048d7d5220',
    [bridge]: '2f2ce3b13efe0f37c4b1b73c9c39bf90040c7163bf49b670619f04d5c7001aec',
    [runtime]: 'a099fff77051ca567ca73643b13aabd6178c5d6eb92c558ed4df1dfb3a7544f3',
  },
  'dsh-go-workbuddy-zft@1.9.23': {
    'package.json': '29f2c05a1920cdbc1a28672d92e3cb90a22d55099cb03603fcc2b208cdfe698d',
    'cordis.patch.yml': 'fd8fb234353cf1c2c21873c6a49d55bd1405f65ab03a3b79823d9e6d15fdb8ce',
    [entry]: 'baa896bddb77a51eead7696df3c8ab05989b890374e38695002f994cd5ace778',
    [core]: '3aae5c2b53ac9f44b72a19fd62f7ae1961d7104237aa8c2f2b9122448be5bf18',
    [bridge]: 'f925648ad6acc2ad825e84fa8ea33679277a02d0b9969f1e479e98dc505391f7',
    [runtime]: '3fdcc49435040f4bcd3c851406a2a9d3a65ade201632c805cb403420ef3497ef',
  },
};

function section(source, start, end) {
  const a = source.indexOf(start);
  const b = source.indexOf(end, a + start.length);
  if (a < 0 || b <= a) throw Error('Unexpected WorkBuddy module layout');
  return source.slice(a, b);
}

// The native panels only need the region and account schemas from the Pi-AI
// provider. Their changes go through the same volatile settings transaction.
function nativeEntry(source, provider, home) {
  const schema = section(provider, 'const modelConfig = z.object({', 'const accountSelectionConfig = z.object({')
    + section(provider, 'const accountSelectionConfig = z.object({', '\n});') + '\n});';
  const start = section(source, "import { spawn } from 'node:child_process'", 'class BridgeError extends Error');
  const request = section(source, '  const up = await startBridge()', '  const text = await res.text()');
  const settings = section(source, 'const ZH_DESC = {', "  ctx.inject(['settings']");
  return source.replace(start, () => `import { readFile, writeFile } from 'node:fs/promises'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import z from '@deepseek-ai/schemastery'
import { panelRequest, buddyModels, buddyChat, recordUsage } from '../bridge/bridge.mjs'
import { mountBuddy } from ${JSON.stringify(new URL('./workbuddy-adapter.mjs', import.meta.url).href)}
const homedir = () => ${home}
${section(source, 'export const name = ', 'export const inject = ')}
export const inject = ['settings', 'dshGo', 'llm']
`)
    .replace(request, '  const res = await panelRequest(path, init)\n')
    .replace("const EFFORT_LEVELS = ['off', 'low'", "const EFFORT_LEVELS = ['off', 'minimal', 'low'")
    .replace('function pollLogin(loginId) {', 'function pollLogin(loginId, slot) {')
    .replace('/api/login/poll?region=${region}', '/api/login/poll?region=${slot}')
    .replace('pollLogin(answer.loginId)', 'pollLogin(answer.loginId, answer.region)')
    .replaceAll("api('/v1/models?region=' + region)", "api('/v1/models?region=' + region + accountQuery(), { keepModelIds: readRegionCfg().enabledModelIds })")
    .replace('  return body\n}', `  if ((path.startsWith('/api/login/poll?') && body?.done && !body.error) ||
      path.startsWith('/api/account/remove?')) refreshBuddy()
  if (path.startsWith('/v1/models?')) refreshBuddy(false)
  return body
}`)
    .replace('function saveAccount(id, r = region) {', 'function saveAccount(id, r = region) {\n  refreshBuddy()')
    .replace("String(err.code ?? 'http', String(err.message ?? text.slice(0, 200)))",
      "String(err.code ?? 'http'), String(err.message ?? text.slice(0, 200))")
    .replace(settings, () => `${schema}
export const Config = z.object({
  accounts: accountSelectionConfig.default({}).volatile(),
  regions: z.dict(regionStateConfig).default({}).volatile(),
})
let refreshBuddy = () => {}
export function apply(ctx) {
  refreshBuddy = mountBuddy(ctx, name.slice('dsh-go-'.length), {
    buddyModels, buddyChat, recordUsage, levels: EFFORT_LEVELS, settingsNs: WB_SETTINGS_NS,
    settings: () => ctx.settings.describe().find(row => row.ns === WB_SETTINGS_NS)?.value ?? {},
    account: slot => region === slot ? accountId : loadAccount(slot),
  })
  ctx.on('dispose', () => {
    for (const timer of pendingLogins.values()) clearInterval(timer)
    pendingLogins.clear()
  })
`)
    .replace('setTimeout(() => { void enqueueWrite(() => syncAccountIds()) }, 5000)',
      'ctx.setTimeout(() => { void enqueueWrite(() => syncAccountIds()) }, 5000)');
}

// Keep the package's OAuth flow, upstream client, stores, accounting and
// handlers. Dispatch panel calls in-process instead of probing an arbitrary
// server on a shared fixed port or starting the package's detached process.
function panelBridge(source, home) {
  const setup = section(source, "import { createServer } from 'node:http'", 'const client = new WorkBuddyUpstreamClient()');
  const route = section(source, 'const server = createServer(async (req, res) => {', '  const path = url.pathname');
  const chat = section(source, "    if (path === '/v1/chat/completions'", "    return fail(res, 404, 'not_found'");
  const trimmed = source.slice(0, source.indexOf('\nserver.listen(')).trimEnd();
  if (!trimmed.endsWith('})')) throw Error('Unexpected WorkBuddy bridge entry');
  return trimmed.slice(0, -1)
    .replace(setup, () => `import { randomBytes } from 'node:crypto'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { Readable } from 'node:stream'
import * as oauth from './oauth.mjs'
import { F as WorkBuddyCredentialStore, rt as WorkBuddyUpstreamClient, J as workbuddyOwnAuthPath,
  O as deriveCatalog, Gt as withEffectiveOff, Bt as defaultOffModelIds,
  c as WORKBUDDY_CONNECT_VERSION } from '../${runtime}'
const homedir = () => ${home}
const TOKEN = randomBytes(24).toString('hex')
`)
    .replace('process.env.DSH_HOME || ', '')
    .replace('new WorkBuddyCredentialStore({', 'new WorkBuddyCredentialStore({ authDirs: [], resolveAtRestKey: () => undefined,')
    .replace("  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', ...headers })\n  res.end(text)",
      '  return new Response(text, { status, headers })')
    .replace('  send(res, status, { error:', '  return send(res, status, { error:')
    .replace('const read = await client.fetchModels(credential)', 'const read = await client.fetchModels(credential, req.signal, req.keepModelIds)')
    .replace(chat, '')
    .replace(route, `export { recordUsage }
export async function buddyModels(slot, preferred, signal, settings) {
  const accounts = await storeOf(slot).accounts()
  const account = accounts.find(row => row.id === preferred) ?? accounts.find(row => row.selected) ?? accounts[0]
  if (!account?.id) return []
  signal.throwIfAborted()
  const auth = await credentialOf(slot, account.id)
  signal.throwIfAborted()
  const enabled = settings.enabledModelIds ?? []
  const { models } = await client.fetchModels(auth, signal, enabled)
  const catalog = deriveCatalog(models, new Set(enabled), settings.contextBudgets)
  return withEffectiveOff(catalog, new Set(settings.offModelIds ?? defaultOffModelIds(catalog)))
    .map(model => ({ slot, account: account.id, model }))
}
export async function buddyChat(row, body, signal) {
  signal.throwIfAborted()
  const auth = await credentialOf(row.slot, row.account)
  signal.throwIfAborted()
  const result = await client.chatStream(auth, JSON.stringify(body), signal)
  signal.throwIfAborted()
  if (!result.ok) throw Error('WorkBuddy HTTP ' + (result.status || 502))
  return result.response
}
export async function panelRequest(path, init) {
  const req = Object.assign(Readable.from(init.body ? [Buffer.from(init.body)] : []), {
    method: init.method || 'GET', url: path, headers: { authorization: 'Bearer ' + TOKEN },
    signal: AbortSignal.timeout(12000), keepModelIds: init.keepModelIds,
  })
  let timer
  const timeout = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new Error('WorkBuddy request timed out')), 12000)
  })
  try { return await Promise.race([dispatch(req), timeout]) }
  finally { clearTimeout(timer) }
}
async function dispatch(req, res) {
  const url = new URL(req.url, 'http://localhost')
`);
}

export async function buddyLoadHook(dir, manifest) {
  const release = releases[manifest.name + '@' + manifest.version];
  if (!release || manifest.main !== entry || manifest.exports?.['.'] !== './lib/index.js'
      || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') return;
  const source = {};
  const digests = { ...common, ...release };
  for (const [path, digest] of Object.entries(digests)) {
    const bytes = await readFile(join(dir, path)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    source[path] = bytes.toString('utf8');
  }
  const home = JSON.stringify(join(dir, '.maple-data'));
  return pinnedModules(dir, {
    [entry]: { digest: digests[entry], replacements: [[source[entry], nativeEntry(source[entry], source[core], home)]] },
    [bridge]: { digest: digests[bridge], replacements: [[source[bridge], panelBridge(source[bridge], home)]] },
    [runtime]: {
      digest: digests[runtime],
      replacements: [
        ['import { homedir, tmpdir } from "node:os";', `import { tmpdir } from "node:os"; const homedir = () => ${home};`],
        ['return fallbackResolveDshHome(configured);', 'return join(homedir(), ".dsh");'],
      ],
    },
    'bridge/oauth.mjs': { digest: digests['bridge/oauth.mjs'], replacements: [] },
  });
}
