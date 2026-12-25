import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';
import { notesLoadHook } from '../../app/src/main/assets/plugin_host/compat-notes.mjs';
import { panelLoadHook } from '../../app/src/main/assets/plugin_host/compat-panels.mjs';
import { calendarLoadHook } from '../../app/src/main/assets/plugin_host/compat-calendar.mjs';
import { pathToFileURL } from 'node:url';

test('private note, message, panel and calendar adaptations reject other versions and unpinned source bytes', () => {
  for (const [hook, name, version, file, source] of [
    [panelLoadHook, 'dsh-go-exam-helper', '1.7.15', 'lib/index.js', 'const raw = event && event.value'],
    [panelLoadHook, 'dsh-model-dial', '0.2.0', 'lib/index.js', 'const window = (info &&'],
    [panelLoadHook, 'dsh-usage-dock', '1.0.0', 'index.js', 'markStripConfigDirty()'],
    [notesLoadHook, 'dsh-go-presetboard', '1.0.1', 'lib/index.js', 'let state = load()'],
    [notesLoadHook, 'local-recall', '0.1.1', 'lib/index.js', "await loadHostPackage('@deepseek-ai/dsh-tools')"],
    [notesLoadHook, 'dsh-go-memo', '0.11.0', 'lib/panel.js', "scope?.message?.text || scope?.text || ''"],
    [notesLoadHook, 'dsh-go-notes', '1.0.1', 'index.js', "join(dirname(fileURLToPath(import.meta.url)), '..', 'data', 'notes.json')"],
    [calendarLoadHook, 'dsh-gacha-calendar-go', '0.13.1', 'lib/runtime.mjs', 's.pageIndex = 0; await publish(); return {}'],
  ]) {
    const dir = import.meta.dirname;
    assert.equal(hook(dir, { name, version: '0.0.0' }), undefined);
    assert.equal(hook(dir, { name: 'other', version }), undefined);
    const module = { format: 'module', source: Buffer.from(source) };
    const load = hook(dir, { name, version });
    assert.equal(load(pathToFileURL(join(dir, file)).href, {}, () => module), module);
  }
});

const memo = ['dsh-go-memo-0.11.0.tgz', 'sha512-GVfNAv9h1W0pMuvaruvpUP5pOh10IvLxyxvf3MzCUSaEQyq+xHkFUDmiUk+1fFQcETdThvvUXjfaSAlVOvS12A=='];
const notes = ['dsh-go-notes-1.0.1.tgz', 'sha512-qjoYG+I/OqrxECxweX1M7G9V4Eg3ny3/9ikvW1fg8YSrm0mXztYDbmhgmRhm3N0GfQTmngGPIrjM2o14vFMQBA=='];
const a = { sessionId: 'synthetic-notes-a' };
const b = { sessionId: 'synthetic-notes-b' };
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const viewText = result => JSON.stringify(result.view);
const readJson = async file => JSON.parse(await readFile(file, 'utf8'));
const readLines = async file => (await readFile(file, 'utf8')).trim().split('\n').filter(Boolean).map(line => JSON.parse(line));

async function fixture(t, spec) {
  const state = { p: undefined, transcript: [], restarts: 0, verified: false };
  let original, directory;
  t.after(async () => {
    await state.p?.close();
    const changed = [];
    for (const [file, hash] of Object.entries(original ?? {})) {
      if (sha256(await readFile(join(directory, file))) !== hash) changed.push(file);
    }
    if (process.env.MAPLE_NOTES42_EVIDENCE_DIR) {
      await mkdir(process.env.MAPLE_NOTES42_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_NOTES42_EVIDENCE_DIR, spec[0].replace('.tgz', '.json')), JSON.stringify({
        archive: spec[0], sri: spec[1], verified: state.verified, originalPackageFilesUnchanged: changed.length === 0,
        originalFiles: original, changed, init: state.init, restarts: state.restarts, transcript: state.transcript,
      }, null, 2) + '\n');
    }
    assert.deepEqual(changed, []);
  });
  state.p = await open(t, spec, async pkg => { directory = pkg; original = await originalHashes(pkg); }, [], { offlineImports: true });
  state.init = state.p.init;
  return state;
}

async function request(state, op, params) {
  try {
    const result = await state.p.request(op, params);
    state.transcript.push({ op, params, result });
    return result;
  } catch (error) {
    state.transcript.push({ op, params, error: error.message });
    throw error;
  }
}
const view = (state, id, scope = a) => request(state, 'view', { id, scope,
  ...(scope.sessionId ? { hostContext: { sessionId: scope.sessionId } } : {}) });
