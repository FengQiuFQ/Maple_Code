import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { available, businessEnv, open, originalHashes, preload, sha256 } from './plugin_business_helpers.mjs';

const archive = ['@twilightrain__dsh-shence-0.1.0.tgz',
  'sha512-pP29RqWhD+6Oa3v8T+O2afVKqTx3+SJWSyd63fAco64jIQNCaITeuoNy4GwGaISfnUcWFPi2cIPor4KSTAd8bg=='];
const hookUrl = new URL('../../app/src/main/assets/plugin_host/compat-shence.mjs', import.meta.url);
const labels = { title: '沈策又过了一天', previous: '上一页', next: '下一页' };
const record = { verified: false };
test.after(async () => {
  if (!process.env.MAPLE_SHENCE_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_SHENCE_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_SHENCE_EVIDENCE_DIR, 'business.json'), JSON.stringify(record, null, 2) + '\n');
});

test('fixed Shence runs the genuine offline game, original controls and persistent saves',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    const fixture = await open(t, archive, async pkg => {
      record.originals = await originalHashes(pkg);
      const script = `
        import assert from 'node:assert/strict';
        import { readFileSync, writeFileSync } from 'node:fs';
        import { join } from 'node:path';
        import { registerHooks } from 'node:module';
        import { pathToFileURL } from 'node:url';
        import { shenceLoadHook, shenceContributions } from ${JSON.stringify(hookUrl.href)};
        const pkg = ${JSON.stringify(pkg)}, labels = ${JSON.stringify(labels)};
        const manifest = JSON.parse(readFileSync(join(pkg, 'package.json'), 'utf8'));
        assert.equal(shenceContributions(manifest, labels), undefined);
        for (const patch of [{ name: 'other' }, { version: '0.1.1' }, { main: 'lib/index.js' },
          { exports: { '.': './other.js' } }]) assert.equal(await shenceLoadHook(pkg, { ...manifest, ...patch }), undefined);
        const hook = await shenceLoadHook(pkg, manifest);
        assert.equal(typeof hook, 'function');
        assert.deepEqual(shenceContributions(manifest, labels), { panels: [{ id:'dsh-shence', title:labels.title, icon:'book-open' }] });
        const source = readFileSync(join(pkg, 'lib/index.js'), 'utf8');
        const url = pathToFileURL(join(pkg, 'lib/index.js')).href;
        for (const target of [url+'?x', url+'#x', url+'.copy']) {
          const raw={format:'module',source}; assert.equal(hook(target,{},()=>raw),raw);
        }
        for (const raw of [{ format:'commonjs',source }, { format:'module',source:source+'\\n' }])
          assert.equal(hook(url,{},()=>raw),raw);
        registerHooks({load:hook});
        const { apply } = await import(url);
        const saved = new Map();
        const file = join(pkg, 'isolated-game-save.json');
        const storage = {
          async get(k) { return saved.get(k); },
          async set(k,v) { saved.set(k,v); writeFileSync(file,JSON.stringify([...saved])); },
          async delete(k) { saved.delete(k); writeFileSync(file,JSON.stringify([...saved])); },
        };
        let panel;
        const ctx = { inject(deps, callback) { assert.deepEqual(deps,['dshGo']);return callback({ dshGo: {
          storage, panel(id, value) { assert.equal(id,'dsh-shence');panel=value; },
        } }); } };
        await apply(ctx);
        const body=()=>panel.view().children[0].text;
        const act=async id=>{await panel.actions[id]();};
        assert.match(body(),/四岁/);
        assert.equal(panel.view().children[1].items.length,9);
        await act('b1');
        assert.equal(JSON.parse(saved.get('shen_zhe_day_v1')).S.day,1);
        if(panel.view().children[1].items.some(x=>x.action==='pb2'))await act('pb2');
        assert.match(body(),/第 1 天/);
        await act('b30');
        assert.equal(JSON.parse(saved.get('shen_zhe_day_v1')).S.day,31);
        // Close an earned milestone with the original modal close control.
        if(panel.view().children[1].items.some(x=>x.action==='pb2'))await act('pb2');
        await act('b360');
        assert.equal(JSON.parse(saved.get('shen_zhe_day_v1')).S.day,391);
        if(panel.view().children[1].items.some(x=>x.action==='pb2'))await act('pb2');
        await act('statsToggle');assert.equal(saved.get('shen_zhe_day_v1_stats'),'1');
        await act('stampBtn');assert.match(body(),/总纲/);
        await act('st-next');assert.equal(saved.get('story_ch'),'1');assert.match(body(),/本传/);
        await act('st-exit');await act('zhuChip');assert.match(body(),/原文格式/);
        await act('zhuChip');await act('bEv');assert.match(body(),/罪证/);
        await act('pb2');await act('achi');assert.match(body(),/成就墙/);
        await act('pb4');
        const reborn=JSON.parse(saved.get('shen_zhe_day_v1'));
        assert.equal(reborn.S.day,0);assert.equal(reborn.S.life,2);assert.equal(reborn.HIST[0].day,391);
        if(panel.view().children[1].items.some(x=>x.action==='pb2'))await act('pb2');
        await act('b1');
        if(panel.view().children[1].items.some(x=>x.action==='pb2'))await act('pb2');
        // Reload the original script and restore exactly the persisted game keys.
        await apply(ctx);
        assert.match(body(),/接上次/);
        assert.equal(JSON.parse(saved.get('shen_zhe_day_v1')).S.day,1);
        await act('stampBtn');assert.match(body(),/本传/);await act('st-exit');
        await act('achi');await act('pb3');assert.equal(saved.has('shen_zhe_day_v1'),false);
        assert.match(body(),/存档已清空/);
        assert.equal(process.permission.has('child'),false);
        assert.equal(process.permission.has('fs.read','C:/Users/Maple'),false);
        process.stdout.write(JSON.stringify({days:391,rebirth:true,chaptersRestored:true,saveRestored:true,
          originalActionHandlers:true,audio:false,network:false,subprocess:false,permission:true}));
      `;
      const result = spawnSync(process.execPath, ['--permission', '--allow-fs-read=' + pkg,
        '--allow-fs-write=' + pkg, '--allow-fs-read=' + dirname(fileURLToPath(hookUrl)),
        '--allow-fs-read=' + preload, '--import', pathToFileURL(preload).href,
        '--input-type=module', '--eval', script], { cwd: pkg, env: businessEnv(pkg), encoding: 'utf8', windowsHide: true });
      assert.equal(result.status, 0, result.error?.message ?? result.stderr);
      record.business = JSON.parse(result.stdout);
    });
    assert.equal(fixture.init.native.state, 'ok');
    assert.deepEqual(fixture.init.issues, []);
    assert.equal(fixture.init.native.contributes.panels.find(row => row.id === 'dsh-shence').ready, true);
    let active = fixture;
    const view = () => active.request('view', { id: 'dsh-shence', surface: 'panels', locale: 'zh-Hans' });
    const invoke = async action => {
      await delay(270);
      return active.request('invoke', { id: 'dsh-shence', surface: 'panel', action, userGesture: true });
    };
    assert.match((await view()).view.children[0].text, /四岁/);
    await invoke('b1');
    const stored = JSON.parse(await readFile(join(fixture.pkg, '.maple-data/storage/@twilightrain__dsh-shence/global.json'), 'utf8'));
    assert.equal(JSON.parse(stored.entries.shen_zhe_day_v1).S.day, 1);
    await active.close();
    active = await fixture.restart();
    assert.match((await view()).view.children[0].text, /接上次/);
    record.host = { nativePanelReady: true, originalButtonThroughHost: true, privateStorageSaved: true,
      hostRestartRestoresSave: true, issues: (await active.request('status')).issues };
    assert.deepEqual(record.host.issues, []);
    await active.close();
    for (const [file, digest] of Object.entries(record.originals))
      assert.equal(sha256(await readFile(join(fixture.pkg, file))), digest, file);
    record.originalFilesUnchanged = true;
    record.verified = true;
  });
