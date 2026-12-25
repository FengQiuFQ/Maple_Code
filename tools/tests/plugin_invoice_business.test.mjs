import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, open, preload } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const invoice = ['dsh-einvoice-0.3.14.tgz',
  'sha512-NjKEfYdx5eZC2kkZ5GHr8DS4Z8oshp0KS7/38v2rJtiWK7lqzg5gVOwZZfcvl9TQuDJd+LR98zjpw9AwJ8feZw=='];
const sha = value => createHash('sha256').update(value).digest('hex');
const buyer = 'TESTBUYER000000001', seller = 'TESTSELLER00000001';
const losslessError = tool => ({ message: `tool "${tool}" returned invalid output: value is not lossless JSON` });

function python(source, args = [], input) {
  const result = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-X', 'utf8', '-c', source, ...args],
    { cwd: here, input, encoding: 'utf8' });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

async function fixture(t) {
  // Verify the matrix before the original package is ever imported; stage only locked archives.
  python(`
import csv,sys
from pathlib import Path
import plugin_market_audit as a
root=Path(sys.argv[1]); archive=root/'work/dsh-go-audit-233/packages'/sys.argv[2]
with (root/'docs/DSH_PLUGIN_MATRIX.csv').open(encoding='utf-8-sig',newline='') as stream:
    row=next(row for row in csv.DictReader(stream) if row['包名']=='dsh-einvoice')
assert row['精确版本']=='0.3.14'
assert row['SHA512-SRI']==sys.argv[3]=='sha512-'+a.digest(archive,'sha512','base64')
a.archive_members(archive)
print('true')
`, [root, ...invoice]);
  let originals;
  const p = await open(t, invoice, pkg => {
    const prepared = python(`
import json,sys,tarfile
from pathlib import Path
import plugin_market_audit as a
directory=Path(sys.argv[1]); archive=Path(sys.argv[2])
with tarfile.open(archive,'r:gz') as tar:
    originals=[(member.name.removeprefix('package/'),a.digest(directory/member.name.removeprefix('package/')))
               for member in tar if member.isfile()]
manifest=a.read_json(directory/'package.json'); closure={}
assert manifest['name']=='dsh-einvoice' and manifest['version']=='0.3.14'
roots=a.stage_dependencies(directory,manifest['dependencies'],a.locked_dependencies(),closure)
print(json.dumps({'roots':roots,'closure':closure,'originals':originals}))
`, [pkg, join(root, 'work/dsh-go-audit-233/packages', invoice[0])]);
    assert.deepEqual(prepared.roots, { 'fast-xml-parser': '5.11.2', fflate: '0.8.3', zod: '4.6.6' });
    assert.equal(prepared.closure['node_modules/fast-xml-parser/node_modules/xml-naming'], '0.3.0');
    assert.equal(prepared.closure['node_modules/fast-xml-parser/node_modules/fast-xml-builder/node_modules/xml-naming'], '0.1.0');
    originals = prepared.originals;
    const preflight = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + preload,
      '--import', pathToFileURL(preload).href, '--input-type=module', '--eval',
      `import assert from 'node:assert/strict';
       await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
       assert.throws(() => fetch('https://invalid.example/'), /Offline plugin test blocked/);
       assert.equal(process.permission.has('child'), false);
       assert.equal(process.permission.has('worker'), false);
       assert.equal(process.permission.has('addons'), false);`],
    { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8' });
    assert.equal(preflight.status, 0, preflight.stderr);
  });
  assert.deepEqual(p.init.tools.map(tool => tool.function.name).sort(), [
    'invoice_archive', 'invoice_check', 'invoice_code_check', 'invoice_dedup', 'invoice_ingest',
    'invoice_parse', 'invoice_query', 'invoice_receipt', 'invoice_record_receipt', 'invoice_redlink',
    'invoice_restore', 'invoice_review_queue', 'invoice_tax_id_check', 'invoice_verify',
  ]);
  return { ...p, assertOriginals: async () => {
    for (const [file, digest] of originals) assert.equal(sha(await readFile(join(p.pkg, file))), digest, file);
  } };
}

