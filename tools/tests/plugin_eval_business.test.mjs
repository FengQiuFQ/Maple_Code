import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const evalPack = ['dsh-eval-pack-0.2.14.tgz', 'sha512-gDONPowA9kKOie0edo+kuWt4Uu6ULveBN/OsAfuQv36rpzOq4/3MFx1vJkiWaPyaThe9weYjdjkKa5OacHB13Q=='];
const repair = ['dsh-param-repair-1.0.15.tgz', 'sha512-vmOrZO4HSweYfdH/Bxxfh8CROAdw/VMjwzz+QImPJ+cjsY81awCm6zYI9zOBKSJZX/sQvjisdsdz/npR2K6NAQ=='];
const spc = ['dsh-spc-gbt-adapter-0.2.23.tgz', 'sha512-RAlLTwPOt26xIzZ0WD80D7dJrgPIuPR5wNDZT1JLKJC7QJrJtLoDoM2+3n5xySNPGN/yTB3pLjf76izObtOV4Q=='];
const names = p => p.init.tools.map(tool => tool.function.name).sort();
const stableReport = text => text.replace(/^- 检查时间：.+$/m, '- 检查时间：<timestamp>');

async function tool(p, transcript, name, args = {}) {
  try {
    const result = await p.tool(name, args);
    transcript.push({ op: 'tool', name, arguments: args, result });
    return result.text;
  } catch (error) {
    transcript.push({ op: 'tool', name, arguments: args, error: error.message });
    throw error;
  }
}

async function command(p, transcript, args) {
  try {
    const result = await p.request('command', { name: 'translate', args, sessionId: 'offline-business' });
    transcript.push({ op: 'command', name: 'translate', args, result });
    return result.text;
  } catch (error) {
    transcript.push({ op: 'command', name: 'translate', args, error: error.message });
    throw error;
  }
}

async function finish(p, spec, original, transcript, initial, restarts) {
  await p.close();
  for (const [file, hash] of Object.entries(original)) assert.equal(sha256(await readFile(join(p.pkg, file))), hash, file);
  if (!process.env.MAPLE_EVAL41_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_EVAL41_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_EVAL41_EVIDENCE_DIR, spec[0].replace('.tgz', '.json')), JSON.stringify({
    archive: spec[0], sri: spec[1], verified: true, originalPackageFilesUnchanged: true,
    originalFiles: original, initial, restarts, transcript,
  }, null, 2) + '\n');
}

test('market standalone eval pack grades the shipped run, keeps JSON ordering semantics and rejects invalid pass-at-k after restart',
  { skip: !available(evalPack), timeout: 15_000 }, async t => {
    const transcript = [];
    let original;
    const first = await open(t, evalPack, async pkg => { original = await originalHashes(pkg); }, [], { offlineImports: true });
    assert.deepEqual(names(first), ['eval_grade', 'eval_pack_lint', 'eval_pass_at_k', 'eval_summary']);
    const root = join(first.pkg, 'samples', 'quickstart');
    const pack = JSON.parse(await readFile(join(root, 'input', 'pack.json')));
    const run = JSON.parse(await readFile(join(root, 'input', 'run.json')));
    const expected = JSON.parse(await readFile(join(root, 'expected', 'result.json')));
    assert.equal(await tool(first, transcript, 'eval_pack_lint', { pack }), 'pack ok=true');
    const results = [];
    for (const task of pack.tasks) {
      const fixture = JSON.parse(await readFile(join(root, 'input', 'cases', task.id + '.json')));
      const actual = run.results.find(result => result.id === task.id).actual;
      const pass = expected.grades.find(grade => grade.id === task.id).pass;
      assert.equal(await tool(first, transcript, 'eval_grade', { actual, expected: fixture.expected }), 'grade ' + (pass ? 'pass' : 'fail'));
      results.push({ id: task.id, actual, expected: fixture.expected });
    }
    assert.equal(await tool(first, transcript, 'eval_summary', { results }), 'summary 2/3');
    assert.equal(await tool(first, transcript, 'eval_pass_at_k', { k: 1, tasks: run.sampling }), 'pass@1 mean 0.633333');
    assert.equal(await tool(first, transcript, 'eval_pass_at_k', { k: 3, tasks: run.sampling }), 'pass@3 mean 0.9');
    assert.equal(await tool(first, transcript, 'eval_grade', {
      actual: { z: [{ beta: 2, alpha: 1 }], a: null }, expected: { a: null, z: [{ alpha: 1, beta: 2 }] },
    }), 'grade pass');
    assert.equal(await tool(first, transcript, 'eval_grade', { actual: [1, 2], expected: [2, 1] }), 'grade fail');
    assert.equal(await tool(first, transcript, 'eval_grade', { actual: 1, expected: '1' }), 'grade fail');
    assert.equal(await tool(first, transcript, 'eval_pack_lint', {
      pack: { name: 'offline-duplicate', version: '1', tasks: [{ id: 'a' }, { id: ' a ' }] },
    }), 'pack ok=false');
    assert.equal(await tool(first, transcript, 'eval_pack_lint', { pack: {} }), 'pack ok=false');
    assert.equal(await tool(first, transcript, 'eval_summary', { results: [] }), 'summary 0/0');
    for (const [args, code] of [
      [{ k: 1, tasks: [{ task_id: 'x', samples: 0, correct: 0 }] }, 'E_EVAL_SAMPLES'],
      [{ k: 1, tasks: [{ task_id: 'x', samples: 2, correct: 3 }] }, 'E_EVAL_CORRECT'],
      [{ k: 3, tasks: [{ task_id: 'x', samples: 2, correct: 1 }] }, 'E_EVAL_K'],
      [{ k: 1.5, tasks: [{ task_id: 'x', samples: 2, correct: 1 }] }, 'E_EVAL_K'],
      [{ k: 1, tasks: [{ task_id: 'x', samples: 100_001, correct: 1 }] }, 'E_EVAL_TOO_LARGE'],
    ]) await assert.rejects(tool(first, transcript, 'eval_pass_at_k', args), new RegExp(code));
    await first.close();
    const second = await first.restart();
    assert.deepEqual(names(second), names(first));
    assert.equal(await tool(second, transcript, 'eval_summary', { results }), 'summary 2/3');
    assert.equal(await tool(second, transcript, 'eval_pass_at_k', { k: 3, tasks: run.sampling }), 'pass@3 mean 0.9');
    await assert.rejects(tool(second, transcript, 'eval_pass_at_k', { k: 0, tasks: run.sampling }), /E_EVAL_K/);
    await finish(second, evalPack, original, transcript, first.init, 1);
  });

