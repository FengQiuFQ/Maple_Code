import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { cp, mkdir, mkdtemp, readFile, readdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const hostSource = resolve(here, '../../app/src/main/assets/plugin_host/host.mjs');
const packages = resolve(here, '../../work/dsh-go-audit-233/packages');
export const preload = join(here, 'plugin_business.offline.mjs');
export function businessEnv(pkg) {
  const system = Object.fromEntries(['SystemRoot', 'WINDIR'].filter(key => process.env[key]).map(key => [key, process.env[key]]));
  return { ...system, HOME: join(pkg, '.home'), USERPROFILE: join(pkg, '.home'), TMP: pkg, TEMP: pkg, NO_COLOR: '1' };
}
export const available = spec => existsSync(join(packages, spec[0]));
export const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');

export async function originalHashes(directory, prefix = '') {
  const result = {};
  for (const entry of await readdir(join(directory, prefix), { withFileTypes: true })) {
    const file = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) Object.assign(result, await originalHashes(directory, file));
    else {
      assert.equal(entry.isFile(), true, file);
      result[file] = sha256(await readFile(join(directory, file)));
    }
  }
  return result;
}

// Use the same verified, nested dependency tree as the market replay.
export function stageLocked(pkg) {
  const windows = process.platform === 'win32';
  const result = spawnSync(windows ? 'py' : 'python3', [...(windows ? ['-3'] : []), '-B', '-X', 'utf8', '-c', `
from pathlib import Path
import json, sys
import plugin_market_audit as audit
directory = Path(sys.argv[1])
manifest = audit.read_json(directory / 'package.json')
closure = {}
catalog = audit.read_json(audit.ROOT / 'app/src/main/assets/plugin_dependency_layouts.json')
roots = audit.stage_dependency_layout(directory, manifest, catalog, closure)
if roots is None:
    roots = audit.stage_dependencies(directory, manifest.get('dependencies', {}), audit.locked_dependencies(),
                                     closure, manifest.get('peerDependencies'), manifest.get('optionalDependencies', {}), manifest)
print(json.dumps({'roots': roots, 'closure': closure}))
`, pkg], { cwd: here, encoding: 'utf8', windowsHide: true });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

export async function open(t, [filename, integrity], prepare, expectedIssues = [],
    { offlineImports = false, modelCall, expectedDeniedImports = [], prepareProject, initConfig,
      initParams, modelFixture = false } = {}) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-offline-business-'));
  const pkg = join(dir, 'package');
  const workspaces = join(dir, 'workspaces-package');
  const closers = [];
  t.after(async () => {
    for (const close of closers) await close();
    await rm(dir, { recursive: true, force: true });
  });
  const archive = join(packages, filename);
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), integrity);
  const extracted = spawnSync('tar', ['-xf', archive, '-C', dir], { encoding: 'utf8' });
  assert.equal(extracted.status, 0, extracted.stderr);
  if (prepare) await prepare(pkg);
  await mkdir(workspaces);
  const host = prepareProject ? join(dir, 'host', 'host.mjs') : hostSource;
  if (prepareProject) {
    await cp(dirname(hostSource), dirname(host), { recursive: true });
    assert.deepEqual(await originalHashes(dirname(host)), await originalHashes(dirname(hostSource)));
    const project = join(dirname(host), 'project');
    await mkdir(project);
    await prepareProject(project);
  }
  const home = join(pkg, '.maple-data', '.dsh');
  const start = async () => {
    const env = businessEnv(pkg);
    const script = offlineImports ? join(here, 'plugin_market_audit.offline.mjs') : preload;
    const url = pathToFileURL(script);
    if (modelFixture) url.search = '?model-wire';
    if (offlineImports) {
      env.MAPLE_AUDIT_HOST_URL = pathToFileURL(host).href;
      env.MAPLE_AUDIT_OFFLINE_IMPORTS = '1';
      url.search = '?business';
    }
    const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
      '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
      '--allow-fs-read=' + workspaces, '--allow-fs-write=' + workspaces,
      '--allow-fs-read=' + script,
      ...(modelFixture ? ['--allow-fs-read=' + join(here, 'plugin_model_wire.fixture.mjs')] : []),
      '--import', url.href,
      host, pkg, workspaces], { cwd: pkg, env, stdio: ['pipe', 'pipe', 'pipe'] });
    let serial = 0, stderr = '', closing;
    const pending = new Map();
    child.stderr.on('data', data => { stderr += data; });
    const exit = new Promise(resolve => child.once('exit', resolve));
    child.once('exit', code => {
      for (const item of pending.values()) {
        clearTimeout(item.timer);
        item.reject(Error(`host exited ${code}: ${stderr}`));
      }
      pending.clear();
    });
    createInterface({ input: child.stdout }).on('line', line => {
      const response = JSON.parse(line);
      const item = pending.get(response.id);
      if (!item) return;
      if (response.modelDelta) {
        const { id, modelDelta } = response;
        Promise.resolve().then(() => item.onDelta(modelDelta)).then(() => {
          if (pending.get(id) !== item) return;
          child.stdin.write(JSON.stringify({ id, op: 'model.ack', params: { seq: modelDelta.seq } }) + '\n');
        }).catch(error => {
          clearTimeout(item.timer);
          pending.delete(id);
          child.stdin.write(JSON.stringify({ id: ++serial, op: 'cancel', params: { id } }) + '\n');
          item.reject(error);
        });
        return;
      }
      if (response.modelCall) {
        const { id, modelCall: call } = response;
        Promise.resolve().then(() => modelCall(call)).then(result => {
          if (pending.get(id) !== item) return;
          child.stdin.write(JSON.stringify({ id, op: 'model.result', params: { ...result, attempt: call.attempt } }) + '\n');
        }).catch(error => {
          clearTimeout(item.timer);
          pending.delete(id);
          item.reject(error);
        });
        return;
      }
      clearTimeout(item.timer);
      pending.delete(response.id);
      if (response.error) item.reject(Error(response.error + (modelFixture ? '\n' + stderr : '')));
      else item.resolve(response.result);
    });
    const request = (op, params = {}, onDelta) => new Promise((resolve, reject) => {
      const id = ++serial;
      const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
      pending.set(id, { resolve, reject, timer, onDelta });
      child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
    });
    const close = () => closing ??= (async () => {
      child.stdin.end();
      await exit;
      if (modelFixture) assert.doesNotMatch(stderr, /\[model-wire\]/);
      if (offlineImports) {
        assert.match(stderr, /\[market-audit:sandbox\].*"offlineImports":true.*"tools":"business-test"/);
        // Some bundled libraries probe optional modules in try/catch. Keep
        // the block and require the exact diagnostics on every startup.
        const blocked = stderr.split(/\r?\n/).filter(line => line.includes('[market-audit:blocked]'));
        assert.deepEqual(blocked, expectedDeniedImports.map(name => '[market-audit:blocked] ' + JSON.stringify('import ' + name)));
      }
    })();
    closers.push(close);
    const init = await request('init', { ...initParams, ...(initConfig !== undefined && { config: initConfig }) });
    if (offlineImports) assert.deepEqual(init.issues.toSorted(), expectedIssues.toSorted());
    else assert.deepEqual(init.issues, expectedIssues);
    return { pkg, home, workspace: join(workspaces, 'default'), init, request, close, restart: start,
      tool: (name, args = {}) => request('tool', { name, arguments: args, sessionId: 'offline-business' }) };
  };
  return start();
}
