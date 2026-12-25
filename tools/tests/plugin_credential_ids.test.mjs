import assert from 'node:assert/strict';
import test from 'node:test';
import * as ids from '../../app/src/main/assets/plugin_host/compat-credentials.mjs';
import { createLaunchEnvironmentSnapshot } from '../../app/src/main/assets/plugin_host/compat-launch-environment.mjs';

test('the credential peer exports context helpers, not a credential provider', () => {
  assert.deepEqual(Object.keys(ids), ['credentialKey', 'credentialRef', 'normalizeApiKey', 'resolveCredentialRef']);
  for (const name of ['_X', 'DEMO_42', 'mixedCase']) assert.equal(ids.credentialRef(name), name);
  for (const name of ['', '1st', 'a-b', 'a/b', 'bad ref', 'x\n']) {
    assert.throws(() => ids.credentialRef(name), TypeError);
  }
});

test('API key formatting follows the upstream printable ASCII contract', () => {
  assert.deepEqual(ids.normalizeApiKey('  !sample~\n'), { ok: true, value: '!sample~' });
  assert.deepEqual(ids.normalizeApiKey(' \t'), { ok: false, reason: 'empty' });
  for (const text of ['a b', 'a\nb', 'a\x7fb', '样本']) {
    assert.deepEqual(ids.normalizeApiKey(text), { ok: false, reason: 'illegalCharacters' });
  }
});

test('resolution uses only an injected source or the scoped launch snapshot, never ambient variables', async () => {
  const launchEnvironment = createLaunchEnvironmentSnapshot([{ source: 'process', values: { SAMPLE: 'scoped', EMPTY: '' } }]);
  const context = credentials => ({ get: name => ({ credentials, launchEnvironment })[name] });
  const ref = ids.credentialRef('SAMPLE');
  assert.equal(await ids.resolveCredentialRef(context(), ref), 'scoped');
  assert.equal(await ids.resolveCredentialRef(context(), 'EMPTY'), undefined);
  assert.equal(await ids.resolveCredentialRef(context(), 'PATH'), undefined);
  assert.equal(await ids.resolveCredentialRef(context({ resolve: async () => undefined }), ref), undefined);
  assert.equal(await ids.resolveCredentialRef(context({ resolve: async key => ({ value: key }) }), ref), ref);
  await assert.rejects(ids.resolveCredentialRef({ get: () => undefined }, ref), /snapshot is not available/);
});

test('plugin credential keys require two lowercase segments and stay distinct from references', () => {
  const key = ids.credentialKey('demo-plugin', 'route-2');
  assert.equal(key, 'demo-plugin/route-2');
  assert.throws(() => ids.credentialRef(key), TypeError);
  for (const part of ['', 'Mixed', '1st', 'a/b', 'a_b', 'a.b', '-start']) {
    assert.throws(() => ids.credentialKey(part, 'test'), TypeError);
    assert.throws(() => ids.credentialKey('test', part), TypeError);
  }
});
