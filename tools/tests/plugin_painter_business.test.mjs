import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const painter = ['dsh-go-imagegen-0.7.5.tgz',
  'sha512-YFrrMqYJSZdEzLjqk7rpgMAHZREE1FM+cCru647hGElCA6ZPVXTviPYi+edz9IuN5i28RLTM1ddhxGQZ4vFXZQ=='];
const issues = [
  'Unsupported injected services: webServer',
  'Unsupported injected services: attachments',
  'Web client contributions require the original web host',
];
const scope = { sessionId: 'offline-painter-business' };
// SHA256 of every regular file in the fixed SRI-verified upstream archive.
const originals = {
  LICENSE: '3babd599f57f899f7274a24591dfc1b18a047690670865568d716d12eb2695b7',
  'lib/client.js': '070d502b1f451edd70d437c68328b769e58103105a624e04ef2009f0ae8f7e5e',
  'lib/index.js': '086a34021f092ee39d5e83c0812722e55296747b0f71cc40cc9e279361c81631',
  'package.json': 'e013df7c07bd36f391f2aabe226e7972d748dad58a3aca29e0e283e451abdbe7',
  'CHANGELOG.md': '12246f1bdb92bd1aeb650f93e85f10f6a33ba3e1774288b004b5dc4847bf6c0a',
  'README.md': '26e1bb3341f739a40d3fa7124d74e471012311f7ddf1567f986427601134ffaa',
  'README.zh.md': 'ee00f265497e46a19a23aca9c92fd9a7d4fd64c548842c0e7f6a71a3a290d097',
  'scripts/check-native.mjs': '4d89c26e7fa2a76c2e87240c5b3aa54296c9aac1cea7ecbb9d268b4db6c1be3a',
  'lib/enhance.mjs': 'dcef350d33622416d9ccfb8e936203d6640ad45efc65a033374ba66f1c067b3d',
  'lib/picker.mjs': 'ab7e410e1976dfdc21b9f9f3ec576746b7996d55dce3846803f37e7269f3626e',
  'scripts/smoke.mjs': '56304b03a5ba6e46ade80373cb8fe1c25249885eccd1642b641406f5c7ee228b',
  'lib/tasks.mjs': '80fe4791be0739c0eaa481f0cca3ae85a5009d6ee8918d04cdeddeb5305a5651',
  'lib/vendors.mjs': '8a791505f554068616bb40659c0c563933db492b80237af350abd54c90feed55',
  'cordis.patch.yml': '6985e42ccdc41302615e6be8bbfbd381e6e94d728af3a7c0c82a06b2028e603b',
};
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const nodes = value => value && typeof value === 'object'
  ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const inserted = result => result.effects.find(effect => effect.type === 'insert')?.text;

async function fixture(t, name) {
  const p = await open(t, painter, undefined, issues, { offlineImports: true });
  const hashes = Object.fromEntries(await Promise.all(Object.keys(originals).map(async file => [file, hash(await readFile(join(p.pkg, file)))])));
  assert.deepEqual(hashes, originals);
  const transcript = [{ op: 'init', result: p.init }];
  let active = p;
  const request = async (op, params = {}) => {
    const result = await active.request(op, params);
    transcript.push({ op, params, result });
    if (result.issues) assert.deepEqual(result.issues, []);
    // Patch effects and live data flush at 4 Hz; wait for the real feed emission.
    if (op === 'invoke') await delay(270);
    return result;
  };
  t.after(async () => {
    if (process.env.MAPLE_PAINTER_EVIDENCE_DIR) {
      await mkdir(process.env.MAPLE_PAINTER_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_PAINTER_EVIDENCE_DIR, name + '.json'),
        JSON.stringify({ package: painter, scope, transcript }, null, 2) + '\n');
    }
  });
  return {
    ...p, request,
    view: () => request('view', { id: 'painters', surface: 'panels', scope }),
    action: (action, value) => request('invoke', { id: 'painters', surface: 'panel', scope,
      action, ...(value === undefined ? {} : { value }), userGesture: true }),
    async restart() {
      await active.close();
      active = await active.restart();
      transcript.push({ op: 'restart', result: active.init });
      return active.init;
    },
    async unchanged() {
      for (const [file, digest] of Object.entries(hashes)) assert.equal(hash(await readFile(join(p.pkg, file))), digest, file);
      transcript.push({ originalPackageFilesUnchanged: true, sha256: hashes });
    },
  };
}

test('market painter opens its original offline native tabs and inserts a selected model instruction',
  { skip: !available(painter) }, async t => {
    const p = await fixture(t, 'panel-selection');
    assert.equal(p.init.native.state, 'ok');
    assert.deepEqual(p.init.tools, []);
    assert.deepEqual(p.init.commands, []);
    assert.equal(p.init.native.contributes['composer.actions'].find(item => item.id === 'pickPainter').ready, true);
    assert.equal(p.init.native.contributes.panels.find(item => item.id === 'painters').ready, true);
    const opened = await p.request('invoke', { id: 'pickPainter', surface: 'composer.actions', scope, userGesture: true });
    assert.deepEqual(opened.effects, [{ type: 'open', page: 'panel:painters' }]);
    const panel = await p.view();
    assert.equal(panel.live, true);
    assert.equal(panel.view.type, 'tabs');
    assert.deepEqual(panel.view.items.map(item => item.label), ['生成', '设置', '供应商']);
    assert.equal(panel.data.set_aspect, '2:3');
    assert.equal(panel.data.set_attachMode, 'inline');
    const pick = nodes(panel.view.items[0]).find(node => node.action?.id === 'pick'
      && node.action.args.tool === 'generate_image');
    assert.ok(pick, 'the original view must expose an image model action');
    const selected = await p.action(pick.action.id, pick.action.args);
    assert.match(inserted(selected), /generate_image/);
    assert.match(inserted(selected), new RegExp('provider=' + pick.action.args.provider));
    assert.match(toast(selected), /^已选 /);
    assert.ok(selected.effects.every(effect => ['insert', 'toast'].includes(effect.type)));
    assert.match(inserted(await p.action('auto')), /provider=auto/);
    assert.equal(toast(await p.action('pick', { tool: 'generate_image', provider: 'missing', model: 'missing' })), '找不到这个模型');
    const english = await p.request('view', { id: 'painters', scope, locale: 'en' });
    // The original view callback reads its first (scope) argument as caps, so
    // passing the public English locale currently keeps the Chinese tab labels.
    assert.deepEqual(english.view.items.map(item => item.label), ['生成', '设置', '供应商']);
    await p.unchanged();
  });

