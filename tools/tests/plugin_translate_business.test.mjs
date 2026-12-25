import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const spec = ['dsh-translate-0.3.20.tgz',
  'sha512-n64ZOZ/oGPBaKxS3TpRdSJeSOxs86fokvVBOOthDPk4NOFFtDm1v5W3zuNAQMZZGHaInKlOUYCnEsLPl2XIpvA=='];
const issues = ['Web client contributions require the original web host'];

test('translate original config, glossary, batching and supplied-answer verification run locally across restart',
  { skip: !available(spec), timeout: 20000 }, async t => {
    const report = { package: spec, originals: {}, starts: [], transcript: [], verified: false,
      entryPoints: { compatibilityAdded: ['translate_prepare', 'translate_validate'],
        originalWebTranslationAvailable: false }, modelCalls: 0 };
    t.after(async () => {
      const directory = process.env.MAPLE_TRANSLATE_EVIDENCE_DIR;
      if (!directory) return;
      await mkdir(directory, { recursive: true });
      await writeFile(join(directory, 'business.json'), JSON.stringify(report, null, 2) + '\n');
    });
    let p = await open(t, spec, async pkg => {
      report.originals = await originalHashes(pkg);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.equal(manifest.name, 'dsh-translate');
      assert.equal(manifest.version, '0.3.20');
      report.dependencies = stageLocked(pkg);
      assert.equal(report.dependencies.roots.zod, '4.6.6');
    }, issues, { modelCall: () => { report.modelCalls++; throw Error('Unexpected model call'); } });
    report.starts.push(p.init);
    assert.deepEqual(p.init.tools.map(tool => tool.function.name).sort(), ['translate_prepare', 'translate_validate']);
    const run = async (name, args) => {
      try {
        const raw = await p.tool(name, args);
        report.transcript.push({ name, args, result: raw });
        return JSON.parse(raw.text);
      } catch (error) {
        report.transcript.push({ name, args, error: error.message });
        throw error;
      }
    };
    const input = { targetLang: 'zh-Hans', segments: ['Open ⟦0⟧', 'Keep ⟦1⟧ and ⟦2⟧', 'Settings'] };
    const prepared = await run('translate_prepare', { ...input, config: { maxSegments: 2, glossary: ['Maple Code', 'Maple Code'] } });
    assert.equal(prepared.kind, 'translation-preparation');
    assert.deepEqual(prepared.batches, [{ start: 0, items: input.segments.slice(0, 2) }, { start: 2, items: ['Settings'] }]);
    assert.equal(prepared.config.reasoningEffort, 'off');
    assert.match(prepared.system, /into zh-Hans/);
    assert.equal(prepared.system.split('Maple Code').length - 1, 1);
    assert.match(prepared.system, /Never translate or alter: code/);
    const chars = await run('translate_prepare', { targetLang: 'en', segments: ['x'.repeat(120), 'y'.repeat(120)], config: { maxChars: 200 } });
    assert.deepEqual(chars.batches.map(batch => batch.start), [0, 1]);
    const answer = ['打开 ⟦0⟧', '保留 ⟦1⟧ 和 ⟦2⟧', '设置'];
    const valid = await run('translate_validate', { ...input, answer: '```json\n' + JSON.stringify(answer) + '\n```' });
    assert.deepEqual(valid, { translations: answer, failed: [], error: null });
    const damaged = await run('translate_validate', { ...input, answer: JSON.stringify(['打开 ⟦0⟧', '保留 ⟦1⟧ 和 ⟦1⟧', '设置']) });
    assert.deepEqual(damaged.translations, [answer[0], input.segments[1], answer[2]]);
    assert.deepEqual(damaged.failed, [1]);
    const malformed = await run('translate_validate', { ...input, answer: 'not an array' });
    assert.deepEqual(malformed.translations, input.segments);
    assert.deepEqual(malformed.failed, [0, 1, 2]);
    await assert.rejects(run('translate_prepare', { ...input, config: { provider: 'orphan-provider' } }), /must be set together/);
    await assert.rejects(run('translate_prepare', { ...input, config: { maxSegments: 0 } }), /between 1 and 200/);
    await assert.rejects(run('translate_prepare', { ...input, segments: [] }));
    await assert.rejects(run('translate_prepare', { ...input, segments: ['x'.repeat(4001)] }));
    await p.close();
    p = await p.restart();
    report.starts.push(p.init);
    assert.deepEqual(await run('translate_validate', { ...input, answer: JSON.stringify(answer) }), valid);
    const defaults = await run('translate_prepare', input);
    assert.deepEqual(defaults.config.glossary, []);
    assert.equal(defaults.config.maxSegments, 40);
    assert.equal(report.modelCalls, 0);
    await p.close();
    for (const [file, digest] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(p.pkg, file))), digest, file);
    report.originalFilesUnchanged = true;
    report.verified = true;
  });
