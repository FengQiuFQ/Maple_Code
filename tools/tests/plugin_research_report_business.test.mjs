import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, readdir, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const research = ['dsh-research-report-0.5.5.tgz',
  'sha512-kb1eGDtDBbigrEbDPJ+2/hbB0Pvv6H0u0p0jGLwp/d2kPUJSzNkpecKmQUGf7YVa8QeYnWSQMuW0JTCUceHHmQ=='];
const expectedIssues = ['Web client contributions require the original web host'];
const sha = value => createHash('sha256').update(value).digest('hex');
const source = 'Revenue was 1280 units.\nThe synthetic survey covered 64 stores.\n';
const evidenceId = 'ev-' + sha(source).slice(0, 12);
const ledgerPath = (p, file) => join(p.workspace, '.research-ledger', file);
const stored = (p, file) => readFile(ledgerPath(p, file), 'utf8');
const journal = async (p, file) => (await stored(p, file)).trim().split('\n').map(line => JSON.parse(line));
const reportRequest = topic => ({
  topic,
  title: 'Synthetic local research',
  sections: [{ heading: 'Measured result', paragraphs: [
    { text: 'Revenue was 1280 units.', claimIds: ['local-revenue'] },
    { text: 'The outlook remains uncertain.', claimIds: ['unbound-outlook'] },
  ] }],
  claims: [
    { id: 'local-revenue', text: 'Revenue was 1280 units.', evidenceIds: [evidenceId] },
    { id: 'unbound-outlook', text: 'The outlook remains uncertain.', evidenceIds: [] },
  ],
  evidenceRefs: [evidenceId],
});

async function packageHashes(directory, prefix = '') {
  const hashes = {};
  for (const entry of await readdir(join(directory, prefix), { withFileTypes: true })) {
    if (!prefix && entry.name === '.maple-data') continue;
    const file = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) Object.assign(hashes, await packageHashes(directory, file));
    else hashes[file] = sha(await readFile(join(directory, file)));
  }
  return hashes;
}

async function assertSealed(result) {
  assert.equal(result.meta?.kind, 'sealed', result.text);
  assert.deepEqual(result.meta.counts,
    { verified: 1, unverified: 1, contradicted: 0, insufficient: 0, disproven: 0 });
  const manifestBytes = await readFile(result.meta.manifestFile);
  assert.equal(sha(manifestBytes), result.meta.sealHash);
  const manifest = JSON.parse(manifestBytes);
  assert.deepEqual(manifest.verdicts.map(item => [item.claimId, item.status]),
    [['local-revenue', 'verified'], ['unbound-outlook', 'unverified']]);
  assert.equal(manifest.evidence.length, 1);
  assert.equal(manifest.evidence[0].id, evidenceId);
  assert.equal(manifest.evidence[0].sha256, sha(source));
  assert.equal(manifest.evidence[0].originVerified, true);
  assert.ok(manifest.files.length > 0);
  const directory = dirname(result.meta.manifestFile);
  for (const entry of manifest.files) {
    assert.ok(!entry.path.startsWith('/') && !entry.path.split(/[\\/]/).includes('..'));
    const bytes = await readFile(join(directory, entry.path));
    assert.equal(bytes.length, entry.bytes, entry.path);
    assert.equal(sha(bytes), entry.sha256, entry.path);
  }
  assert.equal(await readFile(join(directory, 'evidence', sha(source)), 'utf8'), source);
  const markdown = await readFile(result.meta.reportFile, 'utf8');
  assert.ok(markdown.includes('Revenue was 1280 units.'));
  assert.ok(markdown.includes('[未核实]'));
  return { manifest, manifestBytes, directory };
}

