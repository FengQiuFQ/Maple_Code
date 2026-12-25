import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const packages = [
  { name: 'dsh-canteen-retention-check', version: '0.2.14', main: 'lib/index.mjs',
    archive: ['dsh-canteen-retention-check-0.2.14.tgz', 'sha512-bxFeDVUtQEjjrzwppSapr1rNKNqM9hNmH0lYRR1iGF9M4fcT7D72T018r9O9NPDB80K4owD0habFv5tpM7zlYg=='],
    tools: ['canteen_retention_check'], skills: 0, run: canteen },
  { name: 'dsh-construction-doc-check', version: '0.1.16', main: 'lib/index.mjs',
    archive: ['dsh-construction-doc-check-0.1.16.tgz', 'sha512-YSGzCC2VcZF9Y40EyHSuWaxpv5wW7rSvXZVjqfpSRmYpZodTGkZcNCMoHCytYWihtVqyTTbBP4BPZcYFGjHKPA=='],
    tools: ['construction_doc_check'], skills: 0, prepare: constructionFixture, run: construction },
  { name: 'dsh-phocinae', version: '0.2.18', main: './index.mjs',
    archive: ['dsh-phocinae-0.2.18.tgz', 'sha512-OsNjtJfqKthU9xbuhdz8JGIOi/gO9GBMR0gcjGYaTNLLmFLItQud46PH5q9T9StbPc+AQmeJMmK/Dpqev89mNg=='],
    tools: ['phocinae_ask', 'phocinae_gate'], skills: 1, run: phocinae,
    limits: ['Only local auto-allow decisions are exercised; no decision server or model is called.',
      'The original tools/pre-execute listener is not wired into this host tool dispatch; automatic gating is not verified.'] },
];

const stable = text => text.replace(/^- 检查时间：.+$/m, '- 检查时间：<timestamp>');
const section = (text, heading) => text.split(heading + '\n')[1]?.split(/^## |^---$/m)[0];

async function invoke(host, record, phase, label, name, args) {
  const result = await host.tool(name, args);
  record.transcript.push({ op: 'tool', phase, label, name, arguments: args, result });
  assert.equal(result.isError, undefined, label);
  assert.equal(typeof result.text, 'string', label);
  return result;
}

function assertCanteen(result, expectedRules, expectedSummary) {
  const text = result.text;
  assert.ok(text.startsWith('# dsh-canteen-retention-check 检查结果\n'));
  assert.match(text, /^- 规则集版本：2026\.3$/m);
  const summary = /^- 统计：错误 (\d+) · 提示 (\d+) · 参考 (\d+)$/m.exec(text);
  assert.ok(summary);
  assert.deepEqual(summary.slice(1).map(Number), expectedSummary);
  const details = section(text, '## 差异明细');
  assert.equal(typeof details, 'string');
  const rules = [...details.matchAll(/^- `([^`]+)` /gm)].map(match => match[1]);
  assert.deepEqual(rules.toSorted(), expectedRules.toSorted());
  assert.equal([...details.matchAll(/^  - 依据：.+$/gm)].length, rules.length);
  assert.equal([...details.matchAll(/^  - 条款：.+$/gm)].length, rules.length);
  if (!rules.length) assert.match(details, /本次执行的检查项未产生差异条目。/);
  const skipped = section(text, '## 未执行的检查');
  assert.match(skipped, /规则集声明的全部检查项均已执行。/);
  assert.equal([...skipped.matchAll(/^- `([^`]+)`：/gm)].length, 0);
  return { rules, summary: expectedSummary, skipped: 0 };
}