function xml({ number = '000031000000000001', date = '20260801', amount = '1,000.01',
  tax = '60.00', total = '1060.01', price = '500.005' } = {}) {
  return `<Invoice><InvoiceNo>${number}</InvoiceNo><InvoiceIssueDate>${date}</InvoiceIssueDate>
<Buyer><Name>Synthetic Buyer</Name><TaxID> ${buyer.toLowerCase()} </TaxID></Buyer>
<Seller><Name>Synthetic Seller</Name><TaxID>${seller}</TaxID></Seller>
<Items><Item><Description>Synthetic service</Description><Quantity>0002</Quantity><UnitPrice>${price}</UnitPrice>
<Amount>${amount}</Amount><TaxRate>6%</TaxRate><TaxAmount>${tax}</TaxAmount></Item></Items>
<Amount>${amount}</Amount><TaxAmount>${tax}</TaxAmount><TotalAmount>${total}</TotalAmount>
<FixtureTag>000031</FixtureTag></Invoice>`;
}

function oldXml() {
  return `<eInvoice><InvoiceNo>000031000000000001</InvoiceNo><IssueDate>2026年8月1日</IssueDate>
<Buyer><BuyerName>Synthetic Buyer</BuyerName><BuyerTaxID>${buyer}</BuyerTaxID></Buyer>
<Seller><SellerName>Synthetic Seller</SellerName><SellerTaxID>${seller}</SellerTaxID></Seller>
<TaxExclusiveTotalAmount>1000.01</TaxExclusiveTotalAmount><TaxTotalAmount>60.00</TaxTotalAmount>
<TaxInclusiveTotalAmount>1060.01</TaxInclusiveTotalAmount><GoodsInfos><GoodsInfo><Item>Synthetic OFD</Item>
<Quantity>2</Quantity><Price>500.005</Price><Amount>1000.01</Amount><TaxScheme>6%</TaxScheme><TaxAmount>60.00</TaxAmount></GoodsInfo></GoodsInfos></eInvoice>`;
}

function zip(file, entries) {
  python(`
import base64,json,sys,zipfile
with zipfile.ZipFile(sys.argv[1],'w',compression=zipfile.ZIP_DEFLATED) as archive:
    for name,value in json.load(sys.stdin).items(): archive.writestr(name,base64.b64decode(value))
print('true')
`, [file], JSON.stringify(Object.fromEntries(Object.entries(entries).map(([name, bytes]) =>
    [name, Buffer.from(bytes).toString('base64')]))));
}

function unzip(file) {
  return Object.fromEntries(Object.entries(python(`
import base64,json,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as archive:
    print(json.dumps({name:base64.b64encode(archive.read(name)).decode() for name in archive.namelist()}))
`, [file])).map(([name, bytes]) => [name, Buffer.from(bytes, 'base64')]));
}

async function ingest(p, name, bytes, entity = 'MAIN') {
  const file = join(p.pkg, name);
  if (bytes !== undefined) await writeFile(file, bytes);
  const result = await p.tool('invoice_ingest', { source: { kind: 'file', path: file, sha256: sha(await readFile(file)).toUpperCase() },
    entity_id: entity });
  const id = /ingested ([0-9A-HJKMNP-TV-Z]{26}) /.exec(result.text)?.[1];
  assert.ok(id, result.text);
  return { id, file, text: result.text };
}

async function snapshot(p) {
  await p.close();
  return JSON.parse(await readFile(join(p.pkg, '.maple-data/domains/fin_invoice.json'), 'utf8')).tables.invoices;
}

