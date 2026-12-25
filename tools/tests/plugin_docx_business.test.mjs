import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const docx = ['dsh-docx-redline-0.2.13.tgz',
  'sha512-2XfP7pqqp113eODiT6s5F0sUzqBSHapFsrsIbdtn+G0UX0VX52fVY+Tl/zE1cXbnEnfOmFzN0MCHfnya7I8FVQ=='];
const sha256 = value => createHash('sha256').update(value).digest('hex');

function python(source, args = [], input) {
  const result = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-B', '-X', 'utf8', '-c', source, ...args],
    { cwd: here, encoding: 'utf8', input: JSON.stringify(input) });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

function prepare(pkg) {
  const result = python(`
import csv, json, sys
from pathlib import Path
import plugin_market_audit as audit
with (audit.ROOT / 'docs/DSH_PLUGIN_MATRIX.csv').open(encoding='utf-8-sig', newline='') as stream:
    row, = [row for row in csv.DictReader(stream) if row['包名'] == 'dsh-docx-redline']
archive = audit.ROOT / 'work/dsh-go-audit-233/packages' / sys.argv[2]
assert row['精确版本'] == '0.2.13'
assert row['SHA512-SRI'] == sys.argv[3] == 'sha512-' + audit.digest(archive, 'sha512', 'base64')
directory = Path(sys.argv[1])
manifest = audit.read_json(directory / 'package.json')
assert (manifest['name'], manifest['version']) == ('dsh-docx-redline', '0.2.13')
closure = {}
roots = audit.stage_dependencies(directory, manifest['dependencies'], audit.locked_dependencies(), closure)
print(json.dumps({'roots': roots, 'closure': closure}))
`, [pkg, ...docx]);
  assert.deepEqual(result.roots, { 'fast-xml-parser': '5.11.2', fflate: '0.8.3', zod: '4.6.6' });
  assert.equal(result.closure['node_modules/fast-xml-parser/node_modules/xml-naming'], '0.3.0');
  assert.equal(result.closure['node_modules/fast-xml-parser/node_modules/fast-xml-builder/node_modules/xml-naming'], '0.1.0');
}

const ns = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main';
const documentXml = `<w:document xmlns:w="${ns}" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><w:body>
<w:p><w:r><w:t>Maple 合同</w:t></w:r></w:p>
<w:p><w:r><w:t xml:space="preserve">付款金额 </w:t></w:r><w:r><w:t>100.00</w:t></w:r><w:r><w:t xml:space="preserve"> 元</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:bookmarkStart w:id="1" w:name="delivery"/><w:r><w:t>交付计划</w:t><w:tab/><w:t>第一期</w:t><w:br/><w:t>验收后生效</w:t></w:r><w:bookmarkEnd w:id="1"/></w:p>
<w:p><w:del w:id="1" w:author="Reviewer A"><w:r><w:delText>旧修订文本</w:delText></w:r></w:del><w:ins w:id="2" w:author="Reviewer A"><w:r><w:t>新条款</w:t></w:r></w:ins><w:ins w:id="3" w:author="Reviewer B"><w:r><w:t>补充说明</w:t></w:r></w:ins></w:p>
<w:p><w:fldSimple w:instr="DATE"><w:r><w:t>2026-12-24</w:t></w:r></w:fldSimple><w:r><w:instrText> PAGE </w:instrText></w:r><w:r><w:t>1</w:t></w:r></w:p>
<w:p><w:commentRangeStart w:id="0"/><w:hyperlink r:id="rWeb"><w:r><w:t>条款链接</w:t></w:r></w:hyperlink><w:commentRangeEnd w:id="0"/><w:r><w:commentReference w:id="0"/><w:footnoteReference w:id="2"/></w:r></w:p>
<w:tbl><w:tr><w:tc><w:p><w:r><w:t>原始单元格</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>重复条款</w:t></w:r></w:p></w:tc></w:tr><w:tr><w:tc><w:p><w:r><w:t>验收负责人</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>重复条款</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
<w:sectPr><w:headerReference w:type="default" r:id="rHeader"/><w:footerReference w:type="default" r:id="rFooter"/></w:sectPr>
</w:body></w:document>`;
const relationships = `<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">${[
  ['rHeader', 'header', 'header1.xml'], ['rFooter', 'footer', 'footer1.xml'], ['rStyles', 'styles', 'styles.xml'],
  ['rNumbering', 'numbering', 'numbering.xml'], ['rNotes', 'footnotes', 'footnotes.xml'], ['rComments', 'comments', 'comments.xml'],
].map(([id, type, target]) => `<Relationship Id="${id}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/${type}" Target="${target}"/>`).join('')}
<Relationship Id="rWeb" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="https://offline.invalid/contract" TargetMode="External"/></Relationships>`;

