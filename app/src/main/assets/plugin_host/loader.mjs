import { AsyncLocalStorage } from 'node:async_hooks';
import { createHash, randomUUID } from 'node:crypto';
import { lstat, readFile, realpath, stat } from 'node:fs/promises';
import { join, resolve, relative, isAbsolute } from 'node:path';
import { pathToFileURL } from 'node:url';
import { CORE_SCHEMA, Type, load as loadYaml } from './vendor/js-yaml.mjs';
import { deepFreeze } from './vendor/dsh-util-values.mjs';
import { bounded, checkedJson } from './native-adapter.mjs';
import { isPlainObject } from './native/util.js';
import { SessionHistory } from './session-views.mjs';
import { plainConfig } from './plugin-settings.mjs';

const FORBIDDEN = new Set(['__proto__', 'prototype', 'constructor']);
const noop = () => {};

// JSON Schema is the only configuration format crossing into the app.
export function jsonSchema(input, depth = 0) {
  if (depth > 24) throw Error('Configuration schema exceeds nesting limit');
  const childSchema = value => jsonSchema(value, depth + 1);
  // Schemastery.toJSON() serializes a numeric reference graph, not a JSON Schema.
  const raw = input?.[Symbol.for('schemastery')] ? { ...input } : input?.toJSON ? input.toJSON() : input?.schema ?? input;
  if (!isPlainObject(raw)) return {};
  if (raw.type === 'intersect' || raw.type === 'intersection') {
    const out = { type: 'object', properties: {}, required: [] };
    for (const child of raw.list ?? raw.allOf ?? []) {
      const schema = childSchema(child);
      Object.assign(out.properties, schema.properties ?? {});
      out.required.push(...schema.required ?? []);
    }
    out.required = [...new Set(out.required)];
    return out;
  }
  if (raw.type === 'union' && (raw.list ?? []).every(item => item.type === 'const')) return { enum: raw.list.map(item => item.value) };
  const out = {};
  const type = raw.type === 'const' ? typeof raw.value : raw.type;
  if (['object', 'array', 'string', 'number', 'integer', 'boolean', 'null'].includes(type)) out.type = type;
  const meta = { ...raw, ...raw.meta };
  for (const key of ['description', 'title', 'minimum', 'maximum', 'minLength', 'maxLength', 'pattern', 'format', 'default', 'const']) {
    if (meta[key] !== undefined) out[key] = meta[key];
  }
  if (raw.type === 'const') out.const = raw.value;
  if (Array.isArray(raw.enum)) out.enum = raw.enum;
  if (meta.role === 'secret' || meta.secret === true || meta.sensitive === true || meta.writeOnly === true || meta.format === 'password') {
    out.format = 'password';
    out.writeOnly = true;
    delete out.default;
    delete out.const;
    delete out.enum;
  }
  const properties = raw.properties ?? raw.dict;
  if (isPlainObject(properties)) {
    out.type = 'object';
    out.properties = Object.fromEntries(Object.entries(properties).filter(([name]) => !FORBIDDEN.has(name)).map(([name, value]) => [name, childSchema(value)]));
    out.required = [...new Set([...(Array.isArray(raw.required) ? raw.required : []), ...Object.entries(properties).filter(([, value]) => value?.required === true || value?.meta?.required === true).map(([name]) => name)])];
  }
  if (raw.type === 'dict') {
    out.type = 'object';
    out.additionalProperties = childSchema(raw.inner);
  } else if (raw.items ?? raw.inner) out.items = childSchema(raw.items ?? raw.inner);
  // Collections are edited as JSON. Do not expose nested secrets in that text field.
  const privateField = spec => spec?.writeOnly || Object.values(spec?.properties ?? {}).some(privateField);
  if (privateField(out.items) || privateField(out.additionalProperties)) {
    out.writeOnly = true;
    out.format = 'password';
    delete out.default;
  }
  for (const key of ['oneOf', 'anyOf', 'allOf']) if (Array.isArray(raw[key])) out[key] = raw[key].map(childSchema);
  if (raw.additionalProperties !== undefined) out.additionalProperties = typeof raw.additionalProperties === 'boolean' ? raw.additionalProperties : childSchema(raw.additionalProperties);
  return out;
}

export function applyDefaults(schema, value = {}) {
  if (schema.type !== 'object' || !schema.properties) return value === undefined ? schema.default : value;
  const out = { ...value };
  for (const [key, child] of Object.entries(schema.properties)) {
    if (FORBIDDEN.has(key)) continue;
    if (child.type === 'object') out[key] = applyDefaults(child, out[key] ?? {});
    else if (out[key] === undefined && child.default !== undefined) out[key] = structuredClone(child.default);
  }
  return out;
}

export function publicConfig(schema, value) {
  const out = {};
  for (const [key, child] of Object.entries(schema.properties ?? {})) {
    if (child.writeOnly || child.format === 'password' || FORBIDDEN.has(key)) continue;
    if (value?.[key] === undefined) continue;
    out[key] = child.type === 'object' ? publicConfig(child, value[key]) : value[key];
  }
  return out;
}

