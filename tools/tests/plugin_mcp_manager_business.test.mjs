import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const manager = ['local-mcp-manager-0.9.1.tgz',
  'sha512-cBfFqJPQn4pD2rdJ7mCwYTqy1GlmX4SRC6HnMdn97Uy502nIhFwv6/qc4tpA75W0wqNBdk5CJoGOUDKgUDPpOg=='];
const issues = [
  'Unsupported injected services: typert',
  'Unsupported injected services: credentials',
  'Web client contributions require the original web host',
];
const session = { sessionId: 'offline-mcp-manager-business' };
const seed = { version: 1, revision: 0, servers: [{
  id: 'offline_manager', name: 'Offline MCP fixture', transport: 'stdio', url: '',
  command: 'maple-offline-mcp-fixture-do-not-run', args: ['--fixture', 'initial'], cwd: '',
  headers: [], env: [], tags: [], enabled: false, requireApproval: true, timeoutMs: 60000, tools: {},
}] };
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const nodes = value => value && typeof value === 'object'
  ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;

async function originalFiles(directory, prefix = '') {
  const files = {};
  for (const entry of await readdir(join(directory, prefix), { withFileTypes: true })) {
    const file = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) Object.assign(files, await originalFiles(directory, file));
    else {
      assert.equal(entry.isFile(), true, file);
      files[file] = { sha256: hash(await readFile(join(directory, file))),
        mtimeMs: (await stat(join(directory, file))).mtimeMs };
    }
  }
  return files;
}

async function fixture(t) {
  let originals, dependencies;
  const report = { package: manager, fixture: seed, transcript: [], snapshots: [], passed: false };
  const p = await open(t, manager, async pkg => {
    originals = await originalFiles(pkg);
    assert.equal(Object.keys(originals).length, 27);
    dependencies = stageLocked(pkg);
    dependencies.coordinates = [...new Set(Object.entries(dependencies.closure)
      .map(([path, version]) => path.split('node_modules/').at(-1) + '@' + version))].sort();
    assert.deepEqual(dependencies.roots, { '@modelcontextprotocol/client': '2.4.0', zod: '4.6.6' });
    assert.equal(Object.keys(dependencies.closure).length, 16);
    assert.equal(dependencies.coordinates.length, 13);
    // The original native add form always enables a new server. Seed one disabled
    // record explicitly; every subsequent state mutation goes through its actions.
    const directory = join(pkg, '.maple-data', '.dsh', 'dsh-go', 'plugin-data', 'local-mcp-manager');
    await mkdir(directory, { recursive: true });
    await writeFile(join(directory, 'servers.json'), JSON.stringify(seed, null, 2) + '\n');
  }, issues, { offlineImports: true });
  let active = p;
  report.originals = originals;
  report.dependencies = dependencies;
  report.transcript.push({ op: 'init', result: p.init });
  t.after(async () => {
    if (!process.env.MAPLE_MCP_MANAGER_EVIDENCE_DIR) return;
    await mkdir(process.env.MAPLE_MCP_MANAGER_EVIDENCE_DIR, { recursive: true });
    await writeFile(join(process.env.MAPLE_MCP_MANAGER_EVIDENCE_DIR, 'report.json'),
      JSON.stringify(report, null, 2) + '\n');
  });
  const request = async (op, params = {}) => {
    const result = await active.request(op, params);
    report.transcript.push({ op, params: structuredClone(params), result: structuredClone(result) });
    if (result.issues) assert.deepEqual(result.issues, []);
    if (op === 'invoke') await delay(270);
    return result;
  };
  const view = (scope = session) => request('view', { id: 'mcp-manager', surface: 'panels', scope });
  const invoke = (action, values = {}, scope = session) => request('invoke', {
    id: 'mcp-manager', surface: 'panel', scope, action: action.id,
    value: { ...action.args, ...values }, userGesture: true,
  });
  const action = async (id, values = {}, scope = session, match = () => true) => {
    const node = nodes((await view(scope)).data.content).find(node => node.action?.id === id && match(node));
    assert.ok(node, 'the original panel must expose action ' + id);
    return invoke(node.action, values, scope);
  };
  const settings = async (scope = session) => {
    await action('viewOverview', {}, scope);
    const tabs = nodes((await view(scope)).data.content).find(node => node.type === 'segmented');
    assert.equal(tabs?.onChange.id, 'selectSection');
    await invoke(tabs.onChange, { value: 'settings' }, scope);
  };
  const submit = async (values, scope = session) => {
    const form = nodes((await view(scope)).data.content).find(node => node.type === 'form');
    assert.equal(form?.submit.id, 'saveServer');
    return invoke(form.submit, { values }, scope);
  };
  const saved = async label => {
    const state = JSON.parse(await readFile(join(p.home, 'dsh-go', 'plugin-data', 'local-mcp-manager', 'servers.json'), 'utf8'));
    report.snapshots.push({ label, state });
    assert.ok(state.servers.every(server => server.enabled === false));
    return state;
  };
  return { ...p, report, request, view, invoke, action, settings, submit, saved,
    async restart() {
      await active.close();
      active = await active.restart();
      report.transcript.push({ op: 'restart', result: active.init });
      assert.equal(active.init.native.state, 'ok');
      assert.deepEqual(active.init.tools, []);
    },
    async unchanged() {
      for (const [file, expected] of Object.entries(originals)) {
        assert.equal(hash(await readFile(join(p.pkg, file))), expected.sha256, file);
        assert.equal((await stat(join(p.pkg, file))).mtimeMs, expected.mtimeMs, file);
      }
      report.originalFilesUnchanged = true;
    },
    close: () => active.close(),
  };
}

