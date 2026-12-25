import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { access, mkdtemp, readFile, rm, stat } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, sep } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { SessionContext } from '../../app/src/main/assets/plugin_host/session-context.mjs';

const compatibility = new URL('../../app/src/main/assets/plugin_host/compat-home-paths.mjs', import.meta.url);
const homeArchive = new URL('../../work/plugin-dev/vendor23/dsh-home-paths-0.3.0-rc.2.tgz', import.meta.url);
const mediaArchive = new URL('../../work/dsh-go-audit-233/packages/@ccch1mneyyy__dsh-media-0.4.0.tgz', import.meta.url);
const homeSri = 'sha512-M6UtF3Y5g39VifM9Ry3Xe3MXFmjf+0vCsR/1b9jo1xFypmpwv6l+ABt9rfg8JcySwOVgLqYweQ9GkyysOJs5QQ==';
const mediaSri = 'sha512-Fknoy6rAWehLOkrWyTWkBBjtI1efP7v0GUFYhisrZHSic5knK3lMgkZHB2hfdiLb40LZ2MrZu0S/WB0fhYchtA==';

function moduleUrl(home) {
  const url = new URL(compatibility);
  if (home !== undefined) url.searchParams.set('home', home);
  return url;
}

async function fixture(t) {
  const root = await mkdtemp(join(tmpdir(), 'maple-private-home-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const context = new SessionContext(root);
  const home = await context.directory('.maple-data', '.dsh');
  assert.equal(home, context.home);
  return { root, home, module: await import(moduleUrl(home).href) };
}

async function verifiedArchive(t, archive, sri) {
  try { await access(archive); } catch { t.skip('Original package audit corpus is not present'); return false; }
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), sri);
  return true;
}

function member(archive, name) {
  const result = spawnSync('tar', ['-xOf', fileURLToPath(archive), name], { encoding: 'utf8', maxBuffer: 2 * 1024 * 1024 });
  assert.equal(result.status, 0, result.stderr);
  return result.stdout;
}

test('the peer exposes only the existing SessionContext private home resolver', async t => {
  const f = await fixture(t);
  assert.deepEqual(Object.keys(f.module), ['resolveDshHome']);
  assert.equal(f.module.resolveDshHome(), f.home);
  assert.equal(f.module.resolveDshHome(null), f.home);
  assert.ok((await stat(f.home)).isDirectory());
  assert.equal(join(f.module.resolveDshHome(), 'media', 'dsh-media', 'budget'),
    join(f.root, '.maple-data', '.dsh', 'media', 'dsh-media', 'budget'));
});

test('an absent or invalid host binding fails at import instead of choosing another directory', async t => {
  const f = await fixture(t);
  for (const home of [undefined, '', '.maple-data/.dsh', '~/.dsh']) {
    await assert.rejects(import(moduleUrl(home).href), /Plugin private home is not configured/);
  }
  for (const home of [join(f.root, '.dsh'), join(f.root, '.maple-data', 'other')]) {
    await assert.rejects(import(moduleUrl(home).href), /Invalid plugin private home/);
  }
});

test('explicit configured homes must identify the same private root', async t => {
  const f = await fixture(t), resolveDshHome = f.module.resolveDshHome;
  assert.equal(resolveDshHome(f.home), f.home);
  assert.equal(resolveDshHome(f.home + sep), f.home);
  assert.equal(resolveDshHome(join(f.home, 'child', '..')), f.home);
  for (const configured of ['', ' ', '.', '..', '~/.dsh', join(f.root, 'other'),
    join(f.home, 'media'), f.home + '-sibling', f.home + '\0', 0, false, {}]) {
    assert.throws(() => resolveDshHome(configured), /outside the plugin private directory/);
  }
});

test('module URL bindings isolate separate plugin private homes', async t => {
  const first = await fixture(t), second = await fixture(t);
  assert.notEqual(first.module, second.module);
  assert.equal(first.module.resolveDshHome(), first.home);
  assert.equal(second.module.resolveDshHome(), second.home);
  assert.throws(() => first.module.resolveDshHome(second.home), /outside the plugin private directory/);
  assert.throws(() => second.module.resolveDshHome(first.home), /outside the plugin private directory/);
});

test('resolution does not inspect environment input or coerce configured objects', async t => {
  const f = await fixture(t);
  const unreadable = new Proxy({}, { get() { assert.fail('Unexpected input read'); } });
  assert.equal(f.module.resolveDshHome(undefined, unreadable), f.home);
  assert.equal(f.module.resolveDshHome(f.home, unreadable), f.home);
  assert.throws(() => f.module.resolveDshHome(unreadable), /outside the plugin private directory/);
  const source = await readFile(compatibility, 'utf8');
  assert.doesNotMatch(source, /process\.(?:env|cwd)|\b(?:homedir|realpath|lstat|readFile)\s*\(|from ['"]node:(?:fs|os)/);
});

test('the accepted explicit-root contract matches the SRI-verified rc.2 upstream helper', async t => {
  if (!await verifiedArchive(t, homeArchive, homeSri)) return;
  const lock = JSON.parse(await readFile(new URL('../../work/dsh-go-audit-233/upstream/runtime/locks/dsh-0.3.0-rc.2/package-lock.json', import.meta.url), 'utf8'));
  assert.equal(lock.packages['node_modules/@deepseek-ai/dsh-home-paths'].integrity, homeSri);
  const manifest = JSON.parse(member(homeArchive, 'package/package.json'));
  assert.equal(manifest.name, '@deepseek-ai/dsh-home-paths');
  assert.equal(manifest.version, '0.3.0-rc.2');
  const source = member(homeArchive, 'package/lib/index.js');
  const original = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'));
  const f = await fixture(t), env = Object.freeze({ DSH_HOME: f.home });
  for (const configured of [undefined, null, f.home, f.home + sep, join(f.home, 'child', '..')]) {
    assert.equal(f.module.resolveDshHome(configured), original.resolveDshHome(configured, env));
  }
});

test('the verified media original imports the peer root and confines its home use to private state', async t => {
  if (!await verifiedArchive(t, mediaArchive, mediaSri)) return;
  const manifest = JSON.parse(member(mediaArchive, 'package/package.json'));
  assert.equal(manifest.name, '@ccch1mneyyy/dsh-media');
  assert.equal(manifest.version, '0.4.0');
  const source = member(mediaArchive, 'package/src/index.js');
  assert.match(source, /import \{ resolveDshHome \} from '@deepseek-ai\/dsh-home-paths'/);
  assert.equal([...source.matchAll(/resolveDshHome\(config\.dshHome\)/g)].length, 2);
  assert.match(source, /join\(resolveDshHome\(config\.dshHome\), 'media', 'dsh-media'\)/);
  assert.match(source, /join\(resolveDshHome\(config\.dshHome\), 'media', 'dsh-media', 'budget'\)/);
});