// The market uses !!js for a few host constants. Decode those exact scalars
// as data; never evaluate plugin expressions or read ambient environment keys.
export function parsePatch(text, home) {
  const constant = new Type('tag:yaml.org,2002:js', {
    kind: 'scalar',
    construct(value) {
      if (value === "process.platform === 'win32'") return process.platform === 'win32';
      if (value === "process.platform !== 'win32'") return process.platform !== 'win32';
      if (value === 'process.execPath') return process.execPath;
      const child = /^dshHomePath\('([a-z0-9][a-z0-9_-]{0,127})'\)$/u.exec(value);
      if (child && home) return join(home, child[1]);
      throw Error('Unsupported YAML patch expression');
    },
  });
  return loadYaml(text, {
    schema: CORE_SCHEMA.extend([constant]), maxDepth: 32,
    listener(event, state) {
      if (event !== 'close') return;
      if (state.anchor != null || (state.kind === 'mapping' && Object.keys(state.result).some(key => FORBIDDEN.has(key) || key === '<<'))) {
        throw Error('Unsupported YAML patch syntax');
      }
    },
  });
}

function exportPath(value) {
  if (typeof value === 'string') return value;
  if (Array.isArray(value)) return value.map(exportPath).find(Boolean);
  if (!isPlainObject(value)) return undefined;
  return exportPath(value.node ?? value.import ?? value.default ?? value.require);
}

// Digests pin the original direct dependency map and ordered [id, name] rows.
// Keep the full member list in archive evidence, rather than a second registry.
const FIXED_BUNDLES = {
  'dsh-finops-suite': ['0.2.8', '8c694bf9410bd0ae4635051400a27be68cd9b453442fd436052dae7c280fb782', 'aea53800b6e9bb2865e64b64a9dfe0358689b0a63ee7dbf94d3a49e7e198d8c4'],
  'dsh-contract-suite': ['0.1.13', 'ed2d3f3c287737b66e80d8f95ee3b1902a9c3bb4ccdc377e4575b74ae0b52fcf', '04d3b1608af03cc54597a9b96a9f6efc6fb77deae08ac468c44cfeca83e7879d'],
  'dsh-check-pack': ['0.2.18', '941148d68db6c5063b94eb1c7e17e29cbb30b00dedaeb5af1f7f908374b882f3', 'bf9483c1ea81219da70cb4537d79a5c2a4e86c6a521468683b81d6a36b913901'],
};
const bundleDigest = value => createHash('sha256').update(JSON.stringify(value)).digest('hex');

async function bundlePath(root, local) {
  const rootInfo = await lstat(root);
  if (rootInfo.isSymbolicLink() || !rootInfo.isDirectory() || relative(root, await realpath(root))) throw Error('Bundle root must be a real private directory');
  const parts = local.split('/');
  if (isAbsolute(local) || parts.some(part => !part || part === '.' || part === '..' || part.includes('\\'))) throw Error('Invalid private bundle path');
  let file = root;
  for (const [index, part] of parts.entries()) {
    file = join(file, part);
    const info = await lstat(file);
    const rel = relative(root, await realpath(file));
    if (info.isSymbolicLink() || !rel || rel.startsWith('..') || isAbsolute(rel) ||
        (index === parts.length - 1 ? !info.isFile() : !info.isDirectory())) throw Error('Bundle path must stay inside its real private package');
  }
  return file;
}

async function bundleText(root, local) {
  const file = await bundlePath(root, local);
  if ((await stat(file)).size > 128 * 1024) throw Error('Bundle metadata exceeds limit');
  const raw = await readFile(file);
  if (raw.length > 128 * 1024) throw Error('Bundle metadata exceeds limit');
  return raw.toString('utf8');
}

function bundleRows(operations) {
  if (!Array.isArray(operations) || operations.length !== 1 || !isPlainObject(operations[0]) ||
      Object.keys(operations[0]).length !== 1 || !Array.isArray(operations[0].insert)) throw Error('Fixed bundle requires one insert sequence');
  const rows = operations[0].insert;
  if (rows.some(row => !isPlainObject(row) || Object.keys(row).length !== 2 ||
      typeof row.id !== 'string' || typeof row.name !== 'string')) throw Error('Fixed bundle rows require only id and name');
  return rows;
}

export class PluginLoader {
  constructor(dir, manifest, report, Fiber) {
    this.Fiber = Fiber;
    this.dir = dir;
    this.manifest = manifest;
    this.report = report;
    this.disposers = [];
    this.events = new Map();
    this.sessionEvents = new Map();
    this.tools = new Map();
    this.toolGuards = new Set();
    this.execution = new AsyncLocalStorage();
    this.initiators = new AsyncLocalStorage();
    this.commands = new Map();
    this.entries = [];
    this.services = new Map();
    // Optional readers must not satisfy an engine plugin's required mutable services.
    this.readViews = new Map();
    this.schemas = [];
    this.config = {};
    this.closed = false;
    this.serial = 0;
    this.services.set('loader', { entries: () => this.entries });
  }

  own(dispose) {
    if (typeof dispose !== 'function') return noop;
    let active = true;
    const off = () => { if (active) { active = false; return dispose(); } };
    this.disposers.push(off);
    return off;
  }

  logger(prefix = this.manifest.name) {
    const fn = name => this.logger(`${prefix}:${name}`);
    for (const level of ['debug', 'info', 'warn', 'error', 'success']) fn[level] = (...args) => console.error(`[${prefix}]`, ...args);
    return fn;
  }

