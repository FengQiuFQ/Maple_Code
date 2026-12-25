import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { access, readFile } from 'node:fs/promises';
import { registerHooks } from 'node:module';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import * as titles from '../../app/src/main/assets/plugin_host/compat-session-title.mjs';

const titleArchive = new URL('../../work/plugin-dev/vendor23/dsh-session-title-0.3.0-rc.2.tgz', import.meta.url);
const chatArchive = new URL('../../work/dsh-go-audit-233/packages/dsh-webdemo-chatds-0.13.1.tgz', import.meta.url);
const titleSri = 'sha512-G8RQhAj5cnNBWBAxwMEMQRrcowW2JJPrbm06pHzEiNbZ01lfo7yd2Ovl9leeTCFKYvAo3qtWo0qQPT0lSLgmlg==';
const chatSri = 'sha512-+nMTGh3prIH2K4idfmEqsrAZw3mTR2dJ6nfoLCF3DGkS4l2oqqChgU2DaF3hiwPEAW3d/1JD1/t7FyBIKqOhDg==';

async function verifiedArchive(t, archive, sri) {
  try { await access(archive); } catch { t.skip('Original package audit corpus is not present'); return false; }
  assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'), sri);
  return true;
}

function member(archive, name) {
  const result = spawnSync('tar', ['-xOf', fileURLToPath(archive), name], { encoding: 'utf8', maxBuffer: 8 * 1024 * 1024 });
  assert.equal(result.status, 0, result.stderr);
  return result.stdout;
}

const importSource = source => import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'));

test('the compatibility module exposes only the three upstream pure functions', () => {
  assert.deepEqual(Object.keys(titles).sort(), ['fallbackSessionTitle', 'normalizeSessionTitle', 'truncateTitleUtf8']);
});

test('title normalization removes terminal and directional controls and collapses whitespace', () => {
  const input = ' \x1b]0;hidden\x07\x1b[31mHello\x1b[0m\t世界\r\n🙂\u200e text\0 end ';
  assert.equal(titles.normalizeSessionTitle(input, 100), 'Hello 世界 🙂 text end');
  assert.equal(titles.normalizeSessionTitle('visible\x1b]0;unterminated tail', 100), 'visible');
  assert.equal(titles.normalizeSessionTitle('one\x9dignored\x07 two\x9b31m three\x1bM\u202etext', 100), 'one two threetext');
  for (const empty of ['', ' \r\n\t ', '\x1b[31m\x1b[0m\u200e', '\x1b]0;hidden\x1b\\']) {
    assert.equal(titles.normalizeSessionTitle(empty, 40), '');
    assert.equal(titles.fallbackSessionTitle(empty, 5, 40), '');
  }
});

test('UTF-8 byte limits preserve complete code points and the upstream lone-surrogate behavior', () => {
  for (const [bytes, expected] of [[1, 'A'], [2, 'A'], [3, 'A'], [4, 'A中'], [7, 'A中'], [8, 'A中🙂'], [9, 'A中🙂B']]) {
    assert.equal(titles.truncateTitleUtf8('A中🙂B', bytes), expected);
    assert.ok(Buffer.byteLength(expected) <= bytes);
  }
  assert.equal(titles.truncateTitleUtf8('🙂 next', 3), '');
  assert.equal(titles.truncateTitleUtf8('🙂 next', 4), '🙂');
  assert.equal(titles.truncateTitleUtf8('\ud800 tail', 3), '\ud800');
  assert.equal(titles.normalizeSessionTitle('one next', 4), 'one');
});

test('the published ChatDS call applies both five-word and forty-byte caps', () => {
  assert.equal(titles.fallbackSessionTitle(' one\ttwo three four five six ', 5, 40), 'one two three four five');
  assert.equal(titles.fallbackSessionTitle('中文'.repeat(10) + ' next', 5, 40), '中文'.repeat(6) + '中');
  assert.equal(titles.fallbackSessionTitle('🙂'.repeat(11), 5, 40), '🙂'.repeat(10));
  for (const limit of [0xffffffff, 0x100000000, Number.MAX_SAFE_INTEGER, Number.MAX_VALUE]) {
    assert.equal(titles.fallbackSessionTitle('one two three', limit, 40), 'one two three');
  }
});

test('invalid limits and validation order follow the published public functions', () => {
  for (const value of [0, -1, 1.5, NaN, Infinity]) {
    assert.throws(() => titles.fallbackSessionTitle(null, value, 0), /maxWords must be a positive integer/);
    assert.throws(() => titles.truncateTitleUtf8(null, value), /maxBytes must be a positive integer/);
    assert.throws(() => titles.normalizeSessionTitle('valid', value), /maxBytes must be a positive integer/);
  }
  assert.throws(() => titles.fallbackSessionTitle(null, 1, 0), TypeError);
  assert.throws(() => titles.normalizeSessionTitle(null, 0), TypeError);
  assert.throws(() => titles.fallbackSessionTitle('valid', 1, 0), /maxBytes must be a positive integer/);
});

