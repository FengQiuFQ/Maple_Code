import assert from 'node:assert/strict';
import test from 'node:test';
import { ModelCatalog } from '../../app/src/main/assets/plugin_host/model-catalog.mjs';
import { UsageEvents } from '../../app/src/main/assets/plugin_host/usage-events.mjs';

test('the current shared model resolves capacity before the first request', async () => {
  const source = { id: 'current', provider: 'route', contextWindow: 32768,
    apiKey: 'private-key', baseURL: 'private-url', messages: ['private-message'] };
  const { service } = new ModelCatalog({ models: () => [source] });
  assert.deepEqual(service.listProviders(), [{ id: 'route', name: 'route' }]);
  assert.deepEqual(await service.listModels('route'), [{ id: 'current', name: 'current', provider: 'route' }]);
  assert.deepEqual(await service.resolveModelInfo('route', 'current'), {
    provider: 'route', id: 'current', name: 'current', context: { contextWindow: 32768 },
  });
  assert.equal(await service.isModelInCatalog('route', 'current'), true);
  assert.equal(JSON.stringify(service.listProviders()).includes('private'), false);
  assert.equal(JSON.stringify(await service.resolveModelInfo('route', 'current')).includes('private'), false);
  assert.deepEqual(Object.keys(service).sort(), ['isModelInCatalog', 'listModels', 'listProviders', 'resolveModelInfo']);
  assert.ok(Object.isFrozen(service));
});

test('shared request routes merge with current models and isolate the same id by provider', async () => {
  const { service } = new ModelCatalog({
    events: () => [
      { provider: 'first', model: 'shared', contextWindow: 999999, content: 'private' },
      { provider: 'first', model: 'shared' }, { provider: 'second', model: 'shared' },
      { provider: 'first', model: 'older' },
    ],
    models: () => [{ provider: 'second', id: 'shared', contextWindow: 8192 }],
  });
  assert.deepEqual(service.listProviders().map(row => row.id), ['first', 'second']);
  assert.deepEqual((await service.listModels('first')).map(row => row.id), ['shared', 'older']);
  assert.deepEqual(await service.resolveModelInfo('first', 'shared'), { provider: 'first', id: 'shared', name: 'shared' });
  assert.equal((await service.resolveModelInfo('second', 'shared')).context.contextWindow, 8192);
  assert.equal(await service.isModelInCatalog('second', 'older'), false);
});

test('catalog reads are live, detached and do not retain withdrawn context capacity', async () => {
  const models = [{ provider: 'route', id: 'one', contextWindow: 1024 }];
  const { service } = new ModelCatalog({ models: () => models });
  const providers = service.listProviders();
  const listed = await service.listModels('route');
  const info = await service.resolveModelInfo('route', 'one');
  providers[0].id = listed[0].id = info.id = 'changed';
  info.context.contextWindow = 1;
  assert.equal((await service.resolveModelInfo('route', 'one')).context.contextWindow, 1024);
  delete models[0].contextWindow;
  assert.equal((await service.resolveModelInfo('route', 'one')).context, undefined);
  models.splice(0, 1, { provider: 'next', id: 'two' });
  assert.deepEqual(service.listProviders(), [{ id: 'next', name: 'next' }]);
  assert.deepEqual(await service.listModels('route'), []);
  assert.equal(await service.isModelInCatalog('route', 'one'), false);
});

test('invalid identity or context fields do not create advertised capabilities', async () => {
  const { service } = new ModelCatalog({ models: () => [
    undefined, {}, { id: 'missing-provider' }, { provider: 'route', id: 'bad\nname' },
    { provider: 'route', id: 'zero', contextWindow: 0 },
    { provider: 'route', id: 'negative', contextWindow: -1 },
    { provider: 'route', id: 'fraction', contextWindow: 1.5 },
    { provider: 'route', id: 'overflow', contextWindow: Number.MAX_SAFE_INTEGER + 1 },
    { provider: 'route', id: 'string', contextWindow: '4096' },
  ] });
  assert.deepEqual(service.listProviders(), [{ id: 'route', name: 'route' }]);
  const rows = await service.listModels('route');
  assert.deepEqual(rows.map(row => row.id), ['zero', 'negative', 'fraction', 'overflow', 'string']);
  for (const row of rows) assert.deepEqual(await service.resolveModelInfo('route', row.id), {
    provider: 'route', id: row.id, name: row.id,
  });
});

test('unknown routes reject exact lookup and aborted reads stop before accessing metadata', async () => {
  let reads = 0;
  const { service } = new ModelCatalog({ models: () => { reads++; return [{ provider: 'route', id: 'known' }]; } });
  assert.deepEqual(await service.listModels('missing'), []);
  assert.equal(await service.isModelInCatalog('missing', 'known'), false);
  await assert.rejects(service.resolveModelInfo('missing', 'known'), /metadata is unavailable/);
  await assert.rejects(service.resolveModelInfo('route', 'missing'), /metadata is unavailable/);
  const before = reads, controller = new AbortController();
  controller.abort(Error('cancelled'));
  await assert.rejects(service.resolveModelInfo('route', 'known', controller.signal), /cancelled/);
  assert.equal(reads, before);
});

test('UsageEvents keeps its existing event catalog and accepts shared current-model metadata', async () => {
  const sessionEvents = new Map([['session', { events: [
    { type: 'request/context', data: { provider: 'old', model: 'used' } },
    { type: 'assistant/message', data: { provider: 'hidden', model: 'not-a-route', content: 'private' } },
  ] }]]);
  const usage = new UsageEvents({ sessionEvents }, { models: () => [{ provider: 'current', id: 'selected', contextWindow: 4096 }] });
  assert.deepEqual(usage.catalog.listProviders().map(row => row.id), ['old', 'current']);
  assert.deepEqual(await usage.catalog.listModels('old'), [{ id: 'used', name: 'used', provider: 'old' }]);
  assert.equal((await usage.catalog.resolveModelInfo('current', 'selected')).context.contextWindow, 4096);
  assert.equal(usage.catalog.stream, undefined);
  assert.deepEqual(new UsageEvents({ sessionEvents: new Map() }).catalog.listProviders(), []);
});