  context(entry, track, scope) {
    const loader = this;
    let effects;
    const own = callback => {
      const off = loader.own(callback);
      if (scope?.disposed) off();
      else scope?.effects.push(off);
      return off;
    };
    const ctx = {
      baseUrl: entry.packageUrl ?? pathToFileURL(join(this.dir, 'package.json')).href,
      fiber: {
        entry, dispose: scope?.dispose ?? (() => loader.close()),
        get uid() { return loader.closed || scope?.disposed || entry.disabled ? null : entry.fiber.uid; },
        assertActive() {
          if (this.uid === null) throw Object.assign(Error('cannot create effect on inactive context'), { code: 'INACTIVE_EFFECT' });
        },
      },
      reflect: {
        provide(name, value, check) {
          if (loader.services.has(name)) throw Error(`Service already registered: ${name}`);
          if (check) throw Error('Service availability predicates are not supported');
          return ctx.provide(name, value);
        },
      },
      logger: this.logger(),
      get(name) {
        const service = loader.services.get(name) ?? loader.readViews.get(name);
        if (typeof service?.serviceFor === 'function') return service.serviceFor(ctx);
        if (service === undefined) loader.report(`Unsupported host service: ${name}`);
        return name === 'dshGo' && service ? Object.assign(Object.create(service), { ctx }) : service;
      },
      set(name, value) { loader.services.set(name, value); return own(() => { if (loader.services.get(name) === value) loader.services.delete(name); }); },
      provide(name, value) { return ctx.set(name, value); },
      inject(keys, callback) {
        const required = Array.isArray(keys) ? keys : keys?.required ?? [];
        const missing = required.filter(key => !loader.services.has(key));
        if (missing.length) { loader.report(`Unsupported injected services: ${missing.join(', ')}`); return noop; }
        const result = callback(ctx);
        if (result?.then) track(Promise.resolve(result).then(value => own(value)));
        else own(result);
        return noop;
      },
      effect(callback, label) {
        ctx.fiber.assertActive();
        const result = callback.call(ctx.fiber);
        if (typeof result === 'function' || (!result?.next && !result?.then)) return own(result);
        // A yielded disposer is not a return value. Use the locked Cordis
        // runner for iterator setup, rollback and reverse-order teardown.
        if (!loader.Fiber) throw Error('Iterator and async effects require the Cordis runtime');
        effects ??= new loader.Fiber(ctx, {}, {}, null);
        const off = effects.effect(() => result, label);
        own(off);
        track(Promise.resolve(off));
        return off;
      },
      on(name, callback, options) {
        if (name === 'dispose') return own(callback);
        if (name === 'loader/volatile-update' && loader.settings) return own(loader.settings.onVolatile(ctx, callback));
        const handlers = loader.events.get(name) ?? new Set();
        loader.events.set(name, handlers);
        if (options?.prepend && handlers.size) {
          const rest = [...handlers];
          handlers.clear();
          handlers.add(callback);
          for (const handler of rest) handlers.add(handler);
        } else handlers.add(callback);
        return own(() => handlers.delete(callback));
      },
      once(name, callback) { const off = ctx.on(name, (...args) => { off(); return callback(...args); }); return off; },
      async emit(name, ...args) { return loader.emit(name, ...args); },
      async parallel(name, ...args) { return loader.emit(name, ...args); },
      async serial(name, ...args) {
        for (const callback of [...loader.events.get(name) ?? []]) { const value = await callback(...args); if (value !== undefined) return value; }
      },
      setInterval(callback, ms) { const timer = setInterval(() => Promise.resolve().then(callback).catch(error => loader.report(error.message)), ms); timer.unref(); return own(() => clearInterval(timer)); },
      setTimeout(callback, ms) { const timer = setTimeout(() => Promise.resolve().then(callback).catch(error => loader.report(error.message)), ms); timer.unref(); return own(() => clearTimeout(timer)); },
      command(name, description, options) { return loader.command(name, description, options); },
      plugin(plugin, config = {}) {
        const child = { effects: [], disposed: false };
        child.dispose = own(async () => {
          child.disposed = true;
          for (const off of child.effects.reverse()) await off();
        });
        const task = track(loader.apply(plugin, entry, config, child));
        return {
          dispose: child.dispose,
          then: (resolve, reject) => track(task.then(resolve, reject)),
        };
      },
    };
    for (const key of [...this.services.keys(), ...this.readViews.keys()]) {
      if (!Object.hasOwn(ctx, key)) Object.defineProperty(ctx, key, { get: () => ctx.get(key), configurable: true });
    }
    return ctx;
  }

  command(spec, description = '', options = {}) {
    const raw = typeof spec === 'string' ? { ...options, name: spec.split(/\s/)[0], signature: spec, description } : spec;
    if (!raw || typeof raw.name !== 'string' || !/^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$/.test(raw.name)) throw Error('Invalid plugin command name');
    if (this.commands.has(raw.name)) throw Error(`Duplicate plugin command: ${raw.name}`);
    const def = { ...raw, execute: raw.execute ?? raw.action ?? raw.handler };
    this.commands.set(def.name, def);
    const dispose = this.own(() => { if (this.commands.get(def.name) === def) this.commands.delete(def.name); });
    const chain = {
      action: fn => { def.execute = fn; def.argvStyle = true; return chain; },
      option: () => { this.report(`Command options are passed as raw arguments: ${def.name}`); return chain; },
      alias: alias => { if (this.commands.has(alias)) throw Error(`Duplicate command alias: ${alias}`); this.commands.set(alias, def); this.own(() => this.commands.delete(alias)); return chain; },
      dispose,
    };
    return chain;
  }

  registerTool(first, second) {
    const def = typeof first === 'string' ? { ...second, name: first } : first;
    if (!isPlainObject(def) || typeof def.name !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/.test(def.name) || typeof (def.execute ?? def.handler) !== 'function') throw Error('Invalid plugin tool definition');
    if (this.tools.has(def.name)) throw Error(`Duplicate plugin tool: ${def.name}`);
    if (def.host && def.host !== 'independent') {
      this.report(`Tool ${def.name} requires unsupported execution host ${def.host}`);
      return noop;
    }
    this.tools.set(def.name, def);
    return this.own(() => this.tools.delete(def.name));
  }

