import { createHash, randomUUID } from 'node:crypto';
import { lstatSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { LIMITS } from './native/limits.js';
import { isPlainObject, normalizeScope } from './native/util.js';
import { ModelCatalog } from './model-catalog.mjs';

const text = (value, label) => {
  if (typeof value !== 'string' || !value.trim() || value.length > 256 || /[\u0000-\u001f\u007f]/u.test(value)) throw Error(`Invalid usage ${label}`);
  return value;
};

export class UsageEvents {
  constructor(loader, options = {}) {
    this.loader = loader;
    this.seen = new Map();
    this.turns = new Map();
    this.readers = new Set();
    const events = () => [...loader.sessionEvents.values()].flatMap(history => history.events)
      .filter(e => e.type === 'request/context' && e.data.provider).map(e => e.data);
    this.catalog = new ModelCatalog({ models: options.models, events }).service;
  }

  observe(id) {
    this.readers.delete(id);
    this.readers.add(id);
    if (this.readers.size > 64) this.readers.delete(this.readers.values().next().value);
  }

  snapshot(id) {
    this.observe(id);
    return this.loader.snapshotEvents(id);
  }

  // DSH ledgers key by numeric turn. Maple's persisted messages key by opaque
  // run ID; visible row numbers are not stable under paging or late enablement.
  index(sessionId) {
    let state = this.turns.get(sessionId);
    if (!state) {
      state = { last: 0, ended: 0, ids: [] };
      if (this.noteDirectory) {
        state.path = join(this.noteDirectory, createHash('sha256').update(sessionId).digest('hex') + '.json');
        const stat = lstatSync(state.path, { throwIfNoEntry: false });
        if (stat) {
          if (!stat.isFile() || stat.size > 128 * 1024) throw Error('Invalid turn index file');
          const { last, ended, ids } = JSON.parse(readFileSync(state.path, 'utf8'));
          if (!Number.isSafeInteger(last) || !Number.isSafeInteger(ended) || ended < 0 || ended > last ||
              !Array.isArray(ids) || ids.length !== Math.min(last, LIMITS.turnNotesPerFeed)) throw Error('Invalid turn index');
          Object.assign(state, { last, ended, ids: ids.map(id => text(id, 'turnId')) });
        }
      }
    }
    this.turns.delete(sessionId);
    this.turns.set(sessionId, state);
    if (this.turns.size > 64) this.turns.delete(this.turns.keys().next().value);
    return state;
  }

  save({ path, last, ended, ids }) {
    if (!path) return;
    const temp = path + '.' + randomUUID() + '.tmp';
    writeFileSync(temp, JSON.stringify({ last, ended, ids }), { mode: 0o600, flag: 'wx' });
    renameSync(temp, path);
  }

  async start(sessionId, turnId, atMs) {
    text(turnId, 'turnId');
    const state = this.index(sessionId);
    const index = state.ids.indexOf(turnId);
    if (index >= 0) return state.last - state.ids.length + index + 1;
    const turn = state.last + 1;
    const ids = [...state.ids, turnId].slice(-LIMITS.turnNotesPerFeed);
    this.save({ ...state, last: turn, ids });
    Object.assign(state, { last: turn, ids });
    await this.loader.sessionEvent(sessionId, 'turn/start', { turn }, turnId, atMs);
    return turn;
  }

  async lifecycle(name, { sessionId, turnId, callId }, data) {
    if (!sessionId || !turnId) return;
    const turn = await this.start(sessionId, turnId);
    const state = this.index(sessionId);
    if (turn <= state.ended || name === 'turn.started') return;
    if (name === 'turn.completed') {
      this.save({ ...state, ended: turn });
      state.ended = turn;
      const kind = data.reason === 'stopped' ? 'aborted' : data.reason === 'completed' ? 'completed' : 'error';
      await this.loader.sessionEvent(sessionId, 'turn/end', { turn, reason: { kind }, usage: data.usage }, turnId);
    } else if (callId) {
      const step = Number.isSafeInteger(data.step) && data.step >= 0 ? data.step : undefined;
      const tool = { turn, step, callId, name: data.toolName };
      if (name === 'agent.toolStarted') await this.loader.sessionEvent(sessionId, 'tool/call', { ...tool, id: callId }, turnId);
      else await this.loader.sessionEvent(sessionId, 'tool/result', {
        ...tool, isError: data.isError, message: { source: { kind: 'tool', callId } },
        ...(data.isError === true && { error: true }),
      }, turnId);
    }
  }

  notes(sessionId, data) {
    if (!isPlainObject(data)) return data;
    const { last, ids } = this.index(sessionId);
    const result = Object.create(null);
    for (const [key, note] of Object.entries(data)) {
      const id = /^\d+$/.test(key) ? ids[Number(key) - last + ids.length - 1] : key;
      if (id) result[id] = note;
    }
    return result;
  }

  async emit(data) {
    if (!isPlainObject(data) || !isPlainObject(data.llm) || !isPlainObject(data.llm.usage)) throw Error('Invalid usage event');
    const sessionId = text(data.sessionId, 'sessionId');
    if (!normalizeScope({ sessionId })) throw Error('Invalid usage sessionId');
    const input = data.llm;
    const id = text(input.id, 'id');
    const options = { sessionId, model: text(input.model, 'model') };
    if (input.provider !== undefined) options.provider = text(input.provider, 'provider');
    if (input.atMs !== undefined) {
      if (!Number.isSafeInteger(input.atMs) || input.atMs < 0) throw Error('Invalid usage atMs');
      options.atMs = input.atMs;
    }
    const usage = {};
    for (const key of ['inputTokens', 'outputTokens', 'cacheReadTokens', 'cacheWriteTokens']) {
      if (input.usage[key] === undefined) continue;
      if (!Number.isSafeInteger(input.usage[key]) || input.usage[key] < 0) throw Error(`Invalid usage ${key}`);
      usage[key] = input.usage[key];
    }
    if (!Object.keys(usage).length) throw Error('Usage event has no token counts');
    const key = JSON.stringify([sessionId, id]);
    if (this.seen.has(key)) return { accepted: false };
    this.seen.set(key, true);
    if (this.seen.size > 1024) this.seen.delete(this.seen.keys().next().value);
    // The app identifies a request by <opaque turn id>:<round>. A plugin
    // enabled mid-turn may see a request before seeing a start notification.
    const turnId = id.replace(/:\d+$/, '');
    const turn = await this.start(sessionId, turnId, options.atMs);
    if (turn <= this.index(sessionId).ended) return { accepted: false };
    const round = Number(id.slice(turnId.length + 1));
    const step = Number.isSafeInteger(round) ? round : 0;
    await this.loader.sessionEvent(sessionId, 'request/context', {
      turn, step, model: options.model, provider: options.provider,
    }, turnId, options.atMs);
    await this.loader.sessionEvent(sessionId, 'assistant/message', {
      turn, step,
      message: { source: { kind: 'model', model: options.model, provider: options.provider } }, usage: { ...usage },
    }, turnId, options.atMs);
    await this.loader.observeUsage(options, usage);
    return { accepted: true };
  }
}
