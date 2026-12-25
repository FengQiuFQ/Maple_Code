const BUILTINS = new Set(['contextPressure', 'modelSelection', 'tokenUsage', 'turnBoundary', 'turnOutline']);
const FORBIDDEN = new Set(['__proto__', 'prototype', 'constructor']);

function disposal(value) {
  let active = true;
  return async () => {
    if (!active) return;
    active = false;
    const release = async item => {
      if (Array.isArray(item)) for (const child of [...item].reverse()) await release(child);
      else if (typeof item === 'function') await item();
    };
    await release(value);
  };
}

// The pinned state map uses a contiguous, session-local cursor. Maple event
// keys are durable and sparse across sessions. Only the private data view uses
// local cursors; plugin folds, handles, wire metadata and feeds keep event keys.
export class SessionProjections {
  constructor(loader, context, usage, builtin, { SessionDataService, SessionProjectionRegistry }) {
    this.loader = loader;
    this.context = context;
    this.usage = usage;
    this.builtin = builtin;
    this.records = new Map();
    this.originals = new WeakMap();
    this.scopes = new WeakMap();
    const events = new Map();
    const host = {
      logger: loader.logger('session-projections'),
      fiber: { get uid() { return loader.closed ? null : 0; }, get state() { return loader.closed ? 0 : 1; },
        assertActive() { if (loader.closed) throw Error('Session projections are closed'); } },
      effect: callback => loader.own(disposal(callback())),
      reflect: { provide: (name, service) => { host[name] = service; } },
      on: (name, callback, options) => {
        const handlers = events.get(name) ?? new Set();
        const wrapped = (session, event) => {
          const record = this.record(session.id);
          if (name === 'session/event') {
            record.publicSession = session;
            const internal = record.event(event.seq);
            if (internal) {
              try { return callback(record.session, internal); }
              finally { record.trim(); }
            }
          } else return callback(record.session);
        };
        const rest = options?.prepend ? [...handlers] : [];
        if (options?.prepend) handlers.clear();
        handlers.add(wrapped);
        for (const handler of rest) handlers.add(handler);
        events.set(name, handlers);
        return loader.own(() => handlers.delete(wrapped));
      },
    };
    this.data = new SessionDataService(host);
    this.registry = new SessionProjectionRegistry(host);
    loader.dispatchProjectionEvent = (session, event) => {
      for (const callback of events.get('session/event') ?? []) {
        try { callback(session, event); }
        catch (error) { loader.report(`Session projection: ${error?.message ?? error}`); }
      }
    };
    loader.hasSessionProjections = () => [...this.registry.viewCells.values()].some(entry => entry.refs > 0);
    this.service = this.facade(host);
    loader.own(() => this.records.clear());
  }

  record(id, header) {
    const history = this.loader.sessionEvents.get(id);
    let record = this.records.get(id);
    if (!record || (record.history && record.history !== history)) {
      const cursors = new Map();
      record = { id, history, cursors, header: Object.freeze({ id, ...(typeof header?.cwd === 'string' && { cwd: header.cwd }),
        ...(history && { createdAt: history.createdAt }) }) };
      const local = event => {
        const seq = historyOf().eventCount - historyOf().events.length + historyOf().events.indexOf(event);
        const wrapped = { ...event, seq };
        cursors.set(seq, event.seq);
        this.originals.set(wrapped, event);
        return wrapped;
      };
      const historyOf = () => record.history;
      const range = (from = 0, until = Infinity) => {
        const current = historyOf();
        if (!current) return [];
        if (current.truncated && from < current.eventCount - current.events.length) throw Error('Session projection history unavailable');
        return current.events.map(local).filter(event => event.seq >= from && event.seq < until);
      };
      record.view = Object.freeze({
        get header() { return record.header; }, inheritedEventCount: 0,
        get seq() { return historyOf()?.eventCount ?? 0; },
        snapshotEvents: range,
        eventAt: seq => { const current = historyOf(); const event = current?.events[seq - (current.eventCount - current.events.length)]; return event && local(event); },
        getState: key => this.data.getState(record.view, key),
        getStates: keys => this.data.getStates(record.view, keys),
      });
      record.session = Object.freeze({ id, readonlyView: () => record.view, get seq() { return record.view.seq; } });
      record.event = seq => {
        const event = historyOf()?.events.find(item => item.seq === seq);
        return event && local(event);
      };
      record.external = seq => {
        if (seq === -1) return -1;
        const event = record.view.eventAt(seq);
        const key = event ? this.originals.get(event).seq : cursors.get(seq);
        if (key === undefined) throw Error('Session projection cursor unavailable');
        return key;
      };
      record.trim = () => {
        const first = (historyOf()?.eventCount ?? 0) - (historyOf()?.events.length ?? 0);
        const held = new Set([...this.data.states.entries.values()].map(entry => entry.cells.get(record.view)?.observedSeq));
        for (const seq of cursors.keys()) if (seq < first && !held.has(seq)) cursors.delete(seq);
      };
      this.records.set(id, record);
      if (this.records.size > 64) this.records.delete(this.records.keys().next().value);
    } else if (!record.history && history) {
      record.history = history;
      record.header = Object.freeze({ ...record.header, createdAt: history.createdAt });
    }
    return record;
  }

