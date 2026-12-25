import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, preload } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const host = join(root, 'app/src/main/assets/plugin_host/host.mjs');
const qr = ['dsh-go-qr-workbench-1.0.0.tgz',
  'sha512-9NZxb1oUC9g7TL+DHYCBj8ygCmDWirKKvM9NCv3MOHpPjuyQo6oy+xbEce1NMETeh70e4o7vnCrL1AA7V1181A=='];
const scope = { sessionId: 'offline-qr-workbench' };
const sha = bytes => createHash('sha256').update(bytes).digest('hex');

async function fixture(t) {
  const directory = await mkdtemp(join(tmpdir(), 'maple-qr-workbench-'));
  const pkg = join(directory, 'package'), workspaces = join(directory, 'workspaces-package');
  const closers = [];
  t.after(async () => {
    for (const close of closers) await close();
    await rm(directory, { recursive: true, force: true });
  });
  const archive = join(root, 'work/dsh-go-audit-233/packages', qr[0]);
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), qr[1]);
  const prepared = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-B', '-X', 'utf8', '-c', `
import csv, json, sys
from pathlib import Path
import plugin_market_audit as audit
archive, directory = Path(sys.argv[1]), Path(sys.argv[2])
with (audit.ROOT / 'docs/DSH_PLUGIN_MATRIX.csv').open(encoding='utf-8-sig', newline='') as stream:
    row, = [row for row in csv.DictReader(stream) if row['包名'] == 'dsh-go-qr-workbench']
assert row['精确版本'] == '1.0.0'
assert row['SHA512-SRI'] == sys.argv[3] == 'sha512-' + audit.digest(archive, 'sha512', 'base64')
members, _ = audit.archive_members(archive)
audit.unpack(archive, directory, members)
package = directory / 'package'
originals = {name.removeprefix('package/'): audit.digest(package / name.removeprefix('package/'))
             for name, _, is_file in members if is_file}
manifest = audit.read_json(package / 'package.json')
assert (manifest['name'], manifest['version']) == ('dsh-go-qr-workbench', '1.0.0')
closure = {}
roots = audit.stage_dependencies(package, manifest['dependencies'], audit.locked_dependencies(), closure)
print(json.dumps({'roots': roots, 'closure': closure, 'originals': originals}))
`, archive, directory, qr[1]], { cwd: here, encoding: 'utf8' });
  assert.equal(prepared.status, 0, prepared.error?.message ?? prepared.stderr);
  const staged = JSON.parse(prepared.stdout);
  assert.deepEqual(staged.roots, { qrcode: '1.5.4', jsqr: '1.4.0', pngjs: '7.0.0', 'jpeg-js': '0.4.4' });
  assert.equal(Object.keys(staged.closure).length, 47);
  assert.equal(staged.closure['node_modules/qrcode/node_modules/pngjs'], '5.0.0');
  assert.equal(staged.closure['node_modules/pngjs'], '7.0.0');
  for (const location of Object.keys(staged.closure)) {
    const file = location + '/package.json';
    staged.originals[file] = sha(await readFile(join(pkg, file)));
  }
  const offline = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + preload,
    '--import', pathToFileURL(preload).href, '--input-type=module', '--eval', `
