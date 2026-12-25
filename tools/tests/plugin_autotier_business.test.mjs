import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';
import { autotierLoadHook } from '../../app/src/main/assets/plugin_host/compat-autotier.mjs';

const spec = ['dsh-autotier-0.2.32.tgz',
  'sha512-8nZTGme8pe03siNX1vbdayTe+GKdzhewayUMWZzD6sD424YkdRxSzFdjy6utgf9ReKMuhT+AyDI6kyVyZcjP3A=='];
const issues = ['Web client contributions require the original web host'];
const config = { tiers: {
  strong: { provider: 'tier-fixture', model: 'strong-fixture', effort: 'high', followSession: false },
  cheap: { provider: 'tier-fixture', model: 'cheap-fixture', effort: 'low', followSession: true },
  vision: { provider: 'tier-fixture', model: 'vision-fixture' },
} };
const base = { provider: 'user-fixture', model: 'user-choice', reasoningEffort: 'off',
  temperature: 0.3, maxTokens: 2048, stop: ['END'] };
const report = { package: spec, originals: {}, starts: [], transcript: [], verified: false,
  entryPoints: { compatibilityAdded: ['autotier_evaluate'], originalAutomaticRoutingAvailable: false,
    originalWebAvailable: false }, modelCalls: 0, packageScriptsExecuted: false };

test.after(async () => {
  const directory = process.env.MAPLE_AUTOTIER_EVIDENCE_DIR;
  if (!directory) return;
  await mkdir(directory, { recursive: true });
  await writeFile(join(directory, 'business.json'), JSON.stringify(report, null, 2) + '\n');
});

