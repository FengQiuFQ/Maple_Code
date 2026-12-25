import childProcess from 'node:child_process';
import { registerHooks, syncBuiltinESMExports } from 'node:module';
const denied = new Set(['net', 'tls', 'http', 'https', 'http2', 'dgram', 'dns', 'dns/promises',
  'cluster', 'worker_threads', 'wasi', 'inspector', 'inspector/promises']);
const fail = name => { throw Error('Offline plugin test blocked: ' + name); };
const lock = (target, key, value) => Object.defineProperty(target, key, { value, writable: false, configurable: false });
// Match the market audit: a static import is not a launch. Keep all calls
// blocked in addition to the process-level Node permission restriction.
lock(childProcess.ChildProcess.prototype, 'spawn', () => fail('ChildProcess.spawn'));
for (const [key, value] of Object.entries(childProcess)) {
  if (typeof value === 'function') lock(childProcess, key, () => fail('child_process.' + key));
}
syncBuiltinESMExports();
registerHooks({ resolve(name, context, next) {
  if (denied.has(name.replace(/^node:/, ''))) return fail(name);
  return next(name, context);
} });
const builtin = process.getBuiltinModule?.bind(process);
if (builtin) lock(process, 'getBuiltinModule', name => {
  if (denied.has(name.replace(/^node:/, ''))) return fail(name);
  return builtin(name);
});
for (const key of ['binding', '_linkedBinding', 'kill', '_kill', '_debugProcess', 'dlopen'])
  if (key in process) lock(process, key, () => fail(key));
if (new URL(import.meta.url).search === '?model-wire') {
  lock(globalThis, 'fetch', (await import('./plugin_model_wire.fixture.mjs')).modelFetch);
} else {
  lock(globalThis, 'fetch', () => fail('fetch'));
}
for (const key of ['WebSocket', 'EventSource']) lock(globalThis, key, class { constructor() { fail(key); } });
