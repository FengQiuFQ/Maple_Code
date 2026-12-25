import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { WebError } from '../../app/src/main/assets/plugin_host/compat-web.mjs';
import { errorMessage, HarnessError } from '../../app/src/main/assets/plugin_host/vendor/dsh-error.mjs';
import { businessEnv, preload } from './plugin_business_helpers.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const assets = join(root, 'app/src/main/assets/plugin_host');
const archive = join(root, 'work/dsh-go-audit-233/packages/@keenable__dsh-keenable-0.1.2.tgz');

test('WebError retains the shared HarnessError identity, code and native cause chain', () => {
  const cause = Error('fixture transport failure');
  const error = new WebError('fixture provider failed', 'WEB_PROVIDER_ERROR', { cause });
  assert.ok(error instanceof WebError);
  assert.ok(error instanceof HarnessError);
  assert.ok(error instanceof Error);
  assert.equal(error.name, 'WebError');
  assert.equal(error.message, 'fixture provider failed');
  assert.equal(error.code, 'WEB_PROVIDER_ERROR');
  assert.equal(error.cause, cause);
  assert.equal(errorMessage(error), 'fixture provider failed');
  assert.match(error.stack, /^WebError: fixture provider failed/);
  assert.equal(Object.getOwnPropertyDescriptor(error, 'cause').enumerable, false);
});

test('provider-specific codes and structured causes keep the upstream open-string contract', () => {
  const cause = { kind: 'fixture-abort', attempt: 2 };
  const error = new WebError('fixture stopped', 'KEENABLE_FIXTURE_429', { cause });
  assert.equal(error.code, 'KEENABLE_FIXTURE_429');
  assert.equal(error.cause, cause);
  assert.deepEqual(JSON.parse(JSON.stringify(error)), { code: 'KEENABLE_FIXTURE_429', name: 'WebError' });
  const empty = new WebError('', '');
  assert.equal(empty.code, '');
  assert.equal(empty.message, '');
  assert.equal(Object.hasOwn(empty, 'cause'), false);
});

test('derived errors keep their constructor name and share the same base identity', () => {
  class FixtureProviderError extends WebError {}
  const error = new FixtureProviderError('fixture timeout', 'FIXTURE_TIMEOUT');
  assert.equal(error.name, 'FixtureProviderError');
  assert.equal(error.toString(), 'FixtureProviderError: fixture timeout');
  assert.ok(error instanceof WebError);
  assert.ok(error instanceof HarnessError);
});

test('pinned Keenable pure helpers use the real WebError for abort, credential and URL failures offline',
  { skip: !existsSync(archive) }, async t => {
    const dir = await mkdtemp(join(tmpdir(), 'maple-web-error-'));
    t.after(() => rm(dir, { recursive: true, force: true }));
    assert.equal('sha512-' + createHash('sha512').update(await readFile(archive)).digest('base64'),
      'sha512-BRXSvQlgmS+84Nmbb0gjJUMLXvvsMaMDP7k5sd0pKd215KpgOdyrFLv9vNpMK04w2Vr/M/gCiFsrTfBsv0b3Xg==');
    const extracted = spawnSync('tar', ['-xf', archive, '-C', dir], { encoding: 'utf8' });
    assert.equal(extracted.status, 0, extracted.stderr);
    const pkg = join(dir, 'package');
    const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
    assert.equal(manifest.name, '@keenable/dsh-keenable');
    assert.equal(manifest.version, '0.1.2');
    const originals = await Promise.all(['src/http.js', 'src/fetch.js'].map(async name => [name, await readFile(join(pkg, name), 'utf8')]));
    const script = `
      import assert from 'node:assert/strict';
      import { registerHooks } from 'node:module';
      import { join } from 'node:path';
      import { pathToFileURL } from 'node:url';
      const [pkg, assets] = process.argv.slice(1);
      registerHooks({ resolve(specifier, context, next) {
        if (specifier === '@deepseek-ai/dsh-web')
          return { url: pathToFileURL(join(assets, 'compat-web.mjs')).href, shortCircuit: true };
        return next(specifier, context);
      } });
      await assert.rejects(() => import('node:https'), /Offline plugin test blocked/);
      assert.throws(() => fetch('https://fixture.invalid/'), /Offline plugin test blocked/);
      for (const permission of ['child', 'worker', 'addons']) assert.equal(process.permission.has(permission), false);
      const { WebError } = await import('@deepseek-ai/dsh-web');
      const { HarnessError } = await import(pathToFileURL(join(assets, 'vendor/dsh-error.mjs')).href);
      const http = await import(pathToFileURL(join(pkg, 'src/http.js')).href);
      const { assertFetchableUrl } = await import(pathToFileURL(join(pkg, 'src/fetch.js')).href);
      const cause = Object.assign(Error('fixture abort'), { name: 'AbortError' });
      const aborted = http.aborted('Fixture search', cause);
      assert.ok(aborted instanceof WebError);
      assert.ok(aborted instanceof HarnessError);
      assert.equal(aborted.code, 'WEB_ABORTED');
      assert.equal(aborted.cause, cause);
      assert.equal(http.isAbortError(cause), true);
      const failed = http.providerError('fixture failure', cause);
      assert.ok(failed instanceof WebError);
      assert.equal(failed.code, 'WEB_PROVIDER_ERROR');
      assert.equal(failed.cause, cause);
      assert.equal(await http.resolveApiKey(async () => undefined, 'Fixture'), '');
      assert.equal(await http.resolveApiKey(async () => '  fixture-key  ', 'Fixture'), 'fixture-key');
      await assert.rejects(http.resolveApiKey(async () => { throw cause; }, 'Fixture'), error => {
        assert.ok(error instanceof WebError);
        assert.equal(error.code, 'WEB_PROVIDER_ERROR');
        assert.equal(error.cause, cause);
        return true;
      });
      for (const url of ['file:///fixture.txt', 'invalid-url', 'https://fixture:password@fixture.invalid/'])
        assert.throws(() => assertFetchableUrl(url, 2000), error => error instanceof WebError && error.code === 'WEB_INVALID_URL');
      assert.equal(http.endpoint('https://fixture.invalid/', '/v1/search', ''), 'https://fixture.invalid/v1/search/public');
      assert.equal(http.endpoint('https://fixture.invalid/', '/v1/search', 'fixture-key'), 'https://fixture.invalid/v1/search');
    `;
    const result = spawnSync(process.execPath, ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
      '--allow-fs-read=' + assets, '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
      '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
      '--input-type=module', '--eval', script, pkg, assets],
      { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', timeout: 15000, maxBuffer: 1024 * 1024 });
    assert.equal(result.status, 0, result.stderr);
    for (const [name, content] of originals) assert.equal(await readFile(join(pkg, name), 'utf8'), content);
  });
