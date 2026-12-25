import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { businessEnv, preload } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const host = resolve(here, '../../app/src/main/assets/plugin_host/host.mjs');
const fixture = String.raw`
import { defineTool } from '@deepseek-ai/dsh-tools';
let projections = 0;
const text = value => [{ type: 'text', text: value }];
export function apply(ctx) {
  ctx.tools.register(defineTool({
    name: 'typed_invalid', description: 'Synthetic output-contract boundary',
    parameters: { kind: { type: 'string', required: true } },
    output: {
      schema: { type: 'object', additionalProperties: false,
        properties: { count: { type: 'integer', required: true } } },
      render(_args, value) { projections++; return text('MODEL_COUNT:' + value.count); },
      presentationMeta() { projections++; return { source: 'UI_COUNT' }; },
    },
    async execute({ kind }) {
      if (kind === 'missing') return { privateValue: 'PRIVATE_INVALID_VALUE' };
      if (kind === 'type') return { count: 'PRIVATE_INVALID_VALUE' };
      if (kind === 'extra') return { count: 1, privateValue: 'PRIVATE_INVALID_VALUE' };
      if (kind === 'undefined') return { count: 1, omitted: undefined };
      if (kind === 'nan') return { count: NaN };
      if (kind === 'infinity') return { count: Infinity };
      if (kind === 'negative-zero') return { count: -0 };
      if (kind === 'bigint') return { count: 1n };
      if (kind === 'cycle') { const value = { count: 1 }; value.self = value; return value; }
      return { count: 1 };
    },
  }));
  ctx.tools.register({ name: 'projection_calls', execute: async () => String(projections) });

  // A direct registration supplies raw JSON Schema; its fields are canonical
  // business data, even when their names resemble the legacy result envelope.
  ctx.tools.register({
    name: 'typed_business_fields',
    output: {
      schema: { type: 'object', additionalProperties: false, required: ['isError', 'presentationMeta', 'content'],
        properties: { isError: { type: 'boolean' },
          presentationMeta: { type: 'object', additionalProperties: false, required: ['private'],
            properties: { private: { type: 'string' } } },
          content: { type: 'array', items: { type: 'string' } } } },
      render: () => text('MODEL_BUSINESS_SUCCESS'),
    },
    execute: async () => ({ isError: true, presentationMeta: { private: 'PRIVATE_BUSINESS_META' },
      content: ['PRIVATE_BUSINESS_CONTENT'] }),
  });

  ctx.tools.register(defineTool({
    name: 'typed_explicit_meta', description: 'Synthetic separate model and UI projections', parameters: {},
    output: {
      schema: { type: 'object', additionalProperties: false, properties: {
        count: { type: 'integer', required: true }, isError: { type: 'boolean', required: true },
        presentationMeta: { type: 'object', required: true, additionalProperties: false,
          properties: { private: { type: 'string', required: true } } },
      } },
      render(_args, value) {
        return text('MODEL_EXPLICIT:' + value.count + ':' +
          (Object.isFrozen(value) && Object.isFrozen(value.presentationMeta) ? 'frozen' : 'mutable'));
      },
      presentationMeta: () => ({ uiOnly: 'UI_EXPLICIT_ONLY', nested: { count: 7 } }),
    },
    execute: async () => ({ count: 7, isError: true, presentationMeta: { private: 'PRIVATE_CANONICAL_META' } }),
  }));

  ctx.tools.register({ name: 'legacy_string', execute: async () => 'LEGACY_STRING' });
  ctx.tools.register({ name: 'legacy_blocks', execute: async () => text('LEGACY_A').concat(text('LEGACY_B')) });
  ctx.tools.register({ name: 'legacy_envelope', execute: async () => ({
    content: text('LEGACY_ERROR'), isError: true, presentationMeta: { uiOnly: 'LEGACY_UI' },
  }) });
  ctx.tools.register({ name: 'legacy_private_meta', execute: async () => ({
    content: text('LEGACY_PRIVATE_META'), _meta: { uiOnly: 'LEGACY_PRIVATE_UI' },
  }) });
  ctx.tools.register({ name: 'legacy_json', execute: async () => ({ answer: 42 }) });
}
`;

