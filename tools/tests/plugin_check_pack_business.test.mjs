import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const pack = ['dsh-check-pack-0.2.18.tgz',
  'sha512-BsNoZgrJzW71yULFs7UuOQJxKTFG9Cox7+QYBlvs5IHkryX1FycjW0OjMGGoVdQhZr+DO94i2M7hi2J6VQqfDA=='];
const dependencyCatalog = new URL('../../app/src/main/assets/plugin_dependencies.json', import.meta.url);
const sampleMember = 'dsh-essay-rubric-check';
const sampleTool = 'essay_rubric_check';
const sampleFile = 'samples/quickstart/input/ER-001-unsafe.json';
const expectedFile = 'samples/quickstart/expected/result.json';
const sha = bytes => createHash('sha256').update(bytes).digest('hex');

async function hashes(directory, prefix = '') {
  const result = {};
  for (const entry of await readdir(join(directory, prefix), { withFileTypes: true })) {
    const file = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) Object.assign(result, await hashes(directory, file));
    else {
      assert.equal(entry.isFile(), true, file);
      result[file] = sha(await readFile(join(directory, file)));
    }
  }
  return result;
}

const toolNames = init => init.tools.map(tool => tool.function.name).sort();
const stableReport = text => text.replace(/^- 检查时间：.+$/m, '- 检查时间：<timestamp>');

