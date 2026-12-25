import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { cp, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { sanitizeBanner } from '../../app/src/main/assets/plugin_host/native/banner.js';
import { LIMITS } from '../../app/src/main/assets/plugin_host/native/limits.js';
import { checkManifest } from '../../app/src/main/assets/plugin_host/native/manifest.js';

const here = dirname(fileURLToPath(import.meta.url));
const host = resolve(here, '../../app/src/main/assets/plugin_host/host.mjs');
const costArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-go-cost-banner-0.1.9.tgz');
// Pinned to the captured market index and audit entry for this exact version.
const costIntegrity = 'sha512-/Ik46mMgeV5XC0U5qWaqBjLnQjuuICm1JkHSvL2Tsp0kqo2N1vq03IKiKHYH6MLh7O8IO734JjRYVfTD5Hm7CA==';
const ponyArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-ponytail-kratos-5.4.0.tgz');
const ponyIntegrity = 'sha512-LRFv1fdQUgKWZVhxOeTnUry/jnjX686Vgn9fR4sfDX89aeZzF5wwI6mxcmQVogDQBriCQjGCjdiWLGg2Shrp0g==';
const studyArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-go-study-0.4.1.tgz');
const studyIntegrity = 'sha512-U6tRgfa311TLMwD8ZTdPcefpEIgDjV5PyLkWVp8OVw38tcvBUJRoa/BeIVN0CVhZIXLBVdIpKhxn8h2X7HEo7A==';
const hudArchive = resolve(here, '../../work/dsh-go-audit-233/packages/reasonix-token-hud-dshgo-1.0.0-android.tgz');
const hudIntegrity = 'sha512-kxE3D9Q9ZdDonQZjXDRSwfr651Sxle0dxpFrzkUwuLncN0BjKfsmUjrdAkJ5k4SyWULJ7Y4eWZLRBMlAskgHvw==';
const scope = { sessionId: 'banner-synthetic-a' };
const other = { sessionId: 'banner-synthetic-b' };
const toneArchive = resolve(here, '../../work/dsh-go-audit-233/packages/local-tone-0.1.1.tgz');
const playbookArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-agent-team-playbook-1.52.15.tgz');
const contextArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dshgo-context-panel-0.1.3.tgz');
const islandArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-island-go-0.1.3.tgz');
const contextHash = 'myaHWBoFxZgxLtZwYArvqJwG/MvOe6z4sIG1mDgzw4HL6vfe2o2OwSkdEQmT8XMI3yG07cNynvPEzzl2Jjbfqg==';
const islandHash = '2DdZICG/9Pi6PtrMzOkDWoNQi89eGu5ReWwnlRQSu3nnpHnxthrZs07m6NjNz2YByjivWfHjrYNR20loflVHzA==';
const qualityArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-data-quality-0.3.40.tgz');
const clauseArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-legal-clause-0.2.13.tgz');
const qmsArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-qms-capa-0.2.12.tgz');
const budgetArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-budget-0.4.36.tgz');
const stylesArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-output-styles-0.8.15.tgz');
const maskArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-mask-0.2.40.tgz');
const refsArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-refkeeper-0.2.2.tgz');
const checkpointArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-checkpoint-rewind-0.6.48.tgz');
const memoryArchive = resolve(here, '../../work/dsh-go-audit-233/packages/solopup-memory-0.32.0.tgz');
const petArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-pet-remielle-desktop-1.4.2.tgz');
const libraryArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-library-0.4.10.tgz');
const gateArchive = resolve(here, '../../work/dsh-go-audit-233/packages/dsh-go-context-gate-1.0.0.tgz');
const roundsArchive = resolve(here, '../../work/dsh-go-audit-233/packages/local-round-compaction-1.0.0.tgz');
const zodArchive = resolve(here, '../../work/plugin-dev/vendor23/zod-4.6.6.tgz');
const yamlArchive = resolve(here, '../../work/plugin-dev/vendor23/yaml-2.9.1.tgz');

test('market playbook switches workspace guidance between system, user and off through its original panel',
  { skip: !existsSync(playbookArchive) }, async t => {
    const p = await open(t, async dir => {
      const archive = await readFile(playbookArchive);
      assert.equal('sha512-' + createHash('sha512').update(archive).digest('base64'),
        'sha512-i6qB0Ojn07ayMKrYTwHUo5RR8AGFSQHujV+3nRhnhzEe++EDQidvkBWDdWl+mLg4u/Gqu3BGxlpGrMRsTN+6jQ==');
      const result = spawnSync('tar', ['-xf', playbookArchive, '-C', dir], { encoding: 'utf8' });
      assert.equal(result.status, 0, result.stderr);
    });
    const hostContext = { ...scope, workspace: { label: 'Playbook', key: 'one' } };
    const command = args => p.request('command', { name: 'atp', args, sessionId: scope.sessionId, hostContext });
    const save = injectMode => p.request('invoke', { id: 'settings', scope, surface: 'panel', userGesture: true,
      action: 'save', value: { injectMode, injectContent: 'summary', systemOrder: 500 }, hostContext });
    const read = (turnId, context = hostContext) => p.request('prompts', {
      scope: { sessionId: context.sessionId, turnId }, toolStep: 0, hostContext: context,
    });
    await command(' install');
    await p.request('view', { id: 'settings', scope, hostContext });
    await save('system');
    // The original plugin caches its workspace installation check for five seconds.
    const system = await until(() => read('one'), result => result.sections.length > 0, 8000);
    assert.deepEqual(system.sections.map(e => e.order), [500]);
    assert.ok(system.sections[0].text.length > 40);
    assert.equal(system.user, undefined);
    assert.deepEqual((await read('other', { ...other, workspace: { label: 'Playbook', key: 'two' } })).sections, []);
    await save('user');
    const user = await read('two');
    assert.deepEqual(user.sections, []);
    assert.equal(user.user?.[0].text, system.sections[0].text);
    await save('off');
    const off = await read('three');
    assert.deepEqual(off.sections, []);
    assert.ok(!off.user?.some(e => e.text === system.sections[0].text));
  });

test('unmodified tone command changes pre-step user guidance without replaying chat or leaking between turns',
  { skip: !existsSync(toneArchive) }, async t => {
    const p = await open(t, async dir => {
      const archive = await readFile(toneArchive);
      assert.equal('sha512-' + createHash('sha512').update(archive).digest('base64'),
        'sha512-LB9P+1TTASRKIWC2NidO2h6abYNLDEO1ICkicCzi8bcKeTaJEA8EExvmn8ceMlDT8fusSjhe/MrMrhMLfqffGw==');
      const result = spawnSync('tar', ['-xf', toneArchive, '-C', dir], { encoding: 'utf8' });
      assert.equal(result.status, 0, result.stderr);
    });
    assert.equal(p.init.registeredPrompts, 1);
    const tone = args => p.request('command', { name: 'tone', args, sessionId: scope.sessionId });
    const read = async (turnId, session = scope, toolStep = 0) => {
      const result = await p.request('prompts', { scope: { ...session, turnId }, toolStep });
      assert.deepEqual(result.sections, []);
      assert.deepEqual(result.context, []);
      return (result.user ?? []).map(item => item.text).join('\n');
    };
    assert.equal(await read('initial'), '');
    assert.match((await tone(' classical')).text, /文言文翻译腔/);
    const active = await read('one');
    assert.match(active, /文言文翻译腔/);
    assert.equal(await read('one', scope, 1), active);
    assert.equal(await read('two'), active);
    assert.equal(await read('one', other), active);
    for (let i = 3; i <= 10; i++) assert.equal(await read(String(i)), active);
    assert.match(await read('11'), /重申/);
    await tone(' official');
    assert.match(await read('12'), /公文腔/);
    await tone(' off');
    const off = await read('13');
    assert.match(off, /恢复正常表达/);
    assert.doesNotMatch(off, /公文腔|文言文翻译腔/);
    assert.equal(await read('first', { sessionId: 'fresh' }), '');
  });

async function open(t, prepare, config = {}) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-banner-'));
  const pkg = join(dir, 'package');
  await mkdir(pkg);
  const workspaces = join(dir, 'workspaces-package');
  await mkdir(workspaces);
  await prepare(dir, pkg);
  const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg,
    '--allow-fs-write=' + pkg, '--allow-fs-read=' + workspaces, '--allow-fs-write=' + workspaces,
    host, pkg, workspaces], { cwd: pkg, stdio: ['pipe', 'pipe', 'pipe'] });
  let serial = 0, stderr = '';
  const pending = new Map();
  child.stderr.on('data', data => { stderr += data; });
  const exit = new Promise(resolve => child.once('exit', resolve));
  child.once('exit', code => {
    for (const request of pending.values()) { clearTimeout(request.timer); request.reject(Error(`host exited ${code}: ${stderr}`)); }
    pending.clear();
  });
  createInterface({ input: child.stdout }).on('line', line => {
    const result = JSON.parse(line);
    const request = pending.get(result.id);
    if (!request) return;
    clearTimeout(request.timer);
    pending.delete(result.id);
    if (result.error) request.reject(Error(result.error)); else request.resolve(result.result);
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  const close = async () => { if (!child.stdin.writableEnded) child.stdin.end(); await exit; };
  t.after(async () => { await close(); await rm(dir, { recursive: true, force: true }); });
  const initialized = await request('init', { config: typeof config === 'function' ? config(pkg) : config });
  return { request, init: initialized, pkg, close };
}

async function until(read, accept, timeout = 3500) {
  const deadline = Date.now() + timeout;
  let value;
  do {
    value = await read();
    if (accept(value)) return value;
    await new Promise(resolve => setTimeout(resolve, 25));
  } while (Date.now() < deadline);
  assert.fail('Expected banner state not reached: ' + JSON.stringify(value));
}

const usage = (sessionId, id, inputTokens) => ({ name: 'llm.usage', data: {
  sessionId, llm: { id, model: 'deepseek-v4-flash', usage: { inputTokens, outputTokens: 100 } },
} });

async function unpackVerified(archive, sha512, dir) {
  assert.equal(createHash('sha512').update(await readFile(archive)).digest('base64'), sha512);
  const result = spawnSync('tar', ['-xf', archive, '-C', dir], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
}

async function openDomainPlugin(t, archive, digest, previous) {
  return open(t, async (dir, pkg) => {
    await unpackVerified(archive, digest, dir);
    const modules = join(pkg, 'node_modules');
    await mkdir(modules);
    const deps = [['zod', zodArchive, '4UmzQUF5fxvfcYHlbjBmejU+w+hbDnWFx4aS8kBx7nPBHcO2SqPbpAG8snbdg+Xse4pRefR98hgjFgIMCI/UhA==']];
    if (archive === stylesArchive) deps.push(['yaml', yamlArchive, '3NxN8+78OdzbT7C/WjGsyfPAtJaN3FNDsWxv7Y7mcDsT/oOmgW8BpyQQFFBnvZE3j9Y2Sdz1ULFLezL7Eb2yFw==']);
    for (const [name, source, sri] of deps) {
      assert.equal(createHash('sha512').update(await readFile(source)).digest('base64'), sri);
      const dest = join(modules, name);
      await mkdir(dest);
      const result = spawnSync('tar', ['-xf', source, '--strip-components=1', '-C', dest], { encoding: 'utf8' });
      assert.equal(result.status, 0, result.stderr);
    }
    if (previous) await cp(join(previous, '.maple-data'), join(pkg, '.maple-data'), { recursive: true });
  });
}

test('market style command changes prompt sections per session and restores the selection on reload',
  { skip: ![stylesArchive, zodArchive, yamlArchive].every(path => existsSync(path)) }, async t => {
    const start = previous => openDomainPlugin(t, stylesArchive,
      'u2MDNp5Y7D04VUfGr9MvdVoD11LSNfUXKaMcbP1p8ssG3MpIqdifRjVINjniSDi2UsN/wzsUZisgLKIecQkgmw==', previous);
    const style = (p, args = '') => p.request('command', { ...scope, name: 'style', args }).then(r => r.text);
    const sections = (p, s = scope) => p.request('prompts', { scope: s, toolStep: 0 }).then(r => r.sections.map(x => x.text));
    const first = await start();
    assert.match(await style(first), /concise/);
    assert.deepEqual(await sections(first), []);
    await assert.rejects(style(first, ' missing-style'), /unknown output style/);
    assert.match(await style(first, ' concise'), /switched to concise/);
    const active = await sections(first);
    assert.equal(active.length, 1);
    assert.match(active[0], /^# Output style: concise/);
    assert.deepEqual(await sections(first, other), []);
    await first.close();
    const restored = await start(first.pkg);
    assert.deepEqual(await sections(restored), active);
    await style(restored, ' off');
    assert.deepEqual(await sections(restored), []);
    await restored.close();
    assert.deepEqual(await sections(await start(restored.pkg)), []);
  });

test('market mask_test returns placeholders and mask switches remain session-local',
  { skip: !existsSync(maskArchive) || !existsSync(zodArchive) }, async t => {
    const p = await openDomainPlugin(t, maskArchive,
      '8cEv2yuZOdJohJRKK+/SJFwKHW/9+A9C+CF7y+lHyTTVvhic9pTuQa1LX0VHrDcUG7VA0VXfmGVjOH3Ql+8MrQ==');
    const mask = (s, args) => p.request('command', { ...s, name: 'mask', args }).then(r => r.text);
    const probe = text => p.request('tool', { ...scope, name: 'mask_test', arguments: { text } });
    await assert.rejects(probe(123), /invalid arguments: .*text/);
    const result = await probe('contact test@example.org');
    assert.match(result.text, /replaced 1 PII value/);
    assert.match(result.text, /contact <EMAIL_1>/);
    assert.doesNotMatch(result.text, /test@example/);
    await mask(scope, ' off');
    assert.match(await mask(scope, ' status'), /mask: disabled/);
    assert.match(await mask(other, ' status'), /mask: enabled/);
    await mask(scope, ' on');
    assert.match(await mask(scope, ' status'), /mask: enabled/);
  });

test('market memory retains its prompt protocol when mutable transcript replacement is unavailable',
  { skip: !existsSync(memoryArchive) }, async t => {
    const p = await open(t, dir => unpackVerified(memoryArchive,
      'Lz5LAdQk5Y60U2cMCXktI6UcXzGNkWKSm39bQVG7Uyc0fIrgfktLWEOGL7Kqexanfq4X0dJ0Li0VMDc0Mp7gTw==', dir));
    const result = await p.request('prompts', { scope, hostContext: scope });
    assert.ok(result.context.some(row => row.name === 'memory:protocol' && row.text.trim()));
    assert.ok(result.context.some(row => row.name === 'memory:index' && row.text.trim()));
  });

test('hybrid checkpoint uses its live Config once and retains the rewind commands',
  { skip: !existsSync(checkpointArchive) || !existsSync(zodArchive) }, async t => {
    const p = await openDomainPlugin(t, checkpointArchive,
      'GW4cczdskZjzR2ucU7tjHibhRWu3IPRNon4r9RE8EY7+5+Q0q+3kjo/YDLNZvMccg+X/rORLrZ47RSxjYT7SJg==');
    assert.deepEqual(p.init.commands.map(c => c.name).sort(), ['checkpoint', 'rewind']);
    assert.ok(p.init.tools.some(t => t.function.name === 'checkpoint'));
    assert.ok(p.init.registeredPrompts > 0);
  });

test('legacy settings registration preserves the original desktop pet command',
  { skip: !existsSync(petArchive) }, async t => {
    const p = await open(t, dir => unpackVerified(petArchive,
      'i9XRVm1Z6cflkIAzgNdbHpjgMFA32MVTYAN7v0+1O0auRYyvxQei/Gheh15Rl6Nsq7S6FOQYUm26u6uNfwq+jw==', dir));
    assert.ok(p.init.commands.some(command => command.name === 'pet'));
  });

test('market reference diagnostics read only this session’s observed surface and private workspace',
  { skip: !existsSync(refsArchive) || !existsSync(zodArchive) }, async t => {
    const p = await openDomainPlugin(t, refsArchive,
      'SkTt14dEnf8Jg5hE4TSrMXCCdyZVKZCVc5KYtCsLKDx/SnHEGM6is0pI+nztltNTGG3Td/RIeCDxf8vhURyljg==');
    await assert.rejects(p.request('tool', { ...scope, name: 'ref_ping', arguments: {} }), /Session history unavailable/);
    const ping = async s => {
      const result = await p.request('tool', { ...s, hostContext: s, name: 'ref_ping', arguments: {} });
      assert.equal(result.observesUsage, true);
      return result.text;
    };
    const empty = await ping(scope);
    assert.match(empty, /surface nodes: 0/);
    assert.match(empty, /workspace write: ok/);
    await p.request('event', usage(scope.sessionId, 'r:1', 25));
    const result = await ping(scope);
    assert.match(result, /surface nodes: 1/);
    assert.match(result, /node types: \d+:assistant\/message/);
    assert.match(await ping(other), /surface nodes: 0/);
  });

test('market library imports private text, searches without source after restart and persists deletion',
  { skip: !existsSync(libraryArchive) || !existsSync(zodArchive) }, async t => {
    const start = previous => openDomainPlugin(t, libraryArchive,
      'otjAkpWQb306xDhMwGFryQ8FfCMosVbY0vujxOzluGse7VG/aD2gZvnRh/MiLKZKLTaaC4zHbeBhzhHMECfJSw==', previous);
    const call = (p, op, args = {}) => p.request('tool', { ...scope, name: 'library_' + op,
      arguments: { library: 'sample', ...args } }).then(r => r.text);
    const first = await start();
    const dir = join(dirname(first.pkg), 'workspaces-package', 'default');
    const path = 'maple-notes.md';
    await writeFile(join(dir, path), '# Garden\nThe amberleaf tree stands by the north pond.\n');
    await writeFile(join(dir, 'invalid.txt'), Buffer.from([0xff, 0xff]));
    await writeFile(join(dir, 'binary.txt'), Buffer.from([65, 0, 66]));
    await writeFile(join(dir, 'large.txt'), Buffer.alloc(5 * 1024 * 1024 + 1, 65));
    await assert.rejects(call(first, 'add', { path: '../outside.txt' }), /outside private workspace/);
    await assert.rejects(call(first, 'add', { path: join(first.pkg, 'package.json') }), /outside private workspace/);
    await assert.rejects(call(first, 'add', { path: 'invalid.txt' }), /UTF-8/);
    await assert.rejects(call(first, 'add', { path: 'binary.txt' }), /Binary file/);
    await assert.rejects(call(first, 'add', { path: 'large.txt' }), /byte limit/);
    await assert.rejects(call(first, 'add', { path, background: true }), /requires the ctx.jobs/);
    assert.match(await call(first, 'list'), /No documents match/);
    const added = await call(first, 'add', { path });
    const documentId = /documentId: (\S+)/.exec(added)?.[1];
    assert.ok(documentId, added);
    assert.match(await call(first, 'list'), /maple-notes\.md/);
    await first.close();
    const restored = await start(first.pkg);
    const hits = await call(restored, 'search', { query: 'amberleaf', topK: 1 });
    assert.match(hits, /1 result\(s\)/);
    assert.match(hits, /north pond/);
    assert.match(await call(restored, 'remove', { documentId }), /Purge verification: passed/);
    await restored.close();
    const next = await start(restored.pkg);
    assert.match(await call(next, 'list'), /No documents match/);
    assert.match(await call(next, 'search', { query: 'amberleaf' }), /0 result\(s\)/);
  });

test('market compaction panels display their configured thresholds without claiming an active engine',
  { skip: !existsSync(gateArchive) || !existsSync(roundsArchive) }, async t => {
    for (const [archive, hash, id, config] of [
      [gateArchive, 'Y0zYIO5pFhtbEHklwqh6rMDD8JkSdOsyf2NhUnHhdhEkEGS3XCo9He0JovreryZNZlJuo45s1zO9wBcDPIMVgw==',
        'context-gate', { replyBudget: 36 }],
      [roundsArchive, 'rjvC0hrjiUcG/hiGmqKkaGr2ui+i2YIlL+c658xah+j/5JZwrVfowzJ235dDJHRIT6i9OTUVTRxJmR50uo7jNQ==',
        'round-status', { maxModelRounds: 36 }],
    ]) {
      const p = await open(t, dir => unpackVerified(archive, hash, dir), config);
      assert.ok(p.init.issues.some(issue => issue.startsWith('Unsupported injected services: agents')));
      assert.ok(!p.init.issues.some(issue => issue.includes('sessionProjections')));
      assert.equal(p.init.registeredPreStep, false);
      const view = await p.request('view', { id, scope, locale: 'zh-Hans', hostContext: scope });
      assert.match(view.data.threshold ?? view.data.plan, /36/);
      assert.equal(view.data.state, id === 'context-gate' ? '正在連接壓縮服務。' : '正在连接压缩服务。');
      if (process.env.MAPLE_PLUGIN_SCREENS) {
        const dir = join(process.env.MAPLE_PLUGIN_SCREENS, 'market');
        await mkdir(dir, { recursive: true });
        await writeFile(join(dir, id + '.json'), JSON.stringify(view, null, 2));
      }
    }
  });

test('storage domains serialize per-record updates and emit changes only for committed values', async t => {
  const p = await open(t, async (_dir, pkg) => {
    await writeFile(join(pkg, 'package.json'), JSON.stringify({ name: 'storage-fixture', version: '1.0.0', main: 'index.mjs' }));
    await writeFile(join(pkg, 'index.mjs'), `
      import { defineDomain, domainTable } from '@deepseek-ai/dsh-storage-domain';
      import assert from 'node:assert/strict';
      export const inject = ['storageDomain'];
      export async function apply(ctx) {
        const changes = [];
        ctx.on('domain/changed', event => changes.push([event.operation, event.key, event.value]));
        const spec = defineDomain({ name: 'inventory', layout: 'per-record', version: 1,
          tables: { items: domainTable({ parse(value) { assert.equal(typeof value, 'number'); return value; } }) } });
        const first = await ctx.storageDomain.open(spec);
        await assert.rejects(ctx.storageDomain.open(spec), { code: 'already-open' });
        const items = first.table('items');
        await assert.rejects(items.put('../outside', 9), /path-safe/);
        await Promise.all([items.put('a', 1), items.put('a', 2), items.put('b', 3)]);
        assert.equal(await items.delete('b'), true);
        await first.close();
        assert.throws(() => items.get('a'), { code: 'closed' });
        const restored = await ctx.storageDomain.open(spec);
        ctx.command('inspect').action(() => JSON.stringify({ rows: [...restored.table('items').entries()], changes }));
      }
    `);
  });
  const { text } = await p.request('command', { name: 'inspect' });
  assert.deepEqual(JSON.parse(text), { rows: [['a', 2]], changes: [
    ['put', 'a', 1], ['put', 'a', 2], ['put', 'b', 3], ['deleted', 'b', null],
  ] });
});

test('market data quality profiles a private CSV and reads the stored report after reload without the input file',
  { skip: !existsSync(qualityArchive) || !existsSync(zodArchive) }, async t => {
    const start = previous => openDomainPlugin(t, qualityArchive,
      '2dhUIMX3GbbJO1H/iwWpez6cjaq7QUY/OMAYverwrBXBubQXHQg6EuEgyyoaTmhjoA0x+aOlv2miuha7b75fqA==', previous);
    const first = await start();
    const path = 'example.csv';
    const source = 'item,price\nalpha,10\nbeta,20\nalpha,10\n';
    await writeFile(join(dirname(first.pkg), 'workspaces-package', 'default', path), source);
    const profile = await first.request('tool', { ...scope, name: 'data_profile', arguments: { path } });
    assert.match(profile.text, /3 rows x 2 columns/);
    assert.match(profile.text, /Duplicate rows: 1/);
    assert.equal(profile.meta.sourceSha256, createHash('sha256').update(source).digest('hex'));
    const key = profile.meta.reportKey;
    assert.match(key, /-profile-/);
    await first.close();
    const next = await start(first.pkg);
    const report = await next.request('tool', { ...scope, name: 'data_report', arguments: { key } });
    assert.ok(report.text.includes(key));
    assert.match(report.text, /example\.csv/);
  });

test('market QMS deduplicates across private store reload and resolves a saved lot alias',
  { skip: !existsSync(qmsArchive) || !existsSync(zodArchive) }, async t => {
    const start = previous => openDomainPlugin(t, qmsArchive,
      '0FoYlNzBQpFIlDR583XNS6KWZoDVXZcE5kj0dxxbjEm7IM12mZ0PmTmF2z2/qemB/9jZZOcXI4EGj8fHaWSHMQ==', previous);
    const row = { plant: 'A', material: 'steel', lot: 'lot-1', defect_code: 'scratch', found_date: '2026-12-01', quantity: 3 };
    const ingest = (p, ...ncrs) => p.request('tool', { ...scope, name: 'qms_ncr', arguments: { ncrs } });
    const alias = (p, action, canonical) => p.request('tool', { ...scope, name: 'qms_batch_alias',
      arguments: { action, alias: 'first', canonical } });
    const first = await start();
    const schema = first.init.tools.find(tool => tool.function.name === 'qms_ncr').function.parameters;
    assert.deepEqual(schema.required, ['ncrs']);
    assert.equal(schema.properties.ncrs.items.additionalProperties, false);
    await assert.rejects(ingest(first, row, { ...row, quantity: '3' }), /invalid arguments: .*quantity/);
    await assert.rejects(ingest(first, { ...row, unknown: true }), /invalid arguments: .*unknown/);
    await assert.rejects(ingest(first, { ...row, material: '' }), /material/);
    assert.equal((await ingest(first, row, row)).text, 'NCR 1 new / 1 dup');
    assert.equal((await alias(first, 'set', 'lot-1')).text, 'first -> lot-1');
    await first.close();
    const restored = await start(first.pkg);
    assert.equal((await ingest(restored, row)).text, 'NCR 0 new / 1 dup');
    assert.equal((await alias(restored, 'resolve')).text, 'first -> lot-1');
  });

test('market clause tool restores validated records, isolates installations and rejects malformed stored data',
  { skip: !existsSync(clauseArchive) || !existsSync(zodArchive) }, async t => {
    const start = previous => openDomainPlugin(t, clauseArchive,
      'ruoOEtQXEHxD4Lumy2yI42CVxossL0KuQ5PcT0sf8baQDBfIIwTSahaKXEDlHrQdnMCl6Q6HOfCx8bFgeBRPdg==', previous);
    const first = await start();
    const contract_id = 'demo';
    const check = p => p.request('tool', { ...scope, name: 'legal_playbook_check', arguments: { contract_id } });
    const tree = await first.request('tool', { ...scope, name: 'legal_clause_tree',
      arguments: { contract_id, contract_text: '1. 保密义务\n双方应保密。\n2. 付款期限\n按期付款。' } });
    assert.match(tree.text, /tree 2 clauses/);
    const result = await check(first);
    assert.match(result.text, /playbook coverage/);
    await first.close();
    const restored = await start(first.pkg);
    assert.deepEqual(await check(restored), result);
    const separate = await start();
    await assert.rejects(check(separate), /TREE_NOT_FOUND|找不到|not found/);
    const file = join(first.pkg, '.maple-data', 'domains', 'legal_clause.json');
    const stored = JSON.parse(await readFile(file, 'utf8'));
    assert.equal(stored.tables.contracts.demo.clauses.length, 2);
    stored.tables.contracts.demo.clauses = null;
    const invalid = JSON.stringify(stored);
    await writeFile(file, invalid);
    await assert.rejects(start(first.pkg), /does not match its schema/);
    assert.equal(await readFile(file, 'utf8'), invalid);
  });

test('market budget command attributes usage to the actual provider and model once per request',
  { skip: !existsSync(budgetArchive) }, async t => {
    const p = await open(t, dir => unpackVerified(budgetArchive,
      'cOWk+lb6E5Apa093ii8P3zOqn/qJQ1Wtc8twO/5zQJPq7QtedHpVYPlIpUPMMabnie1b3ZWjhKgW0vUxel75fg==', dir));
    const models = () => p.request('command', { ...scope, name: 'budget', args: ' models' }).then(r => r.text);
    const event = usage(scope.sessionId, 'budget:1', 320);
    event.data.llm.provider = 'route-a';
    await p.request('event', event);
    await p.request('event', event);
    assert.match(await models(), /route-a\/deepseek-v4-flash: .*320 in \/ 100 out/);
  });

test('market context and island panels agree on the same completed turn',
  { skip: !existsSync(contextArchive) || !existsSync(islandArchive) }, async t => {
    const hostContext = { ...scope, model: { id: 'deepseek-v4-flash', provider: 'demo', contextWindow: 16000 }, contextTokens: 4000 };
    for (const [pkg, id, archive, hash] of [
      ['dshgo-context-panel', 'context', contextArchive, contextHash],
      ['dsh-island-go', 'island', islandArchive, islandHash],
    ]) {
      const p = await open(t, dir => unpackVerified(archive, hash, dir));
      const event = usage(scope.sessionId, 'run-a:1', 3900);
      event.data.llm.provider = 'demo';
      await p.request('event', { ...event, hostContext });
      await p.request('event', { name: 'turn.completed', data: { ...scope, turnId: 'run-a', reason: 'completed' }, hostContext });
      const view = await p.request('view', { id, scope, hostContext, locale: 'zh-Hans' });
      assert.equal(id === 'island' ? view.data.ctx.percent : view.data.usage.fraction * 100, 25);
      assert.equal(id === 'island' ? view.data.ctx.text : view.data.usage.percent, '25%');
      if (process.env.MAPLE_PLUGIN_SCREENS) {
        const dir = join(process.env.MAPLE_PLUGIN_SCREENS, 'market');
        await mkdir(dir, { recursive: true });
        await writeFile(join(dir, 'real-' + id + '.json'), JSON.stringify({ ...view, pkg, id }, null, 2));
      }
    }
  });

test('market context panel follows current window, pressure and scoped native controls',
  { skip: !existsSync(contextArchive) }, async t => {
    const p = await open(t, dir => unpackVerified(contextArchive, contextHash, dir));
    const read = async (s, id, contextWindow, contextTokens) => (await p.request('view', { id: 'context', scope: s,
      hostContext: { ...s, model: { id, provider: 'demo', contextWindow }, contextTokens } })).data;
    const first = await read(scope, 'small-model', 8000, 2000);
    assert.equal(first.usage.fraction, 0.25);
    assert.equal(first.model.name, 'small-model');
    assert.equal(first.breakdown.known, false);
    assert.match((await p.request('feed', { id: 'context-strip', scope })).data.text, /25%/);
    const invoke = (action, value) => p.request('invoke', { surface: 'panel', id: 'context', scope, userGesture: true, action, value });
    await invoke('trend-granularity', 'step');
    const changed = await read(scope, 'larger-model', 16000, 12000);
    assert.equal(changed.usage.fraction, 0.75);
    assert.equal(changed.model.name, 'larger-model');
    assert.equal(changed.tabs.ui.granularity, 'step');
    assert.match(JSON.stringify((await invoke('copy')).effects), /75%/);
    const second = await read(other, 'another-model', 4000, 0);
    assert.equal(second.usage.fraction, 0);
    assert.notEqual(second.tabs.ui.granularity, 'step');
    assert.equal((await read(scope, 'larger-model', 16000)).usage.fraction, undefined);
  });

test('market island reads context and continues its own ledger after shutdown and private data restore',
  { skip: !existsSync(islandArchive) }, async t => {
    const start = previous => open(t, async (dir, pkg) => {
      await unpackVerified(islandArchive, islandHash, dir);
      if (previous) await cp(join(previous, '.maple-data'), join(pkg, '.maple-data'), { recursive: true });
    });
    const hostContext = { ...scope, model: { id: 'deepseek-v4-flash', contextWindow: 16000 }, contextTokens: 4000 };
    const read = async p => (await p.request('view', { id: 'island', scope, hostContext })).data;
    const run = async (p, turnId, tokens) => {
      await p.request('event', { ...usage(scope.sessionId, turnId + ':1', tokens), hostContext });
      await p.request('event', { name: 'turn.completed', data: { ...scope, turnId, reason: 'completed' }, hostContext });
    };
    const first = await start();
    await run(first, 'run-a', 220);
    assert.equal((await read(first)).ctx.percent, 25);
    assert.equal((await read(first)).today.tokens, '320');
    await first.close();
    const next = await start(first.pkg);
    assert.equal((await read(next)).today.tokens, '320');
    await run(next, 'run-b', 135);
    assert.equal((await read(next)).today.tokens, '555');
    assert.equal((await read(next)).today.turns, '2');
    const notes = (await next.request('feed', { id: 'cost', scope, hostContext })).data;
    assert.deepEqual(Object.keys(notes).sort(), ['run-a', 'run-b']);
  });

test('banner preserves separate body and note and only publishes registered actions within its budgets', () => {
  const handlers = { open() {}, dismiss() {}, a() {}, b() {}, c() {} };
  const long = '本会话上下文 ≈ 81k token\n若缓存失效约 0.16 元';
  const value = sanitizeBanner({ text: long, note: '新开约 0.002 元', tone: 'warn', icon: 'wallet',
    actions: [{ id: 'open', label: '新开会话' }, { id: 'open', label: 'Duplicate' }, { id: 'missing', label: 'No handler' },
      { id: 'constructor', label: 'Inherited' }, { id: 'dismiss', label: '知道了' }] }, handlers);
  assert.equal(value.text, long);
  assert.equal(value.note, '新开约 0.002 元');
  assert.deepEqual(value.actions, [{ id: 'open', label: '新开会话' }, { id: 'dismiss', label: '知道了' }]);
  assert.equal(value.tone, 'warn');
  assert.equal(value.icon, 'wallet');
  const bounded = sanitizeBanner({ text: '🍁'.repeat(600), note: '🍁'.repeat(300),
    actions: Object.keys(handlers).map(id => ({ id, label: '🍁'.repeat(30) })) }, handlers);
  assert.equal([...bounded.text].length, LIMITS.textChars.bannerText);
  assert.equal([...bounded.note].length, LIMITS.textChars.bannerNote);
  assert.equal(bounded.actions.length, LIMITS.bannerActions);
  assert.equal([...bounded.actions[0].label].length, LIMITS.textChars.bannerAction);
});

test('null and blank banners hide while malformed or oversized data is rejected', () => {
  assert.equal(sanitizeBanner(null), null);
  assert.equal(sanitizeBanner({ text: '  ' }), null);
  for (const bad of [[], { text: 7 }, { text: 'ok', note: 7 }, { text: 'ok', actions: {} },
    { text: 'ok', actions: [{ id: 'bad/id', label: 'Bad' }] }, { text: 'x'.repeat(LIMITS.dataBytes) }]) {
    assert.equal(sanitizeBanner(bad), undefined);
  }
});

test('banner manifest accepts original id/icon shape and requires a live registration', () => {
  const manifest = { name: 'banner-fixture', version: '1.0.0', dshGo: { v: 1, contributes: {
    'composer.banner': [{ id: 'cost', icon: 'wallet' }],
  } } };
  const ready = checkManifest(manifest, here);
  assert.deepEqual(ready.plugin.contributes['composer.banner'], [{ id: 'cost', icon: 'wallet', ready: true, live: true }]);
  assert.deepEqual(ready.issues, []);
  const missing = checkManifest(manifest, here, { handlers: [] });
  assert.equal(missing.plugin.contributes['composer.banner'][0].ready, false);
  assert.equal(missing.issues[0].code, 'no-handler');
});

test('banner callbacks keep session scope and replaced polling feeds cancel their previous source', async t => {
  const p = await open(t, async (_dir, pkg) => {
    await writeFile(join(pkg, 'package.json'), JSON.stringify({ name: 'banner-fixture', version: '1.0.0', type: 'module',
      main: 'index.mjs', dshGo: { v: 1, contributes: { 'composer.banner': [{ id: 'cost', icon: 'wallet' }] } } }));
    await writeFile(join(pkg, 'index.mjs'), `
      export function apply(ctx) {
        const hidden = new Set(), listeners = new Map(), starts = new Map(), cancels = new Map();
        ctx.inject(['dshGo'], ctx => ctx.dshGo.banner('cost', {
          data(scope, emit) {
            const id = scope.sessionId;
            starts.set(id, (starts.get(id) ?? 0) + 1);
            const push = () => emit(hidden.has(id) ? null : {
              text: 'Context for ' + id, note: 'starts=' + starts.get(id) + ',cancels=' + (cancels.get(id) ?? 0),
              actions: [{ id: 'open', label: 'New' }, { id: 'dismiss', label: 'Dismiss' }],
            });
            listeners.set(id, push); push();
            return () => { cancels.set(id, (cancels.get(id) ?? 0) + 1); listeners.delete(id); };
          },
          actions: {
            open: () => [{ type: 'command', name: 'new' }],
            dismiss(scope) { hidden.add(scope.sessionId); listeners.get(scope.sessionId)?.(); return []; },
          },
        }));
      }
    `);
  });
  assert.equal(p.init.native.contributes['composer.banner'][0].live, true);
  const feed = session => p.request('feed', { id: 'cost', scope: session });
  const first = await feed(scope);
  assert.equal(first.data.note, 'starts=1,cancels=0');
  assert.equal((await feed(other)).data.text, 'Context for ' + other.sessionId);
  assert.deepEqual((await p.request('invoke', { id: 'cost', surface: 'composer.banner', scope, action: 'open', userGesture: true })).effects,
    [{ type: 'command', name: 'new' }]);
  await p.request('event', usage(scope.sessionId, 'usage:1', 81000));
  const replaced = await feed(scope);
  assert.notEqual(replaced.rev, first.rev);
  assert.equal(replaced.data.note, 'starts=2,cancels=1');
  assert.equal((await feed(other)).data.note, 'starts=1,cancels=0');
  await p.request('invoke', { id: 'cost', surface: 'composer.banner', scope, action: 'dismiss' });
  await until(() => feed(scope), value => value.data === null);
  assert.ok((await feed(other)).data);
  await assert.rejects(feed({}), /requires a session/);
  await assert.rejects(p.request('invoke', { id: 'cost', surface: 'composer.banner', action: 'open' }), /requires a session/);
  await assert.rejects(p.request('invoke', { id: 'cost', surface: 'composer.banner', scope, action: 'constructor' }), /No handler/);
});

test('market prompt mode remains scoped to the same conversation when its model changes',
  { skip: !existsSync(ponyArchive) }, async t => {
    const p = await open(t, async dir => {
      const archive = await readFile(ponyArchive);
      assert.equal('sha512-' + createHash('sha512').update(archive).digest('base64'), ponyIntegrity);
      const result = spawnSync('tar', ['-xf', ponyArchive, '-C', dir], { encoding: 'utf8' });
      assert.equal(result.status, 0, result.stderr);
    });
    const prompt = (session, id) => p.request('prompts', { scope: session, hostContext: { ...session, model: { id } } });
    const command = args => p.request('command', { name: 'ponytail', args, sessionId: scope.sessionId });
    const before = await prompt(other, 'first');
    assert.equal(before.sections[0].order, 500);
    await prompt(scope, 'first');
    await command(' off');
    assert.deepEqual((await prompt(scope, 'second')).sections, []);
    assert.deepEqual(await prompt(other, 'second'), before);
    await command(' lite');
    assert.equal((await prompt(scope, 'third')).sections[0].name, 'ponytail:instructions');
  });

test('market study rows, message actions, composer, slash command and next-turn prompt share one store',
  { skip: !existsSync(studyArchive) }, async t => {
    const p = await open(t, async dir => {
      const archive = await readFile(studyArchive);
      assert.equal('sha512-' + createHash('sha512').update(archive).digest('base64'), studyIntegrity);
      const result = spawnSync('tar', ['-xf', studyArchive, '-C', dir], { encoding: 'utf8' });
      assert.equal(result.status, 0, result.stderr);
    });
    const prompt = session => p.request('prompts', { scope: session, toolStep: 0 });
    const command = args => p.request('command', { name: 'study', args, sessionId: scope.sessionId });
    const act = (surface, id, context) => p.request('invoke', { id, surface, context, userGesture: true,
      scope: surface === 'message.actions' ? { ...scope, messageId: 'synthetic-message' } : scope });
    assert.equal((await prompt(scope)).context[0].name, 'dsh-go-study:memory');
    const toggle = await act('session.actions', 'toggle-study-mode');
    assert.ok(toggle.effects.some(e => e.type === 'refresh' && e.id === 'study-memory'));
    assert.deepEqual((await prompt(scope)).context, []);
    assert.equal((await prompt(other)).context.length, 1);
    assert.match((await command(' status')).text, /本对话已暂停/);
    await command(' on');
    assert.equal((await prompt(scope)).context.length, 1);
    const marker = 'MAPLE-TEST-fractions';
    await act('message.actions', 'save-mistake', { message: marker });
    assert.ok((await prompt(scope)).context[0].text.includes(marker));
    const view = await p.request('view', { id: 'study-memory', scope });
    assert.ok(JSON.stringify(view.data).includes(marker));
    const openVocab = await act('composer.actions', 'open-vocab');
    assert.ok(openVocab.effects.some(e => e.type === 'open' && e.page === 'panel:anki-vocab'));
    await command(' off');
    assert.deepEqual((await prompt(scope)).context, []);
  });

test('market HUD reads per-session usage without a stream or session/event subscription',
  { skip: !existsSync(hudArchive) }, async t => {
    const p = await open(t, async dir => {
      const archive = await readFile(hudArchive);
      assert.equal('sha512-' + createHash('sha512').update(archive).digest('base64'), hudIntegrity);
      const result = spawnSync('tar', ['-xf', hudArchive, '-C', dir], { encoding: 'utf8' });
      assert.equal(result.status, 0, result.stderr);
    });
    assert.equal(p.init.registeredSessionEvents, false);
    assert.equal(p.init.registeredLlmStream, false);
    const read = session => p.request('view', { id: 'hud', scope: session, hostContext: session });
    const initial = await read(scope);
    assert.equal(initial.observesUsage, true);
    assert.equal(initial.data.tokens, '0');
    assert.equal((await p.request('view', { id: 'hud', scope: {} })).observesUsage, undefined);
    await p.request('event', usage(scope.sessionId, 'round:1', 123));
    await p.request('event', usage(scope.sessionId, 'round:1', 123));
    await p.request('event', usage(scope.sessionId, 'round:2', 127));
    assert.equal((await read(other)).data.tokens, '0');
    const refreshed = await until(() => read(scope), value => value.data.tokens === '450');
    assert.equal(refreshed.data.breakdown[0][1], '250');
    assert.equal(refreshed.data.breakdown[3][1], '200');
    assert.equal((await read(other)).data.tokens, '0');
  });

test('untouched market cost-banner archive renders real usage, dismisses per session and returns new-session command offline',
  { skip: !existsSync(costArchive) }, async t => {
    const p = await open(t, async dir => {
      const archive = await readFile(costArchive);
      assert.equal('sha512-' + createHash('sha512').update(archive).digest('base64'), costIntegrity,
        'Cost-banner archive differs from the audited 0.1.9 package');
      const result = spawnSync('tar', ['-xf', costArchive, '-C', dir], { encoding: 'utf8' });
      assert.equal(result.status, 0, result.stderr);
      const manifest = JSON.parse(await readFile(join(dir, 'package/package.json'), 'utf8'));
      assert.equal(manifest.name, 'dsh-go-cost-banner');
      assert.equal(manifest.version, '0.1.9');
    }, pkg => ({ storePath: join(pkg, 'cost-state.json'), storeDebounceMs: 1, collectStartDelayMs: 60000 }));
    assert.equal(p.init.native.state, 'ok');
    assert.equal(p.init.native.contributes['composer.banner'][0].ready, true);
    assert.equal(p.init.registeredSessionEvents, true);
    const feed = session => p.request('feed', { id: 'cost', scope: session });
    assert.deepEqual(await p.request('event', usage(scope.sessionId, 'cost:1', 81000)), { accepted: true });
    const card = await until(() => feed(scope), value => value.data?.actions?.length === 2);
    assert.match(card.data.text, /81k token/);
    assert.ok([...card.data.text].length > 24);
    assert.match(card.data.note, /新开约/);
    assert.equal(card.data.icon, 'wallet');
    assert.ok(['muted', 'warn'].includes(card.data.tone));
    assert.deepEqual(card.data.actions.map(action => action.id), ['open', 'dismiss']);
    assert.equal((await feed(other)).data, null);
    assert.deepEqual((await p.request('invoke', { id: 'cost', surface: 'composer.banner', scope, action: 'open', userGesture: true })).effects,
      [{ type: 'command', name: 'new' }]);
    await p.request('invoke', { id: 'cost', surface: 'composer.banner', scope, action: 'dismiss', userGesture: true });
    await until(() => feed(scope), value => value.data === null);
    await p.request('event', usage(other.sessionId, 'cost:2', 120000));
    assert.match((await until(() => feed(other), value => !!value.data)).data.text, /120k token/);
    assert.equal((await feed(scope)).data, null);
    await p.request('event', usage(scope.sessionId, 'cost:3', 161000));
    assert.match((await until(() => feed(scope), value => !!value.data)).data.text, /161k token/);
    await until(async () => JSON.parse(await readFile(join(p.pkg, 'cost-state.json'), 'utf8')),
      value => JSON.stringify(value).includes('161100'));
    assert.equal((await p.request('status')).native.state, 'ok');
  });
