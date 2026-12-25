import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const cases = [
  { name: 'dsh-transcript-import', version: '0.1.0', issues: [],
    archive: ['dsh-transcript-import-0.1.0.tgz', 'sha512-Lz9oQAxC7Op7fzw5rKjSrmZgQJThc1g+s4jkPgq/FiBD680VmHlgdatbOCcub/cmeJVJ9kbRTD0aati9asf4Hg=='] },
  { name: 'dshgo-transcript-import', version: '0.1.11', issues: ['exceeds 24 characters for locale zh-Hans; truncated'],
    archive: ['dshgo-transcript-import-0.1.11.tgz', 'sha512-nalTIilOJqhYEHN3uWP6wOZ9cPzPZVh6PMAmMPVSCACb6AeagDngc/RHuL4jbjFKrfL1z07sY/aj+Q5ibSfHmQ=='] },
];
const json = value => JSON.stringify(value) + '\n';
const user = content => ({ role: 'user', content });
const assistant = content => ({ role: 'assistant', content });
const generic = (messages = [user('alpha'), assistant('beta')], title = 'Imported source') => ({ title, messages });
const jsonl = rows => rows.map(json).join('');
const order = [assistant('leading answer'), user('first question'), user('second question'), assistant('answer'), user('last question')];
const nestedChatbox = [
  { type: 'session', session: { id: 'synthetic-47', name: 'Manual title' } },
  { type: 'thread', thread: { name: 'Automatic title' } },
  ...[user('question'), assistant('answer')].map(message => ({ type: 'message', message: { message: {
    id: 'synthetic-' + message.role, role: message.role, contentParts: [{ type: 'text', text: message.content }],
  } } })),
];
const fixtures = {
  'basic.json': json(generic()),
  'order.json': json(generic(order)),
  'whitespace.json': json(generic([user('  alpha\n\n'), assistant('\t beta ')])),
  'derived.json': json({ messages: [user('a'.repeat(25) + '\nsecond line'), assistant('beta')] }),
  'assistant-only.json': json({ messages: [assistant('only answer')] }),
  'format.json': json({ format: 'dsh-transcript/1', title: 'Native text', messages: [
    { role: 'user', text: 'alpha', reasoning: '', notes: [] }, { role: 'assistant', text: 'beta', images: [], files: [] },
  ] }),
  'deepseek.json': json({ title: 'DeepSeek text', messages: [
    { id: 'synthetic-user', role: 'USER', fragments: [{ type: 'REQUEST', content: 'alpha' }] },
    { id: 'synthetic-assistant', role: 'ASSISTANT', fragments: [{ type: 'RESPONSE', content: 'beta' }] },
  ] }),
  'parts.json': json(generic([{ role: 'user', content: [{ type: 'input_text', text: 'one' }, { type: 'text', text: 'two' }] }, assistant('beta')])),
  'metadata.json': json({ ...generic(), id: 'synthetic-root', created_at: 1, messages: [
    { ...user('alpha'), id: 'synthetic-user', createdAt: 2, reasoning_content: '', tool_calls: [] }, assistant('beta'),
  ] }),
  'limit-messages.json': json(generic(Array.from({ length: 500 }, (_, index) => user('text ' + index)))),
  'limit-bytes.json': json(generic([user('x'.repeat(512 * 1024))])),
  'limit-title.json': json(generic(undefined, 't'.repeat(256))),
  'too-many.json': json(generic(Array.from({ length: 501 }, () => user('text')))),
  'too-many-bytes.json': json(generic([user('中'.repeat(174763))])),
  'too-long-title.json': json(generic(undefined, '😀'.repeat(129))),
  'empty.json': json(generic([])),
  'blank.json': json(generic([user(' ')])),
  'unknown-role.json': json(generic([user('alpha'), { role: 'tool', content: 'result' }])),
  'reasoning.json': json(generic([user('alpha'), { ...assistant('beta'), reasoning_content: 'private thought' }])),
  'native-reasoning.json': json({ format: 'dsh-transcript/1', messages: [{ role: 'assistant', text: 'beta', reasoning: 'thought' }] }),
  'notes.json': json({ format: 'dsh-transcript/1', messages: [{ role: 'user', text: 'alpha', notes: ['tool action'] }] }),
  'attachment.json': json(generic([{ ...user('alpha'), attachments: [{ path: 'synthetic.txt' }] }])),
  'native-image.json': json({ format: 'dsh-transcript/1', messages: [{ role: 'user', text: 'alpha', images: ['synthetic.png'] }] }),
  'image-block.json': json(generic([{ role: 'user', content: [{ type: 'image_url', image_url: { url: 'https://synthetic.invalid/a.png' } }] }])),
  'tool-block.json': json(generic([{ role: 'assistant', content: [{ type: 'tool_use', id: 'synthetic-tool', name: 'synthetic' }] }])),
  'unknown-block.json': json(generic([{ role: 'user', content: [{ type: 'custom', text: 'hidden' }] }])),
  'lost-fragment.json': json({ messages: [{ role: 'USER', fragments: [{ type: 'REQUEST', content: 'alpha' }, { type: 'FILE', files: [] }] }] }),
  'fragment-whitespace.json': json({ messages: [{ role: 'USER', fragments: [{ type: 'REQUEST', content: ' alpha ' }] }] }),
  'mixed-deepseek.json': json({ messages: [{ role: 'USER', fragments: [{ type: 'REQUEST', content: 'alpha' }] }, assistant('would be omitted')] }),
  'unknown-message.json': json(generic([{ ...user('alpha'), alternate: 'hidden answer' }])),
  'branch.json': json({ ...generic(), mapping: { synthetic: {} } }),
  'unknown-format.json': json({ ...generic(), format: 'custom/1' }),
  'malformed.json': '{ synthetic broken JSON\n',
  'markdown.md': '# Synthetic\n\n## 对话\n\n## 🧑 用户\n\nalpha\n\n## 🤖 AI\n\nbeta\n',
  'stripped.md': '## 对话\n## 🧑 用户\nalpha\n<details><summary>other</summary>hidden</details>\n## 🤖 AI\nbeta',
  'lost.md': 'ignored content\n## 对话\n## 🧑 用户\nalpha\n## 🤖 AI\nbeta',
  'unknown.md': '## 对话\n## 🧑 用户\nalpha\n## system\nwrong\n## 🤖 AI\nbeta',
  'title-emoji.json': json({ messages: [user('a'.repeat(23) + '🌿'), assistant('beta')] }),
  'nested.jsonl': jsonl(nestedChatbox),
  'flat.jsonl': jsonl([{ type: 'session', name: 'Flat title' }, user('alpha'), assistant('beta')]),
  'bad-row.jsonl': jsonl(nestedChatbox) + '{ synthetic broken row\n',
  'multi-session.jsonl': jsonl([...nestedChatbox, { type: 'session', name: 'second' }]),
  'multi-thread.jsonl': jsonl([...nestedChatbox, { type: 'thread', name: 'second' }]),
  'unknown-row.jsonl': jsonl([...nestedChatbox, { type: 'custom', content: 'lost' }]),
  'chatbox-tool.jsonl': jsonl([{ role: 'assistant', contentParts: [{ type: 'tool', text: 'tool output' }] }]),
  'chatbox-role.jsonl': jsonl([user('alpha'), { role: 'system', content: 'lost' }]),
  'chatbox-ambiguous.jsonl': jsonl([{ role: 'user', content: 'alpha', text: 'different' }]),
  'chatbox-header-hidden.jsonl': jsonl([{ type: 'thread', thread: { name: 'title' }, session: { messages: [user('hidden')] } }, user('alpha')]),
  'chatbox-invalid-title.jsonl': jsonl([{ type: 'session', name: { text: 'hidden' } }, user('alpha')]),
  'chatbox-message-type.jsonl': jsonl([{ type: 'message', message: { type: 'tool', role: 'assistant', content: 'hidden tool result' } }]),
  'chatbox-empty-alias.jsonl': jsonl([{ type: 'session', name: 'alpha' }, { role: 'user', content: '', text: null, contentParts: [{ type: 'text', text: 'alpha' }] }]),
};
const negatives = ['too-many.json', 'too-many-bytes.json', 'too-long-title.json', 'empty.json', 'blank.json',
  'unknown-role.json', 'reasoning.json', 'native-reasoning.json', 'notes.json', 'attachment.json', 'native-image.json',
  'image-block.json', 'tool-block.json', 'unknown-block.json', 'lost-fragment.json', 'fragment-whitespace.json',
  'mixed-deepseek.json', 'unknown-message.json', 'branch.json', 'unknown-format.json', 'malformed.json',
  'stripped.md', 'lost.md', 'unknown.md'];