test('market painter stages, discards and persists typed preferences through its original panel and restart',
  { skip: !available(painter) }, async t => {
    const p = await fixture(t, 'preferences');
    const original = await p.view();
    const settingsNodes = nodes(original.view.items[1]);
    const change = async (key, value) => {
      const field = settingsNodes.find(node => node.bind === 'data.set_' + key);
      assert.ok(field?.onChange, key + ' must be reachable from the original view');
      return p.action(field.onChange, { value });
    };
    await change('aspect', '1:1');
    assert.equal((await p.view()).data.stageHint, '有 1 项改动待保存');
    assert.equal(toast(await p.action('discardAll')), '已撤销 1 项改动');
    assert.equal((await p.view()).data.set_aspect, '2:3');
    assert.equal(toast(await p.action('saveAll')), '没有要保存的改动');
    const edits = { aspect: '16:9', count: '3', quality: 'high', pollinationsEnabled: false,
      autoDiscover: false, attachMode: 'link', requestTimeoutMs: 120000 };
    for (const [key, value] of Object.entries(edits)) await change(key, value);
    assert.equal((await p.view()).data.stageHint, '有 7 项改动待保存');
    assert.equal(toast(await p.action('saveAll')), '已保存 7 项改动');
    const saved = await p.view();
    for (const [key, value] of Object.entries(edits)) assert.equal(saved.data['set_' + key], value, key);
    assert.match(inserted(await p.action('auto')), /输出方式：仅链接/);
    const restored = await p.restart();
    assert.equal(restored.config.aspect, '16:9');
    assert.equal(restored.config.count, 3);
    assert.equal(restored.config.pollinationsEnabled, false);
    assert.equal(restored.config.autoDiscover, false);
    assert.equal(restored.config.requestTimeoutMs, 120000);
    assert.equal(restored.config.attachToConversation, true);
    assert.equal(restored.config.inlineAttach, false);
    const after = await p.view();
    for (const [key, value] of Object.entries(edits)) assert.equal(after.data['set_' + key], value, key);
    assert.equal(after.data.stageHint, original.data.stageHint);
    assert.match(inserted(await p.action('auto')), /输出方式：仅链接/);
    await p.unchanged();
  });

test('market painter cancels provider drafts, persists availability and restores it after restart',
  { skip: !available(painter) }, async t => {
    const p = await fixture(t, 'providers');
    const original = await p.view();
    const providerNodes = nodes(original.view.items[2]);
    const edit = providerNodes.find(node => node.action?.id === 'vEdit');
    assert.ok(edit, 'the original provider list must expose Edit');
    const toggle = providerNodes.find(node => node.action?.id === 'vToggle'
      && node.action.args.id === edit.action.args.id);
    assert.ok(toggle, 'the original provider list must expose Toggle');
    const ref = edit.action.args;
    assert.match(toast(await p.action(edit.action.id, ref)), /^正在编辑：/);
    const editing = await p.view();
    const field = nodes(editing.view.items[2]).find(node => node.bind === 'data.d_name');
    assert.equal(field.onChange, 'ed:name');
    await p.action(field.onChange, { text: 'Discarded local name' });
    assert.equal((await p.view()).data.d_name, 'Discarded local name');
    assert.equal(toast(await p.action('vEditCancel')), '已取消编辑');
    await p.action(edit.action.id, ref);
    assert.equal((await p.view()).data.d_name, editing.data.d_name);
    await p.action('vEditCancel');
    const disabled = await p.action(toggle.action.id, ref);
    assert.match(toast(disabled), /已停用$/);
    const vendorFile = join(p.home, 'imagegen-vendors.json');
    const stored = JSON.parse(await readFile(vendorFile, 'utf8'));
    assert.equal(stored.vendors.find(vendor => vendor.id === ref.id).enabled, false);
    assert.ok(stored.vendors.every(vendor => !vendor.apiKey));
    assert.ok((await readdir(p.home)).every(file => !file.startsWith('.imagegen-vendors.json.')));
    const unchanged = await p.view();
    assert.equal(nodes(unchanged.view.items[2]).find(node => node.action?.id === 'vToggle'
      && node.action.args.id === ref.id).label, '启用');
    await p.restart();
    const restored = await p.view();
    assert.equal(nodes(restored.view.items[2]).find(node => node.action?.id === 'vToggle'
      && node.action.args.id === ref.id).label, '启用');
    assert.match(toast(await p.action(toggle.action.id, ref)), /已启用$/);
    assert.equal(JSON.parse(await readFile(vendorFile, 'utf8'))
      .vendors.find(vendor => vendor.id === ref.id).enabled, true);
    await p.restart();
    const enabled = await p.view();
    assert.equal(nodes(enabled.view.items[2]).find(node => node.action?.id === 'vToggle'
      && node.action.args.id === ref.id).label, '停用');
    assert.ok((await readdir(p.home)).every(file => !file.startsWith('.imagegen-vendors.json.')));
    await p.unchanged();
  });
