import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, open, originalHashes, preload, sha256, stageLocked } from './plugin_business_helpers.mjs';
import { mementoLoadHook } from '../../app/src/main/assets/plugin_host/compat-memento.mjs';

const spec = ['dsh-memento-0.5.35.tgz',
  'sha512-Kae602mEAjdixKs1HG7HrlEV8rrYuRhnXD0uDvc7hqFngtPpclPh7nGtF5VC+0dy70ksO7yPdg7/ghkgeGiKbw=='];
const digest = '8001097b7f6bdb7180654758f8ee391b78e68b2765a8951f45be991c8c51ba10';
const issues = ['Web client contributions require the original web host'];
const evidence = { package: spec, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false, syntheticPrivateMemory: true, networkRequests: 0,
  pluginSubprocesses: 0, packageScriptsExecuted: false };

test.after(async () => {
  const directory = process.env.MAPLE_MEMENTO_EVIDENCE_DIR;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'business.json'), JSON.stringify(evidence, null, 2) + '\n');
});

function sqlite(pkg, body) {
  const source = `import assert from 'node:assert/strict';
    import { openMemoryStore } from ${JSON.stringify(pathToFileURL(join(pkg, 'lib/store.mjs')).href)};
    assert.equal(process.permission.has('child'), false);
    assert.equal(process.permission.has('worker'), false);
    assert.equal(process.permission.has('addons'), false);
    const store = openMemoryStore(${JSON.stringify(join(pkg, '.maple-data/.dsh/dsh-memento/memory.db'))});
    try { ${body} } finally { store.close(); }`;
  const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + pkg,
    '--allow-fs-write=' + pkg, '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
    '--input-type=module', '--eval', source], { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return result.stdout.trim() ? JSON.parse(result.stdout) : undefined;
}

