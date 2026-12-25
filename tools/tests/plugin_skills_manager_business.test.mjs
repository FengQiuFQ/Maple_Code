import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstat, mkdir, readFile, readdir, realpath, writeFile } from 'node:fs/promises';
import { dirname, isAbsolute, join, relative, sep } from 'node:path';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

// Exact official archive and SRI recorded in docs/DSH_PLUGIN_MATRIX.csv.
const manager = ['dsh-go-skills-manager-1.0.8.tgz',
  'sha512-K6g38zs2CWJouqcu0gdopdbCmwtL86hwIEk+5l8DukorHvC/RJf1fuGVnkb7Q172vS0PMA1xhAk+9BY22CasyQ=='];
const instructions = '点技能行开关；导入请填写 GitHub SKILL.md 地址。';
const managerRow = { title: 'skills-manager', subtitle: '已安装', trailing: '全局',
  action: { id: 'toggle', args: { name: 'skills-manager' } } };
const nodes = value => value && typeof value === 'object'
  ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

async function originalFiles(directory, prefix = '') {
  const entries = await readdir(join(directory, prefix), { withFileTypes: true });
  const groups = await Promise.all(entries.map(async entry => {
    const name = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) return originalFiles(directory, name);
    assert.equal(entry.isFile(), true, 'the archive fixture must contain regular files: ' + name);
    return [name];
  }));
  return groups.flat().sort();
}

async function until(read, accept) {
  const deadline = Date.now() + 3_000;
  let value;
  do {
    value = await read();
    if (accept(value)) return value;
    await delay(25);
  } while (Date.now() < deadline);
  assert.fail('Original skills-manager data did not reach the expected state: ' + JSON.stringify(value));
}

