import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { createInterface } from 'node:readline';
import test from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { available, businessEnv, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const spec = ['@parallel-web__dsh-web-search-0.1.0.tgz',
  'sha512-RjM7qAToO2woaS1f5K4c6XBSj4rVIEgq3MqfmkS091+Ilt60rehV+sw8PCXBK+pMV2+XUkUYrX3zz2BSif40wQ=='];
const entryDigest = '2f405ae9fb2e9280121f9212a79df9d8e19557ad74290b52ec9a52378295e25c';
const expectedIssues = ['Unsupported injected services: mcpManager'];

// The shared helper only permits blocked-import diagnostics. This second
// controller verifies the two intentional runtime fetch denials explicitly.
async function probeProviders(pkg) {
  const host = fileURLToPath(new URL('../../app/src/main/assets/plugin_host/host.mjs', import.meta.url));
  const script = fileURLToPath(new URL('./plugin_market_audit.offline.mjs', import.meta.url));
  const workspaces = join(dirname(pkg), 'workspaces-package');
  const env = { ...businessEnv(pkg), MAPLE_AUDIT_HOST_URL: pathToFileURL(host).href, MAPLE_AUDIT_OFFLINE_IMPORTS: '1' };
  const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
    '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + workspaces, '--allow-fs-write=' + workspaces,
    '--allow-fs-read=' + script, '--import', pathToFileURL(script).href + '?business', host, pkg, workspaces],
    { cwd: pkg, env, stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
  let serial = 0, stderr = '';
  const pending = new Map(), transcript = [];
  const exit = new Promise(resolve => child.once('exit', code => {
    for (const item of pending.values()) { clearTimeout(item.timer); item.reject(Error('host exited ' + code + ': ' + stderr)); }
    pending.clear(); resolve(code);
  }));
  child.stderr.on('data', bytes => { stderr += bytes; });
  createInterface({ input: child.stdout }).on('line', line => {
    const response = JSON.parse(line), item = pending.get(response.id);
    if (!item) return;
    clearTimeout(item.timer); pending.delete(response.id);
    if (response.error) item.reject(Error(response.error)); else item.resolve(response.result);
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial, timer = setTimeout(() => { pending.delete(id); reject(Error(op + ' timed out: ' + stderr)); }, 10000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  try {
    const init = await request('init');
    assert.deepEqual(init.issues, expectedIssues);
    for (const [name, args, message] of [
      ['web_search', { queries: ['synthetic package compatibility fixture'] }, /Parallel search request failed/],
      ['web_fetch', { url: 'https://8.8.8.8/' }, /Parallel fetch request failed/],
    ]) {
      await assert.rejects(async () => {
        try { return await request('tool', { name, arguments: args, sessionId: 'parallel-fixture' }); }
        catch (error) { transcript.push({ name, args, error: error.message }); throw error; }
      }, message);
    }
  } finally {
    child.stdin.end();
    assert.equal(await exit, 0, stderr);
  }
  const blocked = stderr.split(/\r?\n/).filter(line => line.includes('[market-audit:blocked]'));
  assert.deepEqual(blocked, ['[market-audit:blocked] "fetch"', '[market-audit:blocked] "fetch"']);
  return { transcript, blocked, successfulTransportResponses: 0 };
}

test('original Parallel providers, setup command and bundled skills mount with persistent Web selection',
  { skip: !available(spec), timeout: 50_000 }, async t => {
    const record = { package: spec, starts: [], transcript: [], verified: false,
      originalFilesUnchanged: false, liveSearchVerified: false, networkRequests: 0,
      limits: ['External requests and account/MCP connections remain unverified; the test supplies no successful transport response.'] };
    t.after(async () => {
      if (!process.env.MAPLE_PARALLEL_SEARCH_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_PARALLEL_SEARCH_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_PARALLEL_SEARCH_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
    });
    try {
      const archive = new URL('../../work/dsh-go-audit-233/packages/' + spec[0], import.meta.url);
      record.archiveSha256 = sha256(await readFile(archive));
      const first = await open(t, spec, async pkg => {
        record.originals = await originalHashes(pkg);
        const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
        assert.deepEqual([manifest.name, manifest.version, manifest.main], ['@parallel-web/dsh-web-search', '0.1.0', './lib/index.js']);
        assert.equal(sha256(await readFile(join(pkg, manifest.main))), entryDigest);
        record.dependencies = stageLocked(pkg);
      }, expectedIssues, { offlineImports: true });
      let active = first;
      const registration = init => {
        record.starts.push(init);
        assert.deepEqual(init.issues, expectedIssues);
        assert.deepEqual(init.tools.map(tool => tool.function.name).sort(), ['web_fetch', 'web_search']);
        assert.deepEqual(init.commands.map(command => command.name), ['parallel-setup']);
        assert.equal(init.commands[0].hint, 'both | search | fetch | status');
        assert.equal(init.registeredSkills, 2);
        assert.deepEqual(Object.keys(init.schema.properties), ['apiKey', 'mode', 'maxCharsTotal', 'maxCharsPerResult']);
        assert.equal(init.schema.properties.apiKey.writeOnly, true);
        assert.deepEqual(init.schema.properties.mode.enum, ['turbo', 'basic', 'advanced']);
        assert.equal(init.config.maxCharsTotal, 25000);
        assert.equal(Object.hasOwn(init.config, 'apiKey'), false);
      };
      const request = async (op, params) => {
        try {
          const result = await active.request(op, params);
          record.transcript.push({ op, params, result });
          return result;
        } catch (error) {
          record.transcript.push({ op, params, error: error.message });
          throw error;
        }
      };
      const command = args => request('command', { name: 'parallel-setup', args, sessionId: 'parallel-fixture' });
      registration(active.init);
      const listed = await request('skills.list', {});
      assert.deepEqual(listed.skills.map(skill => skill.name).sort(), ['parallel-check-docs', 'parallel-verify-claims']);
      const entrySource = await readFile(join(first.pkg, 'lib/index.js'), 'utf8');
      for (const { name } of listed.skills) {
        const skill = await request('skills.get', { name });
        assert.equal(skill.name, name);
        assert.equal(entrySource.includes(skill.content), true, 'skill must be the original package content');
        assert.deepEqual(skill.resources, []);
      }
      assert.match((await command('status')).text, /^Search: .*\. Fetch: .*\. Free when signed out\./);
      await assert.rejects(command('invalid'), /Use \/parallel-setup both, search, fetch or status\./);
      assert.match((await command('search')).text, /^Parallel selected for search\./);
      assert.match((await command('status')).text, /^Search: parallel\. Fetch: /);
      assert.match((await command('fetch')).text, /^Parallel selected for fetch\./);
      assert.match((await command('status')).text, /^Search: parallel\. Fetch: parallel\./);
      assert.match((await command(' BOTH ')).text, /^Parallel selected for search and fetch\./);
      for (const url of ['http://127.0.0.1/', 'http://localhost/', 'https://example.com/?token=fixture']) {
        await assert.rejects(request('tool', { name: 'web_fetch', arguments: { url }, sessionId: 'parallel-fixture' }),
          /public HTTP\(S\)|blocked|not allowed/i);
      }
      await active.close();
      active = await first.restart();
      registration(active.init);
      assert.match((await command('status')).text, /^Search: parallel\. Fetch: parallel\./);
      await active.close();
      record.providerProbe = await probeProviders(first.pkg);
      for (const [file, digest] of Object.entries(record.originals))
        assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
      assert.equal(sha256(await readFile(archive)), record.archiveSha256);
      record.originalFilesUnchanged = true;
      record.verified = true;
    } catch (error) {
      record.failure = error.message;
      throw error;
    }
  });
