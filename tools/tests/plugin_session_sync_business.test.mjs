import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { cp, mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { sessionSyncLoadHook } from '../../app/src/main/assets/plugin_host/compat-session-sync.mjs';
import { available, businessEnv, open, originalHashes, preload, sha256, stageLocked } from './plugin_business_helpers.mjs';

const spec = ['dsh-session-sync-0.3.21.tgz',
  'sha512-ZnZAr//jrVWX5VTgDRJbd+vO4o0jDkyV9nJKtIhzYKGFbA6/DgdkUJHf40Vh2SsFP3CN036eZaWNC3V4U3uzcQ=='];
const record = { package: spec, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false, businessScope: 'original merge/recovery plans for supplied bytes; original filesystem recovery tested only on synthetic private fixtures',
  nativePanelAvailable: false, gitTransportAvailable: false, realSessionsRead: false, networkInvoked: false,
  actualSynchronizationClaimed: false };
test.after(async () => {
  const output = process.env.MAPLE_SESSION_SYNC_EVIDENCE_DIR;
  if (!output) return;
  await mkdir(output, { recursive: true });
  await writeFile(join(output, 'business.json'), JSON.stringify(record, null, 2) + '\n');
});

async function pinning(pkg) {
  const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
  const source = await readFile(join(pkg, 'index.mjs'));
  const hook = await sessionSyncLoadHook(pkg, manifest);
  assert.equal(typeof hook, 'function');
  const url = pathToFileURL(join(pkg, 'index.mjs')).href;
  const original = { format: 'module', source };
  const derived = hook(url, {}, () => original);
  assert.notEqual(derived, original);
  assert.doesNotMatch(derived.source, /GitBackend|SyncEngine|subprocess|sessionRoot:/);
  for (const variant of [{ name: 'other' }, { version: '0.3.22' }, { main: './other.mjs' },
    { exports: { '.': { default: './other.mjs' } } }]) {
    assert.equal(await sessionSyncLoadHook(pkg, { ...manifest, ...variant }), undefined);
  }
  for (const suffix of ['?other', '#other', '.copy']) assert.equal(hook(url + suffix, {}, () => original), original);
  const changed = { ...original, source: Buffer.concat([source, Buffer.from('\n')]) };
  assert.equal(hook(url, {}, () => changed), changed);
  assert.equal(hook(url, {}, () => ({ ...original, format: 'commonjs' })).format, 'commonjs');
  // Pin the full imported pure-module closure as well as the replaced entry.
  const probe = join(dirname(pkg), 'pinning-package');
  await cp(pkg, probe, { recursive: true });
  const dependency = join(probe, 'lib/merge.mjs');
  const bytes = await readFile(dependency);
  await writeFile(dependency, Buffer.concat([bytes, Buffer.from('\n')]));
  assert.equal(await sessionSyncLoadHook(probe, manifest), undefined);
  return { exactManifestAndEntryDigest: true, importedClosureDigestChecked: true,
    derivedSourceSha256: sha256(derived.source) };
}

// The upstream filesystem restore is exercised separately from the host's
// explicit-input preview. These are real writes in a private synthetic store;
// no git executable, remote, host session store or transport is supplied.
function recoverFixture(pkg) {
  const script = `
    import assert from 'node:assert/strict';
    import { mkdir, readFile, writeFile } from 'node:fs/promises';
    import { join } from 'node:path';
    import { restoreSessionRoot, mirrorSessionRoot } from ${JSON.stringify(pathToFileURL(join(pkg, 'lib/mirror.mjs')).href)};
    import { normalizeCwdMap, projectKey } from ${JSON.stringify(pathToFileURL(join(pkg, 'lib/cwdmap.mjs')).href)};
    import { PROJECTION_STATE_FILE, readProjectionState } from ${JSON.stringify(pathToFileURL(join(pkg, 'lib/projection.mjs')).href)};
    const root = ${JSON.stringify(join(pkg, '.fixture-recovery'))};
    const repoDir = join(root, 'repo'), mirrorRoot = join(repoDir, 'sessions'), sessionRoot = join(root, 'local');
    const origin = process.platform === 'win32' ? '/fixture/origin/project' : 'C:\\\\Fixture\\\\Origin\\\\Project';
    const localCwd = join(root, 'workspace');
    const rel = projectKey(origin) + '/session-fixture/session.v4.jsonl';
    const header = Buffer.from(JSON.stringify({ type: 'session', id: 'session-fixture', cwd: origin }) + '\\n');
    const body = Buffer.from('REMOTE_FIXTURE_BYTES\\n');
    const bytes = Buffer.concat([header, body]);
    const source = join(mirrorRoot, ...rel.split('/'));
    await mkdir(join(repoDir, '.git'), { recursive: true });
    await mkdir(join(source, '..'), { recursive: true });
    await writeFile(source, bytes);
    const cwdMap = normalizeCwdMap([{ from: origin, to: localCwd }]);
    const deps = { repoDir, mirrorRoot, sessionRoot, cwdMap };
    const first = await restoreSessionRoot(deps);
    assert.equal(first.restored, 1); assert.equal(first.cwdMapped, 1);
    const state = await readProjectionState(repoDir);
    assert.equal(state.entries.length, 1);
    const target = join(sessionRoot, ...state.entries[0].projectedRel.split('/'));
    const restored = await readFile(target);
    assert.equal(JSON.parse(restored.toString().split('\\n')[0]).cwd, localCwd);
    assert.deepEqual(await readFile(source), bytes);
    const second = await restoreSessionRoot(deps);
    assert.equal(second.unchanged, 1); assert.equal(second.restored, 0);
    const localAppend = Buffer.concat([restored, Buffer.from('LOCAL_APPEND\\n')]);
    await writeFile(target, localAppend);
    await writeFile(source, Buffer.concat([bytes, Buffer.from('REMOTE_APPEND\\n')]));
    const held = await restoreSessionRoot({ ...deps, isSessionLive: () => true });
    assert.equal(held.liveSkipped, 1);
    assert.deepEqual(await readFile(target), localAppend);
    const archived = await restoreSessionRoot({ ...deps, isSessionArchived: () => true });
    assert.equal(archived.archivedSkipped, 1);
    assert.deepEqual(await readFile(target), localAppend);
    const blocked = await mirrorSessionRoot({ repoDir, sessionRoot, mirrorDir: 'sessions' });
    assert.equal(blocked.cwdProjectionSkipped, 1);
    assert.deepEqual(await readFile(source), Buffer.concat([bytes, Buffer.from('REMOTE_APPEND\\n')]));
    await writeFile(source, bytes);
    const mirrored = await mirrorSessionRoot({ repoDir, sessionRoot, mirrorDir: 'sessions' });
    assert.equal(mirrored.cwdMapped, 1);
    assert.deepEqual(await readFile(source), Buffer.concat([bytes, Buffer.from('LOCAL_APPEND\\n')]));
    const stateFile = join(repoDir, PROJECTION_STATE_FILE);
    await writeFile(stateFile, '{broken');
    const corrupt = await readProjectionState(repoDir);
    assert.equal(corrupt.entries.length, 0); assert.match(corrupt.error, /not valid JSON/);
    const rebuilt = await restoreSessionRoot(deps);
    assert.match(rebuilt.projectionError, /not valid JSON/);
    assert.equal((await readProjectionState(repoDir)).entries.length, 1);
    assert.deepEqual(await readFile(source), Buffer.concat([bytes, Buffer.from('LOCAL_APPEND\\n')]));
    process.stdout.write(JSON.stringify({ first, second, held, archived, blocked, mirrored, rebuilt,
      persistentProjectionStateVerified: true, damagedStateRebuiltFromMirror: true,
      localAppendPreservedOnMirror: true, noGitOrTransport: true }));
  `;
  const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + pkg,
    '--allow-fs-write=' + pkg, '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
    '--input-type=module', '--eval', script], { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

test('fixed session-sync preserves original conflict and recovery semantics without claiming synchronization',
  { skip: !available(spec), timeout: 35_000 }, async t => {
    const first = await open(t, spec, async pkg => {
      record.originals = await originalHashes(pkg);
      record.pinning = await pinning(pkg);
      record.dependencies = stageLocked(pkg);
      record.recovery = recoverFixture(pkg);
    }, [], { offlineImports: true, modelCall() { assert.fail('No inference request expected'); } });
    let active = first;
    const start = () => {
      record.starts.push(active.init);
      assert.deepEqual(active.init.issues, []);
      assert.deepEqual(active.init.tools.map(tool => tool.function.name), ['sync_conflict_plan', 'sync_restore_preview']);
      assert.deepEqual(active.init.commands, []);
      assert.equal(active.init.registeredSessionEvents, false);
      assert.equal(active.init.registeredLlmStream, false);
      assert.deepEqual(Object.keys(active.init.schema.properties), ['enabled']);
    };
    const call = async (name, args) => {
      try {
        const result = await active.tool(name, args);
        record.transcript.push({ start: record.starts.length, name, arguments: args, result });
        return JSON.parse(result.text);
      } catch (error) {
        record.transcript.push({ start: record.starts.length, name, arguments: args, error: error.message });
        throw error;
      }
    };
    start();
    const conflicts = [
      { path: 'same', base: 'b', ours: 'same', theirs: 'same' },
      { path: 'local', base: 'b', ours: 'bl', theirs: 'b' },
      { path: 'remote', base: 'b', ours: 'b', theirs: 'br' },
      { path: 'both', base: 'b', ours: 'bl', theirs: 'br' },
      { path: 'rewrite', base: 'b', ours: 'l', theirs: 'r' },
      { path: 'deleted-local', base: 'b', theirs: 'br' },
      { path: 'deleted-both', base: 'b' },
    ];
    const plan = await call('sync_conflict_plan', { conflicts });
    assert.equal(plan.mode, 'preview');
    assert.deepEqual(plan.resolutions.map(item => item.kind),
      ['identical', 'ours-only', 'theirs-only', 'append-both', 'diverged', 'diverged', 'identical']);
    assert.deepEqual(plan.summary, { kept: 6, adopted: 1, appended: 1, diverged: 2,
      forkPaths: ['both', 'rewrite', 'deleted-local'] });
    const binary = value => Buffer.from(value).toString('base64');
    const bytes = await call('sync_conflict_plan', { encoding: 'base64', conflicts: [{ path: 'binary',
      base: binary([0, 255]), ours: binary([0, 255, 1]), theirs: binary([0, 255, 2]) }] });
    assert.equal(bytes.resolutions[0].kind, 'append-both');
    for (const args of [{ conflicts: [] }, { conflicts: [{ path: '../bad' }] }, { conflicts: [{ path: '/bad' }] },
      { conflicts: [{ path: 'duplicate' }, { path: 'duplicate' }] }, { conflicts: [{ path: 'bad', ours: null }] },
      { encoding: 'base64', conflicts: [{ path: 'bad', base: 'YQ' }] },
      { conflicts: [{ path: 'bad', surprise: 1 }] }]) await assert.rejects(call('sync_conflict_plan', args));
    const origin = process.platform === 'win32' ? '/fixture/origin/project' : 'C:\\Fixture\\Origin\\Project';
    const sessionRoot = join(first.pkg, '.preview', 'sessions');
    const localCwd = join(first.pkg, '.preview', 'workspace');
    const header = JSON.stringify({ type: 'session', id: 'session-fixture', cwd: origin }) + '\n';
    const body = '{"type":"fixture","text":"显式会话片段"}\n';
    const content = Buffer.from(header + body);
    const args = { path: '--origin--/session-fixture/session.v4.jsonl', encoding: 'base64',
      content: content.toString('base64'), sessionRoot, cwdMap: [{ from: origin, to: localCwd }] };
    const restored = await call('sync_restore_preview', args);
    assert.equal(restored.kind, 'mapped');
    assert.equal(restored.projection.projectedCwd, localCwd);
    assert.equal(restored.projection.readOnly, false);
    const projected = Buffer.from(restored.contentBase64, 'base64');
    assert.equal(JSON.parse(projected.toString().split('\n')[0]).cwd, localCwd);
    assert.ok(projected.subarray(projected.indexOf(10) + 1).equals(Buffer.from(body)));
    const append = Buffer.from('LOCAL_APPEND\n');
    const reverse = await call('sync_restore_preview', { ...args,
      localContent: Buffer.concat([projected, append]).toString('base64') });
    assert.equal(reverse.canonicalContentBase64, Buffer.concat([content, append]).toString('base64'));
    const rewrite = await call('sync_restore_preview', { ...args,
      localContent: Buffer.from(projected.toString().replace('显式会话片段', 'REWRITTEN')).toString('base64') });
    assert.equal(rewrite.canonicalContentBase64, null);
    const placeholder = await call('sync_restore_preview', { ...args, cwdMap: [], localContent: restored.contentBase64 });
    assert.equal(placeholder.kind, 'placeholder');
    assert.equal(placeholder.projection.readOnly, true);
    assert.equal(placeholder.canonicalContentBase64, null);
    const mismatch = await call('sync_restore_preview', { ...args, path: '--origin--/different-id/session.v4.jsonl' });
    assert.equal(mismatch.kind, 'skipped');
    assert.equal(mismatch.contentBase64, args.content);
    const opaque = await call('sync_restore_preview', { ...args, content: Buffer.from('broken\nbytes').toString('base64') });
    assert.equal(opaque.kind, 'as-is');
    assert.equal(opaque.projection, undefined);
    for (const change of [{ sessionRoot: 'relative' }, { cwdMap: [{ from: origin, to: 'relative' }] },
      { path: 'root/../escape/session.v4.jsonl' }, { content: '!!' }, { extra: true }]) {
      await assert.rejects(call('sync_restore_preview', { ...args, ...change }));
    }
    // Original sessionlog supports independent zstd frames, including binary body frames.
    const { zstdCompressSync } = await import('node:zlib');
    const compressed = Buffer.concat([zstdCompressSync(Buffer.from(header)), zstdCompressSync(Buffer.from(body))]);
    const zipped = await call('sync_restore_preview', { ...args, path: args.path + '.zstd', content: compressed.toString('base64') });
    assert.equal(zipped.kind, 'mapped');
    const zippedReverse = await call('sync_restore_preview', { ...args, path: args.path + '.zstd',
      content: compressed.toString('base64'), localContent: zipped.contentBase64 });
    assert.equal(zippedReverse.canonicalContentBase64, compressed.toString('base64'));
    await active.close();
    active = await first.restart();
    start();
    assert.deepEqual(await call('sync_conflict_plan', { conflicts }), plan);
    assert.deepEqual(await call('sync_restore_preview', args), restored);
    record.status = await active.request('status');
    assert.deepEqual(record.status.issues, []);
    await active.close();
    for (const [file, digest] of Object.entries(record.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    record.originalFilesUnchanged = true;
    record.sandboxCloseChecksPassed = true;
    record.verified = true;
  });