async function canteen(host, record, phase) {
  const first = { meal: '午餐', foodName: '清炒西兰花', sampleWeight: 125, unit: '克',
    sampledAt: '2024-01-08 11:30', removedAt: '2024-01-10 11:30', keeper: '记录员甲', storage: '冷藏' };
  const second = { ...first, foodName: '番茄蛋汤。' };
  const menuOne = [{ 日期: '2024-01-08', 餐次: '中饭', 菜品: '清炒西兰花。' }];
  const menuTwo = [...menuOne, { 日期: '2024-01-08', 餐次: '中饭', 菜品: '番茄蛋汤' }];
  const cases = [
    { label: '125g-and-exactly-48h', rows: [first], menu: menuOne, rules: [], summary: [0, 0, 0] },
    { label: '124g-only', rows: [{ ...first, sampleWeight: 124 }], menu: menuOne, rules: ['CF-002'], summary: [1, 0, 0] },
    { label: '47h59m-only', rows: [{ ...first, removedAt: '2024-01-10 11:29' }], menu: menuOne, rules: ['CF-006'], summary: [1, 0, 0] },
    { label: 'menu-dish-without-sample', rows: [first], menu: menuTwo, rules: ['CF-010'], summary: [1, 0, 0] },
    { label: 'added-sample-with-normalized-meal-and-punctuation', rows: [first, second], menu: menuTwo, rules: [], summary: [0, 0, 0] },
    { label: 'same-dish-at-different-meal', rows: [first, { ...second, meal: '晚餐' }], menu: menuTwo,
      rules: ['CF-010', 'CF-010'], summary: [2, 0, 0] },
  ];
  const results = [];
  for (const row of cases) {
    const args = { material: JSON.stringify({ 食堂名称: '合成台账', rows: row.rows }),
      menuMaterial: JSON.stringify({ rows: row.menu }) };
    const result = await invoke(host, record, phase, row.label, 'canteen_retention_check', args);
    const observed = assertCanteen(result, row.rules, row.summary);
    if (row.label === 'menu-dish-without-sample') assert.match(result.text, /菜单有这一行，留样台账里没有对应记录（番茄蛋汤）/);
    if (row.label === 'same-dish-at-different-meal') {
      assert.match(result.text, /菜单有这一行，留样台账里没有对应记录/);
      assert.match(result.text, /留样台账有留样，菜单里找不到这道菜/);
    }
    results.push({ label: row.label, observed, result: { ...result, text: stable(result.text) } });
  }
  return results;
}

async function constructionFixture(pkg) {
  const root = join(pkg, 'business-fixtures', 'archive');
  const files = {
    '资料/A区竣工验收记录.md': 'synthetic record 001',
    '资料/A区竣工报告V1.md': 'synthetic record 002 revision one',
    '资料/A区竣工报告V2.md': 'synthetic record 002 revision two',
    '资料/A区检验批.md': 'synthetic record 010',
    '资料/A区隐蔽记录.md': 'synthetic record 011',
    '资料/A区分部工程验收.md': 'synthetic record 012',
    '资料/A区材料复试.md': 'synthetic record 013',
    '资料/A区监理日志.md': 'synthetic record 014',
    '资料/A区施工日志.md': 'synthetic record 015',
    '资料/A区专项施工方案.md': 'synthetic record 020',
    '资料/A区危大验收.md': 'synthetic record 021',
    '资料/A区应急预案.md': 'synthetic record 030',
    '资料/收件占位.txt': '',
    '资料/深层/工程质量保修书.md': 'synthetic record 003',
    '废稿/工程质量保修书.md': 'this skipped file must not satisfy CD-003',
    '比对甲/项目备忘V1.txt': 'separate directory one',
    '比对乙/项目备忘V2.txt': 'separate directory two',
  };
  for (const [file, content] of Object.entries(files)) {
    await mkdir(dirname(join(root, file)), { recursive: true });
    await writeFile(join(root, file), content);
  }
  return { root, hashes: await originalHashes(root) };
}

