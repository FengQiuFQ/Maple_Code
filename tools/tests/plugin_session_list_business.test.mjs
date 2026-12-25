import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { sessionListLoadHook } from '../../app/src/main/assets/plugin_host/compat-session-list.mjs';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const archive = ['dshgo-session-admin-0.2.1.tgz',
  'sha512-zr3OQDyfZfU+TWcXefKngHNlAkLvZ2Oht28+zR45aJOx/O320z5Zw4X4EVTta2qwtZoCDNYdd+JZ3FibUCI6Fg=='];
const entryDigest = '2fe460de42f092cd7e37c253df220155e9fe695a0903c2fad608001454d4142b';
const omitted = Symbol('omitted');
const directory = (total, count = total, prefix = 'synthetic-session-46') => ({ total,
  ids: Array.from({ length: count }, (_, index) => prefix + '-' + index) });
const textOf = value => ['共 ' + value.total + ' 个会话，返回 ' + value.ids.length + ' 个',
  ...value.ids.map(id => '- ' + id)].join('\n');

async function request(host, record, phase, op, params = {}) {
  try {
    const result = await host.request(op, params);
    record.transcript.push({ phase, op, params, result });
    return result;
  } catch (error) {
    record.transcript.push({ phase, op, params, error: error.message });
    throw error;
  }
}

const tool = (host, record, phase, args = {}, page = omitted, extra = {}) => request(host, record, phase, 'tool', {
  name: 'session_list', arguments: args, sessionId: 'synthetic-session-list-46',
  ...(page === omitted ? {} : { sessionDirectory: page }), ...extra,
});

async function denied(host, record, phase, args, page, pattern, extra) {
  await assert.rejects(() => tool(host, record, phase, args, page, extra), pattern);
}

async function listed(host, record, phase, args, page, extra) {
  const result = await tool(host, record, phase, args, page, extra);
  assert.deepEqual(result, { text: textOf(page) });
  return result;
}

async function inspectPinnedEntry(pkg, manifest, record) {
  const source = await readFile(join(pkg, 'lib/plugin.js'));
  assert.equal(sha256(source), entryDigest);
  for (const change of [{ name: 'synthetic-session-admin' }, { version: '0.2.2' },
    { main: './lib/other.js' }, { exports: undefined }, { exports: { '.': './lib/other.js' } },
    { exports: { '.': { import: './lib/plugin.js' } } }]) {
    assert.equal(sessionListLoadHook(pkg, { ...manifest, ...change }), undefined);
  }
  const hook = sessionListLoadHook(pkg, manifest);
  assert.equal(typeof hook, 'function');
  const url = pathToFileURL(join(pkg, 'lib/plugin.js')).href;
  for (const [target, original] of [
    [url, { format: 'module', source: Buffer.concat([source, Buffer.from('\n')]) }],
    [url + '?synthetic', { format: 'module', source }],
    [url, { format: 'commonjs', source }],
    [url, { format: 'module' }],
  ]) assert.equal(hook(target, {}, () => original), original);
  const transformed = hook(url, {}, () => ({ format: 'module', source }));
  assert.notEqual(transformed.source, source);
  // Inspect only the transform here. Original package code runs in the permission-scoped host below.
  assert.match(transformed.source, /export const inject = \['tools'\]/);
  record.entryContract = { exactManifestAndDigest: true, inject: ['tools'] };
}

