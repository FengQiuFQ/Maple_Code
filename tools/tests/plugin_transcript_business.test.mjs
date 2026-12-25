import assert from 'node:assert/strict';
import { lstat, mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const cases = [
  { name: 'dsh-transcript-import', version: '0.1.0', files: 5, issues: [], tools: ['transcript_import'],
    archive: ['dsh-transcript-import-0.1.0.tgz', 'sha512-Lz9oQAxC7Op7fzw5rKjSrmZgQJThc1g+s4jkPgq/FiBD680VmHlgdatbOCcub/cmeJVJ9kbRTD0aati9asf4Hg=='] },
  { name: 'dshgo-transcript-import', version: '0.1.11', files: 5,
    issues: ['exceeds 24 characters for locale zh-Hans; truncated'], tools: ['transcript_import', 'transcript_batch_import'],
    archive: ['dshgo-transcript-import-0.1.11.tgz', 'sha512-nalTIilOJqhYEHN3uWP6wOZ9cPzPZVh6PMAmMPVSCACb6AeagDngc/RHuL4jbjFKrfL1z07sY/aj+Q5ibSfHmQ=='] },
];
const asJson = value => JSON.stringify(value, null, 2) + '\n';
const fixtures = {
  'basic.json': asJson({ title: '合成温室预览', messages: [
    { role: 'user', content: 'alpha' }, { role: 'assistant', content: 'beta' },
  ] }),
  'deepseek.json': asJson({ title: '合成附件预览', messages: [
    { role: 'USER', fragments: [{ type: 'REQUEST', content: '浇水。' }, { type: 'FILE', files: [
      { file_name: 'synthetic.docx', file_size: 2048, is_image: false },
    ] }] },
    { role: 'ASSISTANT', fragments: [{ type: 'THINK', content: '先看土。' }, { type: 'RESPONSE', content: '周三浇。' }] },
  ] }),
  'format.json': asJson({ format: 'dsh-transcript/1', title: '合成格式预览', messages: [
    { role: 'user', text: 'one' }, { role: 'assistant', text: 'two', reasoning: 'why', notes: ['note'] },
  ] }),
  'garden.md': '# 合成 Markdown\n\n## 对话\n\n## 🧑 用户\n\nWater basil.\n\n' +
    '![synthetic.png](images/synthetic.png)\n\n' +
    '📎 **附件（导出包未包含原文件）**：`synthetic.docx` · 2 KiB · 非图片\n\n' +
    '## 🤖 AI\n\n<details><summary>思考链</summary>Check soil.</details>\n\nUse a checklist.\n',
  'malformed.json': '{ broken-json\n',
  'no-turns.json': asJson({ messages: [{ role: 'assistant', content: 'orphan' }] }),
  'ignored.txt': 'synthetic ignored file\n',
};
const chatbox = [
  { type: 'session', session: { id: 'synthetic-chatbox-45', name: '合成手工标题' } },
  { type: 'thread', thread: { name: '合成自动线程标题' } },
  { type: 'message', message: { message: { role: 'user', contentParts: [{ type: 'text', text: 'check' }] } } },
  { type: 'message', message: { message: { role: 'assistant', contentParts: [
    { type: 'reasoning', text: 'plan' }, { type: 'text', text: 'done' },
  ] } } },
].map(value => JSON.stringify(value)).join('\n') + '\n{ malformed-synthetic-row\n';
const examples = [
  { path: 'transcripts/basic.json', title: '合成温室预览', kind: 'generic-messages', tokens: 3, chars: 9 },
  { path: 'transcripts/deepseek.json', title: '合成附件预览', kind: 'deepseek-client-export', tokens: 11, chars: 11, files: 1 },
  { path: 'transcripts/format.json', title: '合成格式预览', kind: 'dsh-transcript/1', tokens: 4, chars: 13 },
  { path: 'transcripts/garden.md', title: '合成 Markdown', kind: 'markdown-export', tokens: 12, chars: 39, images: 1, files: 1 },
];
const absent = path => assert.rejects(lstat(path), { code: 'ENOENT' });

async function request(host, record, phase, op, params = {}) {
  try {
    const result = await host.request(op, params);
    record.transcript.push({ phase, op, params, result });
    return result;
  } catch (error) {
    record.transcript.push({ phase, op, params, error: error.message });
    throw error;
  }
}

const tool = (host, record, phase, name, args, grant = true) => request(host, record, phase, 'tool', {
  name, arguments: args, sessionId: 'synthetic-transcript-45', ...(grant === null ? {} : { transcriptPreview: grant }),
});

async function denied(host, record, phase, name, args, grant = true, pattern) {
  let message;
  await assert.rejects(() => tool(host, record, phase, name, args, grant), error => {
    message = error.message;
    assert.ok(message.length > 0);
    if (pattern) assert.match(message, pattern);
    return true;
  });
  return message;
}

function checkPreview(result, row) {
  assert.match(result.text, new RegExp('来源格式 ' + row.kind.replaceAll('/', '\\/') + '，1 轮 / 2 条消息'));
  assert.ok(result.text.includes(`${row.tokens} tokens（${row.chars} 字符）`));
  assert.equal(result.text.includes('dryRun=false'), false);
  assert.equal(result.text.includes('已导入 '), false);
  const view = result.meta?.['dsh-go/view'];
  assert.deepEqual(view, { type: 'stack', title: '预演：' + row.title, children: [
    { type: 'row', children: [
      { type: 'metric', label: '轮次', value: '1' },
      { type: 'metric', label: '消息', value: '2' },
      { type: 'metric', label: '约', value: `${row.tokens} tok` },
    ] },
    { type: 'text', tone: 'muted', text: '来源：' + row.kind },
  ] });
  if (row.files) {
    assert.ok(result.text.includes(`含 ${row.files} 个文件附件`));
    assert.ok(result.text.includes('synthetic.docx'));
  }
  if (row.images) assert.ok(result.text.includes(`含 ${row.images} 张附件图片`));
}

async function observe(host, row, record, phase) {
  const previews = [];
  for (const example of examples) {
    const result = await tool(host, record, phase, 'transcript_import', { path: example.path, dryRun: true });
    checkPreview(result, example);
    previews.push(result);
  }
  const overridden = await tool(host, record, phase, 'transcript_import', {
    path: 'transcripts/basic.json', dryRun: true, title: '合成覆盖标题',
  });
  checkPreview(overridden, { ...examples[0], title: '合成覆盖标题' });
  const parserErrors = [
    await denied(host, record, phase, 'transcript_import', { path: 'transcripts/malformed.json', dryRun: true }, true,
      row.name === 'dsh-transcript-import' ? /记录文件/ : /没有找到 user\/assistant 消息行/),
    await denied(host, record, phase, 'transcript_import', { path: 'transcripts/no-turns.json', dryRun: true }, true,
      /没有可导入的对话轮次/),
    await denied(host, record, phase, 'transcript_import', { path: 'transcripts/missing.json', dryRun: true }),
  ];
  const boundaries = [];
  for (const grant of [null, false]) {
    boundaries.push(await denied(host, record, phase, 'transcript_import', { path: 'transcripts/basic.json', dryRun: true }, grant,
      /^Transcript preview not granted$/));
  }
  boundaries.push(await denied(host, record, phase, 'transcript_import', {
    path: 'transcripts/basic.json', dryRun: true, transcriptPreview: true,
  }, null, /^Transcript preview not granted$/));
  for (const dryRun of [undefined, false, 'true']) {
    const args = { path: 'transcripts/basic.json', ...(dryRun === undefined ? {} : { dryRun }) };
    boundaries.push(await denied(host, record, phase, 'transcript_import', args, true, /^Transcript preview requires dryRun=true$/));
  }
  for (const path of ['../basic.json', 'transcripts/../basic.json', 'transcripts/sub/basic.json',
    'transcripts/ignored.txt', 'D:/synthetic-outside.json']) {
    boundaries.push(await denied(host, record, phase, 'transcript_import', { path, dryRun: true }, true,
      /^Invalid transcript preview path$/));
  }
  boundaries.push(await denied(host, record, phase, 'transcript_import', {
    path: 'transcripts/basic.json', dryRun: true, files: ['synthetic.docx'],
  }, true, /^Unsupported preview argument$/));
  let jsonl, batch, filtered;
  if (row.name === 'dshgo-transcript-import') {
    jsonl = await tool(host, record, phase, 'transcript_import', { path: 'transcripts/chatbox.jsonl', dryRun: true });
    checkPreview(jsonl, { title: '合成手工标题', kind: 'dsh-transcript/1', tokens: 4, chars: 13 });
    assert.ok(jsonl.text.includes('有一行不是合法 JSON，已跳过'));
    assert.equal(jsonl.meta['dsh-go/view'].title.includes('合成自动线程标题'), false);
    batch = await tool(host, record, phase, 'transcript_batch_import', { dir: 'transcripts', dryRun: true,
      only: ['basic', 'chatbox', 'malformed'], extensions: ['.json', '.jsonl'], limit: 3 });
    assert.match(batch.text, /共 3 份，成功 0，失败 1，跳过 0/);
    assert.ok(batch.text.includes('◌ basic.json：1 轮 / 2 条'));
    assert.ok(batch.text.includes('◌ chatbox.jsonl：1 轮 / 2 条'));
    assert.ok(batch.text.includes('✘ malformed.json：'));
    assert.equal(batch.meta, undefined);
    assert.equal(batch.text.includes('dryRun=false'), false);
    filtered = await tool(host, record, phase, 'transcript_batch_import', { dir: 'transcripts', dryRun: true,
      only: ['basic', 'chatbox'], skip: ['chatbox'], limit: 1 });
    assert.match(filtered.text, /共 1 份，成功 0，失败 0，跳过 0/);
    assert.ok(filtered.text.includes('◌ basic.json：1 轮 / 2 条'));
    boundaries.push(await denied(host, record, phase, 'transcript_batch_import', { dir: 'transcripts', dryRun: false }, true,
      /^Transcript preview requires dryRun=true$/));
    boundaries.push(await denied(host, record, phase, 'transcript_batch_import', { dir: 'transcripts', dryRun: true }, null,
      /^Transcript preview not granted$/));
    boundaries.push(await denied(host, record, phase, 'transcript_batch_import', { dir: 'transcripts/sub', dryRun: true }, true,
      /^Invalid transcript preview path$/));
  }
  assert.deepEqual(await request(host, record, phase, 'prompts', {
    scope: { sessionId: 'synthetic-transcript-45' }, toolStep: 0,
  }), { sections: [], context: [] });
  assert.deepEqual((await request(host, record, phase, 'skills.list')).skills, []);
  return { previews, overridden, parserErrors, boundaries, ...(jsonl ? { jsonl, batch, filtered } : {}) };
}

test('fixed transcript packages preserve original parsing and native cards in explicit read-only previews',
  { concurrency: 2, timeout: 60_000 }, async t => {
    const records = cases.map(row => ({ name: row.name, version: row.version, archive: row.archive,
      verified: false, transcript: [] }));
    t.after(async () => {
      if (!process.env.MAPLE_TRANSCRIPT_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_TRANSCRIPT_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_TRANSCRIPT_EVIDENCE_DIR, 'business.json'), asJson({
        verified: records.every(row => row.verified), originalScriptsExecuted: false,
        pluginNetworkCalls: 0, pluginSubprocesses: 0, modelCalls: 0, sessionWrites: 0, records,
      }));
    });
    await Promise.all(cases.map((row, index) => t.test(row.name + '@' + row.version,
      { skip: !available(row.archive) }, async t => {
        const record = records[index];
        let originals, project, beforeProject;
        const projectInputs = { ...fixtures, ...(row.name === 'dshgo-transcript-import' ? { 'chatbox.jsonl': chatbox } : {}) };
        record.projectInputs = projectInputs;
        try {
          const host = await open(t, row.archive, async pkg => {
            const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
            assert.equal(manifest.name, row.name);
            assert.equal(manifest.version, row.version);
            assert.equal(manifest.main, './lib/plugin.js');
            originals = await originalHashes(pkg);
            assert.equal(Object.keys(originals).length, row.files);
            record.originalSha256 = originals;
          }, row.issues, { offlineImports: true, prepareProject: async directory => {
            project = directory;
            await mkdir(join(project, 'transcripts'));
            for (const [path, text] of Object.entries(projectInputs)) await writeFile(join(project, 'transcripts', path), text);
            beforeProject = await originalHashes(project);
            record.projectSha256 = beforeProject;
          } });
          assert.ok(project);
          record.transcript.push({ op: 'init', result: host.init });
          assert.deepEqual(host.init.tools.map(tool => tool.function.name).sort(), [...row.tools].sort());
          const first = await observe(host, row, record, 'initial');
          assert.deepEqual(await originalHashes(project), beforeProject);
          await absent(join(project, 'transcript-batch-report.json'));
          await absent(join(project, 'transcripts', 'images', 'synthetic.png'));
          await host.close();
          const restored = await host.restart();
          record.transcript.push({ op: 'restart', result: restored.init });
          for (const key of ['tools', 'commands', 'config', 'registeredSkills', 'registeredPrompts', 'issues']) {
            assert.deepEqual(restored.init[key], host.init[key]);
          }
          assert.deepEqual(await observe(restored, row, record, 'restored'), first);
          assert.deepEqual(await originalHashes(project), beforeProject);
          await absent(join(project, 'transcript-batch-report.json'));
          await restored.close();
          for (const [path, digest] of Object.entries(originals)) assert.equal(sha256(await readFile(join(host.pkg, path))), digest);
          Object.assign(record, { verified: true, originalFilesUnchanged: true, projectFilesUnchanged: true,
            originalFileCount: row.files, projectFileCount: Object.keys(beforeProject).length,
            projectReportAbsent: true, sourceImageBytesAbsent: true, restartIdentical: true,
            toolCalls: record.transcript.filter(row => row.op === 'tool').length });
        } catch (error) {
          record.failure = error.message;
          throw error;
        }
      })));
  });
