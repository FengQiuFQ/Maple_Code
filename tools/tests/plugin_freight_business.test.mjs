import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile, readdir } from 'node:fs/promises';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, businessEnv, open, preload } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const freight = ['dsh-freight-audit-0.2.13.tgz',
  'sha512-5xSaqY083ElE/Gu6rNzlm30UrmX4MhXG8jHL3/Vg+tHxSTcnFHxAPa5i2EXq2GbA4aytiqdkuTTe/U1VRUjrkA=='];
const scope = { carrier: 'SYNTHETIC', version: 'v1' };
const card = { ...scope, base_cents: 1000, per_kg_cents: 200, fuel_pct: 10,
  effective_from: '2026-01-01', effective_to: '2026-06-30' };
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const state = async p => JSON.parse(await readFile(join(p.pkg, '.maple-data/domains/freight.json'), 'utf8'));

async function hashes(directory, base = directory) {
  const result = {};
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) Object.assign(result, await hashes(path, base));
    else result[relative(base, path)] = sha(await readFile(path));
  }
  return result;
}

async function fixture(t) {
  let originals;
  const p = await open(t, freight, async pkg => {
    const result = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
      [...(process.platform === 'win32' ? ['-3'] : []), '-B', '-X', 'utf8', '-c', `
import csv,json,sys
from pathlib import Path
import plugin_market_audit as audit
directory=Path(sys.argv[1]); archive=audit.ROOT/'work/dsh-go-audit-233/packages'/sys.argv[2]
with (audit.ROOT/'docs/DSH_PLUGIN_MATRIX.csv').open(encoding='utf-8-sig',newline='') as stream:
    row=next(row for row in csv.DictReader(stream) if row['包名']=='dsh-freight-audit')
assert row['精确版本']=='0.2.13'
assert row['SHA512-SRI']==sys.argv[3]=='sha512-'+audit.digest(archive,'sha512','base64')
audit.archive_members(archive)
manifest=audit.read_json(directory/'package.json'); closure={}
assert (manifest['name'],manifest['version'])==('dsh-freight-audit','0.2.13')
roots=audit.stage_dependencies(directory,manifest['dependencies'],audit.locked_dependencies(),closure)
print(json.dumps({'roots':roots,'closure':closure}))
`, pkg, ...freight], { cwd: here, env: businessEnv(pkg), encoding: 'utf8' });
    assert.equal(result.status, 0, result.error?.message ?? result.stderr);
    const staged = JSON.parse(result.stdout);
    assert.deepEqual(staged.roots, { fflate: '0.8.3', xlsx: '0.18.5', zod: '4.6.6' });
    assert.equal(staged.closure['node_modules/xlsx/node_modules/cfb/node_modules/crc-32'], '1.2.2');
    assert.equal(staged.closure['node_modules/xlsx/node_modules/ssf/node_modules/frac'], '1.1.2');
    assert.equal(Object.keys(staged.closure).length, 13);
    originals = await hashes(pkg);
  });
  assert.deepEqual(p.init.tools.map(tool => tool.function.name).sort(), [
    'freight_accessorial_check', 'freight_audit', 'freight_dispute', 'freight_export',
    'freight_ratecard', 'freight_ratecard_validate', 'freight_recovery_summary', 'freight_zone_lookup',
  ]);
  return { ...p, assertOriginals: async () => {
    for (const [file, digest] of Object.entries(originals))
      assert.equal(sha(await readFile(join(p.pkg, file))), digest, file);
  } };
}

