import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, open, stageLocked, originalHashes, sha256, preload, businessEnv } from './plugin_business_helpers.mjs';
import { skymoniLoadHook, skymoniEntryDigest } from '../../app/src/main/assets/plugin_host/compat-skymoni.mjs';

const archive = ['dsh-go-plugin-skymoni-0.1.1.tgz', 'sha512-HRYPmMcCpcs+T2gSkqKdXjPumBJYGDWG35e9dfGvW4bS9z90t7VHKjafVXc4dnRA5ux7OH/ugDpDMi1OFVx5ag=='];
const issue = 'Web client contributions require the original web host';
const evidence = { package: archive, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false, networkRequests: 0, pluginSubprocesses: 0, credentialReads: 0,
  agentBehavior: { scope: ['pinned original native panels', 'pinned original command'], loginPerformed: false,
    credentialsAccessed: false, networkUsed: false, deviceUsed: false, externalPluginProgramExecuted: false },
  limits: ['Signed-out account and empty model directory only. No login, remote data, inference or account writes.'] };
test.after(async () => {
  const dir = process.env.MAPLE_SKYMONI_EVIDENCE_DIR;
  if (dir) {
    await mkdir(dir, { recursive: true });
    await writeFile(join(dir, 'business.json'), JSON.stringify(evidence, null, 2) + '\n');
  }
});

test('Skymoni retains signed-out panels, navigation and an empty model directory across restart',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    let original, manifest;
    const p = await open(t, archive, async pkg => {
      original = evidence.originals = await originalHashes(pkg);
      manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.equal(original['lib/index.js'], skymoniEntryDigest);
      evidence.dependencies = stageLocked(pkg);
      const preflight = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + preload,
        '--import', pathToFileURL(preload).href, '--input-type=module', '--eval',
        `import assert from 'node:assert/strict';
         import { spawn } from 'node:child_process';
         assert.throws(() => fetch('https://offline.invalid/'), /Offline plugin test blocked: fetch/);
         await assert.rejects(() => import('node:https'), /Offline plugin test blocked:/);
         for (const permission of ['child', 'worker', 'addons']) assert.equal(process.permission.has(permission), false);
         assert.throws(() => spawn('offline-fixture-never-started'), /Offline plugin test blocked: child_process.spawn/);`],
        { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
      assert.equal(preflight.status, 0, preflight.error?.message ?? preflight.stderr);
      evidence.offlineProtectionVerified = true;
      const hook = skymoniLoadHook(pkg, manifest);
      assert.equal(typeof hook, 'function');
      assert.equal(skymoniLoadHook(pkg, { ...manifest, version: '0.0.0' }), undefined);
      assert.equal(skymoniLoadHook(pkg, { ...manifest, name: 'other' }), undefined);
      assert.equal(skymoniLoadHook(pkg, { ...manifest, main: 'other.js' }), undefined);
      for (const file of ['lib/index.js', 'lib/provider.js']) {
        const source = await readFile(join(pkg, file));
        const url = pathToFileURL(join(pkg, file)).href;
        assert.equal(typeof hook(url, {}, () => ({ format: 'module', source })).source, 'string');
        const changed = { format: 'module', source: Buffer.concat([source, Buffer.from('\n')]) };
        assert.equal(hook(url, {}, () => changed), changed);
      }
    }, [issue]);
    let current = p;
    const call = async (op, params = {}) => {
      try {
        const result = await current.request(op, params);
        evidence.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        evidence.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const view = id => call('view', { id, scope: { sessionId: 'skymoni-local' } });
    const invoke = (id, action) => call('invoke', { id, surface: 'panel', action,
      scope: { sessionId: 'skymoni-local' }, userGesture: true });
    const registration = init => {
      assert.deepEqual(init.tools, []);
      assert.deepEqual(init.commands.map(c => c.name), ['skymoni']);
      assert.equal(init.registeredLlmStream, false);
      assert.deepEqual(init.modelRoutes, []);
      evidence.starts.push(init);
    };
    registration(p.init);
    for (const id of ['account', 'models', 'usage']) {
      const result = await view(id);
      assert.match(JSON.stringify(result.view), id === 'account' ? /"action":"login"/ : /请先登录小云账户/);
      assert.deepEqual(result.issues, []);
      assert.deepEqual((await invoke(id, 'reload')).issues, []);
    }
    for (const id of ['models', 'usage']) {
      const result = await invoke('account', id);
      assert.ok(result.effects.some(e => e.type === 'open' && e.page === 'panel:' + id));
      assert.ok((await invoke(id, 'account')).effects.some(e => e.type === 'open' && e.page === 'panel:account'));
    }
    const help = await call('command', { name: 'skymoni', args: 'help' });
    assert.match(help.text, /\/skymoni status/);
    assert.match(help.text, /\/skymoni login/);
    const signedOut = /尚未登录。 请在私人会话中输入 \/skymoni login。/;
    for (const args of ['status', 'refresh', 'models', 'usage', 'checkin', 'logout confirm']) {
      assert.match((await call('command', { name: 'skymoni', args })).text, signedOut);
    }
    assert.match((await call('command', { name: 'skymoni', args: 'cancel' })).text, /当前没有待确认的授权/);
    assert.deepEqual(await call('models.list'), { modelRoutes: [] });
    const before = (await view('account')).view;
    await p.close();
    current = await p.restart();
    registration(current.init);
    assert.deepEqual((await view('account')).view, before);
    assert.match((await call('command', { name: 'skymoni', args: 'status' })).text, signedOut);
    assert.deepEqual(await call('models.list'), { modelRoutes: [] });
    await current.close();
    for (const [file, digest] of Object.entries(original)) assert.equal(sha256(await readFile(join(p.pkg, file))), digest, file);
    evidence.originalFilesUnchanged = true;
    evidence.verified = true;
  });
