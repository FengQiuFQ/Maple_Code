import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const spec = ['dsh-tencent-meeting-1.6.1.tgz', 'sha512-+aMsHTiY5hl/xHPyvfHU6MVB3uHWFIuPCUc5zFZd1/WM4rZzEa/6ebq3gZm7uoNooIVdKKDDSPKKPo2uFNYa9g=='];
const issues = ['Unsupported injected services: webServer', 'Web client contributions require the original web host'];
const offline = { offlineImports: true };
const meetingId = 'meeting-offline-fixture';
const generatedAt = '2026-12-01T10:00:00.000Z';
const storePath = p => join(p.home, 'plugin-data/dsh-tencent-meeting/store.json');
const emptyStore = () => ({ accountOpenId: '', snapshot: { upcoming: [], upcomingFetchedAt: null, history: [], syncedAt: null, historyFrom: null, noMoreHistory: false }, transcriptReady: [], localParticipants: {}, outputs: {}, contentIndex: {}, pastedMaterials: {}, localPasswords: {} });

async function originalFilesUnchanged(p, hashes) {
  for (const [file, expected] of Object.entries(hashes)) assert.equal(sha256(await readFile(join(p.pkg, file))), expected, file);
}

async function record(directory, data) {
  if (!process.env.MAPLE_MEETING_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_MEETING_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_MEETING_EVIDENCE_DIR, directory + '.cases.json'), JSON.stringify(data, null, 2) + '\n');
}

function toolRecorder(getPlugin, cases) {
  return async (id, name, args) => {
    const result = await getPlugin().tool(name, args);
    cases.push({ id, operation: 'tool', name, arguments: args, result });
    return result.text;
  };
}

async function finish(p, hashes, dependencies, cases, label) {
  const status = await p.request('status');
  assert.deepEqual(status.issues.toSorted(), issues.toSorted());
  await p.close();
  await originalFilesUnchanged(p, hashes);
  await record(label, { package: 'dsh-tencent-meeting', version: '1.6.1', archive: spec[0], sri: spec[1],
    starts: 2, originalsUnchanged: true, originalFiles: hashes, dependencies, cases, issues: status.issues,
    gaps: ['status/auth/guarded meeting tools require component execution', 'HTTP web client requires the original web host', 'remote meeting operations and model generation were not invoked'] });
}

test('market Tencent Meeting exposes original tools and handles empty or malformed private local state without a component',
  { skip: !available(spec) }, async t => {
    let hashes, dependencies;
    let p = await open(t, spec, async pkg => {
      hashes = await originalHashes(pkg);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      dependencies = { ...stageLocked(pkg), runtime: manifest.dependencies ?? {}, hostPeers: manifest.peerDependencies };
      const dir = join(pkg, '.maple-data/.dsh/plugin-data/dsh-tencent-meeting');
      await mkdir(dir, { recursive: true });
      await writeFile(join(dir, 'store.json'), '{malformed-fixture');
    }, issues, offline);
    const cases = [];
    const call = toolRecorder(() => p, cases);
    assert.equal(Object.keys(hashes).length, 81);
    assert.equal(p.init.tools.length, 14);
    assert.equal(p.init.registeredSkills, 9);
    assert.equal(await call('empty-output-list', 'tm_output', { meetingId }), '这场会还没有生成任何产出。');
    assert.equal(await call('empty-id-validation', 'tm_output', { meetingId: ' ' }), '要传会议 ID 或会议号。');
    assert.equal(await call('delete-needs-kind', 'tm_output', { meetingId, action: 'delete' }), '要指定要删哪一份产出。');
    assert.equal(await call('empty-participation', 'tm_review_participation', { meetingId }), '这场会还没有可用的逐字稿，算不了贡献分布。');
    const plan = await call('empty-review-plan', 'tm_review_plan', { meetingId });
    assert.match(plan, /^判定：/);
    assert.match(plan, /素材不足/);
    await p.close();
    p = await p.restart();
    assert.equal(await call('reopened-empty-output', 'tm_output', { meetingId }), '这场会还没有生成任何产出。');
    assert.equal(await call('reopened-empty-participation', 'tm_review_participation', { meetingId }), '这场会还没有可用的逐字稿，算不了贡献分布。');
    assert.equal(await call('reopened-empty-review-plan', 'tm_review_plan', { meetingId }), plan);
    await finish(p, hashes, dependencies, cases, 'empty');
  });