test('market research report captures local evidence, seals real files, restores the ledger and detects tampering',
  { skip: !available(research) }, async t => {
    const matrix = (await readFile(join(root, 'docs/DSH_PLUGIN_MATRIX.csv'), 'utf8')).split(/\r?\n/)
      .find(line => line.startsWith('dsh-research-report,'));
    assert.equal(matrix?.split(',')[1], '0.5.5');
    assert.ok(matrix.endsWith(',' + research[1]));
    const first = await open(t, research, undefined, expectedIssues, { offlineImports: true });
    assert.deepEqual(first.init.tools.map(tool => tool.function.name).sort(),
      ['evidence_add', 'ledger_query', 'research_report', 'research_trail']);
    const originals = await packageHashes(first.pkg);
    const file = join(first.workspace, 'synthetic-research.txt');
    await writeFile(file, source);
    const added = await first.tool('evidence_add', { origin: 'synthetic-research.txt', title: 'Local fixture' });
    assert.ok(added.text.includes('evidence registered: ' + evidenceId), added.text);
    assert.ok(added.text.includes('sha256: ' + sha(source)));
    assert.ok(added.text.includes('origin verified (captured by the plugin)'));
    assert.equal(await stored(first, 'objects/' + sha(source)), source);
    const index = await stored(first, 'index.jsonl');
    const duplicate = await first.tool('evidence_add', { origin: 'synthetic-research.txt', title: 'Local fixture' });
    assert.ok(duplicate.text.includes('(already stored — deduplicated)'), duplicate.text);
    assert.equal(await stored(first, 'index.jsonl'), index);
    assert.equal((await journal(first, 'index.jsonl')).length, 1);
    assert.match((await first.tool('ledger_query')).text, /ledger summary: 1 evidence, 0 claims, 0 verdicts, 0 integrity failures/);
    await writeFile(file, 'Revenue was 9999 units.\n');
    const sealed = await first.tool('research_report', reportRequest('local-research'));
    const bundle = await assertSealed(sealed);
    assert.match((await first.tool('ledger_query', { claimId: 'local-revenue' })).text, /verdict: verified at/);
    assert.equal((await first.tool('ledger_query', { evidenceId: 'ev-missing' })).text,
      'no evidence "ev-missing" in the ledger');
    const journalNames = ['index.jsonl', 'claims.jsonl', 'verdicts.jsonl'];
    const beforeRead = await Promise.all(journalNames.map(name => stored(first, name)));
    const trail = JSON.parse((await first.tool('research_trail', { format: 'json' })).text);
    assert.equal(trail.summary.evidenceCount, 1);
    assert.deepEqual(trail.unboundClaims, ['unbound-outlook']);
    assert.equal(trail.claims.find(claim => claim.id === 'local-revenue').verdict, 'verified');
    assert.equal(trail.evidence[0].integrity, 'ok');
    assert.deepEqual(await Promise.all(journalNames.map(name => stored(first, name))), beforeRead);
    await first.close();

    const p = await first.restart();
    assert.deepEqual(await Promise.all(journalNames.map(name => stored(p, name))), beforeRead);
    assert.match((await p.tool('ledger_query')).text, /ledger summary: 1 evidence, 2 claims, 2 verdicts, 0 integrity failures/);
    assert.match((await p.tool('ledger_query', { claimId: 'local-revenue' })).text, /verdict: verified at/);
    assert.deepEqual(await readFile(sealed.meta.manifestFile), bundle.manifestBytes);
    const objectFile = ledgerPath(p, 'objects/' + sha(source));
    await writeFile(objectFile, 'Revenue was 9999 units.\n');
    assert.match((await p.tool('ledger_query', { evidenceId })).text, /INTEGRITY TAMPERED/);
    assert.match((await p.tool('ledger_query')).text, /1 integrity failures/);
    const tampered = JSON.parse((await p.tool('research_trail', { format: 'json' })).text);
    assert.equal(tampered.evidence[0].integrity, 'tampered');
    await assert.rejects(p.tool('research_report', reportRequest('tampered-research')), /tamper|integrity|seal/i);
    assert.deepEqual(await readFile(sealed.meta.manifestFile), bundle.manifestBytes);
    await writeFile(objectFile, source);
    assert.doesNotMatch((await p.tool('ledger_query', { evidenceId })).text, /INTEGRITY/);
    await assertSealed(await p.tool('research_report', reportRequest('restored-research')));
    assert.deepEqual(await packageHashes(p.pkg), originals);
    await p.close();
    t.diagnostic('original package files unchanged: ' + Object.keys(originals).length);
    t.diagnostic('sealed manifest SHA-256: ' + sealed.meta.sealHash);
    t.diagnostic('sealed files checked: ' + bundle.manifest.files.length);
  });
