import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { access, mkdtemp, readFile, rm } from 'node:fs/promises';
import { registerHooks, stripTypeScriptTypes } from 'node:module';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { PluginSettings, SettingsConflictError, plainConfig, redactSecrets } from '../../app/src/main/assets/plugin_host/plugin-settings.mjs';
import { PluginStorage } from '../../app/src/main/assets/plugin_host/native/storage.js';
import { jsonSchema } from '../../app/src/main/assets/plugin_host/loader.mjs';

const vendor = new URL('../../app/src/main/assets/plugin_host/vendor/', import.meta.url);
registerHooks({ resolve(specifier, context, next) {
  const file = new Map([['@deepseek-ai/cosmokit', 'cosmokit.mjs'], ['@deepseek-ai/schemastery', 'schemastery.mjs']]).get(specifier);
  return file ? { url: new URL(file, vendor).href, shortCircuit: true } : next(specifier, context);
} });
const { default: z } = await import(new URL('schemastery.mjs', vendor).href);

function fixture(t, options = {}) {
  const saved = new Map(), writes = [], events = [], issues = [], cleanups = [];
  const storage = options.storage ?? {
    async get(key) { return structuredClone(saved.get(key)); },
    async set(key, value) { writes.push(structuredClone(value)); saved.set(key, structuredClone(value)); },
  };
  const loader = { manifest: { name: 'settings-fixture' },
    own(dispose) { cleanups.push(dispose); return dispose; },
    async emit(...args) { events.push(args); }, report(message) { issues.push(message); } };
  const settings = new PluginSettings(loader, { storage, jsonSchema });
  let serial = 0;
  const context = ns => {
    const ctx = { fiber: { uid: ++serial, entry: { options: { id: ns } } },
      effect(callback) { const off = callback(); cleanups.push(off); return off; } };
    ctx.fiber.ctx = ctx;
    return ctx;
  };
  t.after(async () => { for (const off of cleanups.reverse()) await off(); });
  return { settings, loader, storage, saved, writes, events, issues, context,
    async mount(schema, config = {}, ns = 'fixture', options) {
      const ctx = context(ns), value = await settings.prepare(ctx, schema, config, options);
      return { ctx, value, service: settings.serviceFor(ctx) };
    } };
}

test('entry config is a detached snapshot and only follows committed settings', async t => {
  const f = fixture(t);
  const { ctx, service } = await f.mount(z.object({ rules: z.array(z.string()).default([]).volatile() }));
  const options = ctx.fiber.entry.options;
  const old = options.config;
  old.rules.push('local');
  assert.deepEqual(options.config.rules, []);
  await service.update('fixture', { rules: ['committed'] });
  assert.deepEqual(options.config.rules, ['committed']);
  assert.deepEqual(old.rules, ['local']);
  f.storage.set = async () => { throw Error('storage full'); };
  await assert.rejects(service.update('fixture', { rules: ['failed'] }), /storage full/);
  assert.deepEqual(options.config.rules, ['committed']);
  await f.settings.close();
  assert.equal(options.config, undefined);
});

test('configure is an instance policy with duplicate protection and effect-owned release', async t => {
  const f = fixture(t), schema = z.object({ enabled: z.boolean().default(true).volatile(), fixed: z.string().default('ordinary') });
  const a = await f.mount(schema, {}, 'composer-history');
  const b = await f.mount(schema, {}, 'ticktick');
  assert.equal(a.service.writable, true);
  const off = a.service.configure({ auto: false }, a.ctx.fiber);
  assert.throws(() => a.service.configure({ auto: true }), /already configured/);
  assert.deepEqual(f.settings.describe().map(row => [row.ns, row.autoGenerate, row.value]), [
    ['composer-history', false, { enabled: true }], ['ticktick', true, { enabled: true }],
  ]);
  assert.throws(() => a.service.configure({ auto: false }, { ctx: { fiber: {} } }), /not an active/);
  await a.service.update('composer-history', { enabled: false });
  assert.equal(a.value.enabled.get(), false);
  assert.equal(b.value.enabled.get(), true);
  off(); off();
  assert.equal(f.settings.describe()[0].autoGenerate, true);
  const reclaim = a.service.configure({ auto: true });
  reclaim();
  assert.equal(f.settings.jsonDescribe()[0].schema.properties.enabled.type, 'boolean');
  assert.equal(f.settings.jsonDescribe()[0].schema.properties.fixed, undefined);
});