  toolSchemas() {
    return [...this.tools.values()].map(def => {
      const input = def.parameters ?? def.inputSchema ?? { type: 'object', properties: {} };
      const parameters = jsonSchema(input.type === 'object' || input.properties ? input : { type: 'object', properties: input });
      return { type: 'function', function: { name: def.name, description: def.description ?? '', parameters } };
    });
  }

  registerGuard(callback) {
    if (typeof callback !== 'function') throw Error('Tool guard must be a function');
    // The same callback may be registered by separate effects.
    const record = { callback };
    this.toolGuards.add(record);
    return () => this.toolGuards.delete(record);
  }

  checkGuards(exec) {
    const guards = [...this.toolGuards];
    for (const { callback } of guards) {
      exec.signal?.throwIfAborted();
      const result = callback(exec);
      if (result === undefined) continue;
      if (typeof result?.then === 'function') {
        Promise.resolve(result).catch(noop);
        throw Error('Tool guards must be synchronous');
      }
      const denial = typeof result === 'string' ? { reason: result } : result;
      if (!isPlainObject(denial) || typeof denial.reason !== 'string' || !denial.reason.trim() ||
          (denial.info !== undefined && !isPlainObject(denial.info))) throw Error('Invalid tool guard decision');
      return checkedJson({ reason: denial.reason, ...(denial.info === undefined ? {} : { info: denial.info }) }, 8192, 'Tool guard denial');
    }
    if (this.toolGuards.size !== guards.length || guards.some(guard => !this.toolGuards.has(guard))) {
      throw Error('Tool guard registration changed');
    }
  }

  guardDecision(params, signal, definition, agent = this.agent(params.sessionId)) {
    signal?.throwIfAborted();
    if (params.expectedGuardCount !== undefined && params.expectedGuardCount !== this.toolGuards.size) {
      throw Error('Tool guard registration changed');
    }
    if (typeof params.name !== 'string' || !/^[A-Za-z0-9_-]{1,64}$/.test(params.name)) throw Error('Invalid guarded tool name');
    const args = checkedJson(params.arguments ?? {}, 128 * 1024, 'Guarded tool arguments');
    if (!isPlainObject(args)) throw Error('Guarded tool arguments must be an object');
    const denial = this.checkGuards(Object.freeze({
      name: params.name, callId: params.callId, rootCallId: params.rootCallId ?? params.callId,
      arguments: deepFreeze(args), agent, definition, signal, parent: this.execution.getStore(),
    }));
    signal?.throwIfAborted();
    return denial ? { denied: true, ...denial } : { denied: false };
  }

  waterfall(name, ...args) {
    const last = args.pop();
    const handlers = [...this.events.get(name) ?? []];
    const run = index => {
      args[0].signal?.throwIfAborted();
      if (index === handlers.length) return last();
      let called = false;
      return handlers[index](...args, () => {
        if (called) throw Error(name + ' continuation was already consumed');
        called = true;
        return run(index + 1);
      });
    };
    return run(0);
  }

  async tool(params, signal, sessionDirectory) {
    const def = this.tools.get(params.name);
    if (!def) throw Error(`No registered tool: ${params.name}`);
    const args = checkedJson(params.arguments ?? {}, 128 * 1024, 'Tool arguments');
    if (!isPlainObject(args)) throw Error('Tool arguments must be an object');
    const typed = def.output?.schema !== undefined;
    if (typed) deepFreeze(args);
    const parent = this.execution.getStore();
    const sessionId = params.sessionId ?? parent?.sessionId;
    const agent = parent && sessionId === parent.sessionId ? parent.agent : this.agent(sessionId);
    const rootCallId = parent?.rootCallId ?? params.rootCallId ?? params.callId;
    const exec = { name: params.name, arguments: args, definition: def, parent, rootCallId, callId: params.callId,
      sessionId, agent, logger: this.logger(), tools: this.toolService, token: {}, signal };
    if (sessionDirectory !== undefined) exec.sessionDirectory = sessionDirectory;
    if (this.events.get('tools/pre-execute')?.size) {
      const gate = await bounded(s => this.waterfall('tools/pre-execute', { ...exec, signal: s },
        () => ({ kind: 'allow' })), signal, 5000);
      if (gate?.kind !== 'allow') {
        // An unresolved ask must not become a silent approval of a nested call.
        const reason = String(gate?.reason || (gate?.kind === 'ask' ? 'Tool approval required' : 'Tool execution denied'));
        return { isError: true, text: 'Error: ' + reason, error: { message: reason } };
      }
    }
    if (this.toolGuards.size) {
      const decision = this.guardDecision({ ...params, rootCallId, arguments: args }, signal, def, agent);
      if (decision.denied) {
        const { reason, info } = decision;
        return { isError: true, text: 'Error: ' + reason, error: { message: reason, ...(info && { info }) } };
      }
    }
    const value = await bounded(s => {
      const current = { ...exec, signal: s };
      return this.execution.run(current, () => (def.execute ?? def.handler)(args, current));
    }, signal, Math.min(Math.max(Number(def.timeoutMs) || 30000, 100), 120000));
    signal?.throwIfAborted();
    let content, meta, pipeline, projected, isError = false;
    if (typed || this.events.get('tools/post-execute')?.size) {
      const { ToolExecutionPipeline } = await import('./vendor/dsh-tools-pipeline.mjs');
      pipeline = new ToolExecutionPipeline({
        tools: this.toolService,
        waterfall: (_carrier, name, ...args) => this.waterfall(name, ...args),
      }, this.tools);
    }
    if (typed) {
      // Use the pinned registry's output stage, not a second dispatch. Only its
      // projections cross stdio; fields on the execution-local value are private.
      projected = pipeline.createSuccessResult(exec, def, value);
      content = projected.content;
      if (isPlainObject(projected.meta)) meta = projected.meta;
    } else {
      content = def.output?.render ? await def.output.render(args, value) : value;
      meta = def.output?.presentationMeta ? await def.output.presentationMeta(args, value) : value?.presentationMeta;
      isError = value?.isError === true;
      if (isPlainObject(content) && Array.isArray(content.content)) { isError ||= content.isError === true; meta ??= content.presentationMeta ?? content._meta; content = content.content; }
    }
    if (this.events.get('tools/post-execute')?.size || this.events.get('tools/result')?.size) {
      const blocks = Array.isArray(content) ? content : [{ type: 'text', text: typeof content === 'string' ? content : JSON.stringify(content ?? null) }];
      let result = projected ?? { content: blocks, isError, meta, ...(isError && { error: value?.error ?? {} }) };
      if (this.events.get('tools/post-execute')?.size) {
        result = await bounded(s => pipeline.postExecute({ ...exec, signal: s }, result), signal, 5000);
        content = result.content;
        isError = result.isError === true;
        meta = isPlainObject(result.meta) ? result.meta : undefined;
      }
      if (this.events.get('tools/result')?.size) void this.emit('tools/result', Object.freeze(exec), deepFreeze(structuredClone(result)));
    }
    if (meta !== undefined) meta = checkedJson(meta, 8192, 'Tool presentation metadata');
    const text = typeof content === 'string' ? content : Array.isArray(content) ? content.map(item => item?.type === 'text' ? item.text : JSON.stringify(item)).join('\n') : JSON.stringify(content ?? null);
    if (Buffer.byteLength(text) > 512 * 1024) throw Error('Tool result exceeds limit');
    return { text, ...(meta ? { meta } : {}), ...(isError ? { isError } : {}) };
  }

