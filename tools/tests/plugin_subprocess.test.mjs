import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import * as peer from '../../app/src/main/assets/plugin_host/compat-subprocess.mjs';
import { createSubprocessEnvironment } from '../../app/src/main/assets/plugin_host/subprocess-environment.mjs';
import { available, open } from './plugin_business_helpers.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const subprocessPin = ['work/plugin-dev/audit23/round34/peers/source/dsh-subprocess-0.3.0-rc.2.tgz',
  'sha512-fgCYqvw2ZpiYWFIUB4bPu+oNj1j4WxS6aJw76CeUClmCGrLNIGv0lZW2se7bXzUnyTqszG0webfh+6lYjf0BOQ=='];
const proxyPin = ['work/plugin-dev/vendor23/dsh-http-proxy-0.3.0-rc.2.tgz',
  'sha512-yy095RkPS95PuToR7k+XWb+JIQp+sTl4SOxIbGJtbgs9r1w7L5v7IPwxMFVEt5kJaGWmFhI03lU+NKkyk8TxoA=='];
const panelPin = ['dsh-mcp-panel-0.7.0.tgz',
  'sha512-LE3+w5ekgmkG1CWDOmcA3brO1mSzDVaVEWRd/KEGOoHMsxD84akrVZ131OrDMQeCVz8vmUL3ms2rcShwRrWKUA=='];
const sourceCached = [subprocessPin, proxyPin].every(([archive]) => existsSync(join(root, archive)));

