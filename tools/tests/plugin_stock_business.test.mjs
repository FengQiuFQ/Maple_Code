import assert from 'node:assert/strict';
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const pick = ['dsh-go-pick-goods-0.3.2.tgz',
  'sha512-1DfGWTqz9L43UXmM15EcoCGPoz51+jKWFTq8pILnPKM/cs2v/Yd98tCy67aerWmvz0b6uQZ/lwTsvfOd/+z4UQ=='];
const calendar = ['dsh-gacha-calendar-go-0.13.1.tgz',
  'sha512-cNfnMD252EUhUcYY8zFOvji39aj4jJ3g2+JfJoMWzho8fF7lz56/mOa+nOzEpy5kUjxsvGTuRATbOy57htRkeQ=='];
const catalogPath = new URL('../../app/src/main/assets/plugin_dependencies.json', import.meta.url);
const defaults = ['genshin', 'hsr', 'zzz', 'wuwa', 'arknights', 'r1999'];
const nodes = value => value && typeof value === 'object' ? [value, ...Object.values(value).flatMap(nodes)] : [];
const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
const storePath = pkg => join(pkg, '.maple-data', '.dsh', 'dsh-go', 'data', 'dsh-gacha-calendar-go', 'calendar.json');

async function until(read, accept) {
  const deadline = Date.now() + 3000;
  let value;
  do {
    value = await read();
    if (accept(value)) return value;
    await delay(25);
  } while (Date.now() < deadline);
  assert.fail('Original panel did not reach the expected state: ' + JSON.stringify(value));
}

async function fixture(t, spec, name, prepare) {
  const catalog = await readFile(catalogPath), transcript = [], artifacts = {};
  let hashes, active, verified = false, hostCloseChecks = 0;
  t.after(async () => {
    const directory = process.env.MAPLE_STOCK_EVIDENCE_DIR;
    if (!directory) return;
    await mkdir(directory, { recursive: true });
    await writeFile(join(directory, name + '.json'), JSON.stringify({
      package: spec, originalFileCount: Object.keys(hashes ?? {}).length, originalHashes: hashes,
      dependencyCatalog: { pins: JSON.parse(catalog).length, sha256: sha256(catalog) },
      offlineImports: true, hostCloseChecks, verified, artifacts, transcript,
    }, null, 2) + '\n');
    await writeFile(join(directory, name + '.jsonl'), transcript.map(entry => JSON.stringify(entry)).join('\n') + '\n');
  });
  const first = await open(t, spec, async pkg => {
    hashes = await originalHashes(pkg);
    const manifest = JSON.parse(await readFile(join(pkg, 'package.json')));
    assert.equal(`${manifest.name}-${manifest.version}.tgz`, spec[0]);
    assert.deepEqual(manifest.dependencies ?? {}, {});
    assert.deepEqual(manifest.optionalDependencies ?? {}, {});
    await prepare?.(pkg);
  }, [], { offlineImports: true });
  active = first;
  assert.equal(first.init.native.state, 'ok');
  assert.deepEqual(first.init.tools, []);
  assert.deepEqual(first.init.commands, []);
  transcript.push({ op: 'init', result: first.init });
  const request = async (op, params = {}) => {
    try {
      const result = await active.request(op, params);
      transcript.push({ op, params: structuredClone(params), result });
      if (result.issues) assert.deepEqual(result.issues, []);
      return result;
    } catch (error) {
      transcript.push({ op, params: structuredClone(params), error: error.message });
      throw error;
    } finally {
      // Respect the real host's four-invocations-per-second token bucket.
      if (op === 'invoke') await delay(270);
    }
  };
  const view = (id, scope = { sessionId: 'offline-stock' }) => request('view', { id, surface: 'panels', scope });
  const action = (id, action, value, scope = { sessionId: 'offline-stock' }) => request('invoke', {
    id, surface: 'panel', scope, action, ...(value === undefined ? {} : { value }), userGesture: true,
  });
  return {
    ...first, artifacts, request, view, action,
    async restart() {
      await active.close();
      hostCloseChecks += 1;
      active = await active.restart();
      assert.deepEqual(active.init, first.init);
      transcript.push({ op: 'restart', result: active.init });
    },
    async finish() {
      await active.close();
      hostCloseChecks += 1;
      for (const [file, digest] of Object.entries(hashes)) assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
      assert.equal(sha256(await readFile(catalogPath)), sha256(catalog));
      verified = true;
    },
  };
}

