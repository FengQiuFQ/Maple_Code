import assert from 'node:assert/strict';
import { mkdir, readFile, rmdir, writeFile } from 'node:fs/promises';
import { isAbsolute, join, relative } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const boardSpec = ['dsh-go-presetboard-1.0.1.tgz', 'sha512-/92MgIjVkBVsYtu8K8oEN2N2M82njSIAkfOXvSofMRQe/chMJhwA35s2tPreqjutsNeRNO/s2+IiV5rWEfmeDQ=='];
const fishSpec = ['local-fish-team-1.0.0.tgz', 'sha512-9XdeCFlrYt9E+VeEpWfsfD8PESv+1TE6NeM9v1DTcRgQMIo+HTtsWIss0vwoCACuO+LbXXEs7L7vw5jJwtYfCA=='];
const effortSpec = ['dsh-go-auto-effort-0.2.0.tgz', 'sha512-fPWQSWhNG+fxv4WnxvT+J6kkGwPstbhplLcPdp5uSqN0xpfsLVIiSY5spwoPW4BMDEpPgsguf/6+vYvEjQZ0lg=='];
const marchSpec = ['dsh-go-march7th-0.5.5.tgz', 'sha512-d/nMr430mDRh50AMQJyA4PgV3Ct7W7682JGasy57CO+jLdOlz7XTCnhpNPQkpuydAdZZyE9+CObnSQPGa5rZSQ=='];
const offline = { offlineImports: true };
const emptyPrompts = { sections: [], context: [] };
const pause = () => new Promise(resolve => setTimeout(resolve, 270));
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const boardFile = p => join(p.home, 'dsh-go/plugin-data/dsh-go-presetboard/data.json');
const boardRows = result => result.view.children.filter(node => node.type === 'list').flatMap(node => node.items);

async function unchanged(p, hashes) {
  for (const [file, hash] of Object.entries(hashes)) assert.equal(sha256(await readFile(join(p.pkg, file))), hash, file);
}

async function native(p, scope, id, action, value, extra = {}) {
  await pause();
  return p.request('invoke', { id, surface: 'panel', scope, action, value, userGesture: true, ...extra });
}

async function waitFeed(p, scope, id, expected, surface = 'panels') {
  const deadline = Date.now() + 2500;
  let data;
  do {
    data = (await p.request('feed', { id, surface, scope })).data;
    if (Object.entries(expected).every(([key, value]) => data?.[key] === value)) return data;
    await new Promise(resolve => setTimeout(resolve, 40));
  } while (Date.now() < deadline);
  assert.fail('Feed did not reach expected data: ' + JSON.stringify({ expected, data }));
}

async function uploadBoard(p, scope, bytes) {
  const picked = await native(p, scope, 'presets', 'board-import');
  const effect = picked.effects.find(effect => effect.type === 'pickFile');
  assert.ok(effect?.request);
  const begun = await p.request('picker.begin', { request: effect.request, name: 'fixture-board.json', mediaType: 'application/json', bytes: bytes.length });
  await p.request('picker.chunk', { upload: begun.upload, data: bytes.toString('base64') });
  await p.request('picker.end', { upload: begun.upload });
  return p.request('picker.complete', { request: effect.request, status: 'selected' });
}