const action = (state, id, action, value, scope = a) => request(state, 'invoke', {
  id, surface: 'panel', action, ...(value === undefined ? {} : { value }), scope, userGesture: true,
});
const tool = (state, name, args, scope = a) => request(state, 'tool', { name, arguments: args, sessionId: scope.sessionId });
async function restart(state) {
  await state.p.close();
  state.p = await state.p.restart();
  state.restarts += 1;
}

test('market notes saves actual drafts and clipboard groups, copies global notes, isolates clear confirmations and restores persisted data',
  { skip: !available(notes), timeout: 15_000 }, async t => {
    const state = await fixture(t, notes);
    const file = join(state.p.pkg, '.maple-data', 'notes', 'notes.json');
    assert.equal((await view(state, 'notes')).data.total, 0);
    const invoke = (id, surface, context, scope = a) => request(state, 'invoke', { id, surface, context, scope, userGesture: true });
    assert.equal(toast(await invoke('save-draft', 'composer.actions', { draft: ' \n ' })), '输入框里还没有字');
    assert.equal(toast(await invoke('import-notes', 'composer.tools', { clipboard: '' })), '剪贴板里没有文字');
    const firstText = '离线样例青杉团队每周五归档周报。\n保留这一行正文。';
    const saved = await invoke('save-draft', 'composer.actions', { draft: '  ' + firstText + '  ' });
    assert.equal(toast(saved), '已存进便签');
    assert.deepEqual(saved.issues, []);
    assert.equal((await view(state, 'notes')).data.total, 1);
    assert.equal((await readJson(file))[a.sessionId][0].text, firstText);
    const long = '离线白桦便签'.repeat(500);
    assert.equal(toast(await invoke('save-draft', 'composer.actions', { draft: long }, b)), '已存进便签');
    const imported = await invoke('import-notes', 'composer.tools', { clipboard: '导入样例甲\n保留段内换行\n---\n导入样例乙\n' });
    assert.equal(toast(imported), '导入了 2 条');
    assert.deepEqual(imported.issues, []);
    const db = await readJson(file);
    assert.deepEqual(Object.keys(db).sort(), [a.sessionId, b.sessionId]);
    assert.deepEqual(db[a.sessionId].map(note => note.text), [firstText, '导入样例甲\n保留段内换行', '导入样例乙']);
    assert.equal(db[b.sessionId][0].text, long.slice(0, 2000));
    const all = await view(state, 'notes', {});
    assert.equal(all.data.total, 4);
    assert.equal(all.data.items.length, 4);
    const copied = await action(state, 'notes', 'copy-one', { id: db[b.sessionId][0].id }, a);
    assert.equal(copied.effects.find(effect => effect.type === 'copy')?.text, long.slice(0, 2000));
    assert.equal(toast(copied), '已复制');
    for (const [id, surface] of [['open-notes', 'composer.actions'], ['info-notes', 'session.actions']]) {
      assert.ok((await invoke(id, surface, {})).effects.some(effect => effect.type === 'open' && effect.page === 'panel:notes'));
    }
    assert.equal(toast(await action(state, 'notes', 'copy-one', { id: 'missing-synthetic-note' })), '这条便签已经不在了');
    assert.equal(toast(await action(state, 'notes', 'clear-all')), '再点一次就清空');
    assert.deepEqual(await readJson(file), db);
    await restart(state);
    assert.equal((await view(state, 'notes')).data.total, 4);
    assert.deepEqual(await readJson(file), db);
    assert.equal(toast(await action(state, 'notes', 'clear-all', undefined, a)), '再点一次就清空');
    assert.equal(toast(await action(state, 'notes', 'clear-all', undefined, b)), '再点一次就清空');
    assert.deepEqual(await readJson(file), db, 'a different session must not confirm the first session clear');
    const cleared = await action(state, 'notes', 'clear-all', undefined, a);
    assert.equal(toast(cleared), '已清空');
    assert.ok(cleared.effects.some(effect => effect.type === 'patch' && effect.data.total === 0));
    assert.deepEqual(await readJson(file), {});
    assert.equal(toast(await action(state, 'notes', 'clear-all', undefined, b)), '还没有便签');
    await restart(state);
    assert.equal((await view(state, 'notes')).data.total, 0);
    assert.deepEqual(await readJson(file), {});
    assert.equal(toast(await action(state, 'notes', 'copy-one', { id: db[a.sessionId][0].id })), '这条便签已经不在了');
    state.verified = true;
  });

