import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, rm, symlink, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const files = ['dsh-go-files-0.3.0.tgz', 'sha512-KLGR6y5QwQnOgIZbgHHLw0jrOEnucOf2gRCZp8w7SC3tir0uRqtaREvLonMyxBxIhmtLEXE4j5vy8eDWDfGVeg=='];
const brief = ['dshgo-daily-brief-1.0.0.tgz', 'sha512-IpQ4mddSC8aH45hyqRf4dNgDT2D+FGwV3XXnMGxgvG8ZravwYYCRJA2/dYBQb5fwGm+yfr1fWU2jm7C6y3Uw1w=='];
const qq = ['dsh-go-qq-agent-status-1.0.0.tgz', 'sha512-nwSf039xPUmxwopijvw+i/CcmGz/Zinufit4e6VFb0EdEk83tWRQBN1jVnYebvjg8vNBoWBhrMjHOl8R6J/JYw=='];
const browse = ['dsh-go-browse-use-1.14.1.tgz', 'sha512-kxv7d3c46CM8wJ4+G4+bSROLn3+Ij/Mi9rPUvdnCwn/nIPgndOb7P42xcMPyomgTmYvEKITnwhXaalB+b3+D/Q=='];
const catalogPath = join(root, 'app/src/main/assets/plugin_dependencies.json');
const session = { sessionId: 'offline-fileviews' };
const nodes = value => value && typeof value === 'object' ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const copied = result => result.effects.find(effect => effect.type === 'copy')?.text;
const inserted = result => result.effects.find(effect => effect.type === 'insert')?.text;
const texts = panel => nodes(panel.view).filter(node => typeof node.text === 'string').map(node => node.text);
const rows = panel => nodes(panel.view).filter(node => node.type === 'list').flatMap(node => Array.isArray(node.items) ? node.items : []);
const confirmation = panel => nodes(panel.view).find(node => node.type === 'confirm')?.id;
const readJson = async file => JSON.parse(await readFile(file, 'utf8'));
async function json(file, value) {
  await mkdir(dirname(file), { recursive: true });
  await writeFile(file, JSON.stringify(value, null, 2));
}
async function until(read, accept) {
  const deadline = Date.now() + 3000;
  let value;
  do {
    value = await read();
    if (accept(value)) return value;
    await delay(25);
  } while (Date.now() < deadline);
  assert.fail('Original panel did not reach the expected state: ' + JSON.stringify(value));
}
async function fixture(t, spec, name, prepare) {
  const catalog = await readFile(catalogPath);
  const archive = join(root, 'work/dsh-go-audit-233/packages', spec[0]);
  const archiveHash = sha256(await readFile(archive));
  const expectedIssues = spec === brief ? ['Unsupported native capability: audio', 'Unsupported native capability: voice'] : [];
  const transcript = [], artifacts = {};
  let hashes, active, verified = false, hostCloseChecks = 0;
  t.after(async () => {
    const directory = process.env.MAPLE_FILEVIEWS_EVIDENCE_DIR;
    if (!directory) return;
    await mkdir(directory, { recursive: true });
    await writeFile(join(directory, name + '.json'), JSON.stringify({
      package: spec, archiveSha256: archiveHash, sriVerified: Boolean(hashes),
      originalFileCount: Object.keys(hashes ?? {}).length, originalHashes: hashes,
      dependencyCatalog: { pins: JSON.parse(catalog).length, sha256: sha256(catalog) },
      offlineImports: true, hostCloseChecks, verified, artifacts, transcript,
    }, null, 2) + '\n');
    await writeFile(join(directory, name + '.jsonl'), transcript.map(entry => JSON.stringify(entry)).join('\n') + '\n');
  });
  const first = await open(t, spec, async pkg => {
    hashes = await originalHashes(pkg);
    const manifest = await readJson(join(pkg, 'package.json'));
    assert.equal(`${manifest.name}-${manifest.version}.tgz`, spec[0]);
    assert.deepEqual(manifest.dependencies ?? {}, {});
    assert.deepEqual(manifest.optionalDependencies ?? {}, {});
    await prepare?.(pkg);
  }, expectedIssues, { offlineImports: true });
  active = first;
  assert.equal(first.init.native.state, 'ok');
  assert.deepEqual(first.init.native.issues, []);
  assert.deepEqual(first.init.commands, []);
  assert.deepEqual(first.init.tools.map(tool => tool.function.name), spec === browse ? ['browser'] : []);
  assert.deepEqual(first.init.schema.properties, spec === qq
    ? { url: { type: 'string', default: 'http://127.0.0.1:3210' } } : {});
  transcript.push({ op: 'init', result: first.init });
  const request = async (op, params = {}, expectedRuntimeIssues = []) => {
    try {
      const result = await active.request(op, params);
      transcript.push({ op, params: structuredClone(params), result });
      if (result.issues) assert.deepEqual(result.issues, op === 'status' ? expectedIssues : expectedRuntimeIssues);
      return result;
    } catch (error) {
      transcript.push({ op, params: structuredClone(params), error: error.message });
      throw error;
    } finally {
      if (op === 'invoke') await delay(270);
    }
  };
  const view = (id, scope = session, locale = 'zh-CN') => request('view', { id, surface: 'panels', scope, locale });
  return {
    ...first, artifacts, request, view,
    action: (id, action, value, scope = session) => request('invoke', {
      id, surface: 'panel', scope, action, ...(value === undefined ? {} : { value }), userGesture: true,
    }),
    data: (id, accept = data => Boolean(data), locale = 'zh-CN') => until(async () => (await view(id, session, locale)).data, accept),
    tool: (args = {}) => request('tool', { name: 'browser', arguments: args, sessionId: session.sessionId }),
    async restart() {
      await active.close();
      hostCloseChecks += 1;
      active = await active.restart();
      assert.deepEqual(active.init, first.init);
      transcript.push({ op: 'restart', result: active.init });
    },
    async finish() {
      const status = await request('status');
      assert.equal(status.native.state, 'ok');
      assert.deepEqual(status.native.issues, []);
      await active.close();
      hostCloseChecks += 1;
      for (const [file, digest] of Object.entries(hashes)) assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
      assert.equal(sha256(await readFile(catalogPath)), sha256(catalog));
      assert.equal(sha256(await readFile(archive)), archiveHash);
      verified = true;
    },
  };
}
async function fileWorkspace(pkg) {
  const workspace = join(pkg, '.fixtures', 'workspace');
  const outside = join(pkg, '.fixtures', 'outside');
  await mkdir(workspace, { recursive: true });
  await mkdir(outside, { recursive: true });
  await json(join(pkg, '.maple-data', '.dsh', 'storages', 'workspace.json'), {
    global: { workspaceIds: ['fixture'] }, tables: { workspaces: { fixture: { path: workspace, sessionIds: [] } } },
  });
  return { workspace, outside };
}
const dirLink = (target, link) => symlink(target, link, process.platform === 'win32' ? 'junction' : 'dir');
const bridgeDir = pkg => join(pkg, '.maple-data', '.dsh', 'dsh-go', 'browser-bridge');
const briefPath = (pkg, state) => join(pkg, 'brief', `${state.date}-${createHash('sha1').update(state.topic).digest('hex').slice(0, 8)}.md`);

