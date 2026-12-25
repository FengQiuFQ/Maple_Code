import assert from 'node:assert/strict';
import { link, mkdtemp, mkdir, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import { test } from 'node:test';
import { pathToFileURL } from 'node:url';
import { PluginSkillServices } from '../../app/src/main/assets/plugin_host/skill-services.mjs';

async function fixture(t, limits) {
  const temporary = await mkdtemp(join(tmpdir(), 'maple-plugin-skills-'));
  const root = join(temporary, 'package');
  await mkdir(root);
  const reports = [];
  const registry = new PluginSkillServices(root, { report: message => reports.push(message), limits });
  t.after(async () => { await registry.close(); await rm(temporary, { recursive: true, force: true }); });
  const file = async (path, content) => {
    const absolute = join(root, path);
    await mkdir(dirname(absolute), { recursive: true });
    await writeFile(absolute, content);
    return absolute;
  };
  return { registry, root, temporary, file, reports };
}

const inline = (name = 'example', extra = {}) => ({ name, description: 'Actual skill description', content: '# Actual body\n中文😀', ...extra });

test('a pinned member skill exposes its file only, without opening the dependency tree', async t => {
  const { registry, root, file } = await fixture(t);
  const memberSkill = 'node_modules/checker/skills/example';
  const path = await file(memberSkill + '/SKILL.md', 'original');
  await assert.rejects(registry.read(path), /Skill asset is private/);
  const scoped = new PluginSkillServices(root, { memberSkill });
  t.after(() => scoped.close());
  assert.equal(await scoped.read(path), 'original');
  for (const other of [memberSkill + '/extra.md', 'node_modules/checker/package.json', 'node_modules/other/skills/example/SKILL.md']) {
    await assert.rejects(scoped.read(await file(other, 'unrelated')), /Skill asset is private/);
  }
  await link(path, join(root, 'alias'));
  await assert.rejects(scoped.read(path), /package-owned/);
});

test('inline skills return separate catalog metadata and actual content, with idempotent removal', async t => {
  const { registry } = await fixture(t);
  const dispose = registry.register(inline());
  assert.equal(registry.count, 1);
  const snapshot = await registry.snapshot();
  assert.deepEqual(snapshot, { complete: true, issues: [], skills: [{ name: 'example',
    description: 'Actual skill description', invocation: { modelInvocable: true, userInvocable: true },
    provider: 'runtime', source: 'bundled', rank: 600 }] });
  snapshot.skills[0].invocation.modelInvocable = false;
  assert.equal((await registry.list())[0].invocation.modelInvocable, true);
  assert.equal((await registry.get('example')).content, '# Actual body\n中文😀');
  assert.deepEqual(await registry.listResources('example'), []);
  assert.equal(await registry.get('missing'), undefined);
  await assert.rejects(registry.readResource('example', 'reference.md'), /no package resource directory/);
  dispose(); dispose();
  assert.equal(registry.count, 0);
  assert.deepEqual(await registry.list(), []);
});

test('scope lifecycle removes providers and dynamic skills and rejects new registrations after close', async t => {
  const { registry } = await fixture(t);
  const effects = [];
  const service = registry.serviceFor({ effect: callback => { const dispose = callback(); effects.push(dispose); return dispose; } });
  service.register(inline());
  let disposed = 0;
  service.registerProvider(() => ({ name: 'dynamic-provider', list: () => [inline('dynamic')], dispose: () => { disposed++; } }));
  assert.equal(registry.count, 2);
  assert.equal((await service.get('dynamic')).content, '# Actual body\n中文😀');
  for (const dispose of effects) await dispose();
  assert.equal(registry.count, 0);
  assert.equal(disposed, 1);
  await registry.close();
  assert.throws(() => service.register(inline()), /closed/);
  assert.throws(() => service.registerProvider(() => ({})), /closed/);
});

test('provider locator contracts cover strings, URL and both upstream object shapes', async t => {
  const { registry, file } = await fixture(t);
  const path = await file('skill/SKILL.md', '# Disk body');
  const base = { kind: 'directory', path: dirname(path) };
  const locators = [path, pathToFileURL(path), { path }, { file: path, directory: dirname(path) }];
  const calls = [];
  locators.forEach((locator, index) => registry.registerProvider(() => ({
    name: 'provider-' + index,
    list: options => {
      calls.push(options);
      return [{ name: 'skill-' + index, description: 'Listed description', invocation: { modelInvocable: false, userInvocable: true },
        source: 'bundled', rank: 350, resourceBase: base, locator }];
    },
    get: (candidate, options) => {
      assert.equal(candidate.locator, locator);
      assert.deepEqual(Object.keys(options), ['signal']);
      return { name: candidate.name, description: 'Loaded description', content: '# Provider body ' + index };
    },
  })));
  const list = await registry.list({ cwd: 'private-host-workspace', credentials: 'not-forwarded' });
  assert.equal(list.length, 4);
  assert.ok(calls.every(options => Object.keys(options).join() === 'signal'));
  assert.equal((await registry.get('skill-1')).content, '# Provider body 1');
  assert.equal((await registry.get('skill-3')).description, 'Loaded description');
  assert.equal(list[0].content, undefined);
  assert.equal(list[0].locator, undefined);
});

test('read-only package resources include references, Unicode and scripts as text', async t => {
  const { registry, root, file } = await fixture(t);
  const base = join(root, 'skill');
  await file('skill/SKILL.md', '# Knowledge skill');
  await file('skill/references/03-防晒.md', '# Reference\n实际资料😀');
  await file('skill/sources/index.jsonl', '{"title":"Source"}\n');
  const script = "throw Error('this resource must never execute');\n";
  await file('skill/scripts/lookup.mjs', script);
  registry.register(inline('knowledge', { resourceBase: { kind: 'directory', path: base } }));
  assert.deepEqual((await registry.listResources('knowledge')).sort(), ['SKILL.md', 'references/03-防晒.md', 'scripts/lookup.mjs', 'sources/index.jsonl'].sort());
  assert.deepEqual(await registry.readResource('knowledge', 'references/03-防晒.md'), {
    name: 'knowledge', path: 'references/03-防晒.md', content: '# Reference\n实际资料😀',
  });
  assert.equal((await registry.readResource('knowledge', 'scripts/lookup.mjs')).content, script);
  assert.equal((await registry.readResource('knowledge', './sources/index.jsonl')).content, '{"title":"Source"}\n');
});

test('private data and credential files stay out of package-root resource views', async t => {
  const { registry, root, file } = await fixture(t);
  for (const path of ['.maple-data/session.json', '.env', 'credentials.json', 'secret.txt', 'private.pem', 'node_modules/other/index.js']) await file(path, 'PRIVATE_FIXTURE');
  await file('references/public.md', 'public reference');
  registry.register(inline('root-skill', { resourceBase: { kind: 'directory', path: root } }));
  assert.deepEqual(await registry.listResources('root-skill'), ['references/public.md']);
  for (const path of ['.maple-data/session.json', '.env', 'credentials.json', 'secret.txt', 'private.pem', 'node_modules/other/index.js']) {
    await assert.rejects(registry.readResource('root-skill', path), /Invalid skill resource path/);
  }
  registry.register(inline('private-skill', { path: join(root, '.maple-data', 'session.json') }));
  const snapshot = await registry.snapshot();
  assert.equal(snapshot.complete, false);
  assert.deepEqual(snapshot.skills.map(item => item.name), ['root-skill']);
  assert.equal(await registry.get('private-skill'), undefined);
});

test('external candidates and resource traversal are rejected before provider get callbacks', async t => {
  const { registry, temporary, root, file } = await fixture(t);
  const external = join(temporary, 'outside.md');
  await writeFile(external, 'EXTERNAL_FIXTURE');
  await file('skill/SKILL.md', 'package fixture');
  let calls = 0;
  registry.registerProvider(() => ({ name: 'outside', list: () => [{ name: 'outside', description: 'Outside path', locator: external }],
    get: () => { calls++; return inline('outside'); } }));
  registry.register(inline('inside', { resourceBase: { kind: 'directory', path: join(root, 'skill') } }));
  const snapshot = await registry.snapshot();
  assert.equal(snapshot.complete, false);
  assert.equal(snapshot.issues[0].message, 'Skill asset leaves its package directory');
  assert.equal(await registry.get('outside'), undefined);
  assert.equal(calls, 0);
  for (const path of ['../outside.md', '../../outside.md', '..\\outside.md', external, 'file:///outside.md', 'https://example.com/file']) {
    await assert.rejects(registry.readResource('inside', path), /resource path|package file path/);
  }
});

test('file and directory links never expand the package resource boundary', async t => {
  const { registry, temporary, root, file } = await fixture(t);
  const outside = join(temporary, 'outside');
  await mkdir(outside);
  await writeFile(join(outside, 'external.md'), 'EXTERNAL_FIXTURE');
  await file('skill/SKILL.md', 'inside fixture');
  const link = join(root, 'skill', 'linked');
  try { await symlink(outside, link, process.platform === 'win32' ? 'junction' : 'dir'); }
  catch (error) { if (['EPERM', 'ENOTSUP'].includes(error.code)) { t.skip(error.code); return; } throw error; }
  registry.register(inline('inside', { resourceBase: { kind: 'directory', path: join(root, 'skill') } }));
  registry.registerProvider(() => ({ name: 'linked-provider', list: () => [{ name: 'linked', description: 'Linked skill', locator: join(link, 'external.md') }] }));
  assert.deepEqual(await registry.listResources('inside'), ['SKILL.md']);
  await assert.rejects(registry.readResource('inside', 'linked/external.md'), /links are not supported/);
  assert.equal(await registry.get('linked'), undefined);
});

test('loaded providers keep their selected name and package resource boundary', async t => {
  const { registry, root, file } = await fixture(t);
  const path = await file('skill/SKILL.md', 'original');
  registry.registerProvider(() => ({ name: 'changed-base', list: () => [{ name: 'changed', description: 'Candidate', locator: path }],
    get: () => ({ content: 'body', resourceBase: { kind: 'directory', path: root } }) }));
  await assert.rejects(registry.get('changed'), /does not match its candidate/);
  registry.registerProvider(() => ({ name: 'changed-name', list: () => [{ name: 'rename', description: 'Candidate', locator: path }],
    get: () => inline('different') }));
  await assert.rejects(registry.get('rename'), /name does not match/);
});

test('shared hard links and alternative file streams are excluded from resources', async t => {
  const { registry, temporary, root } = await fixture(t);
  const external = join(temporary, 'outside.md');
  await writeFile(external, 'EXTERNAL_FIXTURE');
  await link(external, join(root, 'shared.md'));
  registry.register(inline('reader', { resourceBase: { kind: 'directory', path: root } }));
  await assert.rejects(registry.readResource('reader', 'shared.md'), /package-owned files/);
  await assert.rejects(registry.readResource('reader', 'credentials.json::$DATA'), /resource path/);
});

test('rank selects a stable winner and removing an override restores the previous registration', async t => {
  const { registry } = await fixture(t);
  registry.register(inline('shared', { content: 'bundled', rank: 600 }));
  const dispose = registry.register(inline('shared', { content: 'override', rank: 350 }));
  registry.register(inline('shared', { content: 'less preferred', rank: 700 }));
  assert.equal((await registry.get('shared')).content, 'override');
  dispose();
  assert.equal((await registry.get('shared')).content, 'bundled');
});

test('provider failures are reported without hiding another provider or an inline skill', async t => {
  const { registry, reports } = await fixture(t);
  registry.registerProvider(() => ({ name: 'broken', list: () => { throw Error('actual provider failure'); } }));
  registry.registerProvider(() => ({ name: 'healthy', list: () => ({ candidates: [inline('healthy')], complete: true }) }));
  registry.register(inline('inline'));
  const snapshot = await registry.snapshot();
  assert.equal(snapshot.complete, false);
  assert.deepEqual(snapshot.skills.map(item => item.name), ['healthy', 'inline']);
  assert.deepEqual(snapshot.issues, [{ provider: 'broken', message: 'actual provider failure' }]);
  assert.ok(reports.includes('Skill provider broken: actual provider failure'));
});

test('resource bytes, registration count, catalog size and metadata budgets are bounded', async t => {
  const f = await fixture(t, { registrations: 1, contentBytes: 16 });
  assert.throws(() => f.registry.register(inline('large', { content: '😀'.repeat(5) })), /content exceeds limit/);
  f.registry.register(inline('first', { content: 'short' }));
  assert.throws(() => f.registry.register(inline('second', { content: 'short' })), /registration count exceeds limit/);
  await f.file('large.md', 'x'.repeat(17));
  await f.registry.close();
  const files = new PluginSkillServices(f.root, { limits: { contentBytes: 16 } });
  t.after(() => files.close());
  files.register({ name: 'asset', description: 'file candidate', content: 'body', path: join(f.root, 'large.md') });
  assert.equal((await files.snapshot()).complete, false);
  const count = await fixture(t, { skills: 1 });
  count.registry.registerProvider(() => ({ name: 'too-many', list: () => [inline('one'), inline('two')] }));
  assert.match((await count.registry.snapshot()).issues[0].message, /candidate count exceeds limit/);
  const metadata = await fixture(t, { metadataBytes: 16 });
  metadata.registry.register(inline());
  assert.match((await metadata.registry.snapshot()).issues[0].message, /catalog exceeds limit/);
});

test('oversized sidecar indexes do not suppress readable skills and references', async t => {
  const { registry, file, root } = await fixture(t, { contentBytes: 32 });
  await file('sources/index.jsonl', 'a'.repeat(33));
  await file('references/00-框架.md', 'reference');
  registry.register(inline('reader', { resourceBase: { kind: 'directory', path: root } }));
  assert.equal((await registry.get('reader')).content, inline().content);
  assert.deepEqual(await registry.listResources('reader'), ['references/00-框架.md']);
  assert.equal((await registry.readResource('reader', 'references/00-框架.md')).content, 'reference');
  await assert.rejects(registry.readResource('reader', 'sources/index.jsonl'), /exceeds limit/);
});

test('invalid definitions and binary resources fail with the actual validation result', async t => {
  const { registry, root, file } = await fixture(t);
  assert.throws(() => registry.register(inline('../bad')), /Invalid skill name/);
  assert.throws(() => registry.register(inline('empty', { description: '' })), /Invalid skill description/);
  assert.throws(() => registry.register(inline('nul', { content: 'a\u0000b' })), /Invalid skill content/);
  assert.throws(() => registry.register(inline('bad-rank', { rank: NaN })), /Invalid skill rank/);
  assert.throws(() => registry.registerProvider(() => ({})), /Invalid skill provider/);
  await file('binary.bin', Buffer.from([0xff, 0xfe]));
  registry.register(inline('reader', { resourceBase: { kind: 'directory', path: root } }));
  await assert.rejects(registry.readResource('reader', 'binary.bin'), /encoded data was not valid/);
});

test('resource traversal stops at file count, depth and directory entry limits', async t => {
  const count = await fixture(t, { resources: 1 });
  await count.file('one.md', 'one'); await count.file('two.md', 'two');
  count.registry.register(inline('files', { resourceBase: { kind: 'directory', path: count.root } }));
  await assert.rejects(count.registry.listResources('files'), /resource count exceeds limit/);
  const depth = await fixture(t, { depth: 0 });
  await depth.file('references/one.md', 'one');
  depth.registry.register(inline('files', { resourceBase: { kind: 'directory', path: depth.root } }));
  await assert.rejects(depth.registry.listResources('files'), /resource depth exceeds limit/);
  const entries = await fixture(t, { directoryEntries: 1 });
  await entries.file('one.md', 'one'); await entries.file('two.md', 'two');
  entries.registry.register(inline('files', { resourceBase: { kind: 'directory', path: entries.root } }));
  await assert.rejects(entries.registry.listResources('files'), /resource entry count exceeds limit/);
});

test('provider get cancellation retires old content and preserves request cancellation', async t => {
  const { registry } = await fixture(t);
  let callbackSignal;
  const off = registry.registerProvider(() => ({ name: 'awaiting', list: () => [inline()],
    get: (_, { signal }) => { callbackSignal = signal; return new Promise(() => {}); } }));
  const pending = registry.get('example');
  await delay(0);
  off();
  assert.equal(await pending, undefined);
  assert.equal(callbackSignal.aborted, true);
  registry.registerProvider(() => ({ name: 'cancel', list: () => [inline()], get: () => new Promise(() => {}) }));
  const controller = new AbortController();
  const cancelled = registry.get('example', { signal: controller.signal });
  await delay(0);
  controller.abort(Error('read cancelled'));
  await assert.rejects(cancelled, /read cancelled/);
});

test('removal retires a provider list that was still awaiting its result', async t => {
  const { registry } = await fixture(t);
  let finish;
  const off = registry.registerProvider(() => ({ name: 'awaiting', list: () => new Promise(resolve => { finish = resolve; }) }));
  const pending = registry.snapshot();
  await delay(0);
  off();
  finish([inline('retired')]);
  assert.deepEqual(await pending, { skills: [], complete: true, issues: [] });
});

test('request cancellation reaches the provider and timeout is a visible incomplete catalog', async t => {
  const { registry } = await fixture(t, { timeoutMs: 15 });
  let callbackSignal;
  registry.registerProvider(() => ({ name: 'awaiting', list: ({ signal }) => { callbackSignal = signal; return new Promise(() => {}); } }));
  const controller = new AbortController();
  const pending = registry.list({ signal: controller.signal });
  await delay(0);
  controller.abort(Error('actual request cancelled'));
  await assert.rejects(pending, /actual request cancelled/);
  assert.equal(callbackSignal.aborted, true);
  const keepingNodeAlive = delay(100);
  const snapshot = await registry.snapshot();
  assert.equal(snapshot.complete, false);
  assert.match(snapshot.issues[0].message, /timed out/);
  assert.equal(callbackSignal.aborted, true);
  await keepingNodeAlive;
});
