import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';
import { runInNewContext } from 'node:vm';
import { composerHistoryDigests, composerHistoryLoadHook, registerComposerHistory }
  from '../../app/src/main/assets/plugin_host/compat-composer-history.mjs';
import { available, businessEnv, open, originalHashes, preload, sha256 } from './plugin_business_helpers.mjs';

const spec = ['dsh-composer-history-0.8.32.tgz',
  'sha512-juRNP4J09G9aQ8QS9rVhRiBrSBq6poCUoGsC+fjDOrDvWmMHBYD3yqIku4lpAw1JXrvusCdDoxgt726sn9g0Mw=='];
const issues = ['Web client contributions require the original web host'];
const record = { package: spec, starts: [], transcript: [], verified: false,
  scope: 'explicitly supplied text nodes and original browser-local history algorithms over private plugin storage',
  boundaries: { automaticDraftRead: false, automaticSendCapture: false, browserKeyboardConnected: false,
    caretRestoreConnected: false, nativeManifestInvented: false, networkUsed: false, childProcessUsed: false } };
test.after(async () => {
  const output = process.env.MAPLE_COMPOSER_HISTORY_EVIDENCE_DIR;
  if (!output) return;
  await mkdir(output, { recursive: true });
  await writeFile(join(output, 'business.json'), JSON.stringify(record, null, 2) + '\n');
});

const exposed = '{ key: STORE_KEY, loadEntries, saveEntries, appendEntries, scrubSensitiveHistory, extractHistory, filterSearchEntries }';
function originalApi(source) {
  let api;
  const marker = '\t\treturn module.exports;';
  assert.equal(source.indexOf(marker), source.lastIndexOf(marker));
  // Export only the existing pure functions from the full original factory.
  // No function body or browser behavior is replaced, and apply() is not run.
  runInNewContext(source.replace(marker, '\t\treturn ' + exposed + ';'), {
    window: { __ModuleLoader__: { load(bundle) { api = bundle.factory(); } } },
  }, { timeout: 1000 });
  return api;
}

