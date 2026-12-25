import assert from 'node:assert/strict';
import { mkdir, readFile, readdir, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const gitSpec = ['@chinatusu__local-git-0.1.1.tgz', 'sha512-BVvALG+4ffSM/3KJ6Rf6gQ5ZDY5HHN8CGqhPKV1GokJfYXNL71/W4Y0Gp7WQ183mmGKZzpqeFBVvItHw3nnU6Q=='];
const prvSpec = ['dsh-go-gh-prv-0.3.17.tgz', 'sha512-rg5k9dSHLRnOwh5sLUPYZ7uy2LHlIIYTxA2q6rGkwT8pM5ymFTJT/2BEHL9E2Syp26TabcUktHTbC0cW4SXeow=='];
const betterSpec = ['dsh-better-github-0.3.0.tgz', 'sha512-DKf5Bs5tfnjbCwwAUrR4Wfnw1YlMBJnuMpQb38VnN+5+gQJwN8GzAfXb0ePFGy0NzPllrJYDqwCDbhk2EC6vbw=='];
const tokenSpec = ['dsh-go-github-token-0.4.0.tgz', 'sha512-XcXgtrW6afpr0SiX/mHw7smJTTIfpdtFCVjIVLTbzEMRc49sEj39HhfdFNH+fN/7aOCLVQ7EVu6TdBDpVrlJfQ=='];
const offline = { offlineImports: true };
const betterIssues = ['Unsupported injected services: connection', 'Web client contributions require the original web host'];
const emptyPrompts = { sections: [], context: [] };
const pause = () => new Promise(resolve => setTimeout(resolve, 270));
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const stateFile = (p, plugin) => join(p.home, 'dsh-go', plugin, 'state.json');
const jsonFile = async file => JSON.parse(await readFile(file, 'utf8'));
const hasType = (value, type) => value !== null && typeof value === 'object'
  && (value.type === type || Object.values(value).some(child => hasType(child, type)));

async function unchanged(p, hashes) {
  for (const [file, hash] of Object.entries(hashes)) assert.equal(sha256(await readFile(join(p.pkg, file))), hash, file);
}

async function invoke(p, scope, id, action, value, extra = {}) {
  await pause();
  return p.request('invoke', { id, surface: 'panel', scope, action, value, userGesture: true, locale: 'en-US', ...extra });
}

async function waitData(p, scope, id, predicate, surface = 'panels') {
  const deadline = Date.now() + 2500;
  let data;
  do {
    data = (await p.request('feed', { id, surface, scope, locale: 'en-US' })).data;
    if (predicate(data)) return data;
    await new Promise(resolve => setTimeout(resolve, 40));
  } while (Date.now() < deadline);
  assert.fail('Feed did not reach the expected state: ' + JSON.stringify(data));
}

function receipt(t, packageName, originals, details) {
  t.diagnostic('EVIDENCE ' + JSON.stringify({ package: packageName, starts: 2,
    originalFiles: Object.keys(originals).length, originalsUnchanged: true, ...details }));
}

test('original local-git recovers malformed private state, reports empty repositories and validates paths before Git',
  { skip: !available(gitSpec) }, async t => {
    let originals;
    let p = await open(t, gitSpec, async pkg => {
      originals = await originalHashes(pkg);
      const dir = join(pkg, '.maple-data/.dsh/dsh-go/local-git');
      await mkdir(dir, { recursive: true });
      await writeFile(join(dir, 'state.json'), '{malformed-fixture');
    }, [], offline);
    const scope = { sessionId: 'local-git-offline-fixture' };
    const view = extra => p.request('view', { id: 'git', scope, locale: 'en-US', ...extra });
    assert.equal(Object.keys(originals).length, 10);
    assert.equal(p.init.native.state, 'ok');
    assert.equal(p.init.tools.length, 0);
    assert.equal(p.init.commands.length, 0);
    const full = await view();
    assert.equal(full.view.v, 2);
    assert.equal(hasType(full.view, 'tabs'), true);
    assert.equal(full.data.repo, '');
    assert.equal(full.data.repoSummary, 'No repository selected');
    assert.deepEqual(full.data.counts, { staged: 0, modified: 0, untracked: 0 });
    assert.equal(full.data.repos[0].title, 'No repositories found yet');
    assert.equal(full.data.commitCountText, 'No commits');
    assert.equal(full.data.form.repoPath, '');
    await waitData(p, scope, 'git', data => data?.repo === '');
    const saved = await jsonFile(stateFile(p, 'local-git'));
    assert.deepEqual(saved, { currentRepo: '', repos: [] });
    const before = sha256(await readFile(stateFile(p, 'local-git')));
    assert.equal(toast(await invoke(p, scope, 'git', 'addRepo', { values: { 'data.form.repoPath': ' ' } })), 'Enter a repository path');
    const missing = join(p.pkg, 'fixture-does-not-exist');
    await assert.rejects(stat(missing), { code: 'ENOENT' });
    assert.equal(toast(await invoke(p, scope, 'git', 'addRepo', { values: { 'data.form.repoPath': missing } })), '这个路径不存在或不是文件夹');
    assert.equal(toast(await invoke(p, scope, 'git', 'stageSelected')), 'Choose a repository first');
    assert.equal(toast(await invoke(p, scope, 'git', 'refreshAll')), 'Refreshed');
    assert.equal(sha256(await readFile(stateFile(p, 'local-git'))), before);
    const fallback = await view({ components: [] });
    assert.equal(hasType(fallback.view, 'tabs'), false);
    assert.equal(hasType(fallback.view, 'form'), false);
    assert.equal(fallback.data.repo, '');
    const chinese = await view({ scope: { sessionId: 'local-git-zh-fixture' }, locale: 'zh-CN' });
    assert.equal(chinese.data.repoSummary, '还没有选择仓库');
    await pause();
    const opened = await p.request('invoke', { id: 'open-git', surface: 'composer.tools', scope, userGesture: true });
    assert.equal(opened.effects.some(effect => effect.type === 'open' && effect.page === 'panel:git'), true);
    assert.deepEqual(await p.request('prompts', { scope }), emptyPrompts);
    await p.close();
    p = await p.restart();
    assert.equal((await view()).data.repoSummary, 'No repository selected');
    assert.deepEqual(await jsonFile(stateFile(p, 'local-git')), saved);
    const status = await p.request('status');
    assert.deepEqual(status.issues, []);
    await p.close();
    await unchanged(p, originals);
    receipt(t, '@chinatusu/local-git@0.1.1', originals, { checks: ['malformed-state-recovery', 'empty-repositories', 'empty-and-missing-path', 'no-repository-guard', 'refresh', 'fallback', 'zh-en', 'composer-open', 'restart'], issues: status.issues });
  });

test('original gh-prv saves only a private non-sensitive folder, keeps signed-out data and restarts with auto update disabled',
  { skip: !available(prvSpec) }, async t => {
    let originals;
    let seedDir;
    let p = await open(t, prvSpec, async pkg => {
      originals = await originalHashes(pkg);
      const dir = join(pkg, '.maple-data/.dsh/dsh-go/local-github');
      seedDir = join(pkg, 'fixture-folders', 'seed');
      await mkdir(dir, { recursive: true });
      await writeFile(join(dir, 'state.json'), JSON.stringify({ login: '', name: '', baseDir: seedDir, downloads: {} }));
      await writeFile(join(dir, 'update-prefs.json'), '{malformed-fixture');
    }, [], offline);
    const scope = { sessionId: 'gh-prv-offline-fixture' };
    const view = (id, extra) => p.request('view', { id, scope, locale: 'en-US', ...extra });
    assert.equal(Object.keys(originals).length, 16);
    assert.equal(p.init.native.state, 'ok');
    assert.equal(p.init.tools.length, 0);
    assert.deepEqual(p.init.native.contributes.panels.map(item => item.id), ['update', 'github', 'repo']);
    const signedOut = await view('github');
    assert.equal(signedOut.view.v, 2);
    assert.equal(signedOut.data.accountText, 'Signed out');
    assert.equal(signedOut.data.repoList[0].title, 'Sign in to see your repositories');
    assert.equal(signedOut.data.jobText, 'No download task');
    assert.equal(signedOut.data.form.baseDir, seedDir);
    assert.equal(signedOut.data.form.token, '');
    assert.equal((await view('repo')).data.detailTitle, 'No repository selected');
    const update = await view('update');
    assert.equal(update.data.autoUpdate, false);
    assert.equal(update.data.percent, 0);
    if (process.platform === 'win32') assert.equal(update.data.hasUpdate, false);
    else assert.equal(update.data.autoRestart, false);
    const before = sha256(await readFile(stateFile(p, 'local-github')));
    assert.equal(toast(await invoke(p, scope, 'repo', 'saveDir', { values: { 'data.form.baseDir': ' ' } })), '先填写保存目录');
    assert.equal(toast(await invoke(p, scope, 'repo', 'saveDir', { values: { 'data.form.baseDir': 'fixture\ninvalid' } })), '保存目录格式不对');
    assert.equal(sha256(await readFile(stateFile(p, 'local-github'))), before);
    const savedDir = join(p.pkg, 'fixture-folders', 'saved-leaf');
    assert.equal(toast(await invoke(p, scope, 'repo', 'saveDir', { values: { 'data.form.baseDir': savedDir } })), 'Folder saved');
    assert.equal((await stat(savedDir)).isDirectory(), true);
    assert.deepEqual(await jsonFile(stateFile(p, 'local-github')), { login: '', name: '', baseDir: savedDir, downloads: {} });
    await invoke(p, scope, 'github', 'search', { value: 'offline-fixture-leaf' });
    await invoke(p, scope, 'github', 'visibilityFilter', { value: 'private' });
    await invoke(p, scope, 'github', 'sinceFilter', { value: '30' });
    const filtered = await waitData(p, scope, 'github', data => data?.form?.search === 'offline-fixture-leaf' && data.visibilityFilter === 'private' && data.sinceFilter === '30');
    assert.equal(filtered.accountText, 'Signed out');
    assert.equal(filtered.form.baseDir, savedDir);
    await invoke(p, scope, 'github', 'visibilityFilter', { value: 'fixture-invalid' });
    assert.equal((await waitData(p, scope, 'github', data => data?.visibilityFilter === 'private')).visibilityFilter, 'private');
    assert.equal(toast(await invoke(p, scope, 'github', 'refresh')), 'Refreshing');
    assert.equal(toast(await invoke(p, scope, 'github', 'cancelJob')), 'No download is running');
    assert.equal(toast(await invoke(p, scope, 'update', 'toggleAuto', { value: false })), 'Auto update off');
    const prefs = join(p.home, 'dsh-go/local-github/update-prefs.json');
    assert.deepEqual(await jsonFile(prefs), { autoUpdate: false, autoRestart: false });
    assert.deepEqual((await p.request('feed', { id: 'update-strip', surface: 'composer.strip', scope, locale: 'en-US' })).data, { text: null });
    const opened = await invoke(p, scope, 'github', 'openUpdate');
    assert.equal(opened.effects.some(effect => effect.type === 'open' && effect.page === 'panel:update'), true);
    const fallback = await view('github', { components: [] });
    assert.equal(hasType(fallback.view, 'form'), false);
    assert.equal(fallback.data.accountText, 'Signed out');
    const chinese = await view('github', { scope: { sessionId: 'gh-prv-zh-fixture' }, locale: 'zh-CN' });
    assert.equal(chinese.data.accountText, '未登录');
    assert.deepEqual((await readdir(join(p.home, 'dsh-go/local-github'))).toSorted(), ['state.json', 'update-prefs.json']);
    await p.close();
    p = await p.restart();
    const restored = await view('github');
    assert.equal(restored.data.form.baseDir, savedDir);
    assert.equal(restored.data.form.search, '');
    assert.equal(restored.data.visibilityFilter, 'all');
    assert.equal(restored.data.accountText, 'Signed out');
    assert.equal((await view('update')).data.autoUpdate, false);
    assert.deepEqual(await jsonFile(prefs), { autoUpdate: false, autoRestart: false });
    const status = await p.request('status');
    assert.deepEqual(status.issues, []);
    await p.close();
    await unchanged(p, originals);
    receipt(t, 'dsh-go-gh-prv@0.3.17', originals, { checks: ['signed-out', 'folder-validation', 'folder-save', 'filters', 'refresh-without-token', 'no-download', 'malformed-prefs-default', 'auto-update-false', 'hidden-strip', 'panel-open', 'fallback', 'zh-en', 'restart'], state: { login: '', name: '', downloads: {}, baseDir: '<private-package>/fixture-folders/saved-leaf' }, prefs: { autoUpdate: false, autoRestart: false }, issues: status.issues });
  });

test('original better-github exposes twenty schemas, its exact static prompt and pre-command validation across restart',
  { skip: !available(betterSpec) }, async t => {
    let originals;
    let p = await open(t, betterSpec, async pkg => { originals = await originalHashes(pkg); }, betterIssues, offline);
    const names = ['bgh_account', 'bgh_repo', 'bgh_file', 'bgh_tree', 'bgh_search', 'bgh_commit', 'bgh_pr', 'bgh_pr_create', 'bgh_pr_update', 'bgh_pr_review', 'bgh_pr_comment', 'bgh_pr_merge', 'bgh_issue', 'bgh_issue_create', 'bgh_issue_update', 'bgh_push_files', 'bgh_git_push', 'bgh_checks', 'bgh_workflow', 'bgh_api'];
    const scope = { sessionId: 'better-github-offline-fixture', turnId: 'fixture-turn' };
    const call = async (name, args) => JSON.parse((await p.tool(name, args)).text);
    assert.equal(Object.keys(originals).length, 71);
    assert.deepEqual(p.init.tools.map(tool => tool.function.name), names);
    assert.deepEqual(p.init.native, {});
    assert.equal(p.init.registeredPrompts, 1);
    const prompts = await p.request('prompts', { scope, toolStep: 0 });
    assert.equal(prompts.sections.length, 1);
    assert.equal(prompts.sections[0].name, 'dsh-better-github');
    assert.equal(prompts.sections[0].order, 112);
    assert.equal(sha256(Buffer.from(prompts.sections[0].text)), 'a631d0d6c1c6fd7439bc6f4c1ef11a9ff7c89abdfa489244aa33691ac0885f76');
    assert.deepEqual(prompts.context, []);
    // Guarded mutations are rejected before plugin execution. Keep the two error contracts distinct.
    const guarded = new Set(['bgh_pr_create', 'bgh_pr_update', 'bgh_pr_review', 'bgh_pr_comment',
      'bgh_pr_merge', 'bgh_issue_create', 'bgh_issue_update', 'bgh_push_files', 'bgh_git_push']);
    for (const name of names) {
      if (guarded.has(name)) {
        const field = p.init.tools.find(tool => tool.function.name === name).function.parameters.required[0];
        const message = field ? field + ' is required.' : 'arguments contains an unsupported argument.';
        assert.deepEqual(await p.tool(name, { fixtureUnsupported: true }),
          { isError: true, text: 'Error: ' + message, error: { message } }, name);
        continue;
      }
      const malformed = await call(name, { fixtureUnsupported: true });
      assert.equal(malformed.status, 'error', name);
      assert.equal(malformed.code, 'bad-args', name);
      assert.ok(malformed.message.length > 0, name);
    }
    assert.deepEqual(await call('bgh_account', { includeProfile: 'fixture-invalid' }), { status: 'error', code: 'bad-args', message: 'includeProfile must be a boolean.' });
    assert.deepEqual(await call('bgh_file', { path: '../fixture' }), { status: 'error', code: 'bad-args', message: 'Use a repository-relative file path.' });
    assert.deepEqual(await call('bgh_file', { startLine: 4, endLine: 1 }), { status: 'error', code: 'bad-args', message: 'endLine must be greater than or equal to startLine.' });
    assert.deepEqual(await call('bgh_api', { path: 'fixture-unsupported-route' }), { status: 'error', code: 'invalid-path', message: 'Use a supported relative GET endpoint, or a dedicated GitHub tool.' });
    const nested = await p.tool('bgh_push_files', { branch: 'fixture-branch', message: 'fixture message', files: [{ path: 'fixture.txt', fixtureUnsupported: true }] });
    assert.equal(nested.isError, true);
    assert.equal(nested.error.message, 'files entry contains an unsupported argument.');
    await p.close();
    p = await p.restart();
    assert.deepEqual(p.init.tools.map(tool => tool.function.name), names);
    assert.deepEqual(await p.request('prompts', { scope, toolStep: 0 }), prompts);
    assert.equal((await call('bgh_api', { path: 'fixture-unsupported-route' })).code, 'invalid-path');
    const status = await p.request('status');
    assert.deepEqual(status.issues.toSorted(), betterIssues.toSorted());
    await p.close();
    await unchanged(p, originals);
    receipt(t, 'dsh-better-github@0.3.0', originals, { checks: ['twenty-tool-schemas', 'static-prompt-fingerprint', 'all-tool-malformed-inputs', 'file-path-and-range', 'api-path', 'nested-schema', 'restart'], toolCount: names.length, promptSha256: sha256(Buffer.from(prompts.sections[0].text)), issues: status.issues });
  });

test('original github-token shows missing state and returns input and missing-configuration errors before HTTP across restart',
  { skip: !available(tokenSpec) }, async t => {
    let originals;
    let p = await open(t, tokenSpec, async pkg => { originals = await originalHashes(pkg); }, [], offline);
    const scope = { sessionId: 'github-token-offline-fixture' };
    const view = extra => p.request('view', { id: 'github', scope, locale: 'en-US', ...extra });
    const missing = { configured: false, login: '', source: '', check: 'none', statusText: 'Not set', statusTone: 'info', accountText: '—', sourceText: '—', rateText: '—', rateCaption: '', rateTone: 'muted', form: { token: '' } };
    assert.equal(Object.keys(originals).length, 11);
    assert.equal(p.init.native.state, 'ok');
    assert.deepEqual(p.init.tools.map(tool => tool.function.name), ['github_api']);
    assert.deepEqual(p.init.issues, []);
    const full = await view();
    assert.equal(full.view.v, 2);
    assert.deepEqual(full.data, missing);
    const fallback = await view({ components: [] });
    assert.equal(hasType(fallback.view, 'form'), false);
    assert.deepEqual(fallback.data, missing);
    const tested = await invoke(p, scope, 'github', 'test');
    assert.equal(toast(tested), 'No token yet: paste a PAT in the field a');
    const patch = tested.effects.find(effect => effect.type === 'patch');
    assert.equal(patch.data.configured, false);
    assert.equal(patch.data.check, 'none');
    await assert.rejects(p.tool('github_api', {}), /github_api: path is required/);
    await assert.rejects(p.tool('github_api', { path: '/user', method: 'TRACE' }), /github_api: unsupported method "TRACE"/);
    await assert.rejects(p.tool('github_api', { path: '/user', method: 'GET', body: { fixture: true } }), /github_api: body requires POST, PATCH or PUT/);
    await assert.rejects(p.tool('github_api', { path: '/user' }), /No GitHub token is configured/);
    const chinese = await view({ scope: { sessionId: 'github-token-zh-fixture' }, locale: 'zh-CN' });
    assert.equal(chinese.data.statusText, '未设置');
    const status = await p.request('status');
    assert.deepEqual(status.issues, ['Unsupported host service: credentials']);
    assert.deepEqual(await p.request('prompts', { scope }), emptyPrompts);
    await p.close();
    p = await p.restart();
    assert.deepEqual(p.init.issues, []);
    assert.deepEqual((await view()).data, missing);
    await assert.rejects(p.tool('github_api', { path: '/user' }), /No GitHub token is configured/);
    assert.deepEqual((await p.request('status')).issues, status.issues);
    await p.close();
    await unchanged(p, originals);
    receipt(t, 'dsh-go-github-token@0.4.0', originals, { checks: ['unconfigured-panel', 'fallback', 'missing-test-result', 'required-path', 'unsupported-method', 'get-body-validation', 'missing-configuration-error', 'lazy-service-diagnostic', 'zh-en', 'restart'], state: missing, issues: status.issues });
  });
