import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstat, mkdir, readFile, readdir, realpath, unlink, writeFile } from 'node:fs/promises';
import { dirname, join, relative } from 'node:path';
import test from 'node:test';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

// Fixed official archive and SRI from docs/DSH_PLUGIN_MATRIX.csv.
const dida = ['dsh-dida-0.2.15.tgz',
  'sha512-aCnAzNUDFc+JzkEtkJ2loLqNZnwT/WeZ3vOAyAvF+n1QEvbZMrmSePfg+lKlyRMM9VlK5p69Ean4IwgrSmA93g=='];
const issues = ['Web client contributions require the original web host'];
const catalogPath = new URL('../../app/src/main/assets/plugin_dependencies.json', import.meta.url);
const scope = { sessionId: 'round38-dida-business' };
const unconfigured = 'TickTick bridge: not configured (no token)';
const disconnected = 'TickTick bridge: configured but not connected';
const tokenFixture = 'round38-offline-dida-placeholder-not-a-real-credential';
const tools = ['ticktick_status', 'ticktick_lists', 'ticktick_tasks', 'ticktick_add', 'ticktick_complete',
  'ticktick_delete', 'ticktick_due', 'ticktick_reorder', 'ticktick_completed', 'ticktick_search', 'ticktick_batch_add'];
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

async function originalFiles(directory, prefix = '') {
  const entries = await readdir(join(directory, prefix), { withFileTypes: true });
  const groups = await Promise.all(entries.map(async entry => {
    const path = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) return originalFiles(directory, path);
    assert.equal(entry.isFile(), true, path);
    return [path];
  }));
  return groups.flat().sort();
}

async function fixture(t, name) {
  let filenames, originals, privateTokenPath, originalFilesUnchanged = false, catalogUnchanged = false, tokenConfigured = false;
  const transcript = [];
  const catalog = await readFile(catalogPath);
  const dependencyPins = JSON.parse(catalog);
  assert.equal(Array.isArray(dependencyPins), true);
  const p = await open(t, dida, async pkg => {
    filenames = await originalFiles(pkg);
    originals = Object.fromEntries(await Promise.all(filenames.map(async file =>
      [file, hash(await readFile(join(pkg, file)))])));
    assert.deepEqual(stageLocked(pkg).roots, { zod: '4.6.7' });
  }, issues, { offlineImports: true });
  let active = p;
  const tokenFile = join(p.home, '.ticktick-token');
  transcript.push({ op: 'init', result: p.init });
  const request = async (op, params = {}) => {
    try {
      const result = await active.request(op, params);
      assert.ok(!JSON.stringify(result).includes(tokenFixture), 'the placeholder credential must never enter plugin output');
      transcript.push({ op, params: structuredClone(params), result: structuredClone(result) });
      return result;
    } catch (error) {
      assert.ok(!error.message.includes(tokenFixture));
      transcript.push({ op, params: structuredClone(params), error: error.message });
      throw error;
    }
  };
  const tool = (name, args = {}) => {
    assert.ok(!tokenConfigured || name === 'ticktick_status',
      'while a placeholder is configured only the documented connection-free status action may run');
    return request('tool', { name, arguments: args, sessionId: scope.sessionId });
  };
  t.after(async () => {
    if (!process.env.MAPLE_DIDA_EVIDENCE_DIR) return;
    await mkdir(process.env.MAPLE_DIDA_EVIDENCE_DIR, { recursive: true });
    await writeFile(join(process.env.MAPLE_DIDA_EVIDENCE_DIR, name + '.json'),
      JSON.stringify({ package: dida, scope, originalFilesUnchanged, originalFileCount: filenames.length,
        sha256: originals, dependencyCatalog: { pins: dependencyPins.length, sha256: hash(catalog), unchanged: catalogUnchanged },
        privateTokenPath, transcript }, null, 2) + '\n');
  });
  return {
    ...p, request, tool, tokenFile,
    status: () => tool('ticktick_status'),
    async writeToken(value) {
      await writeFile(tokenFile, value, { mode: 0o600 });
      tokenConfigured = value.trim() !== '';
      const [packagePath, homePath, tokenPath] = await Promise.all([realpath(p.pkg), realpath(p.home), realpath(tokenFile)]);
      assert.equal(relative(packagePath, homePath), join('.maple-data', '.dsh'));
      assert.equal(dirname(tokenPath), homePath);
      assert.equal((await lstat(tokenFile)).isSymbolicLink(), false);
      privateTokenPath = { packagePath, homePath, tokenPath, packageRelativeToken: relative(packagePath, tokenPath) };
      transcript.push({ privateFixtureWrite: { path: privateTokenPath.packageRelativeToken,
        bytes: Buffer.byteLength(value), sha256: hash(value), configured: tokenConfigured } });
    },
    async clearToken() {
      await unlink(tokenFile);
      tokenConfigured = false;
      await assert.rejects(lstat(tokenFile), { code: 'ENOENT' });
      transcript.push({ privateFixtureRemoved: '.maple-data/.dsh/.ticktick-token' });
    },
    async restart() {
      await active.close();
      active = await active.restart();
      transcript.push({ op: 'restart', result: active.init });
      assert.deepEqual(active.init.issues, issues);
      assert.equal(active.init.tools.length, 11);
      assert.ok(!JSON.stringify(active.init).includes(tokenFixture));
    },
    async unchanged() {
      const after = Object.fromEntries(await Promise.all(filenames.map(async file =>
        [file, hash(await readFile(join(p.pkg, file)))])));
      assert.deepEqual(after, originals, 'all files in the SRI-verified original archive must remain unchanged');
      assert.equal(hash(await readFile(catalogPath)), hash(catalog), 'the existing dependency pins must remain unchanged');
      catalogUnchanged = true;
      originalFilesUnchanged = true;
    },
  };
}

