import { createHash } from 'node:crypto';
import { deepEqual, isVolatile, updateVolatile, volatileEntries } from './vendor/cosmokit.mjs';
import { isPlainObject } from './native/util.js';

const FORBIDDEN = new Set(['__proto__', 'prototype', 'constructor']);
const SCHEMA = Symbol.for('schemastery');
const copy = value => value === undefined ? undefined : structuredClone(value);
const at = (value, path) => path.reduce((node, key) => node != null && Object.hasOwn(node, key) ? node[key] : undefined, value);

/** Detach runtime references before configuration crosses a JSON boundary. */
export function plainConfig(value) {
  if (isVolatile(value)) return plainConfig(value.get());
  if (Array.isArray(value)) return value.map(plainConfig);
  if (value && typeof value === 'object') return Object.fromEntries(Object.entries(value).map(([key, child]) => [key, plainConfig(child)]));
  return value;
}

function data(input) {
  const ancestors = new Set();
  const visit = (value, depth = 0) => {
    if (depth > 32) throw TypeError('Plugin settings exceed nesting limit');
    if (value === null || typeof value === 'string' || typeof value === 'boolean') return value;
    if (typeof value === 'number' && Number.isFinite(value)) return value;
    if ((!isPlainObject(value) && !Array.isArray(value)) || ancestors.has(value)) throw TypeError('Plugin settings must contain JSON data');
    ancestors.add(value);
    const result = Array.isArray(value) ? Array.from(value, child => visit(child, depth + 1)) : Object.fromEntries(Object.entries(value).flatMap(([key, child]) => {
      if (FORBIDDEN.has(key)) throw TypeError('Invalid plugin settings key');
      return child === undefined ? [] : [[key, visit(child, depth + 1)]];
    }));
    ancestors.delete(value);
    return result;
  };
  if (!isPlainObject(input)) throw TypeError('Plugin settings must be a plain object');
  const result = visit(input);
  if (Buffer.byteLength(JSON.stringify(result)) > 128 * 1024) throw TypeError('Plugin settings exceed size limit');
  return result;
}

function merge(under, over) {
  if (!isPlainObject(under) || !isPlainObject(over)) return copy(over);
  const result = { ...under };
  for (const [key, value] of Object.entries(over)) result[key] = merge(result[key], value);
  return result;
}

// Keep inherited object defaults when a sparse edit supplies only one child.
// Work on raw schema defaults so transforms are not applied twice.
function inheritedDefaults(schema, input) {
  const value = input === undefined ? copy(schema.meta?.default) : copy(input);
  if (schema.type !== 'object' || !isPlainObject(value)) return value;
  for (const [key, child] of Object.entries(schema.dict ?? {})) {
    const field = inheritedDefaults(child, value[key]);
    if (field !== undefined) value[key] = field;
  }
  return value;
}

/** Match the upstream structural redaction, including absent secret positions. */
export function redactSecrets(schema, value) {
  const positions = new Map();
  const visit = (node, value, path = []) => {
    if (!node) return copy(value);
    if (node.meta?.role === 'secret') {
      const key = JSON.stringify(path);
      positions.set(key, { path, set: value !== undefined || positions.get(key)?.set === true });
      return undefined;
    }
    if (node.type === 'object') {
      const source = isPlainObject(value) ? value : undefined;
      const result = source ? copy(source) : {};
      for (const [key, child] of Object.entries(node.dict ?? {})) {
        const stripped = visit(child, source?.[key], [...path, key]);
        if (stripped === undefined) delete result[key];
        else result[key] = stripped;
      }
      return !source && !Object.keys(result).length ? copy(value) : result;
    }
    if (node.type === 'array' && Array.isArray(value)) return value.map((child, i) => visit(node.inner, child, [...path, String(i)]));
    if (node.type === 'dict' && isPlainObject(value)) return Object.fromEntries(Object.entries(value).flatMap(([key, child]) => {
      const stripped = visit(node.inner, child, [...path, key]);
      return stripped === undefined ? [] : [[key, stripped]];
    }));
    if (node.type === 'union' || node.type === 'intersect') return (node.list ?? []).reduce((result, child) => visit(child, result, path), value);
    if (node.type === 'transform') return visit(node.inner, value, path);
    return copy(value);
  };
  return { value: visit(schema, value), secrets: [...positions.values()] };
}