async function open(t) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-typed-output-'));
  const pkg = join(dir, 'package');
  let close = async () => {};
  t.after(async () => { try { await close(); } finally { await rm(dir, { recursive: true, force: true }); } });
  await mkdir(pkg);
  await writeFile(join(pkg, 'package.json'), JSON.stringify({
    name: 'maple-typed-output-fixture', version: '1.0.0', type: 'module', main: 'index.mjs',
    dsh: { bundle: { patch: './cordis.patch.yml' } },
  }));
  await writeFile(join(pkg, 'cordis.patch.yml'), '- insert:\n    - name: maple-typed-output-fixture\n');
  await writeFile(join(pkg, 'index.mjs'), fixture);
  const child = spawn(process.execPath, ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
    '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href, host, pkg],
  { cwd: pkg, env: businessEnv(pkg), stdio: ['pipe', 'pipe', 'pipe'] });
  const pending = new Map();
  let serial = 0, stderr = '', closing;
  const exit = new Promise(resolve => child.once('exit', resolve));
  child.stderr.on('data', data => { stderr += data; });
  const fail = error => {
    for (const item of pending.values()) { clearTimeout(item.timer); item.reject(error); }
    pending.clear();
  };
  child.once('error', fail);
  child.once('exit', code => fail(Error('host exited ' + code + ': ' + stderr)));
  createInterface({ input: child.stdout }).on('line', line => {
    let response;
    try { response = JSON.parse(line); } catch { fail(Error('Non-protocol stdout: ' + line)); return; }
    const item = pending.get(response.id);
    if (!item) return;
    clearTimeout(item.timer);
    pending.delete(response.id);
    if (response.error) item.reject(Error(response.error)); else item.resolve(response.result);
  });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const timer = setTimeout(() => { pending.delete(id); reject(Error(op + ' timed out: ' + stderr)); }, 10000);
    pending.set(id, { resolve, reject, timer });
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  close = () => closing ??= (async () => { child.stdin.end(); await exit; })();
  const init = await request('init');
  assert.deepEqual(init.issues, []);
  assert.equal(init.tools.length, 9);
  return { tool: (name, args = {}) => request('tool', { name, arguments: args,
    callId: 'typed-output-' + name, sessionId: 'typed-output-offline' }) };
}

test('real host blocks invalid typed values before either output projector runs', async t => {
  const p = await open(t);
  for (const kind of ['missing', 'type', 'extra', 'undefined', 'nan', 'infinity', 'negative-zero', 'bigint', 'cycle']) {
    await assert.rejects(p.tool('typed_invalid', { kind }), error => {
      assert.doesNotMatch(error.message, /PRIVATE_INVALID_VALUE|MODEL_COUNT|UI_COUNT/);
      return true;
    }, kind);
    assert.equal((await p.tool('projection_calls')).text, '0', kind);
  }
  assert.deepEqual(await p.tool('typed_invalid', { kind: 'valid' }), { text: 'MODEL_COUNT:1', meta: { source: 'UI_COUNT' } });
  assert.equal((await p.tool('projection_calls')).text, '2');
});

test('typed canonical isError, content and presentationMeta fields remain business data', async t => {
  const result = await (await open(t)).tool('typed_business_fields');
  assert.equal(result.text, 'MODEL_BUSINESS_SUCCESS');
  assert.notEqual(result.isError, true);
  assert.equal(Object.hasOwn(result, 'meta'), false);
  assert.equal(Object.hasOwn(result, 'value'), false);
  assert.doesNotMatch(JSON.stringify(result), /PRIVATE_BUSINESS_/);
});

test('real host freezes canonical typed values and keeps explicit UI metadata out of model text', async t => {
  const result = await (await open(t)).tool('typed_explicit_meta');
  assert.equal(result.text, 'MODEL_EXPLICIT:7:frozen');
  assert.notEqual(result.isError, true);
  assert.deepEqual(result.meta, { uiOnly: 'UI_EXPLICIT_ONLY', nested: { count: 7 } });
  assert.equal(Object.hasOwn(result, 'value'), false);
  assert.doesNotMatch(result.text, /PRIVATE_|UI_/);
  assert.doesNotMatch(JSON.stringify(result), /PRIVATE_CANONICAL_META/);
});

test('legacy string, blocks, JSON and error envelopes retain their existing stdio result contract', async t => {
  const p = await open(t);
  assert.deepEqual(await p.tool('legacy_string'), { text: 'LEGACY_STRING' });
  assert.deepEqual(await p.tool('legacy_blocks'), { text: 'LEGACY_A\nLEGACY_B' });
  assert.deepEqual(await p.tool('legacy_json'), { text: '{"answer":42}' });
  assert.deepEqual(await p.tool('legacy_envelope'), { text: 'LEGACY_ERROR', meta: { uiOnly: 'LEGACY_UI' }, isError: true });
  assert.deepEqual(await p.tool('legacy_private_meta'), { text: 'LEGACY_PRIVATE_META', meta: { uiOnly: 'LEGACY_PRIVATE_UI' } });
});
