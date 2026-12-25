import assert from 'node:assert/strict';
import { readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { available, open } from './plugin_business_helpers.mjs';

const original = ['dsh-task-suite-1.11.0.tgz',
  'sha512-nd1uVGJfMAgGkhFEMqpS5u+C3Mt79WPvE1SfrYA1AcufnlX2+F68FlVzUOnFqNdLE4y0Mi6jSAmf5yvbN79e5Q=='];
const here = dirname(fileURLToPath(import.meta.url));
const issues = ['Unsupported injected services: webServer', 'Web client contributions require the original web host'];
const stored = (p, file) => readFile(join(p.workspace, '.dsh', 'tasks', file), 'utf8');
const item = { title: '记录离线任务甲', priority: 'P1', module: 'offline', acceptance: '本地结果能重复读取' };

async function openSuite(t) {
  const matrix = await readFile(resolve(here, '../../docs/DSH_PLUGIN_MATRIX.csv'), 'utf8');
  const row = matrix.split(/\r?\n/).find(line => line.startsWith('dsh-task-suite,1.11.0,'));
  assert.ok(row, 'the original package version remains in the audit matrix');
  assert.equal(row.split(',').at(-1), original[1]);
  const p = await open(t, original, undefined, issues);
  assert.deepEqual(p.init.tools.map(tool => tool.function.name), ['task_init', 'task_add', 'task_templates',
    'task_status', 'task_list', 'task_show', 'task_pick', 'task_accept', 'task_confirm', 'task_reject',
    'task_answer', 'task_inbox', 'task_merge', 'task_loop', 'task_verify', 'task_audit']);
  assert.equal(p.init.registeredToolGuards, 1);
  return p;
}

test('original task suite adds, queries, updates and archives private tasks across a host restart',
  { skip: !available(original) }, async t => {
    const first = await openSuite(t);
    await assert.rejects(first.tool('task_list'), /任务池未初始化/);
    assert.match((await first.tool('task_init')).text, /任务池已就绪/);
    const added = await first.tool('task_add', { items: [item,
      { title: '核对离线任务乙', priority: 'P2', module: 'offline', status: '阻塞' }] });
    assert.match(added.text, /已录入 2 条/);
    assert.match(added.text, /T-001 \[P1\/offline\] 记录离线任务甲/);
    assert.match(added.text, /T-002 \[P2\/offline\] 核对离线任务乙/);
    assert.equal((await first.tool('task_list', { priority: 'P0' })).text, '没有匹配的任务。');
    const selected = (await first.tool('task_list', { query: item.title, priority: 'P1', status: '待开始' })).text;
    assert.match(selected, /T-001/);
    assert.ok(!selected.includes('T-002'));

    assert.match((await first.tool('task_add', { items: [{ ...item, note: '补充离线备注' }] })).text,
      /重复：记录离线任务甲 → 并入 T-001 的备注/);
    assert.match((await first.tool('task_show', { task_id: 'T-001' })).text, /补充离线备注/);
    await first.tool('task_reject', { task_id: 'T-001', reason: '本地结果需要补齐' });
    assert.match((await first.tool('task_show', { task_id: 'T-001' })).text, /状态：打回/);
    assert.match((await first.tool('task_show', { task_id: 'T-001' })).text, /本地结果需要补齐/);
    await first.tool('task_answer', { task_id: 'T-002', answer: '前置材料已补齐' });
    assert.match((await first.tool('task_show', { task_id: 'T-002' })).text, /状态：待开始/);
    assert.match((await first.tool('task_confirm', { task_id: 'T-001', conclusion: '离线结果已确认' })).text,
      /已归档 T-001 到 dev-progress.md/);
    assert.equal((await first.tool('task_list', { query: item.title })).text, '没有匹配的任务。');
    const files = ['backlog.md', 'dev-plan.md', 'dev-progress.md'];
    const saved = await Promise.all(files.map(file => stored(first, file)));
    assert.match(saved[0], /T-002.*待开始.*前置材料已补齐/);
    assert.match(saved[2], /离线结果已确认/);
    await first.close();

    const p = await first.restart();
    assert.deepEqual(await Promise.all(files.map(file => stored(p, file))), saved);
    assert.match((await p.tool('task_show', { task_id: 'T-002' })).text, /前置材料已补齐/);
    assert.match((await p.tool('task_status')).text, /T-002/);
    assert.equal((await p.tool('task_list', { query: item.title })).text, '没有匹配的任务。');
    assert.match((await p.tool('task_reject', { task_id: 'T-001', reason: '归档后补充检查' })).text, /已重开 T-001/);
    const reopened = (await p.tool('task_show', { task_id: 'T-001' })).text;
    assert.match(reopened, /状态：打回/);
    assert.match(reopened, /归档后补充检查/);
    await assert.rejects(p.tool('task_show', { task_id: 'T-999' }), /找不到任务 T-999/);
  });

test('real dispatch lease admits one NONCE claim, denies immediate repeats and retains current across restart',
  { skip: !available(original) }, async t => {
    const first = await openSuite(t);
    await writeFile(join(first.workspace, 'fixture.txt'), 'private offline baseline\n');
    await first.tool('task_init');
    await first.tool('task_add', { items: [item] });
    const picked = (await first.tool('task_pick', { task_id: 'T-001', mode: 'auto' })).text;
    const prompt = /```text\n([\s\S]*?)\n```/.exec(picked)?.[1];
    assert.ok(prompt, 'the actual tool response contains its worker prompt');
    const rawCurrent = await stored(first, 'auto/current.json');
    const current = JSON.parse(rawCurrent);
    assert.equal(current.task, 'T-001');
    assert.equal(current.mode, 'file');
    assert.equal(current.phase, 'running');
    assert.match(current.nonce, /^[a-f0-9]{8}$/);
    assert.ok(prompt.includes('报告口令（NONCE）：' + current.nonce));
    assert.equal(await readFile(join(current.snapshot, 'files', 'fixture.txt'), 'utf8'), 'private offline baseline\n');
    const guard = (p, text = prompt, name = 'subagent') => p.request('tools.guard', {
      name, arguments: { prompt: text }, sessionId: 'offline-business', expectedGuardCount: 1,
    });
    assert.deepEqual(await guard(first, 'independent review'), { denied: false });
    assert.deepEqual(await guard(first, prompt, 'unrelated_tool'), { denied: false });
    assert.deepEqual(await guard(first, '报告口令（NONCE）：unknown_nonce'), { denied: false });
    const claims = await Promise.all([guard(first), guard(first)]);
    assert.deepEqual(claims.map(result => result.denied), [false, true]);
    assert.ok(claims[1].reason.includes('T-001'));
    assert.ok(claims[1].reason.includes(current.nonce));
    assert.match(claims[1].reason, /拒绝重复派发/);
    assert.equal((await guard(first, prompt + '\nadditional context')).denied, true);
    await first.tool('task_answer', { task_id: 'T-001', answer: '补充上下文，继续当前任务' });
    assert.equal((await guard(first)).denied, true);
    assert.equal(await stored(first, 'auto/current.json'), rawCurrent);
    assert.match((await first.tool('task_pick')).text, /当前有任务在跑：T-001/);
    await first.close();

    const p = await first.restart();
    assert.equal(p.init.registeredToolGuards, 1);
    assert.equal(await stored(p, 'auto/current.json'), rawCurrent);
    assert.match((await p.tool('task_show', { task_id: 'T-001' })).text, /状态：进行中/);
    assert.match((await p.tool('task_pick')).text, /当前有任务在跑：T-001/);
    // Upstream leases live only in memory; persisted current prevents a fresh pick after restart.
    assert.deepEqual(await guard(p), { denied: false });
    assert.deepEqual(await guard(p), { denied: false });
    await p.tool('task_reject', { task_id: 'T-001', reason: '结束本地租约验证' });
    await assert.rejects(stored(p, 'auto/current.json'), { code: 'ENOENT' });
    const fresh = (await p.tool('task_pick', { task_id: 'T-001' })).text;
    const freshPrompt = /```text\n([\s\S]*?)\n```/.exec(fresh)?.[1];
    const freshCurrent = JSON.parse(await stored(p, 'auto/current.json'));
    assert.ok(freshPrompt);
    assert.notEqual(freshCurrent.nonce, current.nonce);
    assert.deepEqual(await guard(p, freshPrompt), { denied: false });
    assert.equal((await guard(p, freshPrompt)).denied, true);
    await p.tool('task_reject', { task_id: 'T-001', reason: '释放新租约' });
    assert.deepEqual(await guard(p, freshPrompt), { denied: false });
  });
