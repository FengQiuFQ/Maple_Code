import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { cp, mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const here = dirname(fileURLToPath(import.meta.url));
const host = resolve(here, '../../app/src/main/assets/plugin_host/host.mjs');
const example = process.env.MAPLE_ESCAPE_PACKAGE_DIR
  ? resolve(process.env.MAPLE_ESCAPE_PACKAGE_DIR) : resolve(here, '../examples/maple-text-escape');
const scope = { sessionId: 'escape-session' };

async function open(t, init = {}) {
  const dir = await mkdtemp(join(tmpdir(), 'maple-text-escape-'));
  const pkg = join(dir, 'package');
  await cp(example, pkg, { recursive: true });
  const child = spawn(process.execPath, ['--permission', '--allow-fs-read=' + dirname(host),
    '--allow-fs-read=' + pkg, '--allow-fs-write=' + pkg, host, pkg], { cwd: pkg, stdio: ['pipe', 'pipe', 'pipe'] });
  let next = 0, stderr = '', lastInvoke = 0;
  const pending = new Map();
  child.stderr.on('data', data => { stderr += data; });
  createInterface({ input: child.stdout }).on('line', line => {
    const response = JSON.parse(line);
    const request = pending.get(response.id);
    if (!request) return;
    pending.delete(response.id);
    clearTimeout(request.timer);
    if (response.error) request.reject(Error(response.error));
    else request.resolve(response.result);
  });
  const exited = new Promise(resolve => child.once('exit', resolve));
  child.once('exit', code => {
    for (const request of pending.values()) {
      clearTimeout(request.timer);
      request.reject(Error(`host exited ${code}: ${stderr}`));
    }
    pending.clear();
  });
  t.after(async () => { child.stdin.end(); await exited; await rm(dir, { recursive: true, force: true }); });
  const request = async (op, params = {}) => {
    // Stay below the unchanged upstream four-invocations-per-second limit.
    if (op === 'invoke') {
      const delay = 270 - (Date.now() - lastInvoke);
      if (delay > 0) await new Promise(resolve => setTimeout(resolve, delay));
      lastInvoke = Date.now();
    }
    const id = ++next;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => { pending.delete(id); reject(Error(`${op} timed out: ${stderr}`)); }, 10000);
      pending.set(id, { resolve, reject, timer });
      child.stdin.write(JSON.stringify({ id, op, params }) + '\n');
    });
  };
  const initialized = await request('init', { locale: 'en', ...init });
  const invoke = (action, extra = {}) => request('invoke', {
    id: 'escape', surface: 'panel', scope, action, userGesture: true, ...extra,
  });
  const read = (draft, extra = {}) => request('invoke', {
    id: 'read-draft', surface: 'composer.actions', scope, context: { draft }, userGesture: true, ...extra,
  });
  const view = (extra = {}) => request('view', { id: 'escape', scope, ...extra });
  return { init: initialized, request, invoke, read, view };
}

const patch = response => {
  assert.deepEqual(response.issues, []);
  return response.effects.find(effect => effect.type === 'patch').data;
};
async function until(p, expected) {
  const deadline = Date.now() + 2500;
  let value;
  do {
    value = await p.request('feed', { id: 'escape', scope });
    if (expected(value)) return value;
    await new Promise(resolve => setTimeout(resolve, 25));
  } while (Date.now() < deadline);
  assert.fail('Feed state not reached: ' + JSON.stringify(value));
}

test('original manifest v1 mounts without dependencies; all action rows are full width and localized', async t => {
  const p = await open(t);
  assert.equal(p.init.native.state, 'ok');
  assert.equal(p.init.native.contributes['composer.actions'][0].ready, true);
  assert.equal(p.init.native.contributes.panels[0].ready, true);
  assert.deepEqual(p.init.issues, []);
  const labels = [];
  for (const locale of ['en', 'zh-Hans', 'zh-Hant']) {
    const panel = await p.view({ locale, components: [] });
    assert.equal(panel.view.v, 1);
    const rows = panel.view.children.filter(node => node.type === 'actions');
    assert.equal(rows.length, 9);
    assert.ok(rows.every(row => row.items.length === 1));
    labels.push(rows[0].items[0].label);
    assert.ok(panel.stats.nodes < 120);
  }
  assert.deepEqual(labels, ['Edit source', '编辑原文', '編輯原文']);
  const basic = await p.view({ features: [] });
  assert.equal(basic.view.children.filter(node => node.type === 'actions').length, 8);
  assert.ok(basic.view.children.some(node => node.text?.includes?.('composer draft')));
  const resources = await Promise.all(['en', 'zh-Hans', 'zh-Hant'].map(locale => readFile(join(example, 'locales', locale + '.json'), 'utf8').then(JSON.parse)));
  assert.deepEqual(Object.keys(resources[1]).sort(), Object.keys(resources[0]).sort());
  assert.deepEqual(Object.keys(resources[2]).sort(), Object.keys(resources[0]).sort());
});