test('market files browses bounded original rows, previews text and binary files, rejects path escapes and restores independent navigation',
  { skip: !available(files), timeout: 30_000 }, async t => {
    let workspace, outside;
    const markdown = '# Local fixture\n\n合成工作区正文。\n';
    const long = '文'.repeat(7000);
    const p = await fixture(t, files, 'files-browse', async pkg => {
      ({ workspace, outside } = await fileWorkspace(pkg));
      for (const name of ['docs', 'empty', 'many', '.git']) await mkdir(join(workspace, name));
      await writeFile(join(workspace, '.hidden'), 'visible dot file');
      await writeFile(join(workspace, 'docs', 'note.md'), markdown);
      await writeFile(join(workspace, 'docs', 'long.txt'), long);
      await writeFile(join(workspace, 'docs', 'data.json'), '{"fixture":true}\n');
      await writeFile(join(workspace, 'docs', 'binary.bin'), Buffer.from([0, 1, 2, 3, 4]));
      await writeFile(join(workspace, 'docs', 'invalid.bin'), Buffer.alloc(20, 0xff));
      await writeFile(join(outside, 'marker.txt'), 'outside synthetic marker');
      await dirLink(outside, join(workspace, 'link-out'));
      for (let i = 1; i <= 57; i += 1) await writeFile(join(workspace, 'many', `file${i}.txt`), `fixture ${i}`);
    });
    const first = await p.view('files');
    assert.equal(first.live, false);
    assert.equal(first.data, null);
    assert.ok(texts(first).includes(workspace));
    assert.deepEqual(rows(first).filter(row => row.icon === 'folder').map(row => row.title), ['docs', 'empty', 'many']);
    assert.ok(rows(first).some(row => row.title === '.hidden'));
    assert.ok(rows(first).every(row => row.title !== '.git'));
    const link = rows(first).find(row => row.title === 'link-out');
    assert.equal(link.icon, 'link');
    assert.doesNotMatch(link.subtitle, /项/);
    assert.equal(toast(await p.action('files', 'up')), '已经在工作区根目录');
    assert.equal(toast(await p.action('files', 'copyPath')), '根目录没有路径可复制');
    assert.equal(toast(await p.action('files', 'copyText')), '先打开一个文件');
    assert.equal(toast(await p.action('files', 'open', {})), '没有拿到路径');
    const boundaries = [];
    for (const path of ['../outside/marker.txt', outside, '/fixture', '\\fixture', 'docs/\0bad', 'link-out/marker.txt']) {
      const result = await p.action('files', 'open', { path });
      assert.equal(toast(result), '这个位置不在工作区里');
      boundaries.push({ path, result });
    }
    assert.equal(toast(await p.action('files', 'open', { path: 'missing.txt' })), '打不开这个位置');
    const docs = rows(first).find(row => row.title === 'docs').action;
    await p.action('files', docs.id, docs.args);
    const listing = await p.view('files');
    const note = rows(listing).find(row => row.title === 'note.md').action;
    await p.action('files', note.id, note.args);
    const preview = await p.view('files');
    assert.deepEqual(nodes(preview.view).filter(node => node.type === 'codeBlock').map(node => [node.language, node.code]), [['markdown', markdown]]);
    assert.equal(copied(await p.action('files', 'copyPath')), 'docs/note.md');
    assert.equal(copied(await p.action('files', 'copyText')), markdown);
    assert.ok(texts(await p.view('files', { sessionId: 'independent-fileviews' })).includes('/'));
    await p.action('files', 'open', { path: 'docs/long.txt' });
    const truncated = await p.view('files');
    assert.equal(nodes(truncated.view).find(node => node.type === 'codeBlock').code, long.slice(0, 6000));
    assert.ok(texts(truncated).includes('只显示前 6000 个字符'));
    await p.action('files', 'open', { path: 'docs/data.json' });
    assert.equal(nodes((await p.view('files')).view).find(node => node.type === 'codeBlock').language, 'json');
    for (const file of ['binary.bin', 'invalid.bin']) {
      await p.action('files', 'open', { path: 'docs/' + file });
      assert.ok(texts(await p.view('files')).some(text => text.startsWith('二进制文件')));
      assert.equal(toast(await p.action('files', 'copyText')), '这个文件复制不了');
    }
    await p.action('files', 'enter', { path: 'many' });
    const bounded = await p.view('files');
    assert.equal(rows(bounded).length, 50);
    assert.deepEqual(rows(bounded).slice(0, 3).map(row => row.title), ['file1.txt', 'file2.txt', 'file3.txt']);
    assert.ok(texts(bounded).includes('还有 7 项没有显示'));
    await p.restart();
    assert.ok(texts(await p.view('files')).includes('/'));
    assert.equal(await readFile(join(outside, 'marker.txt'), 'utf8'), 'outside synthetic marker');
    assert.equal(await readFile(join(workspace, 'docs', 'note.md'), 'utf8'), markdown);
    p.artifacts.boundaries = boundaries;
    p.artifacts.preview = { originalChars: long.length, visibleChars: 6000, listingLimit: 50, more: 7 };
    await p.finish();
  });

