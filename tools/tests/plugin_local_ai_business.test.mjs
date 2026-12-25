import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, open, originalHashes, preload, sha256 } from './plugin_business_helpers.mjs';
import { readonlyOllamaFetch, rewriteLocalAi } from '../../app/src/main/assets/plugin_host/compat-local-ai.mjs';

// The helper owns a fresh temporary package;
// no project overlay, preload change, or source rewrite on disk.
const archive = ['dsh-local-ai-0.2.44.tgz',
  'sha512-8naZShjIrwo7pRtmgEN6vEfSXXCSfRGjpEITzMnEFqRs4Bil0ZMKAWSx/r+DPEiYjbCgDBHC2vFL04EhLWnQdA=='];
const digest = '30ea67329dd1de9456dfc9f10f7d45f7222ac991fbba602ca69489a64d059674';
const baseURL = 'http://127.0.0.1:11434';
const evidence = { package: archive, sourceSha256: digest, registrationVerified: false,
  transportVerified: false, starts: [], requests: [], originalToolCallbacksInvoked: 0,
  callbacksVerified: false, callbackFailures: [], offlineProtectionVerified: false,
  networkRequests: 0, pluginSubprocesses: 0, packageScriptsExecuted: false,
  limits: ['Original list/show callbacks replay the unchanged offline preload failure only.',
    'List/show success values, original renderers and server responses still need callback replay; no offline callback transport fixture is mounted.'] };

test.after(async () => {
  const directory = process.env.MAPLE_LOCAL_AI_EVIDENCE_DIR;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'business.json'), JSON.stringify({ ...evidence,
    verified: evidence.registrationVerified && evidence.transportVerified && evidence.callbacksVerified
      && evidence.offlineProtectionVerified }, null, 2) + '\n');
});

function registration(init) {
  assert.deepEqual(init.issues, []);
  assert.deepEqual(init.tools.map(tool => tool.function.name), ['ollama_list', 'ollama_show']);
  const show = init.tools.find(tool => tool.function.name === 'ollama_show').function.parameters;
  assert.equal(show.properties.name.type, 'string');
  assert.deepEqual(show.required, ['name']);
  assert.deepEqual(init.commands, []);
  assert.equal(init.registeredLlmStream, false);
  assert.equal(init.registeredSessionEvents, false);
  for (const field of ['registeredToolGuards', 'registeredPrompts', 'registeredSkills']) assert.equal(init[field], 0);
  assert.deepEqual(Object.keys(init.schema.properties), ['baseURL']);
  assert.equal(init.schema.properties.baseURL.default, baseURL);
  assert.deepEqual(init.config, { baseURL });
}

test('fixed original local-ai registers only two queries and its actual config across restart',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    let originals;
    const first = await open(t, archive, async pkg => {
      originals = evidence.originalSha256 = await originalHashes(pkg);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.deepEqual([manifest.name, manifest.version, manifest.main], ['dsh-local-ai', '0.2.44', './lib/index.js']);
      assert.deepEqual(manifest.dependencies ?? {}, {});
      const raw = await readFile(join(pkg, 'lib/index.js'));
      assert.equal(sha256(raw), digest);
      assert.equal(typeof rewriteLocalAi(manifest, 'lib/index.js', raw), 'string');
      assert.equal(rewriteLocalAi({ ...manifest, version: 'other' }, 'lib/index.js', raw), undefined);
      assert.equal(rewriteLocalAi(manifest, 'lib/index.js', Buffer.concat([raw, Buffer.from('\n')])), undefined);
    });
    registration(first.init);
    evidence.starts.push(first.init);
    await first.close();
    const restored = await first.restart();
    registration(restored.init);
    evidence.starts.push(restored.init);
    assert.deepEqual(restored.init.tools, first.init.tools);
    assert.deepEqual(restored.init.schema, first.init.schema);
    await restored.close();
    for (const [file, hash] of Object.entries(originals)) {
      assert.equal(sha256(await readFile(join(first.pkg, file))), hash, file);
    }
    evidence.originalFilesUnchanged = true;
    evidence.registrationVerified = true;
  });

