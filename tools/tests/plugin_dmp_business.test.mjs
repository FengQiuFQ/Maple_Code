import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile, readdir, writeFile } from 'node:fs/promises';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, open, preload } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const host = resolve(here, '../../app/src/main/assets/plugin_host');
const dmp = ['dsh-dmp-0.1.16.tgz',
  'sha512-iPTu848De/mwqCsQ/3o7U9PqbdZvpCek39M9XukTaA5XFF20B7D99L9thlOnjPG74NliXP3u9LPVZiWLGSv7og=='];
const names = ['dmp_check', 'dmp_export', 'dmp_scaffold'];
const sha = bytes => createHash('sha256').update(bytes).digest('hex');

async function files(directory, base = directory) {
  const result = {};
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) Object.assign(result, await files(path, base));
    else result[relative(base, path)] = sha(await readFile(path));
  }
  return result;
}

async function fixture(t) {
  let originals;
  const p = await open(t, dmp, async pkg => {
    originals = await files(pkg);
    const staged = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
      [...(process.platform === 'win32' ? ['-3'] : []), '-B', '-X', 'utf8', '-c', `
import csv, json, sys
from pathlib import Path
import plugin_market_audit as audit
with (audit.ROOT / 'docs/DSH_PLUGIN_MATRIX.csv').open(encoding='utf-8-sig', newline='') as stream:
    row, = [row for row in csv.DictReader(stream) if row['包名'] == 'dsh-dmp']
archive = audit.ROOT / 'work/dsh-go-audit-233/packages' / sys.argv[2]
assert row['精确版本'] == '0.1.16'
assert row['SHA512-SRI'] == sys.argv[3] == 'sha512-' + audit.digest(archive, 'sha512', 'base64')
directory = Path(sys.argv[1])
manifest = audit.read_json(directory / 'package.json')
assert (manifest['name'], manifest['version']) == ('dsh-dmp', '0.1.16')
roots = audit.stage_dependencies(directory, manifest['dependencies'], audit.locked_dependencies(),
                                peer_dependencies=manifest['peerDependencies'])
print(json.dumps(roots))
`, pkg, ...dmp], { cwd: here, encoding: 'utf8' });
    assert.equal(staged.status, 0, staged.error?.message ?? staged.stderr);
    assert.deepEqual(JSON.parse(staged.stdout), { 'dsh-research-core': '0.1.21' });
  });
  assert.deepEqual(p.init.tools.map(tool => tool.function.name).sort(), names);
  // The package has no document store. Inspect execution-local values separately;
  // its original renderers expose only a scaffold summary, check summary or Markdown.
  const original = (name, args = {}) => {
    const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + host,
      '--allow-fs-read=' + p.pkg, '--allow-fs-read=' + preload,
      '--import', pathToFileURL(preload).href, '--input-type=module', '--eval', `
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { registerHooks } from 'node:module';
const request = JSON.parse(readFileSync(0, 'utf8'));
assert.throws(() => fetch('https://offline.invalid/'), /Offline plugin test blocked/);
await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
assert.equal(process.permission.has('child'), false);
assert.equal(process.permission.has('worker'), false);
assert.equal(process.permission.has('addons'), false);
assert.equal(process.permission.has('fs.write', request.pkg), false);
registerHooks({ resolve(specifier, context, next) {
  if (!specifier.startsWith('@deepseek-ai/')) return next(specifier, context);
  try { return next(specifier, context); } catch (error) {
    if (!['ERR_MODULE_NOT_FOUND', 'MODULE_NOT_FOUND'].includes(error.code)) throw error;
  }
  const name = specifier.slice('@deepseek-ai/'.length);
  const file = name === 'dsh-tools' ? 'compat-tools.mjs'
    : 'vendor/' + name + (name === 'dsh-llm/message' ? '.js'
      : name === 'schemastery' && context.conditions.includes('require') ? '.cjs' : '.mjs');
  return { url: new URL(file, request.host).href, shortCircuit: true };
} });
const plugin = await import(new URL('lib/index.js', request.packageUrl));
const config = plugin.resolveConfig();
const tools = [plugin.makeDmpScaffoldTool(), plugin.makeDmpCheckTool(config), plugin.makeDmpExportTool(config)];
const value = await tools.find(tool => tool.name === request.name).execute(request.args);
process.stdout.write(JSON.stringify(value));
`], { cwd: p.pkg, env: businessEnv(p.pkg), encoding: 'utf8', timeout: 10000,
      input: JSON.stringify({ pkg: p.pkg, packageUrl: pathToFileURL(p.pkg + '/').href,
        host: pathToFileURL(host + '/').href, name, args }) });
    assert.equal(result.status, 0, result.error?.message ?? result.stderr);
    return JSON.parse(result.stdout);
  };
  return { ...p, original, assertOriginals: async () => {
    for (const [path, digest] of Object.entries(originals))
      assert.equal(sha(await readFile(join(p.pkg, path))), digest, path);
  } };
}

