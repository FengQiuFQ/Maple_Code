import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, preload } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const host = join(root, 'app/src/main/assets/plugin_host/host.mjs');
const tower = ['dsh-tower-2.12.0.tgz',
  'sha512-2kB4+oIBOylCeOiYApZ3/0HT20ukfncwJ8djgpC+sKgB2qaSNcpDHPFFo3HVB6g1Ucy3lWGfakk/ZQ1dYFm44g=='];
const pins = JSON.parse(await readFile(join(root, 'app/src/main/assets/plugin_dependencies.json'), 'utf8'));
const direct = ['@deepseek-ai/schemastery', '@sinclair/typebox'];
const cached = direct.every(name => pins.some(pin => pin.name === name &&
  existsSync(join(root, 'work/plugin-dev/vendor23', `${name.replaceAll('/', '__')}-${pin.version}.tgz`))));
const toolNames = ['tower_init', 'tower_plan', 'tower_mission', 'tower_inspect', 'tower_spawn',
  'tower_interrupt', 'tower_send', 'tower_inbox', 'tower_complete', 'tower_finding', 'tower_review',
  'tower_merge', 'tower_rebase', 'tower_teardown', 'tower_recover', 'tower_wait', 'tower_verify', 'tower_mode'];
const issues = ['Unsupported plugin services: agentPresets', 'Web client contributions require the original web host'];
const skillNames = ['tower-recovery', 'tower-review', 'tower-worker-protocol'];
const sha = value => createHash('sha256').update(value).digest('hex');

async function fixture(t) {
  const base = join(root, 'work/plugin-dev/audit23/round35/tower');
  await mkdir(base, { recursive: true });
  const directory = await mkdtemp(join(base, 'test-'));
  const pkg = join(directory, 'package'), workspaces = join(directory, 'workspaces-package');
  const closers = [];
  t.after(async () => {
    for (const close of closers) await close();
    await rm(directory, { recursive: true, force: true });
  });
  const archive = join(root, 'work/dsh-go-audit-233/packages', tower[0]);
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), tower[1]);
  const prepared = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-B', '-X', 'utf8', '-c', `
import csv, json, sys
from pathlib import Path
import plugin_market_audit as audit
archive, directory = Path(sys.argv[1]), Path(sys.argv[2])
with (audit.ROOT / 'docs/DSH_PLUGIN_MATRIX.csv').open(encoding='utf-8-sig', newline='') as stream:
    row, = [row for row in csv.DictReader(stream) if row['包名'] == 'dsh-tower']
assert row['精确版本'] == '2.12.0'
assert row['SHA512-SRI'] == sys.argv[3] == 'sha512-' + audit.digest(archive, 'sha512', 'base64')
members, _ = audit.archive_members(archive)
audit.unpack(archive, directory, members)
package = directory / 'package'
manifest = audit.read_json(package / 'package.json')
assert (manifest['name'], manifest['version']) == ('dsh-tower', '2.12.0')
closure = {}
roots = audit.stage_dependencies(package, manifest['dependencies'], audit.locked_dependencies(), closure)
assert set(roots) == {'@deepseek-ai/schemastery', '@sinclair/typebox'}
declared_pins = audit.read_json(audit.ROOT / 'app/src/main/assets/plugin_dependencies.json')
for location, version in closure.items():
    dependency = audit.read_json(package / location / 'package.json')
    assert any(pin['name'] == dependency['name'] and pin['version'] == version and
               pin['dependencies'] == dependency.get('dependencies', {}) for pin in declared_pins)
originals = {file.relative_to(package).as_posix(): audit.digest(file)
             for file in package.rglob('*') if file.is_file()}