function parts(xml = documentXml) {
  const types = [['document', 'document'], ['styles', 'styles'], ['numbering', 'numbering'], ['comments', 'comments'],
    ['footnotes', 'footnotes'], ['header1', 'header'], ['footer1', 'footer']];
  return {
    '[Content_Types].xml': `<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>${types.map(([name, type]) => `<Override PartName="/word/${name}.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.${type}${name === 'document' ? '.main' : ''}+xml"/>`).join('')}</Types>`,
    '_rels/.rels': '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rDoc" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>',
    'word/document.xml': xml,
    'word/_rels/document.xml.rels': relationships,
    'word/styles.xml': `<w:styles xmlns:w="${ns}"><w:style w:type="paragraph" w:styleId="Normal"/><w:style w:type="paragraph" w:styleId="Heading1"/></w:styles>`,
    'word/numbering.xml': `<w:numbering xmlns:w="${ns}"><w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/></w:lvl></w:abstractNum><w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num></w:numbering>`,
    'word/header1.xml': `<w:hdr xmlns:w="${ns}"><w:p><w:r><w:t>合同页眉</w:t></w:r></w:p></w:hdr>`,
    'word/footer1.xml': `<w:ftr xmlns:w="${ns}"><w:p><w:r><w:t>合同页脚</w:t></w:r></w:p></w:ftr>`,
    'word/comments.xml': `<w:comments xmlns:w="${ns}"><w:comment w:id="0" w:author="Reviewer A"><w:p><w:r><w:t>核对金额</w:t></w:r></w:p></w:comment></w:comments>`,
    'word/footnotes.xml': `<w:footnotes xmlns:w="${ns}"><w:footnote w:id="2"><w:p><w:r><w:t>交付说明</w:t></w:r></w:p></w:footnote></w:footnotes>`,
  };
}

function writeDocx(file, entries, extra = {}) {
  return python(`
import json, sys, zipfile
value = json.load(sys.stdin)
with zipfile.ZipFile(sys.argv[1], 'w', compression=zipfile.ZIP_DEFLATED) as archive:
    for name, text in value['entries'].items():
        info = zipfile.ZipInfo(name, (2026, 12, 24, 0, 0, 0))
        archive.writestr(info, text.encode(), compress_type=zipfile.ZIP_DEFLATED)
    if value['extra'].get('bytes'):
        archive.writestr('word/oversize.xml', b'x' * value['extra']['bytes'])
    for index in range(value['extra'].get('entries', 0)):
        archive.writestr(f'customXml/item{index}.xml', '<x/>')
print('null')
`, [file], { entries, extra });
}

function inspectZip(file) {
  return python(`
import hashlib, json, sys, zipfile
import xml.etree.ElementTree as ET
with zipfile.ZipFile(sys.argv[1]) as archive:
    entries = {name: archive.read(name) for name in archive.namelist()}
xml = entries['word/document.xml'].decode()
try:
    root, parse_error = ET.fromstring(xml), None
except ET.ParseError as error:
    root, parse_error = None, str(error)
print(json.dumps({'parts': {name: {'size': len(data), 'sha256': hashlib.sha256(data).hexdigest()} for name, data in entries.items()},
                  'xml': xml, 'parse_error': parse_error,
                  'runs': [node.text or '' for node in root.iter('{${ns}}t')] if root is not None else []}))
`, [file]);
}

async function inspect(p, file) {
  const result = await p.tool('doc_inspect', { path: file, entity_id: 'CONTRACT-OFFLINE' });
  const match = /^inspected ([0-9A-Z]{20}) \((\d+) B\):/.exec(result.text);
  assert.ok(match, result.text);
  assert.equal(Number(match[2]), (await readFile(file)).length);
  return match[1];
}

