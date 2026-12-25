import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const archive = ['dsh-refkeeper-0.2.2.tgz',
  'sha512-SkTt14dEnf8Jg5hE4TSrMXCCdyZVKZCVc5KYtCsLKDx/SnHEGM6is0pI+nztltNTGG3Td/RIeCDxf8vhURyljg=='];
const issues = ['Unsupported host service: directoryPickerController',
  'Unsupported host service: fs', 'Web client contributions require the original web host'];

test('Refkeeper previews without saving, exports a seeded library and excludes quarantine across restart',
  { skip: !available(archive) }, async t => {
    const first = await open(t, archive, pkg => {
      const { roots, closure } = stageLocked(pkg);
      assert.deepEqual(roots, { '@modelcontextprotocol/server': '2.4.0', zod: '4.6.6' });
      assert.equal(Object.keys(closure).length, 5);
    }, issues, { offlineImports: true });
    const dir = join(first.workspace, 'refs');
    const capture = await first.tool('ref_capture', { title: 'Maple fixture preview', year: 2026 });
    assert.match(capture.text, /accepted: true · scope: model-only/);
    assert.match(capture.text, /Maple fixture preview/);
    assert.match((await first.tool('ref_export', { all: true })).text, /library is empty/);
    await assert.rejects(readFile(join(dir, 'refs.json')), { code: 'ENOENT' });

    // No registry lookup or fabricated verification. Use the plugin's v1 manual library format.
    const reference = { title: 'Maple fixture article', year: 2025, authors: ['Lee, Robin'], id: 'manual-one' };
    const library = JSON.stringify({ schemaVersion: 1, references: [reference] });
    const quarantine = JSON.stringify({ entries: [{ ...reference, id: 'other', title: 'Separate fixture' }] });
    await mkdir(dir, { recursive: true });
    await writeFile(join(dir, 'refs.json'), library);
    await writeFile(join(dir, 'quarantine.json'), quarantine);

    const exportFile = async (host, format, out, includeQuarantine = false) => {
      const reply = await host.tool('ref_export', { format, out, all: true, includeQuarantine });
      const body = await readFile(join(host.workspace, out), 'utf8');
      assert.match(reply.text, /^exported /);
      assert.ok(reply.text.includes('(' + Buffer.byteLength(body) + ' B)'));
      assert.match(body, /Maple fixture article/);
      assert.equal(body.includes('Separate fixture'), includeQuarantine);
      return body;
    };
    const bib = await exportFile(first, 'bibtex', 'refs/article.bib');
    assert.match(bib, /@article\{/i);
    const ris = await exportFile(first, 'ris', 'refs/all.ris', true);
    assert.equal(ris.match(/^TY\s+- /gm)?.length, 2);
    await assert.rejects(first.tool('ref_export', { format: 'ris', out: '../outside.ris', all: true }),
      /outside the workspace/);
    await first.close();
    const restored = await first.restart();
    assert.equal(await exportFile(restored, 'bibtex', 'refs/again.bib'), bib);
    assert.equal(await exportFile(restored, 'ris', 'refs/again.ris', true), ris);
    assert.equal(await readFile(join(dir, 'refs.json'), 'utf8'), library);
    assert.equal(await readFile(join(dir, 'quarantine.json'), 'utf8'), quarantine);
  });

test('Refkeeper reads only scoped usage metadata for status and ping and rejects incomplete histories',
  { skip: !available(archive) }, async t => {
    const first = await open(t, archive, pkg => stageLocked(pkg), issues, { offlineImports: true });
    const contexts = {
      'ref-meta-a': { sessionId: 'ref-meta-a', workspace: { label: 'Ref metadata A', key: 'ref-metadata-a' } },
      'ref-meta-b': { sessionId: 'ref-meta-b', workspace: { label: 'Ref metadata B', key: 'ref-metadata-b' } },
    };
    const command = (p, sessionId, args = 'status') => p.request('command',
      { name: 'refs', args, sessionId, hostContext: contexts[sessionId] });
    const ping = (p, sessionId) => p.request('tool',
      { name: 'ref_ping', arguments: {}, sessionId, hostContext: contexts[sessionId] });
    const emit = (sessionId, id) => first.request('event', { name: 'llm.usage', data: { sessionId,
      llm: { id, model: 'metadata-model', usage: { inputTokens: 7, outputTokens: 2 } } } });
    const status = await command(first, 'ref-meta-a');
    assert.match(status.text, /read seam: sessionQuery · 0 events · 0 turn\(s\)/);
    assert.equal(status.observesUsage, true);
    assert.deepEqual(await emit('ref-meta-a', 'a-run:0'), { accepted: true });
    assert.match((await command(first, 'ref-meta-a')).text,
      /read seam: sessionQuery · 3 events · 1 turn\(s\)/);
    assert.match((await command(first, 'ref-meta-b')).text,
      /read seam: sessionQuery · 0 events · 0 turn\(s\)/);
    assert.deepEqual(await emit('ref-meta-b', 'b-run:0'), { accepted: true });
    assert.deepEqual(await emit('ref-meta-a', 'a-run:1'), { accepted: true });
    assert.match((await command(first, 'ref-meta-a')).text,
      /read seam: sessionQuery · 5 events · 1 turn\(s\)/);
    assert.match((await command(first, 'ref-meta-b')).text,
      /read seam: sessionQuery · 3 events · 1 turn\(s\)/);
    const a = await ping(first, 'ref-meta-a');
    const b = await ping(first, 'ref-meta-b');
    assert.match(a.text, /turns: 1 total/);
    assert.match(b.text, /turns: 1 total/);
    assert.match(a.text, /workspace write: ok/);
    assert.match(b.text, /workspace write: ok/);
    const aDir = /^cwd: (.+)$/m.exec(a.text)?.[1];
    const bDir = /^cwd: (.+)$/m.exec(b.text)?.[1];
    assert.ok(aDir && bDir);
    assert.notEqual(aDir, bDir);
    for (const directory of [aDir, bDir]) {
      assert.equal(dirname(dirname(directory)), dirname(first.workspace));
      const probe = JSON.parse(await readFile(join(directory, '.refkeeper/probe.json'), 'utf8'));
      assert.deepEqual(Object.keys(probe), ['at']);
      assert.ok(Number.isFinite(Date.parse(probe.at)));
      await assert.rejects(readFile(join(directory, 'refs/refs.json')), { code: 'ENOENT' });
    }
    const capture = await command(first, 'ref-meta-a', 'capture --scope=all --dry-run');
    assert.match(capture.text, /read via sessionQuery/);
    assert.match(capture.text, /scanned: 0 message\(s\), 0 chars/);
    assert.match(capture.text, /candidates: 0/);
    await assert.rejects(command(first, 'ref-meta-unknown'), /^Error: Session history unavailable$/);
    const probeBefore = await readFile(join(aDir, '.refkeeper/probe.json'));
    // Use only the normal usage ingress; no transcript or history is constructed.
    for (let index = 0; index < 42; ++index) {
      assert.deepEqual(await emit('ref-meta-a', 'a-overflow-' + index + ':0'), { accepted: true });
    }
    await assert.rejects(command(first, 'ref-meta-a'), /^Error: Session history unavailable$/);
    await assert.rejects(ping(first, 'ref-meta-a'), /^Error: Session history unavailable$/);
    assert.deepEqual(await readFile(join(aDir, '.refkeeper/probe.json')), probeBefore);
    assert.match((await command(first, 'ref-meta-b')).text,
      /read seam: sessionQuery · 3 events · 1 turn\(s\)/);
    await first.close();
    const restarted = await first.restart();
    assert.match((await command(restarted, 'ref-meta-a')).text,
      /read seam: sessionQuery · 0 events · 0 turn\(s\)/);
    assert.deepEqual(await readFile(join(aDir, '.refkeeper/probe.json')), probeBefore);
    await restarted.close();
    t.diagnostic('scoped status: A=5 events/1 turn, B=3 events/1 turn; capture=0 messages/0 chars/0 candidates');
    t.diagnostic('42 further usage rounds truncate A; status/ping reject; B remains 3 events; restart has 0 events');
  });