test('market MCP manager validates original drafts, edits a disabled fixture, preserves revisions across restart and confirms removal offline',
  { skip: !available(manager) }, async t => {
    const p = await fixture(t);
    assert.equal(p.init.native.state, 'ok');
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands, []);
    assert.equal(p.init.config.autoConnect, true);
    assert.equal(p.init.native.contributes.panels.find(item => item.id === 'mcp-manager').ready, true);
    const composer = p.init.native.contributes['composer.tools'].find(item => item.id === 'mcp-open');
    assert.equal(composer.ready, true);
    const opened = await p.request('invoke', { id: composer.id, surface: 'composer.tools', scope: session, userGesture: true });
    assert.deepEqual(opened.effects, [{ type: 'open', page: 'panel:mcp-manager' }]);
    for (const scope of [{}, session]) {
      const panel = await p.view(scope);
      assert.equal(panel.live, true);
      assert.deepEqual(panel.view.children, { $: 'data.content' });
      assert.ok(nodes(panel.data.content).some(node => node.title === seed.servers[0].name && node.trailing === '已停用'));
    }
    assert.deepEqual(await p.saved('seeded-disabled-fixture'), seed);

    await p.action('addServer');
    assert.deepEqual(nodes((await p.view()).data.content).filter(node => node.action?.id === 'chooseTransport')
      .map(node => node.action.args.transport), ['streamable-http', 'sse', 'stdio']);
    await p.action('chooseTransport', {}, session, node => node.action.args.transport === 'streamable-http');
    const name = nodes((await p.view()).data.content).find(node => node.bind === 'data.form.name');
    await p.invoke(name.onChange, { value: 'Unsaved offline draft' });
    await p.action('changeTransport');
    await p.action('resumeConnection');
    assert.equal((await p.view()).data.form.name, 'Unsaved offline draft');
    assert.ok(nodes((await p.view({})).data.content).some(node => node.title === seed.servers[0].name));
    assert.equal(toast(await p.submit({ 'data.form.url': 'not-an-mcp-url' })), '请输入完整的服务器 URL');
    assert.deepEqual(await p.saved('rejected-new-invalid-url'), seed);
    await p.action('back');

    await p.settings({});
    await p.action('editServer', {}, {});
    await p.settings();
    await p.action('editServer');
    const edit = await p.view();
    assert.equal(edit.data.form.command, seed.servers[0].command);
    assert.equal(edit.data.form.argsLines, '--fixture\ninitial');
    assert.equal(toast(await p.submit({
      'data.form.name': 'Edited offline MCP fixture',
      'data.form.command': seed.servers[0].command,
      'data.form.argsLines': '--fixture\nedited\n\n--offline', 'data.form.cwd': '',
    })), '已保存基础设置');
    const edited = { ...seed.servers[0], name: 'Edited offline MCP fixture', args: ['--fixture', 'edited', '--offline'] };
    assert.deepEqual(await p.saved('edited-disabled-fixture'), { version: 1, revision: 1, servers: [edited] });
    assert.equal(toast(await p.submit({ 'data.form.name': 'Rejected stale edit' }, {})), '配置已更新，请重新打开后重试');
    assert.deepEqual(await p.saved('rejected-stale-global-editor'), { version: 1, revision: 1, servers: [edited] });

    await p.action('editPolicy');
    assert.equal(toast(await p.submit({ 'data.form.timeoutMs': 999 })), '数字须在 1000 到 180000 之间');
    assert.deepEqual(await p.saved('rejected-invalid-policy'), { version: 1, revision: 1, servers: [edited] });
    assert.equal(toast(await p.submit({ 'data.form.timeoutMs': 9000, 'data.form.requireApproval': false })), '已保存基础设置');
    const configured = { ...edited, timeoutMs: 9000, requireApproval: false };
    assert.deepEqual(await p.saved('saved-policy'), { version: 1, revision: 2, servers: [configured] });
    await p.unchanged();
    await p.restart();
    for (const scope of [{}, session]) {
      const panel = await p.view(scope);
      assert.ok(nodes(panel.data.content).some(node => node.title === configured.name && node.trailing === '已停用'));
    }
    assert.deepEqual(await p.saved('restored-after-restart'), { version: 1, revision: 2, servers: [configured] });
    await p.settings();
    await p.action('editPolicy');
    assert.equal((await p.view()).data.form.timeoutMs, 9000);
    assert.equal((await p.view()).data.form.requireApproval, false);
    await p.action('viewSettings');
    await p.action('requestDelete');
    await p.action('deleteServer', {}, session, node => node.action.args.confirmed === false);
    assert.deepEqual(await p.saved('cancelled-delete'), { version: 1, revision: 2, servers: [configured] });
    await p.action('requestDelete');
    assert.equal(toast(await p.action('deleteServer', {}, session, node => node.action.args.confirmed === true)), '服务器已移除');
    assert.deepEqual(await p.saved('confirmed-delete'), { version: 1, revision: 3, servers: [] });
    await p.restart();
    for (const scope of [{}, session]) {
      const panel = await p.view(scope);
      assert.ok(nodes(panel.data.content).some(node => node.type === 'emptyState' && node.title === '连接你的第一个 MCP 服务'));
      assert.ok(nodes(panel.data.content).some(node => node.text === '0 个服务 · 0 个已连接 · 0 个工具'));
    }
    assert.deepEqual(await p.saved('empty-after-second-restart'), { version: 1, revision: 3, servers: [] });
    await p.close();
    await p.unchanged();
    p.report.sandboxCloseChecksPassed = true;
    p.report.passed = true;
  });