  // A prompt or command has an initiating agent, but isn't a parent tool call.
  // Don't let detached work retain the initiating session after the request.
  async withInitiator(sessionId, signal, operation) {
    const frame = { agent: this.agent(sessionId), signal };
    try { return await this.initiators.run(frame, operation); }
    finally { frame.agent = undefined; }
  }

  agent(sessionId) {
    if (!sessionId) return undefined;
    if (this.projectAgent) return this.projectAgent(sessionId);
    const cwd = this.services.get('workingDirectory')?.get({ id: sessionId });
    return { session: { id: sessionId, header: { cwd } } };
  }

  async runCommand(params, signal) {
    const def = this.commands.get(params.name);
    if (!def || typeof def.execute !== 'function') throw Error(`No registered command handler: ${params.name}`);
    const args = params.args ?? '';
    const exec = { sessionId: params.sessionId, agent: this.agent(params.sessionId), signal, options: isPlainObject(args) ? args : {}, command: def.name };
    const value = await bounded(s => {
      if (def.argvStyle) {
        const words = Array.isArray(args) ? args : typeof args === 'string' ? args.split(/\s+/).filter(Boolean) : [args];
        return def.execute({ ...exec, signal: s }, ...words);
      }
      if (def.execute === def.handler) {
        // DSH commands.register uses one CommandInvocation, not (args, execution).
        const rawInput = Array.isArray(args) ? args.join(' ') : typeof args === 'string' ? args : typeof args.rawInput === 'string' ? args.rawInput : '';
        return def.handler({ ...exec, commandId: randomUUID(), session: exec.agent?.session, rawInput, attachments: [], signal: s });
      }
      return def.execute(args, { ...exec, signal: s });
    }, signal, 30000);
    signal?.throwIfAborted();
    if (this.manifest.name === 'dsh-compact-manager' && this.manifest.version === '1.0.6' &&
        params.name === 'compact-manager' && value?.command === 'compact') {
      return { effects: [{ type: 'command', name: 'compact' }] };
    }
    if (typeof value === 'string') return { text: value };
    if (value === undefined || value === null || (value.kind === 'success' && value.text === undefined)) return { text: '' };
    if (value.kind === 'error' && typeof value.text === 'string') throw Error(value.text);
    return { text: typeof value.text === 'string' ? value.text : JSON.stringify(value) };
  }

  async emit(name, ...args) {
    const results = await Promise.allSettled([...this.events.get(name) ?? []].map(callback => Promise.resolve().then(() => callback(...args))));
    for (const result of results) if (result.status === 'rejected') this.report(`Event ${name}: ${result.reason?.message ?? result.reason}`);
  }

  snapshotEvents(id) {
    return structuredClone(this.sessionEvents.get(id)?.events ?? []);
  }

  async sessionEvent(id, type, data, turn, time = Date.now()) {
    if (!id) return;
    this.sequence = this.nextSequence ? this.nextSequence() : (this.sequence ?? 0) + 1;
    const event = { type, data, time, seq: this.sequence, turn };
    if (type === 'assistant/message' || type === 'tool/result') event.surfaceOp = 'append';
    const history = this.sessionEvents.get(id) ?? new SessionHistory(time);
    history.push(event);
    this.sessionEvents.delete(id);
    this.sessionEvents.set(id, history);
    if (this.sessionEvents.size > 64) this.sessionEvents.delete(this.sessionEvents.keys().next().value);
    const session = this.agent(id).session;
    await this.dispatchProjectionEvent?.(session, event);
    await this.emit('session/event', session, event);
  }