test('market files uses original scoped confirmations and move guards, deletes only synthetic entries and handles upload failures before device reads',
  { skip: !available(files), timeout: 30_000 }, async t => {
    let workspace, outside;
    const p = await fixture(t, files, 'files-actions', async pkg => {
      ({ workspace, outside } = await fileWorkspace(pkg));
      await mkdir(join(workspace, 'empty'));
      await mkdir(join(workspace, 'target'));
      await writeFile(join(workspace, 'delete.txt'), 'delete synthetic fixture');
      await writeFile(join(workspace, 'keep.txt'), 'keep synthetic fixture');
      await writeFile(join(outside, 'marker.txt'), 'outside upload marker');
    });
    await p.action('files', 'open', { path: 'delete.txt' });
    const remove = confirmation(await p.view('files'));
    assert.match(remove, /^d[0-9a-f]{32}$/);
    assert.equal(toast(await p.action('files', remove, { confirmed: false })), '已取消');
    assert.equal(toast(await p.action('files', remove, { confirmed: true }, { sessionId: 'other-fileviews' })), '确认已失效');
    await p.action('files', 'open', { path: 'keep.txt' });
    assert.equal(toast(await p.action('files', remove, { confirmed: true })), '位置已改变，请重新确认');
    assert.equal(await readFile(join(workspace, 'delete.txt'), 'utf8'), 'delete synthetic fixture');
    await p.action('files', 'open', { path: 'delete.txt' });
    assert.equal(toast(await p.action('files', confirmation(await p.view('files')), { confirmed: true })), '已删除 delete.txt');
    await assert.rejects(readFile(join(workspace, 'delete.txt')), { code: 'ENOENT' });
    await p.action('files', 'enter', { path: 'empty' });
    const empty = confirmation(await p.view('files'));
    await writeFile(join(workspace, 'empty', 'guard.txt'), 'fixture populated after confirmation');
    assert.equal(toast(await p.action('files', empty, { confirmed: true })), '文件夹里还有东西');
    await rm(join(workspace, 'empty', 'guard.txt'));
    assert.equal(toast(await p.action('files', confirmation(await p.view('files')), { confirmed: true })), '已删除空文件夹');
    await assert.rejects(readdir(join(workspace, 'empty')), { code: 'ENOENT' });
    assert.equal(confirmation(await p.view('files')), undefined);
    await p.action('files', 'open', { path: 'keep.txt' });
    await p.action('files', 'move');
    const movePanel = await p.view('files');
    assert.deepEqual(rows(movePanel).map(row => row.title), ['target']);
    const moveHere = nodes(movePanel.view).find(node => typeof node.action === 'string' && /^m[0-9a-f]{32}$/.test(node.action)).action;
    assert.equal(toast(await p.action('files', moveHere, undefined, { sessionId: 'other-fileviews' })), '操作已失效');
    assert.equal(toast(await p.action('files', moveHere)), '已经在这个目录里');
    const staleMove = nodes((await p.view('files')).view).find(node => typeof node.action === 'string' && /^m[0-9a-f]{32}$/.test(node.action)).action;
    assert.equal(toast(await p.action('files', 'enterMove', { path: '../outside' })), '这个位置不在工作区里');
    await p.action('files', 'enterMove', { path: 'target' });
    assert.equal(toast(await p.action('files', staleMove)), '位置已改变，请重新选择');
    await p.action('files', 'upMove');
    await p.action('files', 'cancelMove');
    assert.equal(copied(await p.action('files', 'copyText')), 'keep synthetic fixture');
    for (const [value, expected] of [
      [{ status: 'cancelled' }, '已取消上传'], [{ status: 'error' }, '选择文件失败'],
      [{ status: 'selected', files: [] }, '上传失败，没有文件保存下来'],
      [{ status: 'selected', files: [{ name: 'missing-handle.txt', size: 2 }] }, '上传失败，没有文件保存下来'],
      [{ status: 'selected', files: [{ name: 'too-large.txt', handle: 'never-read-fixture', size: 8 * 1024 * 1024 + 1 }] }, '上传失败，没有文件保存下来'],
    ]) assert.equal(toast(await p.action('files', 'receive', value)), expected);
    const uploads = join(workspace, 'artifacts', 'uploads');
    for (const day of await readdir(uploads)) assert.deepEqual(await readdir(join(uploads, day)), []);
    await rm(uploads, { recursive: true });
    await dirLink(outside, uploads);
    assert.equal(toast(await p.action('files', 'receive', { status: 'selected', files: [] })), '上传失败：写不进工作区');
    assert.deepEqual(await readdir(outside), ['marker.txt']);
    assert.equal(await readFile(join(outside, 'marker.txt'), 'utf8'), 'outside upload marker');
    assert.equal(await readFile(join(workspace, 'keep.txt'), 'utf8'), 'keep synthetic fixture');
    await p.restart();
    assert.ok(texts(await p.view('files')).includes('/'));
    p.artifacts.boundary = 'Only synthetic file/empty-folder deletion ran. Move success, picker invocation, image/video conversion and readPickedFile were not executed.';
    await p.finish();
  });

