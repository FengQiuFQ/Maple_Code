import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';
import { layoutGuardEntryDigest, layoutGuardLoadHook } from '../../app/src/main/assets/plugin_host/compat-layout-guard.mjs';
import { available, businessEnv, open, originalHashes, preload, sha256, stageLocked } from './plugin_business_helpers.mjs';

const spec = ['dsh-go-layout-guard-0.1.7.tgz',
  'sha512-8uigHm2sNd9HZ1sXtpEVSxWw7hYFk1GsVZA+yQXfIubwpyWdwXwAcVgGtzu2yvsvP56PXn0BJB8WjXQD4iUZeA=='];
const evidence = { package: spec, entrySha256: layoutGuardEntryDigest, starts: [], transcript: [],
  scope: 'caller-supplied-plan-check-using-original-pure-functions', checks: {}, verified: false,
  boundaries: { filesystemExistenceVerified: false, workspaceRulesFileRead: false,
    turnStoppingConnected: false, automaticNudgesVerified: false, toolAdmissionRegistered: false,
    pluginCommandsExecuted: false, networkUsed: false } };
test.after(async () => {
  if (!process.env.MAPLE_LAYOUT_GUARD_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_LAYOUT_GUARD_EVIDENCE_DIR, { recursive: true });
  evidence.verified = ['originalRules', 'configuredDefaults', 'pinnedIdentity'].every(key => evidence.checks[key]);
  await writeFile(join(process.env.MAPLE_LAYOUT_GUARD_EVIDENCE_DIR, 'business.json'), JSON.stringify(evidence, null, 2) + '\n');
});

function offline(pkg, code, args = []) {
  const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + pkg,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
    '--input-type=module', '--eval', code, ...args],
  { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return result.stdout;
}

// A separate permission-restricted original import provides the oracle. Its
// filesystem functions are never called; no transformed code supplies answers.
function originalCheck(pkg, input, defaults = {}) {
  return JSON.parse(offline(pkg, `
    const original = await import(process.argv[1]);
    const { input, defaults } = JSON.parse(process.argv[2]);
    const rules = original.__test.normalizeRules({ ...defaults, ...(input.rules ?? {}) });
    const calls = input.calls.map(call => ({ name: call.name,
      targets: original.writeTargets(call.name, call.arguments).map(target => {
        const path = original.toRel(input.cwd, target);
        if (path === null) return { target, path: null };
        const verdict = original.checkPath(path, rules);
        return { target, path, matchesLayoutRule: verdict.ok,
          ...(verdict.where === undefined ? {} : { where: verdict.where }) };
      }),
    })).map(call => ({ name: call.name, recognizedTargets: call.targets.length > 0, targets: call.targets }));
    console.log(JSON.stringify({ rules, calls }));
  `, [pathToFileURL(join(pkg, 'lib/index.js')).href, JSON.stringify({ input, defaults })]));
}

async function checked(p, input, defaults = {}) {
  const raw = await p.tool('layout_guard_check', input);
  const result = JSON.parse(raw.text);
  evidence.transcript.push({ input, result });
  const oracle = originalCheck(p.pkg, input, defaults);
  assert.deepEqual(result.rules, oracle.rules);
  assert.deepEqual(result.calls, oracle.calls);
  assert.equal(result.mode, 'caller-supplied-plan-check');
  assert.equal(result.fileExistenceVerified, false);
  assert.equal(result.turnStoppingConnected, false);
  assert.equal(result.blocksTools, false);
  assert.match(result.limitations.join('\n'), /empty list does not prove/);
  assert.match(result.limitations.join('\n'), /requires the target to exist at turn end/);
  return result;
}

async function unchanged(p, originals) {
  for (const [file, digest] of Object.entries(originals)) {
    assert.equal(sha256(await readFile(join(p.pkg, file))), digest, file);
  }
}

