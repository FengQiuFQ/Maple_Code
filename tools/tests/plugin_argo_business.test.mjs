import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const argo = ['@taxueseek__argo-dsh-2.29.0.tgz',
  'sha512-/joefKtz66mxF3NxAIbyak7Y9Zmq/owNOTNq/o8Nk0Q0hqK9FnPr8SiKMUxTqEqPA2WIUvJ9GUYpfw8nihD0bw=='];
const expectedIssues = ['Unsupported plugin services: subagents, web',
  'Web client contributions require the original web host'];
const sha = bytes => createHash('sha256').update(bytes).digest('hex');

function inspectAndStage(pkg) {
  const result = spawnSync(process.platform === 'win32' ? 'py' : 'python3',
    [...(process.platform === 'win32' ? ['-3'] : []), '-X', 'utf8', '-c', `
import csv,hashlib,json,sys,tarfile
from pathlib import Path
import plugin_market_audit as a
root=Path(sys.argv[1]); directory=Path(sys.argv[2]); archive=root/'work/dsh-go-audit-233/packages'/sys.argv[3]
with (root/'docs/DSH_PLUGIN_MATRIX.csv').open(encoding='utf-8-sig',newline='') as stream:
    row=next(row for row in csv.DictReader(stream) if row['包名']=='@taxueseek/argo-dsh')
assert row['精确版本']=='2.29.0' and row['SHA512-SRI']==sys.argv[4]=='sha512-'+a.digest(archive,'sha512','base64')
members,total=a.archive_members(archive); files={}; sources={}
with tarfile.open(archive,'r:gz') as tar:
    for member in tar:
        if not member.isfile(): continue
        name=member.name.removeprefix('package/'); content=tar.extractfile(member).read()
        files[name]=hashlib.sha256(content).hexdigest()
        assert a.digest(directory/name)==files[name], name
        if name.endswith(('.js','.mjs')): sources[name]=content.decode('utf-8')
manifest=a.read_json(directory/'package.json')
assert manifest['name']=='@taxueseek/argo-dsh' and manifest['version']=='2.29.0'
assert not manifest.get('dshGo') and manifest['dsh']['client']['platform']=='web'
assert "export const inject = ['tools', 'subagents', 'systemPrompt', 'web']" in sources['dsh/index.js']
pins=a.locked_dependencies()
closure={}
staged=a.stage_dependencies(directory,manifest.get('dependencies',{}),pins,closure,
    peer_dependencies=manifest.get('peerDependencies',{}),optional_dependencies=manifest.get('optionalDependencies',{}))
assert staged=={'@deepseek-ai/schemastery':'3.20.0'}
assert closure=={
    'node_modules/@deepseek-ai/schemastery':'3.20.0',
    'node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec':'1.1.0',
    'node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit':'1.10.1'}
needles={
 'dsh/index.js':["export const inject",'ctx.tools.register(', 'registerArgoWorkbench(ctx'],
 'dsh/runner.js':["import { spawn }",'searchCommand:',"github:taxueseek/argo",'proc = spawn(', 'const child = spawn(', 'export function makeNativeTool'],
 'dsh/workbench.js':["'/argo/api/intel/topics'", "'/argo/api/intel/topics/toggle'", "'/argo/api/intel/digest/prompt'", "ctx.inject(['webServer']",'webServer.register(', 'const timer = setInterval'],
 'dsh/intel-hub.js':['function defaultIntelDir()', "const stateFile = join(baseDir, 'state.json')", 'function addTopic(', 'function deleteTopic(', 'function setTopicEnabled(', 'function saveDigestPrompt(', 'writeFileSync(tmp', 'renameSync(tmp'],
 'dsh/wide-research.js':['ctx.subagents.startActivation', 'ctx.subagents.getProvider', 'ctx.subagents.list()']}
evidence={}
for name,targets in needles.items():
    lines=sources[name].splitlines()
    evidence[name]=[{'line':i+1,'source':line} for i,line in enumerate(lines) if any(needle in line for needle in targets)]
print(json.dumps({'manifest':manifest,'archiveSha256':a.digest(archive),'expandedBytes':total,
    'originalSha256':files,'verifiedDependencyPinCount':len(pins),'stagedDependencies':staged,
    'stagedDependencyClosure':closure,'sourceEvidence':evidence},ensure_ascii=False))
`, root, pkg, ...argo], { cwd: here, encoding: 'utf8' });
  assert.equal(result.status, 0, result.error?.message ?? result.stderr);
  return JSON.parse(result.stdout);
}

// This is an eligibility regression, not a passing search or persistence test.
// The original apply() is gated by missing services before any business action.
test('market Argo records its original service gate on restart without executing business routes',
  { skip: !available(argo) }, async t => {
    let inspection, originalPackageFilesUnchanged = false;
    const transcript = [];
    t.after(async () => {
      if (!process.env.MAPLE_ARGO_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_ARGO_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_ARGO_EVIDENCE_DIR, 'eligibility.json'), JSON.stringify({
        package: argo, businessBehaviorVerified: false, executionLevel: 'initialization-gate-only',
        originalPackageFilesUnchanged, inspection, transcript,
      }, null, 2) + '\n');
    });
    const first = await open(t, argo, pkg => { inspection = inspectAndStage(pkg); },
      expectedIssues, { offlineImports: true });
    const assertGate = init => {
      assert.deepEqual(init.native, {});
      assert.deepEqual(init.tools, []);
      assert.deepEqual(init.commands, []);
      assert.deepEqual(init.config, {});
      assert.deepEqual(init.schema, { type: 'object', properties: {}, required: [] });
      assert.equal(init.registeredToolGuards, 0);
      assert.equal(init.registeredPrompts, 0);
      assert.deepEqual(init.registeredHooks, []);
      assert.equal(init.registeredBeforeSend, false);
      assert.deepEqual(init.issues.toSorted(), expectedIssues.toSorted());
    };
    transcript.push({ op: 'init', result: first.init });
    assertGate(first.init);
    const status = await first.request('status');
    transcript.push({ op: 'status', result: status });
    assert.deepEqual(status.tools, []);
    assert.deepEqual(status.native, {});
    await first.close();
    const restored = await first.restart();
    transcript.push({ op: 'restart', result: restored.init });
    assertGate(restored.init);
    await restored.close();
    for (const [file, digest] of Object.entries(inspection.originalSha256)) {
      assert.equal(sha(await readFile(join(first.pkg, file))), digest, file);
    }
    originalPackageFilesUnchanged = true;
    assert.equal(Object.keys(inspection.originalSha256).length, 28);
    assert.ok(transcript.every(item => ['init', 'status', 'restart'].includes(item.op)));
  });
