import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

// Exact original archive and SHA512-SRI from docs/DSH_PLUGIN_MATRIX.csv.
const gate = ['dsh-ai-permission-gate-0.1.2.tgz',
  'sha512-ErLDq5mgklviCO+V/J7bPIyY7Iej+jpv8bQ8+gSLmh685pEYZC2RasUGrQOdXJ6W8yJ9BNmNWAzOClgB7WiR2A=='];
const scope = { sessionId: 'permission-gate-synthetic' };
const windows = process.platform === 'win32';
const policyText = [
  '# Synthetic permission fixtures', '', '## 权限表',
  '| 路径 | 性质 | 读 | 写 | 建 | 删 |', '|---|---|---|---|---|---|',
  '| docs | 工作 | √ | × | √ | × |',
  '| docs/fixed.txt | 工作 | √ | √ | × | × |',
  '| closed | 工作 | × | × | × | × |',
  '| 兜底 | 工作 | × | × | × | × |', '',
].join('\n');

async function hashes(directory) {
  const files = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) files.push(...await hashes(path));
    else files.push([path, createHash('sha256').update(await readFile(path)).digest('hex')]);
  }
  return files;
}

async function openGate(t, mode = 'enforce') {
  let state, policy, originals;
  const p = await open(t, gate, async pkg => {
    originals = await hashes(pkg);
    const home = join(pkg, '.home', '.dsh', 'system-control');
    state = join(home, 'state');
    // The bundle treats its whole package as code. Ordinary files therefore
    // live in the helper's sibling workspace, within this same temporary root.
    const workspace = join(dirname(pkg), 'workspaces-package', 'default');
    policy = join(workspace, 'policy.md');
    await mkdir(state, { recursive: true });
    await writeFile(join(home, 'config.json'), JSON.stringify({ workspace, policyFile: policy,
      dataDir: state, pluginsDir: join(home, 'plugins'), extraCodeDirs: [], sealedPaths: [],
      backupFile: join(state, 'policy-backup.md'), timezone: 'UTC' }));
    await writeFile(join(state, 'mode.json'), JSON.stringify({ mode }));
  });
  await mkdir(join(p.workspace, 'docs'), { recursive: true });
  await mkdir(join(p.workspace, 'closed'));
  const fixtures = ['docs/note.txt', 'docs/fixed.txt', 'closed/private.txt', 'unlisted.txt'];
  for (const file of fixtures) await writeFile(join(p.workspace, file), `synthetic ${file}\n`);
  await writeFile(join(p.pkg, 'synthetic-code.txt'), 'synthetic code-lock target\n');
  await writeFile(policy, policyText);
  let call = 0;
  return { ...p, state, policy, fixtures,
    unchanged: async () => {
      for (const [path, hash] of originals)
        assert.equal(createHash('sha256').update(await readFile(path)).digest('hex'), hash, path);
    },
    // Only ask the real registered guard for a decision; no named tool executes.
    guard: (name, args) => p.request('tools.guard', { name, arguments: args,
      sessionId: scope.sessionId, callId: `synthetic-${++call}` }),
    view: () => p.request('view', { id: 'permissions', scope, locale: 'en' }),
    action: action => p.request('invoke', { id: 'permissions', surface: 'panel', action,
      scope, locale: 'en', userGesture: true }),
  };
}

function decision(result, denied, reason) {
  assert.equal(result.denied, denied);
  if (denied) assert.match(result.reason, reason);
  else assert.equal(result.reason, undefined);
}

