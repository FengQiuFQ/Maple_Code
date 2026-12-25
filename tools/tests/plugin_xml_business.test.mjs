import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile, readdir } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const bankrec = ['dsh-bankrec-0.2.12.tgz', 'sha512-ji85ZyeZpao2KyFjyOYHxj1Zkvv80KXo9OMj3wbVwkbrDqg03HndMbLBsvKJrJfZ31AkBBAqVr7g7fI7pK/J/w=='];
const ap = ['dsh-ap-three-way-0.2.13.tgz', 'sha512-KkcRmO1ZX6cTwnNvsO9s4nLkQ8pRtTye9lmh3zQF02Bekrjpe/5xZselAzpBteCWy9t4Q+lMjPtwQuRLgFvIRA=='];
const sha = value => createHash('sha256').update(value).digest('hex');

function python(source, ...args) {
  const result = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-c', source, ...args], { cwd: here, encoding: 'utf8' });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

function prepare(pkg) {
  // Reuse the audit's exact verified closure, including both private xml-naming versions.
  const result = python(`
import json, sys
from pathlib import Path
import plugin_market_audit as audit
directory = Path(sys.argv[1])
manifest = audit.read_json(directory / 'package.json')
closure = {}
roots = audit.stage_dependencies(directory, manifest.get('dependencies', {}), audit.locked_dependencies(), closure)
print(json.dumps({'roots': roots, 'closure': closure}))
`, pkg);
  assert.deepEqual(result.roots, { 'fast-xml-parser': '5.11.2', fflate: '0.8.3', zod: '4.6.6' });
  assert.equal(result.closure['node_modules/fast-xml-parser/node_modules/xml-naming'], '0.3.0');
  assert.equal(result.closure['node_modules/fast-xml-parser/node_modules/fast-xml-builder/node_modules/xml-naming'], '0.1.0');
}

function workbook(file) {
  return python(`
import json, sys, zipfile
import xml.etree.ElementTree as ET
ns = {'m': 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'}
with zipfile.ZipFile(sys.argv[1]) as archive:
    book = ET.fromstring(archive.read('xl/workbook.xml'))
    sheets = []
    for index, sheet in enumerate(book.findall('m:sheets/m:sheet', ns), 1):
        xml = ET.fromstring(archive.read(f'xl/worksheets/sheet{index}.xml'))
        rows = []
        for row in xml.findall('m:sheetData/m:row', ns):
            rows.append([cell.findtext('m:is/m:t', '', ns) if cell.get('t') == 'inlineStr'
                         else float(cell.findtext('m:v', '0', ns)) for cell in row])
        sheets.append({'name': sheet.get('name'), 'rows': rows})
print(json.dumps(sheets))
`, file);
}

const records = sheet => sheet.rows.slice(1).map(row => Object.fromEntries(sheet.rows[0].map((key, i) => [key, row[i]])));

test('market bankrec imports CAMT credit/debit cents, reconciles balances and persists matches from a real XML closure',
  { skip: !available(bankrec) }, async t => {
    const first = await open(t, bankrec, prepare);
    const account = 'ACCOUNT-XML';
    const camt = `<Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08"><BkToCstmrStmt><Stmt>
<Acct><Id><Othr><Id>${account}</Id></Othr></Id></Acct>
<Bal><Tp><CdOrPrtry><Cd>OPBD</Cd></CdOrPrtry></Tp><Amt Ccy="EUR">1000.00</Amt><CdtDbtInd>CRDT</CdtDbtInd></Bal>
<Bal><Tp><CdOrPrtry><Cd>CLBD</Cd></CdOrPrtry></Tp><Amt Ccy="EUR">1820.00</Amt><CdtDbtInd>CRDT</CdtDbtInd></Bal>
<Ntry><Amt Ccy="EUR">1250.00</Amt><CdtDbtInd>CRDT</CdtDbtInd><BookgDt><DtTm>2026-03-02T12:00:00</DtTm></BookgDt>
<NtryDtls><TxDtls><Refs><TxId>000123</TxId></Refs></TxDtls><TxDtls><Refs><TxId>000124</TxId></Refs></TxDtls></NtryDtls></Ntry>
<Ntry><Amt Ccy="EUR">430.00</Amt><CdtDbtInd>DBIT</CdtDbtInd><BookgDt><Dt>2026-03-09</Dt></BookgDt><AcctSvcrRef>REFUND</AcctSvcrRef></Ntry>
</Stmt></BkToCstmrStmt></Document>`;
    assert.equal((await first.tool('bankrec_reconcile_camt', { camt_xml: camt })).text, 'CAMT balance ok (0)');
    assert.equal((await first.tool('bankrec_reconcile_camt', { camt_xml: camt.replace('1820.00', '1820.01') })).text,
      'CAMT balance DIFF (-1)');
    await assert.rejects(first.tool('bankrec_ingest_camt', {
      camt_xml: camt.replace('<CdtDbtInd>DBIT</CdtDbtInd>', '<CdtDbtInd>UNKNOWN</CdtDbtInd>'),
    }), /E_BR_CSV_INVALID/);
    assert.equal((await first.tool('bankrec_ingest_camt', { camt_xml: camt })).text, 'CAMT rows=2 skipped=0');
    const scope = { account_id: account, period: '2026-03' };
    assert.equal((await first.tool('bankrec_ingest', { ...scope,
      bank_csv: 'date,amount,reference\n2026-03-20,1.23,UNMATCHED\n',
      gl_csv: 'date,amount,reference\n2026-03-05,1250.00,CREDIT\n2026-03-06,-430.00,DEBIT\n',
    })).text, 'ingest bank=1 gl=2 skipped=0');
    assert.equal((await first.tool('bankrec_match', scope)).text, 'matched 2');
    assert.equal((await first.tool('bankrec_export', scope)).text, 'export 3 sheets');
    const sheets = workbook(join(first.home, 'storages', 'dsh-bankrec', 'exports', `${account}-2026-03.xlsx`));
    assert.deepEqual(sheets.map(sheet => sheet.name), ['Bank', 'GL', 'Matches']);
    assert.deepEqual(records(sheets[0]).map(({ date, amount_cents, reference }) => [date, amount_cents, reference]), [
      ['2026-03-02', 125000, '000123 / 000124'], ['2026-03-09', -43000, 'REFUND'], ['2026-03-20', 123, 'UNMATCHED'],
    ]);
    assert.deepEqual(records(sheets[2]).map(row => row.date_delta).sort((a, b) => a - b), [-3, 3]);
    await first.close();
    const stored = JSON.parse(await readFile(join(first.pkg, '.maple-data', 'domains', 'bankrec.json'), 'utf8'));
    assert.equal(Object.keys(stored.tables.transactions).length, 5);
    assert.equal(Object.keys(stored.tables.matches).length, 2);
    assert.equal(Object.values(stored.tables.transactions).filter(row => row.evidence_sha256 === sha(camt)).length, 2);
    const restored = await first.restart();
    assert.equal((await restored.tool('bankrec_ingest_camt', { camt_xml: camt })).text, 'CAMT rows=0 skipped=2');
  });

test('market AP matches XML invoice lines at the price boundary and exports persisted quantity and price exceptions',
  { skip: !available(ap) }, async t => {
    const first = await open(t, ap, prepare);
    const source = `<a:Invoice xmlns:a="urn:fixture:invoice"><InvoiceNo>INV-XML-01</InvoiceNo><Seller><Name>000123</Name></Seller><Items>
<Item><Quantity>2</Quantity><UnitPrice>10.10</UnitPrice><Amount>20.20</Amount></Item>
<Item><Quantity>2</Quantity><UnitPrice>10.11</UnitPrice><Amount>20.22</Amount></Item>
<Item><Quantity>3</Quantity><UnitPrice>10.00</UnitPrice><Amount>30.00</Amount></Item>
</Items></a:Invoice>`;
    assert.equal((await first.tool('ap_import', {
      invoices_csv: 'supplier,invoice_no,po_no,line_no,qty,unit_price,amount\n000123,INV-XML-01,PO-XML,1,2,10.10,20.20\n',
      po_csv: 'po_no,line_no,qty,unit_price,amount\nPO-XML,1,3,10.00,30.00\nPO-XML,2,3,10.00,30.00\nPO-XML,3,3,10.00,30.00\n',
      grn_csv: 'po_no,line_no,qty\nPO-XML,1,2\nPO-XML,2,2\nPO-XML,3,2\n',
    })).text, 'import inv=1 po=3 grn=3 skipped=0');
    assert.equal((await first.tool('ap_import_invoice_xml', { xml_text: source, po_no: 'PO-XML' })).text,
      'XML invoice 3 lines skipped=1');
    assert.equal((await first.tool('ap_match')).text, 'matched=1 exceptions=2');
    assert.equal((await first.tool('ap_export')).text, 'export 2 sheets');
    const exports = join(first.home, 'storages', 'dsh-ap-three-way', 'exports');
    const files = await readdir(exports);
    assert.equal(files.length, 1);
    const sheets = workbook(join(exports, files[0]));
    assert.deepEqual(sheets.map(sheet => sheet.name), ['Matches', 'Exceptions']);
    assert.deepEqual(records(sheets[0]).map(row => [row.line_no, row.price_delta_cents, row.reason]), [['1', 10, 'ok']]);
    assert.deepEqual(records(sheets[1]).map(row => [row.line_no, row.qty_delta, row.price_delta_cents, row.reason]), [
      ['2', 0, 11, 'price_tolerance'], ['3', 1, 0, 'qty_over_grn'],
    ]);
    await first.close();
    const stored = JSON.parse(await readFile(join(first.pkg, '.maple-data', 'domains', 'ap.json'), 'utf8'));
    assert.equal(Object.keys(stored.tables.invoices).length, 3);
    assert.equal(Object.keys(stored.tables.matches).length, 3);
    assert.ok(Object.values(stored.tables.invoices).every(row => row.supplier === '000123'));
    assert.equal(Object.values(stored.tables.invoices).filter(row => row.evidence_sha256 === sha(source)).length, 2);
    const restored = await first.restart();
    assert.equal((await restored.tool('ap_import_invoice_xml', { xml_text: source, po_no: 'PO-XML' })).text,
      'XML invoice 3 lines skipped=3');
    await assert.rejects(restored.tool('ap_import_invoice_xml', { xml_text: '<Invoice><Items /></Invoice>' }),
      /E_AP_CSV_INVALID/);
  });
