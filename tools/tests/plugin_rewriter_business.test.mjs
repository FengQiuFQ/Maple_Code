import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

// Exact original archive/SRI from docs/DSH_PLUGIN_MATRIX.csv. Both existing
// permission preloads run the same package bytes and controlled JSONL replies.
const rewriter = ['dsh-prompt-rewriter-1.14.0.tgz',
  'sha512-InHcPKWvwKfQhlWc/GCAiiN0Y4SR8YjjFzY66kxLkbDRmPY172jluMNNByQqPmK3hHTo+rMSguTkyNBuGzNDng=='];
const pkgName = 'dsh-prompt-rewriter';
const expectedIssues = ['Web client contributions require the original web host'];
const plainMode = 'This request has NO conversation history. Use only the draft and any attachments supplied with this request. Do not assume a background or rely on outside facts to invent missing requirements.';
const nodes = value => value && typeof value === 'object' ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = value => value.effects.find(effect => effect.type === 'toast')?.text;
const answer = text => ({ text, reason: 'stop' });
const context = (sessionId, suffix = 'A') => ({ sessionId,
  model: { provider: 'rewriter-provider-' + suffix, id: 'rewriter-model-' + suffix, contextWindow: 65536 } });
const draftInput = text => `Rewrite this draft into an enhanced prompt. It is the user's own text, between the triple quotes:\n\n"""\n${text}\n"""`;

async function until(read, accept) {
  const deadline = Date.now() + 3000;
  let current;
  do {
    current = await read();
    if (accept(current)) return current;
    await delay(25);
  } while (Date.now() < deadline);
  assert.fail('Rewriter did not reach the expected state: ' + JSON.stringify(current));
}

function noDraftEffect(result) {
  assert.deepEqual(result.issues, []);
  assert.ok(result.effects.every(effect => effect.type === 'toast'), JSON.stringify(result));
}

function copied(result, text) {
  assert.deepEqual(result.issues, []);
  assert.equal(result.deferred, true);
  assert.deepEqual(result.effects, [
    { type: 'copy', text },
    { type: 'toast', text: '已复制增强结果，选中原文后粘贴' },
  ]);
}

function actualDraft(call, hostContext, draft, attempt = 1) {
  assert.deepEqual(Object.keys(call).sort(), ['attempt', 'provider', 'model', 'system', 'input', 'maxTokens'].sort());
  assert.equal(call.attempt, attempt);
  assert.equal(call.provider, hostContext.model.provider);
  assert.equal(call.model, hostContext.model.id);
  assert.equal(call.input, draftInput(draft));
  assert.equal(typeof call.system, 'string');
  assert.ok(call.system.endsWith(plainMode));
  assert.doesNotMatch(call.input, /Conversation history follows as a JSON array/);
  assert.ok(Number.isSafeInteger(call.maxTokens) && call.maxTokens > 0 && call.maxTokens <= 8192);
}