test('original local-ai list/show callbacks fail at the unchanged offline IO boundary',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    let originals;
    const p = await open(t, archive, async pkg => {
      originals = await originalHashes(pkg);
      const preflight = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + preload,
        '--import', pathToFileURL(preload).href, '--input-type=module', '--eval',
        `import assert from 'node:assert/strict';
         import { spawn } from 'node:child_process';
         assert.throws(() => fetch('http://127.0.0.1:11434/api/tags'), /^Error: Offline plugin test blocked: fetch$/);
         for (const name of ['node:http', 'node:https', 'node:net', 'node:dns'])
           await assert.rejects(() => import(name), /Offline plugin test blocked:/);
         for (const permission of ['child', 'worker', 'addons'])
           assert.equal(process.permission.has(permission), false);
         assert.throws(() => spawn('offline-fixture-never-started'), /Offline plugin test blocked: child_process.spawn/);`],
        { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
      assert.equal(preflight.status, 0, preflight.error?.message ?? preflight.stderr);
      evidence.offlineProtectionVerified = true;
    });
    registration(p.init);
    for (const [name, args] of [['ollama_list', {}], ['ollama_show', { name: 'fixture-model' }]]) {
      await assert.rejects(p.tool(name, args), error => {
        assert.equal(error.message, 'Offline plugin test blocked: fetch');
        evidence.callbackFailures.push({ name, arguments: args, error: error.message });
        return true;
      });
      evidence.originalToolCallbacksInvoked++;
    }
    const status = await p.request('status');
    assert.deepEqual(status.issues, []);
    assert.deepEqual(status.tools, p.init.tools);
    await p.close();
    for (const [file, hash] of Object.entries(originals))
      assert.equal(sha256(await readFile(join(p.pkg, file))), hash, file);
    assert.equal(evidence.originalToolCallbacksInvoked, 2);
    assert.equal(evidence.networkRequests, 0);
    assert.equal(evidence.pluginSubprocesses, 0);
    evidence.callbacksVerified = true;
  });

test('exported local query boundary uses memory transport for accepted and rejected requests', async () => {
  const signal = new AbortController().signal;
  const payload = { models: [{ name: 'fixture-model', size: 2048 }] };
  const transport = async (url, init) => {
    evidence.requests.push({ url, method: init.method ?? 'GET', redirect: init.redirect,
      credentials: init.credentials, body: init.body ?? null });
    assert.equal(init.redirect, 'error');
    assert.equal(init.credentials, 'omit');
    return new Response(JSON.stringify(payload), { headers: { 'content-type': 'application/json' } });
  };
  for (const [url, init] of [
    [baseURL + '/api/tags', { signal }],
    ['http://[::1]:11434/api/ps', {}],
    [baseURL + '/api/show', { method: 'POST', body: '{"name":"fixture-model"}', signal }],
  ]) assert.deepEqual(await (await readonlyOllamaFetch(url, init, transport)).json(), payload);
  assert.equal(evidence.requests.length, 3);
  const rejected = async () => assert.fail('Rejected input reached transport');
  for (const [url, init] of [
    ['https://example.invalid/api/tags', {}], ['http://localhost:11434/api/tags', {}],
    ['file:///api/tags', {}], ['http://fixture:fixture@127.0.0.1/api/tags', {}],
    [baseURL + '/api/tags?extra=1', {}], [baseURL + '/api/tags#extra', {}],
    [baseURL + '/api/chat', { method: 'POST' }], [baseURL + '/api/pull', { method: 'POST' }],
    [baseURL + '/api/delete', { method: 'DELETE' }], [baseURL + '/api/show', {}],
    [baseURL + '/api/tags', { headers: { authorization: 'fixture' } }],
    [baseURL + '/api/tags', { headers: { cookie: 'fixture=1' } }],
  ]) await assert.rejects(readonlyOllamaFetch(url, init, rejected), /Local Ollama query unavailable/);
  const controller = new AbortController();
  controller.abort(Error('fixture-cancelled'));
  await assert.rejects(readonlyOllamaFetch(baseURL + '/api/tags', { signal: controller.signal }, rejected), /fixture-cancelled/);
  const failure = Error('fixture-transport-failure');
  await assert.rejects(readonlyOllamaFetch(baseURL + '/api/tags', {}, async () => { throw failure; }), error => error === failure);
  evidence.transportVerified = true;
});
