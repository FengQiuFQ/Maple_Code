import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstat, mkdir, readFile, readdir, realpath, stat, writeFile } from 'node:fs/promises';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open, stageLocked } from './plugin_business_helpers.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const suite = ['dsh-finops-suite-0.2.8.tgz',
  'sha512-KvbrDgW3oFIZBtywOHsKc2pEhv8MXGGfCf1W7FJv2VdDrvSR2cAX9D0J8Ic89ukSiqGGihFehrZMRsSr4NH2yg=='];
// Fixed member archives from round39/suites/offline-pins.json, not the newer standalone SKUs.
const members = [
  { name: 'dsh-einvoice', version: '0.3.2', archive: 'work/plugin-dev/vendor23/dsh-einvoice-0.3.2.tgz',
    sri: 'sha512-N+OgqiC5ZXtxpzEyQGTJNQ9U1iI/eCRxyfXOOzy/X7KZcOm9kWYXoVHzTdG5j20CUojM0o4c0TEsy0h0yNg5Mw==',
    tools: ['invoice_ingest', 'invoice_parse', 'invoice_query', 'invoice_dedup', 'invoice_review_queue',
      'invoice_record_receipt', 'invoice_redlink', 'invoice_archive', 'invoice_check', 'invoice_restore',
      'invoice_verify', 'invoice_receipt', 'invoice_tax_id_check', 'invoice_code_check'] },
  { name: 'dsh-bankrec', version: '0.2.2', archive: 'work/plugin-dev/vendor23/dsh-bankrec-0.2.2.tgz',
    sri: 'sha512-GIlRsvRfrTIVP5vOsCxFrr533f+B41snYGWKkS5hhUg/gqRqB3WEI9HgTG6i8yhgxdLcYHttmb26gwAzxNALGg==',
    tools: ['bankrec_ingest', 'bankrec_match', 'bankrec_ingest_camt', 'bankrec_export', 'bankrec_ingest_mt940',
      'bankrec_reconcile_camt', 'bankrec_iban_check', 'bankrec_ingest_camt054', 'bankrec_camt056_list'] },
  { name: 'dsh-ap-three-way', version: '0.2.3', archive: 'work/plugin-dev/vendor23/dsh-ap-three-way-0.2.3.tgz',
    sri: 'sha512-3mG/n4dIej3/ZD+SQuNNawiUdM4cLFyQd6MqtaIIo8QBrjrpzaCSQTuQn6YvazGHqC/7EmcMDPG3F0KtoScAyg==',
    tools: ['ap_import', 'ap_import_invoice_xml', 'ap_match', 'ap_export', 'ap_tolerance_match', 'ap_duplicate_check'] },
  { name: 'dsh-travel-recon', version: '0.2.2', archive: 'work/plugin-dev/vendor23/dsh-travel-recon-0.2.2.tgz',
    sri: 'sha512-bMnF2ybIpVLDjSWIPnMuGc4QUF/wh1vmSpdGR5faLH+8/45A2T6SkQvkgRkq3dsvAKCkHZtQPBznxhksolv7jA==',
    tools: ['travel_ingest', 'travel_match', 'travel_export', 'travel_policy_check', 'travel_duplicate_check',
      'travel_reuse_check', 'travel_daily_limit_check'] },
];
const names = members.flatMap(member => member.tools).sort();
const expectedDeniedImports = Array(3).fill('worker_threads');
const hash = value => createHash('sha256').update(value).digest('hex');

async function fingerprints(directory, prefix = '') {
  const files = {};
  for (const entry of await readdir(join(directory, prefix), { withFileTypes: true })) {
    if (entry.name === 'node_modules') continue;
    const file = prefix ? prefix + '/' + entry.name : entry.name;
    if (entry.isDirectory()) Object.assign(files, await fingerprints(directory, file));
    else {
      assert.equal(entry.isFile(), true, file);
      files[file] = { sha256: hash(await readFile(join(directory, file))),
        mtimeMs: (await stat(join(directory, file))).mtimeMs };
    }
  }
  return files;
}

