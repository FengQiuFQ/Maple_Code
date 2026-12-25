import assert from 'node:assert/strict';
import { mkdir, readFile, symlink, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { locatorLoadHook } from '../../app/src/main/assets/plugin_host/compat-locator.mjs';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const spec = ['dsh-locator-0.24.8.tgz',
  'sha512-TpyYzdR0p+i/bfFHVN5zDCupx8hsadg4sqreU2ASgRRgnHKvvwD93rc6cJPpzwZIMe6fOePcGZ8UQqXbBV4Exw=='];
const issues = ['Web client contributions require the original web host'];

test('locator executes original symbol extraction and outline over private workspace text offline',
  { skip: !available(spec), timeout: 45_000 }, async t => {
    const record = { package: spec, starts: [], transcript: [], verified: false,
      scope: 'original-symbol-extraction-and-outline-for-one-explicit-private-workspace-file',
      unconnected: ['Go name index', 'content search database', 'session search', 'locator_read', 'web panel'],
      networkRequests: 0, pluginSubprocesses: 0, packageScriptsExecuted: false };
    t.after(async () => {
      if (!process.env.MAPLE_LOCATOR_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_LOCATOR_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_LOCATOR_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
    });
    const first = await open(t, spec, async pkg => {
      record.originals = await originalHashes(pkg);
      assert.ok(Object.keys(record.originals).length > 100);
      record.dependencies = stageLocked(pkg);
      assert.deepEqual(record.dependencies.roots, { fflate: '0.8.3', mammoth: '1.13.0', 'pdfjs-dist': '6.5.438' });
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      const hook = await locatorLoadHook(pkg, manifest);
      assert.equal(typeof hook, 'function');
      for (const file of ['lib/index.js', 'lib/tools.js']) {
        const source = await readFile(join(pkg, file));
        const url = pathToFileURL(join(pkg, file)).href;
        const result = { format: 'module', source };
        assert.notEqual(hook(url, {}, () => result).source, source);
        assert.equal(hook(url + '?other', {}, () => result), result);
        const changed = { ...result, source: Buffer.concat([source, Buffer.from('\n')]) };
        assert.equal(hook(url, {}, () => changed), changed);
        const commonjs = { ...result, format: 'commonjs' };
        assert.equal(hook(url, {}, () => commonjs), commonjs);
      }
      for (const patch of [{ name: 'other' }, { version: '0.24.9' }, { main: './other.js' },
        { exports: { '.': { default: './other.js' } } }])
        assert.equal(await locatorLoadHook(pkg, { ...manifest, ...patch }), undefined);
      record.pinnedGuardsVerified = true;
    }, issues);
    let host = first;
    const started = () => {
      record.starts.push(host.init);
      assert.deepEqual(host.init.tools.map(tool => tool.function.name), ['locator_outline']);
      assert.deepEqual(host.init.commands, []);
      assert.deepEqual(host.init.issues, issues);
      assert.deepEqual(Object.keys(host.init.schema.properties), ['enabled']);
    };
    const request = async (name, args, sessionId = 'offline-business', hostContext) => {
      const params = { name, arguments: args, sessionId, ...(hostContext && { hostContext }) };
      try {
        const result = await host.request('tool', params);
        record.transcript.push({ params, result });
        return result.text;
      } catch (error) {
        record.transcript.push({ params, error: error.message });
        throw error;
      }
    };
    const outline = (args, sessionId, context) => request('locator_outline', args, sessionId, context);
    started();
    const path = join(host.workspace, 'source.ts');
    const body = '// synthetic declarations\nexport class MapleFixture {\n  run() { return 1; }\n}\nexport function locateMaple() { return 2; }\n';
    await writeFile(path, body);
    const full = await outline({ path: 'source.ts' });
    assert.match(full, /3 symbol\(s\)/);
    assert.match(full, /2: class MapleFixture/);
    assert.match(full, /3: method MapleFixture.run/);
    assert.match(full, /5: function locateMaple/);
    const capped = await outline({ path, maxSymbols: 1 });
    assert.match(capped, /truncated/);
    assert.doesNotMatch(capped, /locateMaple/);
    await writeFile(join(host.workspace, 'notes.txt'), 'plain text with no source declarations\n');
    assert.match(await outline({ path: 'notes.txt' }), /0 symbol\(s\)/);
    for (const args of [{ path: '../README.md' }, { path: join(host.pkg, 'package.json') },
      { path: '.hidden.ts' }, { path: 'missing.ts' }, { path: 'source.ts', maxSymbols: 201 },
      { path: 'source.ts', query: 'ignored' }]) await assert.rejects(outline(args), /workspace|会话|ENOENT|not found|Expected path|目录|文件/);
    await assert.rejects(outline({ path }, ''), /current chat|session/);
    const outside = join(host.pkg, 'outside.ts');
    await writeFile(outside, 'export class OutsideSentinel {}');
    const link = join(host.workspace, 'linked.ts');
    try {
      await symlink(outside, link, 'file');
      await assert.rejects(outline({ path: 'linked.ts' }), /workspace|会话|目录|文件/);
      record.symlinkDenied = true;
    } catch (error) {
      if (error.code !== 'EPERM') throw error;
      record.symlinkSkipped = 'Windows symlink privilege not present';
    }
    await assert.rejects(outline({ path }, 'other-session', {
      sessionId: 'other-session', workspace: { key: 'other', label: 'Other fixture' },
    }), /workspace|会话|目录|文件/);
    await assert.rejects(request('locator_find', { query: 'source' }), /No registered tool/);
    assert.equal(sha256(await readFile(path)), sha256(Buffer.from(body)));
    await host.close();
    host = await first.restart();
    started();
    assert.equal(await outline({ path }), full);
    assert.deepEqual((await host.request('status')).issues, issues);
    await host.close();
    for (const [file, digest] of Object.entries(record.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    record.originalFilesUnchanged = true;
    record.originalFunctions = ['extractSymbolsForPath', 'makeOutlineTool', 'applyOutputBudget', 'resolveWithinRoots'];
    record.verified = true;
  });