test('market brief persists real native typed values, inserts a global draft and restores local Markdown results without model or speech execution',
  { skip: !available(brief), timeout: 25_000 }, async t => {
    const p = await fixture(t, brief, 'brief-draft-result');
    const initial = await p.view('brief-panel', {});
    const chips = nodes(initial.view).find(node => node.type === 'chips');
    const input = nodes(initial.view).find(node => node.type === 'textField');
    assert.equal(chips.onChange, 'typed');
    assert.equal(input.onChange, 'typed');
    await p.action('brief-panel', chips.onChange, { bind: chips.bind, value: '  first fixture topic  ' }, {});
    await p.action('brief-panel', input.onChange, { bind: input.bind, value: '  final local topic  ' }, {});
    const stateFile = join(p.pkg, 'state.json');
    const typed = await until(async () => readJson(stateFile).catch(() => null), value => value?.topic === 'final local topic');
    assert.equal(typed.stage, 'form');
    const typedBytes = await readFile(stateFile, 'utf8');
    await p.action('brief-panel', input.onChange, { bind: input.bind, value: '   ' }, {});
    await delay(180);
    assert.equal(await readFile(stateFile, 'utf8'), typedBytes);
    await p.restart();
    const restored = await p.view('brief-panel', {});
    assert.equal(restored.data.topic, 'final local topic');
    const submit = nodes(restored.view).find(node => node.type === 'form').submit;
    assert.deepEqual(submit, { id: 'go', args: { $: 'data' } });
    const submitted = await p.action('brief-panel', submit.id, { ...restored.data, topic2: '  Markdown fixture topic  ', style: 'list', length: 'deep', voice: false, values: {} }, {});
    assert.equal(toast(submitted), '已放进输入框，点发送');
    const saved = await readJson(stateFile);
    assert.equal(saved.topic, 'Markdown fixture topic');
    assert.equal(saved.style, 'list');
    assert.equal(saved.length, 'deep');
    assert.equal(saved.voice, false);
    assert.equal(saved.stage, 'submitted');
    assert.equal(saved.done, true);
    assert.equal(saved.skipped, false);
    const cache = briefPath(p.pkg, saved);
    assert.ok(inserted(submitted).includes(cache));
    assert.match(inserted(submitted), /Markdown fixture topic/);
    assert.match(inserted(submitted), /1200/);
    const running = await p.request('feed', { id: 'brief', surface: 'composer.strip', scope: {} });
    assert.equal(running.data.text, '简报 · 生成中');
    assert.equal(toast(await p.action('brief-panel', 'show', undefined, {})), '还没有结果，稍等再试');
    assert.equal(toast(await p.action('brief-panel', 'copy', undefined, {})), '还没有可复制的内容');
    assert.ok(texts(await p.view('brief-panel', {})).some(text => text.startsWith('还没有结果：')));
    await writeFile(cache, 'short fixture');
    assert.equal(toast(await p.action('brief-panel', 'show', undefined, {})), '还没有结果，稍等再试');
    const markdown = '# 一、离线合成结果\n|项目|说明|\n|---|---|\n|本地结果|只来自临时合成文件的内容|\n\n## 2. 验证要点\n- 原始 Markdown 保持完整\n- 面板展示来自实际缓存文件\n\n## 备注\n今日一句：合成结果可以重复读取。\n';
    await writeFile(cache, markdown);
    assert.equal(toast(await p.action('brief-panel', 'show', undefined, {})), '已读取结果');
    const result = await p.view('brief-panel', {});
    assert.ok(texts(result).includes('离线合成结果'));
    assert.ok(texts(result).includes('验证要点'));
    assert.ok(nodes(result.view).some(node => node.type === 'table' && node.rows[0][1] === '只来自临时合成文件的内容'));
    assert.ok(nodes(result.view).some(node => node.type === 'callout' && node.text === '合成结果可以重复读取。'));
    assert.equal(copied(await p.action('brief-panel', 'copy', undefined, {})), markdown);
    const resultBytes = await readFile(stateFile, 'utf8');
    await p.restart();
    assert.equal(await readFile(stateFile, 'utf8'), resultBytes);
    assert.deepEqual((await p.view('brief-panel', {})).view, result.view);
    assert.equal((await p.request('feed', { id: 'brief', surface: 'composer.strip', scope: {} })).data.text, '简报 · 有结果了');
    await p.action('brief-panel', 'back', undefined, {});
    assert.equal((await p.view('brief-panel', {})).data.topic, saved.topic);
    assert.equal((await readJson(stateFile)).stage, 'form');
    assert.equal(await readFile(cache, 'utf8'), markdown);
    p.artifacts.nativeTyped = { chips: chips.onChange, input: input.onChange, typed };
    p.artifacts.draft = { params: { ...restored.data, topic2: '  Markdown fixture topic  ', style: 'list', length: 'deep', voice: false, values: {} }, result: submitted, saved };
    await p.finish();
  });

