import assert from 'node:assert/strict';
import { join } from 'node:path';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { setTimeout as delay } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';
import test from 'node:test';
import { opencodeLoadHook } from '../../app/src/main/assets/plugin_host/compat-opencode.mjs';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const pkg = ['dsh-opencode-go-0.7.0.tgz',
  'sha512-/u8SCKuDsnadALJYG28HCqGjLLgvEs4LPFnAGzgvo7owxg36gMfOyG0LAd0a0d4PTEwR7myvD7N7eUqufYwzXg=='];
const issues = ['Web client contributions require the original web host'];
const header = 'day,user_type,user_id,user_name,provider,model,requests,input_tokens,output_tokens,cache_read_tokens,cache_write_5m_tokens,cache_write_1h_tokens,cost_micro_cents,cost_usd';

test('OpenCode Go parses original exports, renders current-session events and restores local provider settings',
  { skip: !available(pkg), timeout: 120000 }, async t => {
    const record = { package: pkg, starts: [], transcript: [], verified: false, originalFilesUnchanged: false,
      businessScope: 'unconfigured Go account: empty model directory, native local usage and explicitly supplied CSV; no online quota or inference requests' };
    t.after(async () => {
      const output = process.env.MAPLE_OPENCODE_EVIDENCE_DIR;
      if (!output) return;
      await mkdir(output, { recursive: true });
      await writeFile(join(output, 'business.json'), JSON.stringify(record, null, 2));
    });
    let p = await open(t, pkg, async dir => {
      record.originals = await originalHashes(dir);
      assert.equal(Object.keys(record.originals).length, 17);
      record.dependencies = stageLocked(dir);
      assert.equal(Object.keys(record.dependencies.closure).length, 70);
      assert.deepEqual(record.dependencies.roots, { '@opencode/ai': '0.0.0-dev-1450', undici: '7.30.5' });
      const manifest = JSON.parse(await readFile(join(dir, 'package.json')));
      const hook = await opencodeLoadHook(dir, manifest);
      const entry = pathToFileURL(join(dir, manifest.main)).href;
      const src = await readFile(join(dir, manifest.main));
      const next = () => ({ source: src, format: 'module' });
      assert.notEqual(hook(entry, {}, next).source, src);
      const changed = { format: 'module', source: Buffer.concat([src, Buffer.from('\n')]) };
      assert.equal(hook(entry, {}, () => changed), changed);
      assert.equal(await opencodeLoadHook(dir, { ...manifest, version: '0.7.1' }), undefined);
    }, issues);
    const a = { sessionId: 'oc-a' }, b = { sessionId: 'oc-b' };
    const start = () => {
      record.starts.push(p.init);
      assert.equal(p.init.registeredSessionEvents, true);
      assert.equal(p.init.registeredLlmStream, false);
      assert.equal(p.init.schema.properties.apiKey.writeOnly, true);
      assert.equal(p.init.schema.properties.apiKey.format, 'password');
      assert.deepEqual(p.init.schema.properties.transport.enum, ['http', 'websocket']);
      assert.equal(Object.hasOwn(p.init.config, 'apiKey'), false);
      assert.deepEqual(p.init.modelRoutes, []);
      assert.deepEqual(p.init.tools.map(t => t.function.name), ['opencode_usage_csv']);
      const entries = Object.values(p.init.native.contributes).flat();
      assert.equal(entries.length, 8);
      assert.ok(entries.every(item => item.ready));
    };
    const send = async (op, params) => {
      try {
        const result = await p.request(op, params);
        record.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        record.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const view = (id, scope = a, locale = 'zh-Hans') => send('view', { id, surface: 'panels', scope, locale });
    const strip = (scope = a) => send('feed', { id: 'go-quota', surface: 'composer.strip', scope });
    const action = async (id, action, value, scope = a) => {
      await delay(275);
      const response = await send('invoke', { id, action, scope, surface: 'panel', locale: 'zh-Hans', userGesture: true, value: { value } });
      await delay(275);
      return response.effects;
    };
    const emit = (scope, id, provider, usage, atMs) => send('event', { name: 'llm.usage', data: {
      sessionId: scope.sessionId, llm: { id, provider, model: 'alpha', usage, atMs },
    } });
    const csv = (csv, range = '7d', through = '2026-12-25') =>
      send('tool', { name: 'opencode_usage_csv', arguments: { csv, range, through }, sessionId: a.sessionId });
    start();
    const raw = [header, '2026-12-18,x,ignore-id,Private,go,old,20,999,1,1,1,1,800,0',
      '2026-12-19,x,ignore-id,"Name, Private",go,"alpha,one",2,60,11,4,5,1,9007199254740993,0',
      '2026-12-25,x,ignore-id,Private,go,"alpha,one",1,70,10,20,0,0,5,0',
      '2026-12-25,x,ignore-id,Private,go,beta,1,2,3,0,0,0,7,0',
      '2026-12-26,x,ignore-id,Private,go,future,1,1000,0,0,0,0,70,0'].join('\r\n');
    const r = JSON.parse((await csv('\uFEFF' + raw)).text);
    assert.equal(r.totals.costMicroCents, '9007199254741005');
    assert.equal(r.totals.tokens, '186');
    assert.equal(r.totals.cacheWriteTokens, '6');
    assert.equal(r.totals.requests, '4');
    assert.equal(r.byDay.length, 7);
    assert.equal(r.byDay[1].tokens, '0');
    assert.deepEqual(r.byModel.map(x => x.model), ['alpha,one', 'beta']);
    assert.doesNotMatch(JSON.stringify(r), /ignore-id|Private|future/);
    assert.equal(JSON.parse((await csv(raw, 'today')).text).totals.tokens, '105');
    await assert.rejects(csv(raw.replace('2026-12-25', '2026-02-30')), /Invalid official usage CSV/);
    await assert.rejects(csv(raw.replace('requests', 'model')), /Invalid official usage CSV/);
    await assert.rejects(csv(raw.replace('9007199254740993', '-1')), /Invalid official usage CSV/);
    await assert.rejects(csv(raw, 'today', '2026-02-29'), /Invalid OpenCode usage input/);
    const empty = await view('go-usage');
    assert.equal(empty.view.type, 'stack');
    assert.equal(empty.data.totals.requests, '0');
    assert.match((await view('go-usage', {}, 'en')).data.notice, /Open a chat/);
    assert.deepEqual((await strip({})).data, { text: null });
    assert.equal((await view('go-console')).data.tokens, '0');
    const accounts = await view('go-accounts');
    assert.equal(accounts.data.showComposerQuota, true);
    assert.match(JSON.stringify(accounts.view), /API Key/i);
    assert.doesNotMatch(JSON.stringify(accounts.view), /quota-refresh|models-refresh/);
    assert.deepEqual(await send('models.list', {}), { modelRoutes: [] });
    assert.equal((await action('go-console', 'open-source'))[0].page, 'panel:go-accounts');
    assert.equal((await action('go-accounts', 'open-usage'))[0].page, 'panel:go-usage');
    assert.equal((await action('go-usage', 'usage-copy'))[0].type, 'toast');
    const provider = 'dsh-opencode-go';
    const counts = { inputTokens: 15, outputTokens: 8, cacheReadTokens: 1 };
    assert.deepEqual(await emit(a, 'one:0', provider, counts), { accepted: true });
    assert.deepEqual(await emit(a, 'one:0', provider, counts), { accepted: false });
    await emit(a, 'one:1', provider, { inputTokens: 6, outputTokens: 2 }, Date.now() - 2 * 86400000);
    await emit(a, 'one:2', provider, { outputTokens: 21 });
    await emit(a, 'one:3', 'local-B', { inputTokens: 99, outputTokens: 1 });
    await emit(b, 'two:0', provider, { inputTokens: 4, outputTokens: 1 });
    await delay(300);
    const first = (await view('go-usage')).data;
    assert.equal(first.totals.tokens, '32');
    assert.equal(first.totals.requests, '2');
    assert.deepEqual(first.rows, [['alpha', '2', '32', '—']]);
    assert.equal(first.chart.series[0].values.reduce((acc, x) => acc + x), 32);
    assert.equal((await view('go-usage', b)).data.totals.tokens, '5');
    assert.equal((await strip()).data.text, 'Go · 32 tokens');
    await action('go-usage', 'usage-range', 'today');
    assert.equal((await view('go-usage')).data.totals.tokens, '24');
    assert.equal((await view('go-usage', b)).data.range, '7d');
    const [copy] = await action('go-usage', 'usage-copy');
    assert.equal(copy.type, 'copy');
    assert.match(copy.text, /Tokens: 24/);
    assert.match(copy.text, /花费: —/);
    await assert.rejects(action('go-accounts', 'usage-provider', 'not-observed'), /Unknown usage provider/);
    await action('go-accounts', 'usage-provider', 'local-B');
    assert.equal((await view('go-console')).data.tokens, '100');
    assert.equal((await view('go-usage', b)).data.totals.tokens, '0');
    await action('go-accounts', 'settings-strip', false);
    assert.deepEqual((await strip()).data, { text: null });
    await p.close();
    p = await p.restart();
    start();
    const saved = (await view('go-accounts')).data;
    assert.equal(saved.provider, 'local-B');
    assert.equal(saved.showComposerQuota, false);
    assert.equal((await view('go-usage')).data.totals.requests, '0');
    assert.deepEqual((await strip()).data, { text: null });
    await emit(a, 'new:0', 'local-B', counts);
    await delay(300);
    assert.equal((await view('go-usage')).data.totals.tokens, '24');
    assert.deepEqual((await send('status', {})).issues, issues);
    await p.close();
    for (const [path, digest] of Object.entries(record.originals)) {
      assert.equal(sha256(await readFile(join(p.pkg, path))), digest);
    }
    record.originalFilesUnchanged = true;
    record.verified = true;
  });