  subject(subject) {
    if (this.loader.closed) throw Error('Session projections are closed');
    const id = typeof subject === 'string' ? subject : subject?.id ?? subject?.header?.id;
    if (typeof id !== 'string' || !id || (!this.context.contexts.has(id) && !this.loader.sessionEvents.has(id))) throw Error('Session projection session unavailable');
    return this.record(id);
  }

  entry(record, entry) {
    return entry && { ...entry, meta: { ...entry.meta, seq: record.external(entry.meta.seq) } };
  }

  builtinValue(subject, key, wire = false) {
    const value = this.builtin(subject, key, wire);
    if (key !== 'turnOutline' || value === undefined) return value;
    return { turns: value.map(({ turn, startSeq, endSeq }) => ({ turn, seq: startSeq, ...(endSeq === undefined ? {} : { endSeq }) })) };
  }

  getState(subject, key) {
    const record = this.subject(subject);
    if (!BUILTINS.has(key)) return this.entry(record, record.view.getState(key));
    const value = this.builtinValue(subject, key);
    return value === undefined ? undefined : { value, meta: { seq: record.external(record.view.seq - 1), registered: true, error: false } };
  }

  snapshot(subject, keys) {
    const record = this.subject(subject);
    const selected = keys === undefined ? undefined : new Set(keys);
    const snapshot = this.registry.getProjections(record.session, selected);
    snapshot.asOfSeq = record.external(snapshot.asOfSeq);
    for (const entry of Object.values(snapshot.meta)) entry.seq = record.external(entry.seq);
    for (const key of selected ?? BUILTINS) if (BUILTINS.has(key)) {
      const value = this.builtinValue(subject, key, true);
      if (value !== undefined) snapshot.values[key] = value;
    }
    // Earlier carriers read snapshot[key]; the canonical wire stays .values.
    for (const [key, value] of Object.entries(snapshot.values)) {
      if (!Object.hasOwn(snapshot, key)) Object.defineProperty(snapshot, key, { value });
    }
    record.trim();
    return snapshot;
  }

