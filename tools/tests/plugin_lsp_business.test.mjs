import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';
import { lspLoadHook } from '../../app/src/main/assets/plugin_host/compat-lsp.mjs';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const spec = ['dsh-lsp-actions-0.5.36.tgz',
  'sha512-xinoJ5kvTvZa06CAPNy3AGfWofTfFlhpBCDCT8HNGQDjUU0GXLpe+X4iaso38tOonE+0/xvi2juarIVBi2oAug=='];

test('market LSP executes original capability negotiation offline and preserves missing server boundaries across restart',
  { skip: !available(spec), timeout: 30_000 }, async t => {
    const record = { package: spec, starts: [], transcript: [], verified: false,
      scope: 'original-protocol-capability-check-only', serverContacted: false,
      diagnosticsVerified: false, writeToolsVerified: false, sandboxServiceProvided: false };
    t.after(async () => {
      if (!process.env.MAPLE_LSP_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_LSP_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_LSP_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
    });
    const first = await open(t, spec, async pkg => {
      record.originals = await originalHashes(pkg);
      assert.ok(Object.keys(record.originals).length > 100);
      assert.equal(record.originals['lib/index.js'], '13961cc2fb9d4d8ed507b25111d4b19b3b28eca623a0536ce5d47815690a2e6d');
      record.dependencies = stageLocked(pkg);
      assert.deepEqual(record.dependencies, { roots: {}, closure: {} });
    });
    let host = first;
    record.starts.push(host.init);
    assert.deepEqual(host.init.tools, []);
    assert.deepEqual(host.init.commands.map(command => command.name), ['lsp-check']);
    const request = async (op, params) => {
      try {
        const result = await host.request(op, params);
        record.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        record.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const raw = args => request('command', { name: 'lsp-check', args, sessionId: 'lsp-offline' });
    const check = async input => JSON.parse((await raw(input === undefined ? '' : JSON.stringify(input))).text);
    const status = await check();
    assert.deepEqual(status, { mode: 'caller-supplied-capability-check', serverContacted: false,
      services: { fs: false, subprocess: false, lsp: false, sandboxPolicy: false } });
    const none = await check({ capabilities: {} });
    assert.equal(none.positionEncoding, 'utf-16');
    assert.equal(none.pullDiagnostics, false);
    assert.equal(none.transientOpen, false);
    assert.deepEqual(Object.entries(none.actions).filter(([, value]) => value.supported).map(([key]) => key), ['diagnostics']);
    assert.deepEqual(none.rangeFormatting, { method: 'textDocument/rangeFormatting', supported: false });
    const capabilities = { positionEncoding: 'utf-8', diagnosticProvider: {}, textDocumentSync: { openClose: true },
      completionProvider: {}, documentSymbolProvider: true, workspaceSymbolProvider: false,
      signatureHelpProvider: {}, inlayHintProvider: true, documentFormattingProvider: false,
      documentRangeFormattingProvider: {}, codeActionProvider: {}, renameProvider: { prepareProvider: true } };
    const populated = await check({ capabilities });
    assert.equal(populated.serverContacted, false);
    assert.equal(populated.positionEncoding, 'utf-8');
    assert.equal(populated.pullDiagnostics, true);
    assert.equal(populated.transientOpen, true);
    assert.deepEqual(Object.entries(populated.actions).filter(([, value]) => value.supported).map(([key]) => key),
      ['diagnostics', 'completion', 'documentSymbol', 'signatureHelp', 'inlayHint', 'codeAction', 'rename']);
    assert.equal(populated.actions.completion.method, 'textDocument/completion');
    assert.equal(populated.rangeFormatting.supported, true);
    for (const value of [1, 2, { openClose: true }])
      assert.equal((await check({ capabilities: { textDocumentSync: value } })).transientOpen, true);
    for (const value of [0, 3, {}, { openClose: false }])
      assert.equal((await check({ capabilities: { textDocumentSync: value } })).transientOpen, false);
    assert.equal((await check({ capabilities: { positionEncoding: 'utf-32' } })).positionEncoding, 'utf-32');
    await assert.rejects(check({ capabilities: { positionEncoding: 'ascii' } }), /unsupported position encoding/);
    await assert.rejects(raw('{'), /JSON/);
    for (const input of [[], {}, { capabilities: [] }, { capabilities: {}, command: 'external-command' }])
      await assert.rejects(check(input), /Expected a JSON object with a capabilities object/);
    await assert.rejects(request('tool', { name: 'lsp_diagnostics', arguments: { file_path: 'synthetic.ts' } }), /No registered tool/);
    await assert.rejects(request('tool', { name: 'lsp_format', arguments: { file_path: 'synthetic.ts' } }), /No registered tool/);
    await host.close();
    host = await first.restart();
    record.starts.push(host.init);
    assert.deepEqual(await check(), status);
    assert.deepEqual(await check({ capabilities }), populated);
    assert.deepEqual((await request('status')).issues, []);
    await host.close();
    for (const [file, digest] of Object.entries(record.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    record.originalFilesUnchanged = true;
    record.sandboxCloseChecksPassed = true;

    const manifest = JSON.parse(await readFile(join(first.pkg, 'package.json'), 'utf8'));
    const entry = pathToFileURL(join(first.pkg, 'lib/index.js')).href;
    const source = await readFile(join(first.pkg, 'lib/index.js'));
    const hook = lspLoadHook(first.pkg, manifest);
    const next = () => ({ format: 'module', source });
    assert.notEqual(hook(entry, {}, next).source, source);
    assert.equal(hook(entry + '?other', {}, next).source, source);
    const changed = Buffer.concat([source, Buffer.from('\n')]);
    assert.equal(hook(entry, {}, () => ({ format: 'module', source: changed })).source, changed);
    for (const patch of [{ version: '0.5.37' }, { main: 'other.js' }, { exports: { '.': { import: './other.js' } } }])
      assert.equal(lspLoadHook(first.pkg, { ...manifest, ...patch }), undefined);
    record.originalProtocolFunctions = ['requestMethod', 'supportsAction', 'supportsPullDiagnostics',
      'supportsTransientOpen', 'negotiatePositionEncoding'];
    record.pinnedEntryGuardsVerified = true;
    record.verified = true;
  });
