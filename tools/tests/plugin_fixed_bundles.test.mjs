import assert from 'node:assert/strict';
import { lstat, mkdir, mkdtemp, readFile, rename, rm, symlink, writeFile } from 'node:fs/promises';
import { PluginLoader, parsePatch } from '../../app/src/main/assets/plugin_host/loader.mjs';
import { dirname, isAbsolute, join, relative, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const stateKey = Symbol.for('maple.fixed-bundle.fixture');
const suites = [
  ['dsh-finops-suite', 4], ['dsh-contract-suite', 2], ['dsh-check-pack', 53],
];
const fixtureRoot = join(here, 'plugin_host-fixtures', 'fixed-bundles');
const json = value => JSON.stringify(value, null, 2) + '\n';
const patch = rows => '- insert:\n' + rows.map(row =>
  '    - ' + Object.entries(row).map(([key, value]) => key + ': ' + JSON.stringify(value)).join('\n      ')).join('\n') + '\n';

function entrySource(name, inject = ['tools']) {
  return `const state = globalThis[Symbol.for('maple.fixed-bundle.fixture')];
const name = ${JSON.stringify(name)};
state.imports.push(name);
export const inject = ${JSON.stringify(inject)};
export async function apply(ctx, config) {
  await state.onApply?.(name, ctx);
  state.calls.push({ name, config, id: ctx.fiber.entry.options.id,
    entryName: ctx.fiber.entry.options.name, baseUrl: ctx.baseUrl,
    parentUrl: ctx.fiber.entry.parent.tree.ctx.baseUrl });
  ctx.tools.register({ name, handler: args => JSON.stringify({ name, args, config }) });
  ctx.on('ready', () => state.ready.push(name));
  ctx.on('dispose', () => state.cleaned.push(name));
}
`;
}

function inside(base, local) {
  const path = resolve(base, local);
  const rel = relative(base, path);
  assert.ok(rel && !rel.startsWith('..') && !isAbsolute(rel), 'fixture path stays under its owned base');
  return path;
}

async function remove(base, local) {
  await rm(inside(base, local), { recursive: true, force: true });
}

async function fixture(t, name = 'dsh-contract-suite') {
  const base = await mkdtemp(join(here, '.fixed-bundle-fixture-'));
  assert.equal(dirname(base), here);
  const dir = join(base, 'suite');
  const manifest = JSON.parse(await readFile(join(fixtureRoot, name, 'package.json'), 'utf8'));
  const originalPatch = await readFile(join(fixtureRoot, name, 'cordis.patch.yml'), 'utf8');
  const rows = parsePatch(originalPatch)[0].insert;
  const main = name === 'dsh-check-pack' ? 'lib/index.mjs' : './lib/plugin/index.js';
  const exported = './' + main.replace(/^\.\//u, '');
  const types = name === 'dsh-check-pack' ? './lib/index.d.mts' : './lib/plugin/index.d.ts';
  const state = { imports: [], calls: [], ready: [], cleaned: [] };
  globalThis[stateKey] = state;
  const f = { base, dir, name, manifest, originalPatch, rows, main, exported, types,
    names: rows.map(row => row.name), state, reports: [], loaders: [] };
  f.load = (passed = structuredClone(f.manifest), directory = f.dir) => {
    const loader = new PluginLoader(directory, passed, message => f.reports.push(message));
    f.loaders.push(loader);
    f.loader = loader;
    return loader;
  };
  f.member = (name = f.names.at(-1), local = '') => join(f.dir, 'node_modules', name, local);
  t.after(async () => {
    for (const loader of f.loaders) await loader.close();
    assert.equal(dirname(resolve(f.base)), here);
    await rm(f.base, { recursive: true, force: true });
    delete globalThis[stateKey];
  });
  await mkdir(dir);
  await writeFile(join(dir, 'package.json'), json(manifest));
  await writeFile(join(dir, 'cordis.patch.yml'), originalPatch);
  for (const member of f.names) {
    const child = { name: member, version: manifest.dependencies[member], type: 'module', main,
      exports: { '.': { types, default: exported } }, dsh: { bundle: { patch: './cordis.patch.yml' } } };
    await mkdir(dirname(f.member(member, exported)), { recursive: true });
    await writeFile(f.member(member, 'package.json'), json(child));
    await writeFile(f.member(member, 'cordis.patch.yml'), patch([{ id: member, name: member }]));
    await writeFile(f.member(member, exported), entrySource(member));
  }
  f.load();
  return f;
}

async function rootManifest(f, change, passed = true) {
  change(f.manifest);
  await writeFile(join(f.dir, 'package.json'), json(f.manifest));
  if (passed) f.loader.manifest = structuredClone(f.manifest);
}

async function memberManifest(f, change, name = f.names.at(-1)) {
  const path = f.member(name, 'package.json');
  const manifest = JSON.parse(await readFile(path, 'utf8'));
  change(manifest);
  await writeFile(path, json(manifest));
}

async function denied(t, change, expected) {
  const f = await fixture(t);
  await change(f);
  await assert.rejects(f.loader.start({ marker: 'must-not-run' }, f.base), expected);
  assert.deepEqual(f.state.imports, [], 'whole preflight finishes before the first import');
  assert.deepEqual(f.state.calls, []);
  assert.equal(f.loader.tools.size, 0);
  assert.equal(f.loader.entries.length, 0);
  return f;
}

for (const [name, count] of suites) test(`${name}: mounts all ${count} synthetic members with original ids and lifecycle`, async t => {
  const f = await fixture(t, name);
  const config = { marker: name, nested: { value: 7 } };
  const first = await f.loader.start(config, f.base);
  assert.equal(f.state.calls.length, count);
  assert.deepEqual(f.state.imports, f.names);
  assert.deepEqual(f.state.ready, f.names);
  assert.equal(first, f.loader.entries[0].fiber.ctx);
  assert.equal(f.loader.tools.size, count);
  assert.deepEqual(f.reports, []);
  assert.deepEqual([...f.loader.services.keys()].sort(), ['commands', 'loader', 'tools']);
  for (const [index, call] of f.state.calls.entries()) {
    assert.equal(call.name, f.rows[index].name);
    assert.equal(call.entryName, call.name);
    assert.equal(call.id, f.rows[index].id);
    assert.deepEqual(call.config, config);
    assert.equal(call.baseUrl, pathToFileURL(f.member(call.name, 'package.json')).href);
    assert.equal(call.parentUrl, pathToFileURL(join(f.dir, 'package.json')).href);
    assert.equal(f.loader.entries[index].fiber.uid, index + 1);
    const value = await f.loader.tool({ name: call.name, arguments: { echo: index } });
    assert.deepEqual(JSON.parse(value.text), { name: call.name, args: { echo: index }, config });
  }
  await f.loader.close();
  assert.deepEqual(f.state.cleaned, [...f.names].reverse());
  assert.equal(f.loader.tools.size, 0);
  assert.ok(f.loader.entries.every(entry => entry.disabled));
  await f.loader.close();
  assert.equal(f.state.cleaned.length, count);
});

test('ordinary root retains its own entry, config, tool dispatch, and cleanup', async t => {
  const f = await fixture(t);
  const manifest = { name: 'fixture-root', version: '1.0.0', type: 'module', main: './index.mjs' };
  await writeFile(join(f.dir, 'package.json'), json(manifest));
  await writeFile(join(f.dir, 'index.mjs'), entrySource(manifest.name));
  f.load(manifest);
  await f.loader.start({ marker: 'ordinary' });
  assert.deepEqual(f.state.imports, ['fixture-root']);
  assert.equal(f.state.calls[0].baseUrl, pathToFileURL(join(f.dir, 'package.json')).href);
  assert.equal(JSON.parse((await f.loader.tool({ name: 'fixture-root' })).text).config.marker, 'ordinary');
  await f.loader.close();
  assert.deepEqual(f.state.cleaned, ['fixture-root']);
});

for (const [name] of suites) {
  test(`${name}: another version keeps the original external-mount rejection`, async t => {
    const f = await fixture(t, name);
    await rootManifest(f, manifest => { manifest.version = '99.0.0'; });
    await f.loader.start();
    assert.deepEqual(f.state.imports, []);
    assert.equal(f.loader.entries.length, 0);
    assert.equal(f.reports.length, f.names.length);
    assert.ok(f.reports.every(message => message.startsWith('Unsupported external patch mount:')));
  });
  test(`${name}: another version retains an existing self entry`, async t => {
    const f = await fixture(t, name);
    await rootManifest(f, manifest => { manifest.version = '99.0.0'; manifest.main = './index.mjs'; });
    await writeFile(join(f.dir, 'index.mjs'), entrySource(name));
    await writeFile(join(f.dir, 'cordis.patch.yml'), patch([{ id: 'self', name }]));
    await f.loader.start({ marker: 'old-path' });
    assert.deepEqual(f.state.imports, [name]);
    assert.equal(f.state.calls[0].id, 'self');
    assert.equal(f.state.calls[0].config.marker, 'old-path');
    assert.deepEqual(f.reports, []);
  });
}

test('another root never receives fixed-suite private dependency resolution', async t => {
  const f = await fixture(t);
  await rootManifest(f, manifest => { manifest.name = 'fixture-other-root'; });
  await f.loader.start();
  assert.deepEqual(f.state.imports, []);
  assert.equal(f.loader.entries.length, 0);
  assert.ok(f.reports.every(message => message.startsWith('Unsupported external patch mount:')));
});

const rootCases = [
  ['disk name impersonation', f => rootManifest(f, m => { m.name = 'fixture-impostor'; }, false)],
  ['disk version differs', f => rootManifest(f, m => { m.version = '0.1.14'; }, false)],
  ['passed dependencies differ', async f => { delete f.loader.manifest.dependencies[f.names[0]]; }],
  ['missing direct dependency', f => rootManifest(f, m => { delete m.dependencies[f.names[0]]; })],
  ['additional direct dependency', f => rootManifest(f, m => { m.dependencies['fixture-extra'] = '1.0.0'; })],
  ['changed exact version', f => rootManifest(f, m => { m.dependencies[f.names[0]] = '0.0.0'; })],
  ['range replacing exact version', f => rootManifest(f, m => { m.dependencies[f.names[0]] = '^' + m.dependencies[f.names[0]]; })],
  ['npm alias replacing exact version', f => rootManifest(f, m => { m.dependencies[f.names[0]] = 'npm:fixture-alias@0.2.2'; })],
  ['path replacing dependency name', f => rootManifest(f, m => { m.dependencies['../outside'] = m.dependencies[f.names[0]]; delete m.dependencies[f.names[0]]; })],
  ['dependencies is an array', f => rootManifest(f, m => { m.dependencies = Object.entries(m.dependencies); })],
  ['root main introduced', f => rootManifest(f, m => { m.main = './index.mjs'; })],
  ['root exports introduced', f => rootManifest(f, m => { m.exports = './index.mjs'; })],
  ['root commonjs type', f => rootManifest(f, m => { m.type = 'commonjs'; })],
  ['root patch array', f => rootManifest(f, m => { m.dsh.bundle.patch = ['./cordis.patch.yml']; })],
  ['root patch parent path', f => rootManifest(f, m => { m.dsh.bundle.patch = '../outside.yml'; })],
  ['root patch absolute path', f => rootManifest(f, m => { m.dsh.bundle.patch = join(f.base, 'outside.yml'); })],
];
for (const [label, change] of rootCases) test('fixed root rejects ' + label, t => denied(t, change, /Fixed bundle/));

const patchCases = [
  ['missing final member', rows => rows.pop()],
  ['duplicate member', rows => rows.push({ ...rows[0] })],
  ['duplicate id', rows => { rows[1].id = rows[0].id; }],
  ['extra undeclared member', rows => rows.push({ id: 'fixture-extra', name: 'fixture-extra' })],
  ['member subpath', rows => { rows[0].name += '/lib/plugin/index.js'; }],
  ['parent path', rows => { rows[0].name = '../outside'; }],
  ['absolute path', rows => { rows[0].name = resolve('outside.mjs'); }],
  ['file url', rows => { rows[0].name = pathToFileURL(resolve('outside.mjs')).href; }],
  ['builtin name', rows => { rows[0].name = 'node:fs'; }],
  ['changed id', rows => { rows[0].id = 'changed-id'; }],
  ['reordered members', rows => rows.reverse()],
  ['missing id', rows => { delete rows[0].id; }],
  ['disabled true', rows => { rows[0].disabled = true; }],
  ['disabled false', rows => { rows[0].disabled = false; }],
  ['group option', rows => { rows[0].group = true; }],
  ['config option', rows => { rows[0].config = { marker: 'injected' }; }],
  ['meta option', rows => { rows[0].meta = {}; }],
  ['unknown option', rows => { rows[0].extra = 1; }],
];
for (const [label, change] of patchCases) test('root patch rejects ' + label, t => denied(t, async f => {
  const rows = structuredClone(f.rows);
  change(rows);
  await writeFile(join(f.dir, 'cordis.patch.yml'), patch(rows));
}, /Fixed bundle/));

for (const [label, text] of [
  ['empty sequence', '[]\n'], ['mapping', 'insert: []\n'],
  ['second operation', '- insert: []\n- insert: []\n'],
  ['other operation', '- insert: []\n  remove: fixture\n'],
  ['insert entries object', '- insert:\n    entries: []\n'],
  ['built in group', '- insert:\n    - id: group\n      name: cordis:group\n      group: true\n      config: []\n'],
]) test('root patch rejects ' + label, t => denied(t, f => writeFile(join(f.dir, 'cordis.patch.yml'), text), /Fixed bundle/));

const missingCases = [
  ['private node_modules', f => remove(f.base, 'suite/node_modules')],
  ['last private member', f => remove(f.base, 'suite/node_modules/' + f.names.at(-1))],
  ['last member manifest', f => remove(f.base, 'suite/node_modules/' + f.names.at(-1) + '/package.json')],
  ['last member patch', f => remove(f.base, 'suite/node_modules/' + f.names.at(-1) + '/cordis.patch.yml')],
  ['last member entry', f => remove(f.base, 'suite/node_modules/' + f.names.at(-1) + '/' + f.exported.slice(2))],
  ['root manifest', f => remove(f.base, 'suite/package.json')],
  ['root patch', f => remove(f.base, 'suite/cordis.patch.yml')],
];
for (const [label, change] of missingCases) test('preflight rejects missing ' + label, t => denied(t, change, /ENOENT/));

test('private resolver does not fall back to a correct parent node_modules', t => denied(t, async f => {
  const name = f.names.at(-1);
  await mkdir(join(f.base, 'node_modules'));
  await rename(f.member(name), join(f.base, 'node_modules', name));
}, /ENOENT/));

const memberCases = [
  ['name impersonation', m => { m.name = 'fixture-impostor'; }],
  ['wrong version', m => { m.version = '99.0.0'; }],
  ['commonjs type', m => { m.type = 'commonjs'; }],
  ['missing main', m => { delete m.main; }],
  ['alternate internal main', m => { m.main = './lib/plugin/alternate.js'; }],
  ['parent main', m => { m.main = '../outside.mjs'; }],
  ['absolute main', m => { m.main = resolve('outside.mjs'); }],
  ['file url main', m => { m.main = pathToFileURL(resolve('outside.mjs')).href; }],
  ['missing exports', m => { delete m.exports; }],
  ['string exports', m => { m.exports = m.main; }],
  ['alternate default export', m => { m.exports['.'].default = './lib/plugin/alternate.js'; }],
  ['parent default export', m => { m.exports['.'].default = '../outside.mjs'; }],
  ['condition redirect', m => { m.exports['.'].import = './lib/plugin/alternate.js'; }],
  ['missing types export', m => { delete m.exports['.'].types; }],
  ['changed types export', m => { m.exports['.'].types = '../outside.d.ts'; }],
  ['patch parent path', m => { m.dsh.bundle.patch = '../outside.yml'; }],
  ['patch array', m => { m.dsh.bundle.patch = ['./cordis.patch.yml']; }],
];
for (const [label, change] of memberCases) test('member manifest rejects ' + label,
  t => denied(t, f => memberManifest(f, change), /Fixed bundle member/));

for (const [label, change] of [
  ['third party', (rows, f) => { rows[0].name = f.names[0]; }],
  ['member subpath', rows => { rows[0].name += '/lib/plugin/index.js'; }],
  ['arbitrary path', rows => { rows[0].name = '../outside.mjs'; }],
  ['changed id', rows => { rows[0].id = 'changed-id'; }],
  ['extra row', rows => { rows.push({ ...rows[0] }); }],
  ['config', rows => { rows[0].config = {}; }],
  ['disabled', rows => { rows[0].disabled = true; }],
  ['group', rows => { rows[0].group = true; }],
]) test('member patch rejects ' + label, t => denied(t, async f => {
  const name = f.names.at(-1);
  const rows = [{ id: name, name }];
  change(rows, f);
  await writeFile(f.member(name, 'cordis.patch.yml'), patch(rows));
}, /Fixed bundle/));

test('oversized root patch is rejected before parsing', t => denied(t, f =>
  writeFile(join(f.dir, 'cordis.patch.yml'), '#'.repeat(128 * 1024 + 1)), /Bundle metadata exceeds/));
test('oversized member manifest is rejected before parsing', t => denied(t, f =>
  writeFile(f.member(undefined, 'package.json'), ' '.repeat(128 * 1024 + 1)), /Bundle metadata exceeds/));

for (const [label, local] of [
  ['root', () => 'suite'],
  ['node_modules', () => 'suite/node_modules'],
  ['member directory', f => 'suite/node_modules/' + f.names.at(-1)],
  ['member lib directory', f => 'suite/node_modules/' + f.names.at(-1) + '/lib'],
  ['root manifest', () => 'suite/package.json'],
  ['root patch', () => 'suite/cordis.patch.yml'],
  ['member manifest', f => 'suite/node_modules/' + f.names.at(-1) + '/package.json'],
  ['member patch', f => 'suite/node_modules/' + f.names.at(-1) + '/cordis.patch.yml'],
  ['member entry', f => 'suite/node_modules/' + f.names.at(-1) + '/' + f.exported.slice(2)],
]) test('preflight rejects symlink or junction at ' + label, async t => {
  const f = await fixture(t);
  const source = inside(f.base, local(f));
  const target = inside(f.base, 'link-target');
  const directory = (await lstat(source)).isDirectory();
  await rename(source, target);
  try { await symlink(target, source, directory ? 'junction' : 'file'); }
  catch (error) {
    if (['EPERM', 'EACCES', 'ENOSYS'].includes(error.code)) { t.skip(`file symlinks unavailable: ${error.code}`); return; }
    throw error;
  }
  await assert.rejects(f.loader.start(), /Bundle root|Bundle path/);
  assert.deepEqual(f.state.imports, []);
  assert.equal(f.loader.entries.length, 0);
});

test('preflight rejects a directory symlink within the same package', async t => {
  const f = await fixture(t);
  const source = f.member(undefined, 'lib');
  const target = f.member(undefined, 'real-lib');
  await rename(source, target);
  await symlink(target, source, 'junction');
  await assert.rejects(f.loader.start(), /Bundle path/);
  assert.deepEqual(f.state.imports, []);
});

test('preflight rejects a symlink ancestor above the suite root', async t => {
  const f = await fixture(t);
  const real = join(f.base, 'real-parent');
  const alias = join(f.base, 'alias-parent');
  await mkdir(real);
  await rename(f.dir, join(real, 'suite'));
  await symlink(real, alias, 'junction');
  f.load(structuredClone(f.manifest), join(alias, 'suite'));
  await assert.rejects(f.loader.start(), /Bundle root/);
  assert.deepEqual(f.state.imports, []);
});

test('each member is rechecked before import after a previous synthetic member runs', async t => {
  const f = await fixture(t);
  f.state.onApply = async name => {
    if (name === f.names[0]) await memberManifest(f, manifest => { manifest.version = '99.0.0'; });
  };
  await assert.rejects(f.loader.start(), /Fixed bundle member/);
  assert.deepEqual(f.state.imports, [f.names[0]]);
  assert.equal(f.loader.entries.length, 1);
  await f.loader.close();
  assert.equal(f.loader.tools.size, 0);
  assert.deepEqual(f.state.cleaned, [f.names[0]]);
});

test('resolution adds no service to satisfy a member requirement', async t => {
  const f = await fixture(t);
  await writeFile(f.member(f.names[0], f.exported), entrySource(f.names[0], ['tools', 'fixtureMissingService']));
  await f.loader.start();
  assert.deepEqual(f.state.imports, f.names);
  assert.deepEqual(f.state.calls.map(call => call.name), f.names.slice(1));
  assert.equal(f.loader.entries[0].disabled, true);
  assert.ok(f.reports.includes('Unsupported plugin services: fixtureMissingService'));
  assert.deepEqual([...f.loader.services.keys()].sort(), ['commands', 'loader', 'tools']);
});