function archiveFile([archive, integrity], member) {
  const path = join(root, archive);
  assert.equal('sha512-' + createHash('sha512').update(readFileSync(path)).digest('base64'), integrity);
  const result = spawnSync('tar', ['-xOf', path, 'package/' + member], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return result.stdout.replaceAll('\r\n', '\n');
}

function originalFactory() {
  const subprocess = archiveFile(subprocessPin, 'lib/index.js');
  const proxy = archiveFile(proxyPin, 'lib/index.js');
  const fn = (source, name) => {
    const start = source.indexOf('function ' + name + '(');
    assert.notEqual(start, -1, name);
    const end = source.indexOf('\n}', start);
    assert.notEqual(end, -1, name);
    return source.slice(start, end + 2);
  };
  const declaration = (source, name) => {
    const start = source.indexOf('const ' + name + ' = ');
    assert.notEqual(start, -1, name);
    const end = source.indexOf(';', start);
    return source.slice(start, end + 1);
  };
  // Execute only these selected pure definitions, never either package entry.
  return Function('readParentEnvironment', 'state', `
    const process = { get env() { return readParentEnvironment(); } };
    let active = state.active, inheritedProxyEnv = state.inheritedProxyEnv;
    ${declaration(subprocess, 'SENSITIVE_ENV_PATTERN')}
    ${declaration(proxy, 'POLICY_ENV_NAMES')}
    ${declaration(proxy, 'SUPPORTED_PROTOCOLS')}
    ${fn(proxy, 'isSupportedProxyUrl')}
    ${fn(proxy, 'proxyEnvironmentForChild')}
    ${fn(subprocess, 'scrubbedParentEnv')}
    return { proxyEnvironmentForChild, scrubbedParentEnv };
  `);
}

const activePolicy = { source: 'env', httpProxy: 'http://resolved.invalid:8080',
  httpsProxy: 'https://secure.invalid:8443', noProxy: 'fixture.invalid,localhost,127.0.0.1,::1,[::1]' };
const syntheticEnv = () => ({ PATH: '/fixture/bin', HOME: '/fixture/home', LANG: 'C.UTF-8', EMPTY: '',
  API_KEY: 'synthetic-key', password: 'synthetic-password', MiXeD_SeCrEt: 'synthetic-secret',
  access_token: 'synthetic-token', MONKEY: 'synthetic-name-match', DSH_HOME: '/fixture/dsh',
  dSh_workspace: '/fixture/workspace', dsh: 'ordinary-name', UNSET: undefined,
  http_proxy: 'http://normalized.invalid:9000', HTTP_PROXY: 'http://normalized.invalid:9000',
  https_proxy: 'http://normalized.invalid:9000', HTTPS_PROXY: 'http://normalized.invalid:9000',
  no_proxy: 'normalized.invalid', NO_PROXY: 'normalized.invalid',
  ALL_PROXY: 'http://all.invalid:7070', NODE_USE_ENV_PROXY: 'fixture-original' });

test('subprocess peer exposes only the upstream consumer export', () => {
  assert.deepEqual(Object.keys(peer), ['scrubbedParentEnv']);
  assert.equal(typeof peer.scrubbedParentEnv, 'function');
});

test('scrub keeps fresh ordinary values, omits sensitive/DSH names and reads no ambient environment', () => {
  let parent = syntheticEnv();
  const helper = createSubprocessEnvironment(() => parent);
  const first = helper.scrubbedParentEnv();
  for (const name of ['API_KEY', 'password', 'MiXeD_SeCrEt', 'access_token', 'MONKEY', 'DSH_HOME', 'dSh_workspace', 'UNSET'])
    assert.equal(Object.hasOwn(first, name), false, name);
  assert.equal(first.dsh, 'ordinary-name');
  assert.equal(first.EMPTY, '');
  assert.equal(first.PATH, '/fixture/bin');
  assert.equal(first.ALL_PROXY, 'http://all.invalid:7070');
  assert.equal(first.NODE_USE_ENV_PROXY, 'fixture-original');
  first.PATH = 'result-only';
  assert.equal(parent.PATH, '/fixture/bin');
  parent = { HOME: '/fixture/new-home' };
  assert.deepEqual(helper.scrubbedParentEnv(), parent);
  assert.deepEqual(helper.proxyEnvironmentForChild(), {});
});

test('active proxy restores named casings, removes unpublished aliases and keeps the resolved bypass', () => {
  const parent = syntheticEnv();
  const state = { active: activePolicy, inheritedProxyEnv: { HTTP_PROXY: 'http://original.invalid:3128' } };
  const helper = createSubprocessEnvironment(() => parent, state);
  const overlay = helper.proxyEnvironmentForChild();
  assert.equal(Object.hasOwn(overlay, 'http_proxy'), true);
  assert.equal(overlay.http_proxy, undefined);
  const result = helper.scrubbedParentEnv();
  assert.equal(Object.hasOwn(result, 'http_proxy'), false);
  assert.equal(result.HTTP_PROXY, 'http://original.invalid:3128');
  assert.equal(result.https_proxy, activePolicy.httpsProxy);
  assert.equal(result.HTTPS_PROXY, activePolicy.httpsProxy);
  assert.equal(result.no_proxy, activePolicy.noProxy);
  assert.equal(result.NO_PROXY, activePolicy.noProxy);
  assert.equal(result.NODE_USE_ENV_PROXY, '1');
  state.active = { source: 'none', noProxy: '' };
  assert.deepEqual(helper.proxyEnvironmentForChild(), {});
});

test('rejected child proxy protocols preserve original values and withhold only the added Node flag', () => {
  for (const value of ['socks5://synthetic.invalid:1080', 'ftp://synthetic.invalid', 'malformed', '']) {
    const parent = syntheticEnv();
    const helper = createSubprocessEnvironment(() => parent,
      { active: activePolicy, inheritedProxyEnv: { https_proxy: value } });
    assert.equal(helper.proxyEnvironmentForChild().NODE_USE_ENV_PROXY, undefined);
    const result = helper.scrubbedParentEnv();
    assert.equal(result.https_proxy, value);
    assert.equal(Object.hasOwn(result, 'HTTPS_PROXY'), false);
    // Upstream removes the overlay's flag, not an explicit parent flag.
    assert.equal(result.NODE_USE_ENV_PROXY, 'fixture-original');
    delete parent.NODE_USE_ENV_PROXY;
    assert.equal(Object.hasOwn(helper.scrubbedParentEnv(), 'NODE_USE_ENV_PROXY'), false);
  }
});

test('exact locked upstream definitions match every synthetic proxy-state combination', { skip: !sourceCached }, () => {
  const original = originalFactory();
  const proxyValues = [undefined, '', 'http://synthetic.invalid:80', 'https://synthetic.invalid:443',
    'socks5://synthetic.invalid:1080', 'invalid-proxy'];
  let comparisons = 0;
  for (const http of proxyValues) for (const https of proxyValues) for (const lowercase of [false, true]) {
    const parent = syntheticEnv();
    const inherited = { [lowercase ? 'http_proxy' : 'HTTP_PROXY']: http,
      [lowercase ? 'HTTPS_PROXY' : 'https_proxy']: https, no_proxy: 'original-bypass.invalid' };
    for (const state of [{}, { active: activePolicy }, { inheritedProxyEnv: inherited },
      { active: { source: 'none', noProxy: '' }, inheritedProxyEnv: inherited },
      { active: activePolicy, inheritedProxyEnv: inherited },
      { active: { source: 'env', noProxy: '*' }, inheritedProxyEnv: inherited }]) {
      const expected = original(() => parent, state);
      const actual = createSubprocessEnvironment(() => parent, state);
      assert.deepEqual(actual.proxyEnvironmentForChild(), expected.proxyEnvironmentForChild());
      assert.deepEqual(actual.scrubbedParentEnv(), expected.scrubbedParentEnv());
      comparisons++;
    }
  }
  assert.equal(comparisons, 432);
  const inherited = { ALL_PROXY: 'http://all.invalid:7070' };
  const helper = createSubprocessEnvironment(() => ({}), { active: activePolicy, inheritedProxyEnv: inherited });
  assert.equal(helper.scrubbedParentEnv().HTTP_PROXY, activePolicy.httpProxy);
  assert.equal(helper.scrubbedParentEnv().HTTPS_PROXY, activePolicy.httpsProxy);
});

test('locked source licenses and selected package versions match the extraction', { skip: !sourceCached }, () => {
  const source = readFileSync(join(root, 'app/src/main/assets/plugin_host/subprocess-environment.mjs'), 'utf8');
  for (const [pin, name] of [[subprocessPin, '@deepseek-ai/dsh-subprocess'], [proxyPin, '@deepseek-ai/dsh-http-proxy']]) {
    const manifest = JSON.parse(archiveFile(pin, 'package.json'));
    assert.equal(manifest.name, name);
    assert.equal(manifest.version, '0.3.0-rc.2');
    assert.equal(manifest.license, 'MIT');
    const license = archiveFile(pin, 'LICENSE').trim().split('\n');
    for (const line of license.filter(Boolean)) assert.ok(source.includes(line), line);
  }
});

test('official MCP panel registers its real command and reports an empty offline profile',
  { skip: !available(panelPin), timeout: 20000 }, async t => {
    const p = await open(t, panelPin, undefined, [
      'Unsupported host service: mcpStatus',
      'Unsupported injected services: jobs',
      'Web client contributions require the original web host',
    ]);
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands.map(command => command.name), ['mcp']);
    assert.deepEqual(p.init.native, {});
    const originals = ['package.json', 'lib/index.js', 'lib/schemas-DDd43kl6.js'].map(path =>
      [path, createHash('sha256').update(readFileSync(join(p.pkg, path))).digest('hex')]);
    const command = args => p.request('command', { name: 'mcp', args, sessionId: 'offline-subprocess' });
    const listing = await command('');
    assert.match(listing.text, /No MCP servers configured/);
    await assert.rejects(command('synthetic'), /Unknown MCP server "synthetic" \(configured: none\)/);
    await assert.rejects(command('synthetic tools'), /Unknown MCP server "synthetic"/);
    await assert.rejects(command('synthetic health'), /Unknown MCP server "synthetic"/);
    await assert.rejects(command('synthetic extra extra'), /Usage: \/mcp/);
    assert.match((await command('')).text, /No MCP servers configured/);
    const status = await p.request('status');
    assert.deepEqual(status.issues, [...p.init.issues,
      'Unsupported host service: mcpManager',
      'Unsupported host service: mcpResources',
      'Unsupported host service: jobs',
    ]);
    t.diagnostic(JSON.stringify({ commands: p.init.commands.map(command => command.name),
      tools: p.init.tools, native: p.init.native, listing: listing.text, issues: status.issues }));
    await p.close();
    for (const [path, hash] of originals)
      assert.equal(createHash('sha256').update(readFileSync(join(p.pkg, path))).digest('hex'), hash, path);
  });