test('market invoice parses synthetic XML and real OFD ZIPs, deduplicates across entities and restores the pool on restart',
  { skip: !available(invoice) }, async t => {
    const first = await fixture(t);
    let p = first;
    const source = xml();
    const primary = await ingest(p, 'synthetic-primary.xml', source);
    assert.match((await ingest(p, 'synthetic-copy.xml', source, 'SECOND')).text, /, existing\)/);
    await writeFile(primary.file, '<changed-input/>');
    assert.equal((await p.tool('invoice_parse', { doc_id: primary.id })).text,
      'parsed 000031000000000001 Synthetic Seller total=1060.01 CNY lines=1 unknown=1');
    const conflict = await ingest(p, 'synthetic-conflict.xml', xml({ total: '1060.02', amount: '1000.02' }));
    await assert.rejects(p.tool('invoice_parse', { doc_id: conflict.id }), /E_INV_DUP_CONFLICT/);
    const old = oldXml();
    const ofdFile = join(p.pkg, 'synthetic-old.ofd');
    zip(ofdFile, { 'OFD.xml': '<OFD/>', 'Doc_0/Attachs/original_invoice.xml': old });
    const ofd = await ingest(p, 'synthetic-old.ofd', undefined, 'SECOND');
    assert.equal((await p.tool('invoice_parse', { doc_id: ofd.id })).text,
      'parsed 000031000000000001 Synthetic Seller total=1060.01 CNY lines=1 unknown=0');
    const values = ['000031000000000003', '2026/8/2', 'Synthetic Buyer', buyer, 'Synthetic Seller', seller, '0.01', '0.00', '0.01'];
    const fields = ['InvoiceNo', 'IssueDate', 'BuyerName', 'BuyerTaxID', 'SellerName', 'SellerTaxID', 'TaxExclusiveTotalAmount', 'TaxTotalAmount', 'TaxInclusiveTotalAmount'];
    const tag = name => `<${name}><ObjectRef>${fields.indexOf(name) + 1}</ObjectRef></${name}>`;
    zip(join(p.pkg, 'synthetic-digital.ofd'), { 'OFD.xml': '<OFD/>',
      'Doc_0/Tags/CustomTag.xml': `<root>${tag('InvoiceNo')}${tag('IssueDate')}<Buyer>${tag('BuyerName')}${tag('BuyerTaxID')}</Buyer><Seller>${tag('SellerName')}${tag('SellerTaxID')}</Seller>${fields.slice(6).map(tag).join('')}</root>`,
      'Doc_0/Pages/Page_0/Content.xml': `<Page>${values.map((value, index) => `<TextObject ID="${index + 1}"><TextCode>${value}</TextCode></TextObject>`).join('')}</Page>` });
    const digital = await ingest(p, 'synthetic-digital.ofd', undefined, 'THIRD');
    assert.equal((await p.tool('invoice_parse', { doc_id: digital.id })).text,
      'parsed 000031000000000003 Synthetic Seller total=0.01 CNY lines=0 unknown=0');
    assert.equal((await p.tool('invoice_query', { filter: { period: '2026-08', lifecycle: 'parsed', q: 'sYnThEtIc SeLlEr' }, page: 0 })).text,
      'invoice pool: 3 matched, 1 on this page');
    assert.equal((await p.tool('invoice_query', { filter: { entity_id: 'MAIN' }, cursor: '1', page: 2000 })).text,
      'invoice pool: 2 matched, 1 on this page');
    assert.equal((await p.tool('invoice_dedup')).text, 'dedup: 1 duplicate groups');
    assert.equal((await p.tool('invoice_dedup', { filter: { entity_id: 'MAIN' } })).text, 'dedup: 0 duplicate groups');
    assert.equal((await p.tool('invoice_dedup', { doc_ids: [primary.id, digital.id] })).text, 'dedup: 0 duplicate groups');
    const saved = await snapshot(p);
    assert.equal(Object.keys(saved).length, 4);
    assert.equal(saved[primary.id].entity_id, 'MAIN');
    assert.equal(saved[primary.id].source_sha256, sha(source));
    assert.equal(await readFile(saved[primary.id].source_path, 'utf8'), source);
    assert.deepEqual([saved[primary.id].issue_date, saved[primary.id].amount_cents, saved[primary.id].tax_cents, saved[primary.id].total_cents],
      ['2026-08-01', 100001, 6000, 106001]);
    assert.deepEqual(saved[primary.id].buyer, { name: 'Synthetic Buyer', tax_id: buyer });
    assert.equal(saved[primary.id].lines[0].quantity, '0002');
    assert.equal(saved[primary.id].lines[0].unit_price_cents, 50001);
    assert.deepEqual(saved[primary.id].unknown_fields, { FixtureTag: '000031' });
    assert.equal(saved[ofd.id].lines[0].unit_price_cents, 50001);
    assert.equal(saved[ofd.id].lines[0].tax_rate, '6%');
    assert.equal(saved[digital.id].field_evidence.invoice_no, 'Tags/CustomTag.xml:InvoiceNo -> #1');
    assert.equal(saved[conflict.id].lifecycle, 'received');
    assert.match(saved[primary.id].evidence_sha256, /^[0-9a-f]{64}$/);
    p = await p.restart();
    assert.match((await ingest(p, 'synthetic-retry.xml', source)).text, new RegExp(`${primary.id}.*existing`));
    assert.equal((await p.tool('invoice_dedup')).text, 'dedup: 1 duplicate groups');
    await assert.rejects(p.tool('invoice_parse', { doc_id: conflict.id }), /E_INV_DUP_CONFLICT/);
    assert.deepEqual(await snapshot(p), saved);
    await first.assertOriginals();
  });

