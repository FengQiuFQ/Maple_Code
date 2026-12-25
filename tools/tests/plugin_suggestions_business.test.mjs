import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256, stageLocked } from './plugin_business_helpers.mjs';

const archive = ['dsh-suggestion-chips-0.3.4.tgz', 'sha512-g8P+5CgdNl4xNDWip3EUfiuf5IE62xpyLPg2r8E1Sfcuwjha69tblT2AjdaGm9QA8LJ60e4meC6tTXsVj//Kfw=='];
const issues = ['Web client contributions require the original web host'];
const scenarios = [
  ['empty-actions', { actions: [] }, []],
  ['unusable-labels', { actions: [{ angle: 'standard', label: ' \n ' }, { angle: 'bold', label: '   ' }] }, []],
  ['normalize-fields', { actions: [{ angle: 'standard', label: '  Check\n fixture  ', prompt: '  Read synthetic notes.  ', recommended: true, extra: 'discarded' }] },
    [{ angle: 'standard', recommended: true, label: 'Check fixture', prompt: 'Read synthetic notes.' }]],
  ['deduplicate-and-order', { actions: [
    { angle: 'standard', label: 'First' }, { angle: 'standard', label: 'Duplicate angle' },
    { angle: 'bold', label: ' FIRST ' }, { angle: 'cautious', label: 'Verify', recommended: true },
    { angle: 'stop', label: 'Stop here' }, { angle: 'alternative', label: 'Other route' }, { angle: 'bold', label: 'Extra' },
  ] }, [
    { angle: 'cautious', recommended: true, label: 'Verify' }, { angle: 'standard', label: 'First' },
    { angle: 'alternative', label: 'Other route' }, { angle: 'bold', label: 'Extra' }, { angle: 'stop', label: 'Stop here' },
  ]],
  ['five-angles-order', { actions: ['stop', 'standard', 'bold', 'alternative', 'cautious'].map((angle, i) => ({ angle, label: 'Item ' + i, ...(i === 4 ? { recommended: true } : {}) })) },
    [{ angle: 'cautious', recommended: true, label: 'Item 4' }, { angle: 'standard', label: 'Item 1' }, { angle: 'bold', label: 'Item 2' }, { angle: 'alternative', label: 'Item 3' }, { angle: 'stop', label: 'Item 0' }]],
  ['single-new-session', { actions: [{ angle: 'standard', label: 'Open fixture', opensNewSession: true }, { angle: 'bold', label: 'Other fixture', opensNewSession: true }, { angle: 'cautious', label: 'Stay here', opensNewSession: false }] },
    [{ angle: 'standard', opensNewSession: true, label: 'Open fixture' }, { angle: 'cautious', label: 'Stay here' }]],
  ['danger-is-metadata', { actions: [{ angle: 'standard', label: 'Review fixture', danger: true }, { angle: 'bold', label: 'Inspect a command string', prompt: 'git reset --hard' }] },
    [{ angle: 'standard', danger: true, label: 'Review fixture' }, { angle: 'bold', danger: true, label: 'Inspect a command string', prompt: 'git reset --hard' }]],
  ['recommended-stop-first', { actions: [{ angle: 'standard', label: 'Continue' }, { angle: 'stop', label: 'Finish', recommended: true }] },
    [{ angle: 'stop', recommended: true, label: 'Finish' }, { angle: 'standard', label: 'Continue' }]],
];

