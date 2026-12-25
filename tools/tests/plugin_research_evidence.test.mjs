import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { mountResearchEvidence } from '../../app/src/main/assets/plugin_host/research-evidence.mjs';
import { businessEnv, preload } from './plugin_business_helpers.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const host = join(root, 'app/src/main/assets/plugin_host/host.mjs');
const corePins = [
  ['dsh-research-core', 'work/plugin-dev/vendor23/dsh-research-core-0.1.21.tgz',
    'sha512-1JpY/zPAybqslVIo9PeCq4VpL2X6mCVD+6LjqmBVKPHAerx8lLuKlneSSexFIKOV1eIg3cQpdLceJw9tzQeStA=='],
  ['@perrylink/dsh-research-core', 'work/plugin-dev/vendor23/@perrylink__dsh-research-core-0.1.19.tgz',
    'sha512-okevN+jpv553CiNM4ZmaDozTe9XmF4aDCqygmclPD5zV3BZSCPddTtltY07fI/DInnyEBkDDfZqaYAZUnwS1GQ=='],
];
const consumers = [
  ['@perrylink__dsh-claim-check-0.1.21', 1, 'sha512-0v5AOksTQI36XFxOypRSIH1Mhl0vExZt+tgMFIxhanTRMSNUCJA7QnHYhpBZ9ku+9fKtGAwCFNg0t/IYe/Oe8g=='],
  ['dsh-cite-verify-0.2.15', 1, 'sha512-d9lv5xnlgfByct/DkuCSjD1Iik+pdprbqWaxRH02g0yoweOfyRHVu/g00c2SohodXZ++aFGmb/1dR7aSPUhJdQ=='],
  ['dsh-dataset-card-0.1.14', 1, 'sha512-7pdCOIB8cqbjFotcnpwvNqgF2W4TyBwrke5L2EcXmsR5QI2wEmrYxlQq3KKw8B898pn8pBiBkd0EUfU8R3iTvw=='],
  ['dsh-doc-anchor-0.2.28', 0, 'sha512-QrmdeUudShzfQrKSBMX2KF5991HLvgmrX02znMdpQE0xzQ4NYPi3hkb26Dm33Te1a7hRkyYnTWR/ww2T8PU+dA=='],
  ['dsh-grant-cn-0.2.5', 0, 'sha512-9UVOQNi/9tqDy9ZP30A/Cp1KtzkVUZMp7VFizpf5kDBfkPJS5ey4iCrET2nb0LAuXM4//T4/E/QivEnM0QPpNA=='],
];
const available = ([, source]) => existsSync(join(root, source));
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
async function originals(directory) {
  const files = [];
  for (const item of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, item.name);
    if (item.isDirectory()) files.push(...await originals(path));
    else files.push([path, hash(await readFile(path))]);
  }
  return files;
}
async function temporary(t) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-research-evidence-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  return dir;
}
async function unpack(source, integrity, directory, strip = false) {
  const archive = join(root, source);
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), integrity);
  await mkdir(directory, { recursive: true });
  const result = spawnSync('tar', ['-xf', archive, ...(strip ? ['--strip-components=1'] : []), '-C', directory], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
}
function offlineArgs(pkg) {
  return ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
    '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href];
}
async function open(t, [stem, index, integrity], prepare) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-research-evidence-')), pkg = join(dir, 'package');
  const closers = [];
  let before = [];
  t.after(async () => {
    try {
      for (const close of closers) await close();
      for (const [path, digest] of before) assert.equal(hash(await readFile(path)), digest, path);
    } finally { await rm(dir, { recursive: true, force: true }); }
  });
  await unpack('work/dsh-go-audit-233/packages/' + stem + '.tgz', integrity, dir);
  const [name, source, sri] = corePins[index];
  await unpack(source, sri, join(pkg, 'node_modules', name), true);
  if (prepare) await prepare(pkg);
  before = await originals(pkg);
  const store = join(pkg, '.maple-data', 'research-rep');
  const start = async () => {
    const child = spawn(process.execPath, [...offlineArgs(pkg), host, pkg],
      { cwd: pkg, env: businessEnv(pkg), stdio: ['pipe', 'pipe', 'pipe'] });
    let serial = 0, stderr = '', closing;
    const pending = new Map(), exit = new Promise(resolve => child.once('exit', resolve));
    child.stderr.on('data', data => { stderr += data; });
    child.once('exit', code => {
      for (const item of pending.values()) { clearTimeout(item.timer); item.reject(Error(`host exited ${code}: ${stderr}`)); }
      pending.clear();
    });
    createInterface({ input: child.stdout }).on('line', line => {
      const response = JSON.parse(line), item = pending.get(response.id);
      if (!item) return;
      clearTimeout(item.timer);
      pending.delete(response.id);
      if (response.error) item.reject(Error(response.error)); else item.resolve(response.result);
    });
    const request = (op, params = {}) => new Promise((resolve, reject) => {
      const id = ++serial;
      const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
      pending.set(id, { resolve, reject, timer });
      child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
    });
    const close = () => closing ??= (async () => { child.stdin.end(); await exit; })();
    closers.push(close);
    const init = await request('init');
    return { pkg, store, init, close, restart: start,
      tool: (name, args = {}) => request('tool', { name, arguments: args, sessionId: 'research-offline' }) };
  };
  return start();
}
const journal = async (p, name = 'evidence') => (await readFile(join(p.store, name + '.jsonl'), 'utf8')).trim().split('\n').filter(Boolean).map(JSON.parse);