test('original memento query finds private synthetic memory, rejects mutations and restores SQLite state',
  { skip: !available(spec), timeout: 45_000 }, async t => {
    const first = await open(t, spec, async pkg => {
      evidence.originals = await originalHashes(pkg);
      assert.equal(evidence.originals['index.mjs'], digest);
      evidence.dependencies = stageLocked(pkg);
      assert.deepEqual(evidence.dependencies.roots, {});
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      const raw = await readFile(join(pkg, 'index.mjs'));
      const url = pathToFileURL(join(pkg, 'index.mjs')).href;
      const original = { format: 'module', source: raw };
      const hook = mementoLoadHook(pkg, manifest);
      assert.equal(typeof hook, 'function');
      assert.notEqual(hook(url, {}, () => original).source, raw);
      assert.equal(hook(url + '?other', {}, () => original), original);
      const changed = { ...original, source: Buffer.concat([raw, Buffer.from('\n')]) };
      assert.equal(hook(url, {}, () => changed), changed);
      for (const other of [{ ...manifest, name: 'other' }, { ...manifest, version: '0.5.36' },
        { ...manifest, main: './other.mjs' }, { ...manifest, exports: { '.': { default: './other.mjs' } } }]) {
        assert.equal(mementoLoadHook(pkg, other), undefined);
      }
      sqlite(pkg, `store.seedEntries([
        { track: 'user', scope: 'user-global', text: 'SYNTHETIC_MEMENTO Preferences: concise notes', source: 'synthetic-fixture' },
        { track: 'agent', scope: 'workspace', text: 'SYNTHETIC_MEMENTO Project: blue notebook', source: 'synthetic-fixture' },
        { track: 'agent', scope: 'workspace', agentKey: 'unrelated-agent', text: 'PRIVATE_OTHER_AGENT_SENTINEL', source: 'synthetic-fixture' },
      ]);`);
    }, issues);
    let active = first;
    const start = host => {
      evidence.starts.push(host.init);
      assert.deepEqual(host.init.tools.map(tool => tool.function.name), ['memory']);
      const params = host.init.tools[0].function.parameters;
      assert.deepEqual(Object.keys(params.properties), ['action', 'track', 'scope', 'text', 'limit']);
      assert.deepEqual(params.properties.action.enum, ['query']);
      assert.equal(params.additionalProperties, false);
      assert.deepEqual(host.init.commands, []);
      for (const key of ['registeredPrompts', 'registeredSkills', 'registeredToolGuards']) assert.equal(host.init[key], 0);
      assert.equal(host.init.registeredSessionEvents, false);
      assert.deepEqual(host.init.issues, issues);
      assert.deepEqual(Object.keys(host.init.schema.properties), ['enabled', 'language', 'maxEntriesPerQuery']);
    };
    const call = async args => {
      try {
        const result = await active.tool('memory', args);
        evidence.transcript.push({ start: evidence.starts.length, arguments: args, result });
        return result.text;
      } catch (error) {
        evidence.transcript.push({ start: evidence.starts.length, arguments: args, error: error.message });
        throw error;
      }
    };
    start(active);
    assert.match(await call({ action: 'query', text: 'synthetic_memento' }), /memory query: 2 matches/);
    assert.equal(await call({ action: 'query', text: 'SYNTHETIC_MEMENTO', track: 'user' }),
      'memory query: 1 match\n- [user/user-global] SYNTHETIC_MEMENTO Preferences: concise notes');
    assert.match(await call({ action: 'query', text: 'SYNTHETIC_MEMENTO', limit: 1 }), /1 match \(of 2 total; refine the filter for more\)/);
    assert.equal(await call({ action: 'query', text: 'SYNTHETIC_NO_MATCH' }), 'memory query: no entries matched');
    assert.equal(await call({ action: 'query', text: 'PRIVATE_OTHER_AGENT_SENTINEL' }), 'memory query: no entries matched');
    for (const args of [
      { action: 'add', text: 'unapproved mutation' }, { action: 'replace', match: 'Preferences', text: 'changed' },
      { action: 'remove', match: 'Preferences' }, { action: 'consolidate', matches: ['Preferences'], text: 'merged' },
      { action: 'query', approval: 'approved' }, { action: 'query', writePolicy: 'auto' },
      { action: 'query', dbPath: '../other.db' }, { action: 'query', text: 123 },
    ]) await assert.rejects(call(args), /Memory queries accept only|must be a string/);
    await active.close();
    const before = sqlite(first.pkg, `console.log(JSON.stringify({entries:store.listEntries(),audit:store.auditList(100)}));`);
    assert.equal(before.entries.length, 3);
    assert.equal(before.entries.find(entry => entry.text === 'PRIVATE_OTHER_AGENT_SENTINEL').recallCount, 0);
    assert.ok(before.entries.filter(entry => entry.text.startsWith('SYNTHETIC_MEMENTO')).every(entry => entry.recallCount > 0));
    assert.equal(before.audit.length, 5);
    assert.ok(before.audit.every(row => row.action === 'recalled' && row.outcome === 'ok'));
    active = await first.restart();
    start(active);
    assert.equal(await call({ action: 'query', text: 'notebook' }),
      'memory query: 1 match\n- [agent/workspace] SYNTHETIC_MEMENTO Project: blue notebook');
    await active.close();
    const after = sqlite(first.pkg, `console.log(JSON.stringify({entries:store.listEntries(),audit:store.auditList(100)}));`);
    assert.deepEqual(after.entries.map(({ recallCount, lastRecalled, ...entry }) => entry),
      before.entries.map(({ recallCount, lastRecalled, ...entry }) => entry));
    assert.equal(after.audit.length, 6);
    evidence.queryOwnedMetadata = { auditRows: after.audit.length,
      recallCounts: after.entries.map(entry => ({ text: entry.text, count: entry.recallCount })) };
    for (const [file, hash] of Object.entries(evidence.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), hash, file);
    evidence.originalFilesUnchanged = true;
    evidence.verified = true;
  });
