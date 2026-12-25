import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { appendFile, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const industry = ['dsh-industry-research-0.3.41.tgz', 'sha512-yqcW9fia41543E3RvKZTKRYfX9UljXuStC7XOx3yR7KGFae9Eu7JWEXgNk+9vSItkjdcU+wssD2jkcl51HmybQ=='];
const issues = ['Web client contributions require the original web host'];
const sector = 'Maple-local-industry', company = 'Maple-local-company';
const supplied = '# Maple synthetic company\n## Operations\nunits: 12\nrevenue: 1200\n';
const sha = value => createHash('sha256').update(value).digest('hex');
const json = async path => JSON.parse(await readFile(path, 'utf8'));
const root = p => join(p.workspace, 'industry-research');
const path = (p, name) => join(root(p), sector, name);
const ledger = async p => (await readFile(join(root(p), 'versions.jsonl'), 'utf8')).trim().split('\n').map(JSON.parse);
const chain = sourceRef => ({
  industry: sector,
  nodes: [
    { id: 'u1', name: '原料 <A&B>', tier: 'upstream', metrics: [{ key: 'units', value: 12, unit: 'items', asOf: '2024-12-31', sourceRef }] },
    { id: 'u2', name: '配件', tier: 'upstream', metrics: [] },
    { id: 'm', name: '加工', tier: 'midstream', status: 'private', statusAsOf: '2024-12-31', metrics: [{ key: 'capacity' }] },
    { id: 'd', name: '销售', tier: 'downstream', metrics: [] },
  ],
  edges: [{ from: 'u1', to: 'm' }, { from: 'u2', to: 'm' }, { from: 'm', to: 'd' }],
});
const scan = p => p.tool('company_scan', {
  name: company, dataFiles: ['sample.md'], web: false, industries: [sector],
  status: 'private', statusAsOf: '2024-12-31',
  metrics: [{ key: 'revenue', value: 1200, unit: 'units', asOf: '2024-12-31', source: 'S1' }],
});

async function checkVersions(p, artifacts) {
  const latest = new Map((await ledger(p)).map(record => [record.artifact, record]));
  for (const artifact of artifacts) {
    assert.equal(latest.get(artifact)?.sha256, sha(await readFile(join(root(p), artifact))), artifact);
  }
}

test('market industry tools persist sourced maps, line-anchored company cards and fallback reports across restart',
  { skip: !available(industry) }, async t => {
    const first = await open(t, industry, undefined, issues);
    assert.deepEqual(first.init.tools.map(tool => tool.function.name).sort(),
      ['company_scan', 'industry_map', 'industry_report', 'industry_source', 'industry_track']);
    await writeFile(join(first.workspace, 'sample.md'), supplied);
    const sourceArgs = { industry: sector, file: 'sample.md', title: 'Synthetic supplied data' };
    const source = await first.tool('industry_source', sourceArgs);
    assert.equal(source.meta.kind, 'industry-source');
    assert.equal(source.meta.sourceRef, 'S1');
    assert.equal(source.meta.sha256, sha(supplied));
    assert.equal(source.meta.bytes, Buffer.byteLength(supplied));
    const registry = await json(path(first, 'sources.json'));
    assert.equal(registry.next, 2);
    assert.deepEqual(registry.items.map(item => [item.ref, item.kind, item.origin]),
      [['S1', 'workspace-file', join(first.workspace, 'sample.md')]]);

    const map = await first.tool('industry_map', { industry: sector, chain: chain('S1'), web: false, renderSvg: true, depth: 'quick' });
    assert.equal(map.meta.updated, true);
    assert.equal(map.meta.nodes.length, 4);
    assert.equal(map.meta.edges.length, 3);
    assert.equal(map.meta.gaps.length, 3);
    assert.deepEqual(map.meta.bottlenecks, [{ id: 'm', name: '加工', kind: 'funnel' }]);
    assert.match(map.text, /新增源 1，移除源 0，未变化证据 0/);
    const chainBytes = await readFile(map.meta.chainPath, 'utf8');
    const svg = await readFile(map.meta.svgPath, 'utf8');
    assert.deepEqual(JSON.parse(chainBytes), chain('S1'));
    assert.match(svg, /原料 &lt;A&amp;B&gt;/);
    const memory = await json(path(first, 'research-state.json'));
    assert.equal(memory.depth, 'quick');
    assert.deepEqual(memory.sourceUrls, [join(first.workspace, 'sample.md')]);
    assert.equal(memory.artifactHashes[sector + '/chain.json'], sha(chainBytes));

    const cardResult = await scan(first);
    assert.equal(cardResult.meta.kind, 'company-scan');
    assert.equal(cardResult.meta.figureCount, 2);
    assert.equal(cardResult.meta.webSourceCount, 0);
    const cardFile = join(root(first), 'companies', company, 'card.json');
    const cardBytes = await readFile(cardFile, 'utf8'), card = JSON.parse(cardBytes);
    assert.deepEqual(card.sources, [{ path: join(first.workspace, 'sample.md'), sha256: sha(supplied), bytes: Buffer.byteLength(supplied), lines: 5 }]);
    assert.deepEqual(card.outline[0].headings, ['Maple synthetic company', 'Operations']);
    assert.deepEqual(card.figureCandidates.map(item => [item.line, item.text]), [[3, 'units: 12'], [4, 'revenue: 1200']]);
    assert.deepEqual(card.metrics, cardResult.meta.metrics);
    assert.equal(card.webSources, null);

    const report = await first.tool('industry_report', { industry: sector });
    assert.equal(report.meta.engine, 'builtin-fallback');
    assert.equal(report.meta.claims, 2);
    assert.equal(report.meta.evidence, 2);
    assert.equal(report.meta.sealHash, null);
    assert.equal(report.meta.verdictCounts, null);
    assert.deepEqual(report.meta.review, { mode: 'skipped', note: 'jobs unavailable' });
    assert.deepEqual(report.meta.perspectives, { mode: 'skipped', note: 'jobs unavailable' });
    const manifest = await json(report.meta.manifestFile);
    assert.deepEqual(manifest.evidence.map(item => [item.id, item.origin, item.sha256]), [
      ['E-chain', sector + '/chain.json', sha(chainBytes)],
      ['E-company-' + company, 'companies/' + company + '/card.json', sha(cardBytes)],
    ]);
    assert.ok(manifest.claims.every(claim => claim.status === 'unverified'));
    assert.deepEqual(manifest.sources.map(item => [item.ref, item.kind, item.origin, item.sha256]),
      [['S1', 'workspace-file', 'sample.md', sha(supplied)]]);
    assert.ok(manifest.gaps.some(gap => gap.includes('timeline.jsonl')));
    const reportBytes = await readFile(report.meta.reportFile, 'utf8');
    assert.match(reportBytes, /builtin-fallback/);
    assert.match(reportBytes, /C-chain-u1-0/);
    assert.match(reportBytes, /C-card-Maple-local-company-0/);
    await checkVersions(first, [sector + '/chain.json', sector + '/chain.svg', sector + '/sources.json',
      sector + '/research-state.json', 'companies/' + company + '/card.json', 'companies/' + company + '/card.md']);

    await first.close();
    const restored = await first.restart();
    assert.equal(await readFile(cardFile, 'utf8'), cardBytes);
    assert.equal(await readFile(path(restored, 'sources.json'), 'utf8'), JSON.stringify(registry, null, 2) + '\n');
    const reread = await restored.tool('industry_map', { industry: sector, web: false, renderSvg: true });
    assert.equal(reread.meta.updated, false);
    assert.deepEqual(reread.meta.nodes, map.meta.nodes);
    assert.match(reread.text, /新增源 0，移除源 0，未变化证据 1/);
    assert.equal(await readFile(map.meta.chainPath, 'utf8'), chainBytes);
    assert.equal(await readFile(map.meta.svgPath, 'utf8'), svg);
    assert.equal((await restored.tool('industry_source', sourceArgs)).meta.sourceRef, 'S1');
    assert.equal((await json(path(restored, 'sources.json'))).items.length, 1);
    const nextReport = await restored.tool('industry_report', { industry: sector });
    assert.notEqual(nextReport.meta.reportDir, report.meta.reportDir);
    assert.deepEqual((await json(nextReport.meta.manifestFile)).claims, manifest.claims);
    assert.equal(await readFile(report.meta.reportFile, 'utf8'), reportBytes);
    assert.equal((await readdir(path(restored, 'reports'))).length, 2);

    // The original plugin verifies generated artifacts against its durable ledger.
    const ledgerBefore = await readFile(join(root(restored), 'versions.jsonl'), 'utf8');
    await writeFile(map.meta.chainPath, chainBytes.replace('"value": 12', '"value": 999'));
    await assert.rejects(restored.tool('industry_map', { industry: sector, web: false }), /failed version verification/);
    await assert.rejects(restored.tool('industry_report', { industry: sector }), /failed version verification/);
    assert.equal(await readFile(join(root(restored), 'versions.jsonl'), 'utf8'), ledgerBefore);
    assert.equal((await readdir(path(restored, 'reports'))).length, 2);
    await writeFile(map.meta.chainPath, chainBytes);
    assert.equal((await restored.tool('industry_map', { industry: sector, web: false })).meta.updated, false);
    await appendFile(join(root(restored), 'versions.jsonl'), '{torn-fixture\n');
    await assert.rejects(restored.tool('industry_map', { industry: sector, web: false }), /versions ledger.*corrupt line/);
  });

test('market industry preserves provenance validation, batch isolation and web, jobs and document boundaries',
  { skip: !available(industry) }, async t => {
    const p = await open(t, industry, undefined, issues);
    await writeFile(join(p.workspace, 'sample.md'), supplied);
    for (const args of [
      { industry: sector },
      { industry: sector, file: 'sample.md', url: 'https://fixture.invalid/source' },
    ]) await assert.rejects(p.tool('industry_source', args), /exactly one of url or file/);
    await assert.rejects(p.tool('industry_source', { industry: sector, file: '../outside.md' }), /path escapes the session workspace/);
    await assert.rejects(p.tool('industry_map', { industry: '../outside', web: false }), /single path segment/);
    const unregistered = chain('S99');
    await assert.rejects(p.tool('industry_map', { industry: sector, chain: unregistered, web: false }), /not registered in sources.json/);
    assert.equal(existsSync(path(p, 'chain.json')), false);
    await p.tool('industry_map', { industry: sector, seed: 'Synthetic analyst note with 12 units', web: false });
    assert.equal((await json(path(p, 'sources.json'))).items[0].kind, 'model-note');
    await assert.rejects(p.tool('industry_map', { industry: sector, chain: chain('S1'), web: false }), /model-authored note/);
    assert.equal(existsSync(path(p, 'chain.json')), false);

    // Real text scanning accepts local files; the fixed package does not parse PDF
    // or convert Office files without its optional ctx.officeKit capability.
    await writeFile(join(p.workspace, 'sample.pdf'), '%PDF synthetic fixture');
    await writeFile(join(p.workspace, 'sample.docx'), 'synthetic Office fixture');
    const rejected = await p.tool('company_scan', {
      name: 'Unsupported-files', dataFiles: ['sample.pdf', 'sample.docx', 'missing.txt'], web: false,
    });
    assert.equal(rejected.meta.figureCount, 0);
    assert.match(rejected.text, /未采纳文件 3 份/);
    assert.match(rejected.text, /unsupported data-file extension/);
    assert.match(rejected.text, /requires ctx.officeKit/);
    assert.match(rejected.text, /ENOENT/);
    await assert.rejects(p.tool('company_scan', { name: 'Outside-file', dataFiles: ['../outside.md'], web: false }), /path escapes the session workspace/);
    assert.equal(existsSync(join(root(p), 'companies', 'Outside-file')), false);
    const batch = await p.tool('company_scan', { parallel: true, companies: [
      { name: company, dataFiles: ['sample.md'], web: false },
      { name: 'Invalid-status', status: 'public', web: false },
    ] });
    assert.equal(batch.meta.kind, 'company-scan-batch');
    assert.equal(batch.meta.mode, 'sequential');
    assert.deepEqual(batch.meta.results.map(result => result.name), [company]);
    assert.equal(batch.meta.failures[0].name, 'Invalid-status');
    assert.match(batch.meta.failures[0].reason, /no statusAsOf/);
    assert.match(batch.meta.degraded, /ctx.jobs/);
    assert.equal(existsSync(join(root(p), 'companies', 'Invalid-status')), false);

    await assert.rejects(p.tool('industry_track', { industry: sector, urls: ['https://fixture.invalid/policy'] }), /requires the ctx.web capability/);
    await assert.rejects(p.tool('industry_source', { industry: sector, url: 'https://fixture.invalid/source' }), /requires the ctx.web capability/);
    await assert.rejects(p.tool('industry_report', { industry: sector, draft: {
      title: 'Synthetic report', sections: [{ heading: 'Summary', paragraphs: [{ text: 'Supplied observation', claimIds: ['C1'] }] }],
      claims: [{ id: 'C1', text: 'Supplied observation', evidenceIds: ['E-missing'] }],
    } }), /unknown evidence.*E-missing/);
    assert.equal(existsSync(path(p, 'reports')), false);
    // These failures leave the registered note intact rather than fabricating sources.
    assert.deepEqual((await json(path(p, 'sources.json'))).items.map(item => [item.ref, item.kind]), [['S1', 'model-note']]);
  });
