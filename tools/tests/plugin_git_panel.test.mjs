import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { businessEnv } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const host = join(root, 'app/src/main/assets/plugin_host/host.mjs');
const archive = join(root, 'work/dsh-go-audit-233/packages/dsh-go-git-panel-0.3.1.tgz');
const integrity = 'sha512-157et/4KgYtrRPMKWwLlHpoAfwzMdno6bGFBLqL3qjYwwmgcaOVYmE3+vR5Llmhd7IZflfHfQIdgCkA/8SDT7w==';
const coordinates = new Set(['fontkit@3.1.1', 'dfa@2.0.0', 'brotli@2.2.0', 'fflate@0.8.4',
  'restructure@3.0.2', 'unicode-trie@3.0.0', 'unicode-properties@2.0.2']);
const pins = JSON.parse(readFileSync(join(root, 'app/src/main/assets/plugin_dependencies.json'), 'utf8'))
  .filter(pin => coordinates.has(`${pin.name}@${pin.version}`))
  .map(pin => ({ ...pin, archive: `work/plugin-dev/vendor23/${pin.name.replaceAll('/', '__')}-${pin.version}.tgz` }));
const cached = existsSync(archive) && pins.length === coordinates.size && pins.every(pin => existsSync(join(root, pin.archive)));
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
const scope = { sessionId: 'git-panel-synthetic' };
const hostContext = { ...scope, workspace: { label: 'Empty synthetic workspace', key: 'git-readonly' } };

async function hashes(directory) {
  const result = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) result.push(...await hashes(path));
    else result.push([path, sha256(await readFile(path))]);
  }
  return result;
}

async function until(read, matches) {
  const deadline = Date.now() + 2000;
  let value;
  do {
    value = await read();
    if (matches(value)) return value;
    await new Promise(resolve => setTimeout(resolve, 25));
  } while (Date.now() < deadline);
  assert.fail('Feed did not update: ' + JSON.stringify(value));
}

async function open(t, { originalControl = false } = {}) {
  const directory = await mkdtemp(join(tmpdir(), 'maple-git-readonly-'));
  const pkg = join(directory, 'package');
  const workspaces = join(directory, 'workspaces-package');
  let close = async () => {}, originals = [];
  t.after(async () => {
    try {
      await close();
      for (const [path, hash] of originals) assert.equal(sha256(await readFile(path)), hash, path);
    } finally { await rm(directory, { recursive: true, force: true }); }
  });
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), integrity);
  // The controller only validates/extracts archives; no npm install or package script runs.
  const prepared = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-X', 'utf8', '-c', `
import json, sys
from pathlib import Path
from unittest.mock import patch
import plugin_market_audit as audit
target, archive, integrity = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3]
assert 'sha512-' + audit.digest(archive, 'sha512', 'base64') == integrity
members, _ = audit.archive_members(archive)
audit.unpack(archive, target, members)
directory = target / 'package'
manifest = audit.read_json(directory / 'package.json')
assert (manifest['name'], manifest['version']) == ('dsh-go-git-panel', '0.3.1')
assert manifest['dependencies'] == {'fontkit': '^3.1.1'}
closure = {}
with patch.object(audit.subprocess, 'Popen', side_effect=AssertionError('Lifecycle execution')):
    roots = audit.stage_dependencies(directory, manifest['dependencies'], json.load(sys.stdin), closure)
print(json.dumps({'roots': roots, 'closure': closure}))
`, directory, archive, integrity], { cwd: here, input: JSON.stringify(pins), encoding: 'utf8', timeout: 10000 });
  assert.equal(prepared.status, 0, prepared.error?.message ?? prepared.stderr);
  const staged = JSON.parse(prepared.stdout);
  assert.deepEqual(staged.roots, { fontkit: '3.1.1' });
  assert.equal(Object.keys(staged.closure).length, 10);
  // Keep an explicit control for the original UI: only the version in this
  // temporary fixture differs, so the version-specific diff adapter is not used.
  if (originalControl) {
    const manifest = join(pkg, 'package.json');
    const data = JSON.parse(await readFile(manifest, 'utf8'));
    await writeFile(manifest, JSON.stringify({ ...data, version: '0.3.1-fixture' }));
  }
  originals = await hashes(pkg);
  const empty = join(pkg, 'empty-project');
  const candidate = join(pkg, 'synthetic-candidate');
  await mkdir(empty);
  await mkdir(workspaces);
  const preload = join(directory, 'readonly-preload.mjs');
  // Retain the audit's network/process locks and restore only these real read-only UI callbacks.
  await writeFile(preload, `
