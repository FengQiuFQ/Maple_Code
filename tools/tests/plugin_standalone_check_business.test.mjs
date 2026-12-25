import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const { cases } = JSON.parse(await readFile(new URL('./plugin_standalone_check.cases.json', import.meta.url)));
const stable = text => text.replace(/^- 检查时间：.+$/m, '- 检查时间：<timestamp>');
const section = (text, heading) => text.split(heading + '\n')[1]?.split(/^## |^---$/m)[0];

function assertReport(row, result, expected, args) {
  assert.equal(result.isError, undefined);
  const text = result.text;
  assert.equal(typeof text, 'string');
  assert.ok(text.startsWith('# ' + row.name + ' 检查结果\n'));
  assert.ok(text.includes('\n- 检查对象：' + (args.file ?? '(内联材料)') + '\n'));
  assert.ok(text.includes('\n- 规则集版本：' + row.rulesetVersion + '\n'));
  const statistics = /^- 统计：错误 (\d+) · 提示 (\d+) · 参考 (\d+)$/m.exec(text);
  assert.ok(statistics, 'summary');
  const summary = { error: +statistics[1], warn: +statistics[2], info: +statistics[3] };
  const issueSection = section(text, '## 差异明细');
  assert.equal(typeof issueSection, 'string');
  const issues = [...issueSection.matchAll(/^- `([^`]+)` (.+)$/gm)].map(match => ({ rule: match[1], detail: match[2] }));
  assert.deepEqual(issues.map(issue => issue.rule).sort(), row.issues.map(issue => issue[0]).toSorted());
  for (const [rule, detail] of row.issues) assert.ok(issues.some(issue => issue.rule === rule && issue.detail.includes(detail)), rule + ': ' + detail);
  const groups = Object.fromEntries([...issueSection.matchAll(/^### (error|warn|info)（(\d+) 条）$/gm)].map(match => [match[1], +match[2]]));
  assert.deepEqual({ error: groups.error ?? 0, warn: groups.warn ?? 0, info: groups.info ?? 0 }, summary);
  assert.equal([...issueSection.matchAll(/^  - 依据：.+$/gm)].length, issues.length);
  assert.equal([...issueSection.matchAll(/^  - 条款：.+$/gm)].length, issues.length);
  if (issues.length === 0) assert.match(issueSection, /本次执行的检查项未产生差异条目。/);
  const skippedSection = section(text, '## 未执行的检查');
  assert.equal(typeof skippedSection, 'string');
  const skipped = [...skippedSection.matchAll(/^- `([^`]+)`：(.+)$/gm)].map(match => ({ rule: match[1], reason: match[2] }));
  if (skipped.length === 0) assert.match(skippedSection, /规则集声明的全部检查项均已执行。/);
  else assert.ok(skippedSection.includes('以下 ' + skipped.length + ' 项检查未执行'));
  const observed = { tool: row.tool, issueCount: issues.length, summary, skippedCount: skipped.length };
  if ('cleanCount' in expected) {
    observed.cleanCount = +/^- 已执行且无差异：(\d+) 项$/m.exec(text)?.[1];
    assert.equal([...section(text, '## 已执行的检查（无差异）').matchAll(/^- `([^`]+)`$/gm)].length, observed.cleanCount);
  }
  if ('warningsCount' in expected) {
    assert.match(text, /未产生解析告警。/);
    observed.warningsCount = 0;
  }
  // A release version in the original golden is manifest metadata, not tool output.
  const { version, ...businessExpected } = expected;
  assert.deepEqual(version === undefined ? {} : { version }, row.goldenMetadata ?? {});
  if (version !== undefined) assert.equal(version, row.version);
  assert.deepEqual(observed, businessExpected);
  return { ...observed, issues, skipped };
}

test('fixed standalone market checkers reproduce their own quickstarts across restart',
  { concurrency: 4, timeout: 60_000 }, async t => {
    assert.equal(cases.length, 21);
    assert.equal(new Set(cases.map(row => row.name)).size, cases.length);
    const records = cases.map(row => ({ name: row.name, version: row.version, suiteVersion: row.suiteVersion,
      archive: row.archive, tool: row.tool, sample: row.sample, verified: false, transcript: [] }));
    t.after(async () => {
      if (!process.env.MAPLE_STANDALONE_CHECK_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_STANDALONE_CHECK_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_STANDALONE_CHECK_EVIDENCE_DIR, 'business.json'), JSON.stringify({
        verified: records.every(record => record.verified), expectedMembers: cases.length, records,
      }, null, 2) + '\n');
    });
    await Promise.all(cases.map((row, index) => t.test(row.name + '@' + row.version,
      { skip: !available(row.archive) }, async t => {
        const record = records[index];
        try {
          let before, expected, args;
          const first = await open(t, row.archive, async pkg => {
            const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
            assert.equal(manifest.name, row.name);
            assert.equal(manifest.version, row.version);
            assert.equal(manifest.main, row.main);
            assert.deepEqual(manifest.dependencies ?? {}, {});
            assert.equal(sha256(await readFile(join(pkg, row.main))), row.sourceSha256);
            const material = await readFile(join(pkg, row.sample), 'utf8');
            assert.equal(sha256(material), row.sampleSha256);
            const expectedBytes = await readFile(join(pkg, 'samples/quickstart/expected/result.json'));
            assert.equal(sha256(expectedBytes), row.expectedSha256);
            expected = JSON.parse(expectedBytes);
            args = row.fileArguments ? { file: join(pkg, row.sample), ...row.fileArguments } : { material };
            before = await originalHashes(pkg);
            Object.assign(record, { sampleSha256: row.sampleSha256, expected,
              goldenMetadata: row.goldenMetadata ?? {}, arguments: args, originalSha256: before });
          }, row.hostIssues, { offlineImports: true });
          record.transcript.push({ op: 'init', result: first.init });
          assert.deepEqual(first.init.tools.map(tool => tool.function.name), [row.tool]);
          assert.deepEqual(first.init.commands.map(command => command.name), row.commands);
          const invoke = async (host, phase) => {
            const result = await host.tool(row.tool, args);
            record.transcript.push({ op: 'tool', phase, name: row.tool, arguments: args, result });
            const observed = assertReport(row, result, expected, args);
            return { result, observed };
          };
          const initial = await invoke(first, 'initial');
          await first.close();
          const restored = await first.restart();
          record.transcript.push({ op: 'restart', result: restored.init });
          for (const field of ['tools', 'commands', 'schema', 'config', 'registeredSkills', 'issues']) {
            assert.deepEqual(restored.init[field], first.init[field], 'restored ' + field);
          }
          const repeated = await invoke(restored, 'restored');
          assert.equal(stable(repeated.result.text), stable(initial.result.text));
          await restored.close();
          for (const [file, digest] of Object.entries(before)) assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
          Object.assign(record, { verified: true, originalFilesUnchanged: true,
            originalFileCount: Object.keys(before).length, restartReportIdenticalExceptTimestamp: true,
            observed: initial.observed });
        } catch (error) {
          record.failure = error.message;
          throw error;
        }
      })));
  });