test('market brief preserves corrupt settings on reads, normalizes local configuration and applies original Markdown rendering bounds across restart',
  { skip: !available(brief), timeout: 20_000 }, async t => {
    const brokenState = '{"topic":', brokenConfig = '{"presets":';
    const p = await fixture(t, brief, 'brief-config-bounds', async pkg => {
      await writeFile(join(pkg, 'state.json'), brokenState);
      await writeFile(join(pkg, 'brief.config.json'), brokenConfig);
    });
    const initial = await p.view('brief-panel', {});
    assert.equal(initial.data.topic, '今日科技与 AI 简报');
    assert.equal(initial.data.style, 'table');
    assert.equal(initial.data.length, 'medium');
    assert.equal(initial.data.voice, false);
    assert.equal(await readFile(join(p.pkg, 'state.json'), 'utf8'), brokenState);
    assert.equal(await readFile(join(p.pkg, 'brief.config.json'), 'utf8'), brokenConfig);
    const config = { timezone: 'Invalid/Fixture', lang: 'EN-us', presets: [null, ' First ', '', 2, 'third', 'fourth', 'fifth', 'sixth', 'seventh'], style: 'invalid', voice: true };
    await json(join(p.pkg, 'brief.config.json'), config);
    const configBytes = await readFile(join(p.pkg, 'brief.config.json'), 'utf8');
    await p.restart();
    const normalized = await p.view('brief-panel', {}, 'en');
    assert.deepEqual(nodes(normalized.view).find(node => node.type === 'chips').options.map(option => option.value), ['First', '2', 'third', 'fourth', 'fifth', 'sixth']);
    assert.equal(normalized.data.topic, 'First');
    assert.equal(normalized.data.style, 'table');
    assert.equal(normalized.data.voice, true);
    const draft = await p.action('brief-panel', 'go', { topic: '', topic2: '', style: 'invalid', length: 'invalid', voice: true, values: {} }, {});
    assert.match(inserted(draft), /Make me a briefing about "First"/);
    assert.match(inserted(draft), /max 3 columns/);
    assert.match(inserted(draft), /~400 words/);
    const saved = await readJson(join(p.pkg, 'state.json'));
    assert.equal(saved.style, 'table');
    assert.equal(saved.length, 'medium');
    assert.equal(saved.date, new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date()));
    const markdown = [
      '# 1. Table fixture', '|Name|Detail|', '|---|---|', ...Array.from({ length: 15 }, (_, i) => `|row-${i}|${'x'.repeat(100)}|`),
      '## 2. Bullet fixture', ...Array.from({ length: 16 }, (_, i) => `- bullet-${i} ${'b'.repeat(100)}`),
      '## 3. Paragraph fixture', ...Array.from({ length: 10 }, (_, i) => `paragraph-${i} ${'p'.repeat(200)}`),
      '## 4. Fourth fixture', '- fourth item', '## 5. Fifth fixture', 'fifth paragraph', '## 6. Sixth fixture', 'sixth paragraph',
      '## 7. Seventh fixture', 'Today one line: final summary from all sections',
    ].join('\n') + '\n';
    const cache = briefPath(p.pkg, saved);
    await writeFile(cache, markdown);
    await p.action('brief-panel', 'show', undefined, {});
    const result = await p.view('brief-panel', {}, 'en');
    const table = nodes(result.view).find(node => node.type === 'table');
    assert.equal(table.rows.length, 12);
    assert.equal(table.rows[0][1].length, 46);
    assert.ok(table.rows[0][1].endsWith('…'));
    const list = nodes(result.view).find(node => node.type === 'list');
    assert.equal(list.items.length, 12);
    assert.equal(list.items[0].title.length, 90);
    const paras = texts(result).find(text => text.startsWith('paragraph-0'));
    assert.equal(paras.split('\n').length, 3);
    assert.ok(paras.split('\n').every(line => line.length === 180));
    assert.ok(texts(result).includes('Sixth fixture'));
    assert.ok(!texts(result).includes('Seventh fixture'));
    assert.ok(nodes(result.view).some(node => node.type === 'callout' && node.text === 'final summary from all sections'));
    await p.restart();
    assert.deepEqual((await p.view('brief-panel', {}, 'en')).view, result.view);
    assert.equal(await readFile(cache, 'utf8'), markdown);
    assert.equal(await readFile(join(p.pkg, 'brief.config.json'), 'utf8'), configBytes);
    p.artifacts.configuration = { corruptState: brokenState, corruptConfig: brokenConfig, config, normalized: normalized.data, saved };
    p.artifacts.rendering = { rows: table.rows.length, cellChars: table.rows[0][1].length, bullets: list.items.length, bulletChars: list.items[0].title.length, paragraphLines: paras.split('\n').length, sections: 6 };
    await p.finish();
  });