test('market memo message action, panel forms and real tools share versioned storage and survive delete, restore, purge and restarts',
  { skip: !available(memo), timeout: 15_000 }, async t => {
    const state = await fixture(t, memo);
    const file = join(state.p.home, 'memo', 'notes.jsonl');
    assert.match(viewText(await view(state, 'memo')), /0 条 · 0 类/);
    const text = '离线样例蓝杉项目固定使用每周五发布，并保留发布记录。';
    const message = context => request(state, 'invoke', { id: 'save-message', surface: 'message.actions',
      scope: { ...a, messageId: 'synthetic-memo-message' }, context, userGesture: true });
    assert.equal(toast(await message({ message: '短' })), '这条太短了，没记');
    const saved = await message({ message: text });
    assert.equal(toast(saved), '已记到记忆本');
    assert.deepEqual(saved.issues, []);
    let records = await readLines(file);
    assert.equal(records.length, 1);
    const original = records[0];
    assert.equal(original.text, text);
    assert.equal(toast(await message({ message: text })), '这条已经在记忆本里了');
    assert.equal((await readLines(file)).length, 1);
    assert.match((await tool(state, 'memo_remember', { text: '' })).text, /内容是空的，没有写入/);
    const independent = '离线样例白桦团队统一使用中文周报，周一整理历史文件。';
    const remembered = await tool(state, 'memo_remember', { text: independent, tags: ['round42'], aliases: ['白桦周报'] });
    assert.match(remembered.text, /已记住/);
    records = await readLines(file);
    const other = records.find(note => note.text === independent);
    assert.ok(other);
    assert.match((await tool(state, 'memo_search', { query: '白桦周报' }, b)).text, /命中 1 条/);
    assert.match((await tool(state, 'memo_get', { id: original.id }, b)).text, new RegExp(text));
    const savedBeforeRestart = await readFile(file, 'utf8');
    await restart(state);
    assert.equal(await readFile(file, 'utf8'), savedBeforeRestart);
    await action(state, 'memo', 'open-note', { id: original.id });
    assert.match(viewText(await view(state, 'memo')), new RegExp(text));
    const edit = await action(state, 'memo', 'open-edit');
    assert.ok(edit.effects.some(effect => effect.type === 'patch' && effect.data.editText === text));
    assert.equal(toast(await action(state, 'memo', 'save-edit', { editText: '少' })), '写长一点，至少 4 个字');
    assert.equal(toast(await action(state, 'memo', 'save-edit', { editText: text + ' ' })), '内容没变，不用改');
    const changed = '离线样例蓝杉项目固定使用每周二发布，并保留发布记录。';
    assert.equal(toast(await action(state, 'memo', 'save-edit', { editText: changed })), '已改好，旧版留档');
    records = await readLines(file);
    const current = records.find(note => note.text === changed);
    assert.ok(current);
    assert.equal(records.find(note => note.id === original.id).supersededBy, current.id);
    assert.match((await tool(state, 'memo_get', { id: current.id })).text, new RegExp(changed));
    assert.match(viewText(await view(state, 'memo')), /旧版本已留档/);
    const beforeDelete = await readFile(file, 'utf8');
    await action(state, 'memo', 'forget');
    assert.equal(await readFile(file, 'utf8'), beforeDelete);
    await action(state, 'memo', 'forget');
    assert.equal((await readLines(file)).find(note => note.id === current.id).deleted, true);
    assert.match((await tool(state, 'memo_search', { query: '蓝杉项目' })).text, /没有和/);
    await restart(state);
    assert.equal((await readLines(file)).find(note => note.id === current.id).deleted, true);
    assert.match((await tool(state, 'memo_get', { id: current.id })).text, /状态：已作废/);
    await action(state, 'memo', 'open-note', { id: current.id });
    await action(state, 'memo', 'restore');
    assert.equal((await readLines(file)).find(note => note.id === current.id).deleted, true);
    assert.equal(toast(await action(state, 'memo', 'restore')), '已恢复这一条');
    assert.equal((await readLines(file)).find(note => note.id === current.id).deleted, false);
    await action(state, 'memo', 'open-note', { id: current.id });
    await action(state, 'memo', 'forget');
    await action(state, 'memo', 'forget');
    assert.equal((await readLines(file)).find(note => note.id === current.id).deleted, true);
    await restart(state);
    assert.equal((await readLines(file)).find(note => note.id === current.id).deleted, true);
    await action(state, 'memo', 'open-note', { id: current.id });
    await action(state, 'memo', 'purge');
    assert.ok((await readLines(file)).some(note => note.id === current.id));
    assert.equal(toast(await action(state, 'memo', 'purge')), '已永久删除');
    assert.ok((await readLines(file)).every(note => note.id !== current.id));
    await restart(state);
    assert.match((await tool(state, 'memo_get', { id: current.id })).text, /没有 id 为/);
    assert.match((await tool(state, 'memo_get', { id: other.id })).text, new RegExp(independent));
    assert.equal((await readLines(file)).find(note => note.id === original.id).text, text);
    assert.match(viewText(await view(state, 'memo')), /1 条/);
    state.verified = true;
  });