test('provider discovery is lazy, respects declarations and preserves fallback after mount errors', async t => {
  const dir = await temporary(t), disposers = [], issues = [];
  const loader = { dir, manifest: {}, services: new Map(), report: message => issues.push(message),
    own: off => { disposers.push(off); return off; }, logger: () => Object.assign(() => {}, { info() {} }) };
  const unused = () => { throw Error('root should stay lazy'); };
  assert.equal(await mountResearchEvidence(loader, unused), undefined);
  loader.manifest.peerDependencies = { 'dsh-research-core': '^0.1.0' };
  assert.equal(await mountResearchEvidence(loader, unused), undefined);
  const dep = join(dir, 'node_modules/dsh-research-core');
  await mkdir(dep, { recursive: true });
  await writeFile(join(dep, 'package.json'), JSON.stringify({ type: 'module', exports: './index.js' }));
  await writeFile(join(dep, 'index.js'), 'export function apply(ctx) { ctx.reflect.provide("researchEvidence", {}); throw Error("fixture mount failed"); }');
  assert.equal(await mountResearchEvidence(loader, async () => dir), undefined);
  assert.equal(loader.services.has('researchEvidence'), false);
  assert.deepEqual(issues, ['Research evidence provider: fixture mount failed']);
  for (const dispose of disposers) dispose();
  loader.services.set('researchEvidence', { existing: true });
  assert.deepEqual(await mountResearchEvidence(loader, unused), { existing: true });
  loader.services.clear();
  loader.manifest.peerDependencies = { '@perrylink/dsh-research-core': '^0.1.0' };
  const broken = join(dir, 'node_modules/@perrylink/dsh-research-core');
  await mkdir(broken, { recursive: true });
  await writeFile(join(broken, 'package.json'), JSON.stringify({ exports: { './other': './index.js' } }));
  assert.equal(await mountResearchEvidence(loader, unused), undefined);
  assert.match(issues.at(-1), /Research evidence provider:.*exports/);
  const nested = join(dir, 'nested');
  await mkdir(nested);
  await writeFile(join(nested, 'package.json'), '{}');
  assert.equal(await mountResearchEvidence({ ...loader, dir: nested,
    manifest: { dependencies: { 'dsh-research-core': '^0.1.0' } } }, unused), undefined);
  assert.equal(issues.at(-1), 'Research evidence provider: Research core must be package-local');
});