test('market param repair closes real broken JSON without inventing fields and restores vendor commands after restart',
  { skip: !available(repair), timeout: 15_000 }, async t => {
    const transcript = [];
    let original;
    const first = await open(t, repair, async pkg => { original = await originalHashes(pkg); }, [], { offlineImports: true });
    assert.deepEqual(names(first), ['fix_json']);
    assert.deepEqual(first.init.commands.map(command => command.name), ['translate']);
    const schema = { type: 'object', properties: {
      name: { type: 'string' }, scores: { type: 'array', items: { type: 'number' } }, ready: { type: 'boolean' },
    }, required: ['name', 'scores', 'ready'], additionalProperties: false };
    const broken = '{"name":"离线杉木","scores":[1,2,],"ready":true';
    const fixed = await tool(first, transcript, 'fix_json', { text: '```json\n' + broken + '\n```', schema });
    assert.match(fixed, /strategies: .*trailingComma.*truncationClosure/);
    assert.deepEqual(JSON.parse(fixed.slice(fixed.indexOf('\n') + 1)), { name: '离线杉木', scores: [1, 2], ready: true });
    const nullable = { type: 'object', properties: { name: { type: 'string' }, memo: { oneOf: [{ type: 'string' }, { type: 'null' }] } },
      required: ['name', 'memo'], additionalProperties: false };
    const completed = await tool(first, transcript, 'fix_json', { text: '{"name":"离线杉木"}', schema: nullable });
    assert.match(completed, /fieldCompletion/);
    assert.deepEqual(JSON.parse(completed.slice(completed.indexOf('\n') + 1)), { name: '离线杉木', memo: null });
    assert.match(await tool(first, transcript, 'fix_json', {
      text: '{"name":"离线杉木"}', schema: { ...nullable, properties: { name: { type: 'string' }, memo: { type: 'string' } } },
    }), /^fix_json failed \(SCHEMA_VIOLATION\):/);
    assert.match(await tool(first, transcript, 'fix_json', { text: 'ordinary text' }), /^fix_json failed \(NOT_JSON_TEXT\):/);
    assert.match(await tool(first, transcript, 'fix_json', { text: '{"name":"x"}', schema: { type: 'object', minProperties: 1 } }), /^fix_json failed \(INVALID_SCHEMA\):/);
    assert.match(await tool(first, transcript, 'fix_json', { text: '{"n":1,}', strategies: {
      escapeRepair: false, trailingComma: false, truncationClosure: false, fieldCompletion: false,
    } }), /^fix_json failed \(UNREPAIRABLE\):/);
    const vendors = await command(first, transcript, 'vendors');
    assert.equal(vendors.split('\n').length, 11);
    assert.equal((await command(first, transcript, 'params')).split('\n').length, 13);
    const mapping = await command(first, transcript, 'openai google max_tokens');
    assert.equal(mapping, 'openai (OpenAI) → google (Google Gemini):\n  max_tokens: max_tokens → generationConfig.maxOutputTokens');
    await assert.rejects(command(first, transcript, 'missing-vendor openai'), /unknown vendor "missing-vendor"/);
    await assert.rejects(command(first, transcript, 'openai google missing-param'), /unknown parameter "missing-param"/);
    await first.close();
    const second = await first.restart();
    assert.equal(await command(second, transcript, 'vendors'), vendors);
    assert.equal(await command(second, transcript, 'openai google max_tokens'), mapping);
    assert.equal(await tool(second, transcript, 'fix_json', { text: '```json\n' + broken + '\n```', schema }), fixed);
    assert.match(await tool(second, transcript, 'fix_json', { text: 'ordinary text' }), /^fix_json failed \(NOT_JSON_TEXT\):/);
    await finish(second, repair, original, transcript, first.init, 1);
  });

