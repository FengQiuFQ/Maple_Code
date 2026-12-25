import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

// The suite archive is fixed by docs/DSH_PLUGIN_MATRIX.csv; members use the
// production dependency catalog and fixed local vendor archives.
const suite = ['dsh-contract-suite-0.1.13.tgz',
  'sha512-xgWdUvt2sgCcuQkMeT83yn5cB4dn/ComVJx2tzN+2EqqrEulhQ5CEWvCyPGVt+FHs9QymHsnFvXTJoKhCPKc1A=='];
const members = [
  ['dsh-legal-intake', '0.2.2', 'sha512-4IWIa6ngQC+/4jzBITLu1eH+XfLrT2ruiKoW0IBwaZJKg6wswQ2ZzlsCEh2V3RWQBvOXIocuGvZWU1XoGmiqnw=='],
  ['dsh-legal-clause', '0.2.3', 'sha512-DweEyymsgBeZjJ1t5xc+0WFZbeet6SxVEYkcxKdTnlzskRo5SZ0sC+giScJvvO4tXH/avg19bbXtB14Wrh57EQ=='],
];
const tools = ['legal_intake', 'legal_export_ledger', 'legal_intake_doctor', 'legal_conflict_check',
  'legal_playbook', 'legal_playbook_register', 'legal_clause_tree', 'legal_playbook_check',
  'legal_export_tree', 'legal_clause_integrity', 'legal_coverage_check'];
const root = fileURLToPath(new URL('../../', import.meta.url));
const catalogPath = join(root, 'app/src/main/assets/plugin_dependencies.json');
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

async function fileHashes(directory, prefix = '') {
  const entries = await readdir(join(directory, prefix), { withFileTypes: true });
  const groups = await Promise.all(entries.filter(entry => entry.name !== 'node_modules').map(async entry => {
    const path = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) return fileHashes(directory, path);
    assert.equal(entry.isFile(), true, path);
    return [[path, hash(await readFile(join(directory, path)))]];
  }));
  return groups.flat().sort(([a], [b]) => a.localeCompare(b));
}

async function fixture(t, name) {
  const catalog = await readFile(catalogPath);
  const memberPins = [];
  for (const [name, version, sri] of members) {
    const matches = JSON.parse(catalog).filter(pin => pin.name === name && pin.version === version);
    assert.equal(matches.length, 1, name);
    const pin = { ...matches[0], archive: `work/plugin-dev/vendor23/${name}-${version}.tgz` };
    assert.equal(pin.sri, sri);
    assert.equal('sha512-' + createHash('sha512').update(await readFile(join(root, pin.archive))).digest('base64'), sri);
    memberPins.push(pin);
  }
  const originals = {};
  const transcript = [];
  let staged, originalFilesUnchanged = false, catalogUnchanged = false;
  const p = await open(t, suite, async pkg => {
    const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
    assert.equal(manifest.name, 'dsh-contract-suite');
    assert.equal(manifest.version, '0.1.13');
    assert.deepEqual(manifest.dependencies, Object.fromEntries(members.map(([name, version]) => [name, version])));
    Object.assign(originals, Object.fromEntries(await fileHashes(pkg)));
    staged = stageLocked(pkg);
    assert.deepEqual(staged.roots, manifest.dependencies);
    for (const pin of memberPins) {
      const prefix = 'node_modules/' + pin.name;
      const member = JSON.parse(await readFile(join(pkg, prefix, 'package.json'), 'utf8'));
      assert.equal(member.name, pin.name);
      assert.equal(member.version, pin.version);
      assert.deepEqual(member.dependencies, pin.dependencies);
      for (const [file, sha256] of await fileHashes(join(pkg, prefix))) originals[prefix + '/' + file] = sha256;
    }
  }, [], { offlineImports: true });
  let active = p;
  const assertTools = init => assert.deepEqual(init.tools.map(tool => tool.function.name).sort(), [...tools].sort());
  assertTools(p.init);
  transcript.push({ op: 'init', result: p.init });
  t.after(async () => {
    if (!process.env.MAPLE_CONTRACT_EVIDENCE_DIR) return;
    await mkdir(process.env.MAPLE_CONTRACT_EVIDENCE_DIR, { recursive: true });
    await writeFile(join(process.env.MAPLE_CONTRACT_EVIDENCE_DIR, name + '.json'), JSON.stringify({
      suite, memberPins, staged, originalFilesUnchanged, originalFileCount: Object.keys(originals).length,
      sha256: originals, dependencyCatalog: { pins: JSON.parse(catalog).length, sha256: hash(catalog), unchanged: catalogUnchanged },
      transcript,
    }, null, 2) + '\n');
  });
  return {
    ...p,
    sample: (member, path) => readFile(join(p.pkg, 'node_modules', member, 'samples/quickstart', path), 'utf8'),
    async tool(name, args = {}) {
      const params = { name, arguments: args, sessionId: 'round39-contract-business' };
      try {
        const result = await active.request('tool', params);
        transcript.push({ op: 'tool', params: structuredClone(params), result });
        return result;
      } catch (error) {
        transcript.push({ op: 'tool', params: structuredClone(params), error: error.message });
        throw error;
      }
    },
    async saved(domain) {
      const path = '.maple-data/domains/' + domain + '.json';
      const bytes = await readFile(join(p.pkg, path));
      const record = JSON.parse(bytes);
      transcript.push({ op: 'private-storage', path, sha256: hash(bytes), record });
      return record;
    },
    async restart() {
      await active.close();
      active = await active.restart();
      assert.deepEqual(active.init.issues, []);
      assertTools(active.init);
      transcript.push({ op: 'restart', result: active.init });
    },
    async unchanged() {
      for (const [file, sha256] of Object.entries(originals)) assert.equal(hash(await readFile(join(p.pkg, file))), sha256, file);
      assert.equal(hash(await readFile(catalogPath)), hash(catalog));
      originalFilesUnchanged = true;
      catalogUnchanged = true;
    },
  };
}

