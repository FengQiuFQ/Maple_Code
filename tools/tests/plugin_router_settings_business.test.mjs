import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';
import { available, businessEnv, open, originalHashes, preload, sha256, stageLocked } from './plugin_business_helpers.mjs';
import { routerSettingsLoadHook } from '../../app/src/main/assets/plugin_host/compat-router-settings.mjs';

const archive = ['dsh-global-proxy-router-1.0.0.tgz',
  'sha512-aC1Ns6wXsAYqKufbSHxgrk5dZuy5k0xpfYV7E8HbeQwLgbNIYsgekCulOfYW4tit6X4wY7bUJTVth5yKuBdcYw=='];
const record = { package: archive, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false, networkCalls: 0, pluginSubprocesses: 0, packageScriptsExecuted: false,
  limits: ['Only the declared original panel and required-field validation run.',
    'No dispatcher, rule matching, connectivity, proxy operation, credential access or configuration save is verified.'] };
const nodes = value => value && typeof value === 'object'
  ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(item => item.type === 'toast')?.text;

test.after(async () => {
  if (!process.env.MAPLE_ROUTER_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_ROUTER_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_ROUTER_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
});

test('fixed router renders its original panel and validates fixture fields without applying network or config changes',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    const p = await open(t, archive, async pkg => {
      record.originals = await originalHashes(pkg);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.deepEqual([manifest.name, manifest.version, manifest.main], ['dsh-global-proxy-router', '1.0.0', 'index.js']);
      assert.deepEqual(stageLocked(pkg), { roots: {}, closure: {} });
      for (const other of [{ ...manifest, name: 'fixture' }, { ...manifest, version: '1.0.1' },
        { ...manifest, main: './index.js' }]) assert.equal(routerSettingsLoadHook(pkg, other), undefined);
      const hook = routerSettingsLoadHook(pkg, manifest);
      for (const file of ['index.js', 'lib/view.js']) {
        const raw = await readFile(join(pkg, file));
        const url = pathToFileURL(join(pkg, file)).href;
        const original = { format: 'module', source: raw };
        const rewritten = hook(url, {}, () => original);
        assert.notEqual(rewritten, original);
        assert.notEqual(rewritten.source, raw.toString('utf8'));
        const changed = { ...original, source: Buffer.concat([raw, Buffer.from('\n')]) };
        assert.equal(hook(url, {}, () => changed), changed, 'modified release passes through unchanged');
        assert.equal(hook(url + '?fixture', {}, () => original), original, 'only the exact original path is rewritten');
        if (file === 'index.js') assert.doesNotMatch(rewritten.source, /RoutingDispatcher|undici|hostMatches|persistConfig|configEditor|WRITE/);
      }
      const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + preload,
        '--import', pathToFileURL(preload).href, '--input-type=module', '--eval',
        `import assert from 'node:assert/strict';
         import { spawn } from 'node:child_process';
         assert.throws(() => fetch('http://fixture.invalid'), /Offline plugin test blocked: fetch/);
         for (const name of ['node:net', 'node:http', 'node:https', 'node:dns'])
           await assert.rejects(() => import(name), /Offline plugin test blocked:/);
         for (const permission of ['child', 'worker', 'addons']) assert.equal(process.permission.has(permission), false);
         assert.throws(() => spawn('fixture-never-started'), /Offline plugin test blocked: child_process.spawn/);`],
        { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
      assert.equal(result.status, 0, result.error?.message ?? result.stderr);
      record.offlineProtectionVerified = true;
    });
    let active = p;
    const request = async (op, params = {}) => {
      const result = await active.request(op, params);
      record.transcript.push({ op, params, result });
      if (result.issues) assert.deepEqual(result.issues, []);
      return result;
    };
    const view = (scope = {}) => request('view', { id: 'proxy', surface: 'panels', scope });
    const action = async (action, value) => {
      await delay(260); // Honor the unchanged native limit of four invocations per second.
      return request('invoke', { id: 'proxy', surface: 'panel', action,
        userGesture: true, ...(value === undefined ? {} : { value }) });
    };
    function registration(init) {
      assert.deepEqual(init.issues, []);
      assert.equal(init.native.state, 'ok');
      assert.deepEqual(init.tools, []);
      assert.deepEqual(init.commands, []);
      const panel = init.native.contributes.panels.find(item => item.id === 'proxy');
      assert.equal(panel.ready, true);
      assert.deepEqual(panel.placement, ['session.tab', 'features', 'plugin']);
      record.starts.push(init);
    }
    registration(p.init);
    const initial = await view();
    assert.equal(initial.view.v, 2);
    assert.equal(initial.data.statusText, '网络分流未挂载；配置只读');
    assert.equal(initial.data.statusTone, 'info');
    assert.equal(initial.data.defaultPolicy, 'direct');
    assert.deepEqual((await view({ sessionId: 'router-fixture' })).view, initial.view);
    assert.equal(nodes(initial.view).filter(node => node.type === 'table').length, 2);
    assert.deepEqual(nodes(initial.view).filter(node => node.action).map(node => node.action), ['rule-add', 'node-add']);
    for (const unsupported of ['enable', 'disable'])
      assert.equal(toast(await action(unsupported)), '网络分流未挂载，配置只读');
    assert.equal(toast(await action('rule-delete', { index: 0 })), '配置只读，规则未删除');
    assert.equal(toast(await action('node-delete', { index: 0 })), '配置只读，节点未删除');
    assert.equal(toast(await action('policy-change', 'proxy')), '配置只读，默认策略未更改');

    await action('rule-add');
    const rule = nodes((await view()).view).find(node => node.type === 'form');
    assert.equal(rule.submit, 'rule-save');
    assert.equal(rule.submitLabel, '校验规则');
    for (const [input, expected] of [['  ', '请填匹配内容'], ['fixture.invalid', '规则必填项校验通过；配置未保存']]) {
      const result = await action(rule.submit, { values: { 'data.form.value': input, 'data.form.type': 'domain' } });
      assert.equal(toast(result), expected);
      assert.deepEqual(result.effects, [{ type: 'toast', text: expected }]);
    }
    await action('form-cancel');
    assert.deepEqual((await view()).view, initial.view);

    await action('node-add');
    const nodeView = (await view()).view;
    const form = nodes(nodeView).find(node => node.type === 'form');
    assert.equal(form.submit, 'node-save');
    assert.equal(form.submitLabel, '校验节点');
    assert.ok(nodes(nodeView).every(node => !['data.form.user', 'data.form.pass'].includes(node.bind)));
    for (const [host, port, expected] of [['', 443, '请填有效的地址和端口'], ['fixture.invalid', 0, '请填有效的地址和端口'],
      ['fixture.invalid', 65536, '请填有效的地址和端口'], ['fixture.invalid', 7.5, '请填有效的地址和端口'],
      ['fixture.invalid', 443, '节点地址和端口校验通过；配置未保存']]) {
      const result = await action(form.submit, { values: { 'data.form.host': host, 'data.form.port': port } });
      assert.deepEqual(result.effects, [{ type: 'toast', text: expected }]);
    }
    await action('form-cancel');
    assert.deepEqual((await view()).view, initial.view);
    const status = await request('status');
    assert.equal(status.native.state, 'ok');
    await p.close();
    active = await p.restart();
    registration(active.init);
    assert.deepEqual(active.init.config, p.init.config);
    assert.deepEqual((await view()).view, initial.view);
    assert.equal((await view()).data.statusText, initial.data.statusText);
    await active.close();
    for (const [file, digest] of Object.entries(record.originals))
      assert.equal(sha256(await readFile(join(p.pkg, file))), digest, file);
    record.originalFileCount = Object.keys(record.originals).length;
    record.originalFilesUnchanged = true;
    record.verified = true;
  });
