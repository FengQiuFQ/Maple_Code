import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstat, mkdir, readFile, readdir, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';

import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const modlens = ['@liustack__modlens-3.28.1.tgz',
  'sha512-kADwMILJsPNw43FKETCwYM1Nsvq4MbsKbIXBApiIUqUL2HhTKSwuetE/uxePJE/XfVdpnIuZ2cqKPdcVQD3cvQ=='];
const issues = [
  'Web client contributions require the original web host',
];
const hash = value => createHash('sha256').update(value).digest('hex');

async function fingerprints(directory, prefix = '') {
  const files = {};
  for (const entry of await readdir(join(directory, prefix), { withFileTypes: true })) {
    const file = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) Object.assign(files, await fingerprints(directory, file));
    else {
      assert.equal(entry.isFile(), true, file);
      files[file] = { sha256: hash(await readFile(join(directory, file))),
        mtimeMs: (await stat(join(directory, file))).mtimeMs };
    }
  }
  return files;
}

test('market ModLens registers its in-process tool and rejects empty input across restart without image or network access',
  { skip: !available(modlens) }, async t => {
    const report = { package: modlens, scope: 'host-boundary-regression-only',
      imageBusinessVerified: false, transcript: [], hostBoundaryRegressionPassed: false };
    t.after(async () => {
      if (!process.env.MAPLE_MODLENS_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_MODLENS_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_MODLENS_EVIDENCE_DIR, 'report.json'), JSON.stringify(report, null, 2) + '\n');
    });
    const first = await open(t, modlens, async pkg => {
      report.originals = await fingerprints(pkg);
      assert.equal(Object.keys(report.originals).length, 35);
      report.dependencies = stageLocked(pkg);
      assert.deepEqual(report.dependencies.roots, { commander: '13.1.0', undici: '8.10.0' });
      assert.equal(Object.keys(report.dependencies.closure).length, 2);
      // undici uses CommonJS net imports which the offline runner deliberately blocks.
      // Stub only the engine's HTTP import; calls to any transport still throw.
      const transport = join(pkg, 'dist', 'node_modules', 'undici');
      await mkdir(transport, { recursive: true });
      await writeFile(join(transport, 'package.json'), JSON.stringify({ type: 'module', main: 'index.js' }));
      await writeFile(join(transport, 'index.js'), `
        function blocked() { throw Error('Unexpected ModLens network access'); }
        export { blocked as fetch, blocked as Agent, blocked as ProxyAgent, blocked as EnvHttpProxyAgent };
      `);
      report.transport = 'offline-throwing-stub';
    }, issues, { offlineImports: true });
    let active = first;
    for (let startup = 0; startup < 2; startup++) {
      report.transcript.push({ op: startup ? 'restart' : 'init', result: active.init });
      assert.deepEqual(active.init.tools.map(tool => tool.function.name), ['modlens_read_image']);
      assert.deepEqual(active.init.commands.map(command => command.name), ['modlens-settings']);
      const described = await active.request('describe');
      report.transcript.push({ op: 'describe', result: described });
      const params = { name: 'modlens_read_image', arguments: { path: '' }, sessionId: 'fixture-modlens-boundary' };
      await assert.rejects(async () => {
        try {
          await active.request('tool', params);
        } catch (error) {
          report.transcript.push({ op: 'tool', params, error: error.message });
          throw error;
        }
      }, { message: 'modlens_read_image needs a non-empty string "path".' });
      for (const file of [join(first.pkg, '.home', '.modlens', 'config.json'), join(first.home, '.modlens', 'config.json')])
        await assert.rejects(lstat(file), { code: 'ENOENT' });
      await active.close();
      if (!startup) active = await first.restart();
    }
    for (const [file, expected] of Object.entries(report.originals)) {
      assert.equal(hash(await readFile(join(first.pkg, file))), expected.sha256, file);
      assert.equal((await stat(join(first.pkg, file))).mtimeMs, expected.mtimeMs, file);
    }
    report.originalFilesUnchanged = true;
    report.sandboxCloseChecksPassed = true;
    report.privateConfigAbsent = true;
    report.hostBoundaryRegressionPassed = true;
  });