async function observe(host, record) {
  const phase = 'initial';
  const empty = directory(0);
  const small = { total: 3, ids: ['synthetic-z', 'synthetic-a', 'S_3.a:b-9'] };
  await denied(host, record, phase, {}, omitted, /Session list not granted/);
  for (const page of [null, false, true, [], 'synthetic-directory', 1]) {
    await denied(host, record, phase, {}, page, /Invalid session directory/);
  }
  await denied(host, record, phase, {}, omitted, /Session list not granted/, {
    exec: { sessionDirectory: small }, sessionPersistence: { list: small },
  });
  await listed(host, record, phase, {}, empty);
  await listed(host, record, phase, {}, small);
  await listed(host, record, phase, { withTitles: false, includeSubagents: false }, small);
  await listed(host, record, phase, { limit: 1 }, directory(Number.MAX_SAFE_INTEGER, 1, 'synthetic-count'));
  await listed(host, record, phase, {}, directory(501, 500));
  for (const limit of [0, -1, -0.2]) await listed(host, record, phase, { limit }, directory(501, 500));
  await listed(host, record, phase, { limit: 0.2 }, directory(3, 0));
  await listed(host, record, phase, { limit: 1.9 }, directory(3, 1));
  await listed(host, record, phase, { limit: 2001 }, directory(2001, 2000));
  await listed(host, record, phase, { limit: Number.MAX_VALUE }, directory(2001, 2000));
  await listed(host, record, phase, {}, { total: 1, ids: ['a'.repeat(128)] });
  for (const args of [
    { withTitles: true }, { withTitles: null }, { withTitles: 0 }, { withTitles: 'false' },
    { includeSubagents: true }, { includeSubagents: null }, { includeSubagents: 0 }, { includeSubagents: 'false' },
    { limit: null }, { limit: '1' }, { limit: false }, { source: 'synthetic-observed' },
    { filter: {} }, { offset: 1 }, { title: 'SYNTHETIC_PRIVATE_TITLE' },
    { sessionDirectory: small }, { exec: { sessionDirectory: small } },
    { sessionPersistence: { list: small } }, { sessions: small.ids },
  ]) await denied(host, record, phase, args, small, /(?:Unsupported session list (?:argument|option)|Session list limit must be finite)/);
  for (const args of [[], false, 'synthetic-arguments', 1]) {
    await denied(host, record, phase, args, small, /Tool arguments must be an object/);
  }
  const invalidPages = [
    {}, { total: 0 }, { ids: [] }, { total: 0, ids: [], source: 'synthetic-observed' },
    { total: '0', ids: [] }, { total: null, ids: [] }, { total: false, ids: [] },
    { total: -1, ids: [] }, { total: 0.5, ids: [] }, { total: Number.MAX_SAFE_INTEGER + 1, ids: [] },
    { total: 0, ids: null }, { total: 0, ids: {} }, { total: 0, ids: 'synthetic-id' },
    { total: 0, ids: ['synthetic-extra'] }, { total: 1, ids: [] },
    { total: 1, ids: ['synthetic-a', 'synthetic-b'] }, { total: 2, ids: ['synthetic-repeat', 'synthetic-repeat'] },
    { total: 1, ids: ['synthetic-id'], title: 'SYNTHETIC_PRIVATE_TITLE', createdAt: 123,
      cwd: 'synthetic-cwd', sizeBytes: 456 },
    ...['', 'a'.repeat(129), 'synthetic id', '../synthetic-id', 'synthetic/id', 'synthetic\\id',
      'synthetic\nid', '合成会话', '\u0000', null, 1, {}].map(id => ({ total: 1, ids: [id] })),
  ];
  for (const page of invalidPages) await denied(host, record, phase, {}, page, /Invalid session directory(?: id)?/);
  await denied(host, record, phase, { limit: 1 }, small, /Invalid session directory/);
  await denied(host, record, phase, { limit: 0.2 }, directory(3, 1), /Invalid session directory/);
  for (const name of ['session_delete', 'session_digest', 'session_folder_list', 'session_folder_apply']) {
    await denied(host, record, phase, {}, small, new RegExp('No registered tool: ' + name), { name });
  }
  const concurrentPages = [directory(7, 1, 'synthetic-concurrent-a'), directory(11, 1, 'synthetic-concurrent-b')];
  await Promise.all(concurrentPages.map((page, index) => listed(host, record, 'concurrent', { limit: 1 }, page,
    { sessionId: 'synthetic-caller-' + index, callId: 'synthetic-call-' + index })));
  await denied(host, record, 'after-concurrent', {}, omitted, /Session list not granted/);
  await listed(host, record, 'after-concurrent', { limit: 1 }, directory(9, 1, 'synthetic-next-call'));
  await denied(host, record, 'after-success', {}, omitted, /Session list not granted/);
  assert.deepEqual(await request(host, record, phase, 'prompts', {
    scope: { sessionId: 'synthetic-session-list-46' }, toolStep: 0,
  }), { sections: [], context: [] });
  assert.deepEqual((await request(host, record, phase, 'skills.list')).skills, []);
  return small;
}