async function calendarData(p, accept = data => Object.keys(data?.follow ?? {}).length > 0, scope) {
  return until(async () => (await p.view('calendar', scope)).data, accept);
}

async function navigate(p, page, scope) {
  const panel = await p.view('calendar', scope);
  const control = nodes(panel.data).find(node => node.type === 'segmented' && node.bind === 'data.navigation');
  if (control) {
    assert.ok(control.options.some(option => option.value === page));
    await p.action('calendar', control.onChange, { value: page }, scope);
  } else {
    const action = { recent: 'recent', games: 'home', settings: 'settings' }[page];
    assert.ok(nodes(panel.view).some(node => node.action === action));
    await p.action('calendar', action, undefined, scope);
  }
  return calendarData(p, data => data?.navigation === page, scope);
}

async function follow(p, id, value) {
  const data = await calendarData(p);
  const control = nodes(data.imageRows).find(node => node.action?.id === 'set-follow' && node.action.args.id === id);
  assert.ok(control, 'the original settings rows must expose ' + id);
  await p.action('calendar', control.action.id, { ...control.action.args, value });
  return calendarData(p, data => data.follow[id] === value);
}

test('market pick-goods renders all original tables and returns all 25 reachable draft, copy and navigation effects across restart',
  { skip: !available(pick), timeout: 30_000 }, async t => {
    const p = await fixture(t, pick, 'pick-goods');
    assert.equal(p.init.registeredSkills, 1);
    assert.deepEqual(p.init.native.contributes.panels.map(panel => panel.id).sort(), ['book', 'entry', 'std']);
    assert.ok(p.init.native.contributes.panels.every(panel => panel.ready));
    const panels = Object.fromEntries(await Promise.all(['entry', 'book', 'std'].map(async id => [id, await p.view(id)])));
    for (const panel of Object.values(panels)) {
      assert.equal(panel.live, false);
      assert.equal(panel.data, null);
      assert.equal(panel.view.type, 'stack');
    }
    const bookTables = nodes(panels.book.view).filter(node => node.type === 'table');
    const standardTables = nodes(panels.std.view).filter(node => node.type === 'table');
    assert.deepEqual(bookTables.map(table => [table.columns.length, table.rows.length]), [[2, 5], [3, 8]]);
    assert.deepEqual(standardTables.map(table => [table.columns.length, table.rows.length]), [[4, 16], [4, 14], [2, 8]]);
    for (const table of [...bookTables, ...standardTables]) assert.ok(table.rows.every(row => row.length === table.columns.length));
    const skill = await p.request('skills.get', { name: 'pick-goods' });
    const originalSkill = await readFile(join(p.pkg, 'skill', 'pick-goods', 'SKILL.md'), 'utf8');
    assert.equal(skill.content, originalSkill.replace(/^---[^\n]*\r?\n[\s\S]*?\r?\n---[^\n]*\r?\n/, '').trim());
    const actions = new Map();
    for (const [panel, result] of Object.entries(panels)) {
      for (const node of nodes(result.view)) if (typeof node.action === 'string') actions.set(node.action, panel);
    }
    assert.equal(actions.size, 25);
    const run = async () => {
      const effects = {};
      for (const [action, id] of actions) {
        const result = await p.action(id, action);
        effects[action] = result.effects;
        if (action.startsWith('open-')) {
          assert.deepEqual(result.effects, [{ type: 'open', page: 'panel:' + action.slice(5) }]);
        } else if (action === 'copy-warn') {
          assert.ok(result.effects.some(effect => effect.type === 'copy' && effect.text.includes('2026-12-23')));
          assert.equal(toast(result), '警戒线已复制');
        } else {
          const inserted = result.effects.find(effect => effect.type === 'insert')?.text;
          assert.ok(inserted?.trim().length > 0, action);
          assert.ok(result.effects.every(effect => ['insert', 'toast'].includes(effect.type)));
          if (action.startsWith('plat:')) assert.match(inserted, /我要买的是：$/);
          if (['brief', 'vet', 'brand', 'variant', 'verify', 'favorite'].includes(action)) assert.match(inserted, /pick-goods/);
        }
      }
      return effects;
    };
    const before = await run();
    for (const [id, panel] of [['pick-book', 'book'], ['pick-std', 'std']]) {
      const result = await p.request('invoke', { id, surface: 'composer.tools', scope: { sessionId: 'offline-stock' }, userGesture: true });
      assert.deepEqual(result.effects, [{ type: 'open', page: 'panel:' + panel }]);
    }
    await assert.rejects(p.action('entry', 'cat:round42-missing'), /No handler for entry\/cat:round42-missing/);
    await p.restart();
    for (const id of Object.keys(panels)) assert.deepEqual((await p.view(id)).view, panels[id].view);
    assert.deepEqual(await p.request('skills.get', { name: 'pick-goods' }), skill);
    assert.deepEqual(await run(), before);
    p.artifacts.tables = { book: bookTables, standards: standardTables };
    p.artifacts.actions = before;
    p.artifacts.capabilityBoundary = 'Original package has static guide tables and draft effects; it has no product entry or product persistence API.';
    await p.finish();
  });