test('real composer draft round trips JSON, publishes revisions, copies and inserts exact Unicode text', async t => {
  const p = await open(t);
  const source = '  🍁 "Maple"\\path\n\t繁體 & text  ';
  const opened = await p.read(source);
  assert.deepEqual(opened.issues, []);
  assert.equal(opened.effects[0].page, 'panel:escape');
  const before = await p.view();
  assert.equal(before.data.inputText, source);
  assert.equal(before.data.inputCount, `${[...source].length}/500`);
  const converted = await p.invoke('json-encode');
  assert.deepEqual(converted.effects.map(effect => effect.type), ['patch']);
  const data = patch(converted);
  assert.equal(data.resultText, JSON.stringify(source));
  assert.equal(data.inputText, source);
  assert.deepEqual((await p.invoke('copy')).effects, [{ type: 'copy', text: JSON.stringify(source) }]);
  assert.deepEqual((await p.invoke('insert')).effects, [{ type: 'insert', text: JSON.stringify(source) }]);
  const feed = await until(p, value => value.rev !== before.rev && value.data.resultText === data.resultText);
  assert.equal(feed.data.inputText, source);
  await p.read(JSON.stringify(source));
  assert.equal(patch(await p.invoke('json-decode')).resultText, source);
  assert.equal((await p.view({ scope: { sessionId: 'another-session' } })).data.resultCount, '—');
});

test('negotiated v2 spans keep markup literal; long previews fit each native text limit', async t => {
  const p = await open(t);
  const source = '**粗体** `code` [x](y) 🍁';
  await p.read(source);
  const converted = patch(await p.invoke('json-encode'));
  const panel = await p.view();
  assert.equal(panel.view.v, 2);
  const previews = panel.view.children.filter(node => node.spans);
  assert.equal(previews.length, 4);
  assert.deepEqual(previews[0].spans, [{ text: { $: 'data.inputText' }, mono: true }]);
  assert.equal(panel.data.inputText, source);
  assert.equal(converted.resultParts.join(''), JSON.stringify(source));
  assert.equal((await p.view({ components: [] })).view.v, 1);
  await p.read('🍁'.repeat(500));
  const large = patch(await p.invoke('url-encode'));
  assert.deepEqual(large.resultParts.map(part => part.length), [2000, 2000, 2000]);
  assert.equal(large.resultParts.join(''), large.resultText);
  assert.equal((await p.invoke('copy')).effects[0].text, large.resultText);
});

test('HTML entities and URL components round trip through actual callbacks without recursive decoding', async t => {
  const p = await open(t);
  const source = '🍁 <tag a="x">&\'é\'</tag>\n';
  await p.read(source);
  const encoded = patch(await p.invoke('html-encode')).resultText;
  assert.equal(encoded, '🍁 &lt;tag a=&quot;x&quot;&gt;&amp;&#39;é&#39;&lt;/tag&gt;\n');
  await p.read(encoded);
  assert.equal(patch(await p.invoke('html-decode')).resultText, source);
  await p.read('&copy; &NotEqualTilde; &#127809; &#x1F341; &#128; &amp;lt; &unknown; &constructor;');
  assert.equal(patch(await p.invoke('html-decode')).resultText, '© ≂̸ 🍁 🍁 € &lt; &unknown; &constructor;');
  await p.read('中文 + /?=&🍁');
  const url = patch(await p.invoke('url-encode')).resultText;
  assert.equal(url, '%E4%B8%AD%E6%96%87%20%2B%20%2F%3F%3D%26%F0%9F%8D%81');
  await p.read(url);
  assert.equal(patch(await p.invoke('url-decode')).resultText, '中文 + /?=&🍁');
  await p.read('a+b');
  assert.equal(patch(await p.invoke('url-decode')).resultText, 'a+b');
});

