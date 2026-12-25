import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { crc32 } from 'node:zlib';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const historySpec = ['dsh-local-history-0.1.5.tgz', 'sha512-NzK5wwQlMAGILKqbEmjRWajft8/7CD8irONKUJdWMW/nvCsIrd9JB3XKHq6KdB3AzBhcrPWF/S8kHLSfgLCcfw=='];
const migrationSpec = ['dsha-to-dshgo-0.2.0.tgz', 'sha512-EDJzoXs+cSjRz27gtXa5PyL3f0q0vX7yzYZpEVtcb+Z5GAwEWF6D3ye7ca95GpHsHuk/tknROJEdf5d8tWjU4Q=='];
const continueSpec = ['dshgo-continue-1.0.1.tgz', 'sha512-t2+EghlIA6n48Gg9mJHoa8IWF/hysLwJALEeChe/MVyu2mki05bB57vmSHZrR9KlVVCUeRVpEsPYbuQDYsuqwQ=='];
const deleteSpec = ['dshgo-delete-archived-1.0.5.tgz', 'sha512-0AdI5xZW4fLjqvHGw75NpynEybC3igsRtTgc2P00XKMbBsml54TSc5lVy/7pELeUgwHQGELEpT4cMhegw9vkmQ=='];
const persistenceIssue = ['Unsupported injected services: sessionPersistence, workspaceRegistry'];
const continueIssues = ['Unsupported injected services: sessionController', 'Unsupported injected services: workspaceRegistry'];
const historyUnavailable = 'maple:history_import';
const migrationUnavailable = 'maple:session_migrate';
const continueUnavailable = 'maple:session_continue';
const scope = { sessionId: 'synthetic-history-session', turnId: 'synthetic-history-turn' };
const pause = () => new Promise(resolve => setTimeout(resolve, 270));
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const actions = result => result.view.children.flatMap(node => node.type === 'actions' ? node.items : []);
const clean = result => { assert.deepEqual(result.issues, []); return result; };

async function fixture(t, spec, expectedIssues, initParams) {
  let p, pkg, originals;
  const data = { archive: spec[0], sri: spec[1], starts: [], transcript: [], fixtureHashes: {} };
  t.after(async () => {
    await p?.close();
    data.changedOriginals = [];
    data.changedFixtures = [];
    for (const [file, hash] of Object.entries(originals ?? {})) {
      if (sha256(await readFile(join(pkg, file))) !== hash) data.changedOriginals.push(file);
    }
    for (const [file, hash] of Object.entries(data.fixtureHashes)) {
      if (sha256(await readFile(join(pkg, file))) !== hash) data.changedFixtures.push(file);
    }
    data.originalFiles = originals;
    if (process.env.MAPLE_HISTORY_EVIDENCE_DIR) {
      const suffix = initParams?.historyImport ? '.import.business.json' : '.business.json';
      await writeFile(join(process.env.MAPLE_HISTORY_EVIDENCE_DIR, spec[0] + suffix), JSON.stringify(data, null, 2) + '\n');
    }
    assert.deepEqual(data.changedOriginals, []);
    assert.deepEqual(data.changedFixtures, []);
    t.diagnostic(JSON.stringify({ archive: spec[0], originalFiles: Object.keys(originals ?? {}).length,
      starts: data.starts.length, requests: data.transcript.length, unchangedFixtures: Object.keys(data.fixtureHashes).length }));
  });
  p = await open(t, spec, async directory => {
    pkg = directory;
    originals = await originalHashes(pkg);
    const files = {
      '.maple-data/.dsh/storages/workspace.json': {
        global: { archivedSessionIds: ['synthetic-archived-a', '', 'synthetic-archived-b'] }, tables: { workspaces: {} },
      },
      ...Object.fromEntries(['synthetic-archived-a', 'synthetic-archived-b', 'synthetic-active'].map(id => [
        '.maple-data/.dsh/sessions/' + id + '.json',
        { fixture: true, header: { id }, events: [{ type: 'synthetic-sentinel', text: 'private fixture ' + id }] },
      ])),
    };
    for (const [file, value] of Object.entries(files)) {
      const bytes = Buffer.from(JSON.stringify(value));
      await mkdir(dirname(join(pkg, file)), { recursive: true });
      await writeFile(join(pkg, file), bytes);
      data.fixtureHashes[file] = sha256(bytes);
    }
  }, expectedIssues, { offlineImports: true, initParams });
  const initialized = () => {
    data.starts.push(p.init);
    assert.deepEqual(p.init.schema, { type: 'object', properties: {}, required: [] });
    assert.deepEqual(p.init.config, {});
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands, []);
  };
  initialized();
  const request = async (op, params = {}) => {
    const started = Date.now();
    try {
      const result = await p.request(op, { ...params, hostContext: { sessionId: scope.sessionId } });
      data.transcript.push({ op, params, result, ms: Date.now() - started });
      return result;
    } catch (error) {
      data.transcript.push({ op, params, error: error.message, ms: Date.now() - started });
      throw error;
    }
  };
  return {
    request, data,
    view: id => request('view', { id, scope, locale: 'zh-CN' }),
    invoke: async (id, action, value, surface = 'panel') => {
      await pause();
      return clean(await request('invoke', { id, action, value, surface, scope, locale: 'zh-CN', userGesture: true }));
    },
    restart: async () => { await p.close(); p = await p.restart(); initialized(); },
    get init() { return p.init; },
  };
}

