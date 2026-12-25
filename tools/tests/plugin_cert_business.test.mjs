import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, preload, sha256 } from './plugin_business_helpers.mjs';

const cert = ['dsh-cert-mcp-0.2.24.tgz',
  'sha512-SON5xYSukBNtDv5Cwio8KJ34RwQXFk3TlMTWpsnJLoHxGUJMdYGotuXCwsmQSzl6tY++Xq8cBne6EwZNeKsIoA=='];
const report = { package: cert, originals: {}, starts: [], transcript: [], verified: false,
  originalFilesUnchanged: false };

test.after(async () => {
  const directory = process.env.MAPLE_CERT_EVIDENCE_DIR;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'business.json'), JSON.stringify(report, null, 2) + '\n');
});

test('cert original registered tools read embedded records, missing keys, coverage and spec across an offline restart',
  { skip: !available(cert), timeout: 30_000 }, async t => {
    let snapshot, spec;
    const first = await open(t, cert, async pkg => {
      report.originals = await originalHashes(pkg);
      assert.ok(Object.keys(report.originals).length > 0);
      snapshot = JSON.parse(await readFile(join(pkg, 'data/attestations.json'), 'utf8'));
      assert.equal(snapshot.entries.length, 1);
      assert.equal(snapshot.generatedAt, '2026-12-15');
      const server = await readFile(join(pkg, 'src/server.js'), 'utf8');
      spec = server.match(/const SPEC = `([\s\S]*?)`/)[1];
      assert.match(server, /const res = await fetch\(REGISTRY_URL,/);
      assert.match(server, /catch \{\s*\/\/ keep the embedded snapshot; the registry repo may be unreachable/);
      const offline = await readFile(preload, 'utf8');
      assert.ok(offline.includes("lock(globalThis, 'fetch', () => fail('fetch'))"));
      report.offlineFallback = {
        preloadSha256: sha256(offline), sourceSha256: report.originals['src/server.js'],
        mechanism: 'Unchanged offline preload throws synchronously at fetch; original loadRegistry catch retains the embedded snapshot.',
        realNetworkUsed: false, customFetchStubUsed: false, originalFallbackBranchPreserved: true,
      };
    });
    let active = first;
    const request = async (op, params = {}) => {
      try {
        const result = await active.request(op, params);
        report.transcript.push({ start: report.starts.length, op, params, result });
        return result;
      } catch (error) {
        report.transcript.push({ start: report.starts.length, op, params, error: error.message });
        throw error;
      }
    };
    const tool = async (name, args = {}) => {
      const reply = await request('tool', { name, arguments: args, sessionId: 'offline-business' });
      assert.equal(reply.isError, undefined, reply.text);
      assert.equal(typeof reply.text, 'string');
      return reply.text;
    };
    const expectedTools = ['get_certification', 'list_certified', 'certification_spec'];
    const [owner, repo] = snapshot.entries[0].repo.split('/');
    const missing = { owner: 'MAPLE_CERT_FIXTURE', repo: 'absent-from-original-snapshot' };
    assert.equal(snapshot.entries.some(row => row.repo.toLowerCase() ===
      `${missing.owner}/${missing.repo}`.toLowerCase()), false);
    const verify = async () => {
      report.starts.push(active.init);
      assert.deepEqual(active.init.issues, []);
      assert.deepEqual(active.init.tools.map(row => row.function.name), expectedTools);
      const lookup = active.init.tools.find(row => row.function.name === 'get_certification').function.parameters;
      assert.deepEqual(lookup.required, ['owner', 'repo']);
      assert.deepEqual(JSON.parse(await tool('get_certification', { owner, repo })), snapshot.entries[0]);
      assert.deepEqual(JSON.parse(await tool('get_certification', {
        owner: owner.toUpperCase(), repo: repo.toUpperCase(),
      })), snapshot.entries[0]);
      assert.equal(await tool('get_certification', missing),
        `No certification record for ${missing.owner}/${missing.repo} in registry snapshot ${snapshot.generatedAt}.`);
      const list = JSON.parse(await tool('list_certified'));
      assert.deepEqual(list, {
        specVersion: snapshot.specVersion, generatedAt: snapshot.generatedAt,
        count: snapshot.entries.length,
        coverage: {
          certified: snapshot.entries.length,
          subset: 'certified subset of the DSH plugin ecosystem',
          scope: 'the registry lists only repos that were evaluated AND certified/recorded; it is not a census of published DSH plugins',
          representative: 'single-entry subsets carry no statistical meaning: a grade here describes that one repository and rankable comparison across plugins is only possible once the registry holds many',
          registry: 'https://raw.githubusercontent.com/PerryLink/dsh-plugin-certification/main/data/attestations.json',
          generatedAt: snapshot.generatedAt,
        },
        entries: snapshot.entries.map(({ repo, grade, snapshot }) => ({ repo, grade, snapshot })),
      });
      assert.equal(await tool('certification_spec'), spec);
      for (const dimension of ['manifest', 'buildHygiene', 'supplyChain', 'releaseIntegrity', 'installSmoke'])
        assert.ok(spec.includes(dimension));
      assert.match(spec, /Security veto/);
      assert.equal(await tool('certification_spec'), spec);
      assert.deepEqual((await request('status')).issues, []);
      for (const [file, digest] of Object.entries(report.originals))
        assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    };
    await verify();
    await active.close();
    active = await first.restart();
    await verify();
    assert.deepEqual(report.starts[1], report.starts[0]);
    await active.close();
    for (const [file, digest] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    report.originalFilesUnchanged = true;
    report.originalFileCount = Object.keys(report.originals).length;
    report.result = { registeredOriginalTools: expectedTools, exactSnapshotRecord: true,
      caseInsensitiveHit: true, missingRecordDoesNotInventGrade: true, exactCoverageDisclosure: true,
      exactOriginalSpec: true, restartIdentical: true, permissionGuardUnchanged: true };
    report.verified = true;
  });