function plainSchema(schema) {
  const result = schema.extra('volatile', false);
  delete result.meta.volatile;
  if (result.meta.role === 'secret') {
    delete result.meta.default;
    delete result.meta.required;
  } else if (result.meta.default !== undefined) result.meta.default = redactSecrets(schema, result.meta.default).value;
  if (schema.dict) result.dict = Object.fromEntries(Object.entries(schema.dict).map(([key, child]) => [key, plainSchema(child)]));
  if (schema.inner) result.inner = plainSchema(schema.inner);
  if (schema.list) result.list = schema.list.map(plainSchema);
  return result;
}

function volatileForm(schema) {
  if (schema.meta?.volatile) return plainSchema(schema);
  if (schema.type !== 'object') return;
  const dict = Object.fromEntries(Object.entries(schema.dict ?? {}).flatMap(([key, child]) => {
    const form = volatileForm(child);
    return form ? [[key, form]] : [];
  }));
  if (!Object.keys(dict).length) return;
  const result = schema.extra('volatile', false);
  result.meta = {};
  result.dict = dict;
  return result;
}

function project(schema, value) {
  if (schema.type !== 'object' || !isPlainObject(value)) return copy(value);
  return Object.fromEntries(Object.entries(schema.dict ?? {}).flatMap(([key, child]) => value[key] === undefined ? [] : [[key, project(child, value[key])]]));
}

function validateEditable(schema, value, path = []) {
  if (schema.meta?.volatile) return;
  for (const [key, child] of Object.entries(value)) {
    const field = schema.type === 'object' ? schema.dict?.[key] : undefined;
    const target = [...path, key];
    if (!field) throw Error(`Config field "${target.join('.')}" is not volatile`);
    if (!field.meta?.volatile && !isPlainObject(child)) throw Error(`Config field "${target.join('.')}" is not volatile`);
    validateEditable(field, child, target);
  }
}

function livePath(schema, path) {
  for (let index = 0; index <= path.length; index++) {
    if (schema?.meta?.volatile) return path.slice(0, index);
    schema = schema?.type === 'object' ? schema.dict?.[path[index]] : undefined;
  }
}

function schemaAt(schema, path) {
  if (!schema) return [];
  if (!path.length) return [schema];
  if (schema.type === 'union' || schema.type === 'intersect') return (schema.list ?? []).flatMap(child => schemaAt(child, path));
  if (schema.type === 'transform') return schemaAt(schema.inner, path);
  return schemaAt(schema.type === 'object' ? schema.dict?.[path[0]] : schema.inner, path.slice(1));
}

function containsSecret(schema, seen = new Set()) {
  if (!schema || seen.has(schema)) return false;
  seen.add(schema);
  return schema.meta?.role === 'secret' || [...Object.values(schema.dict ?? {}), schema.inner, ...schema.list ?? []].some(child => containsSecret(child, seen));
}

function edit(value, path, operation, replacement) {
  if (!path.length) return operation === 'unset' ? undefined : copy(replacement);
  const [key, ...rest] = path;
  const result = Array.isArray(value) ? [...value] : isPlainObject(value) ? { ...value } : {};
  if (Array.isArray(result) && (!/^(0|[1-9][0-9]*)$/u.test(key) || Number(key) > result.length || Number(key) === result.length && (rest.length || operation === 'unset'))) {
    throw TypeError(`Config array index "${key}" is out of range`);
  }
  const next = edit(result[key], rest, operation, replacement);
  if (next !== undefined) result[key] = next;
  else if (Array.isArray(result)) result.splice(Number(key), 1);
  else delete result[key];
  return result;
}

export class SettingsConflictError extends Error {
  code = 'SETTINGS_CONFLICT';
  constructor(ns, expected, actual) {
    super(`settings namespace "${ns}" changed since it was read (expected revision ${expected}, now ${actual})`);
    this.name = 'SettingsConflictError';
    this.expected = expected;
    this.actual = actual;
  }
}

/** Config-derived settings for the package hosted by this loader; no application settings or Web services. */
export class PluginSettings {
  constructor(loader, { storage, jsonSchema } = {}) {
    this.loader = loader;
    this.storage = storage;
    this.jsonSchema = jsonSchema;
    this.records = new Map();
    this.owners = new Map();
    this.listeners = new Map();
    this.saved = new Map();
    this.closed = false;
    loader.own(() => this.close());
  }

