import assert from 'node:assert/strict';
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';
import { codeartsDigests, codeartsLoadHook } from '../../app/src/main/assets/plugin_host/compat-codearts.mjs';

const spec = ['dsh-go-codearts-1.6.7.tgz',
  'sha512-0FFyE2aIWeecwShoQkiYLJWCdoq9kH0wzYxE13b4rv6g3tWw57yHM+Rx45nzc5Fw0o0bsd1QQB0zLuFmJfxWVg=='];
const expectedIssues = ['login has no effect and no on("login") handler',
  'ca-main has no view file and no panel("ca-main") registration'];
const evidence = { package: spec, originals: {}, starts: [], transcript: [], verified: false,
  expectedIssues,
  networkRequests: 0, pluginSubprocesses: 0, userCredentialsAccessed: false,
  packageScriptsExecuted: false, scope: 'Original configuration callbacks and packaged parameter table; cloud provider, login and automation execution are not mounted.' };

test.after(async () => {
  if (!process.env.MAPLE_CODEARTS_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_CODEARTS_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_CODEARTS_EVIDENCE_DIR, 'business.json'), JSON.stringify(evidence, null, 2) + '\n');
});

test('CodeArts original native settings and packaged model selection persist across restart',
  { skip: !available(spec), timeout: 35_000 }, async t => {
    const first = await open(t, spec, async pkg => {
      evidence.originals = await originalHashes(pkg);
      evidence.lockedDependencies = stageLocked(pkg);
      for (const [file, digest] of Object.entries(codeartsDigests)) assert.equal(evidence.originals[file], digest);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.equal(codeartsLoadHook(pkg, { ...manifest, version: 'other' }), undefined);
      assert.equal(codeartsLoadHook(pkg, { ...manifest, main: 'other.js' }), undefined);
      const hook = codeartsLoadHook(pkg, manifest);
      const candidate = join(pkg, '.pin-fixture');
      await mkdir(join(candidate, 'lib'), { recursive: true });
      const bytes = Object.fromEntries(await Promise.all(Object.keys(codeartsDigests)
        .map(async file => [file, await readFile(join(pkg, file))])));
      for (const [file, raw] of Object.entries(bytes)) await writeFile(join(candidate, file), raw);
      try {
        for (const [file, raw] of Object.entries(bytes)) {
          const altered = Buffer.concat([raw, Buffer.from('\n// changed test candidate\n')]);
          await writeFile(join(candidate, file), altered);
          assert.equal(codeartsLoadHook(candidate, manifest), undefined, 'all modules must match before projection: ' + file);
          await writeFile(join(candidate, file), raw);
          const result = { format: 'module', source: altered };
          assert.equal(hook(pathToFileURL(join(pkg, file)).href, {}, () => result), result);
        }
      } finally {
        await rm(candidate, { recursive: true });
      }
      evidence.fixedDigestsVerified = true;
    }, expectedIssues);
    let p = first;
    const call = async (op, params) => {
      try {
        const result = await p.request(op, params);
        evidence.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        evidence.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const view = (id, locale = 'zh-CN') => call('view', { id, locale, scope: {} });
    const invoke = async (id, action, value) => {
      await new Promise(resolve => setTimeout(resolve, 270));
      return call('invoke', { surface: 'panel', id, action, value, locale: 'zh-CN', scope: {}, userGesture: true });
    };
    const start = () => {
      evidence.starts.push(p.init);
      assert.deepEqual(p.init.tools, []);
      assert.deepEqual(p.init.commands, []);
      assert.equal(p.init.registeredLlmStream, false);
      assert.equal(p.init.registeredSessionEvents, false);
      assert.equal(p.init.config.maxConcurrentPerAccount, 2);
      assert.equal(p.init.config.keepAliveDaemon, false);
    };
    start();
    const auto = await view('ca-auto');
    assert.deepEqual(auto.issues, []);
    assert.equal(auto.view.type, 'stack');
    assert.equal(auto.data.autoOptions.length, 6);
    assert.deepEqual(auto.data.autoSelected, ['showCreditDock', 'showQueueDock']);
    const catalog = await view('ca-models');
    assert.deepEqual(catalog.issues, []);
    assert.ok(catalog.data.modelRows.length > 2);
    assert.equal(catalog.data.modelRows[0].title, 'GLM-5.2');
    assert.match(JSON.stringify(catalog.view), /包内参数表/);
    assert.match(JSON.stringify((await view('ca-models', 'en-US')).view), /Packaged parameter table/);
    evidence.parameterTable = catalog.data.modelRows;
    const changed = await invoke('ca-auto', 'autoTasks', { values: ['queueWaitUntilReady', 'showSidebarPanel'] });
    assert.deepEqual(changed.issues, []);
    assert.ok(changed.effects.some(effect => effect.type === 'toast' && effect.text === '自动任务已更新'));
    const model = catalog.data.modelRows[0].action.args.model;
    const toggled = await invoke('ca-models', 'toggle-model', { model, on: false });
    assert.deepEqual(toggled.issues, []);
    assert.ok(toggled.effects.some(effect => effect.type === 'toast' && effect.text === '已关闭'));
    await p.close();
    p = await first.restart();
    start();
    const savedAuto = await view('ca-auto');
    assert.deepEqual(savedAuto.data.autoSelected, ['queueWaitUntilReady', 'showSidebarPanel']);
    const savedModels = await view('ca-models');
    assert.equal(savedModels.data.modelRows[0].trailing, '已关闭');
    assert.equal(savedModels.data.modelRows[1].trailing, '已启用');
    const restored = await invoke('ca-models', 'toggle-model', { model, on: true });
    assert.ok(restored.effects.some(effect => effect.type === 'toast' && effect.text === '已启用'));
    const retained = catalog.data.modelRows.at(-1).action.args.model;
    for (const row of catalog.data.modelRows.slice(0, -1)) {
      const changed = await invoke('ca-models', 'toggle-model', { model: row.action.args.model, on: false });
      assert.ok(changed.effects.some(effect => effect.type === 'toast' && effect.text === '已关闭'));
    }
    const last = await invoke('ca-models', 'toggle-model', { model: retained, on: false });
    assert.ok(last.effects.some(effect => effect.type === 'toast' && effect.text === '至少保留一个模型'));
    await p.close();
    p = await first.restart();
    start();
    const single = await view('ca-models');
    assert.deepEqual(single.data.modelRows.filter(row => row.trailing === '已启用')
      .map(row => row.action.args.model), [retained]);
    evidence.lastModelGuardVerified = true;
    await p.close();
    for (const [file, digest] of Object.entries(evidence.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    evidence.originalFilesUnchanged = true;
    evidence.verified = true;
  });
