import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { available, open } from './plugin_business_helpers.mjs';

// Exact unmodified archive and SRI recorded in docs/DSH_PLUGIN_MATRIX.csv.
const batch = ['dshgo-batch-requirements-1.0.1.tgz',
  'sha512-wzU/tqHDL8JzA5vw3tB4Ql+aP0fVHWBM7NOkQq2KOsj88tEDP/1o8jOYs7mun75KBy4D6R90cwPS4aiPTjMcSg=='];
const expectedIssues = ['Unsupported injected services: sessionController'];
const originalFiles = ['package.json', 'cordis.patch.yml', 'lib/index.js', 'lib/organize.js',
  'lib/split.js', 'lib/test-split.mjs'];
const nodes = value => value && typeof value === 'object'
  ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const patch = result => result.effects.find(effect => effect.type === 'patch')?.data;
const list = panel => nodes(panel.view).find(node => node.type === 'list')?.items.map(item => item.subtitle) ?? [];
const prompt = request => request.input;
const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const answer = (background, items) => ({ text: JSON.stringify({ background, items }), reason: 'stop' });

async function until(read, accept) {
  const deadline = Date.now() + 3_000;
  let current;
  do {
    current = await read();
    if (accept(current)) return current;
    await delay(25);
  } while (Date.now() < deadline);
  assert.fail('Original batch panel did not reach the expected state: ' + JSON.stringify(current));
}

async function fixture(t, name, respond) {
  const calls = [], transcript = [];
  let originalFilesUnchanged = false;
  const p = await open(t, batch, undefined, expectedIssues, {
    modelCall: async request => {
      calls.push(structuredClone(request));
      const result = await respond(request, calls.length);
      transcript.push({ modelRequest: structuredClone(request), modelResponse: structuredClone(result) });
      return result;
    },
  });
  const hashes = Object.fromEntries(await Promise.all(originalFiles.map(async file =>
    [file, digest(await readFile(join(p.pkg, file)))])));
  const scope = { sessionId: 'offline-batch-' + name };
  const hostContext = { sessionId: scope.sessionId, model: { id: 'model-A', provider: 'route-A' } };
  transcript.push({ op: 'init', result: p.init });
  const request = async (op, params = {}) => {
    const input = structuredClone(params);
    try {
      const result = await p.request(op, params);
      transcript.push({ op, params: input, result: structuredClone(result) });
      if (result.issues?.length && toast(result)?.startsWith('整理失败：')) {
        assert.deepEqual(result.issues, [{ path: '/runtime/effects/0', code: 'too-long', severity: 'warn',
          message: 'toast exceeds 40 characters; truncated' }]);
        assert.equal([...toast(result)].length, 40);
      } else if (result.issues) assert.deepEqual(result.issues, []);
      return result;
    } catch (error) {
      transcript.push({ op, params: input, error: error.message });
      throw error;
    }
  };
  const view = () => request('view', { id: 'batch', surface: 'panels', scope, hostContext });
  const action = (action, value, extra = {}) => request('invoke', {
    id: 'batch', surface: 'panel', scope, hostContext, modelText: true, userGesture: true,
    action, ...(value === undefined ? {} : { value }), ...extra,
  });
  t.after(async () => {
    if (process.env.MAPLE_BATCH_EVIDENCE_DIR) {
      await mkdir(process.env.MAPLE_BATCH_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_BATCH_EVIDENCE_DIR, name + '.json'),
        JSON.stringify({ package: batch, scope, originalFilesUnchanged, sha256: hashes, transcript }, null, 2) + '\n');
    }
  });
  return {
    ...p, calls, request, view, action, hostContext,
    async input(text) {
      const field = nodes((await view()).view).find(node => node.type === 'textField' && node.bind === 'data.input');
      assert.equal(field?.onChange, 'inputChanged');
      return action(field.onChange, { bind: field.bind, value: text }, { userGesture: false });
    },
    async split(text) {
      const form = nodes((await view()).view).find(node => node.type === 'form');
      const field = nodes(form).find(node => node.bind === 'data.input');
      assert.equal(form?.submit, 'split');
      assert.ok(field, 'the original split form must expose its bound input');
      return action(form.submit, { values: { [field.bind]: text } });
    },
    async toolbar(value, extra = {}) {
      const control = nodes((await view()).view).find(node => node.type === 'actions'
        && node.items?.some(item => item.action === 'organize'));
      const option = control?.items.find(item => item.action === value);
      assert.ok(option, 'the native toolbar must expose ' + value);
      if (value === 'organize') assert.equal(option.label, '整理格式');
      return action(option.action, undefined, extra);
    },
    async apply() {
      const item = nodes((await view()).view).find(node => node.action === 'applyFormatted');
      assert.equal(item?.label, '采用整理结果', 'the completed original view must expose the adoption action');
      return action(item.action);
    },
    async unchanged() {
      const after = Object.fromEntries(await Promise.all(originalFiles.map(async file =>
        [file, digest(await readFile(join(p.pkg, file)))])));
      assert.deepEqual(after, hashes, 'the SRI-verified original package must remain unchanged');
      originalFilesUnchanged = true;
    },
  };
}

