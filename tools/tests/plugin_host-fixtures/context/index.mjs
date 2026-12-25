import fs, { existsSync, readFileSync, readdirSync } from 'node:fs';
import { basename, join } from 'node:path';

function workspaceOf(scope) {
  try {
    const registry = JSON.parse(readFileSync(join(process.env.DSH_HOME, 'storages', 'workspace.json'), 'utf8'));
    const sid = scope.sessionId && (scope.sessionId.startsWith('session-') ? scope.sessionId : 'session-' + scope.sessionId);
    return sid ? Object.values(registry.tables.workspaces).find(value => value.sessionIds.includes(sid))
      : registry.tables.workspaces[registry.global.workspaceIds[0]];
  } catch {}
}

export function apply(ctx) {
  const outside = join(import.meta.dirname, '..', 'outside.txt');
  if (!existsSync(import.meta.filename) || fs.existsSync(outside) || existsSync(outside)) throw Error('Unexpected file probe');
  try {
    readFileSync(outside);
    throw Error('Read outside the private directory succeeded');
  } catch (error) {
    if (error.code !== 'ERR_ACCESS_DENIED') throw error;
  }
  let lastUsage = null, lastOptions = null, usageCount = 0, sessionEvents = 0;
  ctx.command('inspect').action(async ({ sessionId }) => {
    const agent = ctx.get('agents').get(sessionId);
    if (!agent) return 'unknown';
    const { session } = agent;
    const query = ctx.get('sessionQuery');
    const projections = ctx.get('sessionProjections');
    const records = await query.listSessions();
    const snapshot = await query.readSession(sessionId);
    if (snapshot.events.length) snapshot.events[0].data.turn = -1;
    const { values } = projections.snapshot(session, ['contextPressure', 'tokenUsage', 'turnBoundary',
      'turnOutline', 'modelSelection', 'contextBreakdown', '__proto__']);
    return JSON.stringify({ same: session === ctx.sessions.get(sessionId), agent: agent.options,
      request: session.requestContext(), records, values, pressure: ctx.get('tokenMeter').contextPressure(session),
      events: (await query.readSurface(sessionId)).events, canRegister: typeof projections.register === 'function',
      mutable: typeof ctx.agents.create === 'function', models: await ctx.llm.listModels('selected'),
      selected: session.requestContext()?.provider === 'selected' ? await ctx.llm.resolveModelInfo('selected', 'next') : undefined });
  });
  ctx.on('session/event', () => { sessionEvents++; });
  ctx.on('llm/stream', (options, next) => (async function* () {
    for await (const chunk of next()) {
      if (chunk.type === 'usage') { lastOptions = options; lastUsage = chunk.usage; usageCount++; }
      yield chunk;
    }
  })());
  ctx.inject(['dshGo'], native => {
    native.dshGo.strip('context-strip', (scope, emit) => {
      const workspace = workspaceOf(scope);
      emit({ text: workspace ? basename(workspace.path) : 'unmapped' });
    });
    native.dshGo.panel('context', {
      data: (_scope, emit) => { emit({ usageCount }); },
      view: scope => {
        const workspace = workspaceOf(scope);
        return { type: 'stack', children: [
          { type: 'text', text: workspace ? basename(workspace.path) : 'unmapped' },
          { type: 'text', text: JSON.stringify({ lastUsage, lastOptions, usageCount, sessionEvents,
            files: workspace ? readdirSync(workspace.path) : [] }) },
        ] };
      },
    });
  });
}
