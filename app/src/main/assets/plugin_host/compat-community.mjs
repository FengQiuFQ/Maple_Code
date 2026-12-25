import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const verified = new WeakMap();
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
const sources = {
  'dsh-community-bench': {
    version: '0.2.9', main: './index.js', entry: 'index.js', client: './client.js',
    files: {
      'index.js': 'd2e5f4fa243ede8533704279460d6fd337ff47c10a64231248e7125ea753995b',
      'client.js': '011f1a8e1ba3b6a91eefb30ed0c639814754518fbeb8f6b18543a15ef6b872dd',
      'snapshot.json': 'cecb185a1fdfacf6bb32ca0815cdc4eb26983ad4f301f56601314173b364c768',
    },
  },
  'dsh-plugin-token-war': {
    version: '1.0.0', main: 'lib/index.js', entry: 'lib/index.js', client: './lib/client.js',
    files: {
      'lib/index.js': 'd6de82bbbe905483da2673af300a7c15d6ab0735fcde7896647163f81db4e935',
      'lib/game.js': '1f65374f3e0ae055fe765bf36c3d45e986765fbed545bcbe0647279313ed53ff',
      'lib/amount.js': 'f9d2dcea448a93dee8e04b87af778369692183744aa928c3079e57f392f70373',
      'lib/config.js': '7b77626ec41c5c9ceacd650d800ad69ee3ba616da3290ad37f0b7876ec4c60a2',
      'lib/storage.js': '8c67d43d0834c5d0fb5e5d744f53689de0913e57026951baa52bd2c7e14f41cb',
      'lib/ui.js': 'a24558737bf1e79dc03ae5bdd42c5b86500312c5e08bc60413235f1ac6fb88bb',
    },
  },
};

function between(source, start, end) {
  const at = source.indexOf(start), last = source.indexOf(end, at + start.length);
  if (at < 0 || last < 0 || source.lastIndexOf(start) !== at) throw Error('Original source boundary changed');
  return source.slice(at, last);
}