import assert from 'node:assert/strict';
assert.throws(() => fetch('https://offline.invalid/'), /Offline plugin test blocked/);
await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
assert.equal(process.permission.has('child'), false);
assert.equal(process.permission.has('worker'), false);
assert.equal(process.permission.has('addons'), false);
`], { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8' });
  assert.equal(offline.status, 0, offline.error?.message ?? offline.stderr);
  await mkdir(workspaces);
  const start = async () => {
    const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
      '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
      '--allow-fs-read=' + workspaces, '--allow-fs-write=' + workspaces,
      '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
      host, pkg, workspaces], { cwd: pkg, env: businessEnv(pkg), stdio: ['pipe', 'pipe', 'pipe'] });
    let serial = 0, stderr = '', lastInvoke = 0, closing;
    const pending = new Map();
    child.stderr.on('data', bytes => { stderr += bytes; });
    const exited = new Promise(resolve => child.once('exit', resolve));
    child.once('exit', code => {
      for (const item of pending.values()) {
        clearTimeout(item.timer);
        item.reject(Error(`QR host exited ${code}: ${stderr}`));
      }
      pending.clear();
    });
    createInterface({ input: child.stdout }).on('line', line => {
      const response = JSON.parse(line), item = pending.get(response.id);
      if (!item) return;
      clearTimeout(item.timer);
      pending.delete(response.id);
      if (response.error) item.reject(Error(response.error)); else item.resolve(response.result);
    });
    const request = async (op, params = {}) => {
      if (op === 'invoke' || op === 'picker.complete') {
        const delay = 270 - (Date.now() - lastInvoke);
        if (delay > 0) await new Promise(resolve => setTimeout(resolve, delay));
        lastInvoke = Date.now();
      }
      return new Promise((resolve, reject) => {
        const id = ++serial;
        const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
        pending.set(id, { resolve, reject, timer });
        child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
      });
    };
    const close = () => closing ??= (async () => { child.stdin.end(); await exited; })();
    closers.push(close);
    const init = await request('init', { locale: 'en' });
    assert.deepEqual(init.issues, []);
    assert.equal(init.native.state, 'ok');
    assert.deepEqual(init.native.contributes.panels.map(panel => [panel.id, panel.ready]), [['qr', true]]);
    assert.deepEqual(init.native.contributes['composer.tools'].map(tool => [tool.id, tool.ready]), [['qr-gen', true], ['qr-scan', true]]);
    const invoke = (id, params = {}) => request('invoke', { id, surface: 'composer.tools', scope, locale: 'en', userGesture: true, ...params });
    return { init, request, close, restart: start, directory, pkg,
      generate: context => invoke('qr-gen', { context }),
      choose: () => invoke('qr-scan'),
      panel: action => invoke('qr', { surface: 'panel', action }),
      view: async () => {
        const result = await request('view', { id: 'qr', scope, locale: 'en' });
        assert.deepEqual(result.issues, []);
        return result;
      },
      assertOriginals: async () => {
        for (const [file, digest] of Object.entries(staged.originals)) assert.equal(sha(await readFile(join(pkg, file))), digest, file);
      } };
  };
  return start();
}

function effects(response) {
  assert.deepEqual(response.issues, []);
  return response.effects;
}

function png(url) {
  assert.match(url, /^data:image\/png;base64,[A-Za-z0-9+/]+={0,2}$/);
  const bytes = Buffer.from(url.slice('data:image/png;base64,'.length), 'base64');
  assert.deepEqual(bytes.subarray(0, 8), Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]));
  assert.equal(bytes.subarray(12, 16).toString(), 'IHDR');
  assert.equal(bytes.readUInt32BE(16), 280);
  assert.equal(bytes.readUInt32BE(20), 280);
  return bytes;
}

async function scan(p, bytes) {
  const effect = effects(await p.choose()).find(effect => effect.type === 'pickFile');
  assert.ok(effect?.request);
  assert.equal(effect.maxFiles, 1);
  const begin = await p.request('picker.begin', { request: effect.request, name: 'saved-qr.png', mediaType: 'image/png', bytes: bytes.length });
  assert.ok(begin.chunkBytes > 0);
  for (let offset = 0; offset < bytes.length; offset += begin.chunkBytes) {
    await p.request('picker.chunk', { upload: begin.upload, data: bytes.subarray(offset, offset + begin.chunkBytes).toString('base64') });
  }
  const uploaded = await p.request('picker.end', { upload: begin.upload });
  assert.equal(uploaded.file.name, 'saved-qr.png');
  assert.equal(uploaded.file.bytes, bytes.length);
  const result = await p.request('picker.complete', { request: effect.request, status: 'selected' });
  // The original bridge allows only patch, refresh and toast from a file callback.
  assert.deepEqual(result.issues, [{ path: '/runtime/effects/0', code: 'bad-effect', severity: 'warn',
    message: 'copy is not allowed in a file selection callback' }]);
  assert.deepEqual(result.effects, [{ type: 'toast', text: 'QR decoded and copied' }]);
  await assert.rejects(p.request('picker.complete', { request: effect.request, status: 'selected' }), /No active file selection/);
}

test('original QR workbench generates, copies and decodes a saved PNG with upstream callback limits across host restart',
  { skip: !available(qr), timeout: 30000 }, async t => {
    const first = await fixture(t);
    assert.match((await first.view()).data.text, /^Copy text then tap/);
    assert.deepEqual(effects(await first.generate({ clipboard: ' \t ', draft: '\n ' })), [{ type: 'toast', text: 'No text in clipboard or draft' }]);
    const source = 'Maple Code 🍁\n二维码 · offline round trip';
    assert.deepEqual(effects(await first.generate({ clipboard: '  ' + source + ' \n', draft: 'Clipboard takes precedence' })), [
      { type: 'open', page: 'panel:qr' }, { type: 'toast', text: 'QR code generated' },
    ]);
    const view = await first.view();
    assert.equal(view.data.text, 'Content: ' + source.replace(/\s+/g, ' '));
    assert.ok(view.view.children.some(node => node.type === 'image' && node.src?.$ === 'data.qr'));
    const saved = join(first.directory, 'saved-qr.png');
    await writeFile(saved, png(view.data.qr));
    // Verify the actual image payload with the original dependencies in a read-only process.
    const decoded = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + first.pkg,
      '--allow-fs-read=' + saved, '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
      '--input-type=module', '--eval', `
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(${JSON.stringify(pathToFileURL(join(first.pkg, 'package.json')).href)});
const { PNG } = require('pngjs'), jsQR = require('jsqr');
const image = PNG.sync.read(readFileSync(process.argv[1]));
const result = jsQR(new Uint8ClampedArray(image.data.buffer, image.data.byteOffset, image.data.length), image.width, image.height);
assert.ok(result);
process.stdout.write(JSON.stringify({ text: result.data, width: image.width, height: image.height }));
`, saved], { cwd: first.pkg, env: businessEnv(first.pkg), encoding: 'utf8' });
    assert.equal(decoded.status, 0, decoded.error?.message ?? decoded.stderr);
    assert.deepEqual(JSON.parse(decoded.stdout), { text: source, width: 280, height: 280 });
    assert.deepEqual(effects(await first.panel('copy')), [{ type: 'copy', text: source }, { type: 'toast', text: 'Copied' }]);
    const regenerated = effects(await first.panel('regen'));
    assert.equal(regenerated.find(effect => effect.type === 'patch').data.qr, view.data.qr);
    assert.deepEqual(regenerated.find(effect => effect.type === 'toast'), { type: 'toast', text: 'Regenerated' });
    // Scanning the saved image must leave the current, different panel content unchanged.
    const other = 'Different draft B — 第二份';
    effects(await first.generate({ clipboard: ' \t', draft: '  ' + other + '  ' }));
    assert.deepEqual(effects(await first.panel('copy')), [{ type: 'copy', text: other }, { type: 'toast', text: 'Copied' }]);
    await scan(first, await readFile(saved));
    assert.equal((await first.view()).data.text, 'Content: ' + other);
    await first.close();
    const reopened = await first.restart();
    assert.deepEqual(reopened.init.native.contributes, first.init.native.contributes);
    assert.match((await reopened.view()).data.text, /^Copy text then tap/);
    assert.deepEqual(effects(await reopened.panel('copy')), [{ type: 'toast', text: 'Nothing to copy' }]);
    await scan(reopened, await readFile(saved));
    assert.deepEqual(effects(await reopened.panel('copy')), [{ type: 'toast', text: 'Nothing to copy' }]);
    await reopened.assertOriginals();
  });