test('pinned market layout rules check real caller plans without workspace probes, tool admission or execution',
  { skip: !available(spec), timeout: 30_000 }, async t => {
    let originals;
    const p = await open(t, spec, async pkg => {
      originals = await originalHashes(pkg);
      evidence.originals = originals;
      assert.equal(originals['lib/index.js'], layoutGuardEntryDigest);
      evidence.dependencies = stageLocked(pkg);
      assert.deepEqual(evidence.dependencies, { roots: {}, closure: {} });
      offline(pkg, `
        import assert from 'node:assert/strict';
        import { readFileSync } from 'node:fs';
        import { spawn } from 'node:child_process';
        assert.throws(() => fetch('https://layout-offline.invalid/'), /Offline plugin test blocked: fetch/);
        await assert.rejects(import('node:https'), /Offline plugin test blocked:/);
        assert.throws(() => spawn('layout-never-started'), /Offline plugin test blocked: child_process.spawn/);
        for (const permission of ['child', 'worker', 'addons']) assert.equal(process.permission.has(permission), false);
        assert.throws(() => readFileSync(process.argv[1]), { code: 'ERR_ACCESS_DENIED' });
      `, [resolve('AGENTS.md')]);
      evidence.offlineProtectionVerified = true;
    });
    evidence.starts.push(p.init);
    assert.deepEqual(p.init.tools.map(row => row.function.name), ['layout_guard_check']);
    assert.deepEqual(p.init.commands, []);
    assert.equal(p.init.registeredToolGuards, 0);
    assert.equal(p.init.registeredSessionEvents, false);
    assert.equal(p.init.registeredPreStep, false);

    const cwd = p.workspace;
    const calls = [
      { name: 'write', arguments: { path: 'loose.txt' } },
      { name: 'edit', arguments: { file_path: 'docs/note.md', filePath: 'DSH-Go/screen.PNG', target: 'DSH-Go/tool.js' } },
      { name: 'write', arguments: JSON.stringify({ path: 'DSH-Go/chatbox-2026-11-21/internal.js' }) },
      { name: 'write', arguments: { path: join(cwd, 'projects', 'main.kt') } },
      { name: 'write', arguments: { path: 'DSH-Go/sub/note.md' } },
      { name: 'apply_patch', arguments: { input: '*** Begin Patch\n*** Add File: loose-patch.txt\n+x\n*** Update File: docs/note.md\n@@\n-a\n+b\n*** Move to: moved.txt\n*** Delete File: deleted.txt\n*** End Patch' } },
      { name: 'ops_apply_patch', arguments: { patch: '*** Add File: tmp/temporary.txt\n+content' } },
      { name: 'bash', arguments: { command: `printf 'text > is-not-a-target' > loose-shell.txt; sed -i 's/>old/>new/' docs/note.md; tee tmp/log.txt; cp source.txt copied.txt; mkdir projects/new` } },
      { name: 'ops_bash', arguments: { command: "cat <<'EOF'\n> heredoc-not-a-path.txt\nEOF\nprintf done > docs/status.md" } },
      { name: 'docker_py', arguments: { code: "open('python-output.txt', 'w').write('synthetic')" } },
      { name: 'docker_script', arguments: { script: "require('fs').writeFileSync('node-output.txt', 'synthetic')" } },
      { name: 'wsl_exec', arguments: { command: 'curl https://layout-offline.invalid -o downloaded.txt' } },
      { name: 'docker_exec', arguments: { command: 'state.mjs init --slug demo --dir analysis' } },
      { name: 'pwsh', arguments: { command: 'printf synthetic > shell-output.txt' } },
      { name: 'write', arguments: { path: '../outside.txt', file_path: '/dev/null', target: 'https://layout-offline.invalid/output.txt' } },
      { name: 'read', arguments: { path: 'loose.txt' } },
      { name: 'synthetic_editor', arguments: { path: 'loose.txt' } },
      { name: 'bash', arguments: { command: 'node supplied-script.mjs' } },
    ];
    const first = await checked(p, { cwd, calls });
    assert.equal(first.calls[0].targets[0].matchesLayoutRule, false);
    assert.equal(first.calls[1].targets[0].matchesLayoutRule, true);
    assert.equal(first.calls[1].targets[1].matchesLayoutRule, true);
    assert.equal(first.calls[1].targets[2].matchesLayoutRule, false);
    assert.equal(first.calls[2].targets[0].matchesLayoutRule, true);
    assert.equal(first.calls[4].targets[0].matchesLayoutRule, false);
    assert.deepEqual(first.calls[5].targets.map(row => row.path), ['loose-patch.txt', 'docs/note.md', 'moved.txt']);
    assert.deepEqual(first.calls[8].targets.map(row => row.path), ['docs/status.md']);
    assert.equal(first.calls[14].targets.every(row => row.path === null), true);
    assert.equal(first.calls.slice(15).every(row => row.recognizedTargets === false), true);
    assert.equal(first.calls[7].targets.some(row => /is-not-a-target|>old|>new/u.test(row.path)), false);

    // Actual existence and rules-file contents must not change a submitted plan.
    await mkdir(join(cwd, 'tools'), { recursive: true });
    await writeFile(join(cwd, 'tools', 'layout-rules.json'), JSON.stringify({ rootWhitelist: ['loose.txt'] }));
    await writeFile(join(cwd, 'loose.txt'), 'synthetic existing file, never opened by the tool\n');
    const second = await checked(p, { cwd, calls });
    assert.deepEqual(second, first);
    assert.equal(await readFile(join(cwd, 'loose.txt'), 'utf8'), 'synthetic existing file, never opened by the tool\n');

    // A forbidden cwd is just a string. The tool also works with no filesystem
    // permission for it, without turning an absent file into a real violation.
    const outside = dirname(p.pkg);
    await writeFile(join(outside, 'outside-sentinel.txt'), 'outside permission scope\n');
    const externalPlan = await checked(p, { cwd: outside,
      calls: [{ name: 'write', arguments: { path: 'outside-sentinel.txt', content: 'must never be written' } }] });
    assert.equal(externalPlan.calls[0].targets[0].matchesLayoutRule, false);
    assert.equal(await readFile(join(outside, 'outside-sentinel.txt'), 'utf8'), 'outside permission scope\n');
    assert.deepEqual(await p.request('tools.guard', { name: 'write', arguments: { path: 'loose.txt' },
      sessionId: 'offline-business', expectedGuardCount: 0 }), { denied: false });
    await assert.rejects(p.tool('write', { path: 'not-executed.txt' }), /No registered tool/);
    const files = await originalHashes(cwd);
    assert.deepEqual(Object.keys(files).sort(), ['loose.txt', 'tools/layout-rules.json']);
    await p.close();
    const restarted = await p.restart();
    evidence.starts.push(restarted.init);
    assert.equal(restarted.init.registeredToolGuards, 0);
    assert.deepEqual(await checked(restarted, { cwd, calls }), first);
    await restarted.close();
    await unchanged(p, originals);
    evidence.checks.originalRules = true;
  });

