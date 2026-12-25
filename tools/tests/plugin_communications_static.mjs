import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { gunzipSync } from 'node:zlib';
import test from 'node:test';
import { communicationsLoadHook } from '../../app/src/main/assets/plugin_host/compat-communications.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const packages = join(root, 'work', 'dsh-go-audit-233', 'packages');
const cases = [
  { name: 'dsh-xiaomi-tts', version: '5.8.1', files: ['lib/src--KGlBM-V.js', 'lib/speech-data-DyjLds-n.js', 'lib/passport.js'] },
  { name: 'dsh-talk', version: '0.3.43', files: ['lib/index.js'] },
  { name: 'dsh-realtime-assistant', version: '0.2.1', files: ['lib/index.js', 'lib/config.js', 'lib/call.js', 'lib/voices.js', 'lib/voice-panel.js'] },
  { name: '@sophiacyl/dsh-plugin-waves', version: '0.1.0-beta.2', files: ['lib/index.js', 'lib/host/service.js'] },
  { name: 'dsh-aiyayi', version: '1.32.4', files: ['lib/index.js', 'lib/home.js'] },
];

// Read source members only. No original entry, dependency or plugin callback is
// imported/executed. Generated text goes solely to Node's syntax checker.
function sourceMembers(bytes) {
  const tar = gunzipSync(bytes), members = new Map();
  for (let offset = 0; offset + 512 <= tar.length;) {
    const header = tar.subarray(offset, offset + 512);
    if (header.every(byte => byte === 0)) break;
    const string = (a, b) => header.toString('utf8', a, b).replace(/\0.*$/su, '');
    const name = string(0, 100), size = parseInt(string(124, 136).trim(), 8) || 0;
    const prefix = string(345, 500);
    const full = prefix ? prefix + '/' + name : name;
    assert(!full.startsWith('/') && !full.split('/').includes('..'));
    if (header[156] === 0 || header[156] === 48) members.set(full, tar.subarray(offset + 512, offset + 512 + size));
    offset += 512 + Math.ceil(size / 512) * 512;
  }
  return members;
}

test('communications hook ignores unknown release before reading files', async () => {
  assert.equal(await communicationsLoadHook('/missing-communication-fixture', { name: 'other', version: '1.0.0' }), undefined);
});

for (const item of cases) {
  const archive = join(packages, item.name.replace('/', '__') + '-' + item.version + '.tgz');
  test(item.name + ': fixed source transforms remain valid modules', { skip: !existsSync(archive) }, async () => {
    const bytes = await readFile(archive);
    const plans = JSON.parse(await readFile(join(root, 'work/plugin-dev/audit23/round42/installs/plans-256.json'), 'utf8'));
    const plan = plans.find(plan => plan.name === item.name && plan.version === item.version);
    assert.equal('sha512-' + createHash('sha512').update(bytes).digest('base64'), plan.sri);
    const members = sourceMembers(bytes);
    const manifest = JSON.parse(members.get('package/package.json'));
    const dir = await mkdtemp(join(tmpdir(), 'maple-communications-static-'));
    try {
      for (const file of item.files) {
        const path = join(dir, file);
        await mkdir(dirname(path), { recursive: true });
        await writeFile(path, members.get('package/' + file));
      }
      const hook = await communicationsLoadHook(dir, manifest);
      assert.equal(typeof hook, 'function');
      const changed = new Map();
      for (const file of item.files) {
        const source = members.get('package/' + file).toString('utf8');
        const result = hook(pathToFileURL(join(dir, file)).href, {}, () => ({ format: 'module', source }));
        assert.notEqual(result.source, source);
        const syntax = spawnSync(process.execPath, ['--check', '--input-type=module'], { input: result.source, encoding: 'utf8', timeout: 15000 });
        assert.equal(syntax.status, 0, file + ': ' + syntax.stderr);
        changed.set(file, result.source);
      }
      if (item.name === 'dsh-xiaomi-tts') {
        const entry = changed.get('lib/src--KGlBM-V.js');
        assert(entry.includes('new SpeechHost(e,'));
        assert(entry.includes('Hn=[]'));
        assert(entry.includes('registerDshGo({'));
        assert(changed.get('lib/speech-data-DyjLds-n.js').includes(JSON.stringify(join(dir, '.maple-data', 'speech'))));
      } else if (item.name === 'dsh-talk') {
        const entry = changed.get('lib/index.js');
        assert(entry.includes('registerTalkTranscription(ctx, service)'));
        assert(entry.includes('new TalkService(ctx, config, resolved, 5)'));
        assert(entry.includes('ttsFallbackToBrowser: false'));
      } else if (item.name === 'dsh-realtime-assistant') {
        assert(changed.get('lib/config.js').includes("z.string().default('').role('secret')"));
        assert(changed.get('lib/index.js').includes("typeof injected.dshGo.realtime === 'function'"));
        assert(changed.get('lib/voice-panel.js').includes('settings.update(ctx.fiber.entry.options.id'));
      } else if (item.name === '@sophiacyl/dsh-plugin-waves') {
        assert(changed.get('lib/index.js').includes('registerNative(ctx, client, results)'));
        assert(!changed.get('lib/host/service.js').includes('...serviceDirCandidates(),'));
      } else {
        assert(changed.get('lib/home.js').includes('Memory pointer must remain in this plugin private directory'));
        assert(changed.get('lib/index.js').includes("name: 'remember'"));
      }
      await writeFile(join(dir, item.files[0]), 'export const changed = true;');
      assert.equal(await communicationsLoadHook(dir, manifest), undefined);
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });
}
