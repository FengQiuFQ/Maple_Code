// Offline audit preload. This file supplies no engine services or successful I/O responses.
import { registerHooks, syncBuiltinESMExports } from 'node:module';
import childProcess from 'node:child_process';
import nativeNet from 'node:net';
import { STATUS_CODES as nativeStatusCodes } from 'node:http';
const hostUrl = process.env.MAPLE_AUDIT_HOST_URL;
if (!hostUrl) throw Error('Audit controller must select the actual host');
const { PluginLoader } = await import(new URL('./loader.mjs', hostUrl));
const { NativeAdapter } = await import(new URL('./native-adapter.mjs', hostUrl));

const log = process.stderr.write.bind(process.stderr);
const emit = (kind, value) => log(`[market-audit:${kind}] ${JSON.stringify(value)}\n`);
const blocked = (name, boundary) => {
  emit('blocked', name);
  if (boundary) emit('offline-boundary', { kind: boundary, operation: name });
  throw Error(`Audit blocked side effect: ${name}${boundary ? ` [offline audit: ${boundary}]` : ''}`);
};
const deny = (name, boundary) => function () { return blocked(name, boundary); };
const locked = (target, key, value) => Object.defineProperty(target, key, {
  value, configurable: false, writable: false, enumerable: true,
});
const denied = new Set([
  'net', 'tls', 'http', 'https', 'http2', 'dgram', 'dns', 'dns/promises',
  'cluster', 'worker_threads', 'wasi', 'inspector', 'inspector/promises',
  '_http_agent', '_http_client', '_http_common', '_http_incoming', '_http_outgoing', '_http_server',
  '_tls_common', '_tls_wrap', '_stream_wrap',
]);
const offlineImports = process.env.MAPLE_AUDIT_OFFLINE_IMPORTS === '1';
const businessTest = new URL(import.meta.url).search === '?business';
const namespaces = new Map();
const modulePrefix = 'maple-audit:offline/';
const frozenNamespace = (name, entries) => new Proxy(Object.freeze(Object.assign(Object.create(null), entries)), {
  get(target, key) {
    if (Object.hasOwn(target, key)) return target[key];
    return blocked(`${name}.${String(key)}`, 'unsupported-offline-export');
  },
});
// Node may lazily construct pipe-backed Socket instances for its protocol streams.
// Initialize those existing streams before denying any later socket construction.
void process.stdin;
void process.stdout;
if (offlineImports) {
  // The wrappers retain only pure native operations. No native module, socket prototype,
  // agent, resolver, or other network object is exported from these synthetic modules.
  const { isIP, isIPv4, isIPv6, BlockList: NativeBlockList } = nativeNet;
  class BlockList {
    #value = new NativeBlockList();
    static isBlockList(value) {
      return typeof value === 'object' && value !== null && #value in value && NativeBlockList.isBlockList(value.#value);
    }
    addAddress(...args) { return this.#value.addAddress(...args); }
    addRange(...args) { return this.#value.addRange(...args); }
    addSubnet(...args) { return this.#value.addSubnet(...args); }
    check(...args) { return this.#value.check(...args); }
    get rules() { return [...this.#value.rules]; }
    get size() { return blocked('net.BlockList.size', 'unsupported-offline-export'); }
  }
  for (const name of ['addAddresses', 'addCIDR', 'addCIDRs', 'removeAddress', 'removeRange',
    'removeSubnet', 'removeCIDR', 'clear', 'toJSON', 'fromJSON']) {
    locked(BlockList.prototype, name, deny(`net.BlockList.${name}`, 'unsupported-offline-export'));
  }
  Object.setPrototypeOf(BlockList.prototype, null);
  Object.freeze(BlockList.prototype);
  Object.freeze(BlockList);
  const makeNamespace = (name, io, unsupported = [], pure = {}) => frozenNamespace(name, {
    ...pure,
    ...Object.fromEntries(io.map(key => [key, deny(`${name}.${key}`, 'network-io-denied')])),
    ...Object.fromEntries(unsupported.map(key => [key, deny(`${name}.${key}`, 'unsupported-offline-export')])),
  });
  namespaces.set('net', makeNamespace('net', [
    'connect', 'createConnection', 'createServer', 'Server', 'Socket', 'Stream', 'BoundSocket',
    '_createServerHandle', '_TransferredBoundSocket',
  ], ['SocketAddress', '_normalizeArgs', 'getDefaultAutoSelectFamily', 'setDefaultAutoSelectFamily',
    'getDefaultAutoSelectFamilyAttemptTimeout', 'setDefaultAutoSelectFamilyAttemptTimeout'], {
    isIP: value => isIP(value), isIPv4: value => isIPv4(value), isIPv6: value => isIPv6(value), BlockList,
  }));
  namespaces.set('dns/promises', makeNamespace('dns/promises', [
    'lookup', 'lookupService', 'Resolver', 'resolve', 'resolve4', 'resolve6', 'resolveAny', 'resolveCaa',
    'resolveCname', 'resolveMx', 'resolveNaptr', 'resolveNs', 'resolvePtr', 'resolveSoa', 'resolveSrv',
    'resolveTlsa', 'resolveTxt', 'reverse',
  ], ['getDefaultResultOrder', 'setDefaultResultOrder', 'getServers', 'setServers']));
  namespaces.set('http', makeNamespace('http', [
    'Agent', 'ClientRequest', 'IncomingMessage', 'OutgoingMessage', 'Server', 'ServerResponse',
    'createServer', 'get', 'request', '_connectionListener', 'WebSocket',
  ], ['isValidHeaderName', 'isValidHeaderValue',
    'validateHeaderName', 'validateHeaderValue', 'setMaxIdleHTTPParsers', 'setGlobalProxyFromEnv',
    'CloseEvent', 'MessageEvent'], {
    STATUS_CODES: Object.freeze(Object.assign(Object.create(null), nativeStatusCodes)),
  }));
  namespaces.set('https', makeNamespace('https', ['Agent', 'Server', 'createServer', 'get', 'request']));
}
// Access is limited to the same fixed namespaces used by the synthetic ESM sources.
// The preload exports no native network API, even when imported directly.
export function offlineNamespace(name) {
  if (!offlineImports || !namespaces.has(name)) return blocked(`offline namespace ${name}`, 'unsupported-offline-export');
  return namespaces.get(name);
}
// A cached or indirect original net object still cannot connect or listen.
for (const [prototype, method] of [[nativeNet.Socket.prototype, 'connect'], [nativeNet.Server.prototype, 'listen']]) {
  locked(prototype, method, deny(`original net.${method}`, 'network-io-denied'));
}
for (const [name, value] of Object.entries(nativeNet)) {
  if (typeof value === 'function' && !['isIP', 'isIPv4', 'isIPv6', 'BlockList'].includes(name)) {
    locked(nativeNet, name, deny(`original net.${name}`, 'network-io-denied'));
  }
}
locked(childProcess.ChildProcess.prototype, 'spawn', deny('ChildProcess.spawn'));
for (const [name, value] of Object.entries(childProcess)) {
  if (typeof value === 'function') locked(childProcess, name, deny(`child_process.${name}`));
}
const builtin = process.getBuiltinModule?.bind(process);
registerHooks({
  resolve(specifier, context, next) {
    const name = specifier.replace(/^node:/, '');
    if (denied.has(name)) {
      if (offlineImports && namespaces.has(name) && !context.conditions.includes('require')) {
        emit('offline-import', { module: name, boundary: 'restricted ESM namespace; all network I/O denied' });
        return { url: modulePrefix + name, shortCircuit: true };
      }
      return blocked(`import ${specifier}`);
    }
    if (specifier.startsWith(modulePrefix)) return blocked(`import ${specifier}`, 'unsupported-offline-export');
    return next(specifier, context);
  },
  load(url, context, next) {
    if (denied.has(url.replace(/^node:/, ''))) return blocked(`load ${url}`);
    if (url.startsWith(modulePrefix)) {
      const name = url.slice(modulePrefix.length);
      if (!offlineImports || !namespaces.has(name)) return blocked(`load ${url}`, 'unsupported-offline-export');
      const keys = Object.keys(namespaces.get(name));
      return { format: 'module', shortCircuit: true, source:
        `import { offlineNamespace } from ${JSON.stringify(import.meta.url)};\n` +
        `const value = offlineNamespace(${JSON.stringify(name)});\n` +
        keys.map(key => `export const ${key} = value[${JSON.stringify(key)}];`).join('\n') +
        '\nexport default value;\n' };
    }
    return next(url, context);
  },
});
if (builtin) locked(process, 'getBuiltinModule', name => {
  if (denied.has(name.replace(/^node:/, ''))) return blocked(`getBuiltinModule ${name}`);
  return builtin(name);
});
for (const key of ['binding', '_linkedBinding', 'kill', '_kill', '_debugProcess', 'dlopen']) {
  if (key in process) locked(process, key, deny(`process.${key}`));
}
locked(globalThis, 'fetch', deny('fetch', 'network-io-denied'));
locked(globalThis, 'WebSocket', class { constructor() { blocked('WebSocket', 'network-io-denied'); } });
locked(globalThis, 'EventSource', class { constructor() { blocked('EventSource', 'network-io-denied'); } });
syncBuiltinESMExports();

// Only an explicit controller import URL can select business tests. Environment
// variables and package content never release these audit bus overrides.
if (!businessTest) {
  PluginLoader.prototype.tool = async function () { return blocked('host.tool'); };
  PluginLoader.prototype.runCommand = async function () { return blocked('host.command'); };
  NativeAdapter.prototype.invoke = async function () { return blocked('host.invoke'); };
  const start = PluginLoader.prototype.start;
  PluginLoader.prototype.start = async function (...args) {
    try { return await start.apply(this, args); }
    finally {
      emit('registry', {
        services: [...this.services.keys()].sort(),
        entries: this.entries.map(entry => ({ name: entry.options?.name, disabled: entry.disabled === true })),
        events: [...this.events].map(([name, handlers]) => ({ name, handlers: handlers.size })),
        tools: [...this.tools.keys()], commands: [...this.commands.keys()],
      });
    }
  };
}
emit('sandbox', { permission: process.permission?.has('fs.read') === false,
  childProcess: process.permission?.has('child') === false,
  worker: process.permission?.has('worker') === false,
  addons: process.permission?.has('addons') === false,
  network: offlineImports ? 'restricted ESM net,dns/promises,http,https imports; all network I/O denied' : 'deny imports and global clients',
  offlineImports, businessTest, childProcessModule: 'imports allowed; every exported function blocked',
  tools: businessTest ? 'business-test' : 'blocked', commands: businessTest ? 'business-test' : 'blocked',
  invokes: businessTest ? 'business-test' : 'blocked' });
