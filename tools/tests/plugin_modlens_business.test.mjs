import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstat, mkdir, readFile, readdir, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';

import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const modlens = ['@liustack__modlens-3.28.1.tgz',
  'sha512-kADwMILJsPNw43FKETCwYM1Nsvq4MbsKbIXBApiIUqUL2HhTKSwuetE/uxePJE/XfVdpnIuZ2cqKPdcVQD3cvQ=='];
const issues = [
  'Unsupported plugin services: agents, attachments, llm',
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

test('market ModLens reports its missing host services across restart without registering or executing image business',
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
    }, issues, { offlineImports: true });
    let active = first;
    for (let startup = 0; startup < 2; startup++) {
      report.transcript.push({ op: startup ? 'restart' : 'init', result: active.init });
      assert.deepEqual(active.init.tools, []);
      assert.deepEqual(active.init.commands, []);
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
      }, { message: 'No registered tool: modlens_read_image' });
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