async function fixture(t, mode, name, respond = () => answer('受控改写结果。')) {
  const report = { package: rewriter, offlineImports: mode.offlineImports,
    starts: [], transcript: [], calls: [], verified: false, hostCloseChecks: 0 };
  let active, originals;
  t.after(async () => {
    if (!process.env.MAPLE_REWRITER_EVIDENCE_DIR) return;
    const directory = process.env.MAPLE_REWRITER_EVIDENCE_DIR;
    await mkdir(directory, { recursive: true });
    await writeFile(join(directory, mode.name + '-' + name + '.json'), JSON.stringify(report, null, 2) + '\n');
  });
  const first = await open(t, rewriter, async pkg => {
    originals = report.originalHashes = await originalHashes(pkg);
    assert.equal(Object.keys(originals).length, 36);
    const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
    assert.equal(manifest.name, pkgName);
    assert.equal(manifest.version, '1.14.0');
    report.dependencies = stageLocked(pkg);
    assert.ok(report.dependencies.roots['@deepseek-ai/schemastery']);
  }, expectedIssues, {
    offlineImports: mode.offlineImports,
    modelCall: async request => {
      report.calls.push(structuredClone(request));
      const result = await respond(request, report.calls.length);
      report.transcript.push({ modelRequest: structuredClone(request), modelResponse: structuredClone(result) });
      return result;
    },
  });
  active = first;
  const nativeOnly = init => {
    assert.equal(init.native.state, 'ok');
    assert.deepEqual(init.native.issues, []);
    assert.deepEqual(init.tools, []);
    assert.deepEqual(init.commands, []);
    assert.deepEqual(init.native.contributes['composer.actions'].map(item => [item.id, item.ready]).sort(),
      [['predict-draft', true], ['rewrite-draft', true]]);
    assert.deepEqual(init.native.contributes.panels.map(item => [item.id, item.ready]), [['settings', true]]);
  };
  nativeOnly(first.init);
  report.starts.push(first.init);
  const sessionId = 'offline-rewriter-' + name;
  const hostContext = context(sessionId);
  const scope = { sessionId };
  const request = async (op, params = {}) => {
    const input = structuredClone(params);
    try {
      const result = await active.request(op, params);
      report.transcript.push({ op, params: input, result: structuredClone(result) });
      return result;
    } catch (error) {
      report.transcript.push({ op, params: input, error: error.message });
      throw error;
    }
  };
  const invoke = (id, draft, extra = {}) => request('invoke', {
    v: 1, pkg: pkgName, surface: 'composer.actions', id, context: { draft }, scope,
    hostContext, locale: 'zh-Hans', userGesture: true, modelText: true, ...extra,
  });
  const view = (extra = {}) => request('view', {
    v: 1, pkg: pkgName, surface: 'panels', id: 'settings', scope, hostContext, locale: 'zh-Hans', ...extra,
  });
  return {
    ...first, report, calls: report.calls, request, invoke, view, scope, hostContext,
    async save(changes) {
      const panel = await view();
      const form = nodes(panel.view).find(node => node.type === 'form');
      assert.equal(form?.submit, 'save');
      const values = Object.fromEntries(Object.entries({ ...panel.data.form, ...changes })
        .map(([key, value]) => ['data.form.' + key, value]));
      return request('invoke', { v: 1, pkg: pkgName, surface: 'panel', id: 'settings',
        scope, hostContext, locale: 'zh-Hans', userGesture: true,
        action: form.submit, value: { values } });
    },
    async blocked(id, draft, extra) {
      const count = report.calls.length;
      const outcome = await invoke(id, draft, extra).then(result => ({ result }), error => ({ error: error.message }));
      if (outcome.result) noDraftEffect(outcome.result);
      else assert.ok(outcome.error);
      assert.equal(report.calls.length, count, 'this invocation must not emit modelCall');
      return outcome;
    },
    async restart() {
      await active.close();
      report.hostCloseChecks++;
      active = await active.restart();
      nativeOnly(active.init);
      report.starts.push(active.init);
    },
    async finish(runtimeIssues = []) {
      const status = await request('status');
      assert.equal(status.native.state, 'ok');
      assert.deepEqual(status.native.issues, []);
      assert.deepEqual(status.issues.toSorted(), [...expectedIssues, ...runtimeIssues].toSorted());
      await active.close();
      report.hostCloseChecks++;
      for (const [file, digest] of Object.entries(originals))
        assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
      report.originalFilesUnchanged = true;
      report.verified = true;
    },
  };
}