test('live writes retain reference identity, immutable values, per-fiber listeners and ordered revisions', async t => {
  const f = fixture(t), schema = z.object({ rules: z.array(z.object({ name: z.string() })).default([]).volatile() });
  const a = await f.mount(schema, {}, 'a'), b = await f.mount(schema, {}, 'b');
  const reference = a.value.rules, seen = [];
  f.settings.onVolatile(a.ctx, paths => seen.push([paths, reference.get().map(row => row.name)]));
  f.settings.onVolatile(b.ctx, () => assert.fail('other plugin instance received a volatile update'));
  await Promise.all([f.settings.update('a', { rules: [{ name: 'one' }] }), f.settings.update('a', { rules: [{ name: 'two' }] })]);
  assert.equal(a.value.rules, reference);
  assert.deepEqual(seen, [[[['rules']], ['one']], [[['rules']], ['two']]]);
  assert.ok(Object.isFrozen(reference.get()));
  assert.ok(Object.isFrozen(reference.get()[0]));
  assert.throws(() => { reference.get()[0].name = 'mutated'; }, TypeError);
  const row = f.settings.describe().find(row => row.ns === 'a');
  assert.equal(row.revision, 2);
  await assert.rejects(f.settings.update('a', { rules: [] }, 0), error => error instanceof SettingsConflictError && error.expected === 0 && error.actual === 2);
  assert.equal(f.writes.length, 2);
  await f.settings.update('a', { rules: [{ name: 'two' }] }, 2);
  assert.equal(f.writes.length, 2);
});

test('writes validate the full Config and wait for successful persistence before changing references', async t => {
  let release, fail = false;
  const gate = new Promise(resolve => { release = resolve; });
  const f = fixture(t, { storage: { async get() {}, async set() { await gate; if (fail) throw Error('disk full'); } } });
  const a = await f.mount(z.object({ count: z.number().min(1).max(4).default(1).volatile(), fixed: z.string().default('keep') }));
  await assert.rejects(f.settings.update('fixture', { count: 5 }), /at most|less than|4/);
  await assert.rejects(f.settings.update('fixture', { fixed: 'changed' }), /not volatile/);
  const pending = f.settings.update('fixture', { count: 2 });
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(a.value.count.get(), 1);
  fail = true;
  release();
  await assert.rejects(pending, /disk full/);
  assert.equal(a.value.count.get(), 1);
  assert.equal(f.settings.describe()[0].revision, 0);
  fail = false;
  await f.settings.update('fixture', { count: 3 });
  assert.equal(a.value.count.get(), 3);
});

test('redacted descriptors strip secrets from values, layers and schema defaults without mutating Config', async t => {
  const f = fixture(t), schema = z.object({
    token: z.string().default('schema-secret').role('secret').volatile(),
    nested: z.object({ password: z.string().role('secret'), label: z.string().default('label') }).default({ password: 'nested-secret' }).volatile(),
    fixed: z.string().default('ordinary-secret'),
  });
  const a = await f.mount(schema, { token: 'app-secret' });
  assert.equal(a.value.token.get(), 'app-secret');
  assert.equal(f.writes.length, 0);
  await f.settings.update('fixture', { nested: { label: 'changed' } });
  const visible = f.settings.describe({ redactSecrets: true })[0];
  const json = JSON.stringify(visible);
  for (const secret of ['schema-secret', 'app-secret', 'nested-secret', 'ordinary-secret']) assert.ok(!json.includes(secret));
  assert.deepEqual(visible.value, { nested: { label: 'changed' } });
  assert.deepEqual(visible.secrets, [{ path: ['token'], set: true }, { path: ['nested', 'password'], set: true }]);
  assert.equal(schema.dict.token.meta.default, 'schema-secret');
  assert.equal(schema.dict.token.meta.volatile, true);
  assert.ok(!JSON.stringify(f.writes).includes('app-secret'));
  assert.ok(!JSON.stringify(f.writes).includes('nested-secret'));
  const direct = redactSecrets(z.array(z.object({ token: z.string().role('secret'), label: z.string() })), [{ token: 'hidden', label: 'shown' }]);
  assert.deepEqual(direct, { value: [{ label: 'shown' }], secrets: [{ path: ['0', 'token'], set: true }] });
  assert.equal(redactSecrets(z.union([z.object({ token: z.string().role('secret') }), z.string()]), 'ordinary-value').value, 'ordinary-value');
});