test('original permission gate registers one real guard and its native panel persists a confirmed mode change',
  { skip: !available(gate) }, async t => {
    const p = await openGate(t, 'shadow');
    assert.equal(p.init.registeredToolGuards, 1);
    assert.deepEqual(p.init.tools, []);
    assert.equal(p.init.native.state, 'ok');
    assert.equal(p.init.native.contributes.panels.find(panel => panel.id === 'permissions').ready, true);
    const first = await p.view();
    assert.deepEqual(first.issues, []);
    assert.equal(first.live, true);
    assert.match(first.data.tierLine, /2\/4 editable/);
    assert.match(JSON.stringify(first.view), /shadow/);
    const opened = await p.request('invoke', { id: 'open-permissions', surface: 'composer.actions',
      scope, locale: 'en', userGesture: true });
    assert.deepEqual(opened.effects, [{ type: 'open', page: 'panel:permissions' }]);
    assert.deepEqual(opened.issues, []);
    await p.action('goTable');
    const table = await p.view();
    assert.deepEqual(table.issues, []);
    assert.match(JSON.stringify(table.view), /docs/);
    assert.match(JSON.stringify(table.view), /closed/);
    await p.action('back');
    await p.action('setEnforce');
    assert.match(JSON.stringify((await p.view()).view), /Lock: back to enforce/);
    assert.equal(JSON.parse(await readFile(join(p.state, 'mode.json'), 'utf8')).mode, 'shadow');
    await p.action('confirmGo');
    assert.equal(JSON.parse(await readFile(join(p.state, 'mode.json'), 'utf8')).mode, 'enforce');
    const audit = (await readFile(join(p.state, 'audit.log'), 'utf8')).trim().split('\n').map(JSON.parse);
    assert.ok(audit.some(row => row.op === 'mode' && row.from === 'shadow' && row.to === 'enforce'));
    await p.close();
    const restarted = await p.restart();
    assert.equal(restarted.init.registeredToolGuards, 1);
    const view = await restarted.request('view', { id: 'permissions', scope, locale: 'en' });
    assert.deepEqual(view.issues, []);
    assert.match(JSON.stringify(view.view), /enforce/);
    await restarted.close();
    await p.unchanged();
  });

test('original permission gate protects synthetic owner data in both modes and keeps its request file writable',
  { skip: !available(gate) }, async t => {
    const p = await openGate(t);
    const code = join(p.pkg, 'synthetic-code.txt');
    for (const mode of ['shadow', 'enforce']) {
      const modeText = JSON.stringify({ mode });
      await writeFile(join(p.state, 'mode.json'), modeText);
      for (const file of ['mode.json', 'baseline.json', 'sealed.json', 'grants.json',
        'usage.json', 'table-rows.json', 'audit.log']) {
        const target = join(p.state, file);
        decision(await p.guard('write', { file_path: target, content: 'synthetic decision only' }),
          true, /模式 \/ 钥匙 \/ 基线 \/ 令牌 \/ 日志/);
        decision(await p.guard('read', { file_path: target }), false);
      }
      decision(await p.guard('edit', { filePath: { path: join(p.state, 'mode.json') },
        old_string: mode, new_string: 'synthetic' }), true, /模式 \/ 钥匙/);
      decision(await p.guard('synthetic_editor', { path: join(p.state, 'mode.json') }), true, /模式 \/ 钥匙/);
      decision(await p.guard('write', { path: code, content: 'synthetic decision only' }),
        mode === 'enforce', /插件代码/);
      decision(await p.guard('read', { file_path: code }), false);
      decision(await p.guard('write', { path: join(p.state, 'requests.json'), content: '{"requests":[]}' }), false);
      assert.equal(await readFile(join(p.state, 'mode.json'), 'utf8'), modeText);
      assert.equal(await readFile(code, 'utf8'), 'synthetic code-lock target\n');
      assert.equal(existsSync(join(p.state, 'requests.json')), false);
    }
    const shadow = (await readFile(join(p.state, 'shadow.log'), 'utf8')).trim().split('\n').map(JSON.parse);
    assert.ok(shadow.some(row => row.kind === 'user'));
    assert.ok(shadow.some(row => row.kind === 'code'));
    await p.close();
    await p.unchanged();
  });

