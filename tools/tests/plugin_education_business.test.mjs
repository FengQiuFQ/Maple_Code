import assert from 'node:assert/strict';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { basename, dirname, join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const exam = ['dsh-go-exam-helper-1.7.15.tgz', 'sha512-SL1vfbGqkOCpJaXF1pvuKeAIAxN/y7TE9ouOnFmmN8rW5vC9MZmbf9lfKiD/5Sj4aAjb/BS9WzD96t1hVMzUCQ=='];
const shusheng = ['dsh-go-shusheng-edu-1.0.2.tgz', 'sha512-5deRom2m2KZOZ2HpVtuA4m/U+PGj9xbRP+qcQD6iVwcqvoj9bbJyP9Q4HCvepZnXL2DejS/jtWy9OcANUrVGfg=='];
const ddj = ['dsh-ddj-go-0.2.4.tgz', 'sha512-yCPaZQyrre22otB9+oLF2pcVv6Px0KGOWGFQ48ykNm7DeWZTKfnZ/AhLAMYbvYduYqKtcBdD6xsUkBAyQ5UiaQ=='];
const webIssues = ['Unsupported injected services: webServer', 'Web client contributions require the original web host'];
const catalogPath = join(root, 'app/src/main/assets/plugin_dependencies.json');
const nodes = value => value && typeof value === 'object' ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const truncatedToast = [{ path: '/runtime/effects/0', code: 'too-long', severity: 'warn', message: 'toast exceeds 40 characters; truncated' }];
const form = (bind, value) => ({ values: { [bind]: value } });
const osHome = pkg => join(pkg, '.home');
const examDir = pkg => join(osHome(pkg), '.dsh', 'dsh-go', 'exam-helper');
const accountDir = pkg => join(osHome(pkg), '.dsh');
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
  const transcript = [], artifacts = {};
  const expectedIssues = spec === shusheng ? [] : webIssues;
  let hashes, active, verified = false, hostCloseChecks = 0;
  t.after(async () => {
    const directory = process.env.MAPLE_EDUCATION_EVIDENCE_DIR;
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
  assert.deepEqual(first.init.tools.map(tool => tool.function.name), spec === ddj ? ['ddj_go_dashboard', 'ddj_go_files'] : []);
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
  const view = (id, scope = { sessionId: 'offline-education' }) => request('view', { id, surface: 'panels', scope });
  const action = (id, action, value, scope = { sessionId: 'offline-education' }, expectedRuntimeIssues = []) => request('invoke', {
    id, surface: 'panel', scope, action, ...(value === undefined ? {} : { value }), userGesture: true,
  }, expectedRuntimeIssues);
  return {
    ...first, artifacts, request, view, action,
    data: (id, accept = data => Boolean(data)) => until(async () => (await view(id)).data, accept),
    tool: (name, args = {}) => request('tool', { name, arguments: args, sessionId: 'offline-education' }),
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

const csvItems = [
  { q: 'Maple, 合成题目一', options: [{ letter: 'A', text: '第一项' }, { letter: 'B', text: '第二项' }], answer: 'A' },
  { q: 'Maple 合成题目二', options: [{ letter: 'A', text: '选项甲' }, { letter: 'B', text: '选项乙' }], answer: 'B' },
  { q: 'Maple 合成题目三', options: [{ letter: 'A', text: '带"引号"选项' }, { letter: 'B', text: '另一个选项' }], answer: 'B' },
];
const csv = '\ufeff序号,题干,答案A,答案B,正确答案\n1,"Maple, 合成题目一",第一项,第二项,A\n2,Maple 合成题目二,选项甲,选项乙,选项乙\n3,Maple 合成题目三,"带""引号""选项",另一个选项,B\n4,Maple 缺正确答案,选项甲,选项乙,\n';

test('market exam imports original CSV, TSV and JSON through scan rows and the native path form, preserves valid data on failed imports and restores the final bank',
  { skip: !available(exam), timeout: 30_000 }, async t => {
    let download;
    const p = await fixture(t, exam, 'exam-import', async pkg => {
      download = join(osHome(pkg), 'Download');
      await mkdir(download, { recursive: true });
      await writeFile(join(download, 'fixture.csv'), csv);
      await writeFile(join(download, 'two-questions.tsv'), '题干\t答案A\t答案B\t正确答案\n合成 TSV 题目一\t甲\t乙\tA\n合成 TSV 题目二\t甲\t乙\tB\n');
      await json(join(download, 'fixture.json'), { questions: [
        { question: 'JSON 合成题目一', choices: { B: '选项乙', A: '选项甲' }, correct: '选项乙' },
        { stem: 'JSON 合成题目二', options: ['甲', '乙'], answer: 'A' },
        { title: 'JSON 合成题目三', options: [{ key: 'A', value: '左' }, { key: 'B', label: '右' }], key: 'B' },
        { options: ['甲', '乙'], answer: 'A' }, null,
      ] });
      await writeFile(join(download, 'corrupt.json'), '{"items":[');
      await writeFile(join(download, 'empty.csv'), '');
      await writeFile(join(download, 'notes.md'), 'fixture unsupported extension');
      await writeFile(join(download, 'no-answer.csv'), '题干,答案A,答案B,正确答案\n合成没有答案的题目,甲,乙,\n');
    });
    const initial = await p.view('exam');
    const nativeForm = nodes(initial.view).find(node => node.type === 'form' && node.submit === 'importPath');
    const bind = nodes(nativeForm).find(node => node.type === 'textField')?.bind;
    assert.equal(bind, 'data.manualPath');
    assert.equal(initial.data.state, '未运行');
    assert.equal(initial.data.bankLine, '未导入');
    assert.deepEqual(initial.data.candidates.map(item => basename(item.action.args.file)).sort(), ['fixture.csv', 'fixture.json']);
    assert.equal(await readFile(join(examDir(p.pkg), 'VERSION'), 'utf8'), await readFile(join(p.pkg, 'payload', 'VERSION'), 'utf8'));
    assert.equal(sha256(await readFile(join(examDir(p.pkg), 'watch.mjs'))), sha256(await readFile(join(p.pkg, 'payload', 'watch.mjs'))));
    assert.equal(toast(await p.action('exam', 'import', {})), '请点下面列表里的文件名导入');
    assert.equal(toast(await p.action('exam', nativeForm.submit, form(bind, ''))), '请先填文件路径');
    const row = initial.data.candidates.find(item => item.action.args.file.endsWith('fixture.csv'));
    const imported = await p.action('exam', row.action.id, row.action.args);
    assert.equal(toast(imported), '已导入 3 题');
    assert.equal(imported.effects.some(effect => effect.type === 'refresh'), false);
    const bankFile = join(examDir(p.pkg), 'bank.json');
    const savedCsv = await readJson(bankFile);
    assert.equal(savedCsv.source, 'fixture.csv');
    assert.equal(savedCsv.count, 3);
    assert.deepEqual(savedCsv.items, csvItems);
    assert.ok(Number.isFinite(Date.parse(savedCsv.builtAt)));
    const goodBytes = await readFile(bankFile, 'utf8');
    assert.equal(toast(await p.action('exam', 'scan')), '扫描完成：可用题库文件 2 个');
    assert.equal((await p.data('exam', data => data.bankLine.includes('fixture.csv'))).bankLine, '已导入 3 题（fixture.csv）');
    const errors = {};
    for (const [file, expected, expectedRuntimeIssues = []] of [
      ['corrupt.json', /^导入失败：JSON 解析失败：/, truncatedToast],
      ['empty.csv', /^导入失败：文件是空的$/],
      ['notes.md', /^导入失败：不支持这种文件类型：\.md$/],
      ['no-answer.csv', /^导入失败：没有解析出题目$/],
      ['missing.csv', /^找不到这个文件：/, truncatedToast],
    ]) {
      const result = await p.action('exam', nativeForm.submit, form(bind, join(download, file)), undefined, expectedRuntimeIssues);
      errors[file] = result;
      assert.match(toast(result), expected);
      if (expectedRuntimeIssues.length) assert.equal(toast(result).length, 40);
      if (file === 'corrupt.json') {
        const errorData = await p.data('exam', data => data.importNote.includes(file));
        assert.match(errorData.importNote, /JSON 解析失败：.*没有解析出题目/s);
      }
      assert.equal(await readFile(bankFile, 'utf8'), goodBytes);
      await assert.rejects(readFile(bankFile + '.tmp'), { code: 'ENOENT' });
    }
    const failed = await p.data('exam', data => data.importNote.includes('no-answer.csv'));
    assert.equal(failed.bankLine, '已导入 3 题（fixture.csv）');
    assert.equal(toast(await p.action('exam', nativeForm.submit, form(bind, join(download, 'two-questions.tsv')))), '已导入 2 题');
    const savedTsv = await readJson(bankFile);
    assert.equal(savedTsv.source, 'two-questions.tsv');
    assert.deepEqual(savedTsv.items.map(item => item.answer), ['A', 'B']);
    assert.equal((await p.data('exam', data => data.bankLine.includes('two-questions.tsv'))).bankLine, '已导入 2 题（two-questions.tsv）');
    assert.equal(toast(await p.action('exam', nativeForm.submit, form(bind, join(download, 'fixture.json')))), '已导入 3 题');
    const savedJson = await readJson(bankFile);
    assert.deepEqual(savedJson.items.map(item => item.answer), ['B', 'A', 'B']);
    assert.deepEqual(savedJson.items[0].options, [{ letter: 'A', text: '选项甲' }, { letter: 'B', text: '选项乙' }]);
    assert.equal(savedJson.count, 3);
    const finalBytes = await readFile(bankFile, 'utf8');
    await p.restart();
    const restored = await p.data('exam');
    assert.equal(restored.bankLine, '已导入 3 题（fixture.json）');
    assert.equal(restored.state, '未运行');
    assert.equal(restored.importNote, '');
    assert.equal(await readFile(bankFile, 'utf8'), finalBytes);
    await assert.rejects(readFile(bankFile + '.tmp'), { code: 'ENOENT' });
    p.artifacts.banks = { csv: savedCsv, tsv: savedTsv, json: savedJson };
    p.artifacts.failedImports = errors;
    p.artifacts.capabilityBoundary = 'Only public local bank scan/import and status were executed. The watcher, process controls, model and phone bridge were not executed.';
    await p.finish();
  });

test('market exam upgrades its runtime while preserving corrupt bank and recorded answers, then recovers by the actual native import form across restart',
  { skip: !available(exam), timeout: 20_000 }, async t => {
    const broken = '{"items":[';
    const logLines = Array.from({ length: 7 }, (_, i) => `09:00:0${i + 1} 作答 第 ${i + 1} 题 · ${i === 6 ? '📚 B?' : 'A'} 选项${i + 1} | 合成记录题目${i + 1}`);
    logLines.push('09:00:08 读屏被系统停止 fixture');
    const recorded = logLines.join('\n') + '\n';
    let source;
    const p = await fixture(t, exam, 'exam-upgrade-corrupt-bank', async pkg => {
      const target = examDir(pkg);
      await mkdir(join(target, 'corpus'), { recursive: true });
      await writeFile(join(target, 'VERSION'), '0.0.1\n');
      await writeFile(join(target, 'bank.json'), broken);
      await writeFile(join(target, 'watch.log'), recorded);
      await writeFile(join(target, 'watch.log.1'), 'fixture archived log\n');
      await writeFile(join(target, 'corpus', 'fixture.txt'), 'fixture capture metadata');
      await writeFile(join(target, 'obsolete-runtime.txt'), 'fixture old runtime');
      source = join(osHome(pkg), 'Download', 'recovery.csv');
      await mkdir(dirname(source), { recursive: true });
      await writeFile(source, csv);
    });
    const target = examDir(p.pkg);
    const backups = (await readdir(dirname(target))).filter(name => name.startsWith('exam-helper.bak-'));
    assert.equal(backups.length, 1);
    const backup = join(dirname(target), backups[0]);
    assert.equal(await readFile(join(backup, 'bank.json'), 'utf8'), broken);
    assert.equal(await readFile(join(backup, 'obsolete-runtime.txt'), 'utf8'), 'fixture old runtime');
    await assert.rejects(readFile(join(target, 'obsolete-runtime.txt')), { code: 'ENOENT' });
    assert.equal(await readFile(join(target, 'watch.log'), 'utf8'), recorded);
    assert.equal(await readFile(join(target, 'watch.log.1'), 'utf8'), 'fixture archived log\n');
    assert.equal(await readFile(join(target, 'corpus', 'fixture.txt'), 'utf8'), 'fixture capture metadata');
    assert.equal(await readFile(join(target, 'bank.json'), 'utf8'), broken);
    assert.equal(await readFile(join(target, 'VERSION'), 'utf8'), await readFile(join(p.pkg, 'payload', 'VERSION'), 'utf8'));
    const initial = await p.data('exam');
    assert.equal(initial.bankLine, '未导入');
    assert.equal(initial.state, '未运行');
    assert.deepEqual(initial.recent.map(item => item.title), ['第 7 题 · 📚 B?', '第 6 题 · A', '第 5 题 · A', '第 4 题 · A', '第 3 题 · A']);
    assert.equal(initial.recent[0].subtitle, '选项7');
    assert.match(initial.faultHint, /读屏会话被系统停止了/);
    await p.action('exam', 'scan');
    assert.equal(await readFile(join(target, 'bank.json'), 'utf8'), broken);
    await p.restart();
    assert.equal((await p.data('exam')).bankLine, '未导入');
    assert.equal(await readFile(join(target, 'bank.json'), 'utf8'), broken);
    const result = await p.action('exam', 'importPath', form('data.manualPath', source));
    assert.equal(toast(result), '已导入 3 题');
    const recovered = await readJson(join(target, 'bank.json'));
    assert.deepEqual(recovered.items, csvItems);
    assert.equal(await readFile(join(target, 'watch.log'), 'utf8'), recorded);
    await writeFile(join(target, 'watch.log'), recorded + '09:00:09 读屏恢复 fixture\n');
    await p.action('exam', 'scan');
    const afterRecovery = await p.data('exam', data => data.bankLine.includes('recovery.csv') && data.faultHint === '');
    assert.deepEqual(afterRecovery.recent, initial.recent);
    await p.restart();
    const restored = await p.data('exam');
    assert.equal(restored.bankLine, '已导入 3 题（recovery.csv）');
    assert.equal(restored.faultHint, '');
    assert.deepEqual(restored.recent, initial.recent);
    assert.deepEqual(await readJson(join(target, 'bank.json')), recovered);
    assert.equal(await readFile(join(backup, 'bank.json'), 'utf8'), broken);
    await assert.rejects(readFile(target + '.tmp'), { code: 'ENOENT' });
    p.artifacts.upgrade = { backups, brokenBankSha256: sha256(broken), initial, recovered, restored };
    p.artifacts.capabilityBoundary = 'Recent answers and phone fault text are read from private synthetic log fixtures; no answer solving, phone access or watcher execution occurred.';
    await p.finish();
  });

const account = index => ({
  phone: '1900000' + String(index).padStart(4, '0'), jwt: 'fixture-invalid-token-' + index,
  cookie: '', apiKey: 'fixture-api-key-' + index, note: 'fixture account ' + index,
  fixtureMetadata: { id: index, keep: true },
  cache: { credits: index === 3 ? 0 : index * 1100, h5left: 1000, h5limit: 2000, d7left: 3000, d7limit: 10000, days: 12, at: 1, recover7: '' },
});
const removed = (acc, index) => ({
  ...acc, deletedAt: '2026-12-01T00:00:00.000Z', deletedReason: 'fixture deleted',
  creditsAtDelete: index === 1 ? 10000 : 200, recover7At: '2099-12-31 12:00:00',
  checkAt: '2099-12-31T04:15:00.000Z', recovered: false, tries: 0,
  creditsNow: index === 1 ? 10000 : 200, lastCheckAt: '2026-12-01T00:00:00.000Z',
});
const mask = phone => phone.slice(0, 3) + '****' + phone.slice(-4);

test('market shusheng paginates cached synthetic accounts, switches a private synthetic key and persists delete, restore and purge through the original forms',
  { skip: !available(shusheng), timeout: 30_000 }, async t => {
    const accounts = Array.from({ length: 7 }, (_, i) => account(i + 1));
    accounts[6].apiKey = '';
    const trash = [removed(accounts[0], 1), ...Array.from({ length: 5 }, (_, i) => removed(account(102 + i), i + 2))];
    const credentials = 'refs:\n  CUSTOM_DISCOVERY_API_INTERN_AI_API_KEY: fixture-api-key-1\n  UNRELATED_FIXTURE: keep-fixture\n';
    const p = await fixture(t, shusheng, 'shusheng-lifecycle', async pkg => {
      await json(join(accountDir(pkg), 'accounts.json'), { accounts, fixturePool: true });
      await json(join(accountDir(pkg), 'accounts_removed.json'), { accounts: trash, fixtureTrash: true });
      await writeFile(join(accountDir(pkg), '.credentials.yaml'), credentials);
    });
    assert.equal(p.init.registeredSessionEvents, true);
    const directory = accountDir(p.pkg), poolFile = join(directory, 'accounts.json'), trashFile = join(directory, 'accounts_removed.json');
    const initial = await p.data('quota');
    const firstTrash = await p.data('trash');
    assert.equal(initial.pageInfo, '1/2页 · 共7个号 · 回收站6个待恢复');
    assert.deepEqual(initial.accItems.map(item => item.title), accounts.slice(0, 5).map((acc, i) => `${i + 1}. ${mask(acc.phone)}`));
    assert.equal(initial.accItems[0].subtitle, '在用·可用');
    assert.equal(initial.accItems[2].subtitle, '无额度');
    assert.equal(firstTrash.trashInfo, '1/2页 · 共6 个待恢复');
    assert.equal(firstTrash.trashItems[0].subtitle, '已回满，可恢复');
    assert.equal(firstTrash.trashItems[1].subtitle, '12-31 12:00 恢复');
    const quotaView = await p.view('quota'), trashView = await p.view('trash');
    const bindings = Object.fromEntries([...nodes(quotaView.view), ...nodes(trashView.view)]
      .filter(node => node.type === 'form').map(node => [node.submit, nodes(node).find(field => field.type === 'textField').bind]));
    assert.deepEqual(bindings, { switchTo: 'data.switchIdx', del: 'data.delIdx', 'save-token': 'data.token', restore: 'data.restoreIdx', purge: 'data.purgeIdx' });
    const submit = (panel, action, value) => p.action(panel, action, form(bindings[action], value));
    await p.action('quota', 'nextPage');
    const second = await p.data('quota', data => data.pageInfo.startsWith('2/2页'));
    assert.deepEqual(second.accItems.map(item => item.title), accounts.slice(5).map((acc, i) => `${i + 6}. ${mask(acc.phone)}`));
    assert.equal(second.accItems[1].subtitle, '无 API key');
    await p.action('quota', 'nextPage');
    assert.equal((await p.data('quota')).pageInfo, second.pageInfo);
    await p.action('quota', 'prevPage');
    await p.action('trash', 'nextTrash');
    assert.equal((await p.data('trash', data => data.trashInfo.startsWith('2/2页'))).trashItems[0].title, '6. ' + mask(trash[5].phone));
    await p.action('trash', 'prevTrash');
    const unchangedPool = await readFile(poolFile, 'utf8'), unchangedTrash = await readFile(trashFile, 'utf8');
    assert.equal(toast(await submit('quota', 'switchTo', '99')), '没有第 99 个号，填列表上的序号');
    assert.equal(toast(await submit('quota', 'switchTo', '7')), mask(accounts[6].phone) + ' 还没有 API key，先粘 cookie 建一个');
    assert.equal(toast(await submit('quota', 'del', '0')), '请填写列表上的序号');
    assert.equal(toast(await submit('quota', 'del', '99')), '没有第 99 个号');
    assert.equal(toast(await submit('quota', 'save-token', 'fixture-invalid-token')), '没识别到令牌，检查一下粘贴内容');
    assert.equal(toast(await submit('trash', 'restore', '0')), '没有第 0 个，填列表上的序号');
    assert.equal(toast(await submit('trash', 'purge', '99')), '没有第 99 个，填列表上的序号');
    assert.equal(toast(await submit('trash', 'restore', '1')), mask(accounts[0].phone) + ' 已经在账号池里了');
    assert.equal(await readFile(poolFile, 'utf8'), unchangedPool);
    assert.equal(await readFile(trashFile, 'utf8'), unchangedTrash);
    assert.equal(toast(await submit('quota', 'switchTo', '3')), '已切换到 ' + mask(accounts[2].phone));
    const switchedCredentials = credentials.replace('fixture-api-key-1', 'fixture-api-key-3');
    assert.equal(await readFile(join(directory, '.credentials.yaml'), 'utf8'), switchedCredentials);
    const credentialBackups = (await readdir(directory)).filter(file => file.startsWith('.credentials.yaml.bak_'));
    assert.equal(credentialBackups.length, 1);
    assert.equal(await readFile(join(directory, credentialBackups[0]), 'utf8'), credentials);
    const strip = await p.request('feed', { id: 'quota-strip', surface: 'composer.strip', scope: { sessionId: 'offline-education' } });
    assert.match(strip.data.text, /^书生额度 3号 ·余额 0 墨点$/);
    assert.equal(toast(await submit('quota', 'del', '2')), '已移入回收站：' + mask(accounts[1].phone) + '（满额后自动回来）');
    const afterDelete = await readJson(poolFile), afterTrash = await readJson(trashFile);
    assert.deepEqual(afterDelete.accounts, accounts.filter((_, index) => index !== 1));
    assert.equal(afterDelete.fixturePool, true);
    assert.equal(afterTrash.accounts.length, 7);
    const moved = afterTrash.accounts.at(-1);
    for (const [key, value] of Object.entries(accounts[1])) assert.deepEqual(moved[key], value);
    assert.equal(moved.deletedReason, '手动清除');
    assert.equal(moved.creditsAtDelete, accounts[1].cache.credits);
    assert.ok(Number.isFinite(Date.parse(moved.deletedAt)));
    assert.ok(Date.parse(moved.checkAt) > Date.parse(moved.deletedAt));
    const poolBackups = (await readdir(directory)).filter(file => file.startsWith('accounts.json.bak_'));
    assert.equal(poolBackups.length, 1);
    assert.equal(await readFile(join(directory, poolBackups[0]), 'utf8'), unchangedPool);
    await p.action('trash', 'nextTrash');
    const movedPage = await p.data('trash', data => data.trashInfo.startsWith('2/2页') && data.trashItems.length === 2);
    assert.equal(movedPage.trashItems.at(-1).title, '7. ' + mask(accounts[1].phone));
    assert.equal(toast(await submit('trash', 'restore', '7')), '已恢复 ' + mask(accounts[1].phone) + ' 到账号池');
    const restoredPool = await readJson(poolFile);
    assert.deepEqual(restoredPool.accounts.at(-1), accounts[1]);
    assert.equal((await readJson(trashFile)).accounts.length, 6);
    assert.equal(toast(await submit('trash', 'purge', '2')), '已彻底删除 ' + mask(trash[1].phone));
    const finalPool = await readFile(poolFile, 'utf8'), finalTrash = await readFile(trashFile, 'utf8');
    assert.deepEqual((await readJson(trashFile)).accounts, trash.filter((_, index) => index !== 1));
    await p.restart();
    const restored = await p.data('quota');
    assert.equal(restored.pageInfo, '1/2页 · 共7个号 · 回收站5个待恢复');
    assert.equal(restored.accItems.find(item => item.title.endsWith(mask(accounts[2].phone))).subtitle, '在用·无额度');
    assert.equal((await p.data('trash')).trashInfo, '共 5 个待恢复');
    assert.equal(await readFile(poolFile, 'utf8'), finalPool);
    assert.equal(await readFile(trashFile, 'utf8'), finalTrash);
    assert.equal(await readFile(join(directory, '.credentials.yaml'), 'utf8'), switchedCredentials);
    p.artifacts.lifecycle = { initial, firstTrash, second, moved, restoredPool, finalTrash: JSON.parse(finalTrash), credentialBackups, poolBackups, restored };
    p.artifacts.capabilityBoundary = 'All account tokens are deliberately invalid, all keys are private synthetic strings, and all cookies are empty. No balance query, key creation or valid-token save was attempted.';
    await p.finish();
  });

test('market shusheng treats a corrupt private pool as empty, preserves it on rejected forms and rebuilds it by restoring a complete trash record',
  { skip: !available(shusheng), timeout: 15_000 }, async t => {
    const broken = '{"accounts":[';
    const acc = account(201), trashed = removed(acc, 2);
    const p = await fixture(t, shusheng, 'shusheng-corrupt-pool', async pkg => {
      await mkdir(accountDir(pkg), { recursive: true });
      await writeFile(join(accountDir(pkg), 'accounts.json'), broken);
      await json(join(accountDir(pkg), 'accounts_removed.json'), { accounts: [trashed] });
    });
    const directory = accountDir(p.pkg), poolFile = join(directory, 'accounts.json'), trashFile = join(directory, 'accounts_removed.json');
    const initial = await p.data('quota');
    assert.deepEqual(initial.accItems, []);
    assert.equal(initial.pageInfo, '共0个号 · 回收站1个待恢复');
    assert.equal(initial.hint, '一切正常，当前号额度充足');
    assert.equal(toast(await p.action('quota', 'del', form('data.delIdx', '1'))), '没有第 1 个号');
    assert.equal(toast(await p.action('trash', 'restore', form('data.restoreIdx', '0'))), '没有第 0 个，填列表上的序号');
    assert.equal(await readFile(poolFile, 'utf8'), broken);
    await p.restart();
    assert.deepEqual((await p.data('quota')).accItems, []);
    assert.equal(await readFile(poolFile, 'utf8'), broken);
    const trashPanel = await p.data('trash');
    assert.equal(trashPanel.trashItems[0].title, '1. ' + mask(acc.phone));
    assert.equal(toast(await p.action('trash', 'restore', form('data.restoreIdx', '1'))), '已恢复 ' + mask(acc.phone) + ' 到账号池');
    assert.deepEqual(await readJson(poolFile), { accounts: [acc] });
    assert.deepEqual(await readJson(trashFile), { accounts: [] });
    await p.action('quota', 'refresh');
    assert.equal((await p.data('quota', data => data.accItems.length === 1)).pageInfo, '共1个号');
    await p.restart();
    assert.equal((await p.data('quota')).accItems[0].title, '1. ' + mask(acc.phone));
    assert.deepEqual(await readJson(poolFile), { accounts: [acc] });
    p.artifacts.corruptPool = { input: broken, sha256: sha256(broken), originalFallback: initial, recovered: await readJson(poolFile) };
    p.artifacts.originalBehavior = 'Malformed pool JSON is silently shown as an empty healthy pool. A successful restore replaces that malformed fixture; rejected forms leave its bytes intact.';
    await p.finish();
  });

test('market shusheng preserves corrupt private trash on invalid operations and persists a fresh delete and restore through restart',
  { skip: !available(shusheng), timeout: 15_000 }, async t => {
    const broken = '{"accounts":[';
    const acc = account(301);
    const p = await fixture(t, shusheng, 'shusheng-corrupt-trash', async pkg => {
      await json(join(accountDir(pkg), 'accounts.json'), { accounts: [acc] });
      await writeFile(join(accountDir(pkg), 'accounts_removed.json'), broken);
    });
    const directory = accountDir(p.pkg), poolFile = join(directory, 'accounts.json'), trashFile = join(directory, 'accounts_removed.json');
    const initial = await p.data('trash');
    assert.deepEqual(initial.trashItems, []);
    assert.equal(initial.trashInfo, '共 0 个待恢复');
    assert.equal(toast(await p.action('trash', 'purge', form('data.purgeIdx', '1'))), '没有第 1 个，填列表上的序号');
    assert.equal(toast(await p.action('trash', 'restore', form('data.restoreIdx', '1'))), '没有第 1 个，填列表上的序号');
    assert.equal(await readFile(trashFile, 'utf8'), broken);
    assert.equal(toast(await p.action('quota', 'del', form('data.delIdx', '1'))), '已移入回收站：' + mask(acc.phone) + '（满额后自动回来）');
    assert.deepEqual((await readJson(poolFile)).accounts, []);
    const savedTrash = await readJson(trashFile);
    assert.equal(savedTrash.accounts.length, 1);
    assert.equal(savedTrash.accounts[0].phone, acc.phone);
    await p.restart();
    assert.equal((await p.data('quota')).pageInfo, '共0个号 · 回收站1个待恢复');
    assert.equal((await p.data('trash')).trashItems[0].title, '1. ' + mask(acc.phone));
    assert.equal(toast(await p.action('trash', 'restore', form('data.restoreIdx', '1'))), '已恢复 ' + mask(acc.phone) + ' 到账号池');
    assert.deepEqual(await readJson(poolFile), { accounts: [acc] });
    assert.deepEqual(await readJson(trashFile), { accounts: [] });
    await p.restart();
    assert.equal((await p.data('quota')).accItems[0].title, '1. ' + mask(acc.phone));
    assert.deepEqual((await p.data('trash')).trashItems, []);
    p.artifacts.corruptTrash = { input: broken, sha256: sha256(broken), originalFallback: initial, savedTrash };
    p.artifacts.originalBehavior = 'Malformed trash JSON is silently read as empty. A subsequent delete replaces it with only the newly moved record; the original package does not retain a corrupt-trash backup.';
    await p.finish();
  });

test('market ddj renders original research tools and bounded file cards, recovers from corrupt project files and restores the persisted private workspace',
  { skip: !available(ddj), timeout: 25_000 }, async t => {
    const p = await fixture(t, ddj, 'ddj-research');
    const hostContext = { sessionId: '', workspace: { key: 'education-ddj-research', label: 'Study Research' } };
    await p.request('status', { hostContext });
    const registryPath = join(p.home, 'storages', 'workspace.json');
    const registry = await readJson(registryPath);
    const workspace = registry.tables.workspaces[registry.global.workspaceIds[0]].path;
    assert.equal(dirname(dirname(workspace)), dirname(p.workspace));
    const project = join(workspace, '工程文件');
    const manuscript = join(workspace, '结果文件', 'manuscript');
    await mkdir(join(manuscript, 'chapter'), { recursive: true });
    for (let index = 0; index < 63; index += 1) {
      await writeFile(join(manuscript, 'file-' + String(index).padStart(3, '0') + (index === 1 ? '.pdf' : '.txt')), index === 0 ? '' : index === 1 ? 'f'.repeat(1024) : 'fixture content ' + index);
    }
    await writeFile(join(manuscript, '.hidden-fixture'), 'hidden');
    const steps = Array.from({ length: 15 }, (_, i) => ({ id: 'step-' + (i + 1), label: 'Step ' + (i + 1), status: i < 5 ? 'done' : i === 7 ? 'active' : i === 9 ? 'failed' : 'todo', module: 'fixture' }));
    const pipeline = { project: 'Study Research Fixture', scenario: 'offline learning summary', current_step: 'step-8', steps };
    await json(join(project, '00_pipeline_state.json'), pipeline);
    await json(join(project, '.ddj_conclusions.json'), { conclusions: [{ status: 'supported' }, { status: 'supported' }, { status: 'pending' }] });
    await json(join(project, 'citation_verification.json'), { counts: { conflict: 1, not_found: 2, needs_review: 3 } });
    const dashboard = await p.view('dashboard');
    assert.deepEqual(nodes(dashboard.view).filter(node => node.type === 'metric').map(node => node.value), ['5/15', '3', '6']);
    assert.equal(nodes(dashboard.view).find(node => node.type === 'progress').value, 33);
    assert.equal(nodes(dashboard.view).find(node => node.type === 'steps').items.length, 12);
    const rendered = await p.tool('ddj_go_dashboard');
    assert.equal(rendered.text, 'Study Research Fixture：管线 5/15（33%），当前 Step 8；结论 3，引用问题 6。');
    assert.deepEqual(Object.keys(rendered).sort(), ['meta', 'text']);
    assert.equal(nodes(rendered.meta['dsh-go/view']).find(node => node.type === 'steps').items.length, 12);
    assert.equal(nodes(rendered.meta['dsh-go/view']).find(node => node.type === 'steps').items[9].status, 'todo');
    const files = await p.view('files');
    const rows = nodes(files.view).find(node => node.type === 'list').items;
    assert.equal(rows.length, 60);
    assert.equal(rows[0].title, 'chapter');
    assert.ok(rows.every(row => !row.title.startsWith('.')));
    const fileTool = await p.tool('ddj_go_files');
    assert.equal(fileTool.text, '手稿：60 项，路径 结果文件/manuscript');
    const cardRows = nodes(fileTool.meta['dsh-go/view']).find(node => node.type === 'list').items;
    assert.equal(cardRows.length, 20);
    assert.equal(cardRows[1].subtitle, '—');
    assert.equal(cardRows[2].subtitle, '1.0 KB');
    assert.equal(cardRows[2].icon, 'document');
    for (const [path, expected] of [
      ['../outside-fixture', '路径不在工作区'], ['结果文件/manuscript/missing', '目录不存在'], ['结果文件/manuscript/file-000.txt', '不是目录'],
    ]) assert.equal(toast(await p.action('files', 'enter', { path })), expected);
    assert.deepEqual((await p.view('files')).view, files.view);
    assert.equal((await p.tool('ddj_go_files', { path: '../outside-fixture' })).text, '手稿：0 项，路径 ../outside-fixture');
    await p.action('files', rows[0].action.id, rows[0].action.args);
    assert.ok(nodes((await p.view('files')).view).some(node => node.text === '这个目录里还没有文件。'));
    assert.equal((await p.tool('ddj_go_files', { path: '结果文件/manuscript/chapter' })).text, '手稿：0 项，路径 结果文件/manuscript/chapter');
    await p.action('files', 'root:documents');
    assert.ok(nodes((await p.view('files')).view).some(node => node.text === '这个目录不可读。'));
    assert.equal((await p.tool('ddj_go_files', { root: 'documents' })).text, '手稿文书：0 项，路径 手稿文书');
    await mkdir(join(workspace, '手稿文书'));
    await p.action('files', 'refresh');
    assert.ok(nodes((await p.view('files')).view).some(node => node.text === '这个目录里还没有文件。'));
    const corruptFiles = { '00_pipeline_state.json': '{"steps":[', '.ddj_conclusions.json': '{"conclusions":[', 'citation_verification.json': '{"counts":' };
    for (const [file, content] of Object.entries(corruptFiles)) await writeFile(join(project, file), content);
    await p.action('dashboard', 'refresh');
    const broken = await p.view('dashboard');
    assert.deepEqual(nodes(broken.view).filter(node => node.type === 'metric').map(node => node.value), ['0/0', '0', '0']);
    const emptyTool = await p.tool('ddj_go_dashboard');
    assert.equal(emptyTool.text, basename(workspace) + '：管线 0/0（0%），当前 无；结论 0，引用问题 0。');
    for (const [file, content] of Object.entries(corruptFiles)) assert.equal(await readFile(join(project, file), 'utf8'), content);
    const recoveredPipeline = { ...pipeline, current_step: 'step-11', steps: steps.map((step, i) => ({ ...step, status: i < 10 ? 'done' : i === 10 ? 'current' : 'todo' })) };
    await json(join(project, '00_pipeline_state.json'), recoveredPipeline);
    await json(join(project, '.ddj_conclusions.json'), { conclusions: [{ status: 'supported' }] });
    await json(join(project, 'citation_verification.json'), { counts: {} });
    await p.action('dashboard', 'refresh');
    const recoveredView = await p.view('dashboard');
    assert.deepEqual(nodes(recoveredView.view).filter(node => node.type === 'metric').map(node => node.value), ['10/15', '1', '0']);
    const recoveredTool = await p.tool('ddj_go_dashboard');
    assert.equal(recoveredTool.text, 'Study Research Fixture：管线 10/15（67%），当前 Step 11；结论 1，引用问题 0。');
    const persisted = await originalHashes(workspace);
    await p.restart();
    await p.request('status', { hostContext });
    const restoredRegistry = await readJson(registryPath);
    assert.equal(restoredRegistry.tables.workspaces[restoredRegistry.global.workspaceIds[0]].path, workspace);
    assert.deepEqual((await p.view('dashboard')).view, recoveredView.view);
    assert.deepEqual(await p.tool('ddj_go_dashboard'), recoveredTool);
    assert.deepEqual(await p.tool('ddj_go_files'), fileTool);
    assert.deepEqual(await originalHashes(workspace), persisted);
    p.artifacts.research = { workspace, rendered, fileTool, originalRows: rows.length, cardRows: cardRows.length, corruptFiles, originalFallback: emptyTool, recoveredTool, persisted };
    p.artifacts.capabilityBoundary = 'The original package is a read-only research/file projection, not a quiz or course state writer. Research state was supplied only as private synthetic workspace files; no Web backend, download or WPS integration was called.';
    await p.finish();
  });