test('path mutations preserve hidden fields, reset inherited values and splice arrays', async t => {
  const f = fixture(t), schema = z.object({
    token: z.string().role('secret').default('').volatile(),
    group: z.object({ password: z.string().role('secret'), label: z.string().default('base') }).default({ password: 'base-password' }).volatile(),
    ids: z.array(z.string()).default(['a', 'b']).volatile(),
  });
  const a = await f.mount(schema, { token: 'base-token', group: { password: 'base-password', label: 'composition' } });
  await f.settings.mutate('fixture', [{ op: 'set', path: ['group', 'label'], value: 'edited' }, { op: 'unset', path: ['ids', '0'] }]);
  assert.deepEqual(plainConfig(a.value), { token: 'base-token', group: { password: 'base-password', label: 'edited' }, ids: ['b'] });
  assert.ok(!JSON.stringify(f.writes).includes('base-password'));
  assert.ok(!JSON.stringify(f.writes).includes('base-token'));
  await f.settings.mutate('fixture', [{ op: 'unset', path: ['group', 'label'] }, { op: 'unset', path: ['ids'] }]);
  assert.equal(a.value.group.get().label, 'composition');
  assert.deepEqual(a.value.ids.get(), ['a', 'b']);
  await f.settings.mutate('fixture', [{ op: 'set', path: ['token'], value: 'new-token' }]);
  await f.settings.replace('fixture', { ids: ['one'] });
  assert.equal(a.value.token.get(), 'base-token');
  assert.deepEqual(a.value.ids.get(), ['one']);
  await assert.rejects(f.settings.mutate('fixture', [{ op: 'set', path: ['ids', '5'], value: 'bad' }]), /out of range/);
});

test('secret arrays accept explicit replacement without copying hidden values during partial edits', async t => {
  const f = fixture(t);
  const a = await f.mount(z.object({ accounts: z.array(z.object({ token: z.string().role('secret'), label: z.string() })).volatile() }), {
    accounts: [{ token: 'unchanged-secret', label: 'original' }],
  });
  await assert.rejects(f.settings.mutate('fixture', [{ op: 'set', path: ['accounts', '0', 'label'], value: 'edited' }]), /whole-array replacement/);
  assert.equal(f.writes.length, 0);
  assert.equal(a.value.accounts.get()[0].label, 'original');
  await f.settings.mutate('fixture', [{ op: 'set', path: ['accounts'], value: [{ token: 'submitted-secret', label: 'edited' }] }]);
  assert.equal(a.value.accounts.get()[0].token, 'submitted-secret');
  assert.ok(!JSON.stringify(f.writes).includes('unchanged-secret'));
});

test('JSON inputs reject prototype paths, exotic objects and lossy values', async t => {
  const f = fixture(t);
  await f.mount(z.object({ value: z.any().volatile() }));
  for (const value of [new Date(), new Map(), 1n, NaN, Infinity, [undefined], () => {}]) {
    await assert.rejects(f.settings.update('fixture', { value }), /JSON data/);
  }
  const cyclic = {}; cyclic.self = cyclic;
  await assert.rejects(f.settings.update('fixture', { value: cyclic }), /JSON data/);
  await assert.rejects(f.settings.update('fixture', JSON.parse('{"__proto__":{"polluted":true}}')), /Invalid plugin settings key/);
  await assert.rejects(f.settings.mutate('fixture', [{ op: 'set', path: ['value', '__proto__', 'polluted'], value: true }]), /Invalid settings mutation/);
  await assert.rejects(f.settings.mutate('fixture', [{ op: 'set', path: ['value'], value: undefined }]), /Invalid settings mutation/);
  assert.equal({}.polluted, undefined);
});