test('market invoice rejects invalid money, dates, paths and file formats without parsing failed records',
  { skip: !available(invoice) }, async t => {
    const first = await fixture(t);
    let p = first;
    const empty = join(p.pkg, 'synthetic-empty.xml');
    await writeFile(empty, '');
    await assert.rejects(p.tool('invoice_ingest', { source: { kind: 'file', path: empty } }), /E_INV_FILE_UNREADABLE/);
    await assert.rejects(p.tool('invoice_ingest', { source: { kind: 'file', path: join(p.pkg, 'missing.xml') } }), /E_INV_FILE_UNREADABLE/);
    const wrongHash = join(p.pkg, 'synthetic-hash.xml');
    await writeFile(wrongHash, xml());
    await assert.rejects(p.tool('invoice_ingest', { source: { kind: 'file', path: wrongHash, sha256: '0'.repeat(64) } }), /E_INV_STORAGE_FAILED/);
    const outside = join(dirname(p.pkg), 'workspaces-package/synthetic-outside.xml');
    await writeFile(outside, xml());
    await assert.rejects(p.tool('invoice_ingest', { source: { kind: 'file', path: outside } }), /E_INV_PATH_NOT_ALLOWED/);
    await assert.rejects(p.tool('invoice_parse', { doc_id: 'SYNTHETIC-MISSING' }), /E_INV_DOC_NOT_FOUND/);
    const invalid = [
      [xml({ date: '20260229' }), /E_INV_FIELD_MISSING/],
      [xml({ amount: '1000.001' }), /E_INV_FIELD_MISSING/],
      [xml({ amount: '90071992547409.92' }), /E_INV_FIELD_MISSING/],
      [xml({ total: '1060.02' }), /E_INV_XML_SCHEMA_DRIFT/],
      ['<Invoice><Buyer/></Invoice>', /E_INV_FIELD_MISSING/],
      ['PKsynthetic-not-a-zip', /E_INV_FILE_UNREADABLE/],
    ];
    for (const [index, [source, expected]] of invalid.entries()) {
      const item = await ingest(p, `synthetic-invalid-${index}.xml`, source);
      await assert.rejects(p.tool('invoice_parse', { doc_id: item.id }), expected);
    }
    const valid = await ingest(p, 'synthetic-leap.xml', xml({ date: '20280229', amount: '0.01', tax: '0.00', total: '0.01', price: '0.005' }));
    assert.match((await p.tool('invoice_parse', { doc_id: valid.id })).text, /total=0.01 CNY/);
    const beforeChecks = await snapshot(p);
    p = await p.restart();
    assert.equal((await p.tool('invoice_tax_id_check', { tax_id: ' 000000000000000000 ' })).text, '000000000000000000 ok');
    assert.equal((await p.tool('invoice_tax_id_check', { tax_id: '000000000000000001' })).text, '000000000000000001 invalid');
    // Shape/charset results explicitly carry check_character: undefined in the original tool.
    for (const taxId of ['00000000000000000', 'I00000000000000000'])
      await assert.rejects(p.tool('invoice_tax_id_check', { tax_id: taxId }), losslessError('invoice_tax_id_check'));
    assert.equal((await p.tool('invoice_code_check', { currency: ' cny ', country_code: 'cn', vat_category: 's' })).text, 'code check 3 values, 0 issues');
    assert.equal((await p.tool('invoice_code_check', { currency: 'ZZZ', country_code: 'ZZ', vat_category: 'INVALID' })).text, 'code check 3 values, 3 issues');
    assert.equal((await p.tool('invoice_code_check', { currency: '12', country_code: '123' })).text, 'code check 2 values, 2 issues');
    const saved = await snapshot(p);
    assert.equal(Object.keys(saved).length, 7);
    assert.equal(Object.values(saved).filter(row => row.lifecycle === 'received' && row.invoice_no === '').length, 6);
    assert.equal(saved[valid.id].issue_date, '2028-02-29');
    assert.equal(saved[valid.id].lines[0].unit_price_cents, 1);
    assert.deepEqual(saved, beforeChecks);
    await first.assertOriginals();
  });

