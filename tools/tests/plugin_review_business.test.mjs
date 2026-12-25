import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { registerHooks } from 'node:module';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

// Direct loading here needs the same bundled peers that host.mjs resolves in the child.
const hostBase = new URL('../../app/src/main/assets/plugin_host/', import.meta.url);
const peers = registerHooks({ resolve(specifier, context, next) {
  if (!specifier.startsWith('@deepseek-ai/')) return next(specifier, context);
  return { url: new URL('vendor/' + specifier.slice('@deepseek-ai/'.length) + '.mjs', hostBase).href, shortCircuit: true };
} });
const { reviewLoadHook } = await import(new URL('compat-review.mjs', hostBase));
peers.deregister();

const science = ['dsh-science-review-0.4.1.tgz',
  'sha512-+quG2QFK1OA0jac/UIJl3GgZBpkG3AhXb8dUfUzCmgcVgVKP4Mw1OuqTSV1Z+M67jlOlvDVe7pa4CxkhTS79bg=='];
const automatic = ['dsh-auto-review-0.16.4.tgz',
  'sha512-aa3J0UQljTLCDSsvnFScNu0QmpX2nG8K12rbWDKdzEyTWthaKz2eUYHMhq6bsxjLMQsKTjKzMyNVOF21kCfbag=='];
const issues = ['Web client contributions require the original web host'];