const identity = {
  title: 'Synthetic DMP 32', funder: 'Synthetic Funder', grantId: 'LOCAL-32',
  institution: 'Synthetic Institute', contact: 'Synthetic Steward',
  datasets: [{ name: '气候|样例\nA', type: 'tabular', format: 'CSV', volume: '12 rows',
    containsPersonalData: false, repository: 'offline:fixture', license: 'CC0-1.0', persistentId: 'fixture:dmp32' }],
};
const sections = {
  dataDescription: '本地合成气候表格包含十二行观测数据。',
  collection: '所有记录均由固定离线测试样例生成。',
  documentation: '变量定义和单位记录在随附说明文档中。',
  storage: '本地私有存储每天备份并定期验证恢复。',
  security: '合成记录按角色控制访问并加密保存。',
  sharing: '公开发布合成数据与完整变量说明。',
  retention: '项目结束后保留数据 5 年再执行销毁。',
  roles: '合成数据管理员负责备份和恢复记录。',
  legal: '本样例全部为合成数据且已登记使用依据。',
  costs: '存储与维护费用由本地测试项目预算覆盖。',
};
const codes = check => check.issues.map(issue => issue.code).sort();

test('market DMP scaffolds ten prompts, checks filled sections and replays explicitly saved JSON, Markdown and SARIF after restart',
  { skip: !available(dmp) }, async t => {
    const first = await fixture(t);
    const baseline = await files(first.pkg);
    const scaffold = first.original('dmp_scaffold', identity);
    assert.equal(scaffold.ok, true);
    assert.equal(scaffold.plan.version, 1);
    assert.deepEqual(scaffold.plan.project, Object.fromEntries(Object.entries(identity).filter(([key]) => key !== 'datasets')));
    assert.deepEqual(scaffold.plan.datasets, identity.datasets);
    assert.deepEqual(Object.keys(scaffold.plan.sections), Object.keys(sections));
    assert.equal((await first.tool('dmp_scaffold', identity)).text,
      'dmp_scaffold: "Synthetic DMP 32" — 10 section prompts ready; fill them and run dmp_check.');
    const empty = first.original('dmp_check', { plan: scaffold.plan });
    assert.equal(empty.check.coverage, 0);
    assert.equal(empty.check.complete, false);
    assert.deepEqual(codes(empty.check), [...Object.keys(sections).map(key => 'missing_' + key), 'no_costs'].sort());
    assert.equal((await first.tool('dmp_check', { plan: scaffold.plan })).text,
      'dmp_check: incomplete; coverage 0%; 3 error(s), 8 warning/info');
    const plan = { ...scaffold.plan, sections };
    const exported = first.original('dmp_export', { plan });
    assert.equal(exported.ok, true);
    assert.deepEqual(exported.check, { complete: true, coverage: 1, issues: [], retentionYears: 5 });
    assert.equal(exported.sarif.version, '2.1.0');
    assert.deepEqual(exported.sarif.runs, [{ tool: { driver: { name: 'dsh-dmp', version: '0.1.16' } }, results: [] }]);
    assert.match(exported.markdown, /\| 气候\\\|样例 A \| tabular \| CSV \| 12 rows \| no \| offline:fixture \| CC0-1.0 \| fixture:dmp32 \|/);
    assert.match(exported.markdown, /\*\*Funder:\*\* Synthetic Funder.*\*\*Grant:\*\* LOCAL-32.*\*\*Contact:\*\* Synthetic Steward/);
    assert.equal((exported.markdown.match(/^## /gm) ?? []).length, 11);
    for (const text of Object.values(sections)) assert.ok(exported.markdown.includes(text));
    assert.equal((await first.tool('dmp_export', { plan })).text, exported.markdown);
    assert.equal((await first.tool('dmp_check', { plan })).text,
      'dmp_check: complete; coverage 100%; 0 error(s), 0 warning/info');
    assert.deepEqual(await files(first.pkg), baseline);
    // These files are explicitly saved by the test, not by dmp_export.
    const saved = join(first.pkg, 'synthetic-dmp.json');
    const markdown = join(first.pkg, 'synthetic-dmp.md'), sarif = join(first.pkg, 'synthetic-dmp.sarif.json');
    await writeFile(saved, JSON.stringify(plan));
    await writeFile(markdown, exported.markdown);
    await writeFile(sarif, JSON.stringify(exported.sarif));
    await first.close();
    const restored = await first.restart();
    assert.deepEqual(restored.init.tools.map(tool => tool.function.name).sort(), names);
    const loaded = JSON.parse(await readFile(saved, 'utf8'));
    assert.deepEqual(loaded, plan);
    assert.equal((await restored.tool('dmp_export', { plan: loaded })).text, await readFile(markdown, 'utf8'));
    assert.deepEqual(first.original('dmp_export', { plan: loaded }).sarif, JSON.parse(await readFile(sarif, 'utf8')));
    assert.equal((await restored.tool('dmp_check', { plan: loaded })).text,
      'dmp_check: complete; coverage 100%; 0 error(s), 0 warning/info');
    await restored.close();
    await first.assertOriginals();
  });

test('market DMP reports personal-data conflicts, retention and backup gaps, rejects malformed plans and records the fractional-year parser limitation',
  { skip: !available(dmp) }, async t => {
    const p = await fixture(t);
    const baseline = await files(p.pkg);
    const clean = { ...p.original('dmp_scaffold', identity).plan, sections };
    const dirty = { ...clean, project: { ...clean.project, contact: ' ' },
      datasets: [{ name: 'Synthetic personal records', type: 'tabular', containsPersonalData: true }],
      sections: { ...sections, security: '', legal: '', costs: '', storage: '本地私有存储保留所有项目文件。',
        sharing: 'The synthetic personal records will be openly shared with all visitors.',
        retention: 'Retain the synthetic records for 36 months after the project.' } };
    const checked = p.original('dmp_check', { plan: dirty }).check;
    assert.deepEqual([checked.complete, checked.coverage, checked.retentionYears], [false, 0.7, 3]);
    assert.deepEqual(codes(checked), [
      'missing_security', 'missing_legal', 'missing_costs', 'personal_data_without_security',
      'personal_data_without_legal', 'open_sharing_of_personal_data', 'dataset_without_repository',
      'dataset_without_persistent_id', 'dataset_without_license', 'retention_below_minimum',
      'storage_without_backup', 'no_costs', 'no_contact',
    ].sort());
    assert.equal((await p.tool('dmp_check', { plan: dirty })).text,
      'dmp_check: incomplete; coverage 70%; 3 error(s), 10 warning/info');
    const exported = p.original('dmp_export', { plan: dirty });
    assert.deepEqual(exported.check, checked);
    const results = exported.sarif.runs[0].results;
    assert.deepEqual(results, checked.issues.filter(issue => issue.severity !== 'info').map(issue => ({
      ruleId: 'dmp/' + issue.code, level: issue.severity,
      message: { text: issue.detail + ' — ' + issue.suggestion }, properties: { code: issue.code },
    })));
    assert.equal(results.length, 11);
    assert.equal((await p.tool('dmp_export', { plan: dirty })).text, exported.markdown);
    assert.equal((await p.tool('dmp_check', { plan: dirty, minRetentionYears: 2 })).text,
      'dmp_check: incomplete; coverage 70%; 3 error(s), 9 warning/info');
    const personal = { ...clean, datasets: [{ ...identity.datasets[0], containsPersonalData: true }] };
    for (const sharing of ['Personal records will never be shared publicly.', '公开发布匿名聚合数据，原始资料保存在受控仓库。']) {
      assert.equal((await p.tool('dmp_check', { plan: { ...personal, sections: { ...sections, sharing } } })).text,
        'dmp_check: complete; coverage 100%; 0 error(s), 0 warning/info');
    }
    assert.equal((await p.tool('dmp_check', { plan: clean, minRetentionYears: 10 })).text,
      'dmp_check: complete; coverage 100%; 0 error(s), 1 warning/info');
    const chineseMonths = { ...clean, sections: { ...sections, retention: '项目结束后保留数据 60 个月再执行销毁。' } };
    assert.deepEqual(codes(p.original('dmp_check', { plan: chineseMonths }).check), ['retention_unparseable']);
    assert.equal((await p.tool('dmp_check', { plan: chineseMonths })).text,
      'dmp_check: complete; coverage 100%; 0 error(s), 1 warning/info');
    // The original integer-only regex matches the suffix "5 years" in "1.5 years".
    const fractional = { ...clean, sections: { ...sections, retention: 'Retain the synthetic records for 1.5 years after publication.' } };
    assert.equal(p.original('dmp_check', { plan: fractional }).check.retentionYears, 5);
    assert.equal((await p.tool('dmp_check', { plan: fractional })).text,
      'dmp_check: complete; coverage 100%; 0 error(s), 0 warning/info');
    for (const [name, args, message] of [
      ['dmp_scaffold', { title: '' }, 'plan.project.title must be a non-empty string'],
      ['dmp_scaffold', { datasets: {} }, 'plan.datasets must be an array'],
      ['dmp_check', { plan: { ...clean, version: 2 } }, 'plan.version must be 1'],
      ['dmp_check', { plan: { ...clean, sections: { ...sections, storage: 7 } } }, 'plan.sections.storage must be a string'],
      ['dmp_export', { plan: { ...clean, datasets: [{ name: '', type: 'tabular' }] } }, 'dataset.name must be a non-empty string'],
      ['dmp_export', { plan: clean, minRetentionYears: 0 }, 'minRetentionYears must be a positive number'],
    ]) {
      const value = p.original(name, args);
      assert.equal(value.ok, false);
      assert.equal(value.error.code, 'INVALID_INPUT');
      assert.ok(value.error.message.includes(message), value.error.message);
      const result = await p.tool(name, args);
      assert.ok(result.text.startsWith(name + ' failed (INVALID_INPUT): '), result.text);
      assert.ok(result.text.includes(message), result.text);
    }
    assert.deepEqual(await files(p.pkg), baseline);
    await p.close();
    await p.assertOriginals();
  });
