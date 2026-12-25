import assert from 'node:assert/strict';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const collection = ['dsh-ar-collection-0.2.13.tgz',
  'sha512-oreMuRiRq6wQfQzEcKL3sA4Hcxgm/IdmXV41z/tYzOIBuSX8xfs4kkxUDopE/U5BDVl3ZhmoS0RjpQnSysu9hQ=='];
const demurrage = ['dsh-demurrage-ledger-0.2.23.tgz',
  'sha512-BY0LRmYxvstJ+BpnKaGjx3qSz0qQKUF0wwP5GmmbiBlTn/1pph8fWuJ0cQwGIx4+UR/kFjab5/gGzmRLr+e7zQ=='];
const stance = ['dsh-contract-stance-0.2.23.tgz',
  'sha512-Ic663rZLz523Uiv8KzXbrEqtL7jpUfzL7H/B22XQCAl9GMdTNg/TtqHfl1Xc/JXXz0sHaHIBxWD05U+GeptoPQ=='];
const catalogPath = new URL('../../app/src/main/assets/plugin_dependencies.json', import.meta.url);
const stableReport = text => text.replace(/^- 检查时间：.*$/m, '- 检查时间：<clock>');

async function fixture(t, spec, tools, name) {
  const catalog = await readFile(catalogPath);
  const transcript = [], artifacts = {};
  let originals, active, hostCloseChecks = 0, verified = false;
  t.after(async () => {
    const directory = process.env.MAPLE_LEDGER_EVIDENCE_DIR;
    if (!directory) return;
    await mkdir(directory, { recursive: true });
    await writeFile(join(directory, name + '.json'), JSON.stringify({
      package: spec, originalFileCount: Object.keys(originals ?? {}).length, originalHashes: originals,
      dependencyCatalog: { pins: JSON.parse(catalog).length, sha256: sha256(catalog) },
      offlineImports: true, hostCloseChecks, verified, artifacts, transcript,
    }, null, 2) + '\n');
    await writeFile(join(directory, name + '.jsonl'), transcript.map(entry => JSON.stringify(entry)).join('\n') + '\n');
  });
  const first = await open(t, spec, async pkg => {
    originals = await originalHashes(pkg);
    const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
    assert.deepEqual(manifest.dependencies ?? {}, {});
    assert.deepEqual(manifest.optionalDependencies ?? {}, {});
  }, [], { offlineImports: true });
  active = first;
  const registry = init => {
    assert.deepEqual(init.tools.map(tool => tool.function.name).sort(), [...tools].sort());
    assert.deepEqual(init.commands, []);
    assert.deepEqual(init.issues, []);
  };
  registry(first.init);
  transcript.push({ op: 'init', result: first.init });
  return {
    ...first,
    artifacts,
    async tool(name, args) {
      const params = { name, arguments: args, sessionId: 'offline-business' };
      try {
        const result = await active.request('tool', params);
        transcript.push({ op: 'tool', params: structuredClone(params), result });
        assert.equal(result.isError, undefined);
        return result;
      } catch (error) {
        transcript.push({ op: 'tool', params: structuredClone(params), error: error.message });
        throw error;
      }
    },
    async restart() {
      await active.close();
      hostCloseChecks += 1;
      active = await active.restart();
      registry(active.init);
      assert.deepEqual(active.init.tools, first.init.tools);
      assert.deepEqual(active.init.config, first.init.config);
      transcript.push({ op: 'restart', result: active.init });
    },
    async finish() {
      await active.close();
      hostCloseChecks += 1;
      for (const [file, digest] of Object.entries(originals)) {
        assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
      }
      assert.equal(sha256(await readFile(catalogPath)), sha256(catalog));
      verified = true;
    },
  };
}