test('presetboard original CRUD, sharing, native file transfer and cached editor data survive restart', { skip: !available(boardSpec) }, async t => {
  let originals;
  let p = await open(t, boardSpec, async pkg => { originals = await originalHashes(pkg); }, [], offline);
  const scope = { sessionId: 'preset-board-fixture', turnId: 'board-turn' };
  const invoke = (id, action, value, extra) => native(p, scope, id, action, value, extra);
  const view = id => p.request('view', { id, scope });
  const state = async () => JSON.parse(await readFile(boardFile(p), 'utf8'));
  assert.equal(Object.keys(originals).length, 5);
  assert.equal(p.init.native.state, 'ok');
  assert.equal((await view('presets')).view.v, 2);
  assert.equal((await view('preset-edit')).data.form.name, '');
  await invoke('presets', 'group-new');
  assert.equal(toast(await invoke('group-edit', 'group-save', { values: { 'data.form.name': ' ' } })), '分组名称不能为空');
  await invoke('group-edit', 'group-save', { values: { 'data.form.name': ' Fixture Group ' } });
  const group = (await state()).groups[0];
  await invoke('presets', 'group-open', { id: group.id });
  assert.equal((await view('group-edit')).data.form.name, 'Fixture Group');
  assert.equal(toast(await invoke('group-edit', 'group-pin')), '已置顶');
  await invoke('presets', 'preset-new');
  assert.equal(toast(await invoke('preset-edit', 'preset-save', { values: {} })), '名称不能为空');
  const fields = { 'data.form.name': ' Fixture Leaf ', 'data.form.note': ' note ', 'data.form.tags': '#one #one #叶', 'data.form.group': group.id, 'data.form.text': ' line one 🍁\nline two ', 'data.form.pinned': true };
  assert.equal(toast(await invoke('preset-edit', 'preset-save', { values: fields })), '已保存');
  let preset = (await state()).presets.find(item => item.name === 'Fixture Leaf');
  assert.deepEqual(preset.tags, ['one', '叶']);
  assert.equal(preset.note, 'note');
  assert.equal(preset.groupId, group.id);
  await invoke('presets', 'preset-open', { id: preset.id });
  const editor = await view('preset-edit');
  assert.equal(editor.data.form.name, preset.name);
  assert.equal(editor.data.form.text, preset.text);
  fields['data.form.note'] = 'updated fixture note';
  fields['data.form.text'] = 'updated fixture text 🍁';
  await invoke('preset-edit', 'preset-save', { values: fields });
  const edited = (await state()).presets.filter(item => item.id === preset.id);
  assert.equal(edited.length, 1);
  preset = edited[0];
  assert.equal(preset.note, 'updated fixture note');
  await invoke('presets', 'preset-open', { id: preset.id });
  assert.equal((await view('preset-edit')).data.form.text, preset.text);
  const count = await invoke('preset-edit', 'content-changed', { value: 'a'.repeat(2000) });
  assert.equal(count.effects.find(effect => effect.type === 'patch').data.form.countText, '😫2000');
  const shared = await invoke('preset-edit', 'preset-share');
  const code = shared.effects.find(effect => effect.type === 'copy').text;
  assert.ok(code.startsWith('DSHGO-PRESET:1:'));
  const payload = JSON.parse(Buffer.from(code.slice('DSHGO-PRESET:1:'.length), 'base64url').toString('utf8'));
  assert.equal(payload.text, preset.text);
  assert.equal(payload.group, group.name);
  const addCode = code => invoke('preset-add', 'share-add', { values: { 'data.form.code': code } });
  assert.equal(toast(await addCode(code)), '这条已经在预设板里');
  const beforeInvalid = sha256(await readFile(boardFile(p)));
  assert.equal(toast(await addCode('fixture-invalid')), '分享码无效');
  assert.equal(sha256(await readFile(boardFile(p))), beforeInvalid);
  const incoming = { ...payload, name: 'Shared Fixture', text: 'shared fixture text' };
  assert.equal(toast(await addCode('DSHGO-PRESET:1:' + Buffer.from(JSON.stringify(incoming)).toString('base64url'))), '已添加');
  const imported = Buffer.from(JSON.stringify({ v: 2, groups: [{ name: 'Imported Group' }], presets: [{ name: 'Imported Fixture', text: 'imported fixture text', group: 'Imported Group', tags: ['offline'] }] }));
  assert.equal(toast(await uploadBoard(p, scope, imported)), '已导入 1 条');
  assert.equal(toast(await uploadBoard(p, scope, imported)), '已导入 0 条');
  assert.equal(toast(await uploadBoard(p, scope, Buffer.from('{broken'))), '文件不是有效的预设导出');
  const cancelled = await invoke('presets', 'board-import');
  assert.equal(toast(await p.request('picker.complete', { request: cancelled.effects[0].request, status: 'cancelled' })), '没有选择文件');
  const exported = await invoke('presets', 'board-export');
  const exportPath = exported.effects.find(effect => effect.type === 'copy').text;
  const exportRoot = join(p.home, 'dsh-go/exports');
  assert.equal(isAbsolute(relative(exportRoot, exportPath)), false);
  assert.ok(!relative(exportRoot, exportPath).startsWith('..'));
  const exportData = JSON.parse(await readFile(exportPath, 'utf8'));
  assert.equal(exportData.presets.filter(item => item.name === 'Imported Fixture').length, 1);
  assert.equal(exportData.presets.find(item => item.name === 'Fixture Leaf').group, 'Fixture Group');
  await invoke('open-presets', undefined, undefined, { surface: 'composer.actions', context: { draft: 'fixture draft' } });
  const inserted = await invoke('presets', 'preset-use', { id: preset.id });
  assert.equal(inserted.effects.find(effect => effect.type === 'insert').text, '\n' + preset.text);
  await invoke('presets', 'group-open', { id: group.id });
  await invoke('group-edit', 'group-ask-delete');
  await invoke('group-edit', 'group-remove', { confirmed: false });
  assert.ok((await state()).groups.some(item => item.id === group.id));
  await invoke('group-edit', 'group-ask-delete');
  assert.equal(toast(await invoke('group-edit', 'group-remove', { confirmed: true })), '已删除');
  assert.equal((await state()).presets.find(item => item.id === preset.id).groupId, null);
  const sharedPreset = (await state()).presets.find(item => item.name === 'Shared Fixture');
  await invoke('presets', 'preset-open', { id: sharedPreset.id });
  await invoke('preset-edit', 'preset-ask-delete');
  await invoke('preset-edit', 'preset-remove', { confirmed: false });
  assert.ok((await state()).presets.some(item => item.id === sharedPreset.id));
  await invoke('preset-edit', 'preset-ask-delete');
  assert.equal(toast(await invoke('preset-edit', 'preset-remove', { confirmed: true })), '已删除');
  const saved = await state();
  assert.deepEqual(await p.request('prompts', { scope, toolStep: 0 }), emptyPrompts);
  await p.close();
  p = await p.restart();
  assert.deepEqual(await state(), saved);
  assert.ok(boardRows(await view('presets')).some(item => item.title === 'Fixture Leaf'));
  await invoke('presets', 'preset-open', { id: preset.id });
  assert.equal((await view('preset-edit')).data.form.text, preset.text);
  await p.close();
  await unchanged(p, originals);
  t.diagnostic(JSON.stringify({ plugin: 'dsh-go-presetboard@1.0.1', case: 'crud-transfer', originals: 5, cachedEditorRefilled: true, shareRoundTrip: true, pickerImports: [1, 0, 'invalid', 'cancelled'], groupsAfterDelete: saved.groups.length, presetsAfterDelete: saved.presets.length, restarts: 1 }));
});

