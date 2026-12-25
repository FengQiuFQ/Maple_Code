import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const lit = ['dsh-lit-watch-0.1.17.tgz', 'sha512-pHHD8VykK2YFirgmXVHnxW6xsHEz4tlgE4vmXCdbeehkw3kb1PHVhq3POxiZtCbvKJTVOBNOwHeH3ne1Mbh/cA=='];
const watch = { name: 'local-watch', query: 'offline fixture', filter: 'type:journal-article', since: '2026-01-01', rows: 4 };
const queryUrl = 'https://api.crossref.org/works?query.bibliographic=offline+fixture&rows=4&sort=published&order=desc&select=DOI%2Ctitle%2Cissued%2Ccontainer-title%2Ctype%2CURL%2Cauthor&filter=type%3Ajournal-article%2Cfrom-pub-date%3A2026-01-01';
const root = p => join(p.pkg, '.lit-watch');
const stored = (p, filename) => readFile(join(root(p), filename), 'utf8');
const history = async p => (await stored(p, 'runs.jsonl')).trim().split('\n').map(line => JSON.parse(line));

async function cache(p) {
  const body = JSON.stringify({ message: { 'total-results': 4, items: [
    { DOI: '10.0000/Local-A', title: ['Local | first'], issued: { 'date-parts': [[2026, 1, 2]] },
      'container-title': ['Fixture venue'], author: [{ given: 'Local', family: 'Author' }] },
    { DOI: '10.0000/local-a', title: ['Same DOI in the response'] },
    { DOI: '10.0000/local-b', title: ['Local second'] },
    { DOI: '10.0000/incomplete' },
  ] } });
  const directory = join(root(p), 'cache');
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, createHash('sha256').update(queryUrl).digest('hex') + '.json'),
    JSON.stringify({ at: Date.now(), body }));
}

test('market literature watch restores subscriptions, seen DOIs and history, and keeps failed refreshes out of the window',
  { skip: !available(lit) }, async t => {
    const first = await open(t, lit);
    assert.deepEqual(first.init.tools.map(tool => tool.function.name).sort(),
      ['lit_watch_add', 'lit_watch_report', 'lit_watch_run']);
    assert.equal((await first.tool('lit_watch_add', { ...watch, query: ' offline fixture ', filter: ' type:journal-article ' })).text,
      'lit_watch_add: "local-watch" → offline fixture');
    const initial = JSON.parse(await stored(first, 'watches.json'))[0];
    assert.deepEqual(initial, { ...watch, createdAt: initial.createdAt, updatedAt: initial.updatedAt });
    assert.ok(Number.isFinite(Date.parse(initial.createdAt)));
    const beforeDuplicate = await stored(first, 'watches.json');
    assert.equal((await first.tool('lit_watch_add', watch)).text,
      'lit_watch_add failed (WATCH_EXISTS): watch "local-watch" already exists; pass replace: true');
    assert.equal(await stored(first, 'watches.json'), beforeDuplicate);

    // Only the original on-disk cache is seeded; every network path remains blocked.
    await cache(first);
    assert.equal((await first.tool('lit_watch_run')).text, 'lit_watch_run: 1 watch(es), 3 new item(s)\n  local-watch: 3 new');
    const [run] = await history(first);
    assert.equal(run.url, queryUrl);
    assert.equal(run.totalResults, 4);
    assert.equal(run.newCount, 3);
    assert.equal(run.seenTotal, 2);
    // Upstream checks only the pre-run seen store, so a same-response DOI is counted twice.
    assert.deepEqual(run.newItems.map(item => item.doi), ['10.0000/Local-A', '10.0000/local-a', '10.0000/local-b']);
    assert.deepEqual(run.newItems[0].authors, ['Local Author']);
    const seen = await stored(first, 'seen.json');
    assert.deepEqual(JSON.parse(seen), { '10.0000/local-a': run.ranAt, '10.0000/local-b': run.ranAt });
    const savedWatches = await stored(first, 'watches.json');
    assert.equal(JSON.parse(savedWatches)[0].lastRunAt, run.ranAt);
    assert.equal(JSON.parse(savedWatches)[0].lastNewCount, 3);
    const digest = (await first.tool('lit_watch_report')).text;
    assert.match(digest, /\*\*Watches run:\*\* 1 · \*\*new items:\*\* 3/);
    assert.ok(digest.includes('Local \\| first'));
    await first.close();

    const p = await first.restart();
    assert.equal(await stored(p, 'watches.json'), savedWatches);
    assert.equal((await p.tool('lit_watch_run', { name: watch.name })).text,
      'lit_watch_run: 1 watch(es), 0 new item(s)\n  local-watch: 0 new');
    assert.equal(await stored(p, 'seen.json'), seen);
    const restoredRuns = await history(p);
    assert.equal(restoredRuns.length, 2);
    assert.deepEqual(restoredRuns[0], run);
    assert.deepEqual(restoredRuns[1].newItems, []);
    assert.equal(restoredRuns[1].seenTotal, 2);

    const beforeOffline = await stored(p, 'watches.json');
    assert.equal((await p.tool('lit_watch_run', { name: watch.name, fresh: true })).text,
      'lit_watch_run: 1 watch(es), 0 new item(s)\n  local-watch: 0 new\n  warning: local-watch: network_error — the watch was not advanced');
    assert.equal(await stored(p, 'watches.json'), beforeOffline);
    assert.equal(await stored(p, 'seen.json'), seen);
    const failedRuns = await history(p);
    assert.equal(failedRuns.length, 3);
    assert.equal(failedRuns[2].error.code, 'network_error');
    assert.match(failedRuns[2].error.message, /Offline plugin test blocked: fetch/);
    assert.deepEqual(failedRuns[2].newItems, []);
    assert.equal(failedRuns[2].seenTotal, 2);
    const recoveredDigest = (await p.tool('lit_watch_report')).text;
    assert.match(recoveredDigest, /\*\*Watches run:\*\* 3 · \*\*new items:\*\* 3/);
    assert.match(recoveredDigest, /No new items since the previous run/);
    assert.match(recoveredDigest, /Query failed \(network_error\).*Offline plugin test blocked: fetch/);

    assert.match((await p.tool('lit_watch_add', watch)).text, /failed \(WATCH_EXISTS\)/);
    await p.tool('lit_watch_add', { ...watch, replace: true });
    const unchanged = JSON.parse(await stored(p, 'watches.json'))[0];
    assert.equal(unchanged.createdAt, initial.createdAt);
    assert.equal(unchanged.lastRunAt, restoredRuns[1].ranAt);
    assert.equal(unchanged.lastNewCount, 0);
    assert.equal((await p.tool('lit_watch_add', { ...watch, query: 'revised fixture', replace: true })).text,
      'lit_watch_add: "local-watch" → revised fixture');
    const revised = JSON.parse(await stored(p, 'watches.json'));
    assert.equal(revised.length, 1);
    assert.equal(revised[0].createdAt, initial.createdAt);
    assert.equal(revised[0].query, 'revised fixture');
    assert.equal(Object.hasOwn(revised[0], 'lastRunAt'), false);
    assert.equal(Object.hasOwn(revised[0], 'lastNewCount'), false);
    assert.equal(await stored(p, 'seen.json'), seen);
    assert.deepEqual(await history(p), failedRuns);
  });

