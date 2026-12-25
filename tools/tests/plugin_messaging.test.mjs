import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { messagingLoadHook, registerMessaging } from '../../app/src/main/assets/plugin_host/compat-messaging.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const packages = join(root, 'work/dsh-go-audit-233/packages');
const hash = (bytes, algorithm = 'sha256', encoding = 'hex') => createHash(algorithm).update(bytes).digest(encoding);
const releases = ['@xmanrui__dsh-im-5.14.1', 'dsh-go-qq-agent-status-1.0.0', 'dsh-go-connect-mika-1.5.2',
  'dshgo-connect-madao-0.5.1', 'dshgo-connect-madao-0.4.1', 'dsh-magpie-hub-0.2.10', 'dsh-webdemo-chatds-0.13.1'];

async function fixture(t, name) {
  const archive = join(packages, name + '.tgz');
  const metadata = JSON.parse(await readFile(join(packages, name + '.json'), 'utf8'));
  assert.equal('sha512-' + hash(await readFile(archive), 'sha512', 'base64'), metadata.sri);
  const directory = await mkdtemp(join(tmpdir(), 'maple-messaging-source-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const extracted = spawnSync('tar', ['-xf', archive, '-C', directory], { encoding: 'utf8', windowsHide: true });
  assert.equal(extracted.status, 0, extracted.stderr);
  const pkg = join(directory, 'package');
  const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
  return { pkg, manifest };
}

for (const name of releases) test(name + ': exact original entry correction, without loading the package', {
  skip: !existsSync(join(packages, name + '.tgz')),
}, async t => {
  const { pkg, manifest } = await fixture(t, name);
  const main = join(pkg, manifest.main);
  const original = await readFile(main);
  const hook = await messagingLoadHook(pkg, manifest);
  assert.equal(typeof hook, 'function');
  const url = pathToFileURL(main).href;
  const rewritten = hook(url, {}, () => ({ format: 'module', source: original })).source;
  assert.equal(typeof rewritten, 'string');
  assert.notEqual(rewritten, original.toString('utf8'));
  const checked = spawnSync(process.execPath, ['--check', '--input-type=module'], { input: rewritten, encoding: 'utf8', windowsHide: true });
  assert.equal(checked.status, 0, checked.stderr);
  assert.equal(hash(await readFile(main)), hash(original));
  assert.doesNotMatch(rewritten, /(?:execFile|spawn|createBridge|registerProvider|readCredentials|loadCredentials)\s*\(/);
  assert.equal(await messagingLoadHook(pkg, { ...manifest, version: '999.0.0' }), undefined);
  const unchanged = { format: 'module', source: Buffer.from('export const modified = true;') };
  assert.equal(hook(url, {}, () => unchanged), unchanged);
  if (manifest.name === 'dsh-go-connect-mika') {
    for (const method of ['mika_ask', 'mika_task', 'mika_phone', 'notifications/initialized', 'headers.authorization']) assert.ok(rewritten.includes(method), method);
    assert.doesNotMatch(rewritten, /MK_LEGACY_TOKEN_FILE|readFileSync|void start\(/);
  }
  if (manifest.name === '@xmanrui/dsh-im') assert.match(rewritten, /installGroupHistoryTools\(ctx\)/);
  if (manifest.name === 'dsh-go-qq-agent-status') {
    assert.match(rewritten, /fetch\(`\$\{url\}\/api\/status`/);
    assert.doesNotMatch(rewritten, /QQ_AGENT_URL|homedir|readFileSync/);
  }
  await writeFile(join(pkg, 'package.json'), JSON.stringify({ ...manifest, description: 'changed' }));
  assert.equal(await messagingLoadHook(pkg, manifest), undefined);
});

test('IM original group tools keep the server-originated current-turn authority', {
  skip: !existsSync(join(packages, '@xmanrui__dsh-im-5.14.1.tgz')),
}, async t => {
  const { pkg } = await fixture(t, '@xmanrui__dsh-im-5.14.1');
  const { GroupHistoryAccessRegistry, createGroupHistoryTools } = await import(pathToFileURL(join(pkg,
    'src/channels/shared/group-history-access.mjs')).href);
  const registry = new GroupHistoryAccessRegistry();
  const session = { id: 'session-test', events: [{ type: 'turn/start', data: { turn: 1 } }] };
  const [history] = createGroupHistoryTools(registry);
  const exec = { agent: { session } };
  assert.throws(() => history.execute({}, exec), /authorized request/);
  const close = registry.open(session.id, 'received-rpc', { groupId: 'group-from-platform',
    store: { query: (groupId, args) => ({ groupId, args }) } });
  registry.claim(session, { source: { rpcId: 'received-rpc' } }, 1);
  assert.deepEqual(history.execute({ kind: 'messages' }, exec), { groupId: 'group-from-platform', args: { kind: 'messages' } });
  registry.claim(session, { source: { kind: 'user' } }, 1);
  assert.throws(() => history.execute({}, exec), /authorized request/);
  close();
  assert.throws(() => history.execute({}, exec), /authorized request/);
});

test('Madao mount exposes real callbacks without making a request or revealing its token', async () => {
  const tools = new Map(), panels = new Map(), strips = new Map();
  const config = { enabled: false, endpoint: 'http://127.0.0.1:8766', bridgeToken: 'fixture-token' };
  const go = { panel: (id, def) => panels.set(id, def), strip: (id, def) => strips.set(id, def) };
  const ctx = { fiber: { entry: { options: { config } } }, tools: { register: def => tools.set(def.name, def) },
    dshGo: go, on: () => () => {}, inject: (_required, callback) => callback(ctx) };
  registerMessaging('madao', ctx, config, {});
  assert.deepEqual([...panels.keys()], ['madao', 'creds']);
  assert.deepEqual([...tools.keys()], ['madao_model_efforts']);
  let state;
  const stop = panels.get('creds').data({}, value => { state = value; }, { locale: 'en' });
  assert.equal(state.authorization, 'Configured');
  assert.ok(!JSON.stringify(state).includes('fixture-token'));
  stop();
  assert.deepEqual(panels.get('madao').actions.connection(), { open: 'panel:creds' });
  await assert.rejects(tools.get('madao_model_efforts').execute({}, { agent: { session: {} } }), /disabled/);
});

test('ChatDS handover tool requires the real initiating chat', () => {
  const tools = new Map();
  const ctx = { fiber: { entry: { options: {} } }, tools: { register: def => tools.set(def.name, def) }, inject: () => {} };
  registerMessaging('chatds', ctx, {});
  assert.throws(() => tools.get('chatds_handover').execute({}, {}), /current chat/);
  assert.throws(() => tools.get('chatds_handover').execute({ sessionId: 'other' }, {}), /no arguments/);
});
