import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { developerLoadHook } from '../../app/src/main/assets/plugin_host/compat-developer.mjs';
import { originalHashes } from './plugin_business_helpers.mjs';

const packages = resolve(dirname(fileURLToPath(import.meta.url)), '../../work/dsh-go-audit-233/packages');
const releases = [
  ['dsh-plugin-vscode-1.4.0', 'index.js', ['vscode_settings']],
  ['dsh-plugin-jetbrains-mono-1.1.3', 'index.js', ['jetbrains_mono_font']],
  ['dsh-go-git-panel-0.3.1', 'lib/index.js', ['git_diff_preview']],
  ['@song860__dshgo-backup-0.2.12', 'lib/index.js', ['backup_scope_preferences']],
  ['dsh-github-bot-0.10.6', 'lib/index.js', ['github_review_diff', 'github_format_suggestion']],
];

for (const [filename, entry, tools] of releases) test('fixed developer source selection: ' + filename, async t => {
  const directory = await mkdtemp(join(tmpdir(), 'maple-developer-static-'));
  t.after(() => rm(directory, { recursive: true, force: true }));
  const archive = await readFile(join(packages, filename + '.tgz'));
  const metadata = JSON.parse(await readFile(join(packages, filename + '.json'), 'utf8'));
  assert.equal('sha512-' + createHash('sha512').update(archive).digest('base64'), metadata.sri);
  const extracted = spawnSync('tar', ['-xf', join(packages, filename + '.tgz'), '-C', directory],
    { encoding: 'utf8', windowsHide: true });
  assert.equal(extracted.status, 0, extracted.stderr);
  const pkg = join(directory, 'package');
  const originals = await originalHashes(pkg);
  const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
  const raw = await readFile(join(pkg, entry), 'utf8');
  const hook = await developerLoadHook(pkg, manifest);
  assert.equal(typeof hook, 'function');
  const url = pathToFileURL(join(pkg, entry)).href;
  const transformed = hook(url, {}, () => ({ format: 'module', source: raw })).source;
  assert.notEqual(transformed, raw);
  for (const tool of tools) assert.ok(transformed.includes(tool), tool);
  const checked = spawnSync(process.execPath, ['--check', '--input-type=module'],
    { input: transformed, encoding: 'utf8', windowsHide: true });
  assert.equal(checked.status, 0, checked.stderr);
  assert.doesNotMatch(transformed, /from ['"](?:node:child_process|node:worker_threads|\.\/git\.js|\.\/ssh\.js|\.\/token\.js|\.\/lib\/(?:download|proxy|server)\.js)['"]/);
  assert.doesNotMatch(transformed, /\b(?:spawn|exec|fetch|createProxy|launchServer|startJob)\s*\(/);
  if (manifest.name === 'dsh-go-git-panel') {
    assert.doesNotMatch(transformed, /\b(?:ui|statusLines|repoFor|sessionWorkspace)\s*\(/);
    assert.ok(transformed.includes("const kind = 'submitted'"));
    assert.ok(transformed.includes("submit: 'preview'"));
  }
  if (manifest.name === '@song860/dshgo-backup') {
    assert.ok(transformed.includes("'.maple-data', 'backup-scope-prefs.json'"));
    assert.doesNotMatch(transformed, /homedir|DSH_HOME|discoverWorkspaces|collectPluginFiles/);
  }
  assert.equal(await developerLoadHook(pkg, { ...manifest, version: 'unexpected' }), undefined);
  assert.equal(await developerLoadHook(pkg, { ...manifest, main: 'unexpected.js' }), undefined);
  assert.equal(hook(url, {}, () => ({ format: 'module', source: raw + '\n' })).source, raw + '\n');
  assert.equal(hook(url + '?other', {}, () => ({ format: 'module', source: raw })).source, raw);
  assert.deepEqual(await originalHashes(pkg), originals);
  // Preflight rejects a modified original module before selecting any subset.
  await writeFile(join(pkg, entry), raw + '\n');
  assert.equal(await developerLoadHook(pkg, manifest), undefined);
});