test('market batch reaches Organize through its native toolbar and adopts the real model answer without replacing the input',
  { skip: !available(batch), timeout: 15_000 }, async t => {
    const formatted = { background: '统一会员入口。', items: ['登录页支持手机号验证码登录。', '订单列表增加 CSV 导出。'] };
    const p = await fixture(t, 'first-organize-apply', () => answer(formatted.background, formatted.items));
    assert.equal(p.init.native.state, 'ok');
    assert.equal(p.init.native.contributes.panels.find(item => item.id === 'batch').ready, true);
    const openButton = p.init.native.contributes['composer.actions'].find(item => item.id === 'open');
    assert.equal(openButton.ready, true);
    const opened = await p.request('invoke', { id: openButton.id, surface: 'composer.actions',
      scope: { sessionId: p.hostContext.sessionId }, hostContext: p.hostContext, modelText: true, userGesture: true });
    assert.deepEqual(opened.effects, [{ type: 'open', page: 'panel:batch' }]);
    const initial = await p.view();
    assert.equal(initial.data.input, '');
    assert.equal(initial.data.formattedBody, '');
    assert.deepEqual(list(initial), []);
    assert.ok(nodes(initial.view).some(node => node.type === 'text' && node.text === '模型 · route-A · model-A'));
    assert.ok(!nodes(initial.view).some(node => node.type === 'select' && node.bind === 'data.modelValue'));
    assert.ok(!nodes(initial.view).some(node => node.action === 'applyFormatted'));
    assert.equal(toast(await p.toolbar('organize')), '先粘贴需求内容');
    assert.equal(p.calls.length, 0);

    const previous = '旧需求背景。\n第一点：保留旧登录。\n第二点：保留旧导出。';
    await p.input('这个旧输入应由表单快照替换。');
    await p.split(previous);
    const old = await until(p.view, panel => panel.data.input === previous);
    assert.equal(old.data.background, '旧需求背景。');
    assert.deepEqual(list(old), ['第一点：保留旧登录。', '第二点：保留旧导出。']);
    const text = '统一会员入口。\n登录改用手机号验证码。订单列表需要导出 CSV。';
    await p.input(text);
    const beforeOrganize = await until(p.view, panel => panel.data.input === text);
    const result = await p.toolbar('organize');
    assert.equal(result.deferred, true);
    assert.equal(toast(result), '整理完成，共 2 条，点「采用整理结果」');
    assert.equal(patch(result).organizing, false);
    assert.match(patch(result).formattedBody, /登录页支持手机号验证码登录。/);
    assert.equal(p.calls.length, 1);
    assert.equal(p.calls[0].attempt, 1);
    assert.equal(p.calls[0].provider, 'route-A');
    assert.equal(p.calls[0].model, 'model-A');
    assert.equal(p.calls[0].maxTokens, 8192);
    assert.equal(typeof p.calls[0].input, 'string');
    assert.match(p.calls[0].system, /"background": string, "items": string\[\]/);
    assert.match(p.calls[0].system, /rewrite each requirement/);
    assert.ok(prompt(p.calls[0]).includes(JSON.stringify(text)));
    assert.ok(!prompt(p.calls[0]).includes(previous));
    const preview = await until(p.view, panel => panel.data.formattedBody === patch(result).formattedBody);
    assert.equal(preview.live, true);
    assert.notEqual(preview.rev, beforeOrganize.rev, 'the live revision must change so the native UI reloads its dynamic view');
    assert.equal(preview.data.input, text);
    assert.equal(preview.data.background, old.data.background);
    assert.deepEqual(list(preview), list(old));
    assert.ok(nodes(preview.view).some(node => node.text?.$ === 'data.formattedBody'));
    assert.equal(nodes(preview.view).find(node => node.action === 'applyFormatted')?.label, '采用整理结果');

    await p.apply();
    const applied = await until(p.view, panel => panel.data.background === formatted.background);
    assert.deepEqual(list(applied), formatted.items);
    assert.equal(applied.data.input, text);
    assert.equal(applied.data.formattedBody, preview.data.formattedBody);
    assert.equal(p.calls.length, 1, 'adoption must use the received answer without another model call');
    await p.toolbar('clear');
    const cleared = await until(p.view, panel => panel.data.input === '' && panel.data.formattedBody === '');
    assert.deepEqual(list(cleared), []);
    assert.equal(cleared.data.background, '');
    assert.ok(!nodes(cleared.view).some(node => node.action === 'applyFormatted'));
    await p.unchanged();
  });