test('market standalone SPC checks Xbar and R-chart branches plus Cp/Cpk, keeps material untouched and replays after restart',
  { skip: !available(spc), timeout: 15_000 }, async t => {
    const transcript = [];
    let original;
    const first = await open(t, spc, async pkg => { original = await originalHashes(pkg); }, [], { offlineImports: true });
    assert.deepEqual(names(first), ['spc_gbt_adapter']);
    const row = { chartNo: 'SYN-XBAR', characteristic: '离线样例外径', chartType: 'Xbar-R', sampleSize: '5',
      mean: '10', range: '0.5', stdDev: '0.2', centerLine: '10', ucl: '10.2885', lcl: '9.7115',
      usl: '11.2', lsl: '8.8', cp: '2', cpk: '2' };
    const material = { productNo: 'SYN-41', processName: '本地样例', rows: [
      { 控制图编号: 'SYN-CN', 特性名称: '离线样例外径', 控制图类型: 'Xbar-R', 子组大小: '5',
        均值: '10', 极差: '0.5', 标准差: '0.2', 中心线: '10', 上控制限: '10.2885', 下控制限: '9.7115',
        上规格限: '11.2', 下规格限: '8.8', Cp: '2', Cpk: '2' },
      { ...row, chartNo: 'SYN-R', chartType: 'R', centerLine: '0.5', ucl: '1.057', lcl: '0' },
      { ...row, chartNo: 'SYN-BAD', ucl: '10.9', lcl: '9.1', cp: '3', cpk: '4' },
      // The original checker reports Cp first and continues to the next row.
      { ...row, chartNo: 'SYN-BAD-CPK', cpk: '4' },
    ] };
    const file = join(first.pkg, 'offline-spc-material.json');
    const raw = JSON.stringify(material, null, 2) + '\n';
    await writeFile(file, raw);
    const result = await tool(first, transcript, 'spc_gbt_adapter', { file });
    assert.match(result, /统计：错误 0 · 提示 3 · 参考 0/);
    assert.equal([...result.matchAll(/^- `SP-002`/gm)].length, 1);
    assert.equal([...result.matchAll(/^- `SP-004`/gm)].length, 2);
    assert.match(result, /`SP-002` \[第3行/);
    assert.match(result, /第 3 行 Cp 填报 3.*应为 2/);
    assert.match(result, /第 4 行 Cpk 填报 4.*应为 2/);
    assert.doesNotMatch(result, /^- `SP-00\d` \[第[12]行/gm);
    assert.match(result, /`SP-005`：/);
    const selected = await tool(first, transcript, 'spc_gbt_adapter', { file, only: ['SP-004'] });
    assert.match(selected, /统计：错误 0 · 提示 2 · 参考 0/);
    assert.doesNotMatch(selected, /^- `SP-002` \[/m);
    const corrected = await tool(first, transcript, 'spc_gbt_adapter', { material: JSON.stringify({ ...material, rows: [row] }) });
    assert.match(corrected, /统计：错误 0 · 提示 0 · 参考 0/);
    await assert.rejects(tool(first, transcript, 'spc_gbt_adapter'), /必须提供 file 或 material/);
    await assert.rejects(tool(first, transcript, 'spc_gbt_adapter', { material: '{"rows":[]}' }), /rows 为空列表/);
    await assert.rejects(tool(first, transcript, 'spc_gbt_adapter', { file, rulesFile: 'missing-rules.yaml' }), /规则库文件未找到/);
    assert.equal(await readFile(file, 'utf8'), raw);
    await first.close();
    const second = await first.restart();
    assert.equal(stableReport(await tool(second, transcript, 'spc_gbt_adapter', { file })), stableReport(result));
    assert.equal(await readFile(file, 'utf8'), raw);
    await assert.rejects(tool(second, transcript, 'spc_gbt_adapter', { material: '{"rows":[]}' }), /rows 为空列表/);
    await finish(second, spc, original, transcript, first.init, 1);
  });