print(json.dumps({'roots': roots, 'originals': originals}))
`, archive, directory, tower[1]], { cwd: here, encoding: 'utf8' });
  assert.equal(prepared.status, 0, prepared.error?.message ?? prepared.stderr);
  const staged = JSON.parse(prepared.stdout);
  assert.deepEqual(Object.keys(staged.roots).sort(), direct);
  const offline = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + preload,
    '--import', pathToFileURL(preload).href, '--input-type=module', '--eval', `
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
assert.throws(() => execFileSync('offline-fixture-never-launched'), /Offline plugin test blocked/);
assert.throws(() => fetch('https://offline.invalid/'), /Offline plugin test blocked/);
await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
for (const permission of ['child', 'worker', 'addons']) assert.equal(process.permission.has(permission), false);
`], { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8' });
  assert.equal(offline.status, 0, offline.error?.message ?? offline.stderr);
  // Supply existing plugin-private state; no mode-entry, repository or agent is created.
  const modeFile = join(pkg, '.maple-data', '.dsh', 'tower-mode', 'modes.json');
  const modes = JSON.stringify({ version: 1, modes: { 'tower-on': { on: true, at: 1 } } });
  await mkdir(dirname(modeFile), { recursive: true });
  await writeFile(modeFile, modes);
  await mkdir(workspaces);
  const start = async () => {
    const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
      '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
      '--allow-fs-read=' + workspaces, '--allow-fs-write=' + workspaces,
      '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
      host, pkg, workspaces], { cwd: pkg, env: businessEnv(pkg), stdio: ['pipe', 'pipe', 'pipe'] });
    let serial = 0, stderr = '', closing;
    const pending = new Map();
    child.stderr.on('data', bytes => { stderr += bytes; });
    const exited = new Promise(resolve => child.once('exit', resolve));
    child.once('exit', code => {
      for (const item of pending.values()) {
        clearTimeout(item.timer);
        item.reject(Error(`Tower host exited ${code}: ${stderr}`));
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
    const request = (op, params = {}) => new Promise((resolve, reject) => {
      const id = ++serial;
      const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
      pending.set(id, { resolve, reject, timer });
      child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
    });
    const close = () => closing ??= (async () => { child.stdin.end(); await exited; })();
    closers.push(close);
    const init = await request('init');
    assert.deepEqual(init.issues, issues);
    return { init, request, close, restart: start, pkg,
      tool: (name, args = {}, sessionId) => request('tool', { name, arguments: args, sessionId }),
      command: (args, sessionId = 'tower-off', name = 'tower') => request('command', { name, args, sessionId }),
      unchanged: async () => {
        assert.equal(await readFile(modeFile, 'utf8'), modes);
        await assert.rejects(readFile(join(dirname(modeFile), 'modes.lock')), { code: 'ENOENT' });
        assert.deepEqual(await readdir(join(workspaces, 'default')), []);
        for (const [file, digest] of Object.entries(staged.originals)) assert.equal(sha(await readFile(join(pkg, file))), digest, file);
      } };
  };
  return start();
}

test('original Tower exposes its default entries and enforces real global guards offline across restart',
  { skip: !available(tower) || !cached, timeout: 60000 }, async t => {
    const first = await fixture(t);
    await t.test('ordinary groups expose 18 tools, both commands, one skill provider and two real guards', async () => {
      assert.deepEqual(first.init.tools.map(tool => tool.function.name), toolNames);
      assert.deepEqual(first.init.commands.map(command => command.name), ['tower', 'tasks']);
      assert.equal(first.init.registeredToolGuards, 2);
      assert.equal(first.init.registeredPreStep, true);
      // One mode section plus the exposure-mask and stance pre-step listeners.
      assert.equal(first.init.registeredPrompts, 3);
      assert.equal(first.init.registeredSkills, 1);
      for (const name of ['tower_batch', 'tower_import', 'tower_resource', 'tower_test', 'tower_reload']) {
        await assert.rejects(first.tool(name), new RegExp(`No registered tool: ${name}`));
      }
    });
    await t.test('the bundled skill catalog, bodies and resources match the original package', async () => {
      const catalog = await first.request('skills.list');
      assert.deepEqual(catalog.skills.map(skill => skill.name).sort(), skillNames);
      for (const skill of catalog.skills) {
        assert.equal(skill.provider, 'dsh-tower');
        assert.equal(skill.source, 'bundled');
        assert.deepEqual(skill.invocation, { modelInvocable: true, userInvocable: true });
        const loaded = await first.request('skills.get', { name: skill.name });
        assert.equal(loaded.content, await readFile(join(first.pkg, 'skills', skill.name + '.md'), 'utf8'));
        assert.deepEqual(loaded.resources.sort(), skillNames.map(name => name + '.md'));
        const resource = await first.request('skills.resource', { name: skill.name, path: skill.name + '.md' });
        assert.equal(resource.content, loaded.content);
      }
      await assert.rejects(first.request('skills.get', { name: 'tower-missing' }), /Unknown plugin skill/);
      await assert.rejects(first.request('skills.resource', { name: skillNames[0], path: '../index.js' }), /Invalid skill resource path/);
    });
    await t.test('repository-bound tools reach original argument or repository refusals without a session', async () => {
      const separatelyCovered = new Set(['tower_complete', 'tower_review', 'tower_verify', 'tower_mode']);
      for (const name of toolNames.filter(name => !separatelyCovered.has(name))) {
        await assert.rejects(first.tool(name), /\[tower:(?:invalid-argument|repo-invalid|not-authorized)\]/, name);
      }
    });
    await t.test('global guards reject foreign orchestration and wrong-role calls before dispatch', async () => {
      for (const name of ['subagent', 'workflow', 'todo_write', 'get_goal']) {
        const result = await first.request('tools.guard', { name, arguments: {}, sessionId: 'tower-on', callId: 'guard-' + name });
        assert.equal(result.denied, true);
        assert.equal(result.reason, `tower mode: ${name} is disabled while Tower mode is active; use the Tower tools or run /tower off`);
      }
      assert.deepEqual(await first.request('tools.guard', { name: 'subagent', arguments: {} }), { denied: false });
      assert.deepEqual(await first.request('tools.guard', { name: 'read_file', arguments: {}, sessionId: 'tower-on' }), { denied: false });
      for (const name of ['tower_complete', 'tower_review', 'tower_verify']) {
        const result = await first.request('tools.guard', { name, arguments: {}, sessionId: 'tower-off' });
        assert.equal(result.denied, true);
        assert.match(result.reason, /belongs to|belongs to assigned/);
        assert.match(result.reason, /You are acting as: tower\.$/);
        // Empty arguments would fail the original handler's own validation if it ran.
        const denied = await first.tool(name, {}, 'tower-off');
        assert.equal(denied.isError, true);
        assert.equal(denied.text, 'Error: ' + result.reason);
        assert.deepEqual(denied.error, { message: result.reason });
      }
    });
    await t.test('mode reads and malformed actions preserve state while Git execution stays blocked', async () => {
      const anonymous = JSON.parse((await first.tool('tower_mode')).text);
      assert.equal(anonymous.mode, 'unknown');
      assert.equal(anonymous.agentId, null);
      assert.equal(anonymous.pluginVersion, '2.12.0');
      assert.equal(anonymous.modeStore.status, 'ok');
      assert.equal(anonymous.hotReload.disabled, true);
      for (const [sessionId, expected] of [['tower-on', 'on'], ['tower-off', 'off']]) {
        const value = JSON.parse((await first.tool('tower_mode', {}, sessionId)).text);
        assert.equal(value.mode, expected);
        assert.equal(value.agentId, sessionId);
        assert.equal(value.workspaceLock.held, false);
      }
      const noAgent = JSON.parse((await first.tool('tower_mode', { active: true, reason: 'offline fixture' })).text);
      assert.equal(noAgent.ok, false);
      assert.match(noAgent.error, /requires a live calling agent/);
      await assert.rejects(first.tool('tower_mode', { active: true }, 'tower-off'), /requires a non-empty reason/);
      await assert.rejects(first.tool('tower_mode', { active: 'takeover', reason: 'offline fixture' }, 'tower-on'), /requires authorization/);
      for (const [args, message] of [['reload', /disabled by component tower-hmr/],
        ['base fixture', /Run \/tower on first/], ['takeover', /Usage: \/tower takeover/]]) {
        await assert.rejects(first.command(args), message);
      }
      await assert.rejects(first.request('command', { name: 'tower', args: 'reload' }), /requires a live agent/);
      await assert.rejects(first.request('command', { name: 'tasks', args: '' }), /needs a session with a working directory/);
      for (const [name, args] of [['tower', 'tasks'], ['tasks', '']]) {
        await assert.rejects(first.command(args, 'tower-off', name), /\[tower:repo-invalid\] not a git repository:/);
      }
      await first.unchanged();
    });
    const prompt = sessionId => first.request('prompts', { scope: { sessionId } });
    const active = await prompt('tower-on');
    assert.deepEqual(active.sections.map(section => section.name), ['tower:mode']);
    assert.match(active.sections[0].text, /Tower mode is active for this session/);
    assert.deepEqual((await prompt('tower-off')).sections, []);
    await first.close();
    const restored = await first.restart();
    assert.deepEqual(restored.init.tools, first.init.tools);
    assert.equal(restored.init.registeredToolGuards, 2);
    assert.equal(JSON.parse((await restored.tool('tower_mode', {}, 'tower-on')).text).mode, 'on');
    assert.equal((await restored.request('tools.guard', { name: 'subagent', arguments: {}, sessionId: 'tower-on' })).denied, true);
    assert.deepEqual((await restored.request('prompts', { scope: { sessionId: 'tower-on' } })).sections, active.sections);
    assert.deepEqual((await restored.request('skills.list')).skills.map(skill => skill.name).sort(), skillNames);
    await restored.unchanged();
  });
