import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { dirname, isAbsolute, join, relative, resolve } from 'node:path';
import test, { after } from 'node:test';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { tmpdir } from 'node:os';
import { businessEnv, stageLocked } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const assets = join(root, 'app/src/main/assets/plugin_host');
const peer = join(assets, 'compat-mcp-client.mjs');
const evidenceRoot = join(root, 'work/plugin-dev/audit23/round38/manager/peer/tests');
const sourceArchive = join(root, 'work/plugin-dev/audit23/round38/manager/peer/archives/dsh-mcp-client-0.3.0-rc.2.tgz');
const sourceSri = 'sha512-DIFASOR8iOAPC1icNaiAmaMRz2S3ugIzzQ/Ujx8dKoGyywC0XZ0csoUNE0pEb18EET4pL6A1DI1eVrhIuKrXqw==';
const offlinePreload = join(here, 'plugin_market_audit.offline.mjs');
const records = [];
const sha = value => createHash('sha256').update(value).digest('hex');

after(async () => {
  if (!process.env.MAPLE_MCP_TOOL_TEST_EVIDENCE) return;
  const target = resolve(process.env.MAPLE_MCP_TOOL_TEST_EVIDENCE);
  const within = relative(evidenceRoot, target);
  assert.ok(within && !within.startsWith('..') && !isAbsolute(within));
  await mkdir(dirname(target), { recursive: true });
  await writeFile(target, JSON.stringify({ records }, null, 2) + '\n');
});

test('MCP tool peer keeps the three exact release blocks and the published MIT license',
  { skip: !existsSync(sourceArchive) }, async () => {
    assert.equal('sha512-' + createHash('sha512').update(await readFile(sourceArchive)).digest('base64'), sourceSri);
    const read = path => {
      const result = spawnSync('tar', ['-xOf', sourceArchive, path], { maxBuffer: 4 * 1024 * 1024 });
      assert.equal(result.status, 0, result.error?.message ?? result.stderr.toString());
      return result.stdout;
    };
    const source = read('package/lib/index.js');
    const actual = await readFile(peer);
    const manifest = JSON.parse(read('package/package.json'));
    assert.equal(manifest.version, '0.3.0-rc.2');
    assert.equal(manifest.main, 'lib/index.js');
    const markers = [
      ['McpToolError', 'var McpToolError = class extends HarnessError {', '\n};', true],
      ['image-constants', '/** Raster formats supported by the durable attachment vocabulary. */', '\n/**\n* Derive the model-facing public name', false],
      ['tool-adapter-closure', '/** Keep a supported advertised schema; unsupported MCP vocabulary falls back to JsonValue. */', '\n//#endregion', false],
    ];
    const blocks = markers.map(([name, startMarker, endMarker, includeEnd]) => {
      const start = source.indexOf(startMarker);
      assert.notEqual(start, -1);
      let end = source.indexOf(endMarker, start);
      assert.notEqual(end, -1);
      if (includeEnd) end += Buffer.byteLength(endMarker);
      const data = source.subarray(start, end);
      assert.notEqual(actual.indexOf(data), -1, name);
      return { name, start, end, sha256: sha(data), data };
    });
    const header = Buffer.from('// Selected exact source blocks from @deepseek-ai/dsh-mcp-client@0.3.0-rc.2.\n' +
      '// MIT, Copyright (c) 2026 DeepSeek; see assets/licenses/dsh-go-runtime-peers-MIT.txt.\n' +
      "import { isDeepStrictEqual } from 'node:util';\n" +
      "import { specTypeSchemas } from '@modelcontextprotocol/client';\n" +
      "import { isImageAdmissionError } from '@deepseek-ai/dsh-attachment';\n" +
      "import { assertSupportedJsonSchema } from '@deepseek-ai/dsh-tools';\n" +
      "import { HarnessError } from '@deepseek-ai/dsh-error';\n\n");
    assert.deepEqual(actual, Buffer.concat([header,
      ...blocks.flatMap(block => [block.data, Buffer.from('\n\n')]),
      Buffer.from('export { createMcpToolDefinition };\n')]));
    assert.deepEqual(await readFile(join(assets, '../licenses/dsh-go-runtime-peers-MIT.txt')), read('package/LICENSE'));
    records.push({ case: 'exact-source-and-license', peerSha256: sha(actual), sourceSri,
      sourceSha256: sha(source), blocks: blocks.map(({ data, ...block }) => block), passed: true });
  });