test('market calendar saves actual follow selections, searches and paginates original rows, rejects invalid inputs and restores the saved selection',
  { skip: !available(calendar), timeout: 30_000 }, async t => {
    const p = await fixture(t, calendar, 'calendar-selection');
    const initial = await calendarData(p);
    assert.deepEqual(Object.entries(initial.follow).filter(([, value]) => value).map(([id]) => id).sort(), [...defaults].sort());
    assert.deepEqual(initial.items, []);
    assert.equal(initial.navigation, 'recent');
    assert.equal(initial.status, '24h内 0 项 · 7天内 0 项');
    const settings = await navigate(p, 'settings');
    const ids = Object.keys(settings.follow);
    assert.ok(ids.length > 30);
    assert.equal(settings.items.length, ids.length);
    const field = nodes(settings.imageRows).find(node => node.type === 'textField' && node.bind === 'data.search');
    assert.equal(field?.onChange, 'search-games');
    const search = async value => {
      await p.action('calendar', field.onChange, { bind: field.bind, value });
      return calendarData(p, data => data.search === (typeof value === 'string' ? value.slice(0, 80) : ''));
    };
    assert.deepEqual((await search('GENSHIN')).items.map(item => item.action.args.id), ['genshin']);
    const noMatch = await search('round42-no-matching-game');
    assert.deepEqual(noMatch.items, []);
    assert.ok(nodes(noMatch.imageRows).some(node => node.text === '没有匹配的游戏，试试其他名称。'));
    assert.equal((await search('x'.repeat(100))).search.length, 80);
    assert.equal((await search(42)).items.length, ids.length);
    // No view/read callback between these five original action callbacks.
    for (const value of ['原神', 'GENSHIN', 'HSR', 'round42-no-match', '']) {
      assert.deepEqual((await p.action('calendar', field.onChange, { bind: field.bind, value })).effects, []);
    }
    const afterConsecutive = await p.request('status');
    assert.equal(afterConsecutive.native.state, 'ok');
    assert.deepEqual(afterConsecutive.native.issues, []);
    const afterFive = await calendarData(p, data => data.search === '' && data.items.length === ids.length);
    assert.equal(afterFive.navigation, 'settings');
    await follow(p, 'genshin', false);
    const additions = ['endfield', 'ba-jp', 'fgo', 'pjsk'];
    for (const id of additions) {
      assert.equal(settings.follow[id], false);
      await follow(p, id, true);
    }
    const selected = [...defaults.filter(id => id !== 'genshin'), ...additions];
    const saved = JSON.parse(await readFile(storePath(p.pkg), 'utf8'));
    assert.deepEqual(saved.mobileSelected, selected);
    assert.deepEqual(saved.shown, selected);
    assert.deepEqual([...saved.hidden].sort(), ids.filter(id => !selected.includes(id)).sort());
    assert.equal(saved.lastData, undefined);
    assert.equal(saved.lastRefresh, undefined);
    await assert.rejects(readFile(storePath(p.pkg) + '.tmp'), { code: 'ENOENT' });
    const savedBytes = await readFile(storePath(p.pkg), 'utf8');
    for (const [action, value] of [
      ['set-follow', { id: 'genshin', value: 'yes' }],
      ['set-follow', { id: 'round42-missing', value: true }],
      ['navigate', { value: 'round42-missing' }],
    ]) assert.deepEqual((await p.action('calendar', action, value)).effects, []);
    assert.equal(toast(await p.action('calendar', 'select-game', { id: 'round42-missing' })), '游戏不存在。');
    assert.equal(toast(await p.action('calendar', 'toggle-game', { id: 'round42-missing' })), '游戏不存在。');
    assert.equal(await readFile(storePath(p.pkg), 'utf8'), savedBytes);
    const firstPage = await navigate(p, 'games');
    assert.deepEqual(firstPage.items.map(item => item.action.args.id), selected.slice(0, 8));
    assert.equal(firstPage.pageLabel, '第 1 / 2 页 · 共 9 项');
    const next = firstPage.pageActions.find(item => item.action === 'next-page');
    assert.ok(next);
    await p.action('calendar', next.action);
    const lastPage = await calendarData(p, data => data.pageLabel === '第 2 / 2 页 · 共 9 项');
    assert.deepEqual(lastPage.items.map(item => item.action.args.id), selected.slice(8));
    const global = await navigate(p, 'games', {});
    assert.deepEqual(global.items.map(item => item.action.args.id), selected.slice(0, 8));
    assert.equal(global.pageLabel, firstPage.pageLabel);
    p.artifacts.initialFollow = initial.follow;
    p.artifacts.saved = saved;
    p.artifacts.firstPage = firstPage;
    p.artifacts.lastPage = lastPage;
    p.artifacts.afterFiveConsecutiveActions = afterConsecutive;
    await p.restart();
    assert.equal(await readFile(storePath(p.pkg), 'utf8'), savedBytes);
    const restored = await calendarData(p);
    assert.equal(restored.navigation, 'recent');
    assert.equal(restored.search, '');
    assert.deepEqual(restored.follow, firstPage.follow);
    const restoredPage = await navigate(p, 'games');
    assert.deepEqual(restoredPage.items, firstPage.items);
    assert.equal(restoredPage.pageLabel, firstPage.pageLabel);
    assert.ok(restoredPage.items.every(item => item.trailing === '暂无进行中排期'));
    const detailAction = restoredPage.items[0].action;
    await p.action('calendar', detailAction.id, detailAction.args);
    const detail = await calendarData(p, data => data.title === restoredPage.items[0].title);
    assert.deepEqual(detail.items.map(item => item.title), ['卡池来源', '活动来源']);
    assert.ok(detail.items.every(item => item.subtitle === '尚未刷新'));
    assert.equal(await readFile(storePath(p.pkg), 'utf8'), savedBytes);
    p.artifacts.restored = restored;
    p.artifacts.networkRefresh = { executed: false, reason: 'Manual refresh reaches upstream HTTP; only original local selection and cache-reading branches were exercised.' };
    await p.finish();
  });