test('autotier evaluates original rules and routing against caller fixtures and the shared read-only catalog',
  { skip: !available(spec), timeout: 30000 }, async t => {
    let p = await open(t, spec, async pkg => {
      report.originals = await originalHashes(pkg);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.deepEqual([manifest.name, manifest.version, manifest.main], ['dsh-autotier', '0.2.32', './lib/index.js']);
      report.dependencies = stageLocked(pkg);
      assert.equal(report.dependencies.roots.zod, '4.6.6');
      for (const other of [{ ...manifest, name: 'fixture' }, { ...manifest, version: '0.2.33' },
        { ...manifest, main: 'lib/index.js' }, { ...manifest, exports: { '.': { default: './index.js' } } }]) {
        assert.equal(await autotierLoadHook(pkg, other), undefined);
      }
      const hook = await autotierLoadHook(pkg, manifest);
      assert.equal(typeof hook, 'function');
      for (const file of ['lib/index.js', 'lib/wire-BUAqiYaz.js']) {
        const raw = await readFile(join(pkg, file));
        const url = pathToFileURL(join(pkg, file)).href;
        const original = { format: 'module', source: raw };
        const rewritten = hook(url, {}, () => original);
        assert.notEqual(rewritten, original);
        const changed = { ...original, source: Buffer.concat([raw, Buffer.from('\n')]) };
        assert.equal(hook(url, {}, () => changed), changed);
        assert.equal(hook(url + '?fixture', {}, () => original), original);
        if (file === 'lib/index.js') {
          assert.match(rewritten.source, /const inject = \["tools"\]/);
          assert.match(rewritten.source, /registerAutotierEvaluation\(ctx, config/);
          const apply = rewritten.source.slice(rewritten.source.indexOf('async function apply(ctx, config = {}) {'));
          assert.doesNotMatch(apply, /new AutotierRouter|registerGuardHook\(\{|new TierRemoteService|registerTierCommand\(ctx/);
        } else assert.equal(sha256(Buffer.from(rewritten.source)), sha256(raw));
      }
      const mismatch = join(pkg, '.autotier-digest-fixture');
      await mkdir(join(mismatch, 'lib'), { recursive: true });
      for (const file of ['lib/index.js', 'lib/wire-BUAqiYaz.js'])
        await writeFile(join(mismatch, file), await readFile(join(pkg, file)));
      for (const file of ['lib/index.js', 'lib/wire-BUAqiYaz.js']) {
        const original = await readFile(join(pkg, file));
        await writeFile(join(mismatch, file), Buffer.concat([original, Buffer.from('\n')]));
        assert.equal(await autotierLoadHook(mismatch, manifest), undefined);
        await writeFile(join(mismatch, file), original);
      }
      report.digestMismatchPassThroughVerified = true;
    }, issues, { offlineImports: true, modelCall: () => {
      report.modelCalls++;
      throw Error('Unexpected model call');
    } });
    const registration = init => {
      assert.deepEqual(init.tools.map(tool => tool.function.name), ['autotier_evaluate']);
      assert.deepEqual(init.commands, []);
      assert.deepEqual(init.issues, issues);
      report.starts.push(init);
    };
    registration(p.init);
    const run = async (args, hostContext) => {
      const params = { name: 'autotier_evaluate', arguments: args, sessionId: 'autotier-fixture',
        ...(hostContext && { hostContext }) };
      try {
        const raw = await p.request('tool', params);
        report.transcript.push({ params, result: raw });
        const result = JSON.parse(raw.text);
        assert.equal(result.kind, 'autotier-evaluation');
        assert.equal(result.inputSource, 'caller-supplied');
        assert.equal(result.applied, false);
        assert.equal(result.automaticRouting, false);
        assert.equal(result.judge.called, false);
        return result;
      } catch (error) {
        report.transcript.push({ params, error: error.message });
        throw error;
      }
    };
    const evaluate = (text, extra = {}, context) => run({ input: { text }, config, now: 1000000, base, ...extra }, context);
    const greeting = await evaluate('hello');
    assert.equal(greeting.intent.scenario, 'daily');
    assert.equal(greeting.decision.tier, 'cheap');
    assert.deepEqual(greeting.route, { provider: 'tier-fixture', model: 'cheap-fixture' });
    assert.deepEqual(greeting.request, { ...base, provider: 'tier-fixture', model: 'cheap-fixture' });
    assert.equal(greeting.modelInCatalog, false);
    assert.equal(greeting.judge.needed, false);
    const context = { sessionId: 'catalog-fixture', model: { provider: 'tier-fixture', id: 'cheap-fixture' } };
    const catalog = await evaluate('hello', {}, context);
    assert.equal(catalog.modelInCatalog, true);
    const planning = await evaluate('plan a cache migration');
    assert.equal(planning.intent.scenario, 'planning');
    assert.equal(planning.decision.tier, 'strong');
    assert.deepEqual(planning.route, { provider: 'tier-fixture', model: 'strong-fixture', effort: 'high' });
    assert.deepEqual(planning.request, { ...base, provider: 'tier-fixture', model: 'strong-fixture', reasoningEffort: 'high' });
    assert.equal(planning.modelInCatalog, false);
    const noEffort = await evaluate('hello', { base: { provider: base.provider, model: base.model } });
    assert.equal(noEffort.route.effort, 'low');
    assert.equal(noEffort.request.reasoningEffort, 'low');
    const image = await evaluate('', { input: { text: '', hasImage: true } });
    assert.equal(image.intent.scenario, 'multimodal');
    assert.deepEqual(image.route, { provider: 'tier-fixture', model: 'vision-fixture' });
    assert.equal(image.request.reasoningEffort, 'off');

    const rules = [
      { id: 'low', when: { patterns: ['fixture'] }, tier: 'cheap', priority: 1 },
      { id: 'high', when: { patterns: ['fixture'], tools: ['fixture_scan'], cwd: '/fixture/' }, tier: 'strong', priority: 10 },
    ];
    const ruleInput = { text: 'fixture', toolNames: ['fixture_scan'], cwd: '/fixture/work' };
    const matched = await evaluate('', { config: { ...config, intent: { rules } }, input: ruleInput });
    assert.deepEqual(matched.rule, { id: 'high', tier: 'strong' });
    assert.equal(matched.decision.source, 'rule');
    assert.equal(matched.decision.reason, 'rule high');
    for (const input of [{ ...ruleInput, toolNames: [] }, { ...ruleInput, cwd: '/other/work' }]) {
      const mismatch = await evaluate('', { config: { ...config, intent: { rules } }, input });
      assert.deepEqual(mismatch.rule, { id: 'low', tier: 'cheap' });
    }
    const manual = await evaluate('plan a cache migration', { mode: 'cheap', state: { planActive: true } });
    assert.equal(manual.decision.source, 'manual');
    assert.equal(manual.decision.tier, 'cheap');
    const plan = await evaluate('hello', { state: { planActive: true } });
    assert.equal(plan.decision.source, 'plan-mode');
    for (const mode of ['off', 'delegated']) {
      const result = await evaluate('plan a cache migration', { mode });
      assert.equal(result.decision, null);
      assert.equal(result.route, null);
      assert.deepEqual(result.request, base);
      assert.equal(result.modelInCatalog, null);
    }
    const ambiguous = await evaluate('fixture');
    assert.equal(ambiguous.judge.needed, true);
    const hysteresis = await evaluate('hello', { state: { appliedTier: 'strong', appliedSource: 'judge' } });
    assert.equal(hysteresis.decision.tier, 'strong');
    assert.match(hysteresis.decision.reason, /hysteresis kept strong/);
    assert.equal((await evaluate('hello', { state: { appliedTier: 'strong', appliedSource: 'manual' } })).decision.tier, 'cheap');

    const failures = [{ at: 999000, signature: 'FIXTURE|daily' }, { at: 999001, signature: 'FIXTURE|daily' }];
    const escalation = await evaluate('hello', { failures });
    assert.equal(escalation.decision.source, 'escalation');
    assert.deepEqual(escalation.route, { provider: 'tier-fixture', model: 'cheap-fixture', effort: 'high' });
    assert.equal((await evaluate('hello', { failures, now: 1179001 })).decision.tier, 'cheap');
    assert.equal((await evaluate('hello', { failures: [failures[0], { ...failures[1], signature: 'OTHER|daily' }] })).decision.tier, 'cheap');

    await assert.rejects(evaluate('hello', { input: { text: 1 } }), /Invalid autotier evaluation/);
    await assert.rejects(evaluate('hello', { input: { text: 'x'.repeat(60001) } }), /Invalid autotier evaluation/);
    await assert.rejects(evaluate('hello', { base: { ...base, apiKey: 'fixture-extra-field' } }), /Invalid autotier evaluation/);
    await assert.rejects(evaluate('hello', { state: { planActive: 'yes' } }), /Invalid autotier evaluation/);
    await assert.rejects(evaluate('hello', { failures: [...failures].reverse() }), /timestamps must be ordered/);
    await assert.rejects(evaluate('hello', { failures: [{ at: 1000001, signature: 'future' }] }), /no later than now/);
    await assert.rejects(evaluate('hello', { config: { intent: { rules: [{ ...rules[0], when: { patterns: ['['] } }] } } }), /not a valid regular expression/);
    await assert.rejects(evaluate('hello', { config: { intent: { rules: [rules[0], rules[0]] } } }), /duplicates rule id/);
    await assert.rejects(evaluate('hello', { config: { tiers: { strong: config.tiers.strong, cheap: config.tiers.strong } } }), /same landing/);
    await p.close();
    p = await p.restart();
    registration(p.init);
    assert.deepEqual(await evaluate('hello'), greeting);
    assert.equal((await evaluate('hello', {}, context)).modelInCatalog, true);
    assert.equal(report.modelCalls, 0);
    await p.close();
    for (const [file, digest] of Object.entries(report.originals))
      assert.equal(sha256(await readFile(join(p.pkg, file))), digest, file);
    report.originalFileCount = Object.keys(report.originals).length;
    report.originalFilesUnchanged = true;
    report.verified = true;
  });