test('market browse renders masked synthetic pairing records while disabled, refreshes local state and persists off across restart',
  { skip: !available(browse), timeout: 20_000 }, async t => {
    const tokens = {
      'alpha-local-fixture-token-0001': { sid: 'fixture-a', label: 'Fixture Desktop', browser: 'Firefox', ver: '1.2', createdAt: '2026-01-02T03:04:05Z' },
      'beta-local-fixture-token-0002': { sid: 'fixture-b', label: '未命名 fixture', browser: 'Chromium', ver: '3.4', createdAt: '2026-02-03T04:05:06Z' },
    };
    const p = await fixture(t, browse, 'browse-local-records', async pkg => {
      await json(join(bridgeDir(pkg), 'enabled.json'), { enabled: false, fixture: 'original-off' });
      await json(join(bridgeDir(pkg), 'tokens.json'), tokens);
    });
    const enabledFile = join(bridgeDir(p.pkg), 'enabled.json');
    const tokenFile = join(bridgeDir(p.pkg), 'tokens.json');
    const tokenBytes = await readFile(tokenFile, 'utf8');
    const enabledBytes = await readFile(enabledFile, 'utf8');
    const opened = await p.request('invoke', { id: 'bbOpen', surface: 'composer.actions', scope: session, userGesture: true });
    assert.deepEqual(opened.effects, [{ type: 'open', page: 'panel:bbpanel' }]);
    const panel = await p.view('bbpanel');
    assert.equal(panel.live, true);
    const data = panel.data;
    assert.equal(data.statusLabel, '已关闭');
    assert.equal(data.port, '—');
    assert.equal(data.paired, '2');
    assert.equal(data.pairCode, '------');
    assert.equal(data.servedPercent, 0);
    assert.equal(data.logCount, 0);
    assert.deepEqual(data.instances.map(item => item.title), ['Fixture Desktop', 'fixture-b']);
    assert.equal(data.instances[0].subtitle, 'Firefox · v1.2 · 配对于 2026-01-02');
    assert.equal(data.instances[1].subtitle, 'Chromium · v3.4 · 配对于 2026-02-03');
    assert.deepEqual(data.instances.map(item => item.trailing), Object.keys(tokens).map(token => token.slice(0, 10) + '…'));
    for (const token of Object.keys(tokens)) assert.ok(!JSON.stringify(panel).includes(token));
    assert.equal(toast(await p.action('bbpanel', 'refresh')), '已刷新');
    assert.equal(toast(await p.action('bbpanel', 'autoPair')), '桥接没起来（或外部实例不支持）');
    const status = await p.tool({ action: 'status' });
    assert.deepEqual(Object.keys(status), ['text']);
    assert.match(status.text, /已关闭/);
    assert.equal(await readFile(enabledFile, 'utf8'), enabledBytes);
    assert.equal(await readFile(tokenFile, 'utf8'), tokenBytes);
    const off = await p.tool({ action: 'off' });
    assert.deepEqual(Object.keys(off), ['text']);
    assert.match(off.text, /8790/);
    const saved = await readJson(enabledFile);
    assert.equal(saved.enabled, false);
    assert.ok(Number.isFinite(Date.parse(saved.at)));
    await p.restart();
    const restored = await p.data('bbpanel');
    assert.equal(restored.statusLabel, '已关闭');
    assert.deepEqual(restored.instances, data.instances);
    assert.equal(await readFile(tokenFile, 'utf8'), tokenBytes);
    p.artifacts.localRecords = { initial: data, status, off, saved };
    p.artifacts.boundary = 'The bridge stayed disabled. No listener, browser core, pairing code, token revocation HTTP or browser action was started.';
    await p.finish();
  });