async function selection(f, id, action, bytes, name = 'synthetic.bin') {
  const result = await f.invoke(id, action);
  const picked = result.effects.find(effect => effect.type === 'pickFile');
  assert.ok(picked?.request);
  if (bytes) {
    const begun = await f.request('picker.begin', { request: picked.request, name, mediaType: 'application/octet-stream', bytes: bytes.length });
    for (let offset = 0; offset < bytes.length; offset += 24 * 1024) {
      await f.request('picker.chunk', { upload: begun.upload, data: bytes.subarray(offset, offset + 24 * 1024).toString('base64') });
    }
    await f.request('picker.end', { upload: begun.upload });
  }
  await pause();
  const completed = clean(await f.request('picker.complete', { request: picked.request, status: bytes ? 'selected' : 'cancelled' }));
  await assert.rejects(f.request('picker.complete', { request: picked.request, status: 'cancelled' }), /No active file selection/);
  return completed;
}

async function historyRows(f, count, tone) {
  const deadline = Date.now() + 2500;
  let result;
  do {
    result = clean(await f.view('history'));
    if (result.data.rows.length === count && (!tone || result.data.tone === tone)) return result;
    await new Promise(resolve => setTimeout(resolve, 40));
  } while (Date.now() < deadline);
  assert.fail('History feed did not publish ' + count + ' rows: ' + JSON.stringify(result.data));
}

function syntheticZip(count, session = () => ({ messages: [] })) {
  const rows = Array.from({ length: count }, (_, i) => ({ id: 'synthetic-export-' + i,
    title: ' Synthetic export ' + i + ' ', updated_at: new Date(Date.UTC(2026, 0, i + 1)).toISOString() }));
  const entries = [['chat_session_index.json', rows], ...rows.map((row, i) => ['chat_sessions/' + row.id + '.json', { id: row.id, ...session(i) }])];
  const local = [], central = [];
  let offset = 0;
  for (const [path, value] of entries) {
    const name = Buffer.from(path), body = Buffer.from(JSON.stringify(value));
    const header = Buffer.alloc(30), index = Buffer.alloc(46);
    header.writeUInt32LE(0x04034b50); header.writeUInt16LE(20, 4);
    header.writeUInt32LE(crc32(body), 14); header.writeUInt32LE(body.length, 18); header.writeUInt32LE(body.length, 22); header.writeUInt16LE(name.length, 26);
    index.writeUInt32LE(0x02014b50); index.writeUInt16LE(20, 4); index.writeUInt16LE(20, 6);
    index.writeUInt32LE(crc32(body), 16); index.writeUInt32LE(body.length, 20); index.writeUInt32LE(body.length, 24); index.writeUInt16LE(name.length, 28); index.writeUInt32LE(offset, 42);
    local.push(header, name, body); central.push(index, name);
    offset += header.length + name.length + body.length;
  }
  const directory = Buffer.concat(central), end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50); end.writeUInt16LE(entries.length, 8); end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(directory.length, 12); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...local, directory, end]);
}

