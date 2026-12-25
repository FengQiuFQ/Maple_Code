import assert from 'node:assert/strict';
import { lstat, mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const { cases } = JSON.parse(await readFile(new URL('./plugin_guide.cases.json', import.meta.url)));
const scope = { sessionId: 'offline-business' };
const noPrompts = { sections: [], context: [] };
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

const tool = (host, record, phase, name, args = {}) =>
  request(host, record, phase, 'tool', { name, arguments: args, sessionId: scope.sessionId });
const prompts = (host, record, phase) => request(host, record, phase, 'prompts', { scope, toolStep: 0 });

async function expectError(host, record, phase, name, args, pattern) {
  let message;
  await assert.rejects(() => tool(host, record, phase, name, args), error => {
    message = error.message;
    assert.match(message, pattern);
    return true;
  });
  return message;
}

async function unchanged(host, record, originals, fixtures) {
  for (const [path, digest] of Object.entries(originals)) {
    assert.equal(sha256(await readFile(join(host.pkg, path))), digest, path);
  }
  for (const [path, digest] of Object.entries(fixtures)) {
    assert.equal(sha256(await readFile(join(host.pkg, path))), digest, path);
  }
  Object.assign(record, { originalFilesUnchanged: true, fixtureFilesUnchanged: true,
    originalFileCount: Object.keys(originals).length });
}

async function restart(host, record) {
  await host.close();
  const restored = await host.restart();
  record.transcript.push({ op: 'restart', result: restored.init });
  for (const key of ['tools', 'commands', 'schema', 'config', 'registeredSkills', 'registeredPrompts', 'issues']) {
    assert.deepEqual(restored.init[key], host.init[key], 'restored ' + key);
  }
  return restored;
}

const reunionMessages = [
  ['USER', 'REQUEST', '为合成温室建立每周浇水计划。'],
  ['ASSISTANT', 'RESPONSE', '先检查土壤湿度，再安排周三和周六浇水。下一步记录盆号。'],
  ['USER', 'REQUEST', '只保留三盆罗勒，周六改为复查湿度。'],
  ['ASSISTANT', 'RESPONSE', '已确定三盆罗勒，周三浇水，周六复查湿度。下一步写一张检查表。'],
];
const threadId = 'synthetic-thread-44';
const threadSlug = 'synthetic-garden-44';
const threadTitle = '合成花园排班';
const reunionFixture = JSON.stringify({ id: threadId, title: threadTitle, current_message_id: 4,
  inserted_at: '2024-01-08T09:00:00.000Z', messages: reunionMessages.map(([role, type, content], index) => ({
    id: index + 1, parent_id: index === 0 ? null : index, role, status: 'FINISHED',
    inserted_at: `2024-01-08T09:0${index}:00.000Z`, fragments: [{ type, content }],
  })) }, null, 2) + '\n';
const claudeSkill = '---\nname: fixture-check\ndescription: Inspect synthetic garden notes.\n---\n# Fixture check\nOnly synthetic greenhouse notes.\n';
const claudeInstruction = 'Round44 合成温室约定：记录每盆湿度。\n';

async function laya(host, record) {
  assert.deepEqual(host.init.config, {});
  assert.match(await readFile(join(host.pkg, 'cordis.patch.yml'), 'utf8'), /lifecycle:\s*never/);
  assert.equal(host.init.registeredSkills, 0);
  assert.equal(host.init.registeredPrompts, 0);
  const observe = async (current, phase) => {
    const skills = await request(current, record, phase, 'skills.list');
    assert.deepEqual(skills.skills, []);
    const assembled = await prompts(current, record, phase);
    assert.deepEqual(assembled, noPrompts);
    return { skills, assembled };
  };
  const first = await observe(host, 'initial');
  const restored = await restart(host, record);
  assert.deepEqual(await observe(restored, 'restored'), first);
  await restored.close();
  Object.assign(record, { coverage: 'registration-only', toolCalls: 0,
    boundary: 'Both original tools unconditionally call the HTTP sidecar; no laya tool was invoked.' });
}

async function fastAdapt(host, record) {
  const observe = async (current, phase) => {
    const errors = [];
    for (const [directory, pattern] of [
      ['missing', /读不到 .+package\.json[：:]/],
      ['malformed', /package\.json 不是合法 JSON[：:]/],
      ['bom-malformed', /不是合法 JSON（文件带 UTF-8 BOM，已剥离后仍解析失败）[：:]/],
    ]) {
      errors.push(await expectError(current, record, phase, 'dsh_fast_adapt_audit', {
        pluginDir: join(current.pkg, 'fixtures', directory), targetVersion: '0.3.0-rc.2',
      }, pattern));
    }
    assert.deepEqual(await prompts(current, record, phase), noPrompts);
    return errors;
  };
  const first = await observe(host, 'initial');
  const restored = await restart(host, record);
  assert.deepEqual(await observe(restored, 'restored'), first);
  await restored.close();
  Object.assign(record, { coverage: 'package-json-errors-before-environment-probe', toolCalls: 6,
    boundary: 'readPackageJsonStrict throws before analyzePlugin reaches probeEnvironment; no valid audit, doctor, smoke or batch was invoked.' });
}

async function reunion(host, record) {
  const path = join(host.pkg, 'fixtures', '合成花园.json');
  const importArgs = { path, sessions: [threadId], mode: 'thread', slug: threadSlug, name: threadTitle };
  const companion = join(host.workspace, 'companions', threadSlug);
  const skill = join(host.workspace, '.dsh', 'skills', 'reunion-' + threadSlug, 'SKILL.md');
  const preview = async (current, phase) => {
    const inspected = await tool(current, record, phase, 'reunion_inspect', { path });
    assert.ok(inspected.text.includes(threadId));
    assert.ok(inspected.text.includes(threadTitle));
    const page = await tool(current, record, phase, 'reunion_read', { path, session: threadId, offset: 1, limit: 2 });
    assert.ok(page.text.includes(reunionMessages[1][2]));
    assert.ok(page.text.includes(reunionMessages[2][2]));
    assert.equal(page.text.includes(reunionMessages[0][2]), false);
    assert.equal(page.text.includes(reunionMessages[3][2]), false);
    return { inspected, page };
  };
  const firstPreview = await preview(host, 'initial');
  await absent(join(host.workspace, 'companions'));
  const inputErrors = [
    await expectError(host, record, 'initial', 'reunion_inspect', { path: '' }, /^path is required$/),
    await expectError(host, record, 'initial', 'reunion_read', { path, session: '' }, /^session is required$/),
  ];
  const imported = await tool(host, record, 'initial', 'reunion_import', importArgs);
  assert.ok(imported.text.includes(threadTitle));
  assert.ok(imported.text.includes('THREAD.md'));
  const meta = JSON.parse(await readFile(join(companion, 'meta.json')));
  assert.equal(meta.kind, 'thread');
  assert.equal(meta.locale, 'zh');
  assert.equal(meta.messages, 4);
  assert.equal(meta.users, 2);
  assert.equal(meta.turns, 2);
  assert.equal(meta.sources[0].sessions[0].id, threadId);
  const transcript = (await readFile(join(companion, 'transcript.jsonl'), 'utf8')).trim().split('\n').map(JSON.parse);
  assert.deepEqual(transcript.map(row => row.role), ['user', 'assistant', 'user', 'assistant']);
  assert.deepEqual(transcript.map(row => row.content), reunionMessages.map(row => row[2]));
  const brief = await readFile(join(companion, 'THREAD.md'), 'utf8');
  assert.ok(brief.includes('罗勒'));
  assert.ok(brief.length > threadTitle.length);
  const companionHashes = await originalHashes(companion);
  assert.deepEqual(Object.keys(companionHashes).sort(), ['THREAD.md', 'meta.json', 'transcript.jsonl']);
  const companionFiles = {};
  for (const file of Object.keys(companionHashes)) companionFiles[file] = await readFile(join(companion, file), 'utf8');
  const observeImported = async (current, phase, writeSkill) => {
    const listing = await tool(current, record, phase, 'reunion_list');
    assert.ok(listing.text.includes(threadSlug));
    assert.ok(listing.text.includes(threadTitle));
    const noAgent = await tool(current, record, phase, 'reunion_load', { slug: threadSlug, mode: 'session' });
    assert.deepEqual(noAgent, { text: '这个工具需要在会话里调用。' });
    assert.deepEqual(await prompts(current, record, phase), noPrompts);
    if (writeSkill) {
      const loadedSkill = await tool(current, record, phase, 'reunion_load', { slug: threadSlug, mode: 'skill' });
      assert.ok(loadedSkill.text.includes('reunion-' + threadSlug));
    }
    const skillText = await readFile(skill, 'utf8');
    assert.match(skillText, /^---\nname: reunion-synthetic-garden-44\n/);
    assert.ok(skillText.includes(brief.trim()));
    const catalog = await request(current, record, phase, 'skills.list');
    assert.deepEqual(catalog.skills, []);
    const repeatedImport = await tool(current, record, phase, 'reunion_import', importArgs);
    assert.ok(repeatedImport.text.includes('哈希一致'));
    assert.deepEqual(await originalHashes(companion), companionHashes);
    return { listing, noAgent, skillText, catalog, repeatedImport };
  };
  const first = await observeImported(host, 'initial', true);
  const skillHash = sha256(first.skillText);
  const restored = await restart(host, record);
  assert.deepEqual(await preview(restored, 'restored'), firstPreview);
  assert.deepEqual(await observeImported(restored, 'restored', false), first);
  assert.deepEqual([
    await expectError(restored, record, 'restored', 'reunion_inspect', { path: '' }, /^path is required$/),
    await expectError(restored, record, 'restored', 'reunion_read', { path, session: '' }, /^session is required$/),
  ], inputErrors);
  assert.equal(sha256(await readFile(skill)), skillHash);
  await restored.close();
  Object.assign(record, { coverage: 'synthetic-thread-import-pagination-idempotence-and-generated-skill',
    companionSha256: companionHashes, companionFiles, companionMeta: meta,
    generatedSkillSha256: skillHash, generatedSkillText: first.skillText,
    generatedSkillRegistered: false, sessionLoadResult: first.noAgent,
    callerContextChain: ['host.tool', 'loader.agent', 'PromptServices.projection(...).agent(id/session/options)',
      'original reunion_load/loadCompanion', 'agent.ctx absent', 'load.noAgent'],
    boundary: 'Session injection requires original agent.ctx.inject; the actual caller lacks ctx and returns the original noAgent message.' });
}

async function claudeMove(host, record) {
  const path = join(host.pkg, '.home', '.claude', 'projects', 'fixture-project', 'synthetic-session.jsonl');
  const observe = async (current, phase) => {
    const scanned = await tool(current, record, phase, 'claude_scan', { path, refresh: true, fields: 'brief' });
    assert.match(scanned.text, /项目 1 个、会话 1 个（已导入 0 个）、技能 0 个/);
    assert.match(scanned.text, /畸形 JSONL 行 1 条/);
    const detected = await tool(current, record, phase, 'move_detect', { source: 'claude' });
    assert.match(detected.text, /会话 1、技能 1、记忆 0、指令 1、命令 0、钩子 0/);
    const previewed = await tool(current, record, phase, 'move_preview', { source: 'claude' });
    assert.match(previewed.text, /新增 3、更新 0、幂等跳过 0、冲突 0、不支持 0/);
    const assembled = await prompts(current, record, phase);
    assert.deepEqual(assembled.context, []);
    assert.deepEqual(assembled.sections, [{ name: 'claude-move:instructions', order: -90,
      text: '# Global Instructions (from Claude Code)\n\n' + claudeInstruction.trim() }]);
    const catalog = await request(current, record, phase, 'skills.list');
    assert.equal(current.init.registeredSkills, 1);
    assert.deepEqual(catalog.skills, []);
    await assert.rejects(() => request(current, record, phase, 'skills.get', { name: 'fixture-check' }),
      { message: 'Unknown plugin skill' });
    for (const target of [join(current.home, 'skills', 'fixture-check'), join(current.home, 'AGENTS.md'),
      join(current.home, 'claude-move', 'move.json'), join(current.home, 'claude-move', 'imports.json')]) {
      await absent(target);
    }
    return { scanned, detected, previewed, assembled, catalog };
  };
  const first = await observe(host, 'initial');
  const restored = await restart(host, record);
  assert.deepEqual(await observe(restored, 'restored'), first);
  await restored.close();
  Object.assign(record, { coverage: 'single-file-scan-read-only-claude-detect-preview-and-prompt',
    previewNewItems: 3, malformedJsonlLines: 1, migrationTargetFilesAbsent: true,
    registeredSkillProviders: 1, readableSkills: 0,
    boundary: 'Single-file scan skips git; Claude detection defaults scanGit=false; only source=claude detect/preview were invoked, with no migration execution.' });
}

test('fixed guide packages replay original local branches with private synthetic inputs',
  { concurrency: 4, timeout: 60_000 }, async t => {
    const records = cases.map(row => ({ name: row.name, version: row.version, archive: row.archive,
      verified: false, transcript: [] }));
    t.after(async () => {
      if (!process.env.MAPLE_GUIDE_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_GUIDE_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_GUIDE_EVIDENCE_DIR, 'business.json'), JSON.stringify({
        verified: records.every(row => row.verified), originalScriptsExecuted: false,
        pluginNetworkCalls: 0, pluginSubprocesses: 0, modelCalls: 0, records,
      }, null, 2) + '\n');
    });
    await Promise.all(cases.map((row, index) => t.test(row.name + '@' + row.version,
      { skip: !available(row.archive) }, async t => {
        const record = records[index];
        let originals, fixtures = {};
        record.fixtureInputs = {};
        const put = async (pkg, path, text) => {
          const file = join(pkg, path);
          await mkdir(join(file, '..'), { recursive: true });
          await writeFile(file, text);
          fixtures[path] = sha256(await readFile(file));
          record.fixtureInputs[path] = text;
        };
        try {
          const host = await open(t, row.archive, async pkg => {
            const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
            assert.equal(manifest.name, row.name);
            assert.equal(manifest.version, row.version);
            assert.equal(manifest.main, row.main);
            assert.deepEqual(manifest.dependencies ?? {}, {});
            originals = await originalHashes(pkg);
            assert.equal(Object.keys(originals).length, row.originalFileCount);
            record.originalSha256 = originals;
            if (row.name === 'plugin-fast-adapt') {
              await mkdir(join(pkg, 'fixtures', 'missing'), { recursive: true });
              await put(pkg, 'fixtures/malformed/package.json', '{ broken-json\n');
              await put(pkg, 'fixtures/bom-malformed/package.json', '\uFEFF{ broken-json\n');
            }
            if (row.name === 'dsh-reunion-import') await put(pkg, 'fixtures/合成花园.json', reunionFixture);
            if (row.name === 'dsh-claude-move') {
              const cwd = join(pkg, 'fixtures', 'worktree');
              await mkdir(cwd, { recursive: true });
              const base = { sessionId: 'round44-claude', cwd };
              const rows = [
                { ...base, type: 'custom-title', customTitle: '合成温室检查', timestamp: '2024-01-08T10:00:00.000Z' },
                { ...base, type: 'user', uuid: 'u1', parentUuid: null, timestamp: '2024-01-08T10:01:00.000Z',
                  message: { role: 'user', content: '检查合成温室的三盆罗勒。' } },
                { ...base, type: 'assistant', uuid: 'a1', parentUuid: 'u1', timestamp: '2024-01-08T10:02:00.000Z',
                  message: { role: 'assistant', content: [{ type: 'text', text: '先记下每盆湿度。' },
                    { type: 'tool_use', id: 'fixture-call', name: 'fixture_note', input: { note: 'synthetic-only' } }] } },
                { ...base, type: 'user', uuid: 'u2', parentUuid: 'a1', timestamp: '2024-01-08T10:03:00.000Z',
                  message: { role: 'user', content: '只生成合成检查清单。' } },
                { ...base, type: 'assistant', uuid: 'a2', parentUuid: 'u2', timestamp: '2024-01-08T10:04:00.000Z',
                  message: { role: 'assistant', content: '清单：检查盆号、记录湿度、确认下次复查日期。' } },
              ];
              await put(pkg, '.home/.claude/projects/fixture-project/synthetic-session.jsonl',
                rows.map(row => JSON.stringify(row)).join('\n') + '\n{ malformed-fixture\n');
              await put(pkg, '.home/.claude/skills/fixture-check/SKILL.md', claudeSkill);
              await put(pkg, '.home/.claude/CLAUDE.md', claudeInstruction);
            }
            record.fixtureSha256 = fixtures;
          }, row.issues, { offlineImports: true });
          record.transcript.push({ op: 'init', result: host.init });
          assert.deepEqual(host.init.tools.map(row => row.function.name).sort(), [...row.tools].sort());
          await ({ 'dsh-laya': laya, 'plugin-fast-adapt': fastAdapt,
            'dsh-reunion-import': reunion, 'dsh-claude-move': claudeMove })[row.name](host, record);
          await unchanged(host, record, originals, fixtures);
          record.toolCalls = record.transcript.filter(row => row.op === 'tool').length;
          Object.assign(record, { verified: true, restartIdentical: true });
        } catch (error) {
          record.failure = error.message;
          throw error;
        }
      })));
  });
