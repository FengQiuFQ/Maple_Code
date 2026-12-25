import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, stat, writeFile } from 'node:fs/promises';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { printableLoadHook } from '../../app/src/main/assets/plugin_host/compat-printable.mjs';
import { available, open } from './plugin_business_helpers.mjs';

const printable = ['dsh-go-printable-doc-1.1.0.tgz',
  'sha512-MLdZOZ225eGS5eqREbC/vr6LOJbYacW+7ELFdPMnGpZARYd55t90fgMHHj6q5dbJaaQa7RpTkrxtkhf1XNAXfg=='];
const archive = fileURLToPath(new URL('../../work/dsh-go-audit-233/packages/' + printable[0], import.meta.url));
const sourceHash = 'd028e7ba861168d36355533ef8b915b360b263c21e06ae1106129be6c0ebbb4c';
const manifest = { name: 'dsh-go-printable-doc', version: '1.1.0' };
const evidence = new URL('../../work/plugin-dev/audit23/round38/printable/', import.meta.url);
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const blocked = {
  en: 'Checks not run: child process execution is disabled',
  zh: '环境自检未执行：插件进程未启用子进程',
};

async function originalSource() {
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), printable[1]);
  const matrix = await readFile(new URL('../../docs/DSH_PLUGIN_MATRIX.csv', import.meta.url), 'utf8');
  assert.ok(matrix.split(/\r?\n/).find(row => row.startsWith('dsh-go-printable-doc,1.1.0,'))?.endsWith(',' + printable[1]));
  const extracted = spawnSync('tar', ['-xOf', archive, 'package/lib/index.js'], { encoding: 'utf8' });
  assert.equal(extracted.status, 0, extracted.stderr);
  assert.equal(sha(extracted.stdout), sourceHash);
  return extracted.stdout;
}

async function files(directory, root = directory) {
  const result = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) result.push(...await files(path, root));
    else result.push({ path: relative(root, path).replaceAll('\\', '/'), sha256: sha(await readFile(path)),
      mtimeMs: (await stat(path)).mtimeMs });
  }
  return result.sort((a, b) => a.path.localeCompare(b.path));
}

function unperformed(view, target, locale) {
  assert.equal(view.live, true);
  assert.deepEqual(view.issues, []);
  assert.equal(view.view.v, 2);
  assert.equal(view.view.title, locale === 'en' ? 'Printable doc' : '打印文档');
  assert.equal(view.data.skillVersion, '1.1.0');
  assert.equal(view.data.versionTone, 'good');
  assert.equal(view.data.versionCaption, locale === 'en' ? 'pack 1.1.0' : '包版本 1.1.0');
  assert.equal(view.data.pathLine, target);
  assert.deepEqual(view.data.checks, []);
  assert.equal(view.data.checksSummary, blocked[locale]);
  assert.equal(view.data.tip, blocked[locale]);
  assert.equal(view.data.tipTone, 'warn');
  assert.ok(view.view.children.some(child => child.type === 'actions' &&
    child.items.some(action => action.action === 'redeploy')));
}

test('printable import adaptation matches only the fixed package source and preserves executable self-checks',
  { skip: !available(printable) }, async () => {
    const source = await originalSource();
    const dir = fileURLToPath(new URL('./printable-synthetic-package/', import.meta.url));
    const url = pathToFileURL(join(dir, 'lib/index.js')).href;
    const context = { format: 'module' };
    for (const other of [{ ...manifest, name: 'different-package' }, { ...manifest, version: '1.1.1' }])
      assert.equal(printableLoadHook(dir, other), undefined);
    const hook = printableLoadHook(dir, manifest);
    const run = (target, result) => {
      let calls = 0;
      const value = hook(target, context, (nextUrl, nextContext) => {
        calls++;
        assert.equal(nextUrl, target);
        assert.equal(nextContext, context);
        return result;
      });
      assert.equal(calls, 1);
      return value;
    };
    const result = { format: 'module', source, shortCircuit: false };
    const adapted = run(url, result);
    assert.notEqual(adapted, result);
    assert.equal(result.source, source);
    assert.equal(adapted.shortCircuit, false);
    assert.equal(run(url, { format: 'module', source: Buffer.from(source) }).source, adapted.source);
    assert.match(adapted.source, /const checksBlocked = process\.permission\?\.has\('child'\) === false/);
    assert.match(adapted.source, /const checks = checksBlocked \? \[\] : selfCheck\(\)/);
    const selfCheck = text => text.slice(text.indexOf('function shell ('), text.indexOf('export function apply'));
    assert.equal(selfCheck(adapted.source), selfCheck(source), 'all seven existing probes stay intact for a permitted host');
    for (const target of [url + '?query', url + '#fragment', url.replace('/lib/index.js', '/other/index.js'), url + '.copy'])
      assert.equal(run(target, result), result);
    for (const changed of [
      { format: 'commonjs', source }, { format: 'module', source: null },
      { format: 'module', source: source + '\n// same version, changed bytes\n' },
      { format: 'module', source: adapted.source },
    ]) assert.equal(run(url, changed), changed);
  });