  get writable() { return !this.closed && typeof this.storage?.get === 'function' && typeof this.storage?.set === 'function'; }

  serviceFor(ctx) {
    const settings = this;
    return {
      get writable() { return settings.writable; },
      configure: (presentation, owner = ctx.fiber) => this.configure(ctx, presentation, owner),
      // Hybrid plugins probe register() to select the legacy API. A live
      // Config already owns its namespace and must stay on the modern API.
      ...(!this.owners.get(ctx.fiber)?.form && {
        register: (ns, schema, options) => this.register(ctx, ns, schema, options),
      }),
      get: ns => this.get(ns),
      describe: options => this.describe(options),
      update: (...args) => this.update(...args),
      replace: (...args) => this.replace(...args),
      mutate: (...args) => this.mutate(...args),
    };
  }

  async prepare(ctx, schema, config, { register = true, overrides = {} } = {}) {
    if (this.closed) throw Error('Plugin settings are closed');
    await this.ready();
    if (!schema?.[SCHEMA] || typeof schema !== 'function') return config;
    const raw = data(config ?? {});
    const base = schema(copy(raw));
    if (!register) return base;
    const baseRaw = inheritedDefaults(schema, raw);
    const ns = ctx.fiber.entry.options.id ?? this.loader.manifest.name;
    if (this.records.has(ns)) throw Error(`Settings namespace is already registered: ${ns}`);
    const key = 'maple.settings.v1.' + createHash('sha256').update(ns).digest('hex');
    const saved = this.saved.get(key) ?? (this.writable ? await this.storage.get(key) : undefined);
    if (saved !== undefined && (!isPlainObject(saved) || saved.version !== 1 || !Number.isSafeInteger(saved.revision) || saved.revision < 0 || !isPlainObject(saved.user))) {
      throw Error(`Invalid stored plugin settings: ${ns}`);
    }
    const user = data(saved?.user ?? {});
    validateEditable(schema, user);
    const overlay = data(overrides);
    const value = schema(merge(merge(baseRaw, user), overlay));
    const record = { ns, ctx, schema, form: volatileForm(schema), baseRaw, base, overrides: overlay, user, value, key,
      revision: saved?.revision ?? 0, auto: true, policy: undefined, queue: Promise.resolve() };
    this.records.set(ns, record);
    this.owners.set(ctx.fiber, record);
    // A plugin may read its entry again after a volatile edit. Expose a detached
    // snapshot of committed settings, never the editable record or its refs.
    Object.defineProperty(ctx.fiber.entry.options, 'config', {
      configurable: true,
      get: () => !this.closed && this.records.get(ns) === record ? this.get(ns, record) : undefined,
    });
    ctx.effect(() => () => this.remove(record));
    if (record.form) this.notify(record);
    return value;
  }

  async ready() {
    this.loading ??= (async () => {
      if (!this.writable || typeof this.storage.list !== 'function') return;
      const keys = await this.storage.list('maple.settings.v1.');
      await Promise.all(keys.map(async key => { this.saved.set(key, await this.storage.get(key)); }));
    })();
    await this.loading;
  }