  facade(owner) {
    const registry = Object.assign(Object.create(this.registry), { ctx: owner });
    Object.defineProperty(registry, 'summaryKeySet', { get: () => this.registry.summaryKeySet,
      set: value => { this.registry.summaryKeySet = value; } });
    return Object.freeze({
      serviceFor: ctx => {
        if (!this.scopes.has(ctx)) {
          let disposed = false;
          ctx.effect(() => () => { disposed = true; });
          const scoped = { ...owner, logger: ctx.logger,
            fiber: { get uid() { return disposed ? null : ctx.fiber.uid; }, get state() { return disposed ? 0 : 1; },
              assertActive() { if (disposed || ctx.fiber.uid === null) throw Error('Session projection owner is disposed'); } },
            effect: callback => ctx.effect(() => disposal(callback())),
          };
          scoped.sessionData = Object.assign(Object.create(this.data), { ctx: scoped });
          this.scopes.set(ctx, this.facade(scoped));
        }
        return this.scopes.get(ctx);
      },
      register: definition => {
        const key = definition?.key;
        if (typeof key !== 'string' || !key.trim() || key.length > 160 || /[\u0000-\u001f\u007f]/u.test(key) || FORBIDDEN.has(key) || BUILTINS.has(key)) throw Error('Invalid session projection key');
        if (typeof definition.init !== 'function' || typeof definition.apply !== 'function') throw Error('Invalid session projection definition');
        if (definition.wire && (typeof definition.wire.view !== 'function' || typeof definition.wire.viewSchema?.parse !== 'function')) throw Error('Invalid session projection wire view');
        const registered = registry.register({ ...definition,
          apply: (state, event) => definition.apply(state, structuredClone(this.originals.get(event) ?? event)),
        });
        const ready = Promise.resolve(registered).then(handle => ({
          dispose: () => handle.dispose(),
          stateOf: subject => handle.stateOf(this.subject(subject).session),
          readerFor: subject => () => handle.stateOf(this.subject(subject).session),
        }));
        let observed = false;
        ready.catch(error => setImmediate(() => { if (!observed && owner.fiber.uid !== null) owner.logger.error(error); }));
        // Keep the upstream callable-and-awaitable legacy registration face.
        return Object.assign(() => registered(), {
          then: (...args) => { observed = true; return ready.then(...args); },
          catch: (...args) => { observed = true; return ready.catch(...args); },
          finally: (...args) => { observed = true; return ready.finally(...args); },
        });
      },
      stateOf: (subject, key) => {
        if (BUILTINS.has(key)) return this.builtinValue(subject, key);
        return registry.stateOf(this.subject(subject).session, key);
      },
      getProjections: (subject, keys) => this.snapshot(subject, keys),
      snapshot: (subject, keys) => this.snapshot(subject, keys),
      snapshotData: (subject, keys) => this.snapshot(subject, keys),
      summaryKeys: () => {
        const keys = registry.summaryKeys();
        if (this.summarySource !== keys) {
          this.summarySource = keys;
          this.summary = new Set([...BUILTINS, ...keys]);
        }
        return this.summary;
      },
      getProjectionsFromCache: () => undefined,
      onChanged: listener => registry.onChanged((session, key, value, seq) => {
        const record = this.record(session.id);
        listener(record.publicSession ?? this.loader.agent(session.id).session, key, value, record.external(seq));
      }),
      onEventChanged: listener => registry.onEventChanged((session, changes, seq) => {
        const record = this.record(session.id);
        listener(record.publicSession ?? this.loader.agent(session.id).session, changes, record.external(seq));
      }),
    });
  }

  sessionView(id, header = {}) {
    const record = this.record(id, header);
    if (record.publicView && record.publicView.header.cwd === header.cwd) return record.publicView;
    const read = () => this.usage.snapshot(id);
    const range = (from = 0, until = Infinity) => read().filter(event => event.seq >= from && event.seq < until);
    const view = Object.freeze({ id, header: Object.freeze({ ...header, id }),
      // This projection starts empty. Turn indexes survive restart, but no events
      // are seeded from disk; the global delivery sequence is not a seed count.
      firstLiveSeq: 0,
      requestContext: () => this.context.requestContext(id),
      requestHeader: () => this.context.requestHeader(id),
      readonlyView: () => view,
      snapshotEvents: range,
      readEvents: async (from, until) => range(from, until),
      eventAt: seq => read().find(event => event.seq === seq),
      getState: key => this.getState(view, key),
      getStates: keys => {
        const current = this.subject(view);
        const result = current.view.getStates(keys);
        result.asOfSeq = current.external(result.asOfSeq);
        for (const meta of Object.values(result.meta)) meta.seq = current.external(meta.seq);
        const selected = keys === undefined ? BUILTINS : new Set(keys);
        for (const key of selected) if (BUILTINS.has(key)) {
          const entry = this.getState(view, key);
          if (entry) { result.states[key] = entry.value; result.meta[key] = entry.meta; }
        }
        return result;
      },
      get seq() { return (read().at(-1)?.seq ?? -1) + 1; },
      get events() { return read(); },
      get surface() { return { nodes: read().filter(event => event.surfaceOp === 'append').map(event => event.seq) }; },
    });
    record.publicView = view;
    return view;
  }
}