test('market dida status detects only its private placeholder file live and restores the disconnected state across real restarts',
  { skip: !available(dida), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'status-file-restart');
    assert.deepEqual(p.init.tools.map(tool => tool.function.name).sort(), [...tools].sort());
    assert.equal(p.init.registeredPrompts, 1);
    assert.equal(p.init.schema.properties.token.writeOnly, true);
    assert.equal(Object.hasOwn(p.init.config, 'token'), false);
    assert.equal(p.init.config.tokenFile, '');
    assert.deepEqual(await p.status(), { text: unconfigured });
    await assert.rejects(lstat(p.tokenFile), { code: 'ENOENT' });
    const prompts = await p.request('prompts', { scope });
    assert.ok(prompts.sections.some(section => section.name === 'ticktick:usage' && section.text.includes('ticktick_status')));

    await p.writeToken(' \n\t');
    assert.deepEqual(await p.status(), { text: unconfigured }, 'a whitespace-only file must remain unconfigured');
    await p.writeToken('  ' + tokenFixture + '\n');
    assert.deepEqual(await p.status(), { text: disconnected }, 'status reads the private file without connecting');
    assert.deepEqual(await p.status(), { text: disconnected });
    const other = await fixture(t, 'isolated-status-instance');
    assert.notEqual(other.home, p.home);
    assert.deepEqual(await other.status(), { text: unconfigured });
    await assert.rejects(lstat(other.tokenFile), { code: 'ENOENT' });

    await p.restart();
    assert.deepEqual(await p.status(), { text: disconnected }, 'a new host restores configuration without an MCP handshake');
    assert.equal(await readFile(p.tokenFile, 'utf8'), '  ' + tokenFixture + '\n');
    await p.clearToken();
    assert.deepEqual(await p.status(), { text: unconfigured }, 'removing the private file is observed on the next call');
    await p.restart();
    assert.deepEqual(await p.status(), { text: unconfigured });
    await assert.rejects(lstat(p.tokenFile), { code: 'ENOENT' });
    assert.deepEqual(await other.status(), { text: unconfigured });
    await p.unchanged();
    await other.unchanged();
  });

test('market dida returns its original no-credential and invalid-task reasons before any remote operation',
  { skip: !available(dida), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'unconfigured-and-validation');
    assert.deepEqual(await p.status(), { text: unconfigured });
    const noToken = /no token: set it in the TickTick settings card or write the API 口令 to the token file/;
    for (const [name, args] of [
      ['ticktick_lists', {}],
      ['ticktick_tasks', { projectId: 'round38-project' }],
      ['ticktick_add', { title: 'Round 38 offline task fixture' }],
    ]) await assert.rejects(p.tool(name, args), noToken, name + ' must report the missing credential without returning fake task data');

    for (const [name, args, reason] of [
      ['ticktick_add', { title: ' \n\t' }, /title required/],
      ['ticktick_search', { query: ' \t' }, /query required/],
      ['ticktick_batch_add', { tasks: [{ title: ' ' }] }, /at least one non-empty title required/],
      ['ticktick_complete', { id: '', projectId: 'round38-project' }, /id required/],
      ['ticktick_complete', { id: 'round38-task', projectId: '' }, /projectId required/],
    ]) await assert.rejects(p.tool(name, args), reason, name);
    assert.deepEqual(await p.status(), { text: unconfigured });
    await assert.rejects(lstat(p.tokenFile), { code: 'ENOENT' });
    await p.restart();
    assert.deepEqual(await p.status(), { text: unconfigured });
    await assert.rejects(p.tool('ticktick_lists'), noToken);
    await p.unchanged();
  });