test('market browse preserves corrupt local records on reads, gates empty revocations and recovers its local view while remaining disabled',
  { skip: !available(browse), timeout: 20_000 }, async t => {
    const brokenEnabled = '{"enabled":', brokenTokens = '{"fixture-token":';
    const p = await fixture(t, browse, 'browse-corrupt-records', async pkg => {
      await mkdir(bridgeDir(pkg), { recursive: true });
      await writeFile(join(bridgeDir(pkg), 'enabled.json'), brokenEnabled);
      await writeFile(join(bridgeDir(pkg), 'tokens.json'), brokenTokens);
    });
    const enabledFile = join(bridgeDir(p.pkg), 'enabled.json'), tokenFile = join(bridgeDir(p.pkg), 'tokens.json');
    const initial = await p.view('bbpanel');
    assert.equal(initial.data.statusLabel, '已关闭');
    assert.equal(initial.data.paired, '0');
    assert.equal(initial.data.instances[0].title, '还没有实例配对');
    assert.equal(toast(await p.action('bbpanel', 'revokeAll')), '还没有配对实例');
    assert.equal(toast(await p.action('bbpanel', 'revokeOne', { token: 'missing-fixture' })), '还没有配对实例');
    assert.equal(await readFile(enabledFile, 'utf8'), brokenEnabled);
    assert.equal(await readFile(tokenFile, 'utf8'), brokenTokens);
    await json(tokenFile, { 'gamma-local-fixture-token': { sid: 'fixture-c', label: 'Fixture C', createdAt: '2026-03-04' } });
    assert.equal(toast(await p.action('bbpanel', 'refresh')), '已刷新');
    assert.equal((await p.data('bbpanel', data => data.paired === '1')).instances[0].title, 'Fixture C');
    await json(enabledFile, { enabled: 'true' });
    await p.restart();
    const english = await p.data('bbpanel', data => data.paired === '1', 'en');
    assert.equal(english.statusLabel, '已关闭');
    assert.equal(english.toggleLabel, 'Turn on');
    assert.equal(english.instances[0].subtitle, 'paired 2026-03-04');
    await json(tokenFile, {});
    await p.action('bbpanel', 'refresh');
    assert.equal((await p.data('bbpanel', data => data.paired === '0')).instances[0].title, '还没有实例配对');
    assert.equal(toast(await p.action('bbpanel', 'revokeAll')), '还没有配对实例');
    await p.tool({ action: 'off' });
    await p.restart();
    assert.equal((await p.data('bbpanel')).paired, '0');
    assert.equal((await readJson(enabledFile)).enabled, false);
    p.artifacts.fallback = { brokenEnabled, brokenTokens, initial: initial.data, restoredEnglish: english };
    await p.finish();
  });