for (const pin of corePins) test(`original ${pin[0]} provider captures, seals, recovers and detects corruption`,
  { skip: !available(pin) }, async t => {
    const pkg = await temporary(t), [name] = pin;
    await writeFile(join(pkg, 'package.json'), JSON.stringify({ name: 'rep-replay', type: 'module', peerDependencies: { [name]: '^0.1.0' } }));
    for (const [coreName, archive, sri] of corePins) await unpack(archive, sri, join(pkg, 'node_modules', coreName), true);
    const before = await originals(pkg);
    const script = `
      import assert from 'node:assert/strict';
      import { appendFile, readFile, unlink, writeFile } from 'node:fs/promises';
      import { createRequire, registerHooks } from 'node:module';
      import { join } from 'node:path';
      import { pathToFileURL } from 'node:url';
      const [pkg, assets, name] = process.argv.slice(1);
      registerHooks({ resolve(specifier, context, next) {
        if (['@deepseek-ai/cordis', '@deepseek-ai/schemastery', '@deepseek-ai/cosmokit'].includes(specifier))
          return { url: pathToFileURL(join(assets, 'vendor', specifier.slice(13) + '.mjs')).href, shortCircuit: true };
        return next(specifier, context);
      } });
      await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
      assert.throws(() => fetch('https://fixture.invalid/'), /Offline plugin test blocked/);
      for (const permission of ['child', 'worker', 'addons']) assert.equal(process.permission.has(permission), false);
      const { PluginLoader } = await import(pathToFileURL(join(assets, 'loader.mjs')).href);
      const { mountResearchEvidence } = await import(pathToFileURL(join(assets, 'research-evidence.mjs')).href);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
      const issues = [], make = () => new PluginLoader(pkg, manifest, message => issues.push(message));
      const loader = make(), store = join(pkg, 'rep');
      let reads = 0;
      const service = await mountResearchEvidence(loader, async () => { reads++; return store; });
      const core = await import(pathToFileURL(createRequire(join(pkg, 'package.json')).resolve(name)).href);
      assert.ok(service instanceof core.LocalResearchEvidenceService);
      assert.ok(service.store instanceof core.EvidenceStore);
      assert.equal(await mountResearchEvidence(loader, () => { throw Error('already mounted'); }), service);
      assert.equal(reads, 1);
      const text = 'Maple has 12 items.', at = '2026-12-24T00:00:00.000Z';
      const sourceRef = { kind: 'other', id: 'offline-fixture', retrievedAt: at };
      const input = { bytes: text, mediaType: 'text/plain', sourceRef, capturedAt: at };
      const captured = await service.capture(input), id = captured.snapshot.snapshotId;
      assert.equal(captured.deduplicated, false);
      assert.equal((await service.capture(input)).deduplicated, true);
      const anchor = { snapshotId: id, kind: 'char', value: 'c.0-' + text.length, quote: text, charRange: { start: 0, end: text.length } };
      await service.addEvidence({ evidenceId: 'ev-fixture', sourceRef, snapshotIds: [id], anchors: [anchor],
        provenance: { plugin: 'offline-fixture', version: '1.0.0', method: 'inline', retrievedAt: at } });
      await service.addClaim({ claimId: 'cl-fixture', text, type: 'quote', evidenceRefs: ['ev-fixture'], locator: anchor });
      assert.equal((await service.verifyClaim('cl-fixture')).verdict, 'verified');
      const sealed = await service.seal({ title: 'Fixture', topic: 'offline', generator: { name: 'fixture', version: '1.0.0' } });
      assert.equal((await service.verifyRecordFile(sealed.recordPath)).ok, true);
      const otherName = name === 'dsh-research-core' ? '@perrylink/dsh-research-core' : 'dsh-research-core';
      const other = await import(pathToFileURL(createRequire(join(pkg, 'package.json')).resolve(otherName)).href);
      assert.equal(other.REP_SCHEMA_ID, core.REP_SCHEMA_ID);
      assert.equal((await other.verifyRecord(sealed.record, { objectsDir: service.store.objectsDir })).ok, true);
      await assert.rejects(service.importReportEvidence('missing'), error => error.code === 'INVALID_INPUT');
      await loader.close();
      assert.equal(loader.services.has('researchEvidence'), false);
      const recovered = make(), restored = await mountResearchEvidence(recovered, async () => store);
      assert.equal((await restored.getClaim('cl-fixture')).verdict, 'verified');
      assert.equal((await restored.listEvidence()).length, 1);
      const object = join(store, 'objects', id.slice(7));
      await writeFile(object, 'tampered fixture');
      assert.equal((await restored.getSnapshot(id)).integrity, 'tampered');
      await assert.rejects(restored.capture(input), error => error.code === 'SNAPSHOT_TAMPERED');
      assert.equal((await restored.verifyRecord(sealed.record)).ok, false);
      await unlink(object);
      assert.equal(await restored.getSnapshot(id), undefined);
      assert.equal((await restored.verifyRecord(sealed.record)).ok, false);
      await recovered.close();
      await appendFile(join(store, 'evidence.jsonl'), '{corrupt\\n');
      const corrupt = make(), broken = await mountResearchEvidence(corrupt, async () => store);
      await assert.rejects(broken.listEvidence(), /corrupt|invalid|JSON|journal/i);
      await corrupt.close();
      assert.deepEqual(issues, []);
    `;
    const result = spawnSync(process.execPath, [...offlineArgs(pkg), '--input-type=module', '--eval', script, pkg, dirname(host), name],
      { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', timeout: 20000, maxBuffer: 1024 * 1024 });
    assert.equal(result.status, 0, result.stderr);
    for (const [path, digest] of before) assert.equal(hash(await readFile(path)), digest, path);
  });

test('five pinned consumers use the real host provider with offline business and recovery', async t => {
  for (const spec of consumers) await t.test(spec[0],
    { skip: !existsSync(join(root, 'work/dsh-go-audit-233/packages/' + spec[0] + '.tgz')) || !available(corePins[spec[1]]) }, async t => {
      let p = await open(t, spec);
      assert.deepEqual(p.init.issues, spec[0].startsWith('dsh-grant-cn') ? ['Web client contributions require the original web host'] : []);
      if (spec[0].includes('claim-check')) {
        const args = { claim: '"Maple has 12 items."', text: 'Maple has 12 items.' };
        assert.match((await p.tool('claim_check', args)).text, /claim_check: verified/);
        const [evidence] = await journal(p);
        await p.close(); p = await p.restart();
        assert.match((await p.tool('claim_bind', { claim: args.claim, evidenceId: evidence.evidenceId })).text, /claim_bind: verified/);
        assert.match((await p.tool('claim_bind', { claim: args.claim, evidenceId: 'missing' })).text, /EVIDENCE_UNKNOWN/);
        await writeFile(join(p.store, 'objects', evidence.snapshotIds[0].slice(7)), 'tampered fixture');
        assert.match((await p.tool('claim_bind', { claim: args.claim, evidenceId: evidence.evidenceId })).text, /STORE_ERROR.*failed its integrity check/);
      } else if (spec[0].includes('cite-verify')) {
        const doi = '10.5555/maple-offline', key = createHash('sha256').update('crossref:' + doi).digest('hex');
        const directory = join(p.pkg, '.cite-verify/cache');
        const body = JSON.stringify({ message: { DOI: doi, title: ['Maple Offline Evidence'], author: [{ family: 'Fixture', given: 'Maple' }],
          issued: { 'date-parts': [[2026]] }, 'container-title': ['Offline Journal'], type: 'journal-article' } });
        await mkdir(directory, { recursive: true });
        await writeFile(join(directory, key + '.json'), JSON.stringify({ provider: 'crossref', at: Date.now(),
          url: 'https://api.crossref.org/works/' + doi, status: 200, body, contentType: 'application/json' }));
        const args = { doi, title: 'Maple Offline Evidence', year: 2026 };
        assert.match((await p.tool('cite_verify', args)).text, /cite_verify: ok/);
        assert.equal((await journal(p)).length, 1);
        await p.close(); p = await p.restart();
        assert.match((await p.tool('cite_verify', args)).text, /cite_verify: ok/);
        assert.equal((await journal(p)).length, 1);
        assert.match((await p.tool('cite_verify', { ...args, fresh: true })).text, /lookup failed/);
        assert.match((await p.tool('cite_verify', { doi: 'invalid' })).text, /INVALID_INPUT|INVALID_DOI/);
      } else if (spec[0].includes('dataset-card')) {
        await writeFile(join(p.pkg, 'fixture.csv'), 'id,email,value\n1,maple@fixture.invalid,12\n2,other@fixture.invalid,13\n');
        const args = { path: 'fixture.csv', license: 'CC0', ethics: 'Synthetic fixtures only' };
        assert.match((await p.tool('dataset_inspect', args)).text, /2 row\(s\), 3 column\(s\)/);
        const [evidence] = await journal(p), object = join(p.store, 'objects', evidence.snapshotIds[0].slice(7));
        assert.doesNotMatch(await readFile(object, 'utf8'), /maple@fixture\.invalid/);
        await p.close(); p = await p.restart();
        assert.match((await p.tool('dataset_inspect', { ...args, persist: false })).text, /2 row\(s\), 3 column\(s\)/);
        assert.match((await p.tool('dataset_inspect', args)).text, /STORE_ERROR/);
        assert.equal((await journal(p)).length, 1);
        assert.match((await p.tool('dataset_inspect', { path: '../outside.csv' })).text, /PATH_ESCAPE/);
      } else if (spec[0].includes('doc-anchor')) {
        const args = { content: '# Fixture\n\nMaple has 12 items.\n', name: 'fixture.md' };
        const result = await p.tool('doc_anchor', args);
        assert.match(result.text, /doc_anchor: text\/markdown/);
        const [evidence] = await journal(p);
        await p.close(); p = await p.restart();
        assert.match((await p.tool('doc_locate', { evidenceId: evidence.evidenceId, query: 'Maple has 12 items.' })).text, /1 hit\(s\)/);
        assert.match((await p.tool('doc_locate', { evidenceId: evidence.evidenceId, query: 'missing quote' })).text, /0 hits/);
        assert.match((await p.tool('doc_anchor', { content: 'x', path: 'x.md' })).text, /INVALID_INPUT/);
      } else {
        const args = { text: '项目名称：Maple 离线研究\n摘要\n立项依据\n科学问题属性：自由探索类基础研究\n研究目标与研究内容\n研究方案和技术路线\n创新性\n可行性分析\n年度研究计划\n', scheme: '青年' };
        const result = await p.tool('grant_check', args);
        assert.match(result.text, /grant_check：覆盖/);
        assert.ok(result.meta.evidenceId);
        assert.ok(result.meta.recordPath.startsWith(p.pkg));
        const sealed = JSON.parse(await readFile(result.meta.recordPath, 'utf8'));
        assert.equal(sealed.evidence[0].evidenceId, result.meta.evidenceId);
        assert.equal((await journal(p)).length, 1);
        await p.close(); p = await p.restart();
        assert.match((await p.tool('grant_check', { ...args, persist: false })).text, /grant_check：覆盖/);
        assert.match((await p.tool('grant_check', args)).text, /grant_check：覆盖/);
        assert.equal((await journal(p)).length, 1);
        await assert.rejects(p.tool('grant_check', { text: 'x', path: 'x.md' }), /必须二选一/);
      }
    });
});

test('a real provider root failure keeps the original claim tool fallback and its durable evidence',
  { skip: !existsSync(join(root, 'work/dsh-go-audit-233/packages/' + consumers[0][0] + '.tgz')) || !available(corePins[1]) }, async t => {
    let p = await open(t, consumers[0], async pkg => {
      await mkdir(join(pkg, '.maple-data'));
      await writeFile(join(pkg, '.maple-data/research-rep'), 'fixture blocks provider directory');
    });
    assert.deepEqual(p.init.issues, ['Research evidence provider: Invalid plugin context directory', 'Unsupported host service: researchEvidence']);
    const args = { claim: '"Maple has 12 items."', text: 'Maple has 12 items.' };
    assert.match((await p.tool('claim_check', args)).text, /claim_check: verified/);
    const [evidence] = await journal({ store: join(p.pkg, '.claim-check/store') });
    await p.close(); p = await p.restart();
    assert.match((await p.tool('claim_bind', { claim: args.claim, evidenceId: evidence.evidenceId })).text, /claim_bind: verified/);
  });