test('history import hands off only the active text branch, in display order, once per confirmed selection',
  { skip: !available(historySpec), timeout: 30000 }, async t => {
    const f = await fixture(t, historySpec, [], { historyImport: true });
    const zip = syntheticZip(2, i => ({
      current_message_id: 2,
      messages: [
        { id: 1, role: 'USER', fragments: [{ type: 'REQUEST', content: '问题 ' + i }] },
        { id: 2, parent_id: 1, role: 'ASSISTANT', status: 'FINISHED', fragments: [
          { type: 'THINK', content: 'private reasoning' }, { type: 'RESPONSE', content: '回答 ' },
          { type: 'TOOL', content: 'tool metadata' }, { type: 'RESPONSE', content: String(i) },
        ] },
        { id: 3, parent_id: 1, role: 'ASSISTANT', status: 'FINISHED', fragments: [{ type: 'RESPONSE', content: 'inactive' }] },
      ],
    }));
    const expected = i => ({ transcriptImport: { title: 'Synthetic export ' + i, messages: [
      { role: 'user', content: '问题 ' + i }, { role: 'assistant', content: '回答 ' + i },
    ] } });
    const select = async () => {
      await selection(f, 'history', 'choose-zip', zip, 'chats.zip');
      const { data } = await historyRows(f, 2, 'info');
      return { one: data.rows[1].action, all: data.buttons.find(item => item.action?.id === 'import-all').action };
    };
    const ticket = async ({ id, args }, count) => {
      const result = await f.invoke('history', id, args);
      const receipt = toast(result);
      assert.match(receipt, /^maple:history_import:[A-Za-z0-9_-]{12}:[12]$/);
      const [, , token, size] = receipt.split(':');
      assert.equal(Number(size), count);
      assert.equal(result.effects.length, 1);
      return token;
    };
    const read = (ticket, index) => f.request('history.read', { ticket, index });
    const expired = /History selection expired/;
    await f.view('history');
    const { one, all } = await select();
    const single = await ticket(one, 1);
    assert.deepEqual(await read(single, 0), expected(0));
    await assert.rejects(read(single, 0), expired);
    const replaced = await ticket(one, 1);
    const batch = await ticket(all, 2);
    await assert.rejects(read(replaced, 0), expired);
    await assert.rejects(read(batch, 1), expired);
    assert.deepEqual(await read(batch, 0), expected(1));
    await assert.rejects(read(batch, 0), expired);
    assert.deepEqual(await read(batch, 1), expected(0));
    await assert.rejects(read(batch, 1), expired);
    const pending = await ticket(all, 2);
    await f.restart();
    await assert.rejects(read(pending, 0), expired);
    assert.deepEqual((await f.view('history')).data.rows, []);
    assert.deepEqual(await read(await ticket((await select()).one, 1), 0), expected(0));
  });

test('history original ZIP preview, pagination and missing-write feedback reset on restart', { skip: !available(historySpec), timeout: 30000 }, async t => {
  const f = await fixture(t, historySpec, persistenceIssue);
  assert.equal(f.init.native.contributes.panels.find(panel => panel.id === 'history').ready, true);
  const initial = clean(await f.view('history'));
  assert.deepEqual(initial.data.rows, []);
  assert.ok(actions(initial).some(action => action.action === 'choose-zip'));
  assert.deepEqual((await f.invoke('history-tool', undefined, undefined, 'composer.tools')).effects, [{ type: 'open', page: 'panel:history' }]);
  assert.deepEqual((await selection(f, 'history', 'choose-zip')).effects, []);
  const invalid = await selection(f, 'history', 'choose-zip', Buffer.from('synthetic invalid zip'), 'synthetic-invalid.zip');
  assert.ok(toast(invalid));
  assert.equal(invalid.effects.find(effect => effect.type === 'patch').data.tone, 'warn');
  await historyRows(f, 0, 'warn');
  const bytes = syntheticZip(27);
  f.data.syntheticZip = { bytes: bytes.length, sha256: sha256(bytes), conversations: 27 };
  const selected = await selection(f, 'history', 'choose-zip', bytes, 'synthetic-export.zip');
  const patch = selected.effects.find(effect => effect.type === 'patch');
  assert.equal(patch.data.rows.length, 25);
  // The picker returns its patch before the live panel publishes the new page.
  const first = await historyRows(f, 25, 'info');
  assert.deepEqual(first.data, patch.data);
  assert.equal(first.data.rows[0].title, 'Synthetic export 26');
  assert.match(first.data.message, /27/);
  const next = await f.invoke('history', 'next');
  assert.equal(next.effects.find(effect => effect.type === 'patch').data.rows.length, 2);
  const second = await historyRows(f, 2);
  assert.deepEqual(second.data.rows.map(row => row.title), ['Synthetic export 1', 'Synthetic export 0']);
  await f.invoke('history', 'previous');
  assert.deepEqual((await historyRows(f, 25)).data, first.data);
  for (const action of ['import', 'import-all', 'workspace', 'create-workspace']) {
    assert.equal(toast(await f.invoke('history', action, first.data.rows[0].action.args)), historyUnavailable);
    assert.deepEqual((await f.view('history')).data, first.data);
  }
  const pending = (await f.invoke('history', 'choose-zip')).effects.find(effect => effect.type === 'pickFile').request;
  await f.restart();
  assert.deepEqual((await f.view('history')).data, initial.data);
  await assert.rejects(f.request('picker.complete', { request: pending, status: 'cancelled' }), /No active file selection/);
  assert.deepEqual((await f.request('status')).issues, persistenceIssue);
});