test('original permission gate distinguishes POSIX policy decisions from the Windows descendant-path defect',
  { skip: !available(gate) }, async t => {
    const p = await openGate(t);
    await t.test(windows ? 'Windows: original separator defect permits workspace descendants'
      : 'POSIX: independent read/write/create/delete flags and longest-prefix rules apply', async () => {
      const path = file => join(p.workspace, file);
      const cases = [
        ['read', { file_path: path('closed/private.txt') }, true, /要读.*closed\/private/],
        ['read', { file_path: [path('docs/note.txt'), { path: path('closed/private.txt') }] }, true, /要读/],
        ['read_image', { path: path('docs/note.txt') }, false],
        ['present', { files: [{ filePaths: [path('closed/private.txt')] }] }, true, /要读/],
        ['glob', { path: p.workspace, pattern: 'closed/*.txt' }, true, /要读/],
        ['grep', { path: path('docs'), pattern: 'closed/private.txt' }, false],
        ['list', { path: path('docs') }, true, /要写/],
        ['write', { path: path('docs/note.txt'), content: 'synthetic' }, true, /要写/],
        ['edit', { filePath: path('docs/fixed.txt'), old_string: 'synthetic', new_string: 'changed' }, false],
        ['write', { file_path: path('docs/new.txt'), content: 'synthetic' }, false],
        ['write', { path: path('closed/new.txt'), content: 'synthetic' }, true, /要建/],
        ['apply_patch', { input: `*** Add File: ${path('docs/new-patch.txt')}\n+synthetic` }, false],
        ['apply_patch', { input: `*** Delete File: ${path('docs/fixed.txt')}` }, true, /要删/],
        ['apply_patch', { input: `*** Update File: ${path('docs/note.txt')}\n@@\n-synthetic\n+changed` }, true, /要写/],
        ['synthetic_editor', { path: path('closed/private.txt') }, true, /要写/],
        ['todo_write', { path: path('closed/private.txt') }, false],
        ['read', { path: path('unlisted.txt') }, true, /全局兜底/],
      ];
      for (const [name, args, denied, reason] of cases)
        decision(await p.guard(name, args), !windows && denied, reason);
      t.diagnostic(windows
        ? 'Original 0.1.2 tests resolved Windows paths against workspace + "/"; allow decisions above record that defect, not policy enforcement.'
        : 'All requests reached the original guard; read/write/create/delete flags were checked without executing tools.');
    });
    assert.equal(await readFile(p.policy, 'utf8'), policyText);
    for (const file of p.fixtures)
      assert.equal(await readFile(join(p.workspace, file), 'utf8'), `synthetic ${file}\n`);
    for (const file of ['docs/new.txt', 'docs/new-patch.txt', 'closed/new.txt'])
      assert.equal(existsSync(join(p.workspace, file)), false);
    await p.close();
    await p.unchanged();
  });

test('original permission gate exposes platform-specific shadow, policy refresh, quota and broken-table results',
  { skip: !available(gate) }, async t => {
    const p = await openGate(t, 'shadow');
    const closed = join(p.workspace, 'closed/private.txt');
    decision(await p.guard('present', { files: [closed, { path: closed }, closed] }), false);
    const shadow = join(p.state, 'shadow.log');
    if (windows) assert.equal(existsSync(shadow), false, 'Windows descendants never reach policy shadow accounting');
    else {
      const rows = (await readFile(shadow, 'utf8')).trim().split('\n').map(JSON.parse);
      assert.equal(rows.length, 1, 'duplicate targets produce one shadow record');
      assert.equal(rows[0].rel, 'closed/private.txt');
      assert.equal(rows[0].action, 'read');
    }
    await writeFile(join(p.state, 'mode.json'), '{"mode":"enforce"}');
    decision(await p.guard('read', { path: closed }), !windows, /要读/);
    await writeFile(p.policy, policyText.replace('| closed | 工作 | ×', '| closed | 工作 | √'));
    decision(await p.guard('read', { path: closed }), false);
    await writeFile(join(p.state, 'limits.json'), JSON.stringify({ limits: [{ path: 'docs', action: 'read', perDay: 2 }] }));
    for (let index = 0; index < 3; index++)
      decision(await p.guard('read', { path: join(p.workspace, 'docs/note.txt') }), !windows && index === 2, /2\/2 次/);
    const usage = join(p.state, 'usage.json');
    if (windows) assert.equal(existsSync(usage), false, 'Windows descendants never reach quota accounting');
    else assert.equal(JSON.parse(await readFile(usage, 'utf8')).counts['docs|read'], 2);
    await writeFile(p.policy, '# Synthetic malformed table\n');
    await writeFile(join(p.state, 'mode.json'), '{"mode":"shadow"}');
    decision(await p.guard('read', { path: closed }), !windows, /一行都解析不出来.*刚才还有 4 行/);
    await p.close();
    const restarted = await p.restart();
    decision(await restarted.request('tools.guard', { name: 'read', arguments: { path: closed },
      sessionId: scope.sessionId, callId: 'synthetic-restart' }), !windows, /一行都解析不出来.*刚才还有 4 行/);
    t.diagnostic(windows ? 'Windows allow decisions and absent policy counters reproduce the original package limitation.'
      : 'The original package persists quota usage and rejects a broken table even in shadow mode after restart.');
    await restarted.close();
    await p.unchanged();
  });
