import assert from 'node:assert/strict';
import { mkdir, readFile, rename, rmdir, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const toneSpec = ['local-tone-ui-0.1.0.tgz', 'sha512-p02Ma8tj4RauDGGcAg7FjRH9OdRfZikJB2fEadZ/52rtKK1c1CVANZp2cW6kg4dXozjIWz/w9zIwgZskHOPLfA=='];
const chatSpec = ['@wssdll__dsh-chat-preset-1.3.5.tgz', 'sha512-zHEZuTkTxdbL0W2j6PByfVBJ4ba688k+soqbCApa/ohacyX6v1RQcueYFVOIKFIPvLJxjW9x8s4S/1i0PqITWg=='];
const nudgeSpec = ['dsh-go-handoff-nudge-0.2.6.tgz', 'sha512-l3S1vRI4HCVPlU9B1uZDAwwz3wQo34WN3p+RxFgnVEKSHBqkn8MRs9durzgiEoc0Q/y3fOIG8t496F+csdtSUA=='];
const offline = { offlineImports: true };
const emptyPrompts = { sections: [], context: [] };

async function unchanged(pkg, hashes) {
  for (const [file, hash] of Object.entries(hashes)) {
    assert.equal(sha256(await readFile(join(pkg, file))), hash, file);
  }
}

async function feedUntil(p, scope, expected) {
  const deadline = Date.now() + 5000;
  let data;
  do {
    data = (await p.request('feed', { id: 'tone', scope })).data;
    if (Object.entries(expected).every(([key, value]) => data[key] === value)) return data;
    await new Promise(resolve => setTimeout(resolve, 50));
  } while (Date.now() < deadline);
  assert.deepEqual(data, expected);
}

test('local-tone-ui original native choices persist, refresh, report write failure and recover malformed config', { skip: !available(toneSpec) }, async t => {
  let originals;
  let p = await open(t, toneSpec, async pkg => { originals = await originalHashes(pkg); }, [], offline);
  const scope = { sessionId: 'offline-tone', turnId: 'tone-turn' };
  const file = join(p.home, '.local-tone.json');
  const view = extra => p.request('view', { id: 'tone', scope, ...extra });
  const invoke = (action, value) => p.request('invoke', { id: 'tone', surface: 'panel', scope, action, value, userGesture: true });
  const defaults = { tone: 'off', current: '关闭', subagents: '不注入', subagentsOn: 'off' };
  assert.equal(Object.keys(originals).length, 3);
  assert.equal(p.init.native.state, 'ok');
  assert.equal(p.init.native.contributes['composer.actions'][0].ready, true);
  assert.deepEqual(p.init.native.contributes.panels[0].placement, ['chat.panel', 'session.tab', 'features']);
  assert.equal(p.init.registeredPrompts, 0);
  const first = await view();
  assert.deepEqual(first.data, defaults);
  assert.equal(first.live, true);
  assert.deepEqual(first.issues, []);
  const opened = await p.request('invoke', { id: 'open', surface: 'composer.actions', scope, userGesture: true });
  assert.deepEqual(opened.effects, [{ type: 'open', page: 'panel:tone' }]);
  const invalid = await invoke('pick', 'fixture-unknown');
  assert.equal(invalid.effects.find(effect => effect.type === 'toast').text, '未知文体');
  await assert.rejects(readFile(file), { code: 'ENOENT' });
  const retained = { interval: 37, fixture: { preserve: '🍁' } };
  await writeFile(file, JSON.stringify(retained));
  const labels = { off: '关闭', voice: '配音腔', classical: '文言文翻译腔', mao: '毛选腔', official: '公文腔' };
  for (const [index, tone] of Object.keys(labels).entries()) {
    const result = await invoke('pick', index % 2 ? { value: tone } : tone);
    assert.deepEqual(result.effects, [{ type: 'patch', id: 'tone', data: { tone, current: labels[tone] } }]);
    assert.deepEqual(result.issues, []);
    assert.equal((await feedUntil(p, scope, { tone })).tone, tone);
    assert.deepEqual(JSON.parse(await readFile(file, 'utf8')), { ...retained, tone });
  }
  for (const [index, value] of ['on', 'off', 'on'].entries()) {
    const result = await invoke('subagents', index % 2 ? value : { value });
    assert.equal(result.effects[0].data.subagentsOn, value);
    assert.equal(JSON.parse(await readFile(file, 'utf8')).includeSubagents, value === 'on');
  }
  const english = await view({ locale: 'en-US' });
  assert.equal(english.view.title, 'Tone');
  assert.deepEqual(english.view.children.find(node => node.id === 'pick').options.map(option => option.label), ['Off', 'Dubbing', 'Classical translation', 'Maoist', 'Officialese']);
  assert.equal(english.data.current, '公文腔');
  assert.equal(english.data.subagents, '注入');
  assert.equal((await view({ scope: { sessionId: 'offline-tone-other' } })).data.tone, 'official');
  const finalConfig = { ...retained, tone: 'classical', includeSubagents: false };
  await writeFile(file, JSON.stringify(finalConfig));
  const refreshed = await feedUntil(p, scope, { tone: 'classical', subagentsOn: 'off' });
  assert.deepEqual(refreshed, { tone: 'classical', current: '文言文翻译腔', subagents: '不注入', subagentsOn: 'off' });
  const saved = await readFile(file);
  await rename(file, file + '.saved');
  await mkdir(file);
  let failed;
  try {
    failed = await invoke('pick', 'voice');
    assert.equal(failed.effects.find(effect => effect.type === 'toast').text, '写不进配置');
    assert.equal((await stat(file)).isDirectory(), true);
  } finally {
    await rmdir(file);
    await rename(file + '.saved', file);
  }
  assert.equal(sha256(await readFile(file)), sha256(saved));
  assert.deepEqual(await p.request('prompts', { scope, toolStep: 0 }), emptyPrompts);
  await p.close();
  p = await p.restart();
  assert.deepEqual((await view()).data, refreshed);
  assert.deepEqual(JSON.parse(await readFile(file, 'utf8')), finalConfig);
  await p.close();
  await writeFile(file, '{broken\n');
  p = await p.restart();
  assert.deepEqual((await view()).data, defaults);
  assert.equal(await readFile(file, 'utf8'), '{broken\n');
  await invoke('pick', { value: 'voice' });
  assert.deepEqual(JSON.parse(await readFile(file, 'utf8')), { tone: 'voice' });
  assert.deepEqual(await p.request('prompts', { scope, toolStep: 0 }), emptyPrompts);
  await p.close();
  await unchanged(p.pkg, originals);
  t.diagnostic(JSON.stringify({ plugin: 'local-tone-ui@0.1.0', originals: Object.keys(originals).length, nativeOpen: opened.effects, tones: Object.keys(labels), retained, externalRefresh: refreshed, invalid: invalid.effects, writeFailure: failed.effects, restarts: 2, englishCurrent: english.data.current, prompts: emptyPrompts, engineCompanionPresent: false }));
});

test('chat preset reports its absent preset host and keeps real pre-step output empty across restart', { skip: !available(chatSpec) }, async t => {
  const issues = ['Unsupported external patch mount: @deepseek-ai/dsh-agent-preset'];
  const runtimeIssues = [...issues, 'Unsupported host service: agentPresets'];
  let originals;
  let p = await open(t, chatSpec, async pkg => { originals = await originalHashes(pkg); }, issues, offline);
  const scope = { sessionId: 'offline-chat', turnId: 'chat-turn' };
  const prompts = (toolStep, otherScope = scope) => p.request('prompts', { scope: otherScope, toolStep, hostContext: { sessionId: otherScope.sessionId, workspace: { label: 'Chat Fixture' } } });
  assert.equal(Object.keys(originals).length, 14);
  assert.equal(p.init.registeredPreStep, true);
  assert.equal(p.init.registeredPrompts, 1);
  assert.equal(p.init.registeredToolGuards, 0);
  assert.deepEqual(p.init.tools, []);
  assert.deepEqual(p.init.native, {});
  for (const step of [0, 0, 1, 3]) assert.deepEqual(await prompts(step), emptyPrompts);
  assert.deepEqual(await prompts(0, { sessionId: 'offline-chat-other', turnId: 'chat-other-turn' }), emptyPrompts);
  const unsupported = 'Unsupported lifecycle event: agent-preset/selected';
  await assert.rejects(p.request('event', { name: 'agent-preset/selected', data: { sessionId: scope.sessionId, agentPreset: 'chatmode' } }), { message: unsupported });
  await p.request('event', { name: 'turn.completed', data: { ...scope, reason: 'completed' } });
  assert.deepEqual(await prompts(0, { ...scope, turnId: 'chat-next-turn' }), emptyPrompts);
  const status = await p.request('status');
  assert.deepEqual(status.issues, runtimeIssues);
  assert.equal(status.registeredPrompts, 1);
  assert.equal(status.registeredPreStep, true);
  assert.equal(status.registeredToolGuards, 0);
  await p.close();
  p = await p.restart();
  assert.equal(p.init.registeredPrompts, 1);
  assert.equal(p.init.registeredPreStep, true);
  assert.deepEqual(await prompts(0), emptyPrompts);
  assert.deepEqual((await p.request('status')).issues, runtimeIssues);
  await assert.rejects(p.request('event', { name: 'agent-preset/selected', data: { sessionId: scope.sessionId, agentPreset: 'chatmode' } }), { message: unsupported });
  await p.close();
  await unchanged(p.pkg, originals);
  t.diagnostic(JSON.stringify({ plugin: '@wssdll/dsh-chat-preset@1.3.5', originals: Object.keys(originals).length, registeredPreStep: status.registeredPreStep, registeredPrompts: status.registeredPrompts, registeredToolGuards: status.registeredToolGuards, issues: status.issues, rejectedRoute: unsupported, prompts: emptyPrompts, restarts: 1 }));
});

test('handoff nudge serves its original bundled skill while turn-stopping remains an explicit host gap', { skip: !available(nudgeSpec) }, async t => {
  let originals;
  let p = await open(t, nudgeSpec, async pkg => { originals = await originalHashes(pkg); }, [], offline);
  const scope = { sessionId: 'offline-handoff', turnId: 'handoff-turn' };
  assert.equal(Object.keys(originals).length, 6);
  assert.equal(p.init.registeredSkills, 1);
  assert.equal(p.init.registeredPrompts, 0);
  assert.equal(p.init.registeredPreStep, false);
  assert.deepEqual(p.init.registeredHooks, []);
  const list = (await p.request('skills.list')).skills;
  assert.equal(list.length, 1);
  assert.equal(list[0].name, 'topic-resume');
  assert.equal(list[0].provider, 'dsh-go-handoff-nudge');
  assert.equal(list[0].source, 'bundled');
  assert.equal(list[0].rank, 600);
  assert.deepEqual(list[0].invocation, { modelInvocable: true, userInvocable: true });
  assert.equal(list[0].content, undefined);
  const body = await readFile(join(p.pkg, 'assets/topic-resume.md'), 'utf8');
  const skill = await p.request('skills.get', { name: 'topic-resume' });
  assert.equal(skill.content, body);
  assert.deepEqual(skill.resources, ['topic-resume.md']);
  const resource = await p.request('skills.resource', { name: 'topic-resume', path: 'topic-resume.md' });
  assert.deepEqual(resource, { name: 'topic-resume', path: 'topic-resume.md', content: body });
  assert.deepEqual(await p.request('skills.resource', { name: 'topic-resume', path: './topic-resume.md' }), resource);
  await assert.rejects(p.request('skills.get', { name: 'fixture-missing' }), /Unknown plugin skill/);
  for (const path of ['../package.json', join(p.pkg, 'package.json'), '.private']) {
    await assert.rejects(p.request('skills.resource', { name: 'topic-resume', path }), /Invalid skill resource path/);
  }
  await p.request('event', { name: 'turn.started', data: scope });
  for (let index = 0; index < 3; index++) {
    const data = { ...scope, callId: 'fixture-call-' + index, toolName: 'read' };
    await p.request('event', { name: 'agent.toolStarted', data });
    await p.request('event', { name: 'agent.toolDone', data });
  }
  await p.request('event', { name: 'turn.completed', data: { ...scope, reason: 'completed' } });
  const unsupported = 'Unsupported lifecycle event: agent/turn-stopping';
  await assert.rejects(p.request('event', { name: 'agent/turn-stopping', data: { ...scope, turn: 1 } }), { message: unsupported });
  assert.deepEqual(await p.request('prompts', { scope, toolStep: 3 }), emptyPrompts);
  assert.deepEqual((await p.request('status')).issues, []);
  await p.close();
  p = await p.restart();
  assert.equal(p.init.registeredSkills, 1);
  assert.deepEqual((await p.request('skills.list')).skills, list);
  assert.deepEqual(await p.request('skills.get', { name: 'topic-resume' }), skill);
  assert.deepEqual(await p.request('skills.resource', { name: 'topic-resume', path: 'topic-resume.md' }), resource);
  assert.deepEqual(await p.request('prompts', { scope, toolStep: 0 }), emptyPrompts);
  await assert.rejects(p.request('event', { name: 'agent/turn-stopping', data: { ...scope, turn: 1 } }), { message: unsupported });
  await p.close();
  await unchanged(p.pkg, originals);
  t.diagnostic(JSON.stringify({ plugin: 'dsh-go-handoff-nudge@0.2.6', originals: Object.keys(originals).length, registeredSkills: 1, name: skill.name, resources: skill.resources, bodySha256: sha256(body), skillMetadata: { provider: list[0].provider, source: list[0].source, rank: list[0].rank, invocation: list[0].invocation }, lifecycleMetadataCalls: 3, rejectedRoute: unsupported, prompts: emptyPrompts, restarts: 1 }));
});