function report(result, plugin, expected, skipped = [], severity = 'warn') {
  const text = result.text;
  assert.match(text, new RegExp('^# ' + plugin + ' 检查结果$', 'm'));
  const [differences, notExecuted] = text.split('\n## 未执行的检查\n');
  assert.ok(notExecuted);
  assert.deepEqual([...differences.matchAll(/^- `([A-Z]+-\d+)`/gm)].map(match => match[1]), expected);
  assert.deepEqual([...notExecuted.matchAll(/^- `([A-Z]+-\d+)`/gm)].map(match => match[1]), skipped);
  assert.ok(text.includes(`- 统计：错误 0 · 提示 ${severity === 'warn' ? expected.length : 0} · 参考 ${severity === 'info' ? expected.length : 0}`));
  if (skipped.length === 0) assert.match(text, /规则集声明的全部检查项均已执行。/);
  if (expected.length === 0) assert.match(text, /本次执行的检查项未产生差异条目。/);
  assert.doesNotMatch(text, /## 材料解析提示/);
  return stableReport(text);
}

test('market collection plans all three ladder stages, writes real letters and settled CSV rows, and retains files on restart',
  { skip: !available(collection), timeout: 30_000 }, async t => {
    const p = await fixture(t, collection, ['collection_plan', 'collection_letters', 'collection_export'], 'collection');
    const path = join(p.pkg, 'round41-collection.csv');
    const input = [
      'customer,invoice_no,due_date,amount_cents,paid_cents,contact_email',
      '"North, Example",N-30,2026-05-31,15000,2500,north@example.invalid',
      '"North, Example",N-07,2026-06-23,2000,0,north@example.invalid',
      '"North, Example",N-paid,2026-06-01,3000,3000,north@example.invalid',
      'Central,C-15,2026-06-15,8000,500,central@example.invalid',
      'South,S-07,2026-06-23,2500,0,south@example.invalid',
      'Tiny,T-30,2026-05-31,499,0,tiny@example.invalid',
      'Current,R-06,2026-06-24,100000,0,current@example.invalid',
      'Settled,P-01,2026-06-01,6000,6000,paid@example.invalid',
      '',
    ].join('\n');
    await writeFile(path, input);
    const args = { path, as_of: '2026-06-30', days: [7, 15, 30], min_amount_cents: 1000, include_settled: true };
    const expectedPlan = 'collection plan 2026-06-30: 3 customer(s) / 4 invoice(s), 245.00; remind 1 / notice 1 / escalate 1';
    const base = join(p.home, 'dsh-ar-collection');
    const target = join(base, 'exports', 'round41.csv');
    const expectedCsv = [
      '客户,票号,到期日,金额,阶梯,动作日期',
      '"North, Example",N-30,2026-05-31,125.00,升级,2026-07-07',
      '"North, Example",N-07,2026-06-23,20.00,提醒,2026-07-08',
      '"North, Example",N-paid,2026-06-01,0.00,已结清,',
      'Central,C-15,2026-06-15,75.00,催告,2026-07-15',
      'South,S-07,2026-06-23,25.00,提醒,2026-07-08',
      'Settled,P-01,2026-06-01,0.00,已结清,',
      '',
    ].join('\n');
    const run = async () => {
      assert.equal((await p.tool('collection_plan', args)).text, expectedPlan);
      assert.equal((await p.tool('collection_letters', { ...args, filename_prefix: 'round41' })).text,
        `wrote 3 collection letter draft(s), 245.00 -> ${join(base, 'letters', 'round41-01.txt')}`);
      assert.equal((await p.tool('collection_export', { ...args, filename: 'round41.csv' })).text,
        `collection CSV 6 row(s) -> ${target} (sha256 ${sha256(expectedCsv).slice(0, 12)}...)`);
      assert.equal(await readFile(target, 'utf8'), expectedCsv);
    };
    await run();
    const letters = [];
    for (const [index, customer, amount, stage, deadline, details] of [
      [1, 'North, Example', '145.00', '升级', '2026-07-03', ['N-30 | 2026-05-31 | 30 | 125.00', 'N-07 | 2026-06-23 | 7 | 20.00']],
      [2, 'Central', '75.00', '催告', '2026-07-07', ['C-15 | 2026-06-15 | 15 | 75.00']],
      [3, 'South', '25.00', '提醒', '2026-07-10', ['S-07 | 2026-06-23 | 7 | 25.00']],
    ]) {
      const filename = `round41-${String(index).padStart(2, '0')}.txt`;
      const content = await readFile(join(base, 'letters', filename), 'utf8');
      for (const line of [`致：${customer}`, `应催金额人民币 ${amount} 元`, `当前处于「${stage}」阶段`, `请于 ${deadline} 前付清`, ...details]) {
        assert.ok(content.includes(line), line);
      }
      assert.doesNotMatch(content, /N-paid|P-01|T-30|R-06/);
      letters.push({ filename, content, sha256: sha256(content) });
    }
    assert.deepEqual((await readdir(join(base, 'letters'))).sort(), letters.map(letter => letter.filename));
    p.artifacts.input = { content: input, sha256: sha256(input) };
    p.artifacts.fullPlan = { csv: expectedCsv, csvSha256: sha256(expectedCsv), letters };
    await p.restart();
    // Check persisted bytes before invoking any generator in the new host.
    assert.equal(await readFile(target, 'utf8'), expectedCsv);
    for (const letter of letters) assert.equal(await readFile(join(base, 'letters', letter.filename), 'utf8'), letter.content);
    await run();
    for (const letter of letters) assert.equal(await readFile(join(base, 'letters', letter.filename), 'utf8'), letter.content);
    const keep = join(base, 'letters', 'operator-note.txt');
    await writeFile(keep, 'Synthetic independent note\n');
    assert.equal((await p.tool('collection_letters', { ...args, min_amount_cents: 10000, filename_prefix: 'round41' })).text,
      `wrote 1 collection letter draft(s), 145.00 -> ${join(base, 'letters', 'round41-01.txt')}`);
    assert.deepEqual((await readdir(join(base, 'letters'))).sort(), ['operator-note.txt', 'round41-01.txt']);
    assert.equal(await readFile(keep, 'utf8'), 'Synthetic independent note\n');
    assert.equal(await readFile(join(base, 'letters', 'round41-01.txt'), 'utf8'), letters[0].content);
    assert.equal(sha256(await readFile(path)), sha256(input));
    p.artifacts.afterRecipientFilter = await readdir(join(base, 'letters'));
    await p.finish();
  });

test('market demurrage checks complete rows, zero-clamps free days, calculates fractional days and repeats exact business differences after restart',
  { skip: !available(demurrage), timeout: 30_000 }, async t => {
    const p = await fixture(t, demurrage, ['demurrage_ledger'], 'demurrage');
    const input = { carrier: 'Round41 Synthetic Carrier', rows: [
      { containerNo: 'MCLU4100001', blNo: 'BL41-01', startAt: '2026-06-01', returnAt: '2026-06-15', freeDays: '7', overdueDays: '7', rate: '12.50', amount: '87.50', currency: 'USD', note: '已核对账期' },
      { containerNo: 'MCLU4100002', blNo: 'BL41-02', startAt: '2026-06-10', returnAt: '2026-06-15', freeDays: '7', overdueDays: '0', rate: '12.50', amount: '0', currency: 'CNY', note: '免箱期内还箱' },
      { containerNo: 'MCLU4100003', blNo: 'BL41-03', startAt: '2026-06-01 12:00', returnAt: '2026-06-10 00:00', freeDays: '7', overdueDays: '1.5', rate: '20', amount: '30', currency: 'EUR', note: '按起止时刻核对' },
    ] };
    const cases = [
      ['valid-complete', null, null, [], null],
      ['amount-within-tolerance', 'amount', '87.509', [], null],
      ['derived-days', 'returnAt', '2026-06-16', ['DL-003'], /填报 7[\s\S]*应为 8 天/],
      ['amount-product', 'amount', '87.52', ['DL-004'], /填报 87\.52，而 7 × 12\.5 = 87\.5/],
      ['currency-format', 'currency', 'usd', ['DL-005'], /「usd」不符合配置的形式/],
      ['duplicate-container', 'containerNo', 'MCLU4100002', ['DL-006'], /第 2 行[\s\S]*与第 1 行重复/],
      ['template-note', 'note', 'TBD', ['DL-007'], /「note」中残留占位符「TBD」/],
    ];
    const run = async () => {
      const results = {};
      for (const [name, field, value, expected, message] of cases) {
        const material = structuredClone(input);
        if (field) material.rows[0][field] = value;
        const result = await p.tool('demurrage_ledger', { material: JSON.stringify(material) });
        results[name] = report(result, 'dsh-demurrage-ledger', expected);
        if (message) assert.match(result.text, message);
      }
      return results;
    };
    p.artifacts.input = input;
    const before = await run();
    await p.restart();
    assert.deepEqual(await run(), before);
    p.artifacts.normalizedReports = before;
    await p.finish();
  });

test('market contract stance retains default vocabulary skips, applies explicit institution vocabularies and repeats conditional findings after restart',
  { skip: !available(stance), timeout: 30_000 }, async t => {
    const p = await fixture(t, stance, ['contract_stance'], 'stance');
    const input = { contractName: 'Round41 Synthetic Supply', party: 'Synthetic Buyer', clauses: [
      { clauseNo: '1.1', topic: '付款', text: '验收完成后十个工作日内支付合同价款。', stance: '修改后接受', riskLevel: '高', mustHave: '是', fallback: '收到合格发票后三十日内支付。', owner: '采购组', note: '已核对谈判稿' },
      { clauseNo: '1.2', topic: '交付', text: '供方应于约定交付日将货物送达指定地点。', stance: '接受', riskLevel: '低', mustHave: '否', fallback: '', owner: '', note: '按约定交付' },
    ] };
    const originalRules = await readFile(join(p.pkg, 'rules', 'contract-stance.yaml'), 'utf8');
    assert.equal([...originalRules.matchAll(/values: \[\]/g)].length, 2);
    const configuredRules = originalRules.replace(/(field: stance\s+values:) \[\]/, '$1 ["接受","修改后接受","不接受"]')
      .replace(/(field: riskLevel\s+values:) \[\]/, '$1 ["低","中","高"]');
    assert.doesNotMatch(configuredRules, /values: \[\]/);
    const rulesFile = join(p.pkg, 'round41-institution-rules.yaml');
    await writeFile(rulesFile, configuredRules);
    const cases = [
      ['configured-valid', null, null, [], 'warn', null],
      ['stance-vocabulary', 'stance', '待议', ['CS-002'], 'info', /「stance」的值为「待议」/],
      ['risk-vocabulary', 'riskLevel', '未定', ['CS-003'], 'info', /「riskLevel」的值为「未定」/],
      ['must-have-fallback', 'fallback', '', ['CS-004'], 'warn', /「mustHave」为「是」，但缺 fallback/],
      ['clause-uniqueness', 'clauseNo', '1.2', ['CS-005'], 'warn', /第 2 行[\s\S]*与第 1 行重复/],
      ['unreplaced-text', 'text', '货物应于 TBD 交付。', ['CS-007'], 'warn', /「text」中残留占位符「TBD」/],
    ];
    const run = async () => {
      const result = await p.tool('contract_stance', { material: JSON.stringify(input) });
      const results = { defaults: report(result, 'dsh-contract-stance', [], ['CS-002', 'CS-003']) };
      assert.match(result.text, /规则库未配置 values：「stance」/);
      assert.match(result.text, /规则库未配置 values：「riskLevel」/);
      for (const [name, field, value, expected, severity, message] of cases) {
        const material = structuredClone(input);
        if (field) material.clauses[0][field] = value;
        const result = await p.tool('contract_stance', { material: JSON.stringify(material), rulesFile });
        results[name] = report(result, 'dsh-contract-stance', expected, [], severity);
        if (message) assert.match(result.text, message);
      }
      return results;
    };
    p.artifacts.input = input;
    p.artifacts.institutionRules = { content: configuredRules, sha256: sha256(configuredRules), originalSha256: sha256(originalRules) };
    const before = await run();
    await p.restart();
    assert.equal(sha256(await readFile(rulesFile)), sha256(configuredRules));
    assert.deepEqual(await run(), before);
    p.artifacts.normalizedReports = before;
    await p.finish();
  });
