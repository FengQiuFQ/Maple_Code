import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

// Exact original archives from the captured audit index, without source patches.
const aging = ['dsh-ar-aging-0.2.13.tgz', 'sha512-8b5LVuSJwUSp5HDSezq7cvZp8T8nj00uAQ0bepm2YRRclq/oIx0gotGPc7F+AteP+cJYd4NxRMHX5CUgwZeSnw=='];
const attendance = ['dsh-attendance-check-0.2.12.tgz', 'sha512-f5DwmEB27WhbID54E5MpVWBx2ejXDuK4HOvL9jN3xH9XsG0uor+BO9Rb88KTuaIVaQU6hkTKkg6heX1QeBkfjg=='];
const contracts = ['dsh-contract-renewal-0.2.12.tgz', 'sha512-f24j4zGfhtLbOCAzVG4ZOSwh9BygsSE+h5b/YkOGHVnbc4DGzNKsWmxDihVM+oJkul8JTjxfSXASYzKrEumg7w=='];
const fmea = ['dsh-fmea-table-check-0.2.23.tgz', 'sha512-QJv6cbgaG394njD+1MmQFHI+0RpuLHYokt7oWeMwljRjX6w/YcQ9AcwplrSCS44BtWcFmAGmdS+R8sTQvu6J6A=='];

test('market AR ages invoice dates, keeps due-today invoices current and exports actual bucket totals',
  { skip: !available(aging) }, async t => {
    const p = await open(t, aging);
    const source = join(p.pkg, 'ledger.csv');
    const csv = [
      'customer,invoice_no,invoice_date,due_date,amount_cents,currency,paid_cents',
      '"Acme, North",A-001,2026-05-02,2026-05-20,10000,CNY,2500',
      '"Acme, North",A-002,2026-04-02,2026-06-01,20000,CNY,0',
      'Beta,B-001,2025-12-02,2026-01-01,5000,CNY,0',
      'Paid,P-001,2026-05-01,2026-05-31,3000,CNY,3000',
      '',
    ].join('\n');
    await writeFile(source, csv);
    assert.equal((await p.tool('ar_ingest', { path: source })).text,
      'AR ingest: 4 rows, 3 customers, CNY, outstanding 325.00 (3 open / 1 settled)');
    assert.equal((await p.tool('ar_aging', { path: source, as_of: '2026-06-01' })).text,
      'AR aging 2026-06-01: outstanding 325.00, overdue 125.00 (38.5%), top overdue 2 customer(s)');
    const target = join(p.home, 'dsh-ar-aging', 'exports', 'aging.csv');
    assert.equal((await p.tool('ar_export', { path: source, as_of: '2026-06-01', filename: 'aging.csv' })).text,
      `AR summary CSV 3 row(s) -> ${target}`);
    assert.equal(await readFile(target, 'utf8'), [
      'customer,0-30,31-60,61-90,91-180,180+,total_outstanding,overdue,overdue_ratio',
      '"Acme, North",75.00,200.00,0.00,0.00,0.00,275.00,75.00,0.2727',
      'Beta,0.00,0.00,0.00,0.00,50.00,50.00,50.00,1.0000',
      'TOTAL,75.00,200.00,0.00,0.00,50.00,325.00,125.00,0.3846',
      '',
    ].join('\n'));
    await writeFile(source, csv.replace('5000,CNY', '5000,USD'));
    await assert.rejects(p.tool('ar_ingest', { path: source }), /E_AR_CSV_ROW.*USD.*CNY/);
  });

test('market attendance handles next-day clocks, missing punches and default weekend exclusion in a real CSV',
  { skip: !available(attendance) }, async t => {
    const p = await open(t, attendance);
    const source = join(p.pkg, 'punches.csv');
    const csv = [
      'employee,date,clock_in,clock_out,break_minutes',
      'Alice,2026-06-01,09:00,22:00,30',
      'Alice,2026-06-02,22:00,次日 05:00,60',
      'Bob,2026-06-01,09:00,,60',
      'Alice,2026-06-06,09:00,18:00,60',
      '',
    ].join('\n');
    await writeFile(source, csv);
    assert.equal((await p.tool('attendance_check', { path: source })).text,
      'attendance check 2026-06-01..2026-06-02: 2 employee(s) / 3 day(s), 4.50h overtime; 3 violation(s) (1 missing punch, 1 over-limit day, 0 over-limit month, 1 short break)');
    const target = join(p.home, 'dsh-attendance-check', 'exports', 'attendance.csv');
    const result = await p.tool('attendance_export', { path: source, filename: 'attendance.csv' });
    const expected = [
      '员工,日期,上班,下班,休息分钟,日工时,加班小时,状态,问题',
      'Alice,2026-06-01,09:00,22:00,30,12.50,4.50,超限,E_ATT_OVER_LIMIT;E_ATT_REST_SHORT',
      'Alice,2026-06-02,22:00,次日 05:00,60,6.00,0.00,正常,',
      'Bob,2026-06-01,09:00,,60,0.00,0.00,缺卡,E_ATT_MISSING_PUNCH',
      '',
    ].join('\n');
    assert.equal(await readFile(target, 'utf8'), expected);
    assert.equal(result.text, `attendance CSV 3 row(s) -> ${target} (sha256 ${createHash('sha256').update(expected).digest('hex').slice(0, 12)}...)`);
    await writeFile(source, csv.replace('次日 05:00', '05:00'));
    await assert.rejects(p.tool('attendance_check', { path: source }), /E_ATT_TIME_INVALID/);
  });

