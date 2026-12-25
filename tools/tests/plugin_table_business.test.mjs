import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { inflateRawSync } from 'node:zlib';
import test from 'node:test';
import { businessEnv, preload } from './plugin_business_helpers.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const host = join(root, 'app/src/main/assets/plugin_host/host.mjs');
const table = ['work/plugin-dev/vendor23/dsh-table-ingest-0.2.18.tgz',
  'sha512-JO7kjeot9m+bZIeuSnsiCiTWy/YitI5T2T5Xpn9Mcp5CTAuroRytxIujWT4VYgCHB3ieml9laxQRNMv3eK1Hqw=='];
const bid = ['work/dsh-go-audit-233/packages/dsh-bid-health-check-0.1.15.tgz',
  'sha512-hXE6BIeysYc1mHJ3uvHqihGu08RW3mrDqttQPXrJkeqfs8T3EkgbD25c2zWcSc0LFY9NoYK4+76fMwfxVtRLYA=='];
const excel = ['work/dsh-go-audit-233/packages/dsh-excel-reconcile-0.1.17.tgz',
  'sha512-B9YM+PLWu8pcys/dsew14umVL3mhiJSblNFyYoPX9t3BnewYwIIj7AkyS7bYkQfZsFvtBJebqzTUUF44C3ZG2w=='];
const available = spec => [spec, table].every(([path]) => existsSync(join(root, path)));
const sha256 = data => createHash('sha256').update(data).digest('hex');
async function hashes(directory) {
  const files = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) files.push(...await hashes(path));
    else files.push([path, sha256(await readFile(path))]);
  }
  return files;
}

async function unpack([source, integrity], directory, strip = false) {
  const archive = join(root, source);
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), integrity);
  const result = spawnSync('tar', ['-xf', archive, ...(strip ? ['--strip-components=1'] : []), '-C', directory], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
}