test('fixed session-admin exposes only invocation-local ID pages under both permission preloads',
  { skip: !available(archive), timeout: 60_000 }, async t => {
    const records = [];
    t.after(async () => {
      if (!process.env.MAPLE_SESSION_LIST_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_SESSION_LIST_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_SESSION_LIST_EVIDENCE_DIR, 'business.json'), JSON.stringify({
        verified: records.length === 2 && records.every(record => record.verified), archive,
        data: 'synthetic invocation-local ID pages; no native database accessed',
        network: 'denied by preloads', subprocesses: 'denied by Node permission and preloads', records,
      }, null, 2) + '\n');
    });
    for (const offlineImports of [false, true]) await t.test(offlineImports ? 'market offline preload' : 'business offline preload', async t => {
      const record = { preload: offlineImports ? 'plugin_market_audit.offline.mjs?business' : 'plugin_business.offline.mjs',
        nodePermission: true, verified: false, modelCalls: 0, transcript: [] };
      records.push(record);
      let originals;
      try {
        const host = await open(t, archive, async pkg => {
          const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
          originals = await originalHashes(pkg);
          assert.equal(Object.keys(originals).length, 5);
          record.originalSha256 = originals;
          await inspectPinnedEntry(pkg, manifest, record);
        }, [], { offlineImports, modelCall: () => { record.modelCalls += 1; throw Error('Unexpected model call'); } });
        record.transcript.push({ op: 'init', result: host.init });
        assert.deepEqual(host.init.tools.map(tool => tool.function.name), ['session_list']);
        const schema = host.init.tools[0].function.parameters;
        assert.deepEqual(Object.keys(schema.properties).sort(), ['includeSubagents', 'limit', 'withTitles']);
        assert.equal(schema.additionalProperties, false);
        assert.deepEqual(schema.properties.withTitles.enum, [false]);
        assert.deepEqual(schema.properties.includeSubagents.enum, [false]);
        assert.deepEqual(host.init.commands, []);
        assert.equal(host.init.registeredPrompts, 0);
        assert.equal(host.init.registeredSkills, 0);
        const packageBefore = await originalHashes(host.pkg);
        const workspaceBefore = await originalHashes(dirname(host.workspace));
        const small = await observe(host, record);
        assert.deepEqual(await originalHashes(host.pkg), packageBefore);
        assert.deepEqual(await originalHashes(dirname(host.workspace)), workspaceBefore);
        await host.close();
        const restored = await host.restart();
        record.transcript.push({ op: 'restart', result: restored.init });
        for (const key of ['tools', 'commands', 'config', 'registeredSkills', 'registeredPrompts', 'issues']) {
          assert.deepEqual(restored.init[key], host.init[key]);
        }
        await denied(restored, record, 'restored', {}, omitted, /Session list not granted/);
        await listed(restored, record, 'restored', {}, directory(0));
        await listed(restored, record, 'restored', {}, small);
        await denied(restored, record, 'restored-after-success', {}, omitted, /Session list not granted/);
        await restored.close();
        assert.deepEqual(await originalHashes(host.pkg), packageBefore);
        for (const [path, digest] of Object.entries(originals)) assert.equal(sha256(await readFile(join(host.pkg, path))), digest);
        assert.deepEqual(await originalHashes(dirname(host.workspace)), workspaceBefore);
        assert.equal(record.modelCalls, 0);
        Object.assign(record, { verified: true, originalFilesUnchanged: true, workspaceFilesUnchanged: true,
          sessionWrites: 0, invocationIsolation: true, restartIdentical: true,
          toolCalls: record.transcript.filter(row => row.op === 'tool').length });
      } catch (error) {
        record.failure = error.message;
        throw error;
      }
    });
  });