test('all three pure exports match the SRI-verified upstream module', async t => {
  if (!await verifiedArchive(t, titleArchive, titleSri)) return;
  const manifest = JSON.parse(member(titleArchive, 'package/package.json'));
  assert.equal(manifest.name, '@deepseek-ai/dsh-session-title');
  assert.equal(manifest.version, '0.3.0-rc.2');
  assert.equal(manifest.license, 'MIT');
  const source = member(titleArchive, 'package/lib/types/normalize.js');
  const original = await importSource(source);
  const compatibilitySource = await readFile(new URL('../../app/src/main/assets/plugin_host/compat-session-title.mjs', import.meta.url), 'utf8');
  const code = value => value.slice(value.indexOf('/** Title text normalization')).replace(/\/\/# sourceMappingURL=.*\s*$/, '').trim();
  assert.equal(code(compatibilitySource), code(source));
  for (const input of ['', ' one two three four five six ', '中🙂文\r\nnext', '\x1b]0;ignored\x07\x1b[31mred\x1b[0m\u200f text', '\ud800 tail']) {
    for (const bytes of [1, 3, 4, 7, 40, 100]) {
      assert.equal(titles.truncateTitleUtf8(input, bytes), original.truncateTitleUtf8(input, bytes));
      assert.equal(titles.normalizeSessionTitle(input, bytes), original.normalizeSessionTitle(input, bytes));
      for (const words of [1, 2, 5, 0x100000000]) assert.equal(titles.fallbackSessionTitle(input, words, bytes), original.fallbackSessionTitle(input, words, bytes));
    }
  }
});

test('the verified original ChatDS index uses fallback titles without a sessionTitle service', async t => {
  if (!await verifiedArchive(t, chatArchive, chatSri)) return;
  const source = member(chatArchive, 'package/lib/profile-BgS-SBdC.js');
  assert.match(source, /import \{ fallbackSessionTitle \} from "@deepseek-ai\/dsh-session-title"/);
  assert.match(source, /fallbackSessionTitle\(prompt, 5, 40\)/);
  const vendor = new URL('../../app/src/main/assets/plugin_host/vendor/', import.meta.url);
  const peers = new Set(['cordis', 'cosmokit', 'dsh-util-values', 'dsh-scope', 'dsh-error', 'dsh-session',
    'dsh-session-data', 'dsh-session-store', 'dsh-llm', 'dsh-brand', 'dsh-util-crypto', 'dsh-timeout',
    'dsh-typert-protocol', 'schemastery']);
  const hooks = registerHooks({ resolve(specifier, context, next) {
    if (specifier === '@deepseek-ai/dsh-session-title') return {
      url: new URL('../../app/src/main/assets/plugin_host/compat-session-title.mjs', import.meta.url).href, shortCircuit: true,
    };
    const peer = specifier.startsWith('@deepseek-ai/') && specifier.slice('@deepseek-ai/'.length);
    return peers.has(peer) ? { url: new URL(peer + '.mjs', vendor).href, shortCircuit: true } : next(specifier, context);
  } });
  t.after(() => hooks.deregister());
  const { x: WorkspaceSessions } = await importSource(source);
  const rows = new Map(), pendingDraft = new Set(['fixture']), serviceReads = [];
  const table = { get: id => rows.get(id), put: async (id, value) => rows.set(id, value),
    update: async (id, update) => rows.set(id, update(rows.get(id))) };
  const owner = { store: { ensure: async () => ({ table: name => { assert.equal(name, 'sessions'); return table; } }) },
    ctx: { get: name => { serviceReads.push(name); return undefined; } }, pendingDraft };
  const session = { id: 'fixture', header: { createdAt: 1000 }, readEvents: async () => [
    { type: 'user/message', time: 2000, data: { id: 'user', content: [
      { type: 'text', text: '\x1b[31mone two three\x1b[0m' }, { type: 'image', attachment: {} }, { type: 'text', text: 'four five six' },
    ] } },
  ] };
  await WorkspaceSessions.prototype.persistIndex.call(owner, session);
  assert.equal(rows.get('fixture').title, 'one two three four five');
  assert.equal(rows.get('fixture').messageCount, 1);
  assert.equal(rows.get('fixture').updatedAt, 2000);
  assert.equal(pendingDraft.size, 0);
  assert.deepEqual(serviceReads, ['sessionTitle']);
  rows.get('fixture').manualTitle = 'Manual title';
  await WorkspaceSessions.prototype.persistIndex.call(owner, session);
  assert.equal(rows.get('fixture').title, 'Manual title');
});