function workbook(p, operation, value) {
  const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + p.pkg,
    '--allow-fs-write=' + p.pkg, '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
    '--input-type=module', '--eval', `
import assert from 'node:assert/strict';
import { readFileSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
assert.throws(() => fetch('https://offline.invalid/'), /Offline plugin test blocked/);
await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
for (const permission of ['child','worker','addons']) assert.equal(process.permission.has(permission), false);
const request=JSON.parse(readFileSync(0,'utf8'));
const require=createRequire(pathToFileURL(join(request.pkg,'package.json')));
const XLSX=require('xlsx');
assert.equal(XLSX.version,'0.18.5');
if (request.operation==='input') {
  const book=XLSX.utils.book_new();
  XLSX.utils.book_append_sheet(book,XLSX.utils.aoa_to_sheet(request.value),'Bills');
  const path=join(request.pkg,'synthetic-bills.xlsx');
  writeFileSync(path,XLSX.write(book,{type:'buffer',bookType:'xlsx',compression:true}));
  const read=XLSX.read(readFileSync(path),{type:'buffer'});
  process.stdout.write(JSON.stringify({path,rows:XLSX.utils.sheet_to_json(read.Sheets.Bills,{header:1}),
    csv:XLSX.utils.sheet_to_csv(read.Sheets.Bills)}));
} else {
  const book=XLSX.read(readFileSync(request.value),{type:'buffer'}), sheet=book.Sheets.Audit;
  process.stdout.write(JSON.stringify({sheets:book.SheetNames,rows:XLSX.utils.sheet_to_json(sheet),
    formulaCells:Object.keys(sheet).filter(key=>!key.startsWith('!')&&sheet[key].f)}));
}`], { cwd: p.pkg, env: businessEnv(p.pkg), encoding: 'utf8', timeout: 10000,
    input: JSON.stringify({ pkg: p.pkg, operation, value }) });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

test('market freight audits synthetic workbook rows through its CSV interface, exports XLSX and restores cents on restart',
  { skip: !available(freight) }, async t => {
    const first = await fixture(t);
    assert.equal((await first.tool('freight_ratecard', { action: 'set', ...card })).text, 'rates 1');
    // The original tool accepts CSV, so conversion from a real XLSX is explicit at this test boundary.
    const inputRows = [
      ['shipment_id', 'weight_kg', 'billed'],
      ['00000123456789012345', 1.5, '14.80'], ['MATCH', 2, '15.40'],
      ['=2+2', 0.125, '10.28'], ['BOX,"TWO"\nL2', 3, '18.10'],
    ];
    const input = workbook(first, 'input', inputRows);
    assert.deepEqual(input.rows, inputRows);
    const inputHash = sha(await readFile(input.path));
    assert.equal((await first.tool('freight_audit', { ...scope, bills_csv: input.csv })).text, 'audit 4 bills variance=0');
    assert.equal((await first.tool('freight_recovery_summary', scope)).text, 'recovery net=0');
    assert.equal((await first.tool('freight_dispute', scope)).text, 'dispute 3 shipments');
    assert.equal((await first.tool('freight_export', scope)).text, 'export 4 rows');
    const exports = join(first.home, 'storages/dsh-freight-audit/exports');
    const dispute = join(exports, 'freight-dispute-SYNTHETIC-v1.csv');
    assert.equal(await readFile(dispute, 'utf8'), [
      'shipment_id,weight_kg,billed_cents,expected_cents,variance_cents',
      '00000123456789012345,1.5,1480,1430,50', "'=2+2,0.125,1028,1128,-100",
      '"BOX,""TWO""\nL2",3,1810,1760,50', '',
    ].join('\n'));
    const exported = join(exports, 'freight-SYNTHETIC-v1.xlsx');
    const expected = inputRows.slice(1).map(([shipment_id, weight_kg], index) => ({ shipment_id, weight_kg,
      billed_cents: [1480, 1540, 1028, 1810][index], expected_cents: [1430, 1540, 1128, 1760][index],
      variance_cents: [50, 0, -100, 50][index] }));
    assert.deepEqual(workbook(first, 'read', exported), { sheets: ['Audit'], rows: expected, formulaCells: [] });
    assert.equal(sha(await readFile(input.path)), inputHash);
    await first.close();
    const saved = await state(first);
    assert.deepEqual(Object.keys(saved.tables.rates), ['SYNTHETIC|v1']);
    const bills = Object.values(saved.tables.bills);
    assert.deepEqual(bills.map(({ shipment_id, weight_kg, billed_cents, expected_cents, variance_cents }) =>
      ({ shipment_id, weight_kg, billed_cents, expected_cents, variance_cents })), expected);
    assert.equal(bills.filter(bill => bill.variance_cents > 0).reduce((n, bill) => n + bill.variance_cents, 0), 100);
    assert.equal(bills.filter(bill => bill.variance_cents < 0).reduce((n, bill) => n + bill.variance_cents, 0), -100);
    const restored = await first.restart();
    assert.equal((await restored.tool('freight_ratecard', { action: 'list' })).text, 'rates 1');
    assert.equal((await restored.tool('freight_recovery_summary', scope)).text, 'recovery net=0');
    assert.equal((await restored.tool('freight_export', scope)).text, 'export 4 rows');
    assert.deepEqual(workbook(restored, 'read', exported), { sheets: ['Audit'], rows: expected, formulaCells: [] });
    await restored.close();
    assert.deepEqual(await state(restored), saved);
    await first.assertOriginals();
  });