test('market batch corrects one malformed answer and stops after two unusable model replies',
  { skip: !available(batch), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'corrective-retry', (_request, index) => index === 2
      ? answer('整理背景。', ['为订单增加筛选。']) : { text: '{"background":"bad","items":[42]}', reason: 'stop' });
    const text = '为订单增加筛选。';
    await p.input(text);
    const corrected = await p.toolbar('organize');
    assert.equal(toast(corrected), '整理完成，共 1 条，点「采用整理结果」');
    assert.deepEqual(p.calls.map(call => call.attempt), [1, 2]);
    assert.equal(p.calls[0].system, p.calls[1].system);
    assert.ok(prompt(p.calls[0]).includes(JSON.stringify(text)));
    assert.doesNotMatch(prompt(p.calls[0]), /previous answer was rejected/);
    assert.match(prompt(p.calls[1]), /previous answer was rejected/);
    assert.match(prompt(p.calls[1]), /at least one non-empty item/);
    await until(p.view, panel => panel.data.formattedBody === patch(corrected).formattedBody);
    await p.apply();
    const adopted = await until(p.view, panel => panel.data.background === '整理背景。');

    const nextText = '新增退款时间筛选。';
    await p.input(nextText);
    const failed = await p.toolbar('organize');
    assert.equal(toast(failed), '整理失败：the model did not answer with usable JSON:'.slice(0, 40));
    assert.equal(patch(failed).organizing, false);
    assert.equal(p.calls.length, 4, 'each organize action gets at most two model attempts');
    assert.deepEqual(p.calls.slice(2).map(call => call.attempt), [1, 2]);
    for (const call of p.calls.slice(2)) {
      assert.ok(prompt(call).includes(JSON.stringify(nextText)));
      assert.ok(!prompt(call).includes(JSON.stringify(text)));
    }
    const after = await until(p.view, panel => panel.data.input === nextText && panel.data.organizing === false);
    assert.equal(after.data.background, adopted.data.background);
    assert.equal(after.data.formattedBody, adopted.data.formattedBody);
    assert.deepEqual(list(after), list(adopted));
    await p.unchanged();
  });

test('market batch needs the current invocation model grant and user gesture even after an authorized success',
  { skip: !available(batch), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'invocation-permission', () => answer('已授权的结果。', ['保留现有需求。']));
    await p.input('保留现有需求。');
    const success = await p.toolbar('organize');
    assert.equal(p.calls.length, 1);
    await until(p.view, panel => panel.data.formattedBody === patch(success).formattedBody);
    await p.apply();
    const adopted = await until(p.view, panel => panel.data.background === '已授权的结果。');
    for (const extra of [{ modelText: undefined }, { modelText: false }, { userGesture: false }]) {
      const result = await p.toolbar('organize', extra);
      assert.match(toast(result), /^整理失败：/);
      assert.equal(patch(result).organizing, false);
      assert.equal(p.calls.length, 1, 'an earlier successful request must not authorize this request');
      const after = await until(p.view, panel => panel.data.organizing === false);
      assert.equal(after.data.input, adopted.data.input);
      assert.equal(after.data.background, adopted.data.background);
      assert.equal(after.data.formattedBody, adopted.data.formattedBody);
      assert.deepEqual(list(after), list(adopted));
    }
    await p.unchanged();
  });