async function open(t, spec) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-table-business-'));
  const pkg = join(dir, 'package');
  let close = async () => {};
  let originals = [];
  t.after(async () => {
    try {
      await close();
      for (const [path, hash] of originals) assert.equal(sha256(await readFile(path)), hash, path);
    } finally { await rm(dir, { recursive: true, force: true }); }
  });
  await unpack(spec, dir);
  const dependency = join(pkg, 'node_modules/dsh-table-ingest');
  await mkdir(dependency, { recursive: true });
  await unpack(table, dependency, true);
  originals = await hashes(pkg);
  const env = businessEnv(pkg);
  const args = ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
    '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href];
  const preflight = spawnSync(process.execPath, [...args, '--input-type=module', '--eval',
    `import assert from 'node:assert/strict';
     await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
     assert.throws(() => fetch('https://invalid.example/'), /Offline plugin test blocked/);
     assert.equal(process.permission.has('child'), false);
     assert.equal(process.permission.has('worker'), false);
     assert.equal(process.permission.has('addons'), false);`], { cwd: pkg, env, encoding: 'utf8' });
  assert.equal(preflight.status, 0, preflight.stderr);
  const child = spawn(process.execPath, [...args, host, pkg], { cwd: pkg, env, stdio: ['pipe', 'pipe', 'pipe'] });
  let serial = 0, stderr = '', closing;
  const pending = new Map();
  child.stderr.on('data', data => { stderr += data; });
  const exit = new Promise(resolve => child.once('exit', resolve));
  child.once('exit', code => {
    for (const item of pending.values()) { clearTimeout(item.timer); item.reject(Error(`host exited ${code}: ${stderr}`)); }
    pending.clear();
  });
  createInterface({ input: child.stdout }).on('line', line => {
    const response = JSON.parse(line), item = pending.get(response.id);
    if (!item) return;
    clearTimeout(item.timer);
    pending.delete(response.id);
    if (response.error) item.reject(Error(response.error)); else item.resolve(response.result);
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  close = () => closing ??= (async () => { child.stdin.end(); await exit; })();
  const init = await request('init');
  assert.deepEqual(init.issues, []);
  const allowed = spec === bid ? 'bid_health_check' : 'excel_reconcile';
  assert.deepEqual(init.tools.map(tool => tool.function.name), [allowed]);
  return { pkg, tool: args => request('tool', { name: allowed, arguments: args, sessionId: 'table-synthetic' }) };
}

test('original bid tool parses a real DOCX and distinguishes response, heading, missing text and blocked requirements',
  { skip: !available(bid) }, async t => {
    const p = await open(t, bid);
    const pack = join(p.pkg, 'requirements.json'), file = join(p.pkg, 'bid.docx');
    const paragraphs = ['本地交付服务方案：我们安排独立交付团队，分阶段完成部署和验收。', '项目维护支持'];
    const fixture = spawnSync(process.platform === 'win32' ? 'py' : 'python3', ['-X', 'utf8', '-c',
      "import sys,json,zipfile,html; p=json.load(sys.stdin); xml='<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>'+''.join('<w:p><w:r><w:t>'+html.escape(s)+'</w:t></w:r></w:p>' for s in p)+'</w:body></w:document>'; z=zipfile.ZipFile(sys.argv[1],'w'); z.writestr('word/document.xml',xml); z.close()",
      file], { input: JSON.stringify(paragraphs), encoding: 'utf8', env: businessEnv(p.pkg) });
    assert.equal(fixture.status, 0, fixture.stderr);
    await writeFile(pack, JSON.stringify({ items: [
      { id: 'R1', title: '本地交付服务方案', tier: 'A' }, { id: 'R2', title: '项目维护支持', tier: 'B' },
      { id: 'R3', title: '没有出现的独特验收词', tier: 'A' }, { id: 'R4', title: '本地交付服务方案', tier: 'C' },
    ] }));
    const before = sha256(await readFile(file));
    const result = await p.tool({ pack, file });
    assert.match(result.text, /看起来有响应 1 · 响应可疑 1 · 定位不到 1/);
    assert.match(result.text, /因采购文件侧未解决而无法核对：1 条/);
    assert.match(result.text, /第 1 段[\s\S]*本地交付服务方案：我们安排独立交付团队/);
    assert.match(result.text, /只匹配到一行标题/);
    assert.match(result.text, /\*\*R3\*\* 没有出现的独特验收词/);
    assert.equal(sha256(await readFile(file)), before);
    await writeFile(pack, '{"items":[]}');
    await assert.rejects(p.tool({ pack, file }), /items 为空/);
  });

test('original reconciliation tool uses decimal tolerance, skips duplicate keys and writes a five-sheet XLSX',
  { skip: !available(excel) }, async t => {
    const p = await open(t, excel);
    const fileA = join(p.pkg, 'a.csv'), fileB = join(p.pkg, 'b.csv'), outFile = join(p.pkg, 'difference.xlsx');
    const left = 'id,customer,amount\nA1,"Maple, North",12.30\nA2,Beta,100.00\nA3,OnlyA,4.00\nA5,Duplicate,10\nA5,Duplicate,20\n';
    const right = 'id,customer,amount\nA1,"Maple, North",12.30000000001\nA2,Beta,101.00\nA4,OnlyB,5.00\nA5,Duplicate,99\n';
    await writeFile(fileA, left);
    await writeFile(fileB, right);
    const jsonConfig = { a: { table: 'A', keys: ['id'] }, b: { table: 'B', keys: ['id'] }, join: 'full',
      compare: [{ a: 'customer', kind: 'text' }, { a: 'amount', kind: 'number', abs: 0.01 }] };
    // This original version advertises JSON, but its runtime only parses block YAML.
    await assert.rejects(p.tool({ fileA, fileB, config: JSON.stringify(jsonConfig), outFile }), /对账配置无法解析/);
    const config = [
      'a:', '  table: A', '  keys:', '    - id', 'b:', '  table: B', '  keys:', '    - id',
      'join: full', 'compare:', '  - a: customer', '    kind: text',
      '  - a: amount', '    kind: number', '    abs: 0.01',
    ].join('\n');
    const result = await p.tool({ fileA, fileB, config, outFile });
    assert.match(result.text, /结果统计：错误 2 · 提示 2 · 参考 0 · 共 4 条/);
    for (const row of ['A 表行数 | 5', 'B 表行数 | 4', '已匹配 | 2', '只在 A | 1', '只在 B | 1', '主键重复（未比较） | 1'])
      assert.ok(result.text.includes('| ' + row + ' |'), row);
    assert.equal((result.text.match(/\*\* —/g) ?? []).length, 4);
    assert.match(result.text, /number-diff[\s\S]*相差 -1\.00（容差 0\.01）/);
    assert.doesNotMatch(result.text, /主键：`a1`/);
    const workbook = await readFile(outFile);
    assert.equal(workbook.readUInt32LE(), 0x04034b50);
    const entries = new Map();
    for (let offset = 0; workbook.readUInt32LE(offset) === 0x04034b50;) {
      const compression = workbook.readUInt16LE(offset + 8);
      assert.ok([0, 8].includes(compression));
      const length = workbook.readUInt32LE(offset + 18), nameLength = workbook.readUInt16LE(offset + 26);
      const start = offset + 30 + nameLength + workbook.readUInt16LE(offset + 28);
      const bytes = workbook.subarray(start, start + length);
      entries.set(workbook.subarray(offset + 30, offset + 30 + nameLength).toString(),
        (compression === 8 ? inflateRawSync(bytes) : bytes).toString());
      offset = start + length;
    }
    assert.equal([...entries.keys()].filter(name => /^xl\/worksheets\/sheet\d+\.xml$/.test(name)).length, 5);
    assert.match(entries.get('xl/workbook.xml'), /汇总[\s\S]*差异明细[\s\S]*仅A存在[\s\S]*仅B存在[\s\S]*合并结果/);
    assert.match(entries.get('xl/sharedStrings.xml'), /number-diff[\s\S]*missing-in-b[\s\S]*missing-in-a/);
    assert.equal(await readFile(fileA, 'utf8'), left);
    assert.equal(await readFile(fileB, 'utf8'), right);
    await assert.rejects(p.tool({ fileA, fileB, config: config.replace('- id', '- missing_key'), outFile }), /A 表没有主键列/);
  });
