import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const draw = ['dsh-draw-0.2.31.tgz', 'sha512-47GyJwrsT1ARNQtb1b1R/HYdPXlvxeLRdXBiv0AwxEU6VYPweO6XcJ7UmZeLux/UMGhRB5zxyVHuPBZ14ooPmg=='];
const issues = [
  'Unsupported host service: dsh-draw/transport',
  'Unsupported host service: credentials',
  'Web client contributions require the original web host',
];

function prepare(pkg) {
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
  assert.deepEqual(JSON.parse(result.stdout), { zod: '4.6.6' });
}

test('market draw rejects malformed requests and retains its original unconfigured error after restart',
  { skip: !available(draw) }, async t => {
    const first = await open(t, draw, prepare, issues);
    assert.deepEqual(first.init.tools.map(tool => tool.function.name), ['image_generate']);
    const call = (p, args) => p.tool('image_generate', args);
    for (const [args, error] of [
      [{}, /invalid arguments: .*prompt/],
      [{ prompt: 123 }, /invalid arguments: .*prompt/],
      [{ prompt: 'local configuration check', size: 'banner' }, /invalid arguments: .*size/],
      [{ prompt: 'local configuration check', count: 1.5 }, /invalid arguments: .*count/],
      [{ prompt: ' \t ' }, /image_generate: prompt must be a non-empty string/],
      [{ prompt: 'x'.repeat(4001) }, /image_generate: prompt exceeds the configured 4000-character cap/],
    ]) await assert.rejects(call(first, args), error);
    // The original engine resolves credentials before any transport request.
    // No credential or transport implementation is supplied by this test.
    const unconfigured = /^image_generate: no configured engine produced images \(openai, cogview\)$/;
    await assert.rejects(call(first, { prompt: 'local configuration check' }), { message: unconfigured });
    await first.close();
    const restored = await first.restart();
    assert.deepEqual(restored.init.tools, first.init.tools);
    assert.deepEqual(restored.init.config, first.init.config);
    await assert.rejects(call(restored, { prompt: 'local configuration check' }), { message: unconfigured });
  });