const exercise = String.raw`
import assert from 'node:assert/strict';
import { registerHooks } from 'node:module';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
const [pkg, assets, scenario] = process.argv.slice(1);
for (const name of ['child', 'worker', 'addons']) assert.equal(process.permission.has(name), false);
assert.equal(process.permission.has('fs.read'), false);
assert.equal(process.permission.has('fs.write'), false);
const sdkParentURL = pathToFileURL(join(pkg, 'package.json')).href;
const peers = new Set(['cordis', 'schemastery', 'cosmokit', 'dsh-scope', 'dsh-tools',
  'dsh-attachment', 'dsh-error', 'dsh-llm', 'dsh-util-values', 'dsh-util-crypto',
  'dsh-brand', 'dsh-timeout', 'dsh-typert-protocol']);
registerHooks({ resolve(specifier, context, next) {
  if (specifier === '@modelcontextprotocol/client') {
    return next(specifier, { ...context, parentURL: sdkParentURL });
  }
  const name = specifier.startsWith('@deepseek-ai/') && specifier.slice(13);
  if (peers.has(name)) {
    const file = name === 'dsh-tools' ? 'compat-tools.mjs' : 'vendor/' + name + '.mjs';
    return next(pathToFileURL(join(assets, file)).href, context);
  }
  return next(specifier, context);
} });
const peer = await import(pathToFileURL(join(assets, 'compat-mcp-client.mjs')).href);
const sdk = await import('@modelcontextprotocol/client');
assert.deepEqual(Object.keys(peer), ['createMcpToolDefinition']);
const schema = sdk.specTypeSchemas.CallToolResult['~standard'];
assert.equal(schema.validate({ content: [{ type: 'text', text: 'valid' }] }).issues, undefined);
assert.ok(schema.validate({ content: [{ type: 'text', text: 17 }] }).issues.length > 0);
const reads = [], ctx = { get(name) { reads.push(name); } };
const exec = { signal: new AbortController().signal };
const base = { name: 'mcp__fixture__echo', rawName: 'echo', description: 'Local fixture',
  inputSchema: { type: 'object', properties: {} } };
let calls = 0;
const make = (result, options = {}) => peer.createMcpToolDefinition(ctx, { ...base,
  call: async (args, execution) => { calls++; assert.equal(execution, exec); return result; }, ...options });
if (scenario === 'text-structured') {
  const wire = { content: [{ type: 'text', text: 'first' }, { type: 'text', text: 'second' }], structuredContent: { count: 2 } };
  const outputSchema = { type: 'object', properties: { count: { type: 'integer' } }, required: ['count'], additionalProperties: false };
  const definition = make(wire, { outputSchema });
  const value = await definition.execute({}, exec);
  assert.deepEqual(value, wire);
  assert.equal(definition.name, base.name);
  assert.equal(definition.description, base.description);
  assert.deepEqual(definition.parameters, base.inputSchema);
  assert.deepEqual(definition.output.schema.properties.structuredContent, outputSchema);
  assert.deepEqual(definition.output.render({}, value), [{ type: 'text', text: 'first\nsecond' }]);
  assert.equal(definition.projectContent(exec, { value, isError: false }), undefined);
} else if (scenario === 'invalid-result') {
  const wire = { content: [{ type: 'text', text: 17 }] };
  assert.ok(schema.validate(wire).issues.length > 0);
  await assert.rejects(() => make(wire).execute({}, exec), error =>
    error.name === 'McpToolError' && error.code === 'MCP_INVALID_RESULT' && /invalid MCP result/.test(error.message));
} else if (scenario === 'mcp-error') {
  const wire = { content: [{ type: 'text', text: 'fixture tool failure' }], isError: true };
  assert.equal(schema.validate(wire).issues, undefined);
  await assert.rejects(() => make(wire).execute({}, exec), error =>
    error.name === 'McpToolError' && error.code === 'MCP_TOOL_ERROR' && error.message === 'fixture tool failure');
} else if (scenario === 'image-without-store') {
  const wire = { content: [{ type: 'text', text: 'before' },
    { type: 'image', mimeType: 'image/png', data: 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO/aHVEAAAAASUVORK5CYII=' },
    { type: 'text', text: 'after' }] };
  assert.equal(schema.validate(wire).issues, undefined);
  const definition = make(wire), value = await definition.execute({}, exec);
  assert.deepEqual(value, wire);
  const projected = definition.projectContent(exec, { value, isError: false });
  assert.equal(projected.length, 3);
  assert.deepEqual(projected[0], { type: 'text', text: 'before' });
  assert.match(projected[1].text, /image unavailable: image\/png; no attachment store is mounted/);
  assert.deepEqual(projected[2], { type: 'text', text: 'after' });
  assert.deepEqual(reads, ['attachments']);
  assert.equal(definition.projectContent(exec, { value, isError: false }), undefined);
} else if (scenario === 'task-required') {
  await assert.rejects(() => make({ content: [] }, { taskRequired: true }).execute({}, exec), error =>
    error.name === 'McpToolError' && error.code === 'MCP_UNSUPPORTED_TASK_EXECUTION');
  assert.equal(calls, 0);
} else throw Error('Unknown fixture scenario');
if (scenario !== 'task-required') assert.equal(calls, 1);
if (scenario !== 'image-without-store') assert.deepEqual(reads, []);
console.log(JSON.stringify({ scenario, passed: true, callbackCalls: calls, serviceReads: reads,
  sdkResolved: fileURLToPath(import.meta.resolve('@modelcontextprotocol/client')), sdkSchema: 'CallToolResult[~standard]',
  exports: Object.keys(peer), permission: { child: false, worker: false, addons: false, unrestrictedRead: false, unrestrictedWrite: false } }));
`;