async function fixture(t) {
  const report = { package: suite, members, scope: 'synthetic-local-business-only',
    expectedDeniedImportsPerStart: expectedDeniedImports, transcript: [], snapshots: [], passed: false };
  t.after(async () => {
    if (!process.env.MAPLE_FINOPS_EVIDENCE_DIR) return;
    await mkdir(process.env.MAPLE_FINOPS_EVIDENCE_DIR, { recursive: true });
    await writeFile(join(process.env.MAPLE_FINOPS_EVIDENCE_DIR, 'report.json'), JSON.stringify(report, null, 2) + '\n');
  });
  let originals;
  const p = await open(t, suite, async pkg => {
    originals = await fingerprints(pkg);
    for (const member of members) {
      assert.equal('sha512-' + createHash('sha512').update(await readFile(join(root, member.archive))).digest('base64'), member.sri);
    }
    report.dependencies = stageLocked(pkg);
    assert.deepEqual(report.dependencies.roots, Object.fromEntries(members.map(member => [member.name, member.version])));
    for (const member of members) {
      const directory = join(pkg, 'node_modules', member.name);
      const manifest = JSON.parse(await readFile(join(directory, 'package.json'), 'utf8'));
      assert.equal(manifest.name, member.name);
      assert.equal(manifest.version, member.version);
      for (const [file, value] of Object.entries(await fingerprints(directory)))
        originals['node_modules/' + member.name + '/' + file] = value;
    }
  }, [], { offlineImports: true, expectedDeniedImports });
  let active = p;
  report.originals = originals;
  report.transcript.push({ op: 'init', result: p.init });
  const tool = async (name, args = {}) => {
    const params = { name, arguments: args, sessionId: 'round39-finops-business' };
    try {
      const result = await active.request('tool', params);
      report.transcript.push({ op: 'tool', params, result });
      return result;
    } catch (error) {
      report.transcript.push({ op: 'tool', params, error: error.message });
      throw error;
    }
  };
  return { ...p, report, tool,
    input: (member, file) => readFile(join(p.pkg, 'node_modules', member, 'samples', 'quickstart', 'input', file), 'utf8'),
    golden: member => readFile(join(p.pkg, 'node_modules', member, 'samples', 'quickstart', 'expected', 'result.json'), 'utf8').then(JSON.parse),
    async snapshot(label) {
      const file = join(p.pkg, '.maple-data', 'domains', 'bankrec.json');
      const resolved = await realpath(file);
      assert.equal(relative(await realpath(p.pkg), resolved), join('.maple-data', 'domains', 'bankrec.json'));
      assert.equal((await lstat(file)).isSymbolicLink(), false);
      const state = JSON.parse(await readFile(file, 'utf8'));
      report.snapshots.push({ label, packageRelativePath: relative(p.pkg, file), state });
      return state;
    },
    async restart() {
      await active.close();
      active = await active.restart();
      assert.deepEqual(active.init.tools.map(tool => tool.function.name).sort(), names);
      report.transcript.push({ op: 'restart', result: active.init });
    },
    async unchanged() {
      for (const [file, expected] of Object.entries(originals)) {
        assert.equal(hash(await readFile(join(p.pkg, file))), expected.sha256, file);
        assert.equal((await stat(join(p.pkg, file))).mtimeMs, expected.mtimeMs, file);
      }
      report.originalFilesUnchanged = true;
    },
    close: () => active.close(),
  };
}