test('market suggestions returns original normalized tool metadata and bounded text across restart without its web client or a model',
  { skip: !available(archive), timeout: 30_000 }, async t => {
    const catalogFile = new URL('../../app/src/main/assets/plugin_dependencies.json', import.meta.url);
    const catalog = await readFile(catalogFile);
    const archiveFile = new URL('../../work/dsh-go-audit-233/packages/' + archive[0], import.meta.url);
    const archiveHash = sha256(await readFile(archiveFile));
    const report = { package: archive, transcript: [], verified: false, hostCloseChecks: 0 };
    const cases = { cases: [{ name: 'dsh-suggestion-chips', version: '0.3.4', archive, main: 'lib/index.js',
      originalFileCount: 11, tools: ['suggest_actions'], issues,
      toolCases: scenarios.map(([name, args, actions]) => ({ name, tool: 'suggest_actions', arguments: args,
        expected: { text: actions.length ? `${actions.length} suggestion(s) shown under your reply.` : 'No suggestions shown: every entry lacked a usable label.',
          meta: { rev: '0.3.4', displayMode: 'both', actions } } })),
      invalidToolCases: [
        { name: 'non-object-root', tool: 'suggest_actions', arguments: [], error: 'Tool arguments must be an object' },
        { name: 'missing-actions', tool: 'suggest_actions', arguments: {}, error: 'invalid arguments: missing required property "actions"' },
        { name: 'null-actions', tool: 'suggest_actions', arguments: { actions: null }, error: 'invalid arguments' },
        { name: 'non-array-actions', tool: 'suggest_actions', arguments: { actions: 'fixture' }, error: 'invalid arguments' },
      ],
    }] };
    t.after(async () => {
      const directory = process.env.MAPLE_SUGGESTIONS_EVIDENCE_DIR;
      if (!directory) return;
      await mkdir(directory, { recursive: true });
      await writeFile(join(directory, 'report.json'), JSON.stringify(report, null, 2) + '\n');
      await writeFile(join(directory, 'plugin_suggestions.cases.json'), JSON.stringify(cases, null, 2) + '\n');
    });
    const first = await open(t, archive, async pkg => {
      report.originalHashes = await originalHashes(pkg);
      assert.equal(Object.keys(report.originalHashes).length, 11);
      const manifest = JSON.parse(await readFile(join(pkg, 'package.json'), 'utf8'));
      assert.deepEqual(manifest.dependencies ?? {}, {});
      assert.deepEqual(manifest.optionalDependencies ?? {}, {});
      report.dependencies = stageLocked(pkg);
      assert.deepEqual(report.dependencies.roots, { react: '18.3.1' });
      assert.equal(Object.keys(report.dependencies.closure).length, 3);
      report.dependencyHashes = await originalHashes(join(pkg, 'node_modules'));
    }, issues, { offlineImports: true });
    let active = first;
    Object.assign(cases.cases[0], { originalHashes: report.originalHashes, dependencies: report.dependencies,
      config: first.init.config, schema: first.init.schema, native: first.init.native });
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
    for (let startup = 0; startup < 2; startup += 1) {
      report.transcript.push({ op: startup ? 'restart' : 'init', result: active.init });
      assert.deepEqual(active.init.native, {});
      assert.deepEqual(active.init.commands, []);
      assert.deepEqual(active.init.tools.map(tool => tool.function.name), ['suggest_actions']);
      const params = active.init.tools[0].function.parameters;
      assert.ok(params.required.includes('actions'));
      assert.equal(params.properties.actions.type, 'array');
      assert.deepEqual(params.properties.actions.items.properties.angle.enum, ['standard', 'bold', 'cautious', 'alternative', 'stop']);
      assert.deepEqual(active.init.config, { displayMode: 'both', maxActions: 5, concludeTurn: true });
      for (const item of cases.cases[0].toolCases) {
        const result = await request('tool', { name: item.tool, arguments: item.arguments, sessionId: 'offline-suggestions' });
        assert.deepEqual(result, item.expected, item.name);
      }
      for (const item of cases.cases[0].invalidToolCases) {
        await assert.rejects(request('tool', { name: item.tool, arguments: item.arguments, sessionId: 'offline-suggestions' }), error => {
          if (startup) assert.equal(error.message, item.error);
          else { assert.ok(error.message.startsWith(item.error)); item.error = error.message; }
          return true;
        });
      }
      const described = await request('describe', { locale: 'en' });
      assert.deepEqual(described.native, {});
      const status = await request('status');
      assert.deepEqual(status.issues, issues);
      assert.deepEqual(status.native, {});
      await active.close();
      report.hostCloseChecks += 1;
      if (!startup) active = await first.restart();
    }
    for (const [file, digest] of Object.entries(report.originalHashes)) assert.equal(sha256(await readFile(join(first.pkg, file))), digest, file);
    assert.deepEqual(await originalHashes(join(first.pkg, 'node_modules')), report.dependencyHashes);
    assert.equal(sha256(await readFile(archiveFile)), archiveHash);
    assert.equal(sha256(await readFile(catalogFile)), sha256(catalog));
    Object.assign(report, { verified: true, originalFilesUnchanged: true, sriVerified: true, archiveSha256: archiveHash,
      dependencyCatalog: { pins: JSON.parse(catalog).length, sha256: sha256(catalog), unchanged: true },
      offlineImports: true, permissionFlagsUnchanged: true, blockedDiagnostics: [],
      boundary: 'Original suggest_actions and metadata only. Web client chips/Tab/adoption and concludeTurn effects require the original UI/loop and were not claimed. No model, network, browser, external plugin process, credentials, messages, device or Gradle.' });
  });