test('market DOCX tools preserve every untouched OOXML part, compare visible text and restore inspected originals after restart',
  { skip: !available(docx) }, async t => {
    const first = await open(t, docx, prepare);
    assert.deepEqual(first.init.tools.map(tool => tool.function.name), [
      'doc_inspect', 'doc_roundtrip', 'redline_diff', 'doc_replace_text', 'doc_change_summary', 'doc_relationship_check',
    ]);
    const base = join(first.pkg, 'contract.docx'), target = join(first.pkg, 'target.docx');
    const hidden = join(first.pkg, 'hidden-only.docx'), duplicate = join(first.pkg, 'copy.docx');
    writeDocx(base, parts());
    writeDocx(duplicate, parts());
    writeDocx(target, parts(documentXml.replace('100.00', '125.50').replace('原始单元格', '已调整单元格')
      .replace('<w:sectPr>', '<w:p><w:r><w:t>附录确认</w:t></w:r></w:p><w:sectPr>')));
    writeDocx(hidden, parts(documentXml.replace('旧修订文本', '删除内容变更').replace(' PAGE ', ' NUMPAGES ')));
    const before = await readFile(base), sourceZip = inspectZip(base);
    const baseId = await inspect(first, base), targetId = await inspect(first, target), hiddenId = await inspect(first, hidden);
    assert.equal(await inspect(first, duplicate), baseId);
    assert.equal((await first.tool('doc_roundtrip', { doc_id: baseId })).text,
      `roundtrip ${baseId}: part-wise identical (10 parts)`);
    const output = join(first.home, 'storages', 'dsh-docx-redline');
    assert.deepEqual(await readFile(join(output, 'roundtrip', `${baseId}.docx`)), before);
    assert.deepEqual(inspectZip(join(output, 'roundtrip', `${baseId}.docx`)).parts, sourceZip.parts);
    assert.equal((await first.tool('redline_diff', { base_doc_id: baseId, target_doc_id: targetId })).text, 'diff +3 -2');
    assert.equal((await first.tool('redline_diff', { base_doc_id: targetId, target_doc_id: baseId })).text, 'diff +2 -3');
    assert.equal((await first.tool('redline_diff', { base_doc_id: baseId, target_doc_id: hiddenId })).text, 'diff +0 -0');
    assert.equal((await first.tool('doc_change_summary', { path: base })).text, 'revisions 3 (ins 2 / del 1)');
    assert.equal((await first.tool('doc_relationship_check', { path: base })).text, 'relationships 7, issues 0');

    const replacement = '125.50 & <核定> $& $1 $`';
    const replaced = join(output, 'outputs', '.._approved.docx');
    assert.equal((await first.tool('doc_replace_text', { doc_id: baseId, find: '100.00', replace: replacement,
      output_name: '../approved' })).text, `replaced 1 run -> ${replaced}`);
    const edited = inspectZip(replaced);
    assert.equal(edited.parse_error, null);
    assert.ok(edited.runs.includes(replacement));
    assert.equal(edited.xml, documentXml.replace('<w:t>100.00</w:t>', () => '<w:t>125.50 &amp; &lt;核定&gt; $&amp; $1 $`</w:t>'));
    assert.deepEqual(Object.keys(edited.parts).sort(), Object.keys(sourceZip.parts).sort());
    for (const [name, part] of Object.entries(sourceZip.parts))
      if (name !== 'word/document.xml') assert.deepEqual(edited.parts[name], part, name);
    assert.notEqual(edited.parts['word/document.xml'].sha256, sourceZip.parts['word/document.xml'].sha256);
    assert.deepEqual(await readFile(base), before);
    const replacedId = await inspect(first, replaced);
    assert.equal((await first.tool('redline_diff', { base_doc_id: baseId, target_doc_id: replacedId })).text, 'diff +1 -1');
    await first.close();

    const stored = JSON.parse(await readFile(join(first.pkg, '.maple-data', 'domains', 'docx.json'), 'utf8'));
    assert.equal(Object.keys(stored.tables.documents).length, 4);
    const record = stored.tables.documents[baseId];
    assert.equal(record.source_sha256, sha256(before));
    assert.equal(record.entity_id, 'CONTRACT-OFFLINE');
    assert.equal(record.lifecycle, 'roundtripped');
    assert.deepEqual(record.structure, { paragraphs: 10, tables: 1, table_rows: 2, table_cells: 4,
      headers: 1, footers: 1, footnotes: 1, comments: 1, fields: 2, bookmarks: 1, numbered_paragraphs: 1, sections: 1, styles: 2 });
    assert.deepEqual(record.warnings, []);
    assert.deepEqual(Object.fromEntries(record.parts.map(({ name, ...part }) => [name, part])), sourceZip.parts);
    assert.deepEqual(record.roundtrip, { input_sha256: sha256(before), output_sha256: sha256(before), zero_diff: true,
      parts_compared: 10, missing_parts: [], extra_parts: [], hash_mismatch: [], checked_at: record.roundtrip.checked_at });
    assert.match(record.evidence_sha256, /^[a-f0-9]{64}$/);
    assert.deepEqual(await readFile(record.source_path), before);
    await rm(base);
    await rm(target);
    await rm(hidden);
    const restored = await first.restart();
    assert.equal(await inspect(restored, duplicate), baseId);
    assert.equal((await restored.tool('redline_diff', { base_doc_id: baseId, target_doc_id: targetId })).text, 'diff +3 -2');
    assert.equal((await restored.tool('doc_roundtrip', { doc_id: baseId })).text,
      `roundtrip ${baseId}: part-wise identical (10 parts)`);
    assert.deepEqual(await readFile(join(output, 'roundtrip', `${baseId}.docx`)), before);
  });