test('market QQ status registers original live contributions and localized metadata across restart without subscribing its HTTP data sources',
  { skip: !available(qq), timeout: 15_000 }, async t => {
    let config;
    const malformed = '{"url":';
    const p = await fixture(t, qq, 'qq-registration', async pkg => {
      config = join(pkg, '.maple-data', '.dsh', 'dsh-go', 'qq-agent-status.json');
      await mkdir(dirname(config), { recursive: true });
      await writeFile(config, malformed);
    });
    const check = (native, title) => {
      assert.equal(native.title, title);
      assert.deepEqual(native.contributes.panels.map(panel => ({ id: panel.id, title: panel.title, ready: panel.ready, live: panel.live, placement: panel.placement })), [
        { id: 'qq', title, ready: true, live: true, placement: ['session.tab', 'features', 'chat.panel'] },
      ]);
      assert.deepEqual(native.contributes['composer.strip'], [
        { id: 'qq-strip', icon: 'robot', text: null, panel: 'qq', tappable: true, live: true, ready: true },
      ]);
    };
    check(p.init.native, 'QQ机器人状态');
    check((await p.request('describe', { locale: 'en' })).native, 'QQ Agent Status');
    check((await p.request('describe', { locale: 'zh-CN' })).native, 'QQ机器人状态');
    assert.equal(await readFile(config, 'utf8'), malformed);
    await p.restart();
    check((await p.request('describe', { locale: 'en' })).native, 'QQ Agent Status');
    assert.equal(await readFile(config, 'utf8'), malformed);
    await p.request('describe', { locale: 'zh-CN' });
    p.artifacts.boundary = 'Registration, describe, status and restart only. Original panel data, strip data and refresh immediately request HTTP; none was invoked, and no QQ state or message was fabricated.';
    await p.finish();
  });