  // Older packages register an ordinary schema and synchronously read its
  // resolved base. A root reference lets that namespace use the same write
  // validation, revisions and storage as Config-derived settings.
  register(ctx, ns, schema, { base = {} } = {}) {
    if (this.closed) throw Error('Plugin settings are closed');
    if (typeof ns !== 'string' || !/^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}$/u.test(ns)) throw TypeError('Invalid settings namespace');
    if (this.records.has(ns)) throw Error(`Settings namespace is already registered: ${ns}`);
    if (!schema?.[SCHEMA] || typeof schema !== 'function') throw TypeError('Settings registration requires a Schemastery schema');
    const wrapped = schema.meta?.volatile ? schema : schema.volatile();
    const baseRaw = inheritedDefaults(schema, data(base));
    const key = 'maple.settings.v1.' + createHash('sha256').update(ns).digest('hex');
    const saved = this.saved.get(key);
    if (saved !== undefined && (!isPlainObject(saved) || saved.version !== 1 || !Number.isSafeInteger(saved.revision) || saved.revision < 0 || !isPlainObject(saved.user))) {
      throw Error(`Invalid stored plugin settings: ${ns}`);
    }
    const user = data(saved?.user ?? {});
    const record = { ns, ctx, schema: wrapped, form: plainSchema(wrapped), baseRaw, base: wrapped(copy(baseRaw)), overrides: {}, user,
      value: wrapped(merge(baseRaw, user)), key, revision: saved?.revision ?? 0, auto: true, legacy: true, watchers: new Set(), queue: Promise.resolve() };
    this.records.set(ns, record);
    const dispose = ctx.effect(() => () => this.remove(record));
    this.notify(record);
    return {
      get: () => this.get(ns, record),
      update: async (patch, expectedRevision) => {
        this.get(ns, record);
        return this.update(ns, patch, expectedRevision);
      },
      replace: async (section, expectedRevision) => {
        this.get(ns, record);
        return this.replace(ns, section, expectedRevision);
      },
      watch: callback => {
        this.get(ns, record);
        if (typeof callback !== 'function') throw TypeError('Settings watcher must be a function');
        record.watchers.add(callback);
        return ctx.effect(() => () => record.watchers.delete(callback));
      },
      dispose,
    };
  }

  get(ns, expected) {
    const record = this.records.get(ns);
    if (this.closed || !record || expected && record !== expected) throw Error(`No configurable plugin entry "${ns}"`);
    return copy(plainConfig(record.value));
  }

  configure(ctx, presentation, owner = ctx.fiber) {
    const fiber = owner?.ctx?.fiber ?? owner;
    const record = this.owners.get(fiber);
    if (this.closed || !record) throw Error('Settings owner is not an active plugin instance');
    if (!isPlainObject(presentation) || presentation.auto !== undefined && typeof presentation.auto !== 'boolean') throw TypeError('Invalid settings presentation');
    if (record.policy) throw Error('Settings presentation is already configured for this plugin instance');
    const policy = { auto: presentation.auto ?? true };
    record.policy = policy;
    record.auto = policy.auto;
    this.notify(record);
    return () => {
      if (record.policy !== policy) return;
      record.policy = undefined;
      record.auto = true;
      if (this.records.get(record.ns) === record) this.notify(record);
    };
  }

  onVolatile(ctx, callback) {
    if (this.closed) throw Error('Plugin settings are closed');
    const handlers = this.listeners.get(ctx.fiber) ?? new Set();
    this.listeners.set(ctx.fiber, handlers);
    handlers.add(callback);
    return () => {
      handlers.delete(callback);
      if (!handlers.size) this.listeners.delete(ctx.fiber);
    };
  }

  describe(options = {}) {
    return [...this.records.values()].filter(record => record.form).map(record => {
      const value = project(record.form, plainConfig(record.value));
      const base = project(record.form, plainConfig(record.base));
      const user = project(record.form, record.user);
      const redacted = redactSecrets(record.form, value);
      return { ns: record.ns, autoGenerate: record.auto, schema: record.form.toJSON(), revision: record.revision, applies: 'live',
        value: options.redactSecrets ? redacted.value : value,
        base: options.redactSecrets ? redactSecrets(record.form, base).value : base,
        user: options.redactSecrets ? redactSecrets(record.form, user).value : user,
        ...(options.redactSecrets ? { secrets: redacted.secrets } : {}) };
    });
  }

  jsonDescribe(options = { redactSecrets: true }) {
    return this.describe(options).map(descriptor => ({ ...descriptor, schema: this.jsonSchema?.(this.records.get(descriptor.ns).form) ?? descriptor.schema }));
  }

  async update(ns, patch, expectedRevision) {
    const input = data(patch);
    return this.write(ns, record => { validateEditable(record.schema, input); return merge(record.user, input); }, expectedRevision);
  }

  async replace(ns, section, expectedRevision) {
    const input = data(section);
    return this.write(ns, record => { validateEditable(record.schema, input); return input; }, expectedRevision);
  }

  async mutate(ns, ops, expectedRevision) {
    if (!Array.isArray(ops)) throw TypeError('Settings mutations must be an array');
    const input = ops.map(op => {
      if (!isPlainObject(op) || !['set', 'unset'].includes(op.op) || op.op === 'set' && op.value === undefined || !Array.isArray(op.path) || op.path.length > 32 || op.path.some(key => typeof key !== 'string' || FORBIDDEN.has(key))) {
        throw TypeError('Invalid settings mutation');
      }
      return { op: op.op, path: [...op.path], ...(op.op === 'set' ? { value: data({ value: op.value }).value } : {}) };
    });
    return this.write(ns, record => {
      let user = copy(record.user);
      for (const op of input) {
        const path = livePath(record.schema, op.path);
        if (!path) throw Error(`Config field "${op.path.join('.')}" is not volatile`);
        if (path.length === op.path.length) user = edit(user, path, op.op, op.value) ?? {};
        else {
          const current = plainConfig(record.schema(merge(merge(record.baseRaw, user), record.overrides)));
          const arrayIndex = op.path.findIndex((_, index) => Array.isArray(at(current, op.path.slice(0, index))));
          if (arrayIndex < 0) user = edit(user, op.path, op.op, op.value);
          else {
            const arrayPath = op.path.slice(0, arrayIndex);
            if (schemaAt(record.schema, arrayPath).some(node => containsSecret(node))) {
              throw Error('Editing an array with secret fields requires an explicit whole-array replacement');
            }
            const inherited = at(plainConfig(record.base), op.path);
            const parent = at(current, op.path.slice(0, -1));
            const operation = op.op === 'unset' && !Array.isArray(parent) && inherited !== undefined ? 'set' : op.op;
            const changed = edit(at(current, arrayPath), op.path.slice(arrayIndex), operation, op.op === 'set' ? op.value : inherited);
            user = edit(user, arrayPath, 'set', changed);
          }
        }
      }
      return data(user);
    }, expectedRevision);
  }

  write(ns, change, expected) {
    const record = this.records.get(ns);
    if (this.closed || !record?.form) return Promise.reject(Error(`No configurable plugin entry "${ns}"`));
    const run = async () => {
      if (!this.writable || this.records.get(ns) !== record) throw Error('Plugin settings persistence is unavailable');
      if (expected !== undefined && record.revision !== expected) throw new SettingsConflictError(ns, expected, record.revision);
      const user = data(change(record));
      const requested = record.schema(merge(record.baseRaw, user));
      const candidate = record.schema(merge(merge(record.baseRaw, user), record.overrides));
      if (!deepEqual(plainConfig(requested), plainConfig(candidate), true)) throw Error('Settings edit is overridden by application configuration');
      if (!deepEqual(record.value, candidate, true)) throw Error('Settings edit changes ordinary configuration');
      if (deepEqual(record.user, user, true)) return;
      const changes = volatileEntries(record.value).flatMap(({ path, ref }) => {
        const source = at(candidate, path);
        if (!isVolatile(source)) throw Error('Settings edit changes the volatile configuration shape');
        return deepEqual(ref.get(), source.get(), true) ? [] : [{ path, ref, source }];
      });
      const revision = record.revision + 1;
      await this.storage.set(record.key, { version: 1, revision, user });
      this.saved.set(record.key, { version: 1, revision, user: copy(user) });
      record.user = user;
      record.revision = revision;
      for (const { ref, source } of changes) updateVolatile(ref, source);
      if (changes.length && !record.legacy) for (const callback of [...this.listeners.get(record.ctx.fiber) ?? []]) {
        try { await callback(changes.map(({ path }) => [...path])); }
        catch (error) { this.loader.report(`Event loader/volatile-update: ${error.message}`); }
      }
      if (changes.length) for (const callback of [...record.watchers ?? []]) {
        try { await callback(copy(plainConfig(record.value))); }
        catch (error) { this.loader.report(`Settings watcher ${ns}: ${error.message}`); }
      }
      this.notify(record);
    };
    const result = record.queue.then(run);
    record.queue = result.catch(() => {});
    return result;
  }

  notify(record) {
    Promise.resolve().then(() => this.loader.emit('settings/document-updated', record.ns, record.revision)).catch(error => this.loader.report(error.message));
  }

  async remove(record) {
    if (this.records.get(record.ns) !== record) return;
    await record.queue;
    this.records.delete(record.ns);
    if (this.owners.get(record.ctx.fiber) === record) this.owners.delete(record.ctx.fiber);
    if (!record.legacy) this.listeners.delete(record.ctx.fiber);
    record.watchers?.clear();
    if (!this.closed && record.form) this.notify({ ...record, revision: record.revision + 1 });
  }

  async close() {
    if (this.closed) return;
    this.closed = true;
    await Promise.all([...this.records.values()].map(record => record.queue));
    this.records.clear();
    this.owners.clear();
    this.listeners.clear();
    this.saved.clear();
  }
}