test('native prompt edits the source, cancel keeps it, and a consumed prompt token stays consumed', async t => {
  const p = await open(t);
  await p.read('before');
  const edit = await p.invoke('edit');
  assert.deepEqual(edit.issues, []);
  const prompt = edit.effects[0];
  assert.equal(prompt.type, 'prompt');
  assert.equal(prompt.fields[0].default, 'before');
  assert.equal(prompt.fields[0].maxLength, 500);
  const value = 'after "🍁"\n\t line';
  const submitted = { action: prompt.action, promptId: prompt.promptId, value: { submitted: true, values: { text: value } } };
  assert.equal(patch(await p.invoke(prompt.action, submitted)).inputText, value);
  await assert.rejects(p.invoke(prompt.action, submitted), /active prompt/);
  const cancel = (await p.invoke('edit')).effects[0];
  const cancelled = await p.invoke(cancel.action, { promptId: cancel.promptId, value: { submitted: false } });
  assert.deepEqual(cancelled.effects, []);
  assert.equal((await p.view()).data.inputText, value);
  assert.equal(patch(await p.invoke('json-encode')).resultText, JSON.stringify(value));
});

test('malformed conversions preserve the source and prior successful result, then recover', async t => {
  const p = await open(t);
  for (const [source, action, reason] of [
    ['"bad\\q"', 'json-decode', /Invalid JSON/],
    ['{"x":1}', 'json-decode', /Expected a JSON string/],
    ['%E4%A', 'url-decode', /Invalid URL/],
    ['&#xD800;', 'html-decode', /valid Unicode/],
    ['"\\r"', 'json-decode', /control characters/],
  ]) {
    await p.read(source);
    const good = patch(await p.invoke('json-encode'));
    const failed = await p.invoke(action);
    const kept = patch(failed);
    assert.equal(kept.inputText, source);
    assert.equal(kept.resultText, good.resultText);
    assert.match(kept.errorText, reason);
    assert.ok(failed.effects.every(effect => !['copy', 'insert'].includes(effect.type)));
    assert.equal(patch(await p.invoke('html-encode')).errorText, '');
  }
});

test('native limits reject without truncation; full result remains copyable and sessions gate insertion', async t => {
  const p = await open(t);
  const source = '🍁'.repeat(500);
  await p.read(source);
  const good = patch(await p.invoke('url-encode'));
  assert.equal(good.inputCount, '500/500');
  assert.equal(good.resultCount, '6000');
  assert.equal((await p.invoke('copy')).effects[0].text, '%F0%9F%8D%81'.repeat(500));
  const tooLong = patch(await p.invoke('insert'));
  assert.match(tooLong.errorText, /2,000/);
  assert.equal(tooLong.resultText, good.resultText);
  const rejected = await p.read(source + '🍁');
  assert.deepEqual(rejected.issues, []);
  const kept = (await p.view()).data;
  assert.equal(kept.inputText, source);
  assert.equal(kept.resultText, good.resultText);
  assert.match(kept.errorText, /500 Unicode/);
  await p.read('one', { scope: {} });
  await p.invoke('json-encode', { scope: {} });
  assert.match(patch(await p.invoke('insert', { scope: {} })).errorText, /in a chat/);
});

test('empty inputs and an empty decoded result report real state without invalid native text effects', async t => {
  const p = await open(t);
  assert.match(patch(await p.invoke('copy')).errorText, /conversion/);
  assert.deepEqual((await p.read('')).issues, []);
  assert.match((await p.view()).data.errorText, /draft is empty/);
  await p.read('""');
  const decoded = patch(await p.invoke('json-decode'));
  assert.equal(decoded.resultCount, '0');
  assert.equal(decoded.resultText, '(Empty text)');
  const copy = await p.invoke('copy');
  assert.deepEqual(copy.issues, []);
  assert.ok(copy.effects.every(effect => effect.type !== 'copy'));
  assert.match(patch(copy).errorText, /result is empty/);
});