test('presetboard migrates legacy data, recovers malformed JSON and rolls back failed writes', { skip: !available(boardSpec) }, async t => {
  let originals, oldFile;
  const legacy = { presets: [{ id: 'legacy-fixture', name: 'Legacy Fixture', text: 'private legacy text', groupId: 'missing-group' }] };
  let p = await open(t, boardSpec, async pkg => {
    originals = await originalHashes(pkg);
    oldFile = join(pkg, '.maple-data/.dsh/dsh-go/plugin-data/preset-board/data.json');
    await mkdir(join(oldFile, '..'), { recursive: true });
    await writeFile(oldFile, JSON.stringify(legacy));
  }, [], offline);
  const scope = { sessionId: 'preset-recovery-fixture' };
  const view = () => p.request('view', { id: 'presets', scope });
  const file = boardFile(p);
  assert.equal(JSON.parse(await readFile(file, 'utf8')).presets[0].groupId, null);
  assert.equal(boardRows(await view())[0].title, 'Legacy Fixture');
  const oldHash = sha256(await readFile(oldFile));
  await p.close();
  await writeFile(file, '{broken');
  p = await p.restart();
  assert.deepEqual(boardRows(await view()), []);
  assert.equal(await readFile(file, 'utf8'), '{broken');
  const fixtureCode = JSON.stringify({ name: 'Recovered Fixture', text: 'private recovered text' });
  const recovered = await native(p, scope, 'preset-add', 'share-add', { values: { 'data.form.code': fixtureCode } });
  assert.equal(toast(recovered), '已添加');
  const saved = await readFile(file);
  await mkdir(file + '.tmp');
  const transient = { values: { 'data.form.code': JSON.stringify({ name: 'Transient Fixture', text: 'not persisted' }) } };
  try {
    await assert.rejects(native(p, scope, 'preset-add', 'share-add', transient), /EISDIR|EPERM|EACCES/);
    assert.equal(sha256(await readFile(file)), sha256(saved));
    assert.deepEqual(boardRows(await view()).map(item => item.title), ['Recovered Fixture']);
    await p.close();
  } finally { await rmdir(file + '.tmp'); }
  p = await p.restart();
  assert.equal(boardRows(await view()).some(item => item.title === 'Transient Fixture'), false);
  assert.equal(sha256(await readFile(file)), sha256(saved));
  assert.equal(sha256(await readFile(oldFile)), oldHash);
  await p.close();
  await unchanged(p, originals);
  t.diagnostic(JSON.stringify({ plugin: 'dsh-go-presetboard@1.0.1', case: 'recovery', originals: 5, legacyMigrated: true, invalidGroupDetached: true, malformedJsonEmpty: true, nativeWriteRecoveredJson: true, writeFailureRolledBack: true, restarts: 2 }));
});