test('market contract registry survives a host restart, classifies boundary dates and rejects persisted duplicates',
  { skip: !available(contracts) }, async t => {
    const first = await open(t, contracts);
    for (const [index, end] of ['2026-11-30', '2026-12-31', '2027-01-30'].entries()) {
      assert.equal((await first.tool('contract_ingest', {
        contract_no: `C-00${index + 1}`, counterparty: 'Maple, Sample', start_date: '2026-01-01', end_date: end,
        renewal_window_days: 30, owner: 'Ops', amount: 123.45,
      })).text, `registered C-00${index + 1} (registry total ${index + 1})`);
    }
    const registry = join(first.home, 'storages', 'dsh-contract-renewal', 'contracts.jsonl');
    const saved = await readFile(registry, 'utf8');
    assert.equal(saved.trim().split('\n').length, 3);
    await first.close();
    const p = await first.restart();
    assert.equal((await p.tool('contract_upcoming', { as_of: '2026-12-01', within_days: 90 })).text,
      'as of 2026-12-01: 1 expired / 1 in renewal window / 1 within 90d');
    const target = join(p.home, 'storages', 'dsh-contract-renewal', 'exports', 'renewals.csv');
    assert.equal((await p.tool('contract_report', { as_of: '2026-12-01', filename: 'renewals.csv' })).text,
      `CSV 3 row(s) -> ${target}`);
    assert.equal(await readFile(target, 'utf8'), [
      'contract_no,counterparty,start_date,end_date,renewal_window_days,owner,amount,days_left,status',
      'C-001,"Maple, Sample",2026-01-01,2026-11-30,30,Ops,123.45,-1,expired',
      'C-002,"Maple, Sample",2026-01-01,2026-12-31,30,Ops,123.45,30,in_renewal_window',
      'C-003,"Maple, Sample",2026-01-01,2027-01-30,30,Ops,123.45,60,expiring_soon',
      '',
    ].join('\n'));
    await assert.rejects(p.tool('contract_ingest', {
      contract_no: 'c-001', counterparty: 'Duplicate', start_date: '2026-01-01', end_date: '2026-12-31',
      renewal_window_days: 30, owner: 'Ops', amount: 1,
    }), /E_CONTRACT_DUPLICATE/);
    assert.equal(await readFile(registry, 'utf8'), saved);
  });

test('market FMEA reads original rules, resolves Chinese column aliases and reports only the wrong RPN row',
  { skip: !available(fmea) }, async t => {
    const p = await open(t, fmea);
    const row = { 失效模式: '密封泄漏', 严重度: 3, 发生频度: 4, 探测度: 5, RPN: 60 };
    const material = JSON.stringify({ item: '本地表格样例', rows: [
      { 序号: 7, ...row, RPN: 59 }, { 序号: 8, ...row },
    ] });
    const result = await p.tool('fmea_table_check', { material });
    assert.match(result.text, /统计：错误 0 · 提示 1 · 参考 0/);
    assert.match(result.text, /`FM-003` \[第7行 · 字段 rpn\].*填报 59.*3 × 4 × 5 = 60/);
    assert.doesNotMatch(result.text, /`FM-003` \[第8行/);
    assert.match(result.text, /`FM-004`：.*未配置/);
    assert.match(result.text, /`FM-006`：.*未配置/);
    const correct = await p.tool('fmea_table_check', { material: [
      'item: 本地表格样例', 'rows:', '  - 序号: 7', '    失效模式: 密封泄漏',
      '    严重度: 3', '    发生频度: 4', '    探测度: 5', '    RPN: 60',
    ].join('\n') });
    assert.match(correct.text, /统计：错误 0 · 提示 0 · 参考 0/);
    assert.match(correct.text, /本次执行的检查项未产生差异条目/);
    await assert.rejects(p.tool('fmea_table_check', { material: '{"rows":[]}' }), /rows 为空列表/);
  });