test('market FinOps suite mounts its four exact members, reconciles shipped synthetic CSV and restores private records after restart',
  { skip: !available(suite) }, async t => {
    const p = await fixture(t);
    assert.deepEqual(p.init.tools.map(tool => tool.function.name).sort(), names);
    assert.equal(names.length, 36);
    const bank = await p.input('dsh-bankrec', 'bank.csv'), gl = await p.input('dsh-bankrec', 'gl.csv');
    const expected = await p.golden('dsh-bankrec');
    assert.equal(hash(bank), expected.input_sha256['bank.csv']);
    assert.equal(hash(gl), expected.input_sha256['gl.csv']);
    const scope = { account_id: expected.account_id, period: expected.period };
    const input = { ...scope, bank_csv: bank, gl_csv: gl };
    assert.equal((await p.tool('bankrec_ingest', input)).text, 'ingest bank=6 gl=6 skipped=0');
    assert.equal((await p.tool('bankrec_match', scope)).text, 'matched 5');
    const stored = await p.snapshot('matched-original-sample');
    const transactions = Object.values(stored.tables.transactions), matches = Object.values(stored.tables.matches);
    assert.equal(transactions.length, 12);
    assert.equal(matches.length, expected.matched);
    assert.equal(transactions.filter(row => row.evidence_sha256 === hash(bank)).length, 6);
    assert.equal(transactions.filter(row => row.evidence_sha256 === hash(gl)).length, 6);
    const byId = stored.tables.transactions;
    const matchedBank = new Set(matches.map(row => row.bank_id)), matchedGl = new Set(matches.map(row => row.gl_id));
    assert.deepEqual(transactions.filter(row => row.side === 'bank' && !matchedBank.has(row.txn_id)).map(row => row.reference).sort(), expected.unmatched_bank);
    assert.deepEqual(transactions.filter(row => row.side === 'gl' && !matchedGl.has(row.txn_id)).map(row => row.reference).sort(), expected.unmatched_gl);
    for (const match of matches) {
      assert.equal(byId[match.bank_id].amount_cents, byId[match.gl_id].amount_cents);
      assert.ok(Math.abs(match.date_delta) <= 3);
    }
    await assert.rejects(p.tool('bankrec_ingest', { ...input, period: 'invalid-fixture-period' }), /E_BR_CSV_INVALID/);
    assert.deepEqual(await p.snapshot('invalid-period-preserves-state'), stored);

    assert.equal((await p.tool('invoice_query')).text, 'invoice pool: 0 matched, 0 on this page');
    const duplicates = await p.input('dsh-ap-three-way', 'invoices-duplicate.csv');
    const apExpected = await p.golden('dsh-ap-three-way');
    assert.equal(hash(duplicates), apExpected.input_sha256['invoices-duplicate.csv']);
    assert.equal((await p.tool('ap_duplicate_check', { invoices_csv: duplicates })).text, 'duplicates=1');
    const invoices = await p.input('dsh-travel-recon', 'invoices.csv'), cards = await p.input('dsh-travel-recon', 'cards.csv');
    const travelExpected = await p.golden('dsh-travel-recon');
    assert.equal(hash(invoices), travelExpected.input_sha256['invoices.csv']);
    assert.equal(hash(cards), travelExpected.input_sha256['cards.csv']);
    assert.equal((await p.tool('travel_reuse_check', { invoices_csv: invoices, cards_csv: cards })).text, 'reuse invoices=0 cards=0');
    assert.deepEqual(await p.snapshot('other-members-preserve-bankrec'), stored);
    await p.restart();
    assert.deepEqual(await p.snapshot('restored-after-restart'), stored);
    assert.equal((await p.tool('bankrec_ingest', input)).text, 'ingest bank=6 gl=6 skipped=12');
    assert.deepEqual(await p.snapshot('reimport-is-idempotent'), stored);
    assert.equal((await p.tool('bankrec_match', scope)).text, 'matched 5');
    const rematched = await p.snapshot('rematched-after-restart');
    assert.deepEqual(rematched.tables.transactions, stored.tables.transactions);
    assert.deepEqual(Object.keys(rematched.tables.matches).sort(), Object.keys(stored.tables.matches).sort());
    assert.equal((await p.tool('invoice_query')).text, 'invoice pool: 0 matched, 0 on this page');
    await p.close();
    await p.unchanged();
    p.report.sandboxCloseChecksPassed = true;
    p.report.passed = true;
  });