async function fixture(t, name) {
  let originals, filenames, originalFilesUnchanged = false, privateDirectory;
  const transcript = [];
  const p = await open(t, manager, async pkg => {
    filenames = await originalFiles(pkg);
    originals = Object.fromEntries(await Promise.all(filenames.map(async file =>
      [file, hash(await readFile(join(pkg, file)))])));
    assert.deepEqual(stageLocked(pkg).roots, { commander: '15.1.0', yaml: '2.9.1' });
  });
  assert.ok(filenames.length > 50, 'hash every original file, including the bundled CLI');
  let active = p;
  const hub = join(p.home, '.skills-manager');
  const proxyFile = join(hub, '.skills', 'gh-proxy.txt');
  transcript.push({ op: 'init', result: p.init });
  const request = async (op, params = {}) => {
    try {
      const result = await active.request(op, params);
      transcript.push({ op, params: structuredClone(params), result: structuredClone(result) });
      if (result.issues) assert.deepEqual(result.issues, []);
      return result;
    } catch (error) {
      transcript.push({ op, params: structuredClone(params), error: error.message });
      throw error;
    }
  };
  const context = (scope, hostContext) => ({ scope, ...(hostContext === undefined ? {} : { hostContext }) });
  const view = (scope = {}, hostContext) => request('view', {
    id: 'manager', surface: 'panels', ...context(scope, hostContext),
  });
  const feed = (scope = {}, hostContext) => request('feed', { id: 'manager', ...context(scope, hostContext) });
  const action = (action, value, scope = {}, hostContext) => request('invoke', {
    id: 'manager', surface: 'panel', action, userGesture: true,
    ...(value === undefined ? {} : { value }), ...context(scope, hostContext),
  });
  t.after(async () => {
    if (!process.env.MAPLE_SKILLS_MANAGER_EVIDENCE_DIR) return;
    await mkdir(process.env.MAPLE_SKILLS_MANAGER_EVIDENCE_DIR, { recursive: true });
    await writeFile(join(process.env.MAPLE_SKILLS_MANAGER_EVIDENCE_DIR, name + '.json'),
      JSON.stringify({ package: manager, originalFilesUnchanged, originalFileCount: filenames.length,
        sha256: originals, privateDirectory, transcript }, null, 2) + '\n');
  });
  return {
    ...p, hub, proxyFile, request, view, feed, action,
    async click(label, scope = {}, hostContext) {
      const button = nodes((await view(scope, hostContext)).view).find(node => node.label === label && node.action);
      assert.ok(button, 'the original view must expose the ' + label + ' action');
      assert.ok(['refresh', 'doctor', 'update-all'].includes(button.action));
      return action(button.action, undefined, scope, hostContext);
    },
    async submitProxy(value) {
      const form = nodes((await view()).view).find(node => node.type === 'form' && node.submit === 'set-proxy');
      const field = nodes(form).find(node => node.type === 'textField');
      assert.equal(form?.label, 'GitHub 代理');
      assert.equal(form.submitLabel, '保存');
      assert.equal(field?.bind, 'data.proxyDraft');
      return action(form.submit, { values: { [field.bind]: value } });
    },
    async restart() {
      await active.close();
      active = await active.restart();
      transcript.push({ op: 'restart', result: active.init });
      assert.deepEqual(active.init.issues, []);
    },
    async privateHub() {
      const [packagePath, homePath, hubPath, proxyParentPath] = await Promise.all([
        realpath(p.pkg), realpath(p.home), realpath(hub), realpath(dirname(proxyFile)),
      ]);
      assert.equal(relative(packagePath, homePath), join('.maple-data', '.dsh'));
      assert.equal(relative(homePath, hubPath), '.skills-manager');
      assert.equal(relative(hubPath, proxyParentPath), '.skills');
      assert.equal((await lstat(hub)).isSymbolicLink(), false);
      for (const legacy of [join(p.pkg, '.home', '.skills-manager'), join(p.pkg, '.skills-manager')]) {
        await assert.rejects(lstat(legacy), { code: 'ENOENT' });
      }
      const catalog = JSON.parse(await readFile(join(hub, '.skills', 'agent-catalog.json'), 'utf8'));
      assert.equal(catalog.agents.find(agent => agent.id === 'dsh-go').globalSkillsDir, '$dshHome/skills');
      privateDirectory = { packagePath, homePath, hubPath, proxyParentPath,
        packageRelativeHub: relative(packagePath, hubPath), legacyHubAbsent: true };
      return privateDirectory;
    },
    async unchanged() {
      const after = Object.fromEntries(await Promise.all(filenames.map(async file =>
        [file, hash(await readFile(join(p.pkg, file)))])));
      assert.deepEqual(after, originals, 'the SRI-verified official package must remain unchanged');
      const invoked = transcript.filter(item => item.op === 'invoke').map(item => item.params.action);
      assert.ok(invoked.every(name => ['refresh', 'doctor', 'set-proxy', 'update-all', 'install', 'toggle', 'pin-add', 'unpin'].includes(name)));
      originalFilesUnchanged = true;
    },
  };
}