test('market contract suite intakes its original synthetic mail batch and preserves deduplication across a real host restart',
  { skip: !available(suite), timeout: 30_000 }, async t => {
    const p = await fixture(t, 'intake-restart');
    const expected = JSON.parse(await p.sample('dsh-legal-intake', 'expected/result.json'));
    const attachments = JSON.parse(await p.sample('dsh-legal-intake', 'input/attachments.json'));
    const messages = [];
    for (const file of ['synthetic-msa-request.eml', 'synthetic-nda-request.eml', 'synthetic-nda-resent.eml']) {
      messages.push({ eml_text: await p.sample('dsh-legal-intake', 'input/' + file), attachments: attachments.messages[file] });
    }
    assert.equal(expected.synthetic, true);
    assert.deepEqual(await p.tool('legal_intake_doctor', { messages }),
      { text: `doctor messages=${expected.messages_read} issues=${expected.doctor_issue_codes.length}` });
    await assert.rejects(p.tool('legal_intake', { messages: [{ eml_text: 'Subject: Round 39 synthetic invalid mail\n\nMissing From header.' }] }), /E_LEGAL_EML_INVALID/);
    assert.deepEqual(await p.tool('legal_intake', { messages }),
      { text: `intake ${expected.new_requests} new / ${expected.duplicates} dup` });
    const saved = await p.saved('legal');
    const rows = Object.values(saved.tables.requests);
    assert.deepEqual(rows.map(row => row.request_id).sort(), [...expected.request_ids].sort());
    assert.deepEqual(rows.reduce((types, row) => ({ ...types, [row.request_type]: (types[row.request_type] ?? 0) + 1 }), {}), expected.request_types);
    assert.ok(rows.every(row => row.status === 'new'));
    assert.deepEqual(await p.tool('legal_intake', { messages }), { text: `intake 0 new / ${expected.messages_read} dup` });
    await p.restart();
    assert.deepEqual(await p.saved('legal'), saved);
    assert.deepEqual(await p.tool('legal_intake', { messages }), { text: `intake 0 new / ${expected.messages_read} dup` });
    assert.deepEqual(await p.saved('legal'), saved);
    await p.unchanged();
  });

test('market contract suite parses its original synthetic NDA and restores the clause tree and coverage on a real host restart',
  { skip: !available(suite), timeout: 30_000 }, async t => {
    const p = await fixture(t, 'clause-restart');
    const expected = JSON.parse(await p.sample('dsh-legal-clause', 'expected/result.json'));
    const text = await p.sample('dsh-legal-clause', 'input/synthetic-nda-2026.txt');
    const contract_id = expected.contract_id;
    await assert.rejects(p.tool('legal_playbook_check', { contract_id }), /E_CLAUSE_TREE_NOT_FOUND/);
    assert.deepEqual(await p.tool('legal_playbook'), { text: 'playbook 12' });
    await assert.rejects(p.tool('legal_clause_tree', { contract_text: ' \n\t', contract_id }), /E_CLAUSE_EMPTY/);
    assert.deepEqual(await p.tool('legal_clause_tree', { contract_text: text, contract_id }),
      { text: `tree ${expected.clauses} clauses unresolved=${expected.unresolved}` });
    const check = { text: `playbook coverage ${expected.coverage} missing=${expected.missing_keys.length}` };
    assert.deepEqual(await p.tool('legal_playbook_check', { contract_id }), check);
    assert.deepEqual(await p.tool('legal_coverage_check', { text }), { text: `coverage=${expected.coverage_pct}%` });
    assert.deepEqual(await p.tool('legal_clause_integrity', { text }),
      { text: `clauses=${expected.clauses} issues=${expected.integrity_issue_codes.length}` });
    const saved = await p.saved('legal_clause');
    const tree = saved.tables.contracts[contract_id];
    assert.equal(tree.clauses.length, expected.clauses);
    assert.equal(tree.unresolved, expected.unresolved);
    assert.deepEqual([...new Set(tree.clauses.map(clause => clause.clause_key))], expected.present_keys);
    assert.equal(Object.keys(saved.tables.contracts).length, 1);
    await p.restart();
    assert.deepEqual(await p.tool('legal_playbook_check', { contract_id }), check);
    assert.deepEqual(await p.saved('legal_clause'), saved);
    await p.unchanged();
  });