test('market check-pack registers its 53 fixed members and restores the original essay sample result',
  { skip: !available(pack), timeout: 30_000 }, async t => {
    const catalogBytes = await readFile(dependencyCatalog);
    const catalog = JSON.parse(catalogBytes);
    const transcript = [], members = [];
    let originalHashes, staged, sample, expected, originalFilesUnchanged = false, verified = false;
    t.after(async () => {
      if (!process.env.MAPLE_CHECK_PACK_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_CHECK_PACK_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_CHECK_PACK_EVIDENCE_DIR, 'business.json'), JSON.stringify({
        package: pack, verified, originalFilesUnchanged, originalFileCount: Object.keys(originalHashes ?? {}).length,
        originalSha256: originalHashes, dependencyCatalog: { pins: catalog.length, sha256: sha(catalogBytes) },
        staged, members, sample: { member: sampleMember, tool: sampleTool, file: sampleFile,
          sha256: sample && sha(sample), expected }, transcript,
      }, null, 2) + '\n');
    });
    const first = await open(t, pack, async pkg => {
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
      const declared = JSON.parse(await readFile(join(pkg, 'checkers.json')));
      const patch = await readFile(join(pkg, 'cordis.patch.yml'), 'utf8');
      assert.equal(manifest.name, 'dsh-check-pack');
      assert.equal(manifest.version, '0.2.18');
      assert.equal(declared.length, 53);
      assert.equal(Object.keys(manifest.dependencies).length, 53);
      assert.deepEqual(Object.fromEntries(declared.map(row => [row.name, row.version])), manifest.dependencies);
      assert.ok(declared.every(row => row.id === row.name));
      const rows = [...patch.matchAll(/^\s*- id: ([a-z0-9-]+)\r?\n\s+name: ([a-z0-9-]+)\s*$/gm)];
      assert.deepEqual(rows.map(row => [row[1], row[2]]), declared.map(row => [row.id, row.name]));
      staged = stageLocked(pkg);
      assert.deepEqual(staged.roots, manifest.dependencies);
      assert.deepEqual(staged.closure, Object.fromEntries(declared.map(row => ['node_modules/' + row.name, row.version])));
      for (const row of declared) {
        const pin = catalog.find(pin => pin.name === row.name && pin.version === row.version);
        assert.ok(pin, 'fixed member pin: ' + row.name);
        const archive = new URL('../../work/plugin-dev/vendor23/' + row.name + '-' + row.version + '.tgz', import.meta.url);
        assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), pin.sri,
          'the original member archive must match the production SRI: ' + row.name);
        const directory = join(pkg, 'node_modules', row.name);
        const installed = JSON.parse(await readFile(join(directory, 'package.json')));
        assert.equal(installed.name, row.name);
        assert.equal(installed.version, row.version);
        assert.deepEqual(installed.dependencies ?? {}, {});
        assert.equal(installed.main, 'lib/index.mjs');
        const source = await readFile(join(directory, installed.main), 'utf8');
        const tool = /\bconst TOOL_NAME = "([a-z0-9_]+)";/.exec(source)?.[1];
        assert.ok(tool, 'the fixed member source must declare its public tool: ' + row.name);
        members.push({ ...row, sri: pin.sri, tool });
      }
      assert.equal(new Set(members.map(member => member.tool)).size, 53);
      originalHashes = await hashes(pkg);
      const sampleRoot = join(pkg, 'node_modules', sampleMember);
      sample = await readFile(join(sampleRoot, sampleFile), 'utf8');
      expected = JSON.parse(await readFile(join(sampleRoot, expectedFile)));
      assert.deepEqual(expected, { tool: sampleTool, issueCount: 1,
        summary: { error: 0, warn: 1, info: 0 }, skippedCount: 0 });
    }, [], { offlineImports: true });
    const assertRegistered = init => {
      assert.deepEqual(init.issues, []);
      assert.deepEqual(toolNames(init), members.map(member => member.tool).sort());
      assert.deepEqual(init.commands.map(command => command.name), ['gongwen']);
      const essay = init.tools.find(tool => tool.function.name === sampleTool);
      assert.equal(essay.function.parameters.properties.material.type, 'string');
    };
    const runSample = async host => {
      // This is the only checker executed; all other members are registration checks.
      const result = await host.tool(sampleTool, { material: sample });
      transcript.push({ op: 'tool', name: sampleTool, arguments: { material: sample }, result });
      assert.equal(result.isError, undefined);
      assert.match(result.text, /^# dsh-essay-rubric-check 检查结果/m);
      assert.match(result.text, /- 检查对象：\(内联材料\)/u);
      assert.match(result.text, /- 统计：错误 0 · 提示 1 · 参考 0/);
      assert.match(result.text, /^### warn（1 条）$/m);
      assert.deepEqual([...result.text.matchAll(/^- `(ER-\d+)`/gm)].map(match => match[1]), ['ER-001']);
      assert.match(result.text, /第 1 行 criterion、levelDesc 都为空/);
      assert.match(result.text, /规则集声明的全部检查项均已执行。/);
      return result.text;
    };
    const checkSkill = async host => {
      const name = 'gongwen-word-check';
      const path = join(host.pkg, 'node_modules', 'dsh-gongwen-word-check', 'skills', name, 'SKILL.md');
      const raw = await readFile(path, 'utf8');
      const { skills } = await host.request('skills.list');
      assert.deepEqual(skills.map(item => [item.name, item.path]), [[name, path]]);
      const result = await host.request('skills.get', { name });
      assert.deepEqual(result, { name, content: raw.replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n/u, '').trim(), resources: ['SKILL.md'] });
      assert.equal((await host.request('skills.resource', { name, path: 'SKILL.md' })).content, raw);
      await assert.rejects(host.request('skills.resource', { name, path: '../../package.json' }), /Invalid skill resource path/);
      transcript.push({ op: 'skills.get', name, sha256: sha(raw), resources: result.resources });
    };
    transcript.push({ op: 'init', result: first.init });
    assertRegistered(first.init);
    await checkSkill(first);
    const initial = await runSample(first);
    await first.close();
    const restored = await first.restart();
    transcript.push({ op: 'restart', result: restored.init });
    assertRegistered(restored.init);
    await checkSkill(restored);
    assert.deepEqual(restored.init.tools, first.init.tools);
    assert.deepEqual(restored.init.commands, first.init.commands);
    assert.deepEqual(restored.init.schema, first.init.schema);
    assert.deepEqual(restored.init.config, first.init.config);
    assert.equal(stableReport(await runSample(restored)), stableReport(initial));
    await restored.close();
    for (const [file, digest] of Object.entries(originalHashes)) {
      assert.equal(sha(await readFile(join(first.pkg, file))), digest, file);
    }
    assert.equal(sha(await readFile(dependencyCatalog)), sha(catalogBytes));
    originalFilesUnchanged = true;
    verified = true;
  });