test('fish team original tool drives roles, rework, session isolation and native feeds without agents', { skip: !available(fishSpec) }, async t => {
  let originals, calls = 0;
  let p = await open(t, fishSpec, async pkg => { originals = await originalHashes(pkg); }, [], offline);
  const scope = { sessionId: 'fish-a' };
  const other = { sessionId: 'fish-b' };
  const requestTool = (args, sessionId = scope.sessionId) => { calls++; return p.request('tool', { name: 'fish_team', arguments: args, sessionId }); };
  const call = async (args, sessionId) => JSON.parse((await requestTool(args, sessionId)).text);
  const panel = current => p.request('view', { id: 'fish-team', scope: current });
  assert.equal(Object.keys(originals).length, 9);
  assert.equal(p.init.tools[0].function.name, 'fish_team');
  assert.equal((await panel(scope)).data.status, '尚未启动');
  assert.equal((await panel(other)).data.status, '尚未启动');
  for (const role of ['architect', 'builder', 'ui_reviewer', 'qa_verifier']) {
    const result = await native(p, scope, 'fish-team', role);
    assert.ok(result.effects.find(effect => effect.type === 'patch').data.guide.length > 30);
  }
  await assert.rejects(requestTool({ action: 'start', task: ' ' }), /非空文字/);
  const started = await call({ action: 'start', task: 'Private fixture task' });
  const run = started.run;
  assert.equal(started.next.id, 'architect');
  assert.equal((await call({ action: 'start', task: 'Private fixture task' })).run, run);
  await assert.rejects(requestTool({ action: 'start', task: 'Different fixture' }), /已有任务/);
  await assert.rejects(requestTool({ action: 'status', run }, other.sessionId), /本会话未找到/);
  await assert.rejects(requestTool({ action: 'submit', run, role: 'builder', evidence: 'fixture' }), /角色不匹配/);
  await assert.rejects(requestTool({ action: 'skip_ui', run, role: 'architect', evidence: 'fixture' }), /只能跳过/);
  await call({ action: 'submit', run, role: 'architect', evidence: 'fixture acceptance list' });
  await call({ action: 'submit', run, role: 'builder', evidence: 'fixture implementation record' });
  const rework = await call({ action: 'rework', run, role: 'ui_reviewer', evidence: 'fixture needs correction' });
  assert.equal(rework.next.id, 'builder');
  assert.equal((await call({ action: 'status', run })).records.length, 1);
  await call({ action: 'submit', run, role: 'builder', evidence: 'fixture corrected record' });
  await call({ action: 'skip_ui', run, role: 'ui_reviewer', evidence: 'fixture has no UI' });
  const done = await call({ action: 'submit', run, role: 'qa_verifier', evidence: 'fixture verification record' });
  assert.equal(done.next, null);
  assert.deepEqual(done.records.map(item => item.role), ['architect', 'builder', 'ui_reviewer', 'qa_verifier']);
  assert.equal(done.records[2].skipped, true);
  await waitFeed(p, scope, 'fish-team', { progress: '4 / 4', status: '已提交全部记录' });
  await waitFeed(p, scope, 'fish-team-status', { text: '四角色 · 已提交全部记录' }, 'composer.strip');
  assert.equal((await panel(other)).data.status, '尚未启动');
  const otherRun = await call({ action: 'start', task: 'Second session fixture' }, other.sessionId);
  assert.notEqual(otherRun.run, run);
  const cancelled = await call({ action: 'cancel', run: otherRun.run }, other.sessionId);
  assert.equal(cancelled.status, '已取消');
  await assert.rejects(requestTool({ action: 'submit', run: otherRun.run, role: 'architect', evidence: 'fixture' }, other.sessionId), /任务已结束/);
  assert.deepEqual(await p.request('prompts', { scope: { ...scope, turnId: 'fish-turn' }, toolStep: 0 }), emptyPrompts);
  await p.close();
  p = await p.restart();
  await assert.rejects(requestTool({ action: 'status', run }), /本会话未找到/);
  assert.equal((await panel(scope)).data.status, '尚未启动');
  await p.close();
  await unchanged(p, originals);
  t.diagnostic(JSON.stringify({ plugin: 'local-fish-team@1.0.0', originals: 9, toolAttempts: calls, nativeRoleGuides: 4, finishedRoles: done.records.map(item => item.role), skippedUiRecorded: done.records[2].skipped, reworkRetainedRecords: 1, sessionIsolation: true, cancellation: cancelled.status, restartReturnsIdle: true, restarts: 1 }));
});