async function pinning(dir) {
  const manifest = JSON.parse(await readFile(join(dir, 'package.json'), 'utf8'));
  const hook = await reviewLoadHook(dir, manifest);
  assert.equal(typeof hook, 'function');
  const url = pathToFileURL(join(dir, 'lib/index.js')).href;
  const source = await readFile(join(dir, 'lib/index.js'));
  const result = { source, format: 'module' };
  const transformed = hook(url, {}, () => result);
  assert.notEqual(transformed, result);
  const code = transformed.source.replaceAll('{@link runPhocinaeReview}', '');
  assert.doesNotMatch(code, /ctx\.on\(|ctx\.provide\(|ctx\.llm|runReviewInline|runPhocinaeReview/);
  assert.equal(hook(url + '?other', {}, () => result), result);
  const modified = { ...result, source: Buffer.concat([source, Buffer.from('\n')]) };
  assert.equal(hook(url, {}, () => modified), modified);
  for (const change of [{ name: 'other' }, { version: 'other' }, { main: './other.js' },
    { exports: { '.': './other.js' } }]) {
    assert.equal(await reviewLoadHook(dir, { ...manifest, ...change }), undefined);
  }
}

const time = Date.parse('2026-12-25T12:00:00Z');
function transcript(question, answer) {
  return [
    { type: 'turn/start', data: { turn: 1 } },
    { type: 'user/message', data: { turn: 1, source: { kind: 'user', clientTimeZone: 'UTC' },
      content: [{ type: 'text', text: question }] } },
    { type: 'assistant/message', data: { turn: 1, message: {
      source: { provider: 'fixture', model: 'fixture-model' }, content: [{ type: 'text', text: answer }] } } },
    { type: 'turn/end', data: { turn: 1, reason: { kind: 'completed' } } },
  ].map((event, seq) => ({ ...event, seq, time: time + seq }));
}

test('science-review retains original local comparisons, evidence preparation and supplied-response verification',
  { skip: !available(science), timeout: 15_000 }, async t => {
    let originals;
    const host = await open(t, science, async dir => {
      originals = await originalHashes(dir);
      await pinning(dir);
    }, issues, { modelCall() { assert.fail('The source-only review bridge has no model grant'); } });
    assert.deepEqual(host.init.tools.map(tool => tool.function.name), ['science_review']);
    assert.equal(host.init.registeredSessionEvents, false);
    assert.deepEqual(host.init.commands, []);
    assert.deepEqual(Object.keys(host.init.schema.properties), ['enabled']);
    const call = async args => JSON.parse((await host.tool('science_review', args)).text);
    const local = await call({ events: transcript("What is today's date?", '2026年12月25日。') });
    assert.equal(local.kind, 'local-review');
    assert.equal(local.source, 'supplied-events');
    assert.equal(local.report.method, 'local');
    assert.equal(local.report.findings.length, 0);
    assert.equal(local.modelInvoked, false);
    const mismatch = await call({ events: transcript("What is today's date?", '2026年12月24日。') });
    assert.equal(mismatch.report.findings.length, 1);
    assert.equal(mismatch.report.findings[0].repair.to, '2026-12-25');
    const model = await call({ events: transcript('What model are you using?', 'I am using fixture-model.') });
    assert.equal(model.kind, 'local-review');
    assert.equal(model.report.findings.length, 0);
    const events = transcript('Summarize the supplied results.', 'The supplied total is 3.');
    const ready = await call({ events, checks: ['numbers'], coverage: 'all' });
    assert.equal(ready.kind, 'prepared');
    assert.match(ready.system, /JSON/);
    assert.equal(ready.input.answer[0].id, 'A1');
    assert.deepEqual(Object.keys(ready.input.checks), ['numbers']);
    const parsed = await call({ events, checks: ['numbers'], coverage: 'all',
      response: JSON.stringify({ reviewed: ['A1'], findings: [], gaps: [] }) });
    assert.equal(parsed.kind, 'supplied-response-validation');
    assert.equal(parsed.modelInvoked, false);
    assert.deepEqual(parsed.failures, []);
    assert.deepEqual(parsed.report.coverage, { mode: 'all', reviewed: 1, available: 1 });
    const rejected = await call({ events, checks: ['numbers'], response: JSON.stringify({ reviewed: ['A1'],
      findings: [{ check: 'numbers', severity: 'error', claimSource: 'A1', claim: 'Fabricated quote',
        source: 'Q', quote: 'Made up evidence', reason: 'Mismatch', suggestion: 'Recheck' }], gaps: [] }) });
    assert.equal(rejected.failures.length, 1);
    assert.equal(rejected.report.findings.length, 0);
    for (const args of [{ events: [], turnId: 'missing' }, { events, checks: [] },
      { events: [...events].reverse() }, { events, instructions: 'x'.repeat(2001) }, { events, extra: true }]) {
      await assert.rejects(call(args));
    }
    await host.close();
    for (const [file, digest] of Object.entries(originals)) assert.equal(sha256(await readFile(join(host.pkg, file))), digest);
  });

test('auto-review retains original prompt redaction and supplied verdict parser without settling approvals',
  { skip: !available(automatic), timeout: 15_000 }, async t => {
    let originals;
    const host = await open(t, automatic, async dir => {
      originals = await originalHashes(dir);
      await pinning(dir);
    }, issues, { modelCall() { assert.fail('The source-only review bridge has no model grant'); } });
    assert.deepEqual(host.init.tools.map(tool => tool.function.name), ['auto_review']);
    assert.equal(host.init.registeredSessionEvents, false);
    assert.equal(host.init.registeredToolGuards, 0);
    assert.deepEqual(host.init.commands, []);
    const events = [
      { seq: 0, type: 'turn/start', data: { turn: 1 } },
      { seq: 1, type: 'user/message', data: { content: [{ type: 'text', text: 'Inspect fixture status.' }] } },
      { seq: 2, type: 'tool/call', data: { callId: 'partial', name: 'read', arguments: '{"token":"PARTIAL_SECRET' } },
      { seq: 3, type: 'tool/call', data: { callId: 'earlier', name: 'read',
        arguments: JSON.stringify({ path: 'earlier.txt', options: [{ token: 'EARLIER_SECRET' }] }) } },
      { seq: 4, type: 'tool/call', data: { callId: 'fixture-call', name: 'read',
        arguments: JSON.stringify({ path: 'fixture.txt', token: 'PRIVATE_TOKEN' }) } },
    ];
    const args = { events, toolName: 'read', callId: 'fixture-call', cwd: '/fixture' };
    const call = async args => JSON.parse((await host.tool('auto_review', args)).text);
    const ready = await call(args);
    assert.equal(ready.kind, 'prepared');
    assert.equal(ready.modelInvoked, false);
    assert.equal(ready.approvalChanged, false);
    assert.match(ready.prompt, /Inspect fixture status/);
    assert.match(ready.prompt, /fixture\.txt/);
    assert.match(ready.prompt, /REDACTED/);
    assert.match(ready.prompt, /earlier\.txt/);
    assert.doesNotMatch(ready.prompt, /PRIVATE_TOKEN|PARTIAL_SECRET|EARLIER_SECRET/);
    const valid = await call({ ...args, response: { decision: 'deny', reason: 'Need the full file record.', riskLevel: 'high' } });
    assert.equal(valid.kind, 'supplied-response-validation');
    assert.equal(valid.valid, true);
    assert.equal(valid.verdict.decision, 'deny');
    assert.equal(valid.approvalChanged, false);
    const invalid = await call({ ...args, response: { decision: 'grant', reason: 'Missing original vocabulary.' } });
    assert.equal(invalid.valid, false);
    assert.equal(invalid.verdict, null);
    const missing = await call({ ...args, callId: 'unresolved' });
    assert.match(missing.prompt, /LOOKUP GAP/);
    const hidden = await call({ ...args, contextBudget: { turns: 0 } });
    assert.doesNotMatch(hidden.prompt, /Recent session transcript/);
    for (const change of [{ reasonMaxChars: 0 }, { contextBudget: { turns: 17 } },
      { events: [...events].reverse() }, { extra: true }]) await assert.rejects(call({ ...args, ...change }));
    await host.close();
    for (const [file, digest] of Object.entries(originals)) assert.equal(sha256(await readFile(join(host.pkg, file))), digest);
  });