test('existing PluginStorage persists only explicit overrides and isolates packages with the same namespace', async t => {
  const root = await mkdtemp(join(tmpdir(), 'maple-plugin-settings-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const backend = new PluginStorage({ rootDir: root });
  const schema = z.object({ token: z.string().role('secret').default('').volatile(), offline: z.boolean().default(false).volatile() });
  const first = fixture(t, { storage: backend.forPlugin('plugin-a') });
  await first.mount(schema, { token: 'app-token' }, 'same-entry');
  await first.settings.update('same-entry', { offline: true });
  await first.settings.close();
  const raw = await readFile(join(backend.pkgDir('plugin-a'), 'global.json'), 'utf8');
  assert.ok(!raw.includes('app-token'));
  const restarted = fixture(t, { storage: backend.forPlugin('plugin-a') });
  const next = await restarted.mount(schema, { token: 'app-token' }, 'same-entry');
  assert.equal(next.value.offline.get(), true);
  const other = fixture(t, { storage: backend.forPlugin('plugin-b') });
  assert.equal((await other.mount(schema, {}, 'same-entry')).value.offline.get(), false);
  const overridden = fixture(t, { storage: backend.forPlugin('plugin-a') });
  assert.equal((await overridden.mount(schema, { offline: false }, 'same-entry', { overrides: { offline: false } })).value.offline.get(), false);
  await assert.rejects(overridden.settings.update('same-entry', { offline: true }), /overridden by application/);
});

test('child Config validation does not register a second profile namespace and disposal removes listeners', async t => {
  const f = fixture(t), schema = z.object({ enabled: z.boolean().default(true).volatile() });
  const a = await f.mount(schema);
  const child = await f.mount(schema, { enabled: false }, 'fixture', { register: false });
  assert.equal(child.value.enabled.get(), false);
  assert.equal(f.settings.describe().length, 1);
  const off = f.settings.onVolatile(a.ctx, () => assert.fail('disposed listener fired'));
  off(); off();
  await f.settings.update('fixture', { enabled: false });
  await f.settings.close();
  assert.equal(a.service.writable, false);
  assert.deepEqual(f.settings.describe(), []);
  await assert.rejects(f.settings.update('fixture', { enabled: true }), /No configurable/);
  assert.throws(() => a.service.configure({ auto: true }), /not an active/);
});

test('hybrid plugins with a live Config do not attempt a second legacy registration', async t => {
  const f = fixture(t);
  const owner = await f.mount(z.object({ live: z.boolean().default(true).volatile() }), {}, 'owner');
  assert.equal('register' in owner.service, false);
  await owner.service.update('owner', { live: false });
  assert.equal(owner.value.live.get(), false);
});

test('legacy registered scopes resolve defaults and base, notify after writes, and release independently', async t => {
  const f = fixture(t);
  const owner = await f.mount(z.object({ live: z.boolean().default(true) }), {}, 'owner');
  const schema = z.object({ enabled: z.boolean().default(true), scale: z.number().min(.5).max(4).default(1) });
  const scope = owner.service.register('desktop-pet', schema, { base: { scale: 1.25 } });
  assert.deepEqual(scope.get(), { enabled: true, scale: 1.25 });
  assert.deepEqual(owner.service.get('desktop-pet'), scope.get());
  const detached = scope.get(); detached.enabled = false;
  assert.equal(scope.get().enabled, true);
  assert.throws(() => owner.service.register('desktop-pet', schema), /already registered/);
  const seen = [], off = scope.watch(next => seen.push(next));
  await scope.update({ enabled: false });
  assert.deepEqual(seen, [{ enabled: false, scale: 1.25 }]);
  await assert.rejects(scope.update({ scale: 7 }), /at most|less than|4/);
  assert.equal(scope.get().scale, 1.25);
  off(); off();
  await scope.update({ enabled: true });
  assert.equal(seen.length, 1);
  assert.deepEqual(f.writes.at(-1).user, { enabled: true });
  await scope.dispose();
  assert.throws(() => scope.get(), /No configurable/);
  const releasePolicy = owner.service.configure({ auto: false });
  releasePolicy();
  const replacement = owner.service.register('desktop-pet', schema);
  await assert.rejects(scope.update({ enabled: false }), /No configurable/);
  await assert.rejects(scope.replace({ enabled: false }), /No configurable/);
  assert.equal(replacement.get().enabled, true);
});

test('legacy scopes restore synchronously from the existing plugin storage after prepare', async t => {
  const root = await mkdtemp(join(tmpdir(), 'maple-plugin-settings-legacy-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const backend = new PluginStorage({ rootDir: root });
  const schema = z.object({ enabled: z.boolean().default(true), token: z.string().role('secret').default('') });
  const first = fixture(t, { storage: backend.forPlugin('pet') });
  const a = await first.mount(z.object({}), {}, 'owner');
  const scope = a.service.register('desktop-pet', schema, { base: { token: 'base-secret' } });
  await scope.update({ enabled: false });
  await first.settings.close();
  const raw = await readFile(join(backend.pkgDir('pet'), 'global.json'), 'utf8');
  assert.ok(!raw.includes('base-secret'));
  const second = fixture(t, { storage: backend.forPlugin('pet') });
  const b = await second.mount(undefined, {}, 'owner');
  const restored = b.service.register('desktop-pet', schema, { base: { token: 'base-secret' } });
  assert.deepEqual(restored.get(), { enabled: false, token: 'base-secret' });
});

test('published pet settings wiring keeps its synchronous startup and legacy scope watcher', async t => {
  const archive = new URL('../../work/dsh-go-audit-233/packages/dsh-pet-remielle-desktop-1.4.2.tgz', import.meta.url);
  try { await access(archive); } catch { t.skip('Original package audit corpus is not present'); return; }
  const bytes = await readFile(archive);
  assert.equal(createHash('sha512').update(bytes).digest('base64'), 'i9XRVm1Z6cflkIAzgNdbHpjgMFA32MVTYAN7v0+1O0auRYyvxQei/Gheh15Rl6Nsq7S6FOQYUm26u6uNfwq+jw==');
  const result = spawnSync('tar', ['-xOf', fileURLToPath(archive), 'package/lib/index.js'], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
  const source = result.stdout;
  const configStart = source.indexOf('const DESKTOP_PET_SETTINGS_NS =');
  const configEnd = source.indexOf('//#endregion', configStart);
  const wiringStart = source.indexOf('function installPetSettings(');
  const wiringEnd = source.indexOf('//#endregion', wiringStart);
  assert.ok(configStart >= 0 && configEnd > configStart && wiringStart >= 0 && wiringEnd > wiringStart);
  const code = "import z from '@deepseek-ai/schemastery';\n" + source.slice(configStart, configEnd) + source.slice(wiringStart, wiringEnd) + '\nexport { Config, installPetSettings };';
  const original = await import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'));
  const f = fixture(t), owner = await f.mount(original.Config, {}, 'dsh-pet-remielle-desktop');
  const seen = [], base = { petId: 'remielle', availablePets: [{ id: 'remielle', displayName: 'Remielle' }] };
  const handle = original.installPetSettings(owner.service, base, next => seen.push(next));
  assert.equal(seen.length, 1);
  assert.equal(seen[0].enabled, true);
  assert.equal(seen[0].petScale, 1);
  assert.equal(seen[0].hideWhenIdle, false);
  assert.equal(seen[0].petId, 'remielle');
  assert.deepEqual(seen[0].availablePets, base.availablePets);
  await handle.update({ enabled: false, petScale: 1.5 });
  assert.equal(seen.length, 2);
  assert.equal(seen[1].enabled, false);
  assert.equal(seen[1].petScale, 1.5);
  handle.dispose();
  await handle.update({ enabled: true });
  assert.equal(seen.length, 2);
});

test('the four published Config modules resolve their actual live fields and constraints', async t => {
  const directory = new URL('../../work/dsh-go-audit-233/packages/', import.meta.url);
  try { await access(directory); } catch { t.skip('Original package audit corpus is not present'); return; }
  const sources = [
    ['dsh-composer-history-0.8.32.tgz', 'package/src/client/config.ts', 'composer-history', 'juRNP4J09G9aQ8QS9rVhRiBrSBq6poCUoGsC+fjDOrDvWmMHBYD3yqIku4lpAw1JXrvusCdDoxgt726sn9g0Mw=='],
    ['dsh-fund-research-0.6.2.tgz', 'package/src/config.ts', 'dsh-fund-research', 'UcjYqPj8lrCYrV0X9EhEvlUFVaxa4/+9oR9/WHFTXsnHV8/AvwSL7l7UbFzvSbrdkBYBbLG3GnbcNFV3Exb+/g=='],
    ['dsh-output-styles-0.8.15.tgz', 'package/src/config.ts', 'perrylink-output-styles', 'u2MDNp5Y7D04VUfGr9MvdVoD11LSNfUXKaMcbP1p8ssG3MpIqdifRjVINjniSDi2UsN/wzsUZisgLKIecQkgmw=='],
    ['dsh-dida-0.2.15.tgz', 'package/src/config.ts', 'ticktick', 'aCnAzNUDFc+JzkEtkJ2loLqNZnwT/WeZ3vOAyAvF+n1QEvbZMrmSePfg+lKlyRMM9VlK5p69Ean4IwgrSmA93g=='],
  ];
  const f = fixture(t), mounted = [];
  // SHA-512 values are pinned by docs/DSH_PLUGIN_MATRIX.csv; verify before executing package code.
  for (const [archive, member, ns, digest] of sources) {
    const bytes = await readFile(new URL(archive, directory));
    assert.equal(createHash('sha512').update(bytes).digest('base64'), digest, `${archive} integrity`);
    const result = spawnSync('tar', ['-xOf', fileURLToPath(new URL(archive, directory)), member], { encoding: 'utf8' });
    assert.equal(result.status, 0, result.stderr);
    const code = stripTypeScriptTypes(result.stdout);
    const original = await import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'));
    mounted.push(await f.mount(original.Config, {}, ns));
  }
  const rows = f.settings.jsonDescribe();
  assert.equal(Object.keys(rows[0].schema.properties).length, Object.keys(plainConfig(mounted[0].value)).length);
  assert.deepEqual(Object.keys(rows[1].schema.properties), ['promptSection', 'offline', 'styleQuotes']);
  assert.deepEqual(Object.keys(rows[2].schema.properties), ['defaultStyle', 'rules']);
  assert.deepEqual(Object.keys(rows[3].schema.properties), ['token', 'tokenFile', 'mcpUrl', 'protectedTaskIds']);
  assert.equal(rows[3].schema.properties.token.writeOnly, true);
  await f.settings.update('dsh-fund-research', { offline: true });
  assert.equal(mounted[1].value.offline.get(), true);
  await f.settings.update('perrylink-output-styles', { defaultStyle: 'concise', rules: [{ style: 'concise' }] });
  assert.equal(mounted[2].value.defaultStyle.get(), 'concise');
  await f.settings.update('ticktick', { token: 'new-token', protectedTaskIds: ['task-one'] });
  assert.equal(mounted[3].value.token.get(), 'new-token');
  assert.deepEqual(mounted[3].value.protectedTaskIds.get(), ['task-one']);
  await assert.rejects(f.settings.update('ticktick', { mcpUrl: '   ' }), /pattern|match/);
});