test('auto effort restores private configuration but missing engine actions keep it unchanged', { skip: !available(effortSpec) }, async t => {
  let originals, file;
  const stored = { v: 1, auto: true, paused: ['effort-a'], fixture: 'preserve' };
  const issues = ['Unsupported injected services: agents, llm'];
  let p = await open(t, effortSpec, async pkg => {
    originals = await originalHashes(pkg);
    file = join(pkg, '.maple-data/.dsh/dsh-go/dsh-go-auto-effort/state.json');
    await mkdir(join(file, '..'), { recursive: true });
    await writeFile(file, JSON.stringify(stored));
  }, issues, offline);
  const scope = { sessionId: 'effort-a', turnId: 'effort-turn' };
  const view = locale => p.request('view', { id: 'auto-effort', scope, locale });
  const before = sha256(await readFile(file));
  assert.equal(Object.keys(originals).length, 15);
  assert.equal((await view('zh-Hans')).data.modeLine, '自动思考：已开启');
  assert.equal((await view('zh-Hans')).data.compatLine, '接口自检：引擎尚未就绪');
  assert.equal((await view('en-US')).data.modeLine, 'Auto effort: on');
  await waitFeed(p, scope, 'auto-effort-strip', { text: '思考：自动' }, 'composer.strip');
  for (const action of ['toggle', 'resume']) assert.equal(toast(await native(p, scope, 'auto-effort', action)), '引擎尚未就绪');
  assert.equal(sha256(await readFile(file)), before);
  assert.deepEqual(await p.request('prompts', { scope, toolStep: 0 }), emptyPrompts);
  assert.equal(p.init.registeredPreStep, false);
  await p.close();
  p = await p.restart();
  assert.equal((await view('zh-Hans')).data.modeLine, '自动思考：已开启');
  assert.equal(sha256(await readFile(file)), before);
  await p.close();
  await writeFile(file, '{broken');
  p = await p.restart();
  assert.equal((await view('zh-Hans')).data.modeLine, '自动思考：已关闭');
  assert.equal(toast(await native(p, scope, 'auto-effort', 'toggle', undefined, { locale: 'en-US' })), 'The engine is not ready');
  assert.equal(await readFile(file, 'utf8'), '{broken');
  await p.close();
  await unchanged(p, originals);
  t.diagnostic(JSON.stringify({ plugin: 'dsh-go-auto-effort@0.2.0', originals: 15, issues, restoredAuto: true, missingEnginePreservesFile: true, malformedStateDefaultsOff: true, actualModelSwitches: 0, restarts: 2 }));
});

