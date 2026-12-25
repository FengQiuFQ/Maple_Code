import assert from 'node:assert/strict';
import { mkdir, readFile, rm, utimes, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { zstdCompressSync } from 'node:zlib';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const recall = ['local-recall-0.1.1.tgz', 'sha512-VbLgi/GtSsAsY5xAElewML2UA3VBn3GRaSlJcqYuAyI0zvv9StJrG+UXfbXoh9bACt2QUVjNEEht4v4phDs4Ug=='];
const dream = ['local-dream-1.1.4.tgz', 'sha512-w317A5kzfvH24038oEQDtWklAUFENY+jbqcK6K39IYeTBnoVIl+CXhlfZYXubNfpEaShp8sdmb9h4kyidUbsNQ=='];
const selfnote = ['dsh-selfnote-0.16.27.tgz', 'sha512-Ke4yJoRWBnHJDo+ubxdggRKGZxbmddzLHJkCmbSoC84vZ0wZlBdiCyL1KrwW28aTdExzviIetk0qYAj7b0migw=='];
const selfnoteIssues = ['Unsupported injected services: webServer', 'Web client contributions require the original web host'];
const a = { sessionId: 'synthetic-recall-a' };
const b = { sessionId: 'synthetic-recall-b' };
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const inserted = result => result.effects.find(effect => effect.type === 'insert')?.text;
const viewText = result => JSON.stringify(result.view);
const readJson = async file => JSON.parse(await readFile(file, 'utf8'));
const readLines = async file => (await readFile(file, 'utf8')).trim().split('\n').filter(Boolean).map(line => JSON.parse(line));
const opens = (result, id) => result.effects.some(effect => effect.type === 'open' && effect.page === 'panel:' + id);

async function fixture(t, spec, prepare, expectedIssues = []) {
  const state = { p: undefined, transcript: [], startups: [], verified: false };
  let directory, original;
  t.after(async () => {
    await state.p?.close();
    const changed = [];
    for (const [file, hash] of Object.entries(original ?? {})) {
      if (sha256(await readFile(join(directory, file))) !== hash) changed.push(file);
    }
    if (process.env.MAPLE_RECALL43_EVIDENCE_DIR) {
      await mkdir(process.env.MAPLE_RECALL43_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_RECALL43_EVIDENCE_DIR, spec[0].replace('.tgz', '.json')), JSON.stringify({
        archive: spec[0], sri: spec[1], verified: state.verified, originalPackageFilesUnchanged: changed.length === 0,
        originalFiles: original, changed, startups: state.startups, transcript: state.transcript,
      }, null, 2) + '\n');
    }
    assert.deepEqual(changed, []);
  });
  state.p = await open(t, spec, async pkg => {
    directory = pkg;
    original = await originalHashes(pkg);
    await prepare?.(pkg);
  }, expectedIssues, { offlineImports: true });
  state.startups.push({ operation: 0, init: state.p.init });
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
const view = (state, id, scope = a) => request(state, 'view', { id, scope, hostContext: { sessionId: scope.sessionId } });
const invoke = (state, id, surface, context = {}, scope = a) => request(state, 'invoke', { id, surface, context, scope, userGesture: true });
const action = (state, id, action, value, scope = a) => request(state, 'invoke', {
  id, surface: 'panel', action, ...(value === undefined ? {} : { value }), scope, userGesture: true,
});
const tool = (state, name, args, scope = a) => request(state, 'tool', { name, arguments: args, sessionId: scope.sessionId });
const jsonTool = async (...args) => JSON.parse((await tool(...args)).text);
async function restart(state) {
  await state.p.close();
  state.p = await state.p.restart();
  state.startups.push({ operation: state.transcript.length, init: state.p.init });
}
const cacheRecord = (title, prompt, response, updatedAt) => JSON.stringify({ record: { rows: {
  title: { val: title }, turnOutline: { val: { turns: [{ prompt, response }] } },
  sessionListMetadata: { val: { lastPromptAt: updatedAt } },
} } });

test('market local recall searches private synthetic caches, handles one-chat empty drafts and reloads changed inputs after restart',
  { skip: !available(recall), timeout: 15000 }, async t => {
    const state = await fixture(t, recall, async pkg => {
      const dir = join(pkg, '.maple-data', '.dsh', 'storages', 'session_projcache', 'sessions');
      await mkdir(dir, { recursive: true });
      await writeFile(join(dir, 'session-' + a.sessionId + '.json'), cacheRecord('本会话占位', '本会话问题', '本会话独有内容。', 3000));
      await writeFile(join(dir, 'session-synthetic-other.json'), cacheRecord('青杉发布计划', '青杉何时发布？', '[笔记] 青杉项目在周五发布。保留发布记录。```example```', 1000));
      await writeFile(join(dir, 'session-empty.json'), cacheRecord('空会话', '', '', 4000));
      await writeFile(join(dir, 'session-broken.json'), '{not-json');
    });
    const dir = join(state.p.home, 'storages', 'session_projcache', 'sessions');
    const otherFile = join(dir, 'session-synthetic-other.json');
    const otherBytes = await readFile(otherFile, 'utf8');
    assert.ok(state.p.init.tools.some(tool => tool.function.name === 'recall_past'));
    const initial = await view(state, 'recall');
    assert.match(initial.data.hint, /共 1 个其他对话/);
    assert.deepEqual(initial.data.items.map(item => item.title), ['青杉发布计划']);
    const single = await invoke(state, 'recall-search', 'composer.actions', { draft: '' });
    assert.match(inserted(single), /青杉项目在周五发布/);
    assert.doesNotMatch(inserted(single), /本会话独有内容|```/);
    assert.equal(toast(single), '已找到 1 个对话');
    const searched = await invoke(state, 'recall-search', 'composer.actions', { draft: '青杉' });
    assert.match(inserted(searched), /青杉发布计划/);
    assert.equal(toast(await invoke(state, 'recall-search', 'composer.actions', { draft: '未出现的银杏关键字' })), '其他对话里没找到相关内容');
    assert.equal(toast(await action(state, 'recall', 'pick', { s: 'session-' + a.sessionId })), '这个对话不在了');
    assert.match(inserted(await action(state, 'recall', 'pick', { s: 'session-synthetic-other' })), /青杉项目在周五发布/);
    assert.ok((await action(state, 'recall', 'refresh')).effects.some(effect => effect.type === 'refresh' && effect.id === 'recall'));
    assert.match((await tool(state, 'recall_past', { query: '' })).text, /query 不能为空/);
    const found = (await tool(state, 'recall_past', { query: '青杉', limit: 1 })).text;
    assert.match(found, /找到 1 条相关记录/);
    assert.match(found, /青杉项目在周五发布/);
    assert.match((await tool(state, 'recall_past', { query: '未出现的银杏关键字' })).text, /没有在本机其他对话中找到/);
    assert.equal(await readFile(otherFile, 'utf8'), otherBytes);
    await writeFile(join(dir, 'session-' + b.sessionId + '.json'), cacheRecord('白桦周报', '白桦何时归档？', '白桦周报在周一归档。', 2000));
    await restart(state);
    assert.deepEqual((await view(state, 'recall')).data.items.map(item => item.title), ['白桦周报', '青杉发布计划']);
    const two = inserted(await invoke(state, 'recall-search', 'composer.actions', { draft: '' }));
    assert.match(two, /白桦周报/);
    assert.match(two, /青杉发布计划/);
    assert.ok(two.length <= 2000);
    assert.ok((await view(state, 'recall', b)).data.items.every(item => item.action.args.s !== 'session-' + b.sessionId));
    await rm(otherFile);
    await restart(state);
    assert.deepEqual((await view(state, 'recall')).data.items.map(item => item.title), ['白桦周报']);
    assert.equal(toast(await action(state, 'recall', 'pick', { s: 'session-synthetic-other' })), '这个对话不在了');
    state.verified = true;
  });

test('market local dream shares versioned memory tools and edit panels, rejects stale saves and persists confirmed deletion',
  { skip: !available(dream), timeout: 15000 }, async t => {
    const state = await fixture(t, dream);
    const root = join(state.p.pkg, '.home', 'workspace');
    const block = join(root, 'memory', 'blocks', 'topics', 'qingshan.md');
    assert.match(viewText(await view(state, 'memory')), /暂无记忆/);
    assert.match(viewText(await view(state, 'memory-edit')), /先从记忆列表点一条再进来/);
    assert.equal(toast(await invoke(state, 'dream-now', 'composer.actions')), '还没有可用的 API key');
    assert.equal((await jsonTool(state, 'memory_read', { path: [] })).error, 'path is required');
    assert.match((await jsonTool(state, 'memory_write', { path: '../invalid.md', content: '合成占位', if_version: 'new' })).error, /Invalid path/);
    const content = '---\ntitle: 青杉发布计划\ndescription: 合成发布记录\naliases: [青杉, 发布]\n---\n\n- [stated] 青杉项目每周五发布。\n- 保留历史记录。\n';
    const created = await jsonTool(state, 'memory_write', { path: '/topics/qingshan.md', content, if_version: 'new' });
    assert.match(created.version, /^[a-f0-9]{12}$/);
    assert.equal(await readFile(block, 'utf8'), content);
    assert.deepEqual((await jsonTool(state, 'memory_list', { path_prefix: '/topics/' })).files.map(file => file.path), ['/topics/qingshan.md']);
    const conflict = await jsonTool(state, 'memory_write', { path: created.path, content: '过时覆盖', if_version: 'new' });
    assert.match(conflict.error, /Version conflict/);
    assert.equal(conflict.current_version, created.version);
    assert.equal(conflict.current_content, content);
    const appended = await jsonTool(state, 'memory_append', { path: created.path, content: '下一步整理发布清单。', if_version: created.version });
    assert.notEqual(appended.version, created.version);
    assert.match((await jsonTool(state, 'memory_append', { path: created.path, content: '过时追加', if_version: created.version })).error, /Version conflict/);
    assert.match((await jsonTool(state, 'memory_str_replace', { path: created.path, old_str: '记录', new_str: '历史', if_version: appended.version })).error, /matches more than one place/);
    const replaced = await jsonTool(state, 'memory_str_replace', { path: created.path, old_str: '每周五', new_str: '每周二', if_version: appended.version });
    assert.notEqual(replaced.version, appended.version);
    assert.ok(opens(await action(state, 'memory', 'open-block', { path: created.path }), 'memory-detail'));
    const detail = await view(state, 'memory-detail');
    assert.match(viewText(detail), /每周二发布/);
    assert.doesNotMatch(viewText(detail), /\[stated\]/);
    assert.ok(opens(await action(state, 'memory-detail', 'open-edit'), 'memory-edit'));
    const edit = await view(state, 'memory-edit');
    assert.equal(edit.data.title, '青杉发布计划');
    assert.match(edit.data.body, /每周二发布/);
    await jsonTool(state, 'memory_append', { path: created.path, content: '另一处追加的合成记录。', if_version: replaced.version });
    const currentBytes = await readFile(block, 'utf8');
    const stale = await action(state, 'memory-edit', 'save-edit', { values: { title: '过时标题', body: '过时正文' } });
    assert.match(toast(stale), /在你编辑时被改过/);
    assert.ok(opens(stale, 'memory-detail'));
    assert.equal(await readFile(block, 'utf8'), currentBytes);
    await action(state, 'memory-detail', 'open-edit');
    const latest = await view(state, 'memory-edit');
    const saved = await action(state, 'memory-edit', 'save-edit', { values: { data: {
      title: '青杉最新发布', description: '已核对的合成摘要', aliases: '青杉, 周二', body: latest.data.body + '\n面板编辑保留所有旧内容。',
    } } });
    assert.equal(toast(saved), '已保存「青杉最新发布」');
    const savedBytes = await readFile(block, 'utf8');
    assert.match(savedBytes, /另一处追加的合成记录/);
    assert.match(savedBytes, /面板编辑保留所有旧内容/);
    assert.equal((await readJson(join(root, 'memory', 'blocks-index.json')))[0].title, '青杉最新发布');
    assert.match(await readFile(join(root, 'MEMORY.md'), 'utf8'), /青杉最新发布/);
    await restart(state);
    assert.equal(await readFile(block, 'utf8'), savedBytes);
    assert.equal((await jsonTool(state, 'memory_read', { path: [created.path] }, b)).files[0].content, savedBytes);
    assert.match(viewText(await view(state, 'memory-detail')), /还没有选中内容/);
    await action(state, 'memory', 'open-new');
    assert.equal((await view(state, 'memory-edit')).data.path, '');
    assert.match(toast(await action(state, 'memory-edit', 'save-edit', { values: {} })), /没把表单内容传回来/);
    assert.match(toast(await action(state, 'memory-edit', 'save-edit', { values: { title: '白桦' } })), /先填路径/);
    const second = await action(state, 'memory-edit', 'save-edit', { values: {
      'data.path': '/people/baihua.md', 'data.title': '白桦周报', 'data.body': '合成白桦团队在周一归档周报。',
    } });
    assert.equal(toast(second), '已保存「白桦周报」');
    await restart(state);
    assert.equal((await jsonTool(state, 'memory_list', {})).files.length, 2);
    await action(state, 'memory', 'open-block', { path: '/people/baihua.md' });
    const secondFile = join(root, 'memory', 'blocks', 'people', 'baihua.md');
    const beforeDelete = await readFile(secondFile, 'utf8');
    assert.equal(toast(await action(state, 'memory-detail', 'delete-block', { confirmed: false })), '已取消');
    assert.equal(await readFile(secondFile, 'utf8'), beforeDelete);
    assert.equal(toast(await action(state, 'memory-detail', 'delete-block', { confirmed: true })), '已删除「白桦周报」');
    await assert.rejects(readFile(secondFile), { code: 'ENOENT' });
    await restart(state);
    assert.deepEqual((await jsonTool(state, 'memory_read', { path: ['/people/baihua.md'] })).not_found, ['/people/baihua.md']);
    assert.deepEqual((await jsonTool(state, 'memory_list', {})).files.map(file => file.path), [created.path]);
    assert.equal(await readFile(block, 'utf8'), savedBytes);
    state.verified = true;
  });

test('market selfnote persists notes, settings, citation-backed search and isolated session prompts across real restarts',
  { skip: !available(selfnote), timeout: 15000 }, async t => {
    const sourceText = '合成青杉项目采用每周五发布，完整保留历史发布记录。';
    const sourceSession = 'session-synthetic-source43';
    const state = await fixture(t, selfnote, async pkg => {
      const dir = join(pkg, '.maple-data', '.dsh', 'sessions', 'synthetic-project', sourceSession);
      await mkdir(dir, { recursive: true });
      const records = [
        { type: 'session/header', time: 1700000000000, data: { id: sourceSession } },
        { type: 'user/message', seq: 0, time: 1700000001000, data: { source: { kind: 'user' }, content: [{ type: 'text', text: sourceText }] } },
        { type: 'assistant/message', seq: 1, time: 1700000002000, data: { message: { content: [{ type: 'text', text: '合成确认：青杉发布记录已整理。' }] } } },
      ];
      const file = join(dir, 'session.v4.jsonl.zstd');
      await writeFile(file, zstdCompressSync(records.map(record => JSON.stringify(record)).join('\n') + '\n'));
      await utimes(file, 1700000000, 1700000000);
    }, selfnoteIssues);
    const notesFile = join(state.p.home, 'selfnote', 'notes.md');
    const configFile = join(state.p.home, 'selfnote', 'config.json');
    const warmFile = join(state.p.home, 'memory', 'warm.jsonl');
    const sourceFile = join(state.p.home, 'sessions', 'synthetic-project', sourceSession, 'session.v4.jsonl.zstd');
    const sourceHash = sha256(await readFile(sourceFile));
    const call = (name, args, scope = a) => request(state, 'tool', {
      name, arguments: args, sessionId: scope.sessionId, hostContext: { sessionId: scope.sessionId },
    });
    const prompt = async scope => {
      const result = await request(state, 'prompts', { scope, hostContext: { sessionId: scope.sessionId } });
      const context = result.context.find(item => item.name === 'selfnote:me');
      assert.ok(context, 'the original selfnote prompt provider must be registered');
      return context.text;
    };
    assert.ok(state.p.init.registeredPrompts > 0);
    assert.match(viewText(await view(state, 'overview')), /还没有记忆/);
    assert.match((await call('self_note', { action: 'write', text: '' })).text, /text 不能为空/);
    assert.equal(toast(await invoke(state, 'remember', 'message.actions', { message: ' \n ' })), '没取到正文，长按一条回复再试');
    const firstLine = '合成白桦团队在周一归档周报。';
    const remembered = await invoke(state, 'remember', 'message.actions', { message: ' \n ' + firstLine + '\n第二行合成文字不应写入。' });
    assert.equal(toast(remembered), '已记下，自述 1 条');
    assert.ok(remembered.effects.some(effect => effect.type === 'refresh' && effect.id === 'notes'));
    assert.match(await readFile(notesFile, 'utf8'), new RegExp(firstLine));
    assert.doesNotMatch(await readFile(notesFile, 'utf8'), /第二行合成文字/);
    const long = '长'.repeat(245);
    assert.match(toast(await invoke(state, 'remember', 'message.actions', { message: long })), /已截到一句/);
    assert.ok((await readFile(notesFile, 'utf8')).includes(long.slice(0, 240) + '…'));
    const written = '我在青杉项目中先核对发布清单再归档记录。';
    assert.match((await call('self_note', { action: 'write', text: written, tier: 'stable' })).text, /已写下/);
    assert.match((await call('self_note', { action: 'read' }, b)).text, new RegExp(written));
    assert.equal(toast(await action(state, 'notes', 'note:pin', { index: 0 })), '已钉住');
    assert.equal(toast(await action(state, 'notes', 'note:pin', { index: 999 })), '没有这一条');
    assert.equal(toast(await action(state, 'pending', 'pending:accept')), '先选几条');
    assert.equal(toast(await action(state, 'settings', 'settings:apply')), '先改一项再应用');
    assert.match((await call('memory_recall', { query: '', mode: 'raw' })).text, /query 不能为空/);
    const recalled = (await call('memory_recall', { query: '青杉', mode: 'raw', limit: 5 })).text;
    assert.match(recalled, new RegExp(sourceText));
    assert.match(recalled, new RegExp(sourceSession + ' 第 1 条'));
    assert.match((await call('memory_write', { text: sourceText, pointers: [] })).text, /摘要必须带指针/);
    assert.match((await call('memory_write', { text: sourceText, pointers: [{ sessionId: 'missing-synthetic-session', index: 1 }] })).text, /摘要必须带指针/);
    assert.match((await call('memory_write', { text: sourceText, pointers: [{ sessionId: sourceSession, index: 1, quote: sourceText }], tags: ['round43'] })).text, /已写进温层/);
    assert.deepEqual((await readLines(warmFile))[0].pointers, [{ sessionId: sourceSession, index: 1 }]);
    assert.match((await call('memory_search', { query: '青杉' })).text, new RegExp(sourceSession + '#1'));
    const sessionText = '我只在本次青杉会话核对特殊合成发布清单。';
    const scoped = await call('self_note', { action: 'write', text: sessionText, scope: 'session' });
    assert.match(scoped.text, /已写下/);
    assert.doesNotMatch(scoped.text, /降级|拿不到当前会话 id/);
    const sessionLine = (await readFile(notesFile, 'utf8')).split('\n').find(line => line.includes(sessionText));
    assert.match(sessionLine, /@session:[a-f0-9]{12} /);
    assert.match(await prompt(a), new RegExp(sessionText));
    const otherPrompt = await prompt(b);
    assert.match(otherPrompt, new RegExp(written));
    assert.doesNotMatch(otherPrompt, new RegExp(sessionText));
    const notesBytes = await readFile(notesFile, 'utf8');
    const warmBytes = await readFile(warmFile, 'utf8');
    await restart(state);
    assert.equal(await readFile(notesFile, 'utf8'), notesBytes);
    assert.equal(await readFile(warmFile, 'utf8'), warmBytes);
    assert.match(viewText(await view(state, 'notes')), /已钉/);
    assert.match((await call('memory_search', { query: '青杉' }, b)).text, new RegExp(sourceText));
    assert.match(await prompt(a), new RegExp(sessionText));
    assert.doesNotMatch(await prompt(b), new RegExp(sessionText));
    await action(state, 'settings', 'settings:toggles', { values: ['enabled', 'personaEnabled'] });
    await action(state, 'settings', 'settings:mode', { values: ['approve'] });
    await action(state, 'settings', 'settings:halfLife', { values: ['15'] });
    await action(state, 'settings', 'settings:tempTtl', { values: ['3'] });
    assert.equal(toast(await action(state, 'settings', 'settings:apply')), '已应用，下一步生效');
    const config = await readJson(configFile);
    assert.equal(config.enabled, true);
    assert.equal(config.personaEnabled, true);
    assert.equal(config.profileEnabled, false);
    assert.equal(config.memoryMode, 'approve');
    assert.equal(config.halfLifeDays, 15);
    assert.equal(config.tempTtlDays, 3);
    assert.equal(await readFile(notesFile, 'utf8'), notesBytes);
    await restart(state);
    assert.deepEqual(await readJson(configFile), config);
    const settings = await view(state, 'settings');
    const options = settings.view.children.filter(item => item.type === 'options');
    assert.deepEqual(options.find(item => item.id === 'settings:mode').selected, ['approve']);
    assert.deepEqual(options.find(item => item.id === 'settings:halfLife').selected, ['15']);
    assert.deepEqual(options.find(item => item.id === 'settings:tempTtl').selected, ['3']);
    assert.equal(await readFile(warmFile, 'utf8'), warmBytes);
    assert.match((await call('memory_search', { query: '青杉' })).text, new RegExp(sourceText));
    assert.match((await call('memory_search', { query: '未出现的银杏关键字' })).text, /没找到/);
    assert.match(await prompt(a), new RegExp(sessionText));
    assert.doesNotMatch(await prompt(b), new RegExp(sessionText));
    assert.equal(sha256(await readFile(sourceFile)), sourceHash);
    state.verified = true;
  });
