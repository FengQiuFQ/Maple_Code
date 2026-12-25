// Stdio polling and leases for the upstream micro/overlay capability runtime.
import { createHash } from 'node:crypto';
import { CapabilityRuntime } from './native/capability-runtime.js';

export function createMicro(core, adapter) {
  const snapshots = new Map(), waiters = new Map();
  const conn = { helloed: true, ws: { closed: false }, features: ['micro', 'overlay'], locale: '',
    send(message) {
      if (message.t === 'micro.data') snapshots.set(message.sub, { data: message.data, rev: message.rev, live: true });
      if (message.t === 'micro.end') snapshots.set(message.sub, { data: null, rev: null, live: false, reason: message.reason });
      waiters.get(message.sub)?.();
    } };
  const runtime = new CapabilityRuntime(core, (_status, _code, message) => { throw Error(message); });
  const keyOf = params => {
    const { scope } = adapter.target(params, { micro: ['micro', 'micro'] });
    const caps = adapter.caps(params);
    if (!caps.features.includes('micro')) throw Error('Micro is not negotiated');
    if (params.owner !== undefined && (typeof params.owner !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/.test(params.owner))) throw Error('Invalid micro owner');
    return { scope, locale: caps.locale, key: createHash('sha256').update(JSON.stringify([params.id, scope.key, caps.locale, params.owner ?? ''])).digest('hex').slice(0, 32) };
  };
  return {
    features: ['micro', 'overlay'],
    bind(effects, rec, scope, locale, issues) { return runtime.bind(effects, rec, conn, scope, locale, issues); },
    async request(op, params) {
      if (op === 'capability.event') {
        if (params.event !== 'overlay.closed') throw Error('Unsupported capability event');
        if (typeof params.lease !== 'string' || !Number.isSafeInteger(params.seq) || params.seq < 1) throw Error('Invalid capability event');
        if (params.reason !== undefined && (typeof params.reason !== 'string' || [...params.reason].length > 120)) throw Error('Invalid capability reason');
        const lease = runtime.leases.get(params.lease);
        const accepted = Boolean(lease && runtime.currentLease(lease) && lease.roles.has('overlay') && params.seq > lease.seq);
        runtime.event(conn, params);
        return { accepted };
      }
      const { key, scope, locale } = keyOf(params);
      if (op === 'micro.close') {
        runtime.message(conn, { t: 'micro.unsub', sub: key });
        snapshots.delete(key);
        return {};
      }
      if (op !== 'micro') throw Error('Unknown micro operation');
      const active = conn.microSubs?.get(key);
      if (!active || !active.feed.checkCurrent()) {
        snapshots.delete(key);
        conn.locale = locale;
        runtime.message(conn, { t: 'micro.sub', sub: key, pkg: adapter.pkg, id: params.id, scope: scope.scope });
      }
      if (!snapshots.has(key)) await new Promise(resolve => {
        const timer = setTimeout(() => { waiters.delete(key); resolve(); }, 200);
        waiters.set(key, () => { clearTimeout(timer); waiters.delete(key); resolve(); });
      });
      const value = snapshots.get(key) ?? { data: null, rev: null, live: Boolean(conn.microSubs?.has(key)) };
      if (!value.live) snapshots.delete(key);
      return value;
    },
    dispose() { conn.ws.closed = true; runtime.dispose(); for (const done of waiters.values()) done(); waiters.clear(); snapshots.clear(); },
  };
}