test('layout plan defaults are configurable and caller overrides preserve original replacement, addition and fact-path rules',
  { skip: !available(spec), timeout: 30_000 }, async t => {
    const defaults = { rootWhitelistAdd: ['custom', ' docs ', 'custom'], factPaths: ['./facts/', '/analysis/'],
      dshGoDirExceptions: ['generated'], dshGoFileExts: ['TXT', '.JPG'] };
    let originals;
    const p = await open(t, spec, async pkg => { originals = await originalHashes(pkg); }, [], { initConfig: { rules: defaults } });
    evidence.starts.push(p.init);
    const calls = ['custom/new.js', 'facts/STATE.md', 'analysis/demo/STATE.md', 'docs/note.md',
      'DSH-Go/result.txt', 'DSH-Go/photo.JPG', 'DSH-Go/note.md', 'DSH-Go/generated/main.js']
      .map(path => ({ name: 'write', arguments: { path } }));
    const input = { cwd: p.workspace, calls };
    const configured = await checked(p, input, defaults);
    assert.deepEqual(configured.calls.map(call => call.targets[0].matchesLayoutRule), [true, true, true, true, true, true, false, true]);
    assert.equal(configured.rules.rootWhitelist.filter(row => row === 'custom').length, 1);
    const replacement = await checked(p, { ...input,
      rules: { rootWhitelist: ['only'], rootWhitelistAdd: [], factPaths: [], dshGoDirExceptions: [], dshGoFileExts: [] } }, defaults);
    assert.deepEqual(replacement.rules, { rootWhitelist: ['only'], dshGoDirExceptions: [], dshGoFileExts: [] });
    assert.equal(replacement.calls.every(call => call.targets[0].matchesLayoutRule === false), true);
    assert.deepEqual(await checked(p, input, defaults), configured);
    await p.close();
    const restarted = await p.restart();
    evidence.starts.push(restarted.init);
    assert.deepEqual(await checked(restarted, input, defaults), configured);
    await restarted.close();
    await unchanged(p, originals);
    evidence.checks.configuredDefaults = true;
  });