test('march7th original panels expose missing repository and services before any process action', { skip: !available(marchSpec) }, async t => {
  let originals;
  const issues = ['Unsupported injected services: sessionController, workspaceRegistry'];
  let p = await open(t, marchSpec, async pkg => { originals = await originalHashes(pkg); }, issues, offline);
  const scope = { sessionId: 'march-fixture' };
  const view = id => p.request('view', { id, scope });
  assert.equal(Object.keys(originals).length, 9);
  for (const id of ['console', 'logs', 'maint', 'records']) assert.deepEqual((await view(id)).issues, []);
  const consoleData = (await view('console')).data;
  assert.match(consoleData.statusText, /没找到 dsh-go-march7th 仓库/);
  assert.equal((await view('logs')).data.empty, '还没有日志。');
  await waitFeed(p, scope, 'status', { text: '三月七 · 未配置' }, 'composer.strip');
  const opened = await native(p, scope, 'open', undefined, undefined, { surface: 'composer.actions' });
  assert.deepEqual(opened.effects, [{ type: 'open', page: 'panel:console' }]);
  const noRepo = await native(p, scope, 'maint', 'set:power', { value: 'low' });
  assert.equal(toast(noRepo), '没找到 dsh-go-march7th 仓库');
  assert.equal(toast(await native(p, scope, 'logs', 'log:copy')), '还没有日志。');
  assert.equal(toast(await native(p, scope, 'console', 'pick', { no: 'fixture-missing' })), '没有这个任务');
  await native(p, scope, 'maint', 'ask:restore');
  const cancelled = await native(p, scope, 'maint', 'do:restore', { confirmed: false });
  assert.equal(toast(cancelled), '已取消');
  assert.deepEqual(await p.request('prompts', { scope: { ...scope, turnId: 'march-turn' }, toolStep: 0 }), emptyPrompts);
  assert.deepEqual((await p.request('status')).issues, issues);
  await p.close();
  p = await p.restart();
  assert.equal((await view('console')).data.statusText, consoleData.statusText);
  assert.deepEqual((await p.request('status')).issues, issues);
  await p.close();
  await unchanged(p, originals);
  t.diagnostic(JSON.stringify({ plugin: 'dsh-go-march7th@0.5.5', originals: 9, panels: ['console', 'logs', 'maint', 'records'], issues, missingRepository: consoleData.statusText, powerChangeRejected: toast(noRepo), restoreCancelled: toast(cancelled), processActionsExecuted: 0, restarts: 1 }));
});