test('fixed printable archive exposes its original skill and unperformed checks across panels, no-op redeploy and restart',
  { skip: !available(printable) }, async t => {
    let originals;
    const p = await open(t, printable, async pkg => { originals = await files(pkg); }, [], { offlineImports: true });
    assert.equal(sha(await readFile(join(p.pkg, 'lib/index.js'))), sourceHash);
    assert.equal(originals.length, 15);
    assert.equal(p.init.native.state, 'ok');
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands, []);
    assert.equal(p.init.registeredSkills, 1);
    assert.equal(p.init.native.contributes.panels.find(panel => panel.id === 'printdoc').ready, true);
    const target = join(p.home, 'skills', 'printable-doc');
    const deployed = await files(target);
    const payload = await files(join(p.pkg, 'payload'));
    assert.equal(deployed.length, 9);
    assert.deepEqual(deployed.map(({ mtimeMs, ...row }) => row), payload.map(({ mtimeMs, ...row }) => row));
    assert.deepEqual(await readdir(dirname(target)), ['printable-doc']);
    const skillRaw = await readFile(join(p.pkg, 'payload', 'SKILL.md'), 'utf8');
    assert.equal(sha(skillRaw), '530d75a382fef63bdf31f7a4bc772acabc0875123d08a935715834d61c18f2a9');
    const header = /^---\r?\n([\s\S]+?)\r?\n---(?:\r?\n|$)/u.exec(skillRaw);
    assert.ok(header);
    const description = header[1].split(/\r?\n/).find(line => line.startsWith('description: ')).slice('description: '.length);
    const whenToUse = '用户要一份能直接打印的 Word/PDF，重点在版面与观感；不是改现有文档样式，也不是做 PPT。';
    const skillBody = skillRaw.slice(header[0].length).trim();
    const catalog = await p.request('skills.list');
    assert.equal(catalog.skills.length, 1);
    assert.deepEqual(catalog.skills.map(item => [item.name, item.description, item.whenToUse]),
      [['printable-doc', description, whenToUse]]);
    assert.deepEqual(catalog.skills[0].invocation, { modelInvocable: true, userInvocable: true });
    assert.equal(catalog.skills[0].path, join(p.pkg, 'payload', 'SKILL.md'));
    assert.deepEqual(catalog.skills[0].resourceBase, { kind: 'directory', path: join(p.pkg, 'payload') });
    assert.equal(catalog.skills[0].content, undefined);
    const loadedSkill = await p.request('skills.get', { name: 'printable-doc' });
    assert.equal(loadedSkill.name, 'printable-doc');
    assert.equal(loadedSkill.content, skillBody);
    assert.deepEqual(loadedSkill.resources.toSorted(), payload.map(item => item.path).toSorted());
    const resources = [];
    for (const path of ['references/layout.md', 'scripts/printdoc.py']) {
      const resource = await p.request('skills.resource', { name: 'printable-doc', path });
      const bytes = await readFile(join(p.pkg, 'payload', path));
      assert.equal(resource.name, 'printable-doc');
      assert.equal(resource.path, path);
      assert.deepEqual(Buffer.from(resource.content), bytes);
      resources.push({ path, bytes: bytes.length, sha256: sha(bytes) });
    }
    const rejectedPaths = ['../package.json', 'scripts/../../package.json',
      '.maple-data/.dsh/skills/printable-doc/SKILL.md', 'scripts\\printdoc.py'];
    for (const path of [...rejectedPaths, join(p.pkg, 'package.json')])
      await assert.rejects(p.request('skills.resource', { name: 'printable-doc', path }), /Invalid skill resource path/);
    assert.deepEqual(await p.request('skills.list'), catalog, 'invalid resource paths preserve the real skill registration');
    const global = await p.request('view', { id: 'printdoc', scope: {}, locale: 'en' });
    unperformed(global, target, 'en');
    const scope = { sessionId: 'printable-synthetic' };
    const session = await p.request('view', { id: 'printdoc', scope, locale: 'zh-Hans' });
    unperformed(session, target, 'zh');
    const reopened = await p.request('view', { id: 'printdoc', scope: {}, locale: 'en' });
    unperformed(reopened, target, 'en');
    assert.equal(reopened.rev, global.rev, 'reopening reads the same unchanged feed');
    const packageJson = JSON.parse(await readFile(join(p.pkg, 'package.json'), 'utf8'));
    const expectedInsert = packageJson.dshGo.contributes['composer.actions'][0].effect;
    const composer = await p.request('invoke', { id: 'printable', surface: 'composer.actions',
      scope, locale: 'en', userGesture: true });
    assert.deepEqual(composer.issues, []);
    assert.deepEqual(composer.effects, [expectedInsert]);
    const redeploy = await p.request('invoke', { id: 'printdoc', surface: 'panel', action: 'redeploy',
      scope: {}, locale: 'en', userGesture: true });
    assert.deepEqual(redeploy.issues, []);
    assert.deepEqual(redeploy.effects, [{ type: 'toast', text: 'Already up to date' }, { type: 'refresh', id: 'printdoc' }]);
    const refreshed = await p.request('view', { id: 'printdoc', scope: {}, locale: 'en' });
    unperformed(refreshed, target, 'en');
    assert.notEqual(refreshed.rev, global.rev, 'the original refresh effect retires and recreates the feed');
    assert.deepEqual(await files(target), deployed, 'no-op redeploy preserves all payload bytes and file mtimes');
    assert.deepEqual(await readdir(dirname(target)), ['printable-doc']);
    const status = await p.request('status');
    assert.equal(status.native.state, 'ok');
    assert.deepEqual(status.native.issues, []);
    assert.deepEqual(status.issues, []);
    await p.close();
    const restarted = await p.restart();
    const restored = await restarted.request('view', { id: 'printdoc', scope, locale: 'en' });
    unperformed(restored, target, 'en');
    assert.equal(restarted.init.registeredSkills, p.init.registeredSkills);
    assert.deepEqual(await restarted.request('skills.list'), catalog);
    assert.deepEqual(await restarted.request('skills.get', { name: 'printable-doc' }), loadedSkill);
    await restarted.close();
    assert.deepEqual(await files(target), deployed, 'restart follows the original current-version branch without rewriting skill files');
    assert.deepEqual(await readdir(dirname(target)), ['printable-doc']);
    for (const original of originals) assert.equal(sha(await readFile(join(p.pkg, original.path))), original.sha256, original.path);
    await mkdir(evidence, { recursive: true });
    await writeFile(new URL('adapted-business.json', evidence), JSON.stringify({
      mode: 'Original archive with exact import-memory adaptation; all child-process and network I/O remain blocked',
      spec: printable, sourceSha256: sourceHash, originalFilesUnchanged: originals.length,
      deployedFilesUnchangedThroughNoOpRedeployAndRestart: deployed.length,
      hostSha256: sha(await readFile(new URL('../../app/src/main/assets/plugin_host/host.mjs', import.meta.url))),
      adapterSha256: sha(await readFile(new URL('../../app/src/main/assets/plugin_host/compat-printable.mjs', import.meta.url))),
      init: p.init, global, session, reopened, composer, redeploy, refreshed, status,
      restartInit: restarted.init, restored,
      skills: { catalog, bodyBytes: Buffer.byteLength(skillBody), bodySha256: sha(skillBody),
        resourceNames: loadedSkill.resources, verifiedResources: resources,
        rejectedPaths: [...rejectedPaths, 'absolute package.json path'], restoredAfterRestart: true },
      limits: ['Environment checks were skipped because child-process permission is false',
        'No Python, dependency availability, DOCX generation, preview or video transcription was verified',
        'Only the existing current-version redeploy branch ran; no upgrade, backup or dependency installation ran',
        'The standard offline helper verified zero blocked side-effect attempts for both host lifetimes'],
    }, null, 2) + '\n');
    t.diagnostic('All 15 original package files and all 9 deployed payload files stayed byte-identical; redeploy/restart also preserved payload mtimes.');
  });
