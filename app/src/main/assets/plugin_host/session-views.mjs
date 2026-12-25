import { randomUUID } from 'node:crypto';
import { lstatSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { SessionProjections } from './session-projections.mjs';

// Plugins persist the last event sequence to deduplicate ledger entries.
// Reserve ahead of delivery, so even an abrupt stop never reuses a sequence.
export function eventSequence(directory) {
  const file = join(directory, '.maple-data', 'event-sequence');
  // Earlier hosts persisted turn indexes and ledger cursors but no sequence.
  const legacy = lstatSync(join(directory, '.maple-data', 'turns'), { throwIfNoEntry: false })?.isDirectory();
  let current, limit;
  return () => {
    if (current === limit) {
      const stat = lstatSync(file, { throwIfNoEntry: false });
      if (stat && (!stat.isFile() || !stat.size || stat.size > 32)) throw Error('Invalid plugin event sequence');
      const start = stat ? Number(readFileSync(file, 'utf8')) : legacy ? Date.now() : 0;
      const end = start + 4096;
      if (!Number.isSafeInteger(start) || start < 0 || !Number.isSafeInteger(end)) throw Error('Invalid plugin event sequence');
      const temp = file + '.' + randomUUID() + '.tmp';
      writeFileSync(temp, String(end), { mode: 0o600, flag: 'wx' });
      renameSync(temp, file);
      current = start;
      limit = end;
    }
    return ++current;
  };
}

// Only metadata already delivered to this plugin. Keep totals independent of
// the bounded replay window; a turn/end contains cumulative usage, not a call.
export class SessionHistory {
  constructor(createdAt) {
    this.createdAt = createdAt;
    this.events = [];
    this.eventCount = 0;
    this.turnOutline = [];
  }

  push(event) {
    this.eventCount++;
    this.events.push(structuredClone(event));
    if (this.events.length > 128) {
      this.events.shift();
      this.truncated = true;
    }
    const { type, data, seq } = event;
    if (type === 'turn/start') {
      this.turnOutline.push({ turn: data.turn, startSeq: seq });
      if (this.turnOutline.length > 64) this.turnOutline.shift();
      this.turnBoundary = { lastTurn: data.turn, openTurnStartSeq: seq };
    } else if (type === 'turn/end' && data.turn === this.turnBoundary?.lastTurn) {
      this.turnBoundary.openTurnStartSeq = null;
      this.turnOutline.at(-1).endSeq = seq;
    } else if (type === 'assistant/message') {
      const { provider, model } = data.message.source;
      this.lastUsed = provider ? { model, provider } : undefined;
      const totals = this.tokenUsage ??= {};
      for (const [key, n] of Object.entries(data.usage)) {
        const name = key === 'inputTokens' ? 'uncachedInputTokens' : key;
        totals[name] = (totals[name] ?? 0) + n;
      }
    }
  }
}

export function registerSessionViews(loader, context, usage, peers) {
  loader.nextSequence = eventSequence(context.root);
  const histories = loader.sessionEvents;
  const get = id => typeof id === 'string' && id && (context.contexts.has(id) || histories.has(id))
    ? loader.agent(id) : undefined;
  loader.services.set('sessions', Object.freeze({ get: id => get(id)?.session }));
  const dial = loader.manifest.name === 'dsh-model-dial' && loader.manifest.version === '0.2.0';
  loader.readViews.set('agents', Object.freeze({
    currentInitiator() {
      const frame = loader.initiators.getStore();
      return frame?.signal?.aborted ? undefined : frame?.agent;
    },
    get(id) {
      const agent = get(id);
      if (!agent || !dial) return agent;
      // Only the current host selection. No route from a past usage event,
      // provider settings or model.select. The dial guesses 1M if capacity is missing.
      const current = () => {
        const model = context.get(id)?.model;
        if (model?.provider && model.contextWindow) {
          return { provider: model.provider, model: model.id, contextWindow: model.contextWindow };
        }
      };
      return Object.freeze({ ...agent, model: Object.freeze({ current }) });
    },
  }));

  function stateOf(session, key, wire = false) {
    const id = typeof session === 'string' ? session : session?.id;
    const agent = get(id);
    if (!agent) return undefined;
    const history = histories.get(id);
    switch (key) {
      case 'contextPressure': {
        const meta = context.get(id);
        if (meta?.contextTokens === undefined) return undefined;
        const contextWindow = meta.model?.contextWindow;
        return { pressureTokens: meta.contextTokens, ...(contextWindow && { contextWindow }) };
      }
      case 'modelSelection': {
        // Usage-only observers can report a used route, not a committed request header.
        const completed = context.contexts.get(id)?.lastRequest;
        const lastUsed = (completed === undefined ? history?.lastUsed : completed?.config) ?? null;
        const next = agent.options.provider && agent.options.model ? agent.options : null;
        const pending = next && (next.provider !== lastUsed?.provider || next.model !== lastUsed?.model ||
          next.reasoningEffort !== lastUsed?.reasoningEffort) ? next : null;
        return structuredClone(wire ? { lastUsed, next: pending ?? lastUsed } : { lastUsed, pending });
      }
      case 'tokenUsage':
      case 'turnBoundary':
      case 'turnOutline':
        usage.observe(id);
        return structuredClone(history?.[key]);
    }
  }
  const legacy = Object.freeze({
    stateOf,
    snapshot(session, keys) {
      const values = Object.create(null);
      for (const key of keys) {
        const value = stateOf(session, key, true);
        if (value !== undefined) values[key] = value;
      }
      return { values };
    },
  });
  if (peers) {
    const projections = new SessionProjections(loader, context, usage, stateOf, peers);
    loader.sessionView = (id, header) => projections.sessionView(id, header);
    loader.services.set('sessionProjections', projections.service);
  } else loader.readViews.set('sessionProjections', legacy);
  loader.readViews.set('tokenMeter', Object.freeze({ contextPressure: session => stateOf(session, 'contextPressure') }));

  // A partial tail is not a complete ledger: never offer it for historical
  // backfill. The live snapshotEvents() API still exposes that tail.
  const header = (id, history) => ({ id, ...(history && { createdAt: history.createdAt }) });
  const read = async (id, signal) => {
    signal?.throwIfAborted();
    const history = histories.get(id);
    if (!get(id) || history?.truncated) throw Error('Session history unavailable');
    return { header: header(id, history), events: usage.snapshot(id), inheritedEventCount: 0 };
  };
  const query = Object.freeze({
    async listSessions(signal) {
      signal?.throwIfAborted();
      return [...histories].reverse().filter(([, history]) => !history.truncated)
        .map(([id, history]) => ({ header: header(id, history) }));
    },
    readSession: read,
    readSurface: read,
  });
  loader.readViews.set('sessionQuery', query);
  // Only this audited consumer can use metadata alone for its injected query.
  if (loader.manifest.name === 'dsh-refkeeper' && loader.manifest.version === '0.2.2') {
    loader.services.set('sessionQuery', Object.freeze({
      ...query,
      async listEvents(sessionId, signal) {
        const { events } = await read(sessionId, signal);
        return events.map(({ seq, type }) => ({ seq, type }));
      },
      async readEvent({ sessionId, seq, before = 0 }, signal) {
        if (!Number.isSafeInteger(seq) || seq < 1 || !Number.isSafeInteger(before) || before < 0 || before > 127) {
          throw Error('Invalid session event window');
        }
        const { events } = await read(sessionId, signal);
        const index = events.findIndex(event => event.seq === seq);
        if (index < 0) throw Error('Session event unavailable');
        return { events: events.slice(Math.max(0, index - before), index + 1) };
      },
    }));
  }
}