  async observeUsage(options, usage) {
    const handlers = [...this.events.get('llm/stream') ?? []];
    const source = async function* () { yield { type: 'usage', usage: structuredClone(usage) }; };
    const next = index => {
      if (index === handlers.length) return source();
      let called = false;
      return handlers[index](structuredClone(options), () => {
        if (called) throw Error('llm/stream continuation was already consumed');
        called = true;
        return next(index + 1);
      });
    };
    const stream = await next(0);
    if (!stream || typeof stream[Symbol.asyncIterator] !== 'function' && typeof stream[Symbol.iterator] !== 'function') throw Error('llm/stream must return a stream');
    // Usage middleware observes the real provider result. Nothing returned by a
    // plugin becomes a model response, tool result, or executable effect.
    for await (const _chunk of stream) {}
  }

  async entryPath(name) {
    if (name === this.manifest.name || name.startsWith(this.manifest.name + '/')) {
      const subpath = name === this.manifest.name ? '.' : '.' + name.slice(this.manifest.name.length);
      const exports = this.manifest.exports;
      const exported = exports && (typeof exports === 'string' || !Object.keys(exports).some(key => key.startsWith('.')) ? subpath === '.' ? exports : undefined : exports[subpath]);
      const entry = exportPath(exported) ?? (subpath === '.' ? this.manifest.main ?? './index.js' : subpath);
      let file;
      try { file = await realpath(resolve(this.dir, entry)); }
      catch (error) {
        if (error.code !== 'ENOENT' || subpath !== '.' || this.manifest.main || exported || !this.manifest.dshGo) throw error;
        // Manifest-only packages still own static views/effects, without
        // inventing an executable entry or registering dynamic handlers.
        return join(this.dir, 'package.json');
      }
      const rel = relative(this.dir, file);
      if (!rel || rel.startsWith('..') || isAbsolute(rel) || !(await stat(file)).isFile()) throw Error('Plugin entry leaves package directory');
      return file;
    }
    throw Error(`Patch requires another package: ${name}`);
  }

