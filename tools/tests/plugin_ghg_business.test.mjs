import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const ghg = ['dsh-ghg-0.2.12.tgz', 'sha512-N7NEd/F9UaRMonkhLxRJpEXu4pjTOGCX/4s6zSwdLnfuIwBJl7IXSUdBSB55aONdQvHhr2dEycBO6xXgHUDgnQ=='];
const factor = 'electricity-location-cn-2022-v1';
const scope = { facility_id: 'GHG-LOCAL', period: '2024-02' };
const sha = text => createHash('sha256').update(text).digest('hex');
const state = async p => JSON.parse(await readFile(join(p.pkg, '.maple-data', 'domains', 'ghg.json'), 'utf8'));
const rows = (stored, table) => Object.values(stored.tables[table] ?? {});

function prepare(pkg) {
  // Use the existing fixed offline pins; the optional PDF branch is not loaded.
  const result = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-c', `
import json, sys
from pathlib import Path
import plugin_market_audit as audit
directory = Path(sys.argv[1])
manifest = audit.read_json(directory / 'package.json')
print(json.dumps(audit.stage_dependencies(directory, manifest['dependencies'], audit.locked_dependencies())))
`, pkg], { cwd: here, encoding: 'utf8' });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  assert.deepEqual(JSON.parse(result.stdout), { fflate: '0.8.3', zod: '4.6.6' });
}

const facility = p => p.tool('ghg_facility_import', {
  facilities: [{ facility_id: scope.facility_id, name: '本地排放样例', site: 'LOCAL', region: 'CN' }],
});
const ingest = (p, csv_text) => p.tool('ghg_ingest', { ...scope, csv_text });
const esrs = total => [
  'esrs_e1_field,value', `period,${scope.period}`, 'scope1_tco2e,0', `scope2_tco2e,${total}`,
  'scope3_tco2e,0', 'boundary,partial', 'data_quality,partial', `factor_id,${factor}`, 'rows,4', '',
].join('\n');

test('market GHG calculates rounded emissions, persists verified lines and replaces revised activity after restart',
  { skip: !available(ghg) }, async t => {
    const first = await open(t, ghg, prepare);
    assert.equal((await facility(first)).text, 'imported 1 facilities');
    assert.equal((await first.tool('ghg_match_factor')).text, `factor ${factor} = 0.5703 kgCO2e/kWh`);
    const csv = 'date,kwh\n2024-02-01,1000\n2024-02-29,0\n2024-02-29,1\n2024-02-29,0.001\n';
    assert.equal((await ingest(first, csv)).text, 'ingested 4 electricity rows (skipped 0)');
    assert.equal((await first.tool('ghg_calculate', scope)).text, 'calculated 4 lines = 0.570871 tCO2e');
    assert.equal((await first.tool('ghg_verify_row', scope)).text, 'verified 4 lines; mismatches=0');
    assert.equal((await first.tool('ghg_export_esrs', { period: scope.period })).text, 'ESRS E1 Scope2=0.570871');
    const exported = join(first.home, 'storages', 'dsh-ghg', 'exports', `esrs-e1-${scope.period}.csv`);
    assert.equal(await readFile(exported, 'utf8'), esrs('0.570871'));
    await first.close();
    const saved = await state(first);
    assert.equal(rows(saved, 'facilities')[0].name, '本地排放样例');
    assert.equal(rows(saved, 'activities').length, 4);
    assert.ok(rows(saved, 'activities').every(row => row.evidence_sha256 === sha(csv) && row.unit === 'kWh'));
    assert.deepEqual(rows(saved, 'lines').map(row => [row.kwh, row.emissions_tco2e]).sort((a, b) => a[0] - b[0]),
      [[0, 0], [0.001, 0.000001], [1, 0.00057], [1000, 0.5703]]);
    assert.ok(rows(saved, 'lines').every(row => row.factor_id === factor && row.factor_value_kg_per_kwh === 0.5703 && row.state === 'verified'));
    const restored = await first.restart();
    assert.equal((await restored.tool('ghg_verify_row', scope)).text, 'verified 4 lines; mismatches=0');
    assert.equal((await ingest(restored, csv)).text, 'ingested 0 electricity rows (skipped 4)');
    const revised = 'date,kwh\n2024-02-01,1000\n2024-02-29,0\n2024-02-29,500\n';
    assert.equal((await ingest(restored, revised)).text, 'ingested 1 electricity rows (skipped 2)');
    const replaced = await state(restored);
    assert.equal(rows(replaced, 'activities').length, 3);
    assert.equal(rows(replaced, 'lines').length, 2);
    assert.ok(rows(replaced, 'activities').every(row => row.evidence_sha256 === sha(revised)));
    assert.ok(rows(replaced, 'lines').every(line => rows(replaced, 'activities').some(activity => activity.activity_id === line.activity_id)));
    assert.equal((await restored.tool('ghg_calculate', scope)).text, 'calculated 3 lines = 0.85545 tCO2e');
    assert.equal((await restored.tool('ghg_verify_row', scope)).text, 'verified 3 lines; mismatches=0');
    assert.equal((await restored.tool('ghg_period_coverage', { year: '2024' })).text, 'coverage 2024: 1/12 months, missing 11');
    await restored.close();
    const final = await state(restored);
    assert.deepEqual(rows(final, 'lines').map(line => [line.kwh, line.emissions_tco2e]).sort((a, b) => a[0] - b[0]),
      [[0, 0], [500, 0.28515], [1000, 0.5703]]);
    assert.ok(rows(final, 'lines').every(line => line.state === 'verified'));
  });

test('market GHG rejects invalid activity without writes and exposes the original missing factor and scope wiring',
  { skip: !available(ghg) }, async t => {
    const p = await open(t, ghg, prepare);
    await assert.rejects(ingest(p, 'date,kwh\n2024-02-01,1000\n'), /E_GHG_FACILITY_NOT_FOUND/);
    await facility(p);
    for (const [csv, error] of [
      ['date,kwh\n2024-02-30,1\n', /E_GHG_BILL_INCOMPLETE/],
      ['date,kwh\n2024-03-01,1\n', /E_GHG_BILL_INCOMPLETE/],
      ['date,kwh\n2024-02-01,-1\n', /E_GHG_UNIT_MISMATCH/],
      ['date,kwh\n2024-02-01,1 MWh\n', /E_GHG_UNIT_MISMATCH/],
    ]) await assert.rejects(ingest(p, csv), error);
    // The fixed entry only passes facilities/activities/lines to createTools.
    // These registered tools report their original missing-table errors even for valid inputs.
    await assert.rejects(p.tool('ghg_factor_import', {
      factor_id: 'LOCAL-FACTOR', value_kg_per_kwh: 0.5, source: 'local fixture',
    }), /E_GHG_FACTOR_UNRESOLVED/);
    await assert.rejects(p.tool('ghg_scope_import', {
      period: scope.period, scope1_tco2e: 1, scope3_tco2e: 2, source: 'local fixture',
    }), /E_GHG_BILL_INCOMPLETE/);
    assert.equal((await p.tool('ghg_scope3_summary', { rows: [
      { category: 1, tco2e: 1.25 }, { category: 1, tco2e: 2.75 }, { category: 15, tco2e: 0 },
      { category: 16, tco2e: 100 }, { category: 2, tco2e: -1 },
    ] })).text, 'scope3 4 tCO2e across 2 categories');
    await p.close();
    const stored = await state(p);
    for (const table of ['activities', 'lines', 'factors', 'scopes']) assert.deepEqual(rows(stored, table), []);
  });
