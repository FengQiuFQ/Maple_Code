import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { setTimeout } from 'node:timers/promises';
import { available, open } from './plugin_business_helpers.mjs';

// Exact unmodified archive and SRI recorded in docs/DSH_PLUGIN_MATRIX.csv.
const cognition = ['dsh-cognition-engine-0.16.68.tgz', 'sha512-GHEffTGyc21dtVqYZUFcOfSjzvDp+rM2fKPQKgabQjnCHSDdWC7x3Zw6FFflHb+VpYO6lX45XpKz6l/zRqIttw=='];
const expectedIssues = [
  'Unsupported host service: webServer',
  'Unsupported host service: agentDefaultModel',
  'Web client contributions require the original web host',
];
const call = async (p, name, args) => JSON.parse((await p.tool(name, args)).text);
async function snapshot(file, ready) {
  const deadline = Date.now() + 3_000;
  while (Date.now() < deadline) {
    try {
      const raw = await readFile(file, 'utf8');
      if (ready(JSON.parse(raw)) && (await readFile(file + '.sha256', 'utf8')).trim() === createHash('sha256').update(raw).digest('hex')) return raw;
    } catch (error) {
      if (error.code !== 'ENOENT') throw error;
    }
    await setTimeout(25);
  }
  assert.fail('Original cognition snapshot and matching checksum were not persisted within 3 seconds');
}

test('market cognition keeps temporal replacement history and persists soft delete, restore and purge across real host restarts',
  { skip: !available(cognition) }, async t => {
    const first = await open(t, cognition, undefined, expectedIssues, { offlineImports: true });
    assert.equal((await call(first, 'cognition_state')).memory.total, 0);
    await assert.rejects(first.tool('cognition_remember', { text: '' }), /text/);
    await assert.rejects(first.tool('cognition_forget'), /至少一个条件/);

    const validFrom = Date.now() - 10_000;
    const subject = 'offline-cognition-region';
    const oldText = '离线样例蓝杉项目的部署区域是上海，固定使用每周一次的发布节奏。';
    const newText = '离线样例蓝杉项目的部署区域是杭州，固定使用每周一次的发布节奏。';
    const original = await call(first, 'cognition_remember', {
      text: oldText, subject, source: 'offline-business', validFrom,
    });
    assert.match(original.stored.id, /^mem-/);
    assert.equal(original.memory.total, 1);
    assert.deepEqual((await call(first, 'cognition_recall', { query: oldText, subject })).hits.map(hit => hit.id), [original.stored.id]);

    const replacement = await call(first, 'cognition_remember', {
      text: newText, subject, source: 'offline-business', validFrom: validFrom + 1_000,
      supersedes: original.stored.id, supersedeReason: '离线样例项目已迁移部署区域',
    });
    assert.notEqual(replacement.stored.id, original.stored.id);
    assert.equal(replacement.superseded, original.stored.id);
    assert.equal(replacement.memory.total, 2);
    assert.equal(replacement.memory.current, 1);
    const current = await call(first, 'cognition_recall', { query: newText, subject });
    assert.deepEqual(current.hits.map(hit => hit.id), [replacement.stored.id]);
    assert.equal(current.hits[0].content, newText);
    const historical = await call(first, 'cognition_recall', {
      query: oldText, subject, mode: 'historical', validTime: validFrom + 500,
    });
    assert.deepEqual(historical.hits.map(hit => hit.id), [original.stored.id]);
    assert.equal(historical.hits[0].content, oldText);
    assert.equal(historical.hits[0].supersededBy, replacement.stored.id);

    const noteText = '离线样例白桦团队统一使用中文撰写周报，并在每周五归档。';
    const noteSubject = 'offline-cognition-report';
    const note = await call(first, 'cognition_remember', {
      text: noteText, subject: noteSubject, source: 'offline-business',
    });
    const deleted = await call(first, 'cognition_forget', { id: note.stored.id });
    assert.equal(deleted.removed, 1);
    assert.equal(deleted.mode, 'soft');
    assert.equal(deleted.undoable, true);
    assert.equal(deleted.memory.deleted, 1);
    assert.equal((await call(first, 'cognition_recall', { query: noteText, subject: noteSubject })).count, 0);
    const file = join(first.pkg, '.home', '.dsh', 'cognition-engine', 'cognition-state.json');
    // Do not wait for the 300 ms debounce. Its dispose hook starts a void flush.
    await first.close();

    const firstRaw = await readFile(file, 'utf8');
    assert.equal((await readFile(file + '.sha256', 'utf8')).trim(), createHash('sha256').update(firstRaw).digest('hex'));
    const saved = JSON.parse(firstRaw);
    assert.equal(saved.facts.length, 3);
    assert.equal(typeof saved.facts.find(fact => fact.id === note.stored.id).deletedAt, 'number');
    assert.equal(saved.facts.find(fact => fact.id === original.stored.id).validTo, replacement.stored.validFrom);
    assert.equal(saved.facts.find(fact => fact.id === replacement.stored.id).content, newText);

    const second = await first.restart();
    assert.equal((await call(second, 'cognition_state')).memory.deleted, 1);
    assert.equal((await call(second, 'cognition_recall', { query: noteText, subject: noteSubject })).count, 0);
    assert.equal((await call(second, 'cognition_forget', { id: note.stored.id, restore: true })).restored, 1);
    assert.deepEqual((await call(second, 'cognition_recall', { query: noteText, subject: noteSubject })).hits.map(hit => hit.id), [note.stored.id]);
    const purged = await call(second, 'cognition_forget', { id: note.stored.id, purge: true });
    assert.equal(purged.removed, 1);
    assert.equal(purged.mode, 'purge');
    assert.equal(purged.undoable, false);
    assert.equal(purged.memory.total, 2);
    assert.equal((await call(second, 'cognition_forget', { id: note.stored.id, restore: true })).restored, 0);
    await snapshot(file, saved => saved.facts.length === 2 && saved.facts.every(fact => fact.id !== note.stored.id));
    await second.close();

    const raw = await readFile(file, 'utf8');
    assert.deepEqual(JSON.parse(raw).facts.map(fact => fact.id).sort(), [original.stored.id, replacement.stored.id].sort());
    assert.equal((await readFile(file + '.sha256', 'utf8')).trim(), createHash('sha256').update(raw).digest('hex'));
    const third = await second.restart();
    assert.equal((await call(third, 'cognition_state')).memory.total, 2);
    assert.equal((await call(third, 'cognition_recall', { query: noteText, subject: noteSubject })).count, 0);
    assert.deepEqual((await call(third, 'cognition_recall', { query: newText, subject })).hits.map(hit => hit.id), [replacement.stored.id]);
    assert.deepEqual((await call(third, 'cognition_recall', {
      query: oldText, subject, mode: 'historical', validTime: validFrom + 500,
    })).hits.map(hit => hit.id), [original.stored.id]);
  });