test('market literature watch rejects invalid subscriptions and preserves malformed local stores',
  { skip: !available(lit) }, async t => {
    const p = await open(t, lit);
    assert.match((await p.tool('lit_watch_run')).text, /failed \(INVALID_INPUT\): no watches are defined/);
    assert.match((await p.tool('lit_watch_report')).text, /failed \(INVALID_INPUT\): no runs are available/);
    for (const invalid of [{ name: '../outside' }, { query: ' ' }, { since: '2026-02-30' }, { rows: 101 }]) {
      assert.match((await p.tool('lit_watch_add', { ...watch, ...invalid })).text, /failed \(INVALID_INPUT\)/);
    }
    await assert.rejects(stored(p, 'watches.json'), { code: 'ENOENT' });
    await p.tool('lit_watch_add', watch);
    const original = await stored(p, 'watches.json');
    assert.match((await p.tool('lit_watch_run', { name: 'missing' })).text, /failed \(WATCH_UNKNOWN\)/);
    assert.equal(await stored(p, 'watches.json'), original);

    const corruptWatches = '{"not":"an array"}\n';
    await writeFile(join(root(p), 'watches.json'), corruptWatches);
    assert.match((await p.tool('lit_watch_add', { ...watch, name: 'another' })).text, /failed \(STORE_ERROR\): watches.json is not a JSON array/);
    assert.equal(await stored(p, 'watches.json'), corruptWatches);
    await writeFile(join(root(p), 'watches.json'), original);
    const corruptSeen = '[]\n';
    await writeFile(join(root(p), 'seen.json'), corruptSeen);
    assert.match((await p.tool('lit_watch_run')).text, /failed \(STORE_ERROR\): seen.json is not a JSON object/);
    assert.equal(await stored(p, 'seen.json'), corruptSeen);
    assert.equal(await stored(p, 'watches.json'), original);
    const corruptRuns = '{"incomplete"\n';
    await writeFile(join(root(p), 'runs.jsonl'), corruptRuns);
    assert.match((await p.tool('lit_watch_report')).text, /failed \(STORE_ERROR\): cannot read the run history/);
    assert.equal(await stored(p, 'runs.jsonl'), corruptRuns);
  });