test('market freight enforces inclusive rate windows and validates failed input before storing bills',
  { skip: !available(freight) }, async t => {
    const p = await fixture(t);
    assert.equal((await p.tool('freight_ratecard', { action: 'set', ...card })).text, 'rates 1');
    const initial = await state(p);
    await assert.rejects(p.tool('freight_ratecard', { action: 'set', ...card }), /E_FREIGHT_RATE_DUPLICATE/);
    await assert.rejects(p.tool('freight_ratecard', { action: 'set', ...card, version: 'v2',
      effective_from: '2026-06-30', effective_to: '2026-12-31' }), /E_FREIGHT_RATE_OVERLAP/);
    for (const invalid of [{ base_cents: 0.5 }, { fuel_pct: 100.01 }, { effective_to: '2025-12-31' }])
      await assert.rejects(p.tool('freight_ratecard', { action: 'set', ...card, version: 'INVALID', ...invalid }), /E_FREIGHT_RATE_MISSING/);
    assert.deepEqual(await state(p), initial);
    assert.equal((await p.tool('freight_ratecard', { action: 'set', ...card, version: 'v2',
      effective_from: '2026-07-01', effective_to: '2026-12-31' })).text, 'rates 1');
    assert.equal((await p.tool('freight_ratecard', { action: 'set', ...card, base_cents: 1010, replace: true })).text, 'rates 1');
    assert.equal((await p.tool('freight_ratecard', { action: 'list' })).text, 'rates 2');
    const beforeBills = await state(p);
    await assert.rejects(p.tool('freight_audit', { ...scope, version: 'UNKNOWN',
      bills_csv: 'shipment_id,weight_kg,billed\nVALID,1,10.00\n' }), /E_FREIGHT_RATE_MISSING/);
    for (const csv of [
      'shipment_id,weight_kg,billed\nVALID,1,10.00\nINVALID,0,10.00\n',
      'shipment_id,weight_kg,billed\nINVALID,-1,10.00\n',
      'shipment_id,weight_kg,billed\nINVALID,NaN,10.00\n',
      'shipment_id,weight_kg,billed\nINVALID,1,0.001\n',
      'shipment_id,weight_kg,billed\n"INVALID,1,10.00\n',
      'shipment_id,weight_kg,amount\nINVALID,1,10.00\n',
    ]) await assert.rejects(p.tool('freight_audit', { ...scope, bills_csv: csv }), /E_FREIGHT_CSV_INVALID/);
    await assert.rejects(p.tool('freight_export', { carrier: '../OUTSIDE', version: 'v1' }), /E_FREIGHT_PATH_INVALID/);
    assert.equal((await p.tool('freight_ratecard_validate', { cards: [card, { ...card, version: 'overlap', fuel_pct: 101 }] })).text,
      'rate cards=2 issues=2');
    assert.equal((await p.tool('freight_accessorial_check', { items: [
      { type: 'fuel', amount_cents: 10 }, { type: 'FUEL', amount_cents: 20 },
      { type: 'teleport', amount_cents: 999 }, { type: 'detention', amount_cents: -1 },
    ], allowed: ['fuel'], cap_cents: 25 })).text, 'accessorials 4 total=30');
    assert.equal((await p.tool('freight_zone_lookup', { zone_csv: '\uFEFFzone,list_rate\r\n3,23.275\r\n', zone: 3 })).text,
      'zone 3 rate=2328');
    assert.deepEqual(await state(p), beforeBills);
    await p.close();
    assert.equal(Object.keys((await state(p)).tables.bills).length, 0);
    await p.assertOriginals();
  });
