import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const fast = ['dsh-fast-0.2.33.tgz',
  'sha512-Tem6Vu2YTDVqn9/SMVtRsx1BbMx4QtnCFYYjMLb0r0EzqZJ0IPqf+Zy4O+1nMPBKclgWHD5OpPwRGZHV33p3lw=='];
const issues = ['Unsupported host service: inspector'];
const reports = {};
const noHistory = 'No durable /fast history for this session yet; the sampling timer writes one after the first turn.';
const emptyUsage = { inputTokens: 0, cacheReadTokens: 0, cacheWriteTokens: 0, outputTokens: 0 };
const firstUsage = { inputTokens: 1000, cacheReadTokens: 50, cacheWriteTokens: 50, outputTokens: 40 };
const secondUsage = { inputTokens: 500, cacheReadTokens: 50, cacheWriteTokens: 25, outputTokens: 60 };
const totalUsage = { inputTokens: 1500, cacheReadTokens: 100, cacheWriteTokens: 75, outputTokens: 100 };
const otherUsage = { inputTokens: 30, cacheReadTokens: 70, cacheWriteTokens: 3, outputTokens: 8 };

test.after(async () => {
  if (!process.env.MAPLE_FAST_EVIDENCE_DIR) return;
  await mkdir(process.env.MAPLE_FAST_EVIDENCE_DIR, { recursive: true });
  await writeFile(join(process.env.MAPLE_FAST_EVIDENCE_DIR, 'report.json'),
    JSON.stringify({ scope: 'fixed-original-offline-fast-business', packages: reports }, null, 2) + '\n');
});

function checkReport(reply, sessionId, usage) {
  assert.equal(reply.isError, undefined, reply.text);
  assert.ok(reply.text.startsWith('dsh-fast 0.2.33 — performance report\nsession: ' + sessionId + '\n'), reply.text);
  const lines = reply.text.split('\n');
  for (const line of [
    'kind: open', 'seed events: 0', 'time to first request: n/a',
    'detected spilled results: 0 (heuristic)', 'count: 0 (manual: 0, automatic: 0)', 'shadowed tokens: 0',
    'total: 0 tokens', 'system (AGENTS.md/skills/persona): 0 (0%)', 'tool schema: 0 (0%)', 'surface: 0 (0%)',
    'input: ' + usage.inputTokens + ', cache read: ' + usage.cacheReadTokens +
      ', cache write: ' + usage.cacheWriteTokens + ', output: ' + usage.outputTokens,
  ]) assert.ok(lines.includes(line), line + '\n' + reply.text);
  const denominator = usage.inputTokens + usage.cacheReadTokens;
  const percent = denominator ? Math.round(100 * usage.cacheReadTokens / denominator) : null;
  assert.ok(lines.includes('hit rate: ' + (percent === null ? 'n/a' : percent + '%')), reply.text);
  assert.doesNotMatch(reply.text, /seed events: undefined|^cwd:/m);
  if (denominator && usage.cacheReadTokens / denominator < 0.1) {
    assert.ok(lines.includes('- LLM cache hit rate is only ' + percent +
      '% (threshold 10%); consider enabling or tuning prompt caching.'), reply.text);
  } else assert.equal(lines.at(-1), '- none');
}

