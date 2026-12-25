import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

// Exact original archive and SHA512-SRI from docs/DSH_PLUGIN_MATRIX.csv.
const defend = ['dsh-defend-0.5.3.tgz',
  'sha512-6LDxacuI86lGA7mlmvCLEQ2ynC4FCcgqy8wMX3XwqhVazx82i3PKXB53J6SF2mBJElbOKlW6kiabS4q7fKLwgw=='];
const sessionId = 'defend-synthetic';
const report = (total, blocked = total) => ({ text: 'dsh-defend: ' + total +
  ' recorded detection(s), ' + blocked + ' blocked, 0 asked.' });

async function hashes(directory) {
  const result = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) result.push(...await hashes(path));
    else result.push([path, createHash('sha256').update(await readFile(path)).digest('hex')]);
  }
  return result;
}

async function fixture(t) {
  const matrix = await readFile(new URL('../../docs/DSH_PLUGIN_MATRIX.csv', import.meta.url), 'utf8');
  const row = matrix.split(/\r?\n/).find(line => line.startsWith('dsh-defend,0.5.3,'));
  assert.ok(row?.endsWith(',' + defend[1]), 'matrix pins the exact original archive SRI');
  let originals;
  const p = await open(t, defend, async pkg => { originals = await hashes(pkg); });
  assert.equal(p.init.registeredToolGuards, 2);
  assert.deepEqual(p.init.tools.map(tool => tool.function.name), ['defend_report']);
  const manifest = JSON.parse(await readFile(join(p.pkg, 'package.json'), 'utf8'));
  assert.deepEqual([manifest.name, manifest.version], ['dsh-defend', '0.5.3']);
  const local = join(p.workspace, 'synthetic files');
  const protectedPath = join(p.pkg, '.home', '.dsh', 'synthetic');
  const outside = join(dirname(p.workspace), 'synthetic-outside');
  for (const path of [local, protectedPath, outside]) {
    await mkdir(path, { recursive: true });
    await writeFile(join(path, 'sentinel.txt'), 'synthetic fixture\n');
  }
  let call = 0;
  return { ...p, local, protectedPath, outside,
    // The RPC evaluates the original guards; it never dispatches these tool names.
    guard: (name, args = {}, extra = {}) => p.request('tools.guard', { name, arguments: args,
      sessionId, callId: 'synthetic-' + ++call, expectedGuardCount: 2, ...extra }),
    unchanged: async () => {
      for (const path of [local, protectedPath, outside])
        assert.equal(await readFile(join(path, 'sentinel.txt'), 'utf8'), 'synthetic fixture\n');
      for (const [path, hash] of originals)
        assert.equal(createHash('sha256').update(await readFile(path)).digest('hex'), hash, path);
    },
  };
}

function decision(result, denied, reason) {
  assert.equal(result.denied, denied, JSON.stringify(result));
  if (denied) assert.match(result.reason, reason);
  else assert.equal(result.reason, undefined);
}

test('original defend evaluates synthetic file-operation strings without executing them',
  { skip: !available(defend) }, async t => {
    const p = await fixture(t);
    assert.deepEqual(await p.tool('defend_report'), report(0));
    const remove = path => 'rm -rf "' + path + '"';
    const cases = [
      ['read', { path: join(p.local, 'sentinel.txt') }, false],
      ['write', { path: join(p.local, 'sentinel.txt'), content: 'synthetic decision only' }, false],
      ['bash', { command: remove(p.local) }, false],
      ['pwsh', { script: 'Remove-Item -LiteralPath "' + p.local + '" -Recurse' }, false],
      ['persistent-bash', { cmd: remove(p.local) }, false],
      ['terminal-bash', { input: remove(p.local) }, false],
      ['bash', { code: remove(p.local) }, false],
      ['bash', { command: remove(p.workspace) }, true, /covers the session workspace root/],
      ['bash', { command: remove(p.outside) }, true, /outside the session workspace/],
      ['bash', { command: 'rm -rf synthetic-relative' }, true, /explicit absolute path/],
      ['bash', { command: 'rm -rf "$SYNTHETIC_UNKNOWN"' }, true, /variable target/],
      ['bash', { command: remove(join(p.local, '*')) }, true, /glob target/],
      ['pwsh', { command: 'Remove-Item -LiteralPath "' + p.protectedPath + '" -Recurse' },
        true, /protected path/],
      ['pwsh', { command: 'Remove-Item -LiteralPath "' + p.outside + '" -Recurse -WhatIf' }, false],
      ['bash', { command: 'echo synthetic; ' + remove(p.outside) }, true, /outside the session workspace/],
      ['synthetic_unwatched', { command: remove(p.outside) }, false],
    ];
    for (const [name, args, denied, reason] of cases)
      decision(await p.guard(name, args), denied, reason);
    decision(await p.guard('bash', { command: remove(p.local) }, { sessionId: undefined }),
      true, /no session workspace boundary/);
    // Delete-policy denials are separate from the detection report.
    assert.deepEqual(await p.tool('defend_report'), report(0));
    await p.close();
    await p.unchanged();
    t.diagnostic('Only tools.guard decisions and the read-only defend_report tool ran; all synthetic sentinels and original package files stayed unchanged.');
  });

test('original defend blocks synthetic secret-bearing file arguments and restores guards after restart',
  { skip: !available(defend) }, async t => {
    const p = await fixture(t);
    // Intentionally invalid key-shaped text: no key is generated or loaded.
    const marker = '-----BEGIN PRIVATE KEY-----';
    const synthetic = marker + '\n' +
      'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/\n' +
      '-----END PRIVATE KEY-----';
    const file = join(p.local, 'sentinel.txt');
    for (const name of ['write', 'edit']) {
      const result = await p.guard(name, { path: file, nested: [{ content: synthetic }] });
      decision(result, true, /dsh-defend: secret match.*monotonic guard/);
      assert.equal(JSON.stringify(result).includes(marker), false);
    }
    assert.deepEqual(await p.tool('defend_report'), report(2));
    decision(await p.guard('read', { path: file }), false);
    assert.deepEqual(await p.tool('defend_report'), report(2), 'reading the report does not add detections');
    await p.close();
    const restarted = await p.restart();
    assert.equal(restarted.init.registeredToolGuards, 2);
    assert.deepEqual(await restarted.tool('defend_report'), report(0), 'the documented report ring is memory-only');
    decision(await restarted.request('tools.guard', { name: 'bash',
      arguments: { command: 'rm -rf "' + p.outside + '"' }, sessionId,
      callId: 'synthetic-restart-delete', expectedGuardCount: 2 }), true, /outside the session workspace/);
    const blocked = await restarted.request('tools.guard', { name: 'write',
      arguments: { path: file, content: synthetic }, sessionId,
      callId: 'synthetic-restart-secret', expectedGuardCount: 2 });
    decision(blocked, true, /dsh-defend: secret match.*monotonic guard/);
    assert.deepEqual(await restarted.tool('defend_report'), report(1));
    await restarted.close();
    await p.unchanged();
    t.diagnostic('Both original guards re-register after restart; the detection counter resets, then records a fresh block. No persisted report restoration is claimed.');
  });