for (const mode of [{ name: 'strict', offlineImports: false }, { name: 'offline-imports', offlineImports: true }]) {
  const options = { skip: !available(rewriter), timeout: 20000 };

  test(`market rewriter publishes native controls, keeps predictions off and does not call a model while reading settings (${mode.name})`, options, async t => {
    const p = await fixture(t, mode, 'idle-defaults');
    const panel = await p.view();
    assert.equal(panel.view.v, 2);
    assert.equal(panel.data.form.useCustomModel, false);
    assert.equal(panel.data.form.predictEnabled, false);
    assert.equal(panel.data.form.referenceContext, true);
    assert.equal(panel.data.form.ruleSet, 'legacy');
    assert.equal(panel.data.form.customRules, '[]');
    assert.ok(nodes(panel.view).some(node => node.bind === 'data.form.predictEnabled' && node.type === 'toggle'));
    const prediction = await p.invoke('predict-draft', '');
    noDraftEffect(prediction);
    assert.equal(toast(prediction), '请先在设置中开启输入预测');
    assert.deepEqual(await p.request('prompts', { scope: p.scope, hostContext: p.hostContext, toolStep: 0 }),
      { sections: [], context: [] });
    assert.equal(p.calls.length, 0);
    await p.finish();
  });

  test(`market rewriter sends only the explicit current draft and copies the real reply without sending (${mode.name})`, options, async t => {
    const texts = ['将登录页增加验证码入口，保留 Android 37.2。', '为订单页增加 CSV 导出，保留 @orders.kt。'];
    const outputs = ['为登录页增加验证码入口，并验证 Android 37.2 的输入及错误状态。', '为订单页增加 CSV 导出，在 @orders.kt 验证所选字段和中文内容。'];
    const p = await fixture(t, mode, 'draft-copy', (_request, index) => answer('ENHANCED\n' + outputs[index - 1]));
    for (const [index, draft] of texts.entries()) {
      const result = await p.invoke('rewrite-draft', draft);
      copied(result, outputs[index]);
      assert.equal(p.calls.length, index + 1);
      actualDraft(p.calls[index], p.hostContext, draft);
      assert.equal(p.calls[index].maxTokens, 2000);
      assert.ok(p.calls[index].system.startsWith('You are a senior prompt engineer.'));
      assert.match(p.calls[index].system, /Preserve the original intent, language/);
      assert.equal((await p.view()).data.form.ruleSet, 'legacy');
    }
    assert.ok(!p.calls[1].input.includes(texts[0]));
    assert.ok(!p.calls[1].input.includes(outputs[0]));
    await p.finish(['Unsupported host service: attachments']);
  });

  test(`market rewriter requires a new model grant and gesture on every invocation (${mode.name})`, options, async t => {
    const p = await fixture(t, mode, 'per-invocation-grants', () => answer('在登录页实现验证码入口，并验证输入状态。'));
    const draft = '登录页加验证码入口。';
    copied(await p.invoke('rewrite-draft', draft), '在登录页实现验证码入口，并验证输入状态。');
    for (const extra of [{ modelText: undefined }, { modelText: false }, { userGesture: false }])
      await p.blocked('rewrite-draft', draft, extra);
    assert.equal(p.calls.length, 1);
    copied(await p.invoke('rewrite-draft', draft), '在登录页实现验证码入口，并验证输入状态。');
    assert.deepEqual(p.calls.map(call => call.attempt), [1, 1]);
    await p.finish(['Unsupported host service: attachments']);
  });

  test(`market rewriter rejects missing routes, empty drafts and mismatched sessions without modelCall (${mode.name})`, options, async t => {
    const p = await fixture(t, mode, 'route-session-guards');
    await p.view();
    await p.blocked('rewrite-draft', '只处理本次草稿。', { hostContext: { sessionId: p.scope.sessionId } });
    await p.blocked('rewrite-draft', '只处理本次草稿。', {
      hostContext: context(p.scope.sessionId + '-other'),
    });
    await p.blocked('rewrite-draft', '只处理本次草稿。', { scope: {} });
    for (const draft of ['', ' \n\t ']) await p.blocked('rewrite-draft', draft);
    assert.equal(p.calls.length, 0);
    await p.finish(['Unsupported host service: agentDefaultModel']);
  });

  test(`market rewriter rejects envelopes outside its exact composer action contract (${mode.name})`, options, async t => {
    for (const [name, extra] of [
      ['version', { v: 2 }], ['package', { pkg: 'fixture-other-plugin' }],
      ['action', { action: 'rewrite-draft' }], ['value', { value: { draft: '旁路草稿' } }],
      ['prompt', { promptId: 'fixture-prompt-id' }],
    ]) await t.test(name, async t => {
      const p = await fixture(t, mode, 'envelope-' + name);
      await p.blocked('rewrite-draft', '只处理显式提交的草稿。', extra);
      assert.equal(p.calls.length, 0);
      await p.finish();
    });
  });

  test(`market rewriter saves original native settings and uses the persisted custom instruction after restart (${mode.name})`, options, async t => {
    const output = '按两条中文清单处理 @orders.kt，并保留 37.2。';
    const p = await fixture(t, mode, 'settings-restart', () => answer('ENHANCED\n' + output));
    const body = 'Rewrite the draft as two Chinese checklist items. Keep every file name and number exactly as typed.';
    const customRules = JSON.stringify([{ id: 'fixture', name: 'Fixture rule', body, enabled: true }]);
    const saved = await p.save({ ruleSet: 'custom:fixture', customRules, predictEnabled: true,
      referenceImages: false, referenceFiles: false, referenceContext: false, ruleShortcut: 'Ctrl+K' });
    assert.deepEqual(saved.issues, []);
    assert.equal(toast(saved), '已保存');
    const before = (await p.view()).data.form;
    assert.equal(before.ruleSet, 'custom:fixture');
    assert.equal(JSON.parse(before.customRules)[0].body, body);
    assert.equal(before.predictEnabled, true);
    assert.equal(before.referenceContext, false);
    assert.equal(before.ruleShortcut, 'Ctrl+K');
    assert.equal(p.calls.length, 0);
    await p.restart();
    assert.deepEqual((await p.view()).data.form, before);
    assert.equal(p.calls.length, 0);
    const draft = '处理 @orders.kt，版本是 37.2。';
    copied(await p.invoke('rewrite-draft', draft), output);
    actualDraft(p.calls[0], p.hostContext, draft);
    assert.ok(p.calls[0].system.startsWith(body + '\n\nOUTPUT CONTRACT\n'));
    assert.match(p.calls[0].system, /Return exactly one tagged result/);
    await p.finish(['Unsupported host service: attachments']);
  });

  test(`market rewriter validates native settings and predictions use no model without real history (${mode.name})`, options, async t => {
    const p = await fixture(t, mode, 'prediction-no-history');
    const before = (await p.view()).data.form;
    const invalid = await p.save({ customRules: '{fixture-invalid-json' });
    assert.deepEqual(invalid.issues, []);
    assert.match(toast(invalid), /JSON/);
    assert.deepEqual((await p.view()).data.form, before);
    assert.equal(toast(await p.save({ predictEnabled: true })), '已保存');
    const enabled = (await p.view()).data.form;
    assert.equal(enabled.predictEnabled, true);
    assert.equal(enabled.referenceContext, true);
    await p.blocked('predict-draft', '');
    await p.blocked('predict-draft', '', { hostContext: { sessionId: p.scope.sessionId } });
    await p.blocked('predict-draft', '已有草稿。');
    assert.equal(p.calls.length, 0);
    await p.finish(['Unsupported host service: agentDefaultModel']);
  });

  test(`market rewriter repairs one question answer and returns no copy after two questions (${mode.name})`, options, async t => {
    const output = '检查并修正订单导出逻辑，验证 CSV 的字段顺序和中文编码。';
    const p = await fixture(t, mode, 'question-retry', (_request, index) =>
      answer(index === 2 ? 'ENHANCED\n' + output : 'CLARIFY\n你想选择哪一个方案？'));
    const draft = '修正订单 CSV 导出。';
    copied(await p.invoke('rewrite-draft', draft), output);
    assert.deepEqual(p.calls.map(call => call.attempt), [1, 2]);
    for (const [index, call] of p.calls.entries()) actualDraft(call, p.hostContext, draft, index + 1);
    const unchanged = await p.invoke('rewrite-draft', draft);
    noDraftEffect(unchanged);
    assert.equal(toast(unchanged), '草稿无需修改');
    assert.deepEqual(p.calls.slice(2).map(call => call.attempt), [1, 2]);
    await p.finish(['Unsupported host service: attachments']);
  });

  test(`market rewriter caps one action at two truncated model replies and resets the next action budget (${mode.name})`, options, async t => {
    const output = '完成订单页导出，并验证 CSV 列顺序。';
    const p = await fixture(t, mode, 'two-attempt-cap', (_request, index) =>
      index <= 2 ? { text: '尚未完成的模型片段', reason: 'max-tokens' } : answer(output));
    const draft = '订单页增加 CSV 导出。';
    const failed = await p.invoke('rewrite-draft', draft);
    noDraftEffect(failed);
    assert.ok(toast(failed));
    assert.deepEqual(p.calls.map(call => call.attempt), [1, 2]);
    assert.deepEqual(p.calls.map(call => call.maxTokens), [2000, 4000]);
    for (const [index, call] of p.calls.entries()) actualDraft(call, p.hostContext, draft, index + 1);
    copied(await p.invoke('rewrite-draft', draft), output);
    assert.equal(p.calls.length, 3);
    actualDraft(p.calls[2], p.hostContext, draft);
    await p.finish(['Unsupported host service: attachments']);
  });

  test(`market rewriter keeps a pending action bound to its submitted draft and current session route (${mode.name})`, options, async t => {
    let release;
    const held = new Promise(resolve => { release = resolve; });
    t.after(() => release());
    const p = await fixture(t, mode, 'inflight-isolation', async (_request, index) => {
      if (index === 1) await held;
      return answer(index === 1 ? '第一份改写结果：验证登录页。' : '第二份改写结果：验证导出页。');
    });
    const firstDraft = '只修改登录页。', secondDraft = '只修改导出页。';
    const running = p.invoke('rewrite-draft', firstDraft);
    running.catch(() => {});
    await until(async () => p.calls.length, count => count === 1);
    const secondContext = context(p.scope.sessionId + '-second', 'B');
    const second = { scope: { sessionId: secondContext.sessionId }, hostContext: secondContext };
    await p.view(second);
    await p.blocked('rewrite-draft', secondDraft, { ...second, modelText: false });
    release();
    copied(await running, '第一份改写结果：验证登录页。');
    actualDraft(p.calls[0], p.hostContext, firstDraft);
    copied(await p.invoke('rewrite-draft', secondDraft, second), '第二份改写结果：验证导出页。');
    assert.equal(p.calls.length, 2);
    actualDraft(p.calls[1], secondContext, secondDraft);
    await p.finish(['Unsupported host service: attachments']);
  });
}
