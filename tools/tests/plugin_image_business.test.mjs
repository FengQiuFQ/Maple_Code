import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const packages = [
  {
    name: 'dsh-image-designer', version: '0.1.3',
    archive: ['dsh-image-designer-0.1.3.tgz',
      'sha512-B7b04y6zquxdUS0yt0iND1m/lp6GK8+61L6pWJBDtolTy8Ue1SwvigVWc8O0z5/phTjsPGlLT6cUR0pVMKWcXw=='],
    skill: 'shenhuo-designers', status: 'shenhuo_status', issues: [],
    tools: ['shenhuo_connect', 'shenhuo_status', 'shenhuo_upload_file', 'shenhuo_download_result',
      'shenhuo_wait', 'shenhuo_resume'],
    disconnected: { status: 'not_connected', expires_at: null },
  },
  {
    name: 'dsh-image-editor', version: '0.2.0',
    archive: ['dsh-image-editor-0.2.0.tgz',
      'sha512-ueREKzCbdty2po7NFmNKf3xJYMxb0B6so6K0gyRimUq9c2fkO/XCFuKu5NDnq1OOZOQ7CoMm2j66WVO34IvDaA=='],
    skill: 'shenhuo-image-editor', status: 'shenhuo_editor_status',
    issues: ['Unsupported host service: shenhuoMcpConnection',
      'Web client contributions require the original web host'],
    tools: ['shenhuo_image_editor_info', 'shenhuo_editor_connect', 'shenhuo_editor_status',
      'shenhuo_editor_upload_file', 'shenhuo_editor_download_psd', 'shenhuo_editor_wait_for_result',
      'shenhuo_editor_resume'],
    disconnected: { status: 'not_connected', expires_at: null, connection_source: 'dsh-image-editor',
      resource: 'https://api.shenhuoai.com/external/mcp' },
  },
];

async function originalFiles(directory, prefix = '') {
  const result = {};
  for (const entry of await readdir(join(directory, prefix), { withFileTypes: true })) {
    const path = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) Object.assign(result, await originalFiles(directory, path));
    else result[path] = sha(await readFile(join(directory, path)));
  }
  return result;
}

for (const spec of packages) {
  test(`market ${spec.name} registers its original tools and skill and reports disconnected local state`,
    { skip: !available(spec.archive), timeout: 60_000 }, async t => {
      const record = { package: spec.name, version: spec.version, archive: spec.archive,
        executionLevel: 'initialization-and-local-state', transcript: [], originalPackageFilesUnchanged: false };
      t.after(async () => {
        if (!process.env.MAPLE_IMAGE_EVIDENCE_DIR) return;
        const directory = join(process.env.MAPLE_IMAGE_EVIDENCE_DIR, spec.name);
        await mkdir(directory, { recursive: true });
        await writeFile(join(directory, 'replay.json'), JSON.stringify(record, null, 2) + '\n');
      });
      try {
        let originals;
        const p = await open(t, spec.archive, async pkg => {
          originals = await originalFiles(pkg);
          const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
          assert.equal(manifest.name, spec.name);
          assert.equal(manifest.version, spec.version);
          assert.equal(manifest.main, 'src/index.js');
          assert.equal(manifest.exports['.'], './src/index.js');
          assert.deepEqual(manifest.dependencies, { '@modelcontextprotocol/sdk': '1.32.2' });
          const staged = stageLocked(pkg);
          assert.deepEqual(staged.roots, { '@modelcontextprotocol/sdk': '1.32.2' });
          assert.equal(Object.keys(staged.closure).length, 715);
          record.stagedDependencyPositions = Object.keys(staged.closure).length;
          record.originalSha256 = originals;
        }, spec.issues, { offlineImports: true });
        record.transcript.push({ op: 'init', result: p.init });
        assert.deepEqual(p.init.tools.map(tool => tool.function.name).sort(), [...spec.tools].sort());
        assert.deepEqual(p.init.native, {});
        assert.deepEqual(p.init.commands, []);
        assert.equal(p.init.registeredSkills, 1);
        const catalog = await p.request('skills.list');
        assert.deepEqual(catalog.skills.map(skill => skill.name), [spec.skill]);
        record.transcript.push({ op: 'skills.list', result: catalog });
        const skill = await p.request('skills.get', { name: spec.skill });
        const raw = await readFile(join(p.pkg, 'skills', spec.skill, 'SKILL.md'), 'utf8');
        assert.equal(skill.content, raw.replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n/, ''));
        record.transcript.push({ op: 'skills.get', name: spec.skill, sha256: sha(skill.content), resources: skill.resources });
        const status = JSON.parse((await p.tool(spec.status)).text);
        assert.deepEqual(status, spec.disconnected);
        record.transcript.push({ op: 'tool', name: spec.status, result: status });
        if (spec.name === 'dsh-image-editor') {
          const info = JSON.parse((await p.tool('shenhuo_image_editor_info')).text);
          assert.equal(info.name, spec.name);
          assert.equal(info.version, spec.version);
          assert.equal(info.stage, 'mcp-layer-workflow');
          assert.equal(info.authentication, 'personal_oauth_and_separate_website_session');
          assert.ok(info.editor_url.startsWith('https://'));
          record.transcript.push({ op: 'tool', name: 'shenhuo_image_editor_info', result: info });
        }
        await p.close();
        const restored = await p.restart();
        assert.deepEqual(restored.init, p.init);
        assert.deepEqual(await restored.request('skills.list'), catalog);
        assert.deepEqual(await restored.request('skills.get', { name: spec.skill }), skill);
        const restoredStatus = JSON.parse((await restored.tool(spec.status)).text);
        assert.deepEqual(restoredStatus, status);
        record.transcript.push({ op: 'restart', result: restored.init, localStatus: restoredStatus,
          skillSha256: sha(skill.content) });
        record.restartVerified = true;
        await restored.close();
        for (const [path, digest] of Object.entries(originals)) {
          assert.equal(sha(await readFile(join(p.pkg, path))), digest, path);
        }
        record.originalPackageFilesUnchanged = true;
        record.passed = true;
      } catch (error) {
        record.passed = false;
        record.error = { name: error.name, message: error.message, stack: error.stack };
        throw error;
      }
    });
}