  async bundleMember(root, mount, version, main, home) {
    const local = `node_modules/${mount.name}`;
    const manifest = JSON.parse(await bundleText(root, `${local}/package.json`));
    const entry = './' + main.replace(/^\.\//u, '');
    const types = main.endsWith('.mjs') ? './lib/index.d.mts' : './lib/plugin/index.d.ts';
    const exported = manifest.exports?.['.'];
    if (manifest.name !== mount.name || manifest.version !== version || manifest.type !== 'module' ||
        manifest.main !== main || !isPlainObject(exported) || Object.keys(exported).length !== 2 ||
        exported.default !== entry || exported.types !== types || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') throw Error('Fixed bundle member identity or entry changed');
    const rows = bundleRows(parsePatch(await bundleText(root, `${local}/cordis.patch.yml`), home));
    if (rows.length !== 1 || rows[0].id !== mount.name || rows[0].name !== mount.name) throw Error('Fixed bundle member must mount only itself');
    return { path: await bundlePath(root, `${local}/${entry.slice(2)}`),
      packageUrl: pathToFileURL(join(root, local, 'package.json')).href, version };
  }

  async fixedBundle(home) {
    if (!Object.hasOwn(FIXED_BUNDLES, this.manifest.name)) return;
    const [version, dependencies, sequence] = FIXED_BUNDLES[this.manifest.name];
    if (this.manifest.version !== version) return;
    const root = resolve(this.dir);
    const disk = JSON.parse(await bundleText(root, 'package.json'));
    for (const manifest of [this.manifest, disk]) {
      if (manifest.name !== this.manifest.name || manifest.version !== version || manifest.type !== 'module' ||
          manifest.main !== undefined || manifest.exports !== undefined || manifest.dsh?.bundle?.patch !== './cordis.patch.yml' ||
          !isPlainObject(manifest.dependencies) || bundleDigest(Object.keys(manifest.dependencies).sort().map(name => [name, manifest.dependencies[name]])) !== dependencies) throw Error('Fixed bundle identity or dependencies changed');
    }
    const mounts = bundleRows(parsePatch(await bundleText(root, 'cordis.patch.yml'), home));
    if (bundleDigest(mounts.map(row => [row.id, row.name])) !== sequence ||
        mounts.length !== Object.keys(disk.dependencies).length || new Set(mounts.map(row => row.name)).size !== mounts.length ||
        mounts.some(row => !Object.hasOwn(disk.dependencies, row.name))) throw Error('Fixed bundle mount sequence changed');
    const main = this.manifest.name === 'dsh-check-pack' ? 'lib/index.mjs' : './lib/plugin/index.js';
    const members = new Map();
    // Finish the whole closure before importing the first member.
    for (const mount of mounts) members.set(mount.name, await this.bundleMember(root, mount, disk.dependencies[mount.name], main, home));
    return { root, mounts, members, main };
  }

  async apply(module, entry, config, scope, overrides) {
    const plugin = module.default ?? module;
    const required = plugin.inject ?? module.inject ?? [];
    const keys = Array.isArray(required) ? required : required.required ?? [];
    const missing = keys.filter(key => !this.services.has(key));
    // Hybrid packages may explicitly guard their web half after registering native callbacks.
    // No HTTP server is synthesized. Only actual registrations can make this entry usable.
    const nativeOnly = this.manifest.dshGo?.contributes && missing.length === 1 && missing[0] === 'webServer';
    if (nativeOnly) this.report('Unsupported injected services: webServer');
    else if (missing.length) { this.report(`Unsupported plugin services: ${missing.join(', ')}`); entry.disabled = true; return; }
    let rawSchema = plugin.Config ?? module.Config ?? plugin.Schema ?? module.Schema;
    // Qwen reads these fields directly but ships no Config export. The API key
    // must follow the same write-only path as Schemastery secrets.
    if (!rawSchema && entry.options?.name === 'dsh-qwen-websearch-fallback' && this.manifest.version === '0.1.2') {
      rawSchema = { type: 'object', properties: {
        apiKey: { type: 'string', writeOnly: true }, deepseekSearchApiKey: { type: 'string', writeOnly: true },
        baseURL: { type: 'string' },
        model: { type: 'string' }, effort: { type: 'string' },
        maxToolCalls: { type: 'integer', minimum: 1 }, systemPrompt: { type: 'string' },
        fallbackProvider: { type: 'string' },
      } };
    }
    const schema = jsonSchema(rawSchema);
    if (!scope && schema.type === 'object') this.schemas.push(schema);
    // A child must never wait on its own mount while draining its parent’s queue.
    let pending = [];
    const track = task => {
      if (pending) {
        pending.push(task);
        task.catch(noop); // Observed by the drain even when the caller ignores the fiber.
      } else task.catch(error => this.report(error.message));
      return task;
    };
    const ctx = this.context(entry, track, scope);
    if (!scope) entry.fiber.ctx = ctx;
    if (!this.settings || !rawSchema?.[Symbol.for('schemastery')]) config = applyDefaults(schema, config);
    if (this.settings) {
      try {
        config = await this.settings.prepare(ctx, rawSchema, config, { register: !scope, overrides });
      } catch (error) {
        if (scope || !error?.[Symbol.for('ValidationError')] || !Object.keys(schema.properties ?? {}).length) throw error;
        // Keep the existing configuration form reachable without starting an
        // invalid entry or copying rejected values into logs and diagnostics.
        entry.disabled = true;
        const path = error.options?.path?.filter(part => typeof part === 'string' || typeof part === 'number').join('.');
        this.report('Invalid plugin configuration' + (path ? ': ' + path : ''));
        this.config = { ...this.config, ...config };
        return;
      }
    }
    if (!scope) this.config = { ...this.config, ...plainConfig(config) };
    this.contexts ??= [];
    this.contexts.push(ctx);
    const apply = typeof plugin === 'function' ? plugin : plugin.apply ?? module.apply;
    if (typeof apply !== 'function') { this.report(`Entry has no plugin apply function: ${entry.options.name}`); return; }
    if (/^class\b/u.test(Function.prototype.toString.call(apply))) {
      const instance = new apply(ctx, config);
      for (const hook of instance[Symbol.for('cordis.initHooks')] ?? []) hook();
      await instance[Symbol.for('cordis.init')]?.();
    } else await apply(ctx, config);
    while (pending.length) await Promise.all(pending.splice(0));
    // Some packages register surfaces in apply but restore their timers and data in activate.
    const lifecycle = typeof plugin.activate === 'function' ? plugin : module;
    if (typeof lifecycle.activate === 'function' && lifecycle.activate !== apply) {
      if (typeof lifecycle.deactivate === 'function') this.own(() => lifecycle.deactivate(ctx));
      await lifecycle.activate(ctx, config);
      while (pending.length) await Promise.all(pending.splice(0));
    }
    pending = null;
    return ctx;
  }

  async mountRuntime(id, Runtime, config) {
    const entry = { options: { name: '@deepseek-ai/dsh-' + id, id }, fiber: { uid: ++this.serial } };
    const ctx = this.context(entry, task => task.catch(error => this.report(error.message)));
    const runtime = new Runtime(ctx, config && await this.settings.prepare(ctx, Runtime.Config, config));
    const events = { dispatch: (_mode, [name]) => [...this.events.get(name) ?? []] };
    const waterfall = (_carrier, name, ...args) => this.waterfall(name, ...args);
    // Scoped services register disposers with the plugin that owns the route.
    runtime.serviceFor = owner => Object.assign(Object.create(runtime), {
      ctx: Object.assign(Object.create(owner), { events, waterfall }),
    });
    return ctx.get(id);
  }

  async start(config = {}, home, webRuntime) {
    const scopedTools = new WeakMap();
    this.toolService = {
      register: (first, second) => this.registerTool(first, second),
      get: name => this.tools.get(name),
      list: () => [...this.tools.values()],
      call: (name, args, exec = {}) => this.tool({ ...exec, name, arguments: args }, exec.signal ?? this.execution.getStore()?.signal),
      checkGuards: exec => this.checkGuards(exec),
    };
    this.services.set('tools', {
      ...this.toolService,
      serviceFor: ctx => {
        if (!scopedTools.has(ctx)) scopedTools.set(ctx, {
          ...this.toolService,
          guard: callback => ctx.effect(() => this.registerGuard(callback), 'tools.guard()'),
        });
        return scopedTools.get(ctx);
      },
    });
    this.services.set('commands', {
      register: (...args) => {
        const chain = this.command(...args);
        return typeof args[0]?.handler === 'function' ? chain.dispose : chain;
      },
      command: (...args) => this.command(...args),
      get: name => this.commands.get(name), list: () => [...this.commands.values()],
      execute: (name, args, exec = {}) => this.runCommand({ name, args, ...exec }, exec.signal),
    });
    const bundle = await this.fixedBundle(home);
    let webConfig = {};
    let mounts = bundle?.mounts ?? [];
    const disabled = [];
    let patches = bundle ? [] : this.manifest.dsh?.bundle?.patch;
    if (typeof patches === 'string') patches = [patches];
    if (patches !== undefined && !Array.isArray(patches)) throw Error('Invalid bundle patch declaration');
    for (const patch of patches ?? []) {
      if (typeof patch !== 'string') throw Error('Bundle patch path must be a string');
      const path = await realpath(resolve(this.dir, patch));
      const rel = relative(this.dir, path);
      if (!rel || rel.startsWith('..') || isAbsolute(rel)) throw Error('Bundle patch leaves package directory');
      const st = await stat(path);
      if (st.size > 128 * 1024) throw Error('Bundle patch exceeds limit');
      const operations = parsePatch(await readFile(path, 'utf8'), home);
      if (!Array.isArray(operations)) throw Error('Bundle patch must be a sequence');
      for (const operation of operations) {
        if (!isPlainObject(operation)) throw Error('Invalid bundle patch operation');
        if (operation.disabled === true && (operation.id !== undefined || operation.name !== undefined)
            && Object.entries(operation).every(([key, value]) => key === 'disabled' ||
              (key === 'id' || key === 'name') && typeof value === 'string' && value.trim())) {
          disabled.push(operation);
          continue;
        }
        if (webRuntime && operation.id === 'web' && (operation.name === undefined || operation.name === '@deepseek-ai/dsh-web')
            && Object.keys(operation).every(key => ['id', 'name', 'config'].includes(key))
            && isPlainObject(operation.config) && Object.entries(operation.config).every(([key, value]) =>
              ['searchProvider', 'fetchProvider'].includes(key) && typeof value === 'string')) {
          Object.assign(webConfig, operation.config);
          continue;
        }
        for (const name of Object.keys(operation)) if (name !== 'insert') this.report(`Unsupported engine patch operation: ${name}`);
        const insert = operation.insert;
        if (insert === undefined) continue;
        const entries = Array.isArray(insert) ? insert : insert.entries ?? (insert.name ? [insert] : undefined);
        if (!Array.isArray(entries)) throw Error('Unsupported patch insert form');
        mounts.push(...entries);
      }
    }
    if (!bundle && !patches?.length) mounts = [{ name: this.manifest.name }];
    if (webRuntime) {
      // Use the same settings store and Cordis effect lifetimes as the package.
      // The engine's Web namespace is not part of the plugin's Config schema.
      const web = await this.mountRuntime('web', webRuntime, webConfig);
      if (webConfig.fetchProvider === 'http') {
        const http = await import('./vendor/dsh-web-fetch-http.mjs');
        http.apply({ web }, http.Config({}));
      }
      if (this.manifest.name === 'dsh-qwen-websearch-fallback' && this.manifest.version === '0.1.2') {
        const key = typeof config.deepseekSearchApiKey === 'string' && config.deepseekSearchApiKey.trim();
        delete config.deepseekSearchApiKey;
        if (key) {
          const { mountSearchFallback } = await import('./web-tools.mjs');
          await mountSearchFallback(web, key);
        }
      }
    }
    const seen = new Set();
    for (let index = 0; index < mounts.length; index++) {
      const mount = mounts[index];
      if (!isPlainObject(mount) || typeof mount.name !== 'string') throw Error('Patch mount requires a name');
      if (mount.disabled === true) continue;
      // Select only local rows, including expanded groups. A replacement may reuse an old id.
      if (disabled.some(({ id, name }) => (id === undefined || id === (mount.id ?? mount.name)) &&
          (name === undefined || name === mount.name))) continue;
      if (seen.has(mount.id ?? mount.name)) throw Error('Duplicate patch mount');
      seen.add(mount.id ?? mount.name);
      if (mount.name === 'cordis:group' && mount.group === true) {
        const unsupported = Object.keys(mount).filter(key => !['id', 'name', 'group', 'config', 'disabled', 'meta'].includes(key));
        if (unsupported.length) {
          this.report('Unsupported patch group options: ' + unsupported.join(', '));
          continue;
        }
        if (!Array.isArray(mount.config)) throw Error('Patch group config must be a sequence');
        // Expand only the built-in container. Its children still pass all
        // normal checks; config.plugins on a preset remains unexecuted data.
        mounts.splice(index + 1, 0, ...mount.config);
        continue;
      }
      if (!bundle && mount.name !== this.manifest.name && !mount.name.startsWith(this.manifest.name + '/')) { this.report(`Unsupported external patch mount: ${mount.name}`); continue; }
      const member = bundle && await this.bundleMember(bundle.root, mount, bundle.members.get(mount.name).version, bundle.main, home);
      const path = member?.path ?? await this.entryPath(mount.name);
      const entry = { options: { name: mount.name, id: mount.id ?? mount.name }, ...(member ? { packageUrl: member.packageUrl } : {}), parent: { tree: { ctx: { baseUrl: pathToFileURL(join(this.dir, 'package.json')).href } } }, fiber: { uid: ++this.serial } };
      this.entries.push(entry);
      if (path !== join(this.dir, 'package.json')) await this.apply(await import(pathToFileURL(path).href), entry, { ...mount.config, ...config }, undefined, config);
    }
    await this.emit('ready');
    return this.contexts?.[0];
  }

  schema() {
    const merged = { type: 'object', properties: {}, required: [] };
    for (const schema of this.schemas) { Object.assign(merged.properties, schema.properties ?? {}); merged.required.push(...schema.required ?? []); }
    merged.required = [...new Set(merged.required)];
    return merged;
  }

  async close() {
    if (this.closed) return;
    this.closed = true;
    for (const entry of this.entries) entry.disabled = true;
    for (const off of this.disposers.reverse()) {
      try { await off(); } catch (error) { console.error('Plugin cleanup:', error.message); }
    }
    this.events.clear();
    this.sessionEvents.clear();
    this.execution.disable();
    this.initiators.disable();
  }
}
