import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { createLaunchEnvironmentSnapshot, DSH_LAUNCH_ENVIRONMENT_KEY, launchEnvironmentOf,
  launchedThroughSsh } from '../../app/src/main/assets/plugin_host/compat-launch-environment.mjs';
import { businessEnv, preload } from './plugin_business_helpers.mjs';

const host = resolve(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/plugin_host/host.mjs');

test('snapshot uses upstream trust order and retains the source and optional path', () => {
  const snapshot = createLaunchEnvironmentSnapshot([
    { source: 'user-env', path: '/fixture/user.env', values: { KEY: 'user', USER_ONLY: 'u' } },
    { source: 'project-env', path: '/fixture/project.env', values: { KEY: 'project', PROJECT_ONLY: 'p' } },
    { source: 'process', values: { KEY: '', LANG: 'C.UTF-8' } },
  ]);
  assert.deepEqual(snapshot.get('KEY'), { value: '', source: 'process' });
  assert.deepEqual(snapshot.getFrom('KEY', ['user-env', 'project-env']),
    { value: 'project', source: 'project-env', path: '/fixture/project.env' });
  assert.deepEqual(snapshot.get('USER_ONLY'), { value: 'u', source: 'user-env', path: '/fixture/user.env' });
  assert.deepEqual(snapshot.getFrom('KEY', ['user-env']), { value: 'user', source: 'user-env', path: '/fixture/user.env' });
  assert.equal(snapshot.getFrom('KEY', []), undefined);
  assert.equal(snapshot.get('MISSING'), undefined);
  assert.equal(snapshot.get('__proto__'), undefined);
  assert.equal(snapshot.get('constructor'), undefined);
});

test('snapshots copy their input, return independent entries and match native name casing', () => {
  const values = { LANG: 'original' }, layer = { source: 'process', values };
  const snapshot = createLaunchEnvironmentSnapshot([layer]);
  values.LANG = 'changed';
  values.ADDED = 'later';
  layer.path = '/fixture/later.env';
  const entry = snapshot.get('LANG');
  entry.value = 'modified result';
  assert.deepEqual(snapshot.get('LANG'), { value: 'original', source: 'process' });
  assert.equal(snapshot.get('ADDED'), undefined);
  assert.deepEqual(snapshot.get('lang'), process.platform === 'win32' ? snapshot.get('LANG') : undefined);
  const duplicate = createLaunchEnvironmentSnapshot([
    { source: 'process', values: { KEY: 'first' } }, { source: 'process', values: { KEY: 'last' } },
  ]);
  assert.equal(duplicate.get('KEY').value, 'last');
});

test('launchEnvironmentOf uses the launcher snapshot and makes a missing mapping explicit', () => {
  const snapshot = createLaunchEnvironmentSnapshot([{ source: 'process', values: { LANG: 'C.UTF-8' } }]);
  assert.equal(launchEnvironmentOf({ get(name) { assert.equal(name, DSH_LAUNCH_ENVIRONMENT_KEY); return snapshot; } }), snapshot);
  assert.equal(DSH_LAUNCH_ENVIRONMENT_KEY, 'launchEnvironment');
  for (const value of [undefined, null])
    assert.throws(() => launchEnvironmentOf({ get: () => value }), /Launch environment snapshot is not available/);
  assert.equal(snapshot.get('KEENABLE_API_KEY'), undefined);
});

test('SSH detection only accepts nonempty process-layer markers', () => {
  const snapshot = layers => createLaunchEnvironmentSnapshot(layers);
  assert.equal(launchedThroughSsh(snapshot([{ source: 'project-env', values: { SSH_CONNECTION: 'fixture' } },
    { source: 'user-env', values: { SSH_TTY: '/fixture/tty' } }])), false);
  assert.equal(launchedThroughSsh(snapshot([{ source: 'process', values: { SSH_CONNECTION: '', SSH_TTY: '' } }])), false);
  assert.equal(launchedThroughSsh(snapshot([{ source: 'process', values: { SSH_CONNECTION: 'fixture' } }])), true);
  assert.equal(launchedThroughSsh(snapshot([{ source: 'process', values: { SSH_TTY: '/fixture/tty' } }])), true);
});

test('real stdio host exposes only accepted locale/color variables and ignores secret and dotenv fixtures', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'maple-launch-environment-')), pkg = join(dir, 'package');
  let child, exit;
  t.after(async () => {
    try { if (child) { child.stdin.end(); await exit; } }
    finally { await rm(dir, { recursive: true, force: true }); }
  });
  await mkdir(join(pkg, '.home'), { recursive: true });
  await writeFile(join(pkg, 'package.json'), JSON.stringify({ name: 'launch-environment-probe', type: 'module', main: './index.mjs' }));
  await writeFile(join(pkg, '.env'), 'KEENABLE_API_KEY=fixture-project-secret\nSSH_CONNECTION=fixture-project-ssh\n');
  await writeFile(join(pkg, '.home/.env'), 'KEENABLE_API_KEY=fixture-user-secret\n');
  await writeFile(join(pkg, 'index.mjs'), `
    import { launchEnvironmentOf, launchedThroughSsh } from '@deepseek-ai/dsh-launch-environment';
    export const inject = ['tools'];
    export function apply(ctx) {
      const snapshot = launchEnvironmentOf(ctx);
      ctx.tools.register({ name: 'launch_probe', parameters: {}, execute() {
        const names = ['LANG', 'LC_ALL', 'NO_COLOR', 'HOME', 'USERPROFILE', 'USER', 'PATH',
          'KEENABLE_API_KEY', 'MAPLE_SECRET_FIXTURE', 'SSH_CONNECTION', 'SystemRoot'];
        return { entries: Object.fromEntries(names.flatMap(name => {
          const entry = snapshot.get(name);
          return entry === undefined ? [] : [[name, entry]];
        })), ssh: launchedThroughSsh(snapshot) };
      } });
    }
  `);
  const env = { ...businessEnv(pkg), LANG: 'C.fixture', LC_ALL: 'C.fixture-all', NO_COLOR: '1',
    USER: 'fixture-user', PATH: '/fixture-path', KEENABLE_API_KEY: 'fixture-process-secret',
    MAPLE_SECRET_FIXTURE: 'fixture-private', SSH_CONNECTION: 'fixture-process-ssh' };
  child = spawn(process.execPath, ['--permission', '--max-old-space-size=192', '--disable-proto=throw',
    '--allow-fs-read=' + dirname(host), '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg,
    '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href, host, pkg],
    { cwd: pkg, env, stdio: ['pipe', 'pipe', 'pipe'] });
  let stderr = '', serial = 0;
  child.stderr.on('data', bytes => { stderr += bytes; });
  exit = new Promise(resolve => child.once('exit', resolve));
  const lines = createInterface({ input: child.stdout });
  const request = (op, params = {}) => new Promise((resolve, reject) => {
    const id = ++serial;
    const onLine = line => {
      clearTimeout(timer);
      try {
        const response = JSON.parse(line);
        assert.equal(response.id, id);
        if (response.error) reject(Error(response.error)); else resolve(response.result);
      } catch (error) { reject(error); }
    };
    const timer = setTimeout(() => { lines.off('line', onLine); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
    lines.once('line', onLine);
    child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
  });
  const init = await request('init');
  assert.deepEqual(init.issues, []);
  assert.deepEqual(init.tools.map(tool => tool.function.name), ['launch_probe']);
  const result = JSON.parse((await request('tool', { name: 'launch_probe', arguments: {} })).text);
  assert.deepEqual(result, { entries: {
    LANG: { value: 'C.fixture', source: 'process' }, LC_ALL: { value: 'C.fixture-all', source: 'process' },
    NO_COLOR: { value: '1', source: 'process' },
  }, ssh: false });
});