test('market check-pack restores all 52 remaining original quickstart business results',
  { skip: !available(pack), timeout: 60_000 }, async t => {
    const catalogBytes = await readFile(dependencyCatalog);
    const catalog = JSON.parse(catalogBytes);
    const samples = [], transcript = [];
    const expectedIssues = {
      aqua_input_check: [['AQ-001', 'pondNo、species 都为空']],
      archive_check: [],
      bid_ca_precheck: [['BC-001', '「response」为空']],
      bid_qual_check: [['BQ-001', 'required、criterion 都为空']],
      contract_stance: [['CS-001', '「text」为空']],
      customs_doc_check: [['CD-001', 'goodsName、amount 都为空']],
      demurrage_ledger: [['DL-001', 'containerNo、blNo 都为空']],
      drill_script_check: [['DR-001', 'phase、script 都为空']],
      eia_guide_check: [['EG-001', 'guideName、guideCode 都为空']],
      emergency_plan: [['EP-001', '未找到要素「处置措施」']],
      evidence_check: [['EV-001', 'claim、exhibitName 都为空']],
      export_ctl_check: [['EC-001', '「controlled」为空']],
      fmea_table_check: [['FM-001', 'failureMode、effect、cause 都为空']],
      forecast_penalty: [['FP-001', '材料表头缺少 subject']],
      gongwen_flow_check: [['GF-001', '「handler」为空']],
      gongwen_word_check: [['GW-001', '「某政发[2026]15号」不符合配置的形式']],
      guard_plan_qc: [['GP-001', '缺少 规格型号']],
      hazchem_check: [['HZ-001', 'chemicalName、hazardClass 都为空']],
      hazplan_check: [['HZ-001', '缺少 原因']],
      hidden_risk_map: [['HR-001', '台账条目「车间地面有一处油污未及时清理」未能匹配']],
      hs_classify: [['HC-001', '「84713000」不符合配置的形式'], ['HC-002', '共 8 位，不是 10 位']],
      icd_rule_check: [['IC-001', '诊断编码「急性心肌梗死」不符合 ICD-10 形式'], ['IC-008', '主诉「突发胸痛 3 小时」']],
      lawcite_adapter: [['LC-001', 'lawName、articleNo 都为空']],
      lc_doc_check: [['LC-001', 'docType、requirement 都为空']],
      learning_gap_check: [['LG-001', 'position、competency 都为空']],
      medrec_qc: [['MR-001', '「病案号」为空']],
      nsfc_form_check: [['NF-002', '张伟']],
      nurse_record_check: [['NR-001', '记录无签名护士标识'], ['NR-009', '跌倒/坠床风险评估'], ['NR-009', '压疮（压力性损伤）风险评估']],
      origin_rvc_check: [['OR-001', '材料表头缺少 agreement']],
      ota_review_check: [['OT-001', 'content、score 都为空']],
      paper_doc_adapter: [['PD-001', 'questionNo、stem 都为空']],
      permit_report_check: [['PR-001', '但缺 submittedItems']],
      pipeline_check: [['PC-001', '材料表头缺少 project、projectNo']],
      pleading_draft: [['PL-001', '「fact」为空']],
      policy_brief_draft: [['PB-001', '「point」为空']],
      power_loss_split: [['PL-001', '与填报的线损电量 5500 kWh 相差 500 kWh'], ['PL-002', '与填报的线损率 5% 相差 0.4167 个百分点']],
      power_ticket_check: [['PT-006', '安全措施文本中未出现 5 项'], ['PT-007', '工作许可相关文本中未出现 4 项']],
      ppap_check: [['PP-001', '第 2 行「required」为「是」，但缺 submitted']],
      protest_deadline: [['PD-001', 'raisedAt、replyAt 都为空']],
      railway_window: [['RW-001', 'workContent、permitNo 都为空']],
      repair_order_qc: [['RO-001', 'customerConcern、workDone 都为空'], ['RO-003', '「amount」合计 360，与「total」560 相差 200']],
      review_reply_check: [['RR-001', '「comment」为空']],
      rulefile_check: [['RF-001', '「XX-001」与第 1 行重复']],
      safety_brief_check: [['SB-005', '交底记录缺少 交底人'], ['SB-006', '交底记录没有 交底人 的签字位置']],
      site_log_check: [['SL-001', '2026-03-01 出现 2 条日志'], ...['02', '03', '04', '05'].map(day => ['SL-002', '2026-03-' + day + ' 无监理日志记录'])],
      soe_decision_check: [['SD-001', 'proposal、basis 都为空']],
      soilwater_check: [['SW-001', 'pointName、parameter 都为空']],
      sop_sync_check: [['SS-001', '「sopNo」为空'], ['SS-003', '引用了「PFMEA-2026-003」']],
      spc_gbt_adapter: [['SP-001', 'characteristic、chartType 都为空']],
      tender_extract: [['TE-001', '「sourceRef」为空']],
      tender_matrix: [['TM-001', '材料表头缺少 project、method']],
      warranty_calc: [['WC-001', 'claimNo、partName 都为空']],
    };
    // These three original goldens disagree on skippedCount. The exact skipped
    // rules below also reproduce when opening each original member on its own.
    const goldenSkipDifferences = {
      power_ticket_check: { original: 5, rules: ['PT-001', 'PT-002', 'PT-004', 'PT-005'] },
      safety_brief_check: { original: 5, rules: ['SB-001', 'SB-004'] },
      site_log_check: { original: 12, rules: ['SL-008', 'SL-009', 'SL-010', 'SL-011', 'SL-012', 'SL-013', 'SL-014'] },
    };
    let originalHashes, staged, verified = false, originalFilesUnchanged = false;
    t.after(async () => {
      if (!process.env.MAPLE_CHECK_PACK_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_CHECK_PACK_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_CHECK_PACK_EVIDENCE_DIR, 'remaining-business.json'), JSON.stringify({
        package: pack, verified, originalFilesUnchanged,
        originalFileCount: Object.keys(originalHashes ?? {}).length, originalSha256: originalHashes,
        dependencyCatalog: { pins: catalog.length, sha256: sha(catalogBytes) }, staged, samples, transcript,
      }, null, 2) + '\n');
    });
    const first = await open(t, pack, async pkg => {
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
      const declared = JSON.parse(await readFile(join(pkg, 'checkers.json')));
      assert.equal(manifest.name, 'dsh-check-pack');
      assert.equal(manifest.version, '0.2.18');
      assert.equal(declared.length, 53);
      staged = stageLocked(pkg);
      assert.deepEqual(staged.roots, manifest.dependencies);
      assert.deepEqual(staged.closure, Object.fromEntries(declared.map(row => ['node_modules/' + row.name, row.version])));
      for (const member of declared.filter(row => row.name !== sampleMember)) {
        const pin = catalog.find(pin => pin.name === member.name && pin.version === member.version);
        assert.ok(pin, 'fixed member pin: ' + member.name);
        const archive = new URL('../../work/plugin-dev/vendor23/' + member.name + '-' + member.version + '.tgz', import.meta.url);
        assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), pin.sri,
          'the original member archive must match the production SRI: ' + member.name);
        const directory = join(pkg, 'node_modules', member.name);
        const installed = JSON.parse(await readFile(join(directory, 'package.json')));
        assert.equal(installed.name, member.name);
        assert.equal(installed.version, member.version);
        assert.deepEqual(installed.dependencies ?? {}, {});
        assert.equal(installed.main, 'lib/index.mjs');
        const source = await readFile(join(directory, installed.main), 'utf8');
        const tool = /\bconst TOOL_NAME = "([a-z0-9_]+)";/.exec(source)?.[1];
        assert.ok(tool, 'public tool: ' + member.name);
        const files = (await readdir(join(directory, 'samples/quickstart/input')))
          .filter(file => /\.(?:json|ya?ml)$/.test(file));
        assert.equal(files.length, 1, 'one official quickstart input: ' + member.name);
        const file = 'samples/quickstart/input/' + files[0];
        const material = await readFile(join(directory, file), 'utf8');
        const expected = JSON.parse(await readFile(join(directory, expectedFile)));
        assert.equal(expected.tool, tool);
        assert.equal(expected.issueCount, expected.summary.error + expected.summary.warn + expected.summary.info);
        const args = tool === 'nsfc_form_check'
          ? { file: join(directory, file), authorNames: ['张伟'],
            institutionNames: ['示例大学', '示例大学附属第一医院'], advisorNames: ['李建国'] }
          : { material };
        samples.push({ ...member, sri: pin.sri, tool, file, material, sampleSha256: sha(material), expected,
          arguments: args, expectedIssues: expectedIssues[tool], goldenSkipDifference: goldenSkipDifferences[tool], verified: false });
      }
      assert.equal(samples.length, 52);
      assert.equal(new Set(samples.map(sample => sample.tool)).size, 52);
      assert.deepEqual(Object.keys(expectedIssues).sort(), samples.map(sample => sample.tool).sort());
      originalHashes = await hashes(pkg);
    }, [], { offlineImports: true });
    transcript.push({ op: 'init', result: first.init });
    assert.deepEqual(first.init.issues, []);
    for (const sample of samples) {
      const tool = first.init.tools.find(tool => tool.function.name === sample.tool);
      assert.ok(tool, sample.tool);
      for (const key of Object.keys(sample.arguments)) assert.ok(tool.function.parameters.properties[key], sample.tool + ': ' + key);
    }
    const invoke = async (host, phase, sample) => {
      try {
        const result = await host.tool(sample.tool, sample.arguments);
        transcript.push({ op: 'tool', phase, name: sample.tool, arguments: sample.arguments, result });
        sample[phase] = { result };
      } catch (error) {
        const message = error.message;
        transcript.push({ op: 'tool', phase, name: sample.tool, arguments: sample.arguments, error: message });
        sample[phase] = { error: message };
      }
    };
    for (const sample of samples) await invoke(first, 'initial', sample);
    await first.close();
    const restored = await first.restart();
    transcript.push({ op: 'restart', result: restored.init });
    assert.deepEqual(restored.init.issues, []);
    assert.deepEqual(restored.init.tools, first.init.tools);
    assert.deepEqual(restored.init.commands, first.init.commands);
    assert.deepEqual(restored.init.registeredSkills, first.init.registeredSkills);
    assert.deepEqual(restored.init.schema, first.init.schema);
    assert.deepEqual(restored.init.config, first.init.config);
    for (const sample of samples) await invoke(restored, 'restored', sample);
    await restored.close();
    const assertReport = (sample, phase) => {
      const call = sample[phase];
      assert.equal(call.error, undefined, phase + ': ' + call.error);
      const result = call.result;
      assert.equal(result.isError, undefined);
      const text = result.text;
      assert.equal(typeof text, 'string');
      assert.ok(text.startsWith('# ' + sample.name + ' 检查结果\n'));
      assert.match(text, /^- 检查对象：.+$/m);
      assert.match(text, /^- 规则集版本：.+$/m);
      const statistics = /^- 统计：错误 (\d+) · 提示 (\d+) · 参考 (\d+)$/m.exec(text);
      assert.ok(statistics, 'summary line');
      const summary = { error: +statistics[1], warn: +statistics[2], info: +statistics[3] };
      assert.deepEqual(summary, sample.expected.summary);
      const issueSection = text.split('## 差异明细\n')[1]?.split(/^## /m)[0];
      assert.equal(typeof issueSection, 'string');
      const issues = [...issueSection.matchAll(/^- `([^`]+)` (.+)$/gm)]
        .map(match => ({ rule: match[1], detail: match[2] }));
      assert.equal(issues.length, sample.expected.issueCount);
      assert.deepEqual(issues.map(issue => issue.rule).sort(), sample.expectedIssues.map(issue => issue[0]).sort());
      for (const [rule, detail] of sample.expectedIssues) {
        assert.ok(issues.some(issue => issue.rule === rule && issue.detail.includes(detail)), rule + ': ' + detail);
      }
      const groups = Object.fromEntries([...issueSection.matchAll(/^### (error|warn|info)（(\d+) 条）$/gm)]
        .map(match => [match[1], +match[2]]));
      assert.deepEqual({ error: groups.error ?? 0, warn: groups.warn ?? 0, info: groups.info ?? 0 }, summary);
      if (issues.length === 0) assert.match(issueSection, /本次执行的检查项未产生差异条目。/);
      else {
        assert.equal([...issueSection.matchAll(/^  - 依据：.+$/gm)].length, issues.length);
        assert.equal([...issueSection.matchAll(/^  - 条款：.+$/gm)].length, issues.length);
      }
      const skippedSection = text.split('## 未执行的检查\n')[1]?.split(/^## |^---$/m)[0];
      assert.equal(typeof skippedSection, 'string');
      const skipped = [...skippedSection.matchAll(/^- `([^`]+)`：(.+)$/gm)]
        .map(match => ({ rule: match[1], reason: match[2] }));
      if (sample.goldenSkipDifference) {
        assert.equal(sample.expected.skippedCount, sample.goldenSkipDifference.original);
        assert.deepEqual(skipped.map(entry => entry.rule).sort(), sample.goldenSkipDifference.rules.toSorted());
      } else assert.equal(skipped.length, sample.expected.skippedCount);
      if (skipped.length === 0) assert.match(skippedSection, /规则集声明的全部检查项均已执行。/);
      else assert.ok(skippedSection.includes('以下 ' + skipped.length + ' 项检查未执行'));
      const actual = { tool: sample.tool, issueCount: issues.length, summary, skippedCount: skipped.length };
      if ('cleanCount' in sample.expected) {
        actual.cleanCount = +/^- 已执行且无差异：(\d+) 项$/m.exec(text)?.[1];
        const cleanSection = text.split('## 已执行的检查（无差异）\n')[1]?.split(/^## /m)[0];
        assert.equal([...cleanSection.matchAll(/^- `([^`]+)`$/gm)].length, actual.cleanCount);
      }
      if ('warningsCount' in sample.expected) {
        assert.match(text, /未产生解析告警。/);
        actual.warningsCount = 0;
      }
      assert.deepEqual(actual, { ...sample.expected,
        skippedCount: sample.goldenSkipDifference?.rules.length ?? sample.expected.skippedCount });
      sample.officialGoldenMatched = actual.skippedCount === sample.expected.skippedCount;
      call.observed = { ...actual, issues, skipped };
    };
    for (const sample of samples) {
      await t.test(sample.name + '@' + sample.version, () => {
        assertReport(sample, 'initial');
        assertReport(sample, 'restored');
        assert.equal(stableReport(sample.restored.result.text), stableReport(sample.initial.result.text));
        sample.verified = true;
      });
    }
    for (const [file, digest] of Object.entries(originalHashes)) {
      assert.equal(sha(await readFile(join(first.pkg, file))), digest, file);
    }
    assert.equal(sha(await readFile(dependencyCatalog)), sha(catalogBytes));
    originalFilesUnchanged = true;
    verified = samples.every(sample => sample.verified);
    assert.equal(verified, true, 'all 52 members must have direct passing business evidence');
  });