test('market fast reports real local usage through its original tool and command, isolates sessions and resets live counters after restart',
  { skip: !available(fast), timeout: 30_000 }, async t => {
    const report = reports.fast = { package: fast, starts: [], transcript: [], verified: false };
    const catalogPath = join(root, 'app/src/main/assets/plugin_dependencies.json');
    const catalog = await readFile(catalogPath);
    const matrix = (await readFile(join(root, 'docs/DSH_PLUGIN_MATRIX.csv'), 'utf8')).split(/\r?\n/)
      .find(line => line.startsWith('dsh-fast,'));
    assert.equal(matrix?.split(',')[1], '0.2.33');
    assert.ok(matrix.endsWith(',' + fast[1]));
    const first = await open(t, fast, async pkg => {
      report.originals = await originalHashes(pkg);
      report.dependencies = stageLocked(pkg);
      assert.deepEqual(report.dependencies.roots, { zod: '4.6.6' });
    }, issues, { offlineImports: true });
    let active = first;
    const checkStart = () => {
      report.starts.push(active.init);
      assert.deepEqual(active.init.tools.map(tool => tool.function.name), ['fast_report']);
      assert.deepEqual(active.init.commands.map(command => command.name), ['fast']);
    };
    checkStart();
    const request = async (op, params = {}) => {
      try {
        const result = await active.request(op, params);
        report.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        report.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const tool = sessionId => request('tool', { name: 'fast_report', arguments: {}, ...(sessionId && { sessionId }) });
    const command = (sessionId, args = '') => request('command', { name: 'fast', args, sessionId });
    const usage = (sessionId, id, counts) => request('event', { name: 'llm.usage', data: {
      sessionId, llm: { id, model: 'fast-local-model', provider: 'fast-local-provider', usage: counts },
    } });
    const a = 'fast-business-a', b = 'fast-business-b';
    const initial = await tool(a);
    checkReport(initial, a, emptyUsage);
    assert.equal((await command(a)).text, initial.text);
    assert.equal((await command(a, '--history')).text, noHistory);
    await assert.rejects(command(a, '--history invalid'), /Usage: \/fast \[--history \[n\]\]/);
    await assert.rejects(tool(), /fast_report requires an agent-owned session/);
    assert.deepEqual(await usage(a, 'fast-turn-a:0', firstUsage), { accepted: true });
    assert.deepEqual(await usage(a, 'fast-turn-a:1', secondUsage), { accepted: true });
    assert.deepEqual(await usage(b, 'fast-turn-b:0', otherUsage), { accepted: true });
    const populated = await tool(a);
    checkReport(populated, a, totalUsage);
    checkReport(await tool(b), b, otherUsage);
    assert.equal((await command(a)).text, populated.text);
    assert.deepEqual(await usage(a, 'fast-turn-a:1', { inputTokens: 999999, outputTokens: 999999 }), { accepted: false });
    assert.equal((await tool(a)).text, populated.text);
    await request('event', { name: 'turn.completed', data: {
      sessionId: a, turnId: 'fast-turn-a', reason: 'completed', usage: totalUsage,
    } });
    assert.equal((await command(a)).text, populated.text, 'cumulative turn-end usage must not count as another model call');

    await active.close();
    active = await first.restart();
    checkStart();
    checkReport(await tool(a), a, emptyUsage);
    checkReport(await tool(b), b, emptyUsage);
    assert.equal((await command(a, '--history 3')).text, noHistory);
    assert.deepEqual(await usage(a, 'fast-turn-a:0', firstUsage), { accepted: true });
    checkReport(await tool(a), a, firstUsage);
    checkReport(await command(a), a, firstUsage);
    checkReport(await tool(b), b, emptyUsage);
    report.status = await request('status');
    assert.deepEqual(report.status.issues, issues);
    await active.close();
    for (const [file, digest] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    assert.equal(sha256(await readFile(catalogPath)), sha256(catalog));
    report.result = {
      originalFilesUnchanged: true, originalFileCount: Object.keys(report.originals).length,
      dependencyCatalogUnchanged: true, dependencyCatalogSha256: sha256(catalog),
      originalToolAndCommandVerified: true, sessionA: totalUsage, sessionB: otherUsage,
      cacheHitRates: { sessionA: 0.0625, sessionB: 0.7 }, lowCacheSuggestionVerified: true,
      duplicateUsageIgnored: true, cumulativeTurnEndNotDoubleCounted: true,
      restartClearsLiveCounters: true, postRestartUsage: firstUsage,
      inspectorServiceAvailable: false, tokenMeterMeasureAvailable: false,
      contextMeasurementVerified: false, spillDetectionVerified: false, compactionMetricsVerified: false,
      requestHeaderTimingVerified: false, durableSamplingVerified: false,
      privateHistoryEmptyAfterShortRun: true, fullPackageCompatibilityClaimed: false,
    };
    report.sandboxCloseChecksPassed = true;
    report.verified = true;
  });