test('layout plan rejects malformed structures and exact source identity controls every load-time change',
  { skip: !available(spec), timeout: 30_000 }, async t => {
    const p = await open(t, spec);
    const good = { cwd: p.workspace, calls: [{ name: 'write', arguments: { path: 'loose.txt' } }] };
    for (const input of [
      {}, { ...good, cwd: 'relative' }, { ...good, calls: [] }, { ...good, calls: Array(65).fill(good.calls[0]) },
      { ...good, calls: [{ name: 'write', arguments: null }] },
      { ...good, calls: [{ name: 'write;never-execute', arguments: {} }] },
      { ...good, calls: [{ ...good.calls[0], execute: 'never-execute' }] }, { ...good, command: 'never-execute' },
    ]) await assert.rejects(p.tool('layout_guard_check', input), /Expected an absolute cwd/);
    for (const rules of [null, [], 'tools/layout-rules.json', { readFrom: 'anywhere' }]) {
      // null is an omitted optional value, just as in the original fallback.
      if (rules === null) await checked(p, { ...good, rules });
      else await assert.rejects(p.tool('layout_guard_check', { ...good, rules }), /Layout rules accept only/);
    }
    const noTargets = await checked(p, { cwd: p.workspace,
      calls: [{ name: 'write', arguments: 'this is data, not JavaScript' }] });
    assert.equal(noTargets.calls[0].recognizedTargets, false);
    const manifest = JSON.parse(await readFile(join(p.pkg, 'package.json'), 'utf8'));
    const source = await readFile(join(p.pkg, 'lib/index.js'));
    const entry = pathToFileURL(join(p.pkg, 'lib/index.js')).href;
    const hook = layoutGuardLoadHook(p.pkg, manifest);
    const next = () => ({ format: 'module', source });
    const transformed = hook(entry, {}, next);
    assert.notEqual(transformed.source, source);
    assert.match(transformed.source, /return registerLayoutChecks\(ctx, config, \{ normalizeRules, writeTargets, toRel, checkPath \}\)/);
    assert.doesNotMatch(transformed.source, /from 'node:fs'/);
    assert.equal(hook(entry + '?other', {}, next).source, source);
    assert.equal(hook(entry, {}, () => ({ format: 'commonjs', source })).source, source);
    const modified = Buffer.concat([source, Buffer.from('\n')]);
    assert.equal(hook(entry, {}, () => ({ format: 'module', source: modified })).source, modified);
    for (const patch of [{ name: 'other' }, { version: '0.1.8' }, { type: 'commonjs' },
      { main: 'lib/index.js' }, { exports: { '.': './other.js' } }]) {
      assert.equal(layoutGuardLoadHook(p.pkg, { ...manifest, ...patch }), undefined);
    }
    await p.close();
    evidence.checks.pinnedIdentity = true;
  });