test('market batch keeps an in-flight request route and resolves the next request from its own current model',
  { skip: !available(batch), timeout: 15_000 }, async t => {
    let release;
    const blocked = new Promise(resolve => { release = resolve; });
    t.after(() => release());
    const p = await fixture(t, 'request-context', async (_request, index) => {
      if (index === 1) { await blocked; return answer('第一份结果。', ['更新登录页。']); }
      return answer('第二份结果。', ['更新导出页。']);
    });
    const firstText = '独立输入 A：更新登录页。';
    await p.input(firstText);
    const first = p.toolbar('organize');
    first.catch(() => {});
    await until(async () => p.calls.length, count => count === 1);
    const running = await p.view();
    assert.ok(nodes(running.view).some(node => node.type === 'progress' && node.label === '正在整理…'));
    p.hostContext.model = { id: 'model-B', provider: 'route-B' };
    const secondText = '独立输入 B：更新导出页。';
    await p.input(secondText);
    const denied = await p.toolbar('organize', { modelText: false });
    assert.match(toast(denied), /^整理失败：/);
    assert.equal(p.calls.length, 1);
    release();
    const firstResult = await first;
    assert.equal(toast(firstResult), '整理完成，共 1 条，点「采用整理结果」');
    assert.deepEqual([p.calls[0].provider, p.calls[0].model], ['route-A', 'model-A']);
    assert.ok(prompt(p.calls[0]).includes(JSON.stringify(firstText)));
    assert.ok(!prompt(p.calls[0]).includes(secondText));

    const secondResult = await p.toolbar('organize');
    assert.equal(toast(secondResult), '整理完成，共 1 条，点「采用整理结果」');
    assert.equal(p.calls.length, 2);
    assert.equal(p.calls[1].attempt, 1);
    assert.deepEqual([p.calls[1].provider, p.calls[1].model], ['route-B', 'model-B']);
    assert.ok(prompt(p.calls[1]).includes(JSON.stringify(secondText)));
    assert.ok(!prompt(p.calls[1]).includes(firstText));
    const final = await until(p.view, panel => panel.data.formattedBody === patch(secondResult).formattedBody);
    assert.equal(final.data.input, secondText);
    assert.ok(nodes(final.view).some(node => node.type === 'text' && node.text === '模型 · route-B · model-B'));
    assert.match(final.data.formattedBody, /第二份结果。/);
    assert.deepEqual(list(final), [], 'a preview must not create runnable entries until adoption');
    await p.apply();
    assert.deepEqual(list(await until(p.view, panel => panel.data.background === '第二份结果。')), ['更新导出页。']);
    await p.unchanged();
  });

test('market batch Organize uses the button input snapshot ahead of stale field changes and publishes the submitted input',
  { skip: !available(batch), timeout: 15_000 }, async t => {
    const p = await fixture(t, 'input-snapshot', (_request, index) =>
      answer('快照整理结果 ' + index, ['采用本次按钮提交的需求 ' + index]));
    const inputs = [
      ['旧字段 A：保留旧账号入口。', '新快照 A：登录页增加短信验证码。'],
      ['旧字段 B：保留旧报表入口。', '新快照 B：导出页支持选择 CSV 字段。'],
    ];
    for (const [index, [oldText, submittedText]] of inputs.entries()) {
      await p.input(oldText);
      const before = await until(p.view, panel => panel.data.input === oldText);
      const result = await p.toolbar('organize', { value: { values: { 'data.input': submittedText } } });
      assert.equal(result.deferred, true);
      assert.equal(toast(result), '整理完成，共 1 条，点「采用整理结果」');
      assert.equal(p.calls.length, index + 1);
      const call = p.calls[index];
      assert.equal(call.attempt, 1);
      assert.ok(prompt(call).includes(JSON.stringify(submittedText)));
      assert.ok(!prompt(call).includes(oldText), 'the previous field event must not replace the button snapshot');
      if (index > 0) assert.ok(!prompt(call).includes(inputs[index - 1][1]));
      assert.equal(patch(result).input, submittedText);
      const after = await until(p.view, panel => panel.data.input === submittedText
        && panel.data.formattedBody === patch(result).formattedBody);
      assert.equal(after.live, true);
      assert.notEqual(after.rev, before.rev);
      assert.equal(after.data.input, submittedText);
      assert.deepEqual(list(after), []);
      assert.equal(nodes(after.view).find(node => node.action === 'applyFormatted')?.label, '采用整理结果');
    }
    await p.unchanged();
  });