test('market invoice missing line tax rates fail upstream lossless output after the original parser has persisted its result',
  { skip: !available(invoice) }, async t => {
    const first = await fixture(t);
    let p = first;
    // Removing just the optional tax rate creates an explicit undefined output property.
    const source = xml().replace('<TaxRate>6%</TaxRate>', '');
    const standalone = await ingest(p, 'synthetic-default-rate.xml', source, 'MISSING-XML-RATE');
    const ofdFile = join(p.pkg, 'synthetic-default-rate.ofd');
    zip(ofdFile, { 'OFD.xml': '<OFD/>',
      'Doc_0/Attachs/original_invoice.xml': oldXml().replace('<TaxScheme>6%</TaxScheme>', '') });
    const ofd = await ingest(p, 'synthetic-default-rate.ofd', undefined, 'MISSING-OFD-RATE');
    for (const item of [standalone, ofd])
      await assert.rejects(p.tool('invoice_parse', { doc_id: item.id }), losslessError('invoice_parse'));
    const saved = await snapshot(p);
    assert.equal(Object.keys(saved).length, 2);
    for (const item of [standalone, ofd]) {
      const record = saved[item.id];
      assert.equal(record.lifecycle, 'parsed');
      assert.equal(record.invoice_no, '000031000000000001');
      assert.deepEqual([record.amount_cents, record.tax_cents, record.total_cents], [100001, 6000, 106001]);
      assert.equal(record.lines[0].unit_price_cents, 50001);
      assert.equal(Object.hasOwn(record.lines[0], 'tax_rate'), false);
      assert.equal(record.source_sha256, sha(await readFile(record.source_path)));
      assert.match(record.evidence_sha256, /^[0-9a-f]{64}$/);
    }
    assert.equal(await readFile(saved[standalone.id].source_path, 'utf8'), source);
    p = await p.restart();
    assert.equal((await p.tool('invoice_query', { filter: { lifecycle: 'parsed' } })).text,
      'invoice pool: 2 matched, 2 on this page');
    for (const item of [standalone, ofd])
      await assert.rejects(p.tool('invoice_parse', { doc_id: item.id }), losslessError('invoice_parse'));
    const retried = await snapshot(p);
    for (const item of [standalone, ofd]) {
      const { updated_at: beforeTime, ...before } = saved[item.id];
      const { updated_at: afterTime, ...after } = retried[item.id];
      assert.match(beforeTime, /^\d{4}-\d{2}-\d{2}T/);
      assert.match(afterTime, /^\d{4}-\d{2}-\d{2}T/);
      assert.deepEqual(after, before);
    }
    await first.assertOriginals();
  });

