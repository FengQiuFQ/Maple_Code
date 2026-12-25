import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { withFileLock, writeFileAtomic } from '@deepseek-ai/dsh-atomic-write';
import { resolveDshHome } from '@deepseek-ai/dsh-home-paths';
import { ToolArgsError, assertObjectJsonSchema, defineTool } from '@deepseek-ai/dsh-tools';
import { ToolExecutionPipeline } from '@deepseek-ai/dsh-tools/pipeline';
import { credentialKey, credentialRef } from '@deepseek-ai/dsh-credentials';
import { fallbackSessionTitle } from '@deepseek-ai/dsh-session-title';
import { WebError } from '@deepseek-ai/dsh-web';
import { HarnessError } from '@deepseek-ai/dsh-error';
import { boundContextSummary, extractTextContent } from '@deepseek-ai/dsh-llm/message';

export async function apply(ctx) {
  const file = join(resolveDshHome(), 'fixture.json');
  await withFileLock(file, () => writeFileAtomic(file, 'ok', { mode: 0o600 }));
  assert.equal(await readFile(file, 'utf8'), 'ok');
  await assert.rejects(readFile(file + '.lock'), { code: 'ENOENT' });
  const calls = [];
  const off = ctx.effect(function* () {
    this.assertActive();
    yield () => calls.push('first');
    yield async () => { await Promise.resolve(); calls.push('second'); };
    return () => calls.push('last');
  });
  await off();
  await off();
  assert.deepEqual(calls, ['last', 'second', 'first']);
  assert.throws(() => ctx.effect(function* () {
    yield () => calls.push('rollback');
    throw Error('broken setup');
  }), /broken setup/);
  assert.equal(calls.at(-1), 'rollback');
  const dispose = await ctx.effect(async () => () => calls.push('async'));
  await dispose();
  assert.equal(calls.at(-1), 'async');
  assert.equal(typeof ToolExecutionPipeline.prototype.createSuccessResult, 'function');
  assert.equal(credentialKey('fixture', 'test'), 'fixture/test');
  assert.equal(credentialRef('EXAMPLE'), 'EXAMPLE');
  assert.equal(fallbackSessionTitle('first second', 1, 40), 'first');
  assert.ok(new WebError('offline', 'OFFLINE') instanceof HarnessError);
  const error = new ToolArgsError(['first', 'second']);
  assert.ok(error instanceof HarnessError);
  assert.equal(error.name, 'ToolArgsError');
  assert.equal(error.code, 'INVALID_ARGS');
  assert.equal(error.message, 'invalid arguments: first; second');
  assert.deepEqual(error.violations, ['first', 'second']);
  let executions = 0;
  const tool = defineTool({
    name: 'peer_message', description: 'Bound the supplied message.',
    parameters: { name: { type: 'string', required: true } },
    output: {
      schema: { type: 'object', additionalProperties: false, properties: {
        details: { type: 'object', required: true },
      } },
      render: (_, result) => result.details.text,
    },
    execute: ({ name }) => ({ details: {
      text: ++executions + ':' + boundContextSummary(extractTextContent([{ type: 'text', text: name }])),
    } }),
  });
  assertObjectJsonSchema(tool.parameters);
  assert.equal(tool.output.schema.properties.details.additionalProperties, true);
  ctx.tools.register(tool);
}
