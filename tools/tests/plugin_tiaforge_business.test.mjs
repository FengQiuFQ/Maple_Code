import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const tiaforge = ['dsh-tiaforge-0.9.9.tgz',
  'sha512-j+0hdj3RgcjHXMPitHED1+ouyjYPIv8y//yeAASQDSW+e298S5gCTMFtTNgIhTtKq499oO9gYWTv54GGCEfmuQ=='];
const issues = ['Unsupported external patch mount: @deepseek-ai/dsh-mcp-client', 'Unsupported injected services: credentials'];
const skillNames = ['lad-render-cloud', 'laddoc-cloud', 'plc-cloud-sim', 'plc-programming-ai-tutor',
  'tia-portal-docs', 'tiaforge-setup', 'tialink-tia-portal'];
const catalogPath = new URL('../../app/src/main/assets/plugin_dependencies.json', import.meta.url);
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

async function originalFiles(directory, prefix = '') {
  const entries = await readdir(join(directory, prefix), { withFileTypes: true });
  const groups = await Promise.all(entries.map(async entry => {
    const path = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) return originalFiles(directory, path);
    assert.equal(entry.isFile(), true, path);
    return [path];
  }));
  return groups.flat().sort();
}

async function fixture(t, name) {
  const catalog = await readFile(catalogPath);
  const transcript = [];
  let files, originals, staged, originalFilesUnchanged = false, catalogUnchanged = false;
  const p = await open(t, tiaforge, async pkg => {
    files = await originalFiles(pkg);
    originals = Object.fromEntries(await Promise.all(files.map(async file => [file, hash(await readFile(join(pkg, file)))])));
    staged = stageLocked(pkg);
    assert.deepEqual(staged.roots, { '@deepseek-ai/schemastery': '3.19.0' });
  }, issues, { offlineImports: true });
  let active = p;
  const assertRegistry = init => {
    assert.equal(init.registeredSkills, skillNames.length);
    assert.deepEqual(init.tools, []);
    assert.deepEqual(init.commands, []);
  };
  assertRegistry(p.init);
  transcript.push({ op: 'init', result: p.init });
  t.after(async () => {
    if (!process.env.MAPLE_TIAFORGE_EVIDENCE_DIR) return;
    await mkdir(process.env.MAPLE_TIAFORGE_EVIDENCE_DIR, { recursive: true });
    await writeFile(join(process.env.MAPLE_TIAFORGE_EVIDENCE_DIR, name + '.json'), JSON.stringify({
      package: tiaforge, staged, originalFilesUnchanged, originalFileCount: files.length, sha256: originals,
      dependencyCatalog: { pins: JSON.parse(catalog).length, sha256: hash(catalog), unchanged: catalogUnchanged }, transcript,
    }, null, 2) + '\n');
  });
  return {
    ...p,
    resourceNames: name => files.filter(file => file.startsWith('skills/' + name + '/')).map(file => file.slice(('skills/' + name + '/').length)).sort(),
    original: (name, path) => readFile(join(p.pkg, 'skills', name, path), 'utf8'),
    async request(op, params = {}) {
      try {
        const result = await active.request(op, params);
        transcript.push({ op, params: structuredClone(params), result });
        return result;
      } catch (error) {
        transcript.push({ op, params: structuredClone(params), error: error.message });
        throw error;
      }
    },
    async restart() {
      await active.close();
      active = await active.restart();
      assertRegistry(active.init);
      transcript.push({ op: 'restart', result: active.init });
    },
    async unchanged() {
      for (const [file, digest] of Object.entries(originals)) assert.equal(hash(await readFile(join(p.pkg, file))), digest, file);
      assert.equal(hash(await readFile(catalogPath)), hash(catalog));
      originalFilesUnchanged = true;
      catalogUnchanged = true;
    },
  };
}

test('market tiaforge exposes all seven original skill bodies and every packaged training resource through the actual host',
  { skip: !available(tiaforge), timeout: 30_000 }, async t => {
    const p = await fixture(t, 'skill-bodies-and-resources');
    const catalog = await p.request('skills.list');
    assert.deepEqual(catalog.skills.map(skill => skill.name).sort(), skillNames);
    assert.ok(catalog.skills.every(skill => skill.source === 'runtime' && skill.description.length > 0));
    for (const name of skillNames) {
      const loaded = await p.request('skills.get', { name });
      const raw = await p.original(name, 'SKILL.md');
      const body = raw.replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n?/, '');
      assert.equal(loaded.name, name);
      assert.equal(loaded.content, body);
      assert.deepEqual([...loaded.resources].sort(), p.resourceNames(name));
      for (const path of loaded.resources) {
        const resource = await p.request('skills.resource', { name, path });
        assert.deepEqual(resource, { name, path, content: await p.original(name, path) });
      }
    }
    const status = await p.request('status');
    assert.deepEqual(status.tools, []);
    assert.deepEqual([...status.issues].sort(), [...issues].sort());
    await assert.rejects(p.request('tool', { name: 'tiaforge_status', arguments: {} }), /No registered tool: tiaforge_status/);
    await p.unchanged();
  });

test('market tiaforge reloads its original curriculum on real restart and rejects resources outside the selected skill',
  { skip: !available(tiaforge), timeout: 30_000 }, async t => {
    const p = await fixture(t, 'restart-and-resource-errors');
    const name = 'plc-programming-ai-tutor';
    const path = 'references/handbook/L0-2-start-stop.md';
    const before = await p.request('skills.get', { name });
    const lesson = await p.request('skills.resource', { name, path });
    assert.match(lesson.content, /^# L0\.2 起保停/);
    assert.equal(lesson.content, await p.original(name, path));
    for (const path of ['../index.js', '../../package.json', '.credentials.yaml', '/package.json', 'references\\curriculum.md']) {
      await assert.rejects(p.request('skills.resource', { name, path }), /Invalid skill resource path/);
    }
    await assert.rejects(p.request('skills.get', { name: 'fixture-unregistered-skill' }), /Unknown plugin skill/);
    await assert.rejects(p.request('skills.resource', { name, path: 'references/fixture-missing.md' }), /ENOENT/);
    await p.restart();
    assert.deepEqual(await p.request('skills.get', { name }), before);
    assert.deepEqual(await p.request('skills.resource', { name, path }), lesson);
    assert.deepEqual((await p.request('skills.list')).skills.map(skill => skill.name).sort(), skillNames);
    const other = await fixture(t, 'independent-instance');
    assert.notEqual(other.pkg, p.pkg);
    assert.notEqual(other.home, p.home);
    assert.deepEqual(await other.request('skills.resource', { name, path }), lesson);
    await p.unchanged();
    await other.unchanged();
  });
