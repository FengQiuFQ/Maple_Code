import assert from 'node:assert/strict';
import { lstat, mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const { cases } = JSON.parse(await readFile(new URL('./plugin_skillset.cases.json', import.meta.url)));
const scope = { sessionId: 'skillset-fixture-a' };
const otherScope = { sessionId: 'skillset-fixture-b' };
const normalizeTime = text => text.replace(/^【当前真实系统时间】：.+$/m, '【当前真实系统时间】：<CURRENT_TIME>');

async function request(host, record, phase, op, params = {}) {
  const result = await host.request(op, params);
  record.transcript.push({ phase, op, params, result });
  return result;
}

async function observe(host, row, record, phase) {
  const catalog = await request(host, record, phase, 'skills.list');
  assert.deepEqual(catalog.skills.map(skill => skill.name).sort(), row.skills.map(skill => skill.name).sort());
  const loaded = [];
  for (const skill of row.skills) {
    const summary = catalog.skills.find(item => item.name === skill.name);
    assert.ok(summary.description.length > 0);
    assert.equal(summary.source, skill.source);
    assert.equal(summary.provider, skill.provider);
    assert.equal(summary.rank, 600);
    assert.deepEqual(summary.invocation, { modelInvocable: true, userInvocable: true });
    assert.equal(summary.resourceBase.path, join(host.pkg, skill.base));
    const result = await request(host, record, phase, 'skills.get', { name: skill.name });
    assert.equal(result.name, skill.name);
    assert.equal(sha256(result.content.replaceAll(host.pkg, '<PACKAGE_ROOT>')), skill.contentSha256);
    assert.deepEqual([...result.resources].sort(), skill.resources);
    if (row.name === 'dsh-forge-pack') {
      assert.ok(result.content.includes(host.pkg), 'the skill includes the real private toolkit root');
      assert.equal(result.content.includes('{{FORGE_PACK_ROOT}}'), false);
    }
    if (row.name === 'dsh-ipa-build') {
      assert.match(result.content, /^---\r?\n/);
      assert.ok(result.content.includes('dsh-ipa-build ' + row.version + '。工具链在 ~/.ipa-toolchain'));
    }
    const resources = [];
    for (const resource of skill.reads) {
      const bytes = await readFile(join(host.pkg, skill.base, resource.path));
      assert.equal(sha256(bytes), resource.sha256, resource.path);
      const value = await request(host, record, phase, 'skills.resource', { name: skill.name, path: resource.path });
      assert.deepEqual(value, { name: skill.name, path: resource.path, content: bytes.toString('utf8') });
      assert.equal(sha256(value.content), resource.sha256, resource.path);
      resources.push({ path: resource.path, sha256: sha256(value.content) });
    }
    loaded.push({ result, resources });
  }

  const prompts = await request(host, record, phase, 'prompts', { scope, toolStep: 0 });
  const alternate = await request(host, record, phase, 'prompts', { scope: otherScope, toolStep: 0 });
  if (row.name !== 'dsh-trip-agent') {
    assert.deepEqual(prompts, { sections: [], context: [] });
    assert.deepEqual(alternate, prompts);
    return { catalog, loaded, prompts };
  }

  const normalize = value => {
    assert.deepEqual(Object.keys(value).sort(), ['context', 'sections']);
    assert.deepEqual(value.context, []);
    assert.equal(value.sections.length, 1);
    const section = value.sections[0];
    assert.equal(section.name, 'travel-agent-prompt');
    assert.equal(section.order, 100);
    assert.match(section.text, /^【当前真实系统时间】：.+$/m);
    assert.equal(section.text.includes('{{current_time}}'), false);
    assert.equal(section.text.includes('{{long_term_recall}}'), false);
    const normalized = normalizeTime(section.text);
    assert.equal(sha256(normalized), row.promptSha256);
    assert.match(normalized, /"核心锚点": \{\}/);
    assert.match(normalized, /"强依赖项": \{\}/);
    assert.match(normalized, /"弱依赖项": \{\}/);
    return { ...value, sections: [{ ...section, text: normalized }] };
  };
  const normalized = normalize(prompts);
  assert.deepEqual(normalize(alternate), normalized);
  await assert.rejects(lstat(join(host.pkg, '.home', '.dsh-trip-agent', 'keys.json')), { code: 'ENOENT' });
  return { catalog, loaded, prompts: normalized };
}

test('fixed skill and prompt packages expose original content and assets across restart',
  { concurrency: 5, timeout: 60_000 }, async t => {
    assert.equal(cases.length, 5);
    assert.equal(new Set(cases.map(row => row.name)).size, cases.length);
    const records = cases.map(row => ({ name: row.name, version: row.version, archive: row.archive,
      verified: false, transcript: [] }));
    t.after(async () => {
      if (!process.env.MAPLE_SKILLSET_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_SKILLSET_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_SKILLSET_EVIDENCE_DIR, 'business.json'), JSON.stringify({
        verified: records.every(record => record.verified), originalScriptsExecuted: false,
        pluginNetworkCalls: 0, pluginSubprocesses: 0, modelCalls: 0, toolCalls: 0, records,
      }, null, 2) + '\n');
    });
    await Promise.all(cases.map((row, index) => t.test(row.name + '@' + row.version,
      { skip: !available(row.archive) }, async t => {
        const record = records[index];
        try {
          let before;
          const first = await open(t, row.archive, async pkg => {
            const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
            assert.equal(manifest.name, row.name);
            assert.equal(manifest.version, row.version);
            assert.equal(manifest.main, row.main);
            assert.deepEqual(manifest.dependencies ?? {}, {});
            before = await originalHashes(pkg);
            assert.equal(Object.keys(before).length, row.originalFileCount);
            if (row.name === 'dsh-trip-agent') {
              await assert.rejects(lstat(join(pkg, '.home', '.dsh-trip-agent', 'keys.json')), { code: 'ENOENT' });
            }
            record.originalSha256 = before;
          }, [], { offlineImports: true });
          record.transcript.push({ op: 'init', result: first.init });
          assert.deepEqual(first.init.tools.map(tool => tool.function.name).sort(), [...row.tools].sort());
          assert.equal(first.init.registeredSkills, row.registeredSkills);
          assert.equal(first.init.registeredPrompts, row.registeredPrompts);
          const initial = await observe(first, row, record, 'initial');
          await first.close();
          const restored = await first.restart();
          record.transcript.push({ op: 'restart', result: restored.init });
          for (const key of ['tools', 'commands', 'schema', 'config', 'registeredSkills', 'registeredPrompts', 'issues']) {
            assert.deepEqual(restored.init[key], first.init[key], 'restored ' + key);
          }
          const repeated = await observe(restored, row, record, 'restored');
          assert.deepEqual(repeated, initial);
          await restored.close();
          for (const [file, digest] of Object.entries(before)) assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
          Object.assign(record, { verified: true, originalFilesUnchanged: true, originalFileCount: Object.keys(before).length,
            restartIdenticalExceptTravelClock: true, skillNames: row.skills.map(skill => skill.name),
            catalogResourceCount: row.skills.reduce((sum, skill) => sum + skill.resources.length, 0),
            resourceReads: row.skills.reduce((sum, skill) => sum + skill.reads.length, 0) * 2,
            promptAssemblies: 4, credentialsAbsent: row.name === 'dsh-trip-agent' ? true : null });
        } catch (error) {
          record.failure = error.message;
          throw error;
        }
      })));
  });