test('market calendar preserves a corrupt private cache, surfaces its original error and resumes local saving after a clean restart',
  { skip: !available(calendar), timeout: 15_000 }, async t => {
    const broken = '{"mobileSelected":[';
    const p = await fixture(t, calendar, 'calendar-corrupt-cache', async pkg => {
      const path = storePath(pkg);
      await mkdir(dirname(path), { recursive: true });
      await writeFile(path, broken);
    });
    const failed = await calendarData(p, data => data?.status?.startsWith('缓存') && data.status.includes('读取'));
    assert.deepEqual(failed.items, []);
    assert.deepEqual(failed.follow, {});
    const action = await p.action('calendar', 'settings');
    assert.equal(toast(action), '日历暂时不可用，请检查存储空间。');
    assert.equal(await readFile(storePath(p.pkg), 'utf8'), broken);
    p.artifacts.corruptCache = { content: broken, sha256: sha256(broken), originalFailure: failed, action };
    // The only removed file is this test's malformed private fixture.
    await rm(storePath(p.pkg));
    await p.restart();
    const restored = await calendarData(p);
    assert.deepEqual(Object.entries(restored.follow).filter(([, value]) => value).map(([id]) => id).sort(), [...defaults].sort());
    await navigate(p, 'settings');
    await follow(p, 'genshin', false);
    const saved = JSON.parse(await readFile(storePath(p.pkg), 'utf8'));
    assert.deepEqual(saved.mobileSelected, defaults.filter(id => id !== 'genshin'));
    p.artifacts.recovered = { follow: restored.follow, saved };
    await p.finish();
  });