async function construction(host, record, phase, fixture) {
  const cases = [
    { label: 'shallow-missing-and-local-file-findings', args: { dir: fixture.root, maxDepth: 1 },
      rules: ['CD-003', 'CD-040', 'CD-041'], counts: [4, 15, 1, 1, 0, 2] },
    { label: 'default-depth-resolves-missing-category', args: { dir: fixture.root },
      rules: ['CD-040', 'CD-041'], counts: [5, 16, 0, 0, 0, 2] },
  ];
  const results = [];
  for (const row of cases) {
    const result = await invoke(host, record, phase, row.label, 'construction_doc_check', row.args);
    const text = result.text;
    assert.ok(text.startsWith('# 施工资料完整性核查\n'));
    assert.ok(text.includes('\n- 检查对象：' + fixture.root + '\n'));
    assert.match(text, /^- 规则库版本：2026\.1$/m);
    const scan = /^- 扫描结果：(\d+) 个目录、(\d+) 个文件$/m.exec(text);
    const summary = /^- 结果统计：缺件 (\d+) 类 · 错误 (\d+) · 提示 (\d+) · 参考 (\d+)$/m.exec(text);
    assert.ok(scan);
    assert.ok(summary);
    assert.deepEqual([...scan.slice(1), ...summary.slice(1)].map(Number), row.counts);
    const rules = [...text.matchAll(/^- \*\*\[(?:错误|提示|参考)\] (CD-\d+)\*\*/gm)].map(match => match[1]);
    assert.deepEqual(rules.toSorted(), row.rules.toSorted());
    assert.match(text, /CD-040\*\* 「A区竣工报告」在归档中有 2 份/);
    assert.match(text, /CD-041\*\* 「资料\/收件占位\.txt」是零字节文件/);
    assert.equal(text.includes('项目备忘'), false, 'same base name in separate directories is not a revision group');
    assert.equal(text.includes('废稿/'), false, 'skipped directories do not contribute files or findings');
    if (row.args.maxDepth === 1) {
      assert.match(text, /CD-003\*\*（竣工验收）归档中没有找到/);
      assert.match(text, /超过深度 1，未继续扫描：资料\/深层/);
    } else {
      assert.match(text, /## 未发现缺件/);
      assert.equal(text.includes('超过深度'), false);
    }
    results.push({ label: row.label, observed: { rules, counts: row.counts }, result });
  }
  return results;
}

async function phocinae(host, record, phase) {
  assert.equal(host.init.registeredToolGuards, 0);
  const probe = await host.request('tools.guard', { name: 'round42_local_probe',
    arguments: { command: 'pwd' }, expectedGuardCount: 0, sessionId: 'offline-business' });
  assert.deepEqual(probe, { denied: false });
  record.transcript.push({ op: 'tools.guard', phase, result: probe,
    interpretation: 'No ctx.tools.guard registration; this is a capability boundary, not evidence of automatic Phocinae gating.' });
  const results = [];
  for (const [label, args] of [
    ['default-shell-pwd', { command: 'pwd' }],
    ['explicit-tool-and-arguments', { command: 'echo synthetic-round42', toolName: 'fixture_shell', cwd: host.pkg }],
    ['powershell-local-prefix', { command: 'Get-Location' }],
  ]) {
    const result = await invoke(host, record, phase, label, 'phocinae_gate', args);
    assert.deepEqual(result, { text: 'Phocinae: this action may run — command-on-auto-allow-list, confidence n/a' });
    results.push({ label, result });
  }
  return results;
}

test('fixed local checkers exercise synthetic business branches across restart',
  { concurrency: 3, timeout: 60_000 }, async t => {
    const records = packages.map(row => ({ name: row.name, version: row.version, archive: row.archive,
      verified: false, limits: row.limits ?? [], transcript: [] }));
    t.after(async () => {
      if (!process.env.MAPLE_LOCAL_CHECKS_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_LOCAL_CHECKS_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_LOCAL_CHECKS_EVIDENCE_DIR, 'business.json'), JSON.stringify({
        verified: records.every(record => record.verified), originalScriptsExecuted: false,
        modelCalls: 0, pluginNetworkCalls: 0, pluginSubprocesses: 0, records,
      }, null, 2) + '\n');
    });
    await Promise.all(packages.map((row, index) => t.test(row.name + '@' + row.version,
      { skip: !available(row.archive) }, async t => {
        const record = records[index];
        try {
          let before, fixture;
          const first = await open(t, row.archive, async pkg => {
            const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
            assert.equal(manifest.name, row.name);
            assert.equal(manifest.version, row.version);
            assert.equal(manifest.main, row.main);
            assert.deepEqual(manifest.dependencies ?? {}, {});
            before = await originalHashes(pkg);
            if (row.prepare) fixture = await row.prepare(pkg);
            Object.assign(record, { originalSha256: before, fixture });
          }, [], { offlineImports: true });
          record.transcript.push({ op: 'init', result: first.init });
          assert.deepEqual(first.init.tools.map(tool => tool.function.name), row.tools);
          assert.equal(first.init.registeredSkills, row.skills);
          const initial = await row.run(first, record, 'initial', fixture);
          await first.close();
          const restored = await first.restart();
          record.transcript.push({ op: 'restart', result: restored.init });
          for (const field of ['tools', 'commands', 'schema', 'config', 'registeredSkills', 'registeredToolGuards', 'issues']) {
            assert.deepEqual(restored.init[field], first.init[field], 'restored ' + field);
          }
          const repeated = await row.run(restored, record, 'restored', fixture);
          assert.deepEqual(repeated, initial);
          await restored.close();
          for (const [file, digest] of Object.entries(before)) assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
          if (fixture) assert.deepEqual(await originalHashes(fixture.root), fixture.hashes);
          Object.assign(record, { verified: true, originalFilesUnchanged: true,
            originalFileCount: Object.keys(before).length, fixtureFilesUnchanged: fixture ? true : null,
            restartReportsIdenticalExceptCheckTimestamp: true, observed: initial.map(({ result, ...observed }) => observed) });
        } catch (error) {
          record.failure = error.message;
          throw error;
        }
      })));
  });