test('market Tencent Meeting lists reads and deletes synthetic local outputs and calculates actual participation after restart',
  { skip: !available(spec) }, async t => {
    let hashes, dependencies;
    const seed = emptyStore();
    seed.outputs[meetingId + ':insight'] = { kind: 'insight', text: 'Synthetic communication notes 🍁', model: 'fixture-model', source: 'transcript', generatedAt, truncated: false };
    seed.outputs[meetingId + ':minutes-company'] = { kind: 'minutes-company', text: 'Synthetic company notes', model: 'fixture-model', source: 'transcript', generatedAt, truncated: false };
    seed.localParticipants['people:' + meetingId] = ['Speaker A', 'Speaker B', 'Speaker C'];
    seed.snapshot.upcoming = [{ meetingId, subject: '每周周会', startTime: '2026-12-01T10:00:00Z', endTime: '2026-12-01T10:30:00Z', hasTranscript: true }];
    seed.contentIndex[meetingId + ':transcript'] = { chars: 8 };
    let p = await open(t, spec, async pkg => {
      hashes = await originalHashes(pkg);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      dependencies = { ...stageLocked(pkg), runtime: manifest.dependencies ?? {}, hostPeers: manifest.peerDependencies };
      const dir = join(pkg, '.maple-data/.dsh/plugin-data/dsh-tencent-meeting');
      await mkdir(join(dir, 'content-cache'), { recursive: true });
      await writeFile(join(dir, 'store.json'), JSON.stringify(seed));
      await writeFile(join(dir, 'content-cache', meetingId + '_transcript.json'), JSON.stringify({ savedAt: 0,
        view: { plain: 'aaaabbcc', chunks: [{ speaker: 'Speaker A', text: 'aaaa' }, { speaker: 'Speaker B', text: 'bb' }, { speaker: 'Speaker A', text: 'cc' }] } }));
    }, issues, offline);
    const cases = [];
    const call = toolRecorder(() => p, cases);
    const listed = await call('list-two-outputs', 'tm_output', { meetingId });
    assert.equal(listed, '共 2 份产出：\n- 洞察分析｜模型 fixture-model｜' + generatedAt + '\n- 公司纪要｜模型 fixture-model｜' + generatedAt);
    assert.equal(await call('read-original-insight', 'tm_output', { meetingId, action: 'read', kind: 'insight' }), seed.outputs[meetingId + ':insight'].text);
    assert.equal(await call('missing-output-kind', 'tm_output', { meetingId, action: 'read', kind: 'qa' }), '「Q&A」还没生成过。');
    const participation = await call('participation-from-local-chunks', 'tm_review_participation', { meetingId });
    assert.equal(participation, '- SpeakerA：2 段 · 6 字 · 占比 75%\n- SpeakerB：1 段 · 2 字 · 占比 25%\n名单内未发声：Speaker C');
    const plan = await call('review-plan-from-local-snapshot', 'tm_review_plan', { meetingId });
    assert.match(plan, /^判定：/);
    assert.match(plan, /周会/);
    assert.equal(await call('delete-local-insight', 'tm_output', { meetingId, action: 'delete', kind: 'insight' }), '已删除「洞察分析」。');
    assert.equal(await call('delete-missing-insight', 'tm_output', { meetingId, action: 'delete', kind: 'insight' }), '这份产出不存在。');
    const afterDelete = JSON.parse(await readFile(storePath(p), 'utf8'));
    assert.equal(Object.hasOwn(afterDelete.outputs, meetingId + ':insight'), false);
    assert.equal(afterDelete.outputs[meetingId + ':minutes-company'].text, 'Synthetic company notes');
    assert.equal(afterDelete.accountOpenId, '');
    assert.deepEqual(afterDelete.localPasswords, {});
    await p.close();
    p = await p.restart();
    assert.equal(await call('reopened-remaining-output', 'tm_output', { meetingId }), '共 1 份产出：\n- 公司纪要｜模型 fixture-model｜' + generatedAt);
    assert.equal(await call('reopened-company-read', 'tm_output', { meetingId, action: 'read', kind: 'minutes-company' }), 'Synthetic company notes');
    assert.equal(await call('reopened-participation', 'tm_review_participation', { meetingId }), participation);
    assert.equal(await call('reopened-review-plan', 'tm_review_plan', { meetingId }), plan);
    await finish(p, hashes, dependencies, cases, 'local');
  });