function offlineOriginal(pkg, config, batches, query) {
  const code = `
    import assert from 'node:assert/strict';
    import { readFileSync } from 'node:fs';
    import { runInNewContext } from 'node:vm';
    const source = readFileSync(process.argv[1], 'utf8');
    let api;
    runInNewContext(source.replace('\\t\\treturn module.exports;', '\\t\\treturn ' + process.argv[2] + ';'), {
      window: { __ModuleLoader__: { load(bundle) { api = bundle.factory(); } } },
    }, { timeout: 1000 });
    const { config, batches, query } = JSON.parse(process.argv[3]);
    const memory = new Map();
    const storage = { getItem: key => memory.get(key) ?? null, setItem: (key, value) => memory.set(key, value) };
    const results = batches.map(nodes => {
      const extracted = api.extractHistory(nodes, { kinds: config.includeKinds, max: 0 });
      const added = api.appendEntries(storage, api.key, extracted, config.maxPersisted, config.persistSensitive);
      return { extracted: extracted.length, added: added.length, skipped: extracted.length - added.length,
        retained: api.loadEntries(storage, api.key).length };
    });
    const stored = api.loadEntries(storage, api.key);
    const history = config.maxHistory > 0 ? stored.slice(-config.maxHistory) : stored;
    const matches = api.filterSearchEntries(history.map(text => ({ text, source: 'history' })), query, config.searchCaseSensitive);
    assert.throws(() => fetch('https://history-fixture.invalid/'), /Offline plugin test blocked/);
    assert.equal(process.permission.has('child'), false);
    process.stdout.write(JSON.stringify({ results, stored, matches, raw: memory.get(api.key) }));
  `;
  const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + pkg,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href, '--input-type=module', '--eval', code,
    join(pkg, 'lib/client.js'), exposed, JSON.stringify({ config, batches, query })],
  { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

async function checkPinning(pkg) {
  const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
  assert.equal(manifest.dshGo, undefined);
  const hook = await composerHistoryLoadHook(pkg, manifest);
  assert.equal(typeof hook, 'function');
  const src = await readFile(join(pkg, manifest.main));
  const entry = pathToFileURL(join(pkg, manifest.main)).href;
  const original = { format: 'module', source: src };
  const projected = hook(entry, {}, () => original);
  assert.notEqual(projected.source, src);
  assert.match(projected.source, /registerComposerHistory\(ctx, options/);
  assert.doesNotMatch(projected.source, /settings\.configure/);
  assert.equal(hook(entry + '?other', {}, () => original), original);
  const commonjs = { ...original, format: 'commonjs' };
  assert.equal(hook(entry, {}, () => commonjs), commonjs);
  const changed = { ...original, source: Buffer.concat([src, Buffer.from('\n')]) };
  assert.equal(hook(entry, {}, () => changed), changed);
  for (const patch of [{ name: 'other' }, { version: '0.8.33' }, { type: 'commonjs' },
    { main: 'lib/index.js' }, { exports: { '.': './lib/index.js' } }]) {
    assert.equal(await composerHistoryLoadHook(pkg, { ...manifest, ...patch }), undefined);
  }
  const mismatch = join(dirname(pkg), 'mismatch');
  await mkdir(join(mismatch, 'lib'), { recursive: true });
  for (const file of Object.keys(composerHistoryDigests)) await writeFile(join(mismatch, file), await readFile(join(pkg, file)));
  for (const file of Object.keys(composerHistoryDigests)) {
    await writeFile(join(mismatch, file), Buffer.concat([await readFile(join(pkg, file)), Buffer.from('\n')]));
    assert.equal(await composerHistoryLoadHook(mismatch, manifest), undefined, file);
    await writeFile(join(mismatch, file), await readFile(join(pkg, file)));
  }
  record.pinning = { identityChecked: true, bothDistributedModulesChecked: true, changedEntriesPassThrough: true };
}

async function checkStorageFailure(source, options) {
  const original = originalApi(source);
  let saved = JSON.stringify({ v: 1, entries: ['kept'] }), rejectWrite = true, definition;
  let settings = options;
  await registerComposerHistory({ dshGo: { storage: {
    get: async () => saved,
    set: async (_key, value) => { if (rejectWrite) throw Error('fixture storage write failed'); saved = value; },
  } }, tools: { register: tool => { definition = tool; } } }, () => settings, original);
  const call = input => definition.execute(input).then(JSON.parse);
  await assert.rejects(call({ action: 'append', nodes: [{ kind: 'user', texts: ['phantom'] }] }), /fixture storage write failed/);
  assert.deepEqual((await call({ action: 'list' })).entries, ['kept']);
  await assert.rejects(call({ action: 'clear' }), /fixture storage write failed/);
  assert.deepEqual((await call({ action: 'list' })).entries, ['kept']);
  rejectWrite = false;
  assert.equal((await call({ action: 'append', nodes: [{ kind: 'user', texts: ['real'] }] })).added, 1);
  assert.deepEqual((await call({ action: 'list' })).entries, ['real', 'kept']);
  await call({ action: 'clear' });
  assert.deepEqual(JSON.parse(saved), { v: 1, entries: [] });
  const aborted = AbortSignal.abort(Error('fixture aborted'));
  await assert.rejects(definition.execute({ action: 'append', nodes: [{ kind: 'user', texts: ['aborted'] }] },
    { signal: aborted }), /fixture aborted/);
  assert.deepEqual((await call({ action: 'list' })).entries, []);
  const sensitive = 'fixture sk-liveoptions01234567890123456789';
  settings = { ...options, persistSensitive: true };
  await call({ action: 'append', nodes: [{ kind: 'user', texts: [sensitive] }] });
  assert.deepEqual((await call({ action: 'list' })).entries, [sensitive]);
  settings = options;
  assert.deepEqual((await call({ action: 'list' })).entries, []);
  assert.deepEqual(JSON.parse(saved), { v: 1, entries: [] });
  settings = { ...options, persistSensitive: true };
  await call({ action: 'append', nodes: [{ kind: 'user', texts: [sensitive] }] });
  settings = options;
  assert.deepEqual(await call({ action: 'clear' }), { action: 'clear', removed: 1, retained: 0 });
  record.storageFailure = { appendReportsFailure: true, clearReportsFailure: true, noPhantomEntries: true,
    nextOperationRecovers: true, abortedOperationDoesNotWrite: true, liveSensitiveOptOutScrubsStorage: true,
    clearReportsAllRemovedEntries: true };
}

test('fixed Composer History preserves original extraction, filtering, caps and private restart recovery',
  { skip: !available(spec), timeout: 35000 }, async t => {
    const config = { includeKinds: ['user'], maxPersisted: 3, maxHistory: 2,
      persistSensitive: false, searchCaseSensitive: false };
    const secret = 'fixture sk-abcdefghijklmnop0123456789';
    const first = [
      { kind: 'user', texts: ['Build alpha', 'Keep exact spacing  '] },
      { kind: 'assistant', texts: ['ignored assistant'] },
      { kind: 'user', texts: ['Build alpha', 'Keep exact spacing  '] },
      { kind: 'user', texts: ['  '] },
      { kind: 'user', texts: ['ALPHA changed'] },
      { kind: 'user', texts: [secret] },
      { kind: 'steering', texts: ['ignored steering'] },
      { kind: 'user', texts: ['Third entry'] },
    ];
    const second = [{ kind: 'user', texts: ['Build alpha', 'Keep exact spacing  '] },
      { kind: 'user', texts: ['Fourth β'] }];
    let oracle;
    let p = await open(t, spec, async pkg => {
      record.originals = await originalHashes(pkg);
      for (const [file, digest] of Object.entries(composerHistoryDigests)) assert.equal(record.originals[file], digest);
      await checkPinning(pkg);
      oracle = offlineOriginal(pkg, config, [first, second], 'alpha');
      await checkStorageFailure(await readFile(join(pkg, 'lib/client.js'), 'utf8'), config);
      record.originalOracle = oracle;
    }, issues, { offlineImports: true, initConfig: config });
    const start = () => {
      record.starts.push(p.init);
      assert.deepEqual(p.init.tools.map(row => row.function.name), ['composer_history']);
      assert.deepEqual(p.init.commands, []);
      assert.equal(p.init.registeredSessionEvents, false);
      assert.equal(p.init.registeredLlmStream, false);
      assert.equal(p.init.native.state, undefined);
      assert.deepEqual(Object.keys(p.init.schema.properties).sort(), Object.keys(config).sort());
    };
    const send = async (input, sessionId = 'history-a') => {
      try {
        const result = JSON.parse((await p.request('tool', { name: 'composer_history', arguments: input, sessionId })).text);
        record.transcript.push({ input, sessionId, result });
        return result;
      } catch (error) {
        record.transcript.push({ input, sessionId, error: error.message });
        throw error;
      }
    };
    const storeFile = join(p.pkg, '.maple-data', 'storage', '_dsh-composer-history', 'global.json');
    const stored = async () => {
      const wrapper = JSON.parse(await readFile(storeFile, 'utf8'));
      return { wrapper, raw: wrapper.entries['dsh.composer-history.v1'] };
    };
    start();
    assert.deepEqual((await send({ action: 'list' })).entries, []);
    const one = await send({ action: 'append', nodes: first });
    assert.deepEqual(one, { action: 'append', ...oracle.results[0] });
    assert.deepEqual((await send({ action: 'list' })).entries, ['Third entry', 'ALPHA changed']);
    assert.deepEqual((await send({ action: 'search', query: 'alpha' })).entries, ['ALPHA changed']);
    assert.deepEqual((await send({ action: 'search', query: '' })).entries, ['Third entry', 'ALPHA changed']);
    const two = await send({ action: 'append', nodes: second });
    assert.deepEqual(two, { action: 'append', ...oracle.results[1] });
    assert.equal((await stored()).raw, oracle.raw);
    assert.doesNotMatch((await stored()).raw, /sk-|ignored/);
    assert.deepEqual((await send({ action: 'search', query: 'alpha' })).entries,
      oracle.matches.toReversed().map(entry => entry.text));
    assert.deepEqual((await send({ action: 'list', limit: 1 }, 'history-b')).entries, ['Fourth β']);
    await Promise.all(['Parallel A', 'Parallel B'].map(text => send({ action: 'append', nodes: [{ kind: 'user', texts: [text] }] })));
    const before = (await send({ action: 'list' })).entries;
    assert.deepEqual([...before].sort(), ['Parallel A', 'Parallel B']);
    for (const input of [null, { action: 'other' }, { action: 'append', nodes: [] },
      { action: 'append', nodes: [{ kind: 'user', texts: [42] }] },
      { action: 'append', nodes: [{ kind: 'user', texts: ['x'.repeat(48 * 1024)] }] },
      { action: 'append', nodes: [{ kind: 'user', texts: ['ok'], path: 'not-read' }] },
      { action: 'list', limit: 0 }, { action: 'list', limit: 51 }, { action: 'clear', nodes: first },
      { action: 'search' }, { action: 'search', query: 'a'.repeat(1025) }]) {
      await assert.rejects(send(input), /Composer history|Unexpected composer history/);
    }
    assert.deepEqual((await send({ action: 'list' })).entries, before);
    await p.close();
    p = await p.restart();
    start();
    assert.deepEqual((await send({ action: 'list' }, 'history-b')).entries, before);
    record.restartRestoresHistory = true;
    const { wrapper } = await stored();
    await p.close();
    wrapper.entries['dsh.composer-history.v1'] = JSON.stringify({ v: 1, entries: ['retained across startup', secret] });
    await writeFile(storeFile, JSON.stringify(wrapper));
    p = await p.restart();
    start();
    assert.deepEqual((await send({ action: 'list' })).entries, ['retained across startup']);
    assert.deepEqual(JSON.parse((await stored()).raw), { v: 1, entries: ['retained across startup'] });
    record.startupScrubsSensitiveHistory = true;
    assert.deepEqual(await send({ action: 'clear' }), { action: 'clear', removed: 1, retained: 0 });
    await p.close();
    p = await p.restart();
    start();
    assert.deepEqual((await send({ action: 'list' })).entries, []);
    assert.deepEqual(JSON.parse((await stored()).raw), { v: 1, entries: [] });
    record.clearSurvivesRestart = true;
    record.status = await p.request('status');
    assert.deepEqual(record.status.issues, issues);
    await p.close();
    for (const [file, digest] of Object.entries(record.originals)) {
      assert.equal(sha256(await readFile(join(p.pkg, file))), digest, file);
    }
    record.originalFilesUnchanged = true;
    record.verified = true;
  });
