import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { link, mkdir, mkdtemp, readFile, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { PluginSkillServices } from '../../app/src/main/assets/plugin_host/skill-services.mjs';
import { open } from './plugin_business_helpers.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const assets = join(root, 'app/src/main/assets/plugin_host');
const compatibility = pathToFileURL(join(assets, 'compat-skill-filesystem.mjs'));
const industryArchive = join(root, 'work/dsh-go-audit-233/packages/dsh-industry-research-0.3.41.tgz');
const providerArchive = join(root, 'work/plugin-dev/vendor23/dsh-skill-filesystem-0.3.0-rc.2.tgz');
const industrySri = 'sha512-yqcW9fia41543E3RvKZTKRYfX9UljXuStC7XOx3yR7KGFae9Eu7JWEXgNk+9vSItkjdcU+wssD2jkcl51HmybQ==';
const providerSri = 'sha512-naDQLYAaIIxioYw9AUX3A/GARuAFZr+Du/Y8c45MYmVCD1Woa1/GG/bDGnb4colcUOnBARNBDP5qSaDTchciwQ==';

function moduleUrl(directory) {
  const url = new URL(compatibility);
  if (directory !== undefined) url.searchParams.set('directory', directory);
  return url;
}

const skill = (name, body = '# Actual body\n真实方法😀', extra = '') =>
  `---\nname: ${name}\ndescription: 'Actual description 实际说明'\n${extra}---\n\n${body}\n`;

async function fixture(t) {
  const directory = await mkdtemp(join(tmpdir(), 'maple-skill-provider-')), pkg = join(directory, 'package');
  await mkdir(pkg);
  const module = await import(moduleUrl(pkg).href), reports = [], providers = [];
  const registry = new PluginSkillServices(pkg);
  t.after(async () => {
    await registry.close();
    await Promise.all(providers.map(provider => provider.dispose()));
    await rm(directory, { recursive: true, force: true });
  });
  const provider = (config = {}, control = {}) => {
    const value = new module.FileSystemSkillProvider({ logger: { warn: message => reports.push(message) } }, control,
      { providerName: 'industry-research', includeDefaultRoots: false, customSkillDirs: ['skills'], watch: false, ...config });
    providers.push(value);
    return value;
  };
  const file = async (path, content) => {
    const absolute = join(pkg, path);
    await mkdir(dirname(absolute), { recursive: true });
    await writeFile(absolute, content);
    return absolute;
  };
  return { directory, pkg, module, registry, provider, file, reports };
}

async function verifiedArchive(t, path, sri) {
  if (!existsSync(path)) { t.skip('Original package audit corpus is not present'); return false; }
  assert.equal('sha512-' + createHash('sha512').update(await readFile(path)).digest('base64'), sri);
  return true;
}

function extract(path, directory) {
  const result = spawnSync('tar', ['-xf', path, '-C', directory], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
}

test('the peer exports only the observed provider class and requires its host package binding', async t => {
  const f = await fixture(t);
  assert.deepEqual(Object.keys(f.module), ['FileSystemSkillProvider']);
  for (const directory of [undefined, '', '.', '../package', 'package\0']) {
    await assert.rejects(import(moduleUrl(directory).href), /package directory is not configured/);
  }
  const second = await fixture(t);
  await f.file('skills/one/SKILL.md', skill('one'));
  await second.file('skills/two/SKILL.md', skill('two'));
  assert.deepEqual((await f.provider().list()).map(item => item.name), ['one']);
  assert.deepEqual((await second.provider().list()).map(item => item.name), ['two']);
});

test('directory and flat skills expose upstream metadata, with full bodies loaded separately', async t => {
  const f = await fixture(t);
  const path = await f.file('skills/method/SKILL.md', skill('method', '# Method\n中文😀',
    "whenToUse: 'When actual research is requested'\nmetadata:\n  pack: fixture\ndisable-model-invocation: yes\nuser-invocable: '0'\n"));
  await f.file('skills/flat.md', skill('flat'));
  await f.file('skills/method/references/framework.md', '# Actual reference');
  const provider = f.provider();
  const candidates = await provider.list({ cwd: '/ignored-workspace', host: 'ignored-host' });
  assert.deepEqual(candidates.map(item => item.name), ['flat', 'method']);
  const candidate = candidates[1];
  assert.equal(candidate.content, undefined);
  assert.equal(candidate.path, path);
  assert.deepEqual(candidate.locator, { path, directory: dirname(path) });
  assert.equal(candidate.provider, 'industry-research');
  assert.equal(candidate.source, 'custom');
  assert.equal(candidate.rank, 300);
  assert.deepEqual(candidate.metadata, { pack: 'fixture' });
  assert.deepEqual(candidate.invocation, { modelInvocable: false, userInvocable: false });
  const loaded = await provider.get(candidate);
  assert.equal(loaded.content, '# Method\n中文😀');
  assert.equal(loaded.whenToUse, 'When actual research is requested');
  assert.equal(loaded.locator, undefined);
  f.registry.registerProvider(() => provider);
  assert.equal((await f.registry.get('method')).content, loaded.content);
  assert.deepEqual(await f.registry.listResources('method'), ['references/framework.md', 'SKILL.md'].sort((a, b) => a.localeCompare(b)));
  assert.equal((await f.registry.readResource('method', 'references/framework.md')).content, '# Actual reference');
});

test('default roots, watchers and roots outside the bound package are rejected', async t => {
  const f = await fixture(t);
  for (const config of [{ includeDefaultRoots: undefined }, { includeDefaultRoots: true }, { watch: undefined },
    { watch: true }, { dshHome: f.pkg }, { agentsHome: f.pkg }, { bundledSkillDir: f.pkg }]) {
    assert.throws(() => f.provider(config), /require package custom roots/);
  }
  for (const path of ['..', '../outside', f.directory, f.pkg + '-sibling']) {
    assert.throws(() => f.provider({ customSkillDirs: [path] }), /leaves its package directory/);
  }
  await f.file('.maple-data/private/SKILL.md', skill('private'));
  const result = await f.provider({ customSkillDirs: ['.maple-data'] }).list();
  assert.deepEqual(result, { candidates: [], complete: false });
  assert.match(f.reports.at(-1), /Skill asset is private/);
});

test('malformed frontmatter is reported and skipped without hiding valid package skills', async t => {
  const f = await fixture(t);
  await f.file('skills/valid/SKILL.md', skill('valid'));
  await f.file('skills/no-frontmatter.md', '# No metadata');
  await f.file('skills/invalid.md', '---\nname: bad\ndescription: [\n---\nbody');
  await f.file('skills/legacy.md', skill('legacy', '# Body', 'modelInvocable: true\n'));
  await f.file('skills/alias.md', skill('alias', '# Body', 'metadata: &alias { x: 1 }\nother: *alias\n'));
  await f.file('skills/prototype.md', skill('prototype-key', '# Body', 'metadata:\n  __proto__: { bad: true }\n'));
  const provider = f.provider({ customSkillDirs: ['missing', 'skills'] });
  assert.deepEqual((await provider.list()).map(item => item.name), ['valid']);
  assert.equal(f.reports.length, 5);
  assert.match(f.reports.join('\n'), /missing YAML frontmatter/);
  assert.match(f.reports.join('\n'), /unsupported invocation/);
  assert.match(f.reports.join('\n'), /Unsupported skill YAML syntax/);
  const candidate = (await provider.list())[0];
  await rm(candidate.path);
  assert.equal(await provider.get(candidate), undefined);
});

test('provider loads only its own discovered candidates and ignores mutated locator paths', async t => {
  const f = await fixture(t);
  const path = await f.file('skills/method/SKILL.md', skill('method'));
  const provider = f.provider(), [candidate] = await provider.list();
  await assert.rejects(provider.get({ ...candidate }), /not owned by this provider/);
  candidate.locator.path = join(f.directory, 'outside.md');
  candidate.path = candidate.locator.path;
  assert.equal((await provider.get(candidate)).path, path);
  assert.equal((await provider.get(candidate)).content, '# Actual body\n真实方法😀');
});

test('directory links and shared hard links preserve the existing package asset boundary', async t => {
  const f = await fixture(t), outside = join(f.directory, 'outside');
  await mkdir(outside);
  await writeFile(join(outside, 'SKILL.md'), skill('external'));
  await f.file('skills/inside/SKILL.md', skill('inside'));
  await symlink(outside, join(f.pkg, 'linked'), process.platform === 'win32' ? 'junction' : 'dir');
  await symlink(outside, join(f.pkg, 'skills', 'linked'), process.platform === 'win32' ? 'junction' : 'dir');
  assert.deepEqual((await f.provider().list()).map(item => item.name), ['inside']);
  assert.deepEqual(await f.provider({ customSkillDirs: ['linked'] }).list(), { candidates: [], complete: false });
  await link(join(outside, 'SKILL.md'), join(f.pkg, 'skills', 'shared.md'));
  assert.deepEqual(await f.provider().list(), { candidates: [], complete: false });
  assert.match(f.reports.join('\n'), /package-owned files/);
});

test('actual asset size and total discovery budgets are enforced before content is published', async t => {
  const f = await fixture(t);
  await f.file('skills/valid/SKILL.md', skill('valid'));
  await f.file('skills/too-large.md', 'x'.repeat(256 * 1024 + 1));
  assert.deepEqual(await f.provider().list(), { candidates: [], complete: false });
  assert.match(f.reports.at(-1), /asset exceeds limit/);
  await rm(join(f.pkg, 'skills', 'too-large.md'));
  for (let index = 0; index < 9; index++) await f.file(`large/skill-${index}.md`, skill('skill-' + index, 'x'.repeat(240 * 1024)));
  assert.deepEqual(await f.provider({ customSkillDirs: ['large'] }).list(), { candidates: [], complete: false });
  assert.match(f.reports.at(-1), /content exceeds total limit/);
});

test('request cancellation and registration disposal stop reads and disposal is idempotent', async t => {
  const f = await fixture(t), lifecycle = new AbortController();
  await f.file('skills/method/SKILL.md', skill('method'));
  const provider = f.provider({}, { signal: lifecycle.signal }), [candidate] = await provider.list();
  const cancelled = AbortSignal.abort(Error('actual read cancelled'));
  await assert.rejects(provider.list({ signal: cancelled }), /actual read cancelled/);
  await assert.rejects(provider.get(candidate, { signal: cancelled }), /actual read cancelled/);
  lifecycle.abort();
  await assert.rejects(provider.list(), /disposed/);
  await assert.rejects(provider.get(candidate), /disposed/);
  assert.equal(provider.dispose(), provider.dispose());
});

test('the SRI-verified rc.2 provider and fixed industry package document the supported contract', async t => {
  if (!await verifiedArchive(t, providerArchive, providerSri) || !await verifiedArchive(t, industryArchive, industrySri)) return;
  const lock = JSON.parse(await readFile(join(root, 'work/dsh-go-audit-233/upstream/runtime/locks/dsh-0.3.0-rc.2/package-lock.json'), 'utf8'));
  assert.equal(lock.packages['node_modules/@deepseek-ai/dsh-skill-filesystem'].integrity, providerSri);
  const f = await fixture(t);
  extract(industryArchive, f.directory);
  const manifest = JSON.parse(await readFile(join(f.pkg, 'package.json'), 'utf8'));
  assert.equal(manifest.name, 'dsh-industry-research');
  assert.equal(manifest.version, '0.3.41');
  const source = await readFile(join(f.pkg, 'lib/index.js'), 'utf8');
  assert.match(source, /import \{ FileSystemSkillProvider \} from "@deepseek-ai\/dsh-skill-filesystem"/);
  assert.match(source, /includeDefaultRoots: false,[\s\S]*customSkillDirs: \[skillsRoot\],[\s\S]*watch: false/);
  for (const locale of ['skills', 'skills-en']) {
    const provider = f.provider({ customSkillDirs: [join(f.pkg, locale)] });
    const candidates = await provider.list();
    assert.deepEqual(candidates.map(item => item.name), ['company-research-method', 'industry-research-method']);
    for (const candidate of candidates) {
      const raw = await readFile(candidate.path, 'utf8');
      const loaded = await provider.get(candidate);
      assert.equal(loaded.content, raw.slice(raw.indexOf('\n---', 4) + 4).trim());
      assert.equal(candidate.metadata.pack, manifest.name);
      assert.equal(loaded.whenToUse, candidate.whenToUse);
    }
    const remove = f.registry.registerProvider(() => provider);
    assert.equal((await f.registry.list()).length, 2);
    assert.match((await f.registry.get('industry-research-method')).content, /industry_map/);
    assert.match((await f.registry.readResource('industry-research-method', 'references/frameworks.md')).content, /供需|supply|demand/iu);
    await remove();
  }
});

test('the original industry package mounts and loads both skills under the normal offline host permissions',
  { skip: !existsSync(industryArchive) }, async t => {
    const { request, init } = await open(t, ['dsh-industry-research-0.3.41.tgz', industrySri], undefined,
      ['Web client contributions require the original web host']);
    assert.equal(init.tools.length, 5);
    const listed = await request('skills.list');
    assert.deepEqual(listed.skills.map(item => item.name), ['company-research-method', 'industry-research-method']);
    const loaded = await request('skills.get', { name: 'industry-research-method' });
    assert.match(JSON.stringify(loaded), /industry_map/);
    assert.doesNotMatch(JSON.stringify(loaded), /name: industry-research-method/);
    const reference = await request('skills.resource', { name: 'industry-research-method', path: 'references/frameworks.md' });
    assert.match(reference.content, /供需/);
    await assert.rejects(request('skills.resource', { name: 'industry-research-method', path: '../../../package.json' }), /Invalid skill resource path/);
  });