test('market skills-manager renders global and session panels and refreshes actual private local skill files',
  { skip: !available(manager), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'views-refresh');
    assert.equal(p.init.native.state, 'ok');
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands, []);
    const contribution = p.init.native.contributes.panels.find(item => item.id === 'manager');
    assert.equal(contribution.ready, true);
    assert.equal(contribution.live, true);
    assert.deepEqual(contribution.placement, ['session.tab', 'features']);
    const global = await p.view();
    assert.equal(global.view.v, 2);
    assert.equal(global.live, true);
    assert.equal(p.init.registeredSkills, 1);
    assert.equal(global.data.listOk, true);
    assert.equal(global.data.doctorOut, instructions);
    assert.equal(global.data.wsPath, '');
    assert.equal(global.data.wsCount, 0);
    assert.equal(global.data.wsSec, '工作区固定（在会话里打开）');
    assert.deepEqual(global.data.rows, [managerRow]);
    await p.privateHub();

    const localName = 'round38-local-fixture';
    const localDirectory = join(p.home, 'skills', localName);
    await mkdir(localDirectory, { recursive: true });
    await writeFile(join(localDirectory, 'SKILL.md'),
      '---\nname: round38-local-fixture\ndescription: Local refresh fixture\n---\n\n# Local refresh fixture\n');
    assert.deepEqual((await p.feed()).data.rows, [managerRow], 'a cached feed must not invent an unrequested refresh');
    const refreshed = await p.click('刷新');
    assert.deepEqual(refreshed.effects, [{ type: 'refresh', id: 'manager' }]);
    const after = await until(p.view, panel => panel.data.rows.some(row => row.title === localName));
    assert.notEqual(after.rev, global.rev);
    assert.equal(after.data.listOk, true);
    assert.equal(after.data.doctorOut, instructions);
    assert.deepEqual(after.data.rows, [{ title: localName, subtitle: '本地自建' }, managerRow]);

    const scope = { sessionId: 'round38-skills-manager' };
    const hostContext = { sessionId: scope.sessionId, workspace: { label: 'Round 38 skills workspace' } };
    const session = await p.view(scope, hostContext);
    assert.equal(session.live, true);
    assert.equal(session.data.wsTitle, hostContext.workspace.label);
    assert.equal(session.data.wsSec, '固定到当前工作区');
    assert.ok(session.data.wsHint.startsWith('工作区：'));
    assert.equal(session.data.wsCount, 1);
    assert.deepEqual(session.data.rows, after.data.rows);
    assert.deepEqual(session.data.pinnedRows, []);
    const workspaceRoot = await realpath(dirname(p.workspace));
    const workspacePath = await realpath(session.data.wsPath);
    const workspaceRelative = relative(workspaceRoot, workspacePath);
    assert.ok(workspaceRelative && !isAbsolute(workspaceRelative) && !workspaceRelative.split(sep).includes('..'));
    await p.click('刷新', scope, hostContext);
    const sessionRefresh = await until(() => p.view(scope, hostContext), panel => panel.rev !== session.rev);
    assert.equal(sessionRefresh.data.wsPath, session.data.wsPath);
    await p.click('刷新');
    const globalAgain = await until(p.view, panel => panel.data.wsCount === 1);
    assert.equal(globalAgain.data.wsPath, '');
    assert.equal(globalAgain.data.wsSec, '工作区固定（在会话里打开）');
    await p.unchanged();
  });

test('market skills-manager checks the private hub and rejects invalid imports before fetching',
  { skip: !available(manager), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'doctor');
    const before = await p.view();
    assert.equal(before.data.doctorOut, instructions);
    const report = '✓ 技能 1 个 · 已分发 1 项 · 过期 0 · 断链 0';
    const result = await p.click('体检');
    assert.deepEqual(result.effects, [{ type: 'patch', id: 'manager', data: { doctorOut: report } }]);
    const after = await until(p.feed, value => value.data.doctorOut === report);
    assert.equal(after.live, true);
    assert.notEqual(after.rev, before.rev);
    assert.equal(after.data.listOk, true);
    assert.deepEqual(after.data.rows, [managerRow]);
    assert.ok(nodes(before.view).some(node => node.type === 'callout' && node.text?.$ === 'data.doctorOut'));
    const update = await p.click('全部更新');
    assert.equal(update.deferred, true);
    assert.deepEqual(update.effects, [{ type: 'toast', text: '没有可更新的技能' }]);
    const form = nodes(before.view).find(node => node.type === 'form' && node.submit === 'install');
    const field = nodes(form).find(node => node.type === 'textField');
    assert.equal(field?.bind, 'data.sourceUrl');
    for (const [url, reason] of [
      ['https://fixture.invalid/SKILL.md', 'Expected a GitHub SKILL.md URL'],
      ['https://github.com/a/b/blob/main/SKILL.md#sha256=bad', 'Invalid SHA-256'],
    ]) {
      const rejected = await p.action(form.submit, { values: { [field.bind]: url } });
      assert.equal(rejected.deferred, true);
      assert.equal(toast(rejected), reason);
    }
    assert.equal((await p.feed()).rev, after.rev);
    await p.privateHub();
    await p.unchanged();
  });