test('exported MCP tool adapter uses the private pinned SDK with local callbacks under the existing offline restrictions',
  { skip: !existsSync(sourceArchive) }, async t => {
    const pkg = await mkdtemp(join(tmpdir(), 'maple-mcp-peer-'));
    t.after(() => rm(pkg, { recursive: true, force: true }));
    await writeFile(join(pkg, 'package.json'), JSON.stringify({ name: 'mcp-tool-peer-fixture', type: 'module',
      dependencies: { '@modelcontextprotocol/client': '2.4.0' } }));
    const { roots } = stageLocked(pkg);
    assert.deepEqual(roots, { '@modelcontextprotocol/client': '2.4.0' });
    const preloadedHash = sha(await readFile(offlinePreload));
    const assetHash = sha(await readFile(peer));
    for (const scenario of ['text-structured', 'invalid-result', 'mcp-error', 'image-without-store', 'task-required']) {
      await t.test(scenario, () => {
        const env = { ...businessEnv(pkg), MAPLE_AUDIT_HOST_URL: pathToFileURL(join(assets, 'host.mjs')).href,
          MAPLE_AUDIT_OFFLINE_IMPORTS: '1' };
        const result = spawnSync(process.execPath, ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
          '--allow-fs-read=' + assets, '--allow-fs-read=' + pkg, '--allow-fs-read=' + offlinePreload,
          '--import', pathToFileURL(offlinePreload).href, '--input-type=module', '--eval', exercise, pkg, assets, scenario],
        { cwd: pkg, env, encoding: 'utf8', windowsHide: true, timeout: 15000, maxBuffer: 1024 * 1024 });
        assert.equal(result.status, 0, result.error?.message ?? result.stderr);
        assert.match(result.stderr, /\[market-audit:sandbox\].*"childProcess":true.*"worker":true.*"addons":true.*"offlineImports":true/);
        assert.doesNotMatch(result.stderr, /\[market-audit:blocked\]/);
        const value = JSON.parse(result.stdout.trim());
        assert.equal(value.scenario, scenario);
        assert.ok(value.sdkResolved.startsWith(join(pkg, 'node_modules', '@modelcontextprotocol', 'client')));
        records.push({ ...value, sdkVersion: '2.4.0', offlinePreloadSha256: preloadedHash,
          peerSha256: assetHash, blockedSideEffectAttempts: 0, stderr: result.stderr });
      });
    }
    assert.equal(sha(await readFile(offlinePreload)), preloadedHash);
    assert.equal(sha(await readFile(peer)), assetHash);
  });