test('migration uses the native picker and reports absent persistence without starting work', { skip: !available(migrationSpec), timeout: 30000 }, async t => {
  const f = await fixture(t, migrationSpec, persistenceIssue);
  const initial = clean(await f.view('migration'));
  assert.ok(actions(initial).some(action => action.action === 'pick'));
  assert.equal(toast(await f.invoke('migration', 'cancel')), '当前没有可取消的任务');
  await f.invoke('migration', 'devtoggle');
  assert.ok(actions(await f.view('migration')).some(action => action.action === 'p0cap'));
  assert.equal(toast(await selection(f, 'migration', 'pick')), '已取消');
  assert.equal(toast(await selection(f, 'migration', 'pick', Buffer.from('synthetic backup bytes'), 'synthetic-backup.bin')), migrationUnavailable);
  assert.ok((await f.view('migration')).view.children.some(node => typeof node.text === 'string' && node.text.includes('synthetic-backup.bin')));
  for (const action of ['approve', 'start', 'resume', 'unlock', 'devlist', 'p0cap']) {
    assert.equal(toast(await f.invoke('migration', action)), migrationUnavailable);
  }
  assert.equal(toast(await f.invoke('migration', 'reset')), '已重置');
  assert.ok(actions(await f.view('migration')).some(action => action.action === 'pick'));
  const pending = (await f.invoke('migration', 'pick')).effects.find(effect => effect.type === 'pickFile').request;
  await f.restart();
  const restarted = clean(await f.view('migration'));
  assert.deepEqual(restarted.view, initial.view);
  assert.deepEqual(restarted.data, initial.data);
  await assert.rejects(f.request('picker.complete', { request: pending, status: 'cancelled' }), /No active file selection/);
  assert.deepEqual((await f.request('status')).issues, persistenceIssue);
});

test('continue reports absent session services and retains that behavior after restart', { skip: !available(continueSpec), timeout: 15000 }, async t => {
  const f = await fixture(t, continueSpec, continueIssues);
  assert.equal(f.init.native.contributes['composer.actions'].find(action => action.id === 'continue').ready, true);
  assert.equal(toast(await f.invoke('continue', undefined, undefined, 'composer.actions')), continueUnavailable);
  const status = await f.request('status');
  assert.deepEqual(status.issues, continueIssues);
  assert.deepEqual(status.native.issues, []);
  await f.restart();
  assert.equal(toast(await f.invoke('continue', undefined, undefined, 'composer.actions')), continueUnavailable);
  assert.deepEqual((await f.request('status')).native.issues, []);
});

test('delete archived previews synthetic IDs and preserves all fixture bytes through cancel, missing deletion support and restart', { skip: !available(deleteSpec), timeout: 15000 }, async t => {
  const f = await fixture(t, deleteSpec, []);
  assert.deepEqual((await f.invoke('delete-archived', undefined, undefined, 'composer.actions')).effects, [{ type: 'open', page: 'panel:delete-archived-panel' }]);
  const initial = clean(await f.view('delete-archived-panel'));
  assert.deepEqual(initial.data.items.map(row => row.subtitle), ['synthetic-archived-a', 'synthetic-archived-b']);
  assert.ok(initial.data.items.every(row => row.title === '未命名对话' && row.icon === 'archive'));
  assert.equal(initial.data.hint, '共 2 个已归档对话');
  assert.equal(toast(await f.invoke('delete-archived-panel', 'cancel')), '已取消');
  const stopped = await f.invoke('delete-archived-panel', 'confirm-delete');
  assert.equal(toast(stopped), '本机引擎不支持安全删除');
  assert.equal(stopped.effects.length, 1);
  assert.deepEqual((await f.view('delete-archived-panel')).data, initial.data);
  const status = await f.request('status');
  assert.deepEqual(status.issues.toSorted(), ['workspaceRegistry', 'sessionPersistence', 'agentLoop', 'sessionProjectionCache', 'schedule'].map(name => 'Unsupported host service: ' + name).toSorted());
  assert.deepEqual(status.native.issues, []);
  await f.restart();
  assert.deepEqual((await f.view('delete-archived-panel')).data, initial.data);
  assert.equal(toast(await f.invoke('delete-archived-panel', 'cancel')), '已取消');
});