test('market skills-manager preserves workspace-only distribution and refreshes the visible skill catalog',
  { skip: !available(manager), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'workspace-distribution');
    const scope = { sessionId: 'skills-project' };
    const hostContext = { ...scope, workspace: { label: 'Example', key: 'workspace-a' } };
    const other = { sessionId: 'other', workspace: { label: 'Example', key: 'workspace-b' } };
    const catalog = async context => (await p.request('skills.list', { hostContext: context })).skills.map(s => s.name);
    const { id, args } = (await p.view()).data.rows[0].action;
    assert.deepEqual(await catalog(), ['skills-manager']);
    assert.equal(toast(await p.action(id, args)), '已停用 skills-manager');
    assert.deepEqual(await catalog(), []);
    assert.equal(toast(await p.action('pin-add', { value: [args.name] }, scope, hostContext)), '已固定 1 个到当前工作区');
    assert.deepEqual(await catalog(hostContext), ['skills-manager']);
    assert.deepEqual(await catalog(other), []);
    await p.restart();
    assert.deepEqual(await catalog(), []);
    assert.deepEqual(await catalog(hostContext), ['skills-manager']);
    assert.deepEqual(await catalog(other), []);
    const item = await p.request('skills.get', { ...args, hostContext });
    assert.match(item.content, /# Skills Manager/);
    const { action } = (await p.view(scope, hostContext)).data.pinnedRows[0];
    assert.equal(toast(await p.action(action.id, action.args, scope, hostContext)), '已从工作区移除 skills-manager');
    assert.deepEqual(await catalog(hostContext), []);
    assert.equal(toast(await p.action(id, args)), '已启用 skills-manager');
    assert.deepEqual(await catalog(other), ['skills-manager']);
    await p.unchanged();
  });

test('market skills-manager validates the private v2 proxy form and persists only fixture text across save, clear and restart',
  { skip: !available(manager), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'proxy-persistence');
    assert.equal((await p.view()).data.proxyDraft, '');
    const originalPaths = await p.privateHub();
    for (const invalid of ['fixture.invalid', 'javascript:fixture', 'https://fixture.invalid bad']) {
      const rejected = await p.submitProxy(invalid);
      assert.equal(toast(rejected), '代理需是 http(s) 地址');
      assert.deepEqual(rejected.effects, [{ type: 'toast', text: '代理需是 http(s) 地址' }]);
      await assert.rejects(readFile(p.proxyFile, 'utf8'), { code: 'ENOENT' });
      assert.equal((await p.feed()).data.proxyDraft, '');
    }
    const fixtureAddress = 'https://fixture.invalid';
    const saved = await p.submitProxy(fixtureAddress);
    assert.equal(toast(saved), '已设置代理：' + fixtureAddress);
    assert.ok(saved.effects.some(effect => effect.type === 'refresh' && effect.id === 'manager'));
    assert.equal(await readFile(p.proxyFile, 'utf8'), fixtureAddress + '\n');
    await until(p.view, panel => panel.data.proxyDraft === fixtureAddress);
    await p.restart();
    const restored = await p.view();
    assert.equal(restored.data.proxyDraft, fixtureAddress);
    assert.equal(await readFile(p.proxyFile, 'utf8'), fixtureAddress + '\n');
    assert.deepEqual(await p.privateHub(), originalPaths);

    const other = await fixture(t, 'proxy-isolated-instance');
    assert.equal((await other.view()).data.proxyDraft, '');
    const otherPaths = await other.privateHub();
    assert.notEqual(otherPaths.packagePath, originalPaths.packagePath);
    assert.notEqual(otherPaths.homePath, originalPaths.homePath);
    assert.notEqual(otherPaths.hubPath, originalPaths.hubPath);
    await assert.rejects(readFile(other.proxyFile, 'utf8'), { code: 'ENOENT' });

    const cleared = await p.submitProxy('');
    assert.equal(toast(cleared), '已清除代理，恢复直连');
    assert.ok(cleared.effects.some(effect => effect.type === 'refresh' && effect.id === 'manager'));
    await assert.rejects(readFile(p.proxyFile, 'utf8'), { code: 'ENOENT' });
    await until(p.view, panel => panel.data.proxyDraft === '');
    await p.restart();
    assert.equal((await p.view()).data.proxyDraft, '');
    await assert.rejects(readFile(p.proxyFile, 'utf8'), { code: 'ENOENT' });
    assert.deepEqual(await p.privateHub(), originalPaths);
    assert.equal((await other.view()).data.proxyDraft, '');
    await p.unchanged();
    await other.unchanged();
  });
