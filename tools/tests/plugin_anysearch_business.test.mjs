import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, open, originalHashes, preload, sha256, stageLocked } from './plugin_business_helpers.mjs';
import { anysearchEntryDigest, anysearchLoadHook } from '../../app/src/main/assets/plugin_host/compat-anysearch.mjs';

const spec = ['@anysearch__anysearch-dsh-0.2.0.tgz',
  'sha512-n3uRvkYhc4yd+hMvRr6yd+mEeDZGYdIqed/5QZxdwK5z/DEdjjlmVoS75Z7+yzhXH0xLYRImnA0hcgLhfLmyDg=='];
const expectedIssues = ['Web client contributions require the original web host'];

test('original AnySearch tools validate requests, aggregate real offline failures, and restart without changing the package',
  { skip: !available(spec), timeout: 40_000 }, async t => {
    const record = { package: spec, originals: {}, starts: [], transcript: [], verified: false,
      originalFilesUnchanged: false, networkRequests: 0, pluginSubprocesses: 0,
      anonymousClient: true, successfulSearchVerified: false,
      limits: ['No upstream success response is supplied; live search remains unverified.'] };
    t.after(async () => {
      if (!process.env.MAPLE_ANYSEARCH_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_ANYSEARCH_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_ANYSEARCH_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
    });
    let first;
    try {
      const archive = new URL('../../work/dsh-go-audit-233/packages/' + spec[0], import.meta.url);
      record.archiveSha256 = sha256(await readFile(archive));
      record.preloadSha256 = sha256(await readFile(preload));
      first = await open(t, spec, async pkg => {
        record.originals = await originalHashes(pkg);
        const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
        assert.deepEqual([manifest.name, manifest.version, manifest.main], ['@anysearch/anysearch-dsh', '0.2.0', 'lib/index.js']);
        const source = await readFile(join(pkg, manifest.main));
        assert.equal(sha256(source), anysearchEntryDigest);
        const entry = pathToFileURL(join(pkg, manifest.main)).href;
        const original = { format: 'module', source };
        const hook = anysearchLoadHook(pkg, manifest);
        const rewritten = hook(entry, {}, () => original);
        assert.notEqual(rewritten, original);
        assert.match(rewritten.source, /ctx\.credentials\.resolve/);
        assert.match(rewritten.source, /ctx\.web\.registerSearchProvider/);
        assert.match(rewritten.source, /ctx\.web\.registerFetchProvider/);
        for (const changed of [{ ...manifest, name: 'other' }, { ...manifest, version: '0.2.1' }, { ...manifest, main: './lib/index.js' }])
          assert.equal(anysearchLoadHook(pkg, changed), undefined);
        const changedBytes = { format: 'module', source: Buffer.concat([source, Buffer.from('\n')]) };
        assert.equal(hook(entry, {}, () => changedBytes), changedBytes);
        assert.equal(hook(entry + '?other', {}, () => original), original);
        record.dependencies = stageLocked(pkg);
        const check = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + preload,
          '--import', pathToFileURL(preload).href, '--input-type=module', '--eval',
          `import assert from 'node:assert/strict';
           import { spawn } from 'node:child_process';
           assert.throws(() => fetch('https://offline.invalid'), /Offline plugin test blocked: fetch/);
           for (const name of ['node:http', 'node:https', 'node:net', 'node:dns'])
             await assert.rejects(() => import(name), /Offline plugin test blocked:/);
           for (const permission of ['child', 'worker', 'addons']) assert.equal(process.permission.has(permission), false);
           assert.throws(() => spawn('never-started'), /Offline plugin test blocked: child_process.spawn/);`],
          { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
        assert.equal(check.status, 0, check.error?.message ?? check.stderr);
        record.offlineProtectionVerified = true;
      }, expectedIssues);
      const registration = init => {
        assert.deepEqual(init.issues, expectedIssues);
        assert.deepEqual(init.tools.map(tool => tool.function.name), ['anysearch_capabilities', 'anysearch_batch_search', 'anysearch_search', 'web_search', 'web_fetch']);
        assert.deepEqual(init.commands, []);
        assert.deepEqual(Object.keys(init.schema.properties), ['apiKey', 'apiKeyEnv', 'baseURL', 'maxRenderedContentChars']);
        assert.equal(init.schema.properties.apiKey.writeOnly, true);
        assert.equal(Object.hasOwn(init.config, 'apiKey'), false);
        assert.equal(init.registeredPrompts, 0);
        record.starts.push(init);
      };
      let active = first;
      const call = async (name, args) => {
        try {
          const result = await active.tool(name, args);
          record.transcript.push({ name, args, result });
          return result;
        } catch (error) {
          record.transcript.push({ name, args, error: error.message });
          throw error;
        }
      };
      registration(first.init);
      for (const [name, args, error] of [
        ['anysearch_search', { query: ' \t ' }, /query must be a non-empty string/],
        ['anysearch_search', { query: 'sample', maxResults: 21 }, /maxResults must be an integer from 1 to 20/],
        ['anysearch_capabilities', { domains: [] }, /domains must contain at least one domain/],
        ['anysearch_batch_search', { items: [] }, /items must contain at least one search/],
        ['anysearch_batch_search', { items: [{ query: 'valid' }, { query: ' ' }] }, /query must be a non-empty string/],
      ]) await assert.rejects(call(name, args), error);
      for (const name of ['anysearch_capabilities', 'anysearch_search'])
        await assert.rejects(call(name, name === 'anysearch_search' ? { query: 'sample' } : {}), /AnySearch.*(network|request|fetch)/i);
      const args = { items: [{ query: ' first ' }, { query: 'second', includeContent: true }] };
      const batch = await call('anysearch_batch_search', args);
      assert.match(JSON.stringify(batch), /AnySearch batch completed: 0 succeeded, 2 failed/);
      assert.match(JSON.stringify(batch), /## 1\. first/);
      assert.match(JSON.stringify(batch), /## 2\. second/);
      assert.match(JSON.stringify(batch), /Failed: AnySearch/);
      assert.equal(batch.text.match(/Offline plugin test blocked: fetch/g)?.length, 2);
      assert.doesNotMatch(JSON.stringify(batch), /No results found/);
      await active.close();
      active = await first.restart();
      registration(active.init);
      assert.deepEqual(await call('anysearch_batch_search', args), batch);
      await active.close();
      for (const [file, digest] of Object.entries(record.originals))
        assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
      assert.equal(sha256(await readFile(archive)), record.archiveSha256);
      assert.equal(sha256(await readFile(preload)), record.preloadSha256);
      record.originalFilesUnchanged = true;
      record.verified = true;
    } catch (error) {
      record.failure = error.message;
      throw error;
    }
  });