async function call(host, record, args, grants = { transcriptPreview: true, transcriptImport: true }, name = 'transcript_import', op = 'tool') {
  const params = { name, arguments: args, sessionId: 'synthetic-import-47', ...grants };
  try {
    const result = await host.request(op, params);
    const snapshot = result.transcriptImport;
    record.calls.push({ params, result: snapshot ? { title: snapshot.title, messages: snapshot.messages.length,
      bodyBytes: snapshot.messages.reduce((sum, message) => sum + Buffer.byteLength(message.content), 0),
      sha256: sha256(Buffer.from(JSON.stringify(snapshot))) } : result });
    return result;
  } catch (error) {
    record.calls.push({ params, error: error.message });
    throw error;
  }
}

test('pinned transcript packages prepare strict text imports without entering upstream writers',
  { concurrency: 2, timeout: 90_000 }, async t => {
    const records = cases.map(row => ({ name: row.name, version: row.version, verified: false, calls: [] }));
    t.after(async () => {
      if (!process.env.MAPLE_IMPORT_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_IMPORT_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_IMPORT_EVIDENCE_DIR, 'business.json'), json({
        verified: records.every(record => record.verified), originalScriptsExecuted: false,
        pluginNetworkCalls: 0, pluginSubprocesses: 0, modelCalls: 0, originalSessionWrites: 0, records,
      }));
    });
    await Promise.all(cases.map((row, index) => t.test(row.name + '@' + row.version,
      { skip: !available(row.archive) }, async t => {
        const record = records[index];
        let before, project, original;
        const host = await open(t, row.archive, async pkg => {
          const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
          assert.equal(manifest.name, row.name);
          assert.equal(manifest.version, row.version);
          original = await originalHashes(pkg);
          assert.equal(Object.keys(original).length, 5);
          record.originalSha256 = original;
        }, row.issues, { offlineImports: true, prepareProject: async directory => {
          project = directory;
          await mkdir(join(project, 'transcripts'));
          for (const [name, text] of Object.entries(fixtures)) await writeFile(join(project, 'transcripts', name), text);
          before = await originalHashes(project);
          record.projectSha256 = before;
        } });
        const schema = host.init.tools.find(tool => tool.function.name === 'transcript_import').function.parameters;
        assert.deepEqual(schema.properties.dryRun.enum, [true]);
        assert.equal(schema.additionalProperties, false);
        const expect = async (file, expected, title) => {
          const result = await call(host, record, { path: 'transcripts/' + file, dryRun: false, ...(title === undefined ? {} : { title }) });
          assert.deepEqual(result, { transcriptImport: expected });
        };
        await expect('basic.json', generic());
        await expect('basic.json', generic(undefined, 'Override'), ' Override ');
        await expect('order.json', generic(order));
        await expect('whitespace.json', generic([user('  alpha\n\n'), assistant('\t beta ')]));
        await expect('derived.json', { title: 'a'.repeat(24) + '…', messages: [user('a'.repeat(25) + '\nsecond line'), assistant('beta')] });
        await expect('assistant-only.json', { title: 'only answer', messages: [assistant('only answer')] });
        await expect('format.json', generic(undefined, 'Native text'));
        await expect('deepseek.json', generic(undefined, 'DeepSeek text'));
        await expect('parts.json', generic([user('one\n\ntwo'), assistant('beta')]));
        await expect('metadata.json', generic());
        await expect('limit-messages.json', generic(Array.from({ length: 500 }, (_, index) => user('text ' + index))));
        await expect('limit-bytes.json', generic([user('x'.repeat(512 * 1024))]));
        await expect('limit-title.json', generic(undefined, 't'.repeat(256)));
        await expect('markdown.md', generic(undefined, 'Synthetic'));
        await expect('title-emoji.json', generic([user('a'.repeat(23) + '🌿'), assistant('beta')], 'a'.repeat(23) + '…'));
        for (const path of negatives) await assert.rejects(() => call(host, record, { path: 'transcripts/' + path, dryRun: false }));
        if (row.name === 'dshgo-transcript-import') {
          await expect('nested.jsonl', generic([user('question'), assistant('answer')], 'Manual title'));
          await expect('flat.jsonl', generic(undefined, 'Flat title'));
          await expect('chatbox-empty-alias.jsonl', { title: 'alpha', messages: [user('alpha')] });
          for (const path of ['bad-row.jsonl', 'multi-session.jsonl', 'multi-thread.jsonl', 'unknown-row.jsonl',
            'chatbox-tool.jsonl', 'chatbox-role.jsonl', 'chatbox-ambiguous.jsonl', 'chatbox-header-hidden.jsonl',
            'chatbox-invalid-title.jsonl', 'chatbox-message-type.jsonl']) {
            await assert.rejects(() => call(host, record, { path: 'transcripts/' + path, dryRun: false }));
          }
          await assert.rejects(() => call(host, record, { dir: 'transcripts', dryRun: false }, undefined, 'transcript_batch_import'));
        } else await assert.rejects(() => call(host, record, { path: 'transcripts/nested.jsonl', dryRun: false }));
        for (const grants of [{}, { transcriptImport: true }, { transcriptPreview: true },
          { transcriptPreview: true, transcriptImport: false }]) {
          await assert.rejects(() => call(host, record, { path: 'transcripts/basic.json', dryRun: false }, grants));
        }
        for (const args of [{ path: '../basic.json', dryRun: false }, { path: 'transcripts/sub/basic.json', dryRun: false },
          { path: 'transcripts/basic.json', dryRun: false, title: 1 }, { path: 'transcripts/basic.json', dryRun: false, files: [] },
          { path: 'transcripts/basic.json', dryRun: false, __mapleTextSnapshot: true }]) {
          await assert.rejects(() => call(host, record, args));
        }
        await assert.rejects(() => call(host, record, { path: 'transcripts/basic.json', dryRun: false }, undefined, 'transcript_import', 'command'));
        const preview = await call(host, record, { path: 'transcripts/basic.json', dryRun: true }, { transcriptPreview: true });
        assert.match(preview.text, /预演完成/);
        assert.equal(preview.transcriptImport, undefined);
        assert.equal(preview.text.includes('alpha'), false);
        assert.deepEqual(await originalHashes(project), before);
        await host.close();
        const restored = await host.restart();
        assert.deepEqual(await call(restored, record, { path: 'transcripts/order.json', dryRun: false }), { transcriptImport: generic(order) });
        await restored.close();
        for (const [path, digest] of Object.entries(original)) assert.equal(sha256(await readFile(join(host.pkg, path))), digest);
        assert.deepEqual(await originalHashes(project), before);
        Object.assign(record, { verified: true, originalFilesUnchanged: true, projectFilesUnchanged: true, restartIdentical: true });
      })));
  });