export async function communityLoadHook(dir, manifest) {
  const spec = sources[manifest.name];
  if (!spec || manifest.version !== spec.version || manifest.main !== spec.main
      || manifest.exports?.['.'] !== './' + spec.entry || manifest.exports?.['./client'] !== spec.client) return;
  const original = {};
  for (const [file, digest] of Object.entries(spec.files)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || sha256(bytes) !== digest) return;
    original[file] = bytes.toString('utf8');
  }
  const modules = {};
  if (manifest.name === 'dsh-community-bench') {
    const client = original['client.js'];
    const constants = between(client, '    const NS = ', '    const styles = ');
    const formatting = between(client, '    function scoreOf(', '    function rowCard(');
    const selection = between(client, '      const surface = data.surfaces.find', "      return h('div', {");
    const refresh = between(client, "        setBusy(true)", '      }, [])');
    const derived = constants + formatting + '\nexport { SNAPSHOT, en, zh, safeRegistry, scoreOf, chipText, formatPct, SITE_URL };\n'
      + 'export function select(data, surfaceId) {\n' + selection
      + '\nreturn {surface, top, provisional, candidates, measuredTotal, positiveTotal, unratedTotal, hasRows};\n}\n'
      + 'export async function refresh({setBusy, setError, setData, setStatus, fetch}) {\n' + refresh + '\n}\n';
    modules['client.js'] = { digest: spec.files['client.js'], replacements: [[client, derived]] };
    modules[spec.entry] = { digest: spec.files[spec.entry], replacements: [["export function apply() {}",
      `import * as original from './client.js';\nimport { mountCommunityBench } from ${JSON.stringify(import.meta.url)};\nexport function apply(ctx) { return mountCommunityBench(ctx, original); }`]] };
    verified.set(manifest, { id: 'community-bench', title: { en: 'Community Bench', zh: '社区基准' }, icon: 'chart-bar' });
  } else {
    // Labels come from the original UI; the UI module and its art, canvas and
    // share-card imports are never evaluated by this host projection.
    const ui = original['lib/ui.js'];
    const label = pattern => {
      const value = ui.match(pattern)?.[1];
      if (!value) throw Error('Original game label changed');
      return value;
    };
    const words = {
      tasks: label(/data-mtab="tasks">([^<]+)/), army: label(/data-mtab="army">([^<]+)/),
      distill: label(/data-mtab="distill">([^<]+)/), log: label(/data-action="drawer" data-drawer="log"[^>]*>([^<]+)/),
      train: label(/data-action="train"[^>]*>([^<]+)/),
      pause: label(/UI\.pauseBtn\.textContent=s\.paused\?'[^']*':'([^']*)'/),
      resume: label(/UI\.pauseBtn\.textContent=s\.paused\?'([^']*)'/),
      auto: label(/data-control="auto"[^>]*>([^<]+)/), autoDistill: label(/data-control="distill"[^>]*>([^<]+)/),
      distillAction: label(/data-action="distill"[^>]*>([^<]+)/),
      distillQuestion: label(/if\(action==='distill'\)return showConfirm\('([^']*)'/),
      distillBody: label(/if\(action==='distill'\)return showConfirm\('[^']*','([^']*)'/),
      cancel: label(/data-action="cancel"[^>]*>([^<]+)/), confirm: label(/data-action="confirm"[^>]*>([^<]+)/),
      coins: label(/tw-metric-label">([^<]*)<\/span><strong[^>]*data-value="coins"/),
      income: label(/tw-metric-label">([^<]*)<\/span><strong[^>]*data-value="income"/),
      stage: label(/tw-metric-label">([^<]*)<\/span><strong[^>]*data-value="stage"/),
    };
    modules[spec.entry] = { digest: spec.files[spec.entry], replacements: [["export function apply() {}",
      `import * as game from './game.js';\nimport * as amount from './amount.js';\nimport * as config from './config.js';\nimport * as storage from './storage.js';\nimport { mountTokenWar } from ${JSON.stringify(import.meta.url)};\nexport function apply(ctx) { return mountTokenWar(ctx, {game, amount, config, storage}, ${JSON.stringify(words)}); }`]] };
    verified.set(manifest, { id: 'token-war', title: 'Token War', icon: 'swords' });
  }
  return pinnedModules(dir, modules);
}

export function communityContributions(manifest) {
  const original = verified.get(manifest);
  return original && { panels: [{ ...original, placement: ['features'] }] };
}

export function mountCommunityBench(ctx, original) {
  return ctx.inject(['dshGo'], async ctx => {
    const storage = ctx.dshGo.storage;
    let data = original.safeRegistry(original.SNAPSHOT).data;
    let surfaceId = await storage.get('surface'), status = 'snapshot', error = '', busy = false;
    const observers = new Set();
    const publish = () => { for (const update of observers) update(); };
    ctx.dshGo.panel('community-bench', {
      view: { v: 2, type: 'stack', children: { $: 'data.blocks' } },
      data(_scope, emit, caps) {
        const update = () => emit({ blocks: render(caps) });
        observers.add(update); update(); return () => observers.delete(update);
      },
      actions: {
        async surface(_scope, event) {
          const surface = data.surfaces.find(row => row.id === event.value?.id);
          if (!surface) throw Error('Unknown registry surface');
          surfaceId = surface.id; await storage.set('surface', surfaceId); publish(); return { refresh: true };
        },
        repo(_scope, event) {
          const row = data.surfaces.flatMap(surface => [...surface.leaderboard, ...surface.top3])
            .find(row => row.pluginId === event.value?.id && row.repo);
          if (!row) throw Error('Unknown registry repository');
          return { link: row.repo };
        },
        site: () => ({ link: original.SITE_URL }),
        async refresh(_scope, event) {
          if (busy) return;
          await original.refresh({
            setBusy(value) { busy = value; publish(); }, setError(value) { error = value; publish(); },
            setData(value) { data = value; }, setStatus(value) { status = value; },
            fetch: (url, options) => fetch(url, { ...options, signal: event.signal }),
          });
          return { refresh: true };
        },
      },
    });
    function render(caps) {
        const words = /^zh/i.test(caps?.locale ?? '') ? original.zh : original.en;
        const t = key => words[key] ?? original.en[key] ?? key;
        const selected = original.select(data, surfaceId);
        const children = [
          { type: 'text', tone: 'muted', text: t(status) + ' · ' + t('generated') + ': ' + (data.generatedAt ?? '—') },
          { type: 'keyValue', items: [['plugins', data.stats?.plugins ?? 0], [t('measured'), selected.measuredTotal],
            [t('positive'), selected.positiveTotal], [t('unrated'), selected.unratedTotal]] },
          { type: 'actions', items: (data.surfaces ?? []).map(item => ({
            label: /^zh/i.test(caps?.locale ?? '') ? item.zh ?? item.label : item.label,
            action: { id: 'surface', args: { id: item.id } },
          })) },
          { type: 'actions', items: [{ label: t(busy ? 'refreshing' : 'refresh'), action: 'refresh', disabled: busy },
            { label: t('openSite'), action: 'site' }] },
        ];
        if (error) children.push({ type: 'callout', tone: 'bad', text: t('error') + ' ' + error });
        for (const [heading, rows] of [['measured', selected.top], ['provisional', selected.provisional], ['candidates', selected.candidates]]) {
          if (!rows.length) continue;
          children.push({ type: 'text', text: t(heading) });
          for (const row of rows) children.push({ type: 'stack', children: [
            { type: 'text', text: row.name + ' · ' + row.author },
            { type: 'text', text: original.scoreOf(row) + ' · ' + original.chipText(row, t) },
            { type: 'keyValue', items: [[t('prior'), row.prior ?? '—'], [t('bench'), row.bench ?? '—'],
              [t('coverage'), original.formatPct(row.coverage)], [t('confidence'), original.formatPct(row.confidence)]] },
            ...(row.repo ? [{ type: 'actions', items: [{ label: 'repo ↗', action: { id: 'repo', args: { id: row.pluginId } } }] }] : []),
          ] });
        }
        if (!selected.hasRows) children.push({ type: 'text', text: t('noMeasured') });
        return children;
    }
  });
}

export function mountTokenWar(ctx, original, words) {
  return ctx.inject(['dshGo'], async ctx => {
    const { game, amount, config, storage: upstream } = original;
    const storage = ctx.dshGo.storage, memory = new Map(), dirty = new Set();
    for (const key of [upstream.SAVE_KEY, upstream.BACKUP_KEY, upstream.SAVE_KEY + '.corrupt']) {
      const value = await storage.get(key); if (typeof value === 'string') memory.set(key, value);
    }
    const store = upstream.createStore({ getItem: key => memory.get(key) ?? null,
      setItem(key, value) { memory.set(key, value); dirty.add(key); },
      removeItem(key) { memory.delete(key); dirty.add(key); } });
    const loaded = store.load();
    let state = loaded.state ?? game.createGame(), wall = loaded.savedAt ?? Date.now(), target = state.time;
    let section = 'tasks', page = 0, confirming = false, error = '';
    let queue = Promise.resolve(), timer, disposed = false, lastSave = 0;
    const observers = new Set();
    const save = async () => {
      store.save(state, wall - Math.max(0, target - state.time));
      for (const key of [...dirty]) {
        if (memory.has(key)) await storage.set(key, memory.get(key)); else await storage.delete(key);
        dirty.delete(key);
      }
    };
    const tick = () => {
      const now = Date.now();
      if (target <= state.time) { target = state.time + game.offlineElapsed(wall, now, state.paused); wall = now; }
      if (state.paused) target = state.time;
      if (target > state.time) game.advance(state, target, { maxEvents: 2000 });
    };
    const format = amount.format;
    const render = () => {
      const children = [{ type: 'keyValue', items: [[words.coins, format(state.coins)],
        [words.income, format(game.income(state))], [words.stage, state.stage]] },
      { type: 'text', text: game.playerTitle(state).name + ' · GEN ' + state.generation },
      { type: 'text', text: state.lastAction }];
      if (error) children.push({ type: 'callout', tone: 'bad', text: error });
      if (loaded.error) children.push({ type: 'callout', tone: 'warn', text: loaded.error });
      if (target > state.time) children.push({ type: 'progress', value: state.time, max: target });
      if (confirming) return [...children, { type: 'text', text: words.distillQuestion },
        { type: 'text', text: words.distillBody }, { type: 'actions', items: [
          { label: words.confirm, action: 'confirm' }, { label: words.cancel, action: 'cancel' }] }];
      children.push({ type: 'actions', items: ['tasks', 'army', 'distill', 'log'].map(id => ({ label: words[id], action: id })) },
        { type: 'actions', items: [{ label: state.paused ? words.resume : words.pause, action: 'pause' },
          { label: words.auto + (state.auto ? ' ✓' : ' ○'), action: 'auto' },
          { label: words.autoDistill + (state.autoDistill ? ' ✓' : ' ○'), action: 'autoDistill' }] });
      let rows;
      if (section === 'tasks') rows = config.TASKS.map((task, i) => ({ task, i })).filter(({ i }) => state.tasks[i].unlocked)
        .map(({ task, i }) => ({ text: task.name + ' · Lv.' + state.tasks[i].level + ' · ' + format(game.taskCost(state, i)),
          action: amount.compare(state.coins, game.taskCost(state, i)) >= 0 ? 'task-' + i : undefined }));
      else if (section === 'army') rows = config.ROSTER.models.filter(model => state.models.includes(model.id) || state.maxStage >= model.unlockStage)
        .map(model => ({ text: model.name + ' · ' + format(amount.amount(model.cost)) + (state.models.includes(model.id) ? ' ✓' : ''),
          action: !state.models.includes(model.id) && amount.compare(state.coins, amount.amount(model.cost)) >= 0 ? 'model-' + model.id : undefined }));
      else if (section === 'log') rows = [...state.logs].reverse().map(row => ({ text: row.text }));
      else rows = [{ text: format(state.weights) + ' · ×' + format(game.weightMultiplier(state)) },
        { text: words.distillAction + ' +' + format(game.distillGain(state)), action: game.canDistill(state) ? 'distill-now' : undefined }];
      page = Math.min(page, Math.max(0, Math.ceil(rows.length / 6) - 1));
      children.push(...rows.slice(page * 6, page * 6 + 6).map(row => ({ type: 'stack', children: [
        { type: 'text', text: row.text }, ...(row.action ? [{ type: 'actions', items: [{ label: row.text, action: row.action }] }] : []),
      ] })));
      if (rows.length > 6) children.push({ type: 'actions', items: [
        ...(page > 0 ? [{ label: '‹', action: 'previous' }] : []),
        ...(page + 1 < Math.ceil(rows.length / 6) ? [{ label: '›', action: 'next' }] : []),
      ] });
      if (amount.compare(state.coins, game.trainingCost(state)) >= 0) children.push({ type: 'actions', items: [
        { label: words.train + ' ' + format(game.trainingCost(state)), action: 'train' }] });
      return children;
    };
    const publish = () => { if (!disposed) for (const emit of observers) emit({ blocks: render() }); };
    const enqueue = (mutation, allowConfirmation = false) => {
      const result = queue.then(async () => {
        if (disposed) return;
        try {
          tick();
          if (mutation && target <= state.time && (!confirming || allowConfirmation)) {
            mutation(); state.actionAt = Math.min(state.actionAt, state.time + 500);
          }
          if (mutation || Date.now() - lastSave >= 10000) { await save(); lastSave = Date.now(); }
          error = '';
        }
        catch (failure) { error = failure instanceof Error ? failure.message : String(failure); }
        publish(); return { refresh: true };
      });
      queue = result.catch(() => {}); return result;
    };
    await enqueue();
    ctx.on('dispose', () => { disposed = true; clearInterval(timer); observers.clear(); return queue.then(save); });
    const mutate = (callback, allowConfirmation) => () => enqueue(callback, allowConfirmation);
    ctx.dshGo.panel('token-war', {
      view: { v: 2, type: 'stack', children: { $: 'data.blocks' } },
      data(_scope, emit) {
        observers.add(emit); emit({ blocks: render() });
        if (!timer) { timer = setInterval(() => { void enqueue(); }, 1000); timer.unref?.(); }
        return () => { observers.delete(emit); if (!observers.size) { clearInterval(timer); timer = undefined; } };
      },
      actions: {
        ...Object.fromEntries(['tasks', 'army', 'distill', 'log'].map(id => [id, mutate(() => { section = id; page = 0; })])),
        ...Object.fromEntries(config.TASKS.map((_task, i) => ['task-' + i, mutate(() => game.buyTask(state, i))])),
        ...Object.fromEntries(config.ROSTER.models.map(model => ['model-' + model.id, mutate(() => game.buyModel(state, model.id))])),
        previous: mutate(() => { page = Math.max(0, page - 1); }), next: mutate(() => { page++; }),
        pause: mutate(() => { state.paused = !state.paused; }),
        auto: mutate(() => { state.auto = !state.auto; }), autoDistill: mutate(() => { state.autoDistill = !state.autoDistill; }),
        train: mutate(() => game.buyTraining(state)),
        'distill-now': mutate(() => { confirming = game.canDistill(state); }),
        confirm: mutate(() => { if (confirming) game.distill(state); confirming = false; }, true),
        cancel: mutate(() => { confirming = false; }, true),
      },
    });
  });
}