test('market DOCX guards ambiguous writes and package limits, and exposes the original XML control-character write defect',
  { skip: !available(docx) }, async t => {
    const p = await open(t, docx, prepare);
    const file = join(p.pkg, 'boundary.docx');
    writeDocx(file, parts());
    const id = await inspect(p, file), before = await readFile(file);
    const outDir = join(p.home, 'storages', 'dsh-docx-redline', 'outputs');
    for (const [find, replace, reason] of [['', 'x', /find must not be empty/], ['absent', 'x', /found 0/],
      ['重复条款', 'x', /found 2/], ['付款金额 100.00 元', 'x', /found 0/]]) {
      await assert.rejects(p.tool('doc_replace_text', { doc_id: id, find, replace, output_name: 'failed.docx' }),
        error => /E_DOC_WRITE_UNSUPPORTED/.test(error.message) && reason.test(error.message), reason.source);
    }
    await assert.rejects(readdir(outDir), { code: 'ENOENT' });
    // Original 0.2.13 accepts XML 1.0-forbidden U+0001 despite its write validator.
    // Pin the observed success and independently prove the generated document is malformed.
    const malformed = join(outDir, 'control-character.docx');
    assert.equal((await p.tool('doc_replace_text', { doc_id: id, find: '100.00', replace: 'bad\u0001text',
      output_name: 'control-character.docx' })).text, `replaced 1 run -> ${malformed}`);
    const corrupt = inspectZip(malformed);
    assert.match(corrupt.parse_error, /not well-formed \(invalid token\)/);
    assert.ok(corrupt.xml.includes('<w:t>bad\u0001text</w:t>'));
    assert.deepEqual(await readdir(outDir), ['control-character.docx']);
    await assert.rejects(p.tool('doc_roundtrip', { doc_id: 'MISSING' }), /E_DOC_DOC_NOT_FOUND/);
    await assert.rejects(p.tool('redline_diff', { base_doc_id: id, target_doc_id: 'MISSING' }), /E_DOC_DOC_NOT_FOUND/);
    await assert.rejects(p.tool('doc_replace_text', { doc_id: 'MISSING', find: '100.00', replace: '1' }), /E_DOC_DOC_NOT_FOUND/);
    await assert.rejects(p.tool('doc_inspect', { path: join(p.pkg, 'missing.docx') }), /E_DOC_FILE_UNREADABLE/);
    await assert.rejects(p.tool('doc_inspect', { path: p.pkg }), /E_DOC_FILE_UNREADABLE/);
    const invalid = join(p.pkg, 'invalid.docx');
    for (const bytes of [Buffer.alloc(0), Buffer.from('not a ZIP')]) {
      await writeFile(invalid, bytes);
      await assert.rejects(p.tool('doc_inspect', { path: invalid }), /E_DOC_(?:FILE_)?UNREADABLE/);
    }
    for (const entries of [{ 'word/document.xml': documentXml }, { '[Content_Types].xml': '<Types/>' },
      { ...parts(), 'word/document.xml': `<w:document xmlns:w="${ns}"/>` }]) {
      writeDocx(invalid, entries);
      await assert.rejects(p.tool('doc_inspect', { path: invalid }), /E_DOC_UNREADABLE/);
    }
    for (const extra of [{ bytes: 4 * 1024 * 1024 + 1 }, { bytes: 1024 * 1024 + 1 }, { entries: 991 }]) {
      writeDocx(invalid, parts(), extra);
      await assert.rejects(p.tool('doc_inspect', { path: invalid }), /E_DOC_ZIP_LIMIT/);
    }
    const outside = join(p.pkg, '..', 'workspaces-package', 'outside.docx');
    writeDocx(outside, parts());
    for (const name of ['doc_inspect', 'doc_change_summary', 'doc_relationship_check'])
      await assert.rejects(p.tool(name, { path: outside }), /E_DOC_PATH_NOT_ALLOWED/);
    const broken = parts(documentXml.replace('r:id="rWeb"', 'r:id="rMissing"'));
    delete broken['word/header1.xml'];
    writeDocx(invalid, broken);
    assert.equal((await p.tool('doc_relationship_check', { path: invalid })).text, 'relationships 7, issues 2');
    assert.deepEqual(await readFile(file), before);
    await p.close();
    const stored = JSON.parse(await readFile(join(p.pkg, '.maple-data', 'domains', 'docx.json'), 'utf8'));
    assert.deepEqual(Object.keys(stored.tables.documents), [id]);
    assert.equal(stored.tables.documents[id].lifecycle, 'inspected');
  });