test('market invoice persists review receipts and red links, archives actual bytes and restores only verified packages',
  { skip: !available(invoice) }, async t => {
    const first = await fixture(t);
    let p = first;
    const blueSource = xml(), redSource = xml({ number: 'RED-31', amount: '-1000.01', tax: '-60.00', total: '-1060.01', price: '-500.005' });
    const blue = await ingest(p, 'synthetic-blue.xml', blueSource), red = await ingest(p, 'synthetic-red.xml', redSource);
    const failed = await ingest(p, 'synthetic-failed.xml', xml({ number: 'FAILED-31', amount: '5.00', tax: '0.30', total: '5.30' }));
    for (const item of [blue, red, failed]) await p.tool('invoice_parse', { doc_id: item.id });
    assert.equal((await p.tool('invoice_review_queue', { invoice_ids: [blue.id], entity_tax_id: 'SYNTHETIC-MISMATCH' })).text, 'verify queue: 1 pending');
    assert.equal((await p.tool('invoice_verify', { invoice_ids: [red.id], entity_tax_id: buyer })).text, 'verify queue: 1 pending');
    const queued = await snapshot(p);
    assert.equal(queued[blue.id].verification.manual_reason, 'entity_mismatch');
    assert.equal(queued[red.id].verification.state, 'pending');
    p = await p.restart();
    const receiptFile = join(p.pkg, 'synthetic-receipt.json');
    const unknownReceipt = join(p.pkg, 'synthetic-unknown-receipt.json');
    const receiptArgs = { receipt_file: receiptFile, result_code: 'LOCAL-31', verified_at: '2026-08-03T10:00:00Z', operator: 'Synthetic Operator' };
    await writeFile(unknownReceipt, '{"fixture":"local-review-unknown"}');
    assert.match((await p.tool('invoice_record_receipt', { ...receiptArgs, receipt_file: unknownReceipt, invoice_id: blue.id, result: 'unknown' })).text, /recorded\), invoice=parsed/);
    await writeFile(receiptFile, '{"fixture":"local-review-pass"}');
    const receipt = await p.tool('invoice_record_receipt', { ...receiptArgs, invoice_id: blue.id, result: 'pass' });
    assert.match(receipt.text, /recorded\), invoice=verified/);
    assert.equal((await p.tool('invoice_record_receipt', { ...receiptArgs, invoice_id: blue.id, result: 'pass' })).text,
      receipt.text.replace('(recorded)', '(duplicate)'));
    await assert.rejects(p.tool('invoice_record_receipt', { ...receiptArgs, invoice_id: blue.id, operator: ' ', result: 'pass' }), /E_INV_RECEIPT_INCOMPLETE/);
    assert.match((await p.tool('invoice_receipt', { ...receiptArgs, invoice_id: failed.id, result: 'fail' })).text, /invoice=quarantined/);
    await assert.rejects(p.tool('invoice_redlink', { red_id: blue.id }), /E_INV_REDLINK_UNBOUND/);
    await assert.rejects(p.tool('invoice_redlink', { red_id: red.id, blue_id: blue.id, allocation_cents: 106002 }), /E_INV_REDLINK_OVER/);
    await assert.rejects(p.tool('invoice_redlink', { red_id: red.id, blue_id: blue.id, allocation_cents: 0 }), /E_INV_REDLINK_UNBOUND/);
    assert.equal((await p.tool('invoice_redlink', { red_id: red.id })).text, `redlink ${red.id} -> ${blue.id}, delta=0`);
    await assert.rejects(p.tool('invoice_redlink', { red_id: red.id, blue_id: failed.id }), /E_INV_REDLINK_BOUND/);
    const reviewed = await snapshot(p);
    assert.deepEqual([reviewed[blue.id].lifecycle, reviewed[blue.id].verification.state, reviewed[blue.id].receipts.length], ['verified', 'verified', 2]);
    assert.equal(reviewed[blue.id].receipts[1].receipt_sha256, sha('{"fixture":"local-review-pass"}'));
    assert.equal(reviewed[red.id].redlink.blue_id, blue.id);
    assert.deepEqual([reviewed[red.id].redlink.amount_delta_cents, reviewed[red.id].redlink.tax_delta_cents, reviewed[red.id].redlink.allocation_cents], [0, 0, 106001]);
    assert.equal(reviewed[failed.id].lifecycle, 'quarantined');
    p = await p.restart();
    const archiveResult = await p.tool('invoice_archive', { entity_id: 'MAIN', period: '2026-08' });
    const pkgId = /archive (pkg_[0-9a-f]{16}): 5 files \(ok\)/.exec(archiveResult.text)?.[1];
    assert.ok(pkgId, archiveResult.text);
    const base = join(p.home, 'storages/dsh-einvoice'), archiveFile = join(base, 'archives', `${pkgId}.zip`);
    const bytes = await readFile(archiveFile), entries = unzip(archiveFile), manifest = JSON.parse(entries['manifest.json']);
    assert.equal(await readFile(join(base, 'archives', `${pkgId}.manifest.json`), 'utf8'), entries['manifest.json'].toString());
    assert.deepEqual(manifest.members.map(member => member.doc_id).sort(), [blue.id, red.id].sort());
    assert.equal(manifest.entity_id, 'MAIN');
    assert.equal(manifest.period, '2026-08');
    assert.equal(manifest.members.flatMap(member => member.files).length, 4);
    for (const member of manifest.members) for (const file of member.files) {
      assert.equal(sha(entries[file.path]), file.sha256);
      assert.equal(entries[file.path].length, file.size);
    }
    assert.equal(entries[`members/${blue.id}/synthetic-blue.xml`].toString(), blueSource);
    assert.equal(entries[`members/${red.id}/synthetic-red.xml`].toString(), redSource);
    for (const receipt of reviewed[blue.id].receipts)
      assert.equal(sha(entries[`members/${blue.id}/receipts/${receipt.receipt_id}.json`]), receipt.receipt_sha256);
    assert.equal((await p.tool('invoice_check', { pkg_id: pkgId })).text, `check ${pkgId}: ok (5 files)`);
    await assert.rejects(p.tool('invoice_check', { path: blue.file }), /E_INV_PATH_NOT_ALLOWED/);
    await assert.rejects(p.tool('invoice_archive', { entity_id: 'MISSING' }), /E_INV_ARCHIVE_EMPTY/);
    await assert.rejects(p.tool('invoice_restore', { pkg_id: pkgId, target_dir: join(p.pkg, 'outside-restore') }), /E_INV_PATH_NOT_ALLOWED/);
    const memberPath = manifest.members[0].files[0].path;
    for (const mode of ['changed', 'missing']) {
      const damaged = { ...entries };
      if (mode === 'changed') damaged[memberPath] = Buffer.from('synthetic-tamper');
      else delete damaged[memberPath];
      zip(archiveFile, damaged);
      assert.equal((await p.tool('invoice_check', { pkg_id: pkgId })).text,
        `check ${pkgId}: failed (${mode === 'changed' ? 5 : 4} files)`);
      await assert.rejects(p.tool('invoice_restore', { pkg_id: pkgId }), /E_INV_NOT_SIGNABLE/);
    }
    await writeFile(archiveFile, bytes);
    const archived = await snapshot(p);
    assert.equal(archived[blue.id].lifecycle, 'archived');
    assert.equal(archived[red.id].lifecycle, 'archived');
    assert.equal(archived[failed.id].lifecycle, 'quarantined');
    p = await p.restart();
    assert.equal((await p.tool('invoice_check', { pkg_id: pkgId })).text, `check ${pkgId}: ok (5 files)`);
    assert.equal((await p.tool('invoice_restore', { pkg_id: pkgId })).text, `restore ${pkgId}: 4 files`);
    for (const member of manifest.members) for (const file of member.files)
      assert.deepEqual(await readFile(join(base, 'restore', pkgId, file.path)), entries[file.path]);
    assert.equal((await p.tool('invoice_review_queue')).text, 'verify queue: 0 pending');
    assert.deepEqual(await snapshot(p), archived);
    await first.assertOriginals();
  });