import assert from 'node:assert/strict';
import childProcess from 'node:child_process';
import { NativeAdapter } from ${JSON.stringify(pathToFileURL(join(dirname(host), 'native-adapter.mjs')).href)};
const invoke = NativeAdapter.prototype.invoke;
await import(${JSON.stringify(pathToFileURL(join(here, 'plugin_market_audit.offline.mjs')).href)});
for (const name of ['child', 'worker', 'addons']) assert.equal(process.permission.has(name), false);
assert.throws(() => childProcess.execFileSync('git', ['--version']), /Audit blocked side effect: child_process.execFileSync/);
assert.throws(() => fetch('https://invalid.example/'), /Audit blocked side effect: fetch/);
const actions = new Set(${JSON.stringify(originalControl ? ['nav.open', 'repo.use', 'git.refresh'] : ['preview'])});
Object.defineProperty(NativeAdapter.prototype, 'invoke', { configurable: false, writable: false,
  value(params, signal) {
    assert.equal(params.surface, 'panel');
    assert.ok(['home', 'branches', 'changes', 'diff'].includes(params.id));
    assert.ok(actions.has(params.action), 'Read-only git test action required');
    if (params.action === 'repo.use' && params.value?.path)
      assert.ok(${JSON.stringify([empty, candidate])}.includes(params.value.path));
    return invoke.call(this, params, signal);
  }
});
`);
  const env = { ...businessEnv(pkg), MAPLE_AUDIT_HOST_URL: pathToFileURL(host).href };
  const child = spawn(process.execPath, ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
    '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + workspaces, '--allow-fs-write=' + workspaces,
    '--allow-fs-read=' + preload, '--allow-fs-read=' + join(here, 'plugin_market_audit.offline.mjs'),
    '--import', pathToFileURL(preload).href, host, pkg, workspaces],
  { cwd: pkg, env, stdio: ['pipe', 'pipe', 'pipe'] });
  let serial = 0, stderr = '', closing;
  const pending = new Map();
  child.stderr.on('data', bytes => { stderr = (stderr + bytes).slice(-128 * 1024); });
  const exited = new Promise(resolve => child.once('exit', resolve));
  child.once('exit', code => {
    for (const item of pending.values()) { clearTimeout(item.timer); item.reject(Error(`host exited ${code}: ${stderr}`)); }
    pending.clear();
  });
  createInterface({ input: child.stdout }).on('line', line => {
    const message = JSON.parse(line), item = pending.get(message.id);
    if (!item) return;
    clearTimeout(item.timer);
    pending.delete(message.id);
    if (message.error) item.reject(Error(message.error)); else item.resolve(message.result);
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 6000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params: { scope, locale: 'en', hostContext, ...params } }) + '\n');
  });
  close = () => closing ??= (async () => {
    child.stdin.end();
    const timer = setTimeout(() => child.kill(), 2000);
    try { await exited; } finally { clearTimeout(timer); }
  })();
  const init = await request('init');
  if (originalControl) {
    assert.deepEqual(init.issues, []);
    assert.equal(init.native.state, 'ok');
  }
  const view = id => request('view', { id, surface: 'panels' });
  const feed = id => request('feed', { id, surface: id === 'status-strip' ? 'composer.strip' : 'panels' });
  const action = (id, action, value) => request('invoke', { id, surface: 'panel', userGesture: true, action, value });
  const completed = () => request('event', { name: 'turn.completed', data: { ...scope, turnId: 'git-empty-turn' } });
  return { pkg, empty, candidate, init, request, view, feed, action, completed, logs: () => stderr };
}

test('pinned git panel previews only submitted diffs without repository access',
  { skip: !cached, timeout: 20000 }, async t => {
    const p = await open(t);
    assert.deepEqual(p.init.tools.map(tool => tool.function.name), ['git_diff_preview']);
    assert.deepEqual(p.init.native.contributes.panels.filter(panel => panel.ready).map(panel => panel.id), ['home', 'diff']);
    assert.deepEqual(p.init.issues.toSorted(), [
      'branches has no view file and no panel("branches") registration',
      'changes has no view file and no panel("changes") registration',
      'token-cmd has no effect and no on("token-cmd") handler',
    ]);
    const diff = '--- a/demo.txt\n+++ b/demo.txt\n@@ -1 +1 @@\n-before\n+after';
    assert.equal((await p.view('home')).data.diffInput, '');
    await p.action('home', 'preview', { values: { 'data.diffInput': diff } });
    const preview = await p.view('diff');
    assert.equal(preview.data.diffInput, diff);
    assert.match(JSON.stringify(preview.data.diffChunks), /before.*after/);
    const other = await p.request('view', { id: 'home', surface: 'panels', scope: { sessionId: 'other' } });
    assert.equal(other.data.diffInput, '');
    assert.equal(existsSync(join(p.pkg, '.home/.dsh/dsh-go/git-panel.json')), false);
  });

test('unadapted git panel control keeps real read-only interactions truthful when every Git process is denied',
  { skip: !cached, timeout: 20000 }, async t => {
    const p = await open(t, { originalControl: true });
    await t.test('empty workspace renders all panels and opens their original navigation targets', async () => {
      const home = await p.view('home');
      assert.equal(home.live, true);
      assert.equal(home.data.repoReady, false);
      assert.deepEqual(home.data.candidates, []);
      assert.match(JSON.stringify(home.view), /Select a Git repository/);
      assert.ok(home.view.children.some(node => node.bind === 'data.pathInput'));
      for (const id of ['branches', 'changes', 'diff']) {
        const navigation = await p.action('home', 'nav.open', { to: id });
        assert.deepEqual(navigation.effects, [{ type: 'open', page: `panel:${id}` }]);
        assert.deepEqual(navigation.issues, []);
        assert.equal((await p.view(id)).data.repoReady, false);
      }
      const changes = await p.feed('changes');
      assert.deepEqual(changes.data.changeRows, []);
      assert.deepEqual(changes.data.stagedRows, []);
      assert.match(changes.data.stagedMore, /No repository selected/);
      assert.equal((await p.feed('diff')).data.diffKind, 'none');
      assert.deepEqual((await p.feed('status-strip')).data, { text: 'No repo', icon: 'fork', tone: 'muted' });
    });
    await t.test('missing and synthetic paths show the original errors without accepting a repository', async () => {
      const missing = await p.action('home', 'repo.use', {});
      assert.deepEqual(missing.effects, [{ type: 'toast', text: 'Enter a repository path first' }]);
      const blocked = await p.action('home', 'repo.use', { path: p.empty });
      assert.deepEqual(blocked.effects, [{ type: 'toast', text: 'This directory is not a Git repository' }]);
      assert.deepEqual(blocked.issues, []);
      assert.equal((await p.view('home')).data.repoReady, false);
      assert.equal(existsSync(join(p.pkg, '.home/.dsh/dsh-go/git-panel.json')), false);
      assert.match(p.logs(), /\[market-audit:blocked\] "child_process\.execFileSync"/);
    });
    await t.test('refresh and turn invalidation reread synthetic candidates while the strip stays unbound', async () => {
      const before = await p.feed('home');
      const refreshed = await p.action('home', 'git.refresh');
      assert.equal(refreshed.deferred, true);
      assert.ok(refreshed.effects.some(effect => effect.type === 'toast' && effect.text === 'Refreshed'));
      const current = await until(() => p.feed('home'), value => value.rev !== before.rev);
      assert.notEqual(current.rev, before.rev);
      assert.equal(current.data.repoReady, false);
      assert.equal(current.data.noteText, 'Last action: Refreshed');
      // This empty marker is a directory-listing fixture, never a valid or initialized repository.
      await mkdir(join(p.candidate, '.git'), { recursive: true });
      await writeFile(join(p.candidate, 'fixture.txt'), 'synthetic-only\n');
      await p.completed();
      const added = await until(() => p.feed('home'), value => value.data.candidates.length === 1);
      assert.notEqual(added.rev, current.rev);
      assert.equal(added.data.candidates.length, 1);
      assert.equal(added.data.candidates[0].action.args.path, p.candidate);
      const selected = await p.action('home', 'repo.use', { path: p.candidate });
      assert.deepEqual(selected.effects, [{ type: 'toast', text: 'This directory is not a Git repository' }]);
      assert.equal((await p.feed('status-strip')).data.text, 'No repo');
      await rm(join(p.candidate, '.git'), { recursive: true });
      await p.completed();
      const removed = await until(() => p.feed('home'), value => value.data.candidates.length === 0);
      assert.notEqual(removed.rev, added.rev);
      assert.deepEqual(removed.data.candidates, []);
      assert.equal(removed.data.repoReady, false);
      assert.equal(await readFile(join(p.candidate, 'fixture.txt'), 'utf8'), 'synthetic-only\n');
    });
  });
