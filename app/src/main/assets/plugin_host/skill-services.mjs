import { constants } from 'node:fs';
import { lstat, open, readdir, realpath } from 'node:fs/promises';
import { dirname, isAbsolute, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { bounded } from './native-adapter.mjs';
import { isPlainObject } from './native/util.js';
import { CORE_SCHEMA, load as loadYaml } from './vendor/js-yaml.mjs';

export const BUNDLED_SKILL_RANK = 600;
export const isSkillName = value => typeof value === 'string' && value.length <= 64 && /^[a-z0-9]+(?:-[a-z0-9]+)*$/u.test(value);

const DEFAULT_LIMITS = Object.freeze({ registrations: 64, skills: 256, contentBytes: 256 * 1024,
  totalContentBytes: 2 * 1024 * 1024, metadataBytes: 512 * 1024, resources: 512,
  directoryEntries: 2048, depth: 12, timeoutMs: 5000 });
const PRIVATE_FILE = /^(?:(?:credentials?|secrets?|tokens?|auth)(?:\.(?:json|ya?ml|toml|ini|conf|txt))?|id_(?:rsa|dsa|ecdsa|ed25519))$/iu;
const PRIVATE_EXTENSION = /\.(?:key|pem|p12|pfx|jks|keystore)$/iu;
const privatePart = part => part.startsWith('.') || part.includes(':') || part === 'node_modules' || part === '__pycache__' || PRIVATE_FILE.test(part) || PRIVATE_EXTENSION.test(part);
const inside = (root, path) => {
  const rel = relative(root, path);
  return !isAbsolute(rel) && rel !== '..' && !rel.startsWith('..' + sep);
};
const text = (value, label, max = 4096) => {
  if (typeof value !== 'string' || !value.trim() || value.length > max || /[\u0000-\u001f\u007f]/u.test(value)) throw Error(`Invalid skill ${label}`);
  return value;
};
const pathValue = value => {
  if (value instanceof URL) {
    if (value.protocol !== 'file:' || value.search || value.hash) throw Error('Skill assets require a package file path');
    return fileURLToPath(value);
  }
  if (isPlainObject(value)) return pathValue(value.path ?? value.file);
  if (typeof value !== 'string' || !value || /[\u0000-\u001f\u007f]/u.test(value)) throw Error('Invalid skill asset path');
  if (value.startsWith('file:')) return pathValue(new URL(value));
  if (/^[a-z][a-z0-9+.-]*:/iu.test(value) && !isAbsolute(value)) throw Error('Skill assets require a package file path');
  return value;
};

// Shared by the package filesystem peer and fixed bundled skill payloads.
const forbidden = new Set(['__proto__', 'prototype', 'constructor', '<<']);

export function parseSkill(raw, path) {
  const first = raw.indexOf('\n');
  if (first < 0 || raw.slice(0, first).replace(/\r$/u, '') !== '---') throw Error('missing YAML frontmatter');
  let start = first + 1, closing;
  while (start <= raw.length) {
    const next = raw.indexOf('\n', start), end = next < 0 ? raw.length : next;
    if (raw.slice(start, end).replace(/\r$/u, '') === '---') { closing = { start, body: next < 0 ? raw.length : next + 1 }; break; }
    if (next < 0) break;
    start = next + 1;
  }
  if (!closing) throw Error('missing YAML frontmatter');
  const data = loadYaml(raw.slice(first + 1, closing.start), {
    schema: CORE_SCHEMA, maxDepth: 32,
    listener(event, state) {
      if (event === 'close' && (state.anchor != null || state.kind === 'mapping' && Object.keys(state.result).some(key => forbidden.has(key)))) {
        throw Error('Unsupported skill YAML syntax');
      }
    },
  });
  if (!data || typeof data !== 'object' || Array.isArray(data) || !isSkillName(data.name) || typeof data.description !== 'string' || !data.description) {
    throw Error('frontmatter requires a valid name and description');
  }
  for (const key of ['disableModelInvocation', 'modelInvocable', 'userInvocable']) {
    if (Object.hasOwn(data, key)) throw Error(`unsupported invocation frontmatter field: ${key}`);
  }
  const bool = key => {
    if (!Object.hasOwn(data, key)) return undefined;
    const value = data[key];
    if (typeof value === 'boolean') return value;
    if (value === 1 || typeof value === 'string' && ['1', 'true', 'yes', 'on'].includes(value.toLowerCase())) return true;
    if (value === 0 || typeof value === 'string' && ['0', 'false', 'no', 'off'].includes(value.toLowerCase())) return false;
    throw Error(`frontmatter field "${key}" must be a boolean`);
  };
  return {
    name: data.name, description: data.description,
    ...(typeof data.whenToUse === 'string' && data.whenToUse ? { whenToUse: data.whenToUse } : {}),
    invocation: { modelInvocable: bool('disable-model-invocation') !== true, userInvocable: bool('user-invocable') !== false },
    ...(data.metadata && typeof data.metadata === 'object' && !Array.isArray(data.metadata) ? { metadata: data.metadata } : {}),
    path, content: raw.slice(closing.body).trim(),
  };
}

// A plugin owns this registry. No user, workspace or DSH-home roots are scanned,
// and callbacks receive only a cancellation signal, never host credentials or paths.
export class PluginSkillServices {
  constructor(directory, { report = () => {}, limits = {}, memberSkill } = {}) {
    this.directory = resolve(directory);
    this.root = realpath(this.directory);
    this.memberSkill = memberSkill;
    this.report = report;
    this.limits = Object.freeze({ ...DEFAULT_LIMITS, ...limits });
    this.records = new Set();
    this.serial = 0;
    this.revision = 0;
    this.closed = false;
  }

  get count() { return this.records.size; }

  serviceFor(ctx) {
    const own = dispose => typeof ctx?.effect === 'function' ? ctx.effect(() => dispose) ?? dispose : dispose;
    return Object.freeze({
      register: definition => own(this.register(definition)),
      registerProvider: factory => own(this.registerProvider(factory)),
      list: options => this.list(options), snapshot: options => this.snapshot(options),
      get: (name, options) => this.get(name, options),
      listResources: (name, options) => this.listResources(name, options),
      readResource: (name, path, options) => this.readResource(name, path, options),
    });
  }

  add(record) {
    if (this.closed) throw Error('Plugin skill registry is closed');
    if (this.count >= this.limits.registrations) throw Error('Skill registration count exceeds limit');
    record.serial = ++this.serial;
    record.controller = new AbortController();
    this.records.add(record);
    this.revision++;
    return () => {
      if (!this.records.delete(record)) return;
      record.controller.abort(Error('Skill registration was removed'));
      this.revision++;
      if (record.provider?.dispose) return record.provider.dispose();
    };
  }

  register(definition) {
    const value = this.definition(definition);
    this.content(value.content);
    const bytes = [...this.records].reduce((sum, item) => sum + (item.bytes ?? 0), 0) + Buffer.byteLength(value.content);
    if (bytes > this.limits.totalContentBytes) throw Error('Registered skill content exceeds total limit');
    return this.add({ definition: value, bytes: Buffer.byteLength(value.content) });
  }

  registerProvider(factory) {
    if (this.closed) throw Error('Plugin skill registry is closed');
    if (this.count >= this.limits.registrations) throw Error('Skill registration count exceeds limit');
    if (typeof factory !== 'function') throw Error('Skill provider requires a factory');
    const invalidate = () => { if (!this.closed) this.revision++; };
    const provider = factory(Object.freeze({ invalidate, changed: invalidate }));
    if (!provider || typeof provider.list !== 'function' || (provider.get !== undefined && typeof provider.get !== 'function')) throw Error('Invalid skill provider');
    text(provider.name, 'provider', 128);
    return this.add({ provider });
  }

  definition(raw, provider) {
    if (!isPlainObject(raw) || !isSkillName(raw.name)) throw Error('Invalid skill name');
    const value = { name: raw.name, description: text(raw.description, 'description') };
    if (raw.whenToUse !== undefined) value.whenToUse = text(raw.whenToUse, 'whenToUse');
    if (raw.invocation !== undefined && (!isPlainObject(raw.invocation) || ['modelInvocable', 'userInvocable'].some(key => raw.invocation[key] !== undefined && typeof raw.invocation[key] !== 'boolean'))) throw Error('Invalid skill invocation');
    value.invocation = { modelInvocable: raw.invocation?.modelInvocable !== false, userInvocable: raw.invocation?.userInvocable !== false };
    value.provider = text(provider ?? raw.provider ?? 'runtime', 'provider', 128);
    value.source = text(raw.source ?? 'bundled', 'source', 128);
    value.rank = raw.rank ?? BUNDLED_SKILL_RANK;
    if (!Number.isFinite(value.rank)) throw Error('Invalid skill rank');
    for (const key of ['path', 'locator']) if (raw[key] !== undefined) value[key] = pathValue(raw[key]);
    if (raw.resourceBase !== undefined) {
      if (!isPlainObject(raw.resourceBase) || raw.resourceBase.kind !== 'directory') throw Error('Invalid skill resource directory');
      value.resourceBase = { kind: 'directory', path: pathValue(raw.resourceBase.path) };
    }
    if (raw.content !== undefined) { this.content(raw.content); value.content = raw.content; }
    return value;
  }

  content(value) {
    if (typeof value !== 'string' || value.includes('\u0000')) throw Error('Invalid skill content');
    if (Buffer.byteLength(value) > this.limits.contentBytes) throw Error('Skill content exceeds limit');
    return value;
  }

  async asset(input, kind, signal, base) {
    signal?.throwIfAborted();
    const root = await this.root;
    const path = resolve(base ?? this.directory, pathValue(input));
    const anchor = inside(root, path) ? root : this.directory;
    if (!inside(anchor, path) || base && !inside(base, path)) throw Error('Skill asset leaves its package directory');
    const parts = relative(anchor, path).split(/[\\/]/u).filter(Boolean);
    // Only the exact member directory and SKILL.md may cross node_modules.
    // Keep the full component walk and link checks below, including the parent.
    const memberAsset = this.memberSkill && parts.join('/') ===
      (kind === 'directory' ? this.memberSkill : this.memberSkill + '/SKILL.md');
    if (!memberAsset && parts.some(privatePart)) throw Error('Skill asset is private');
    let current = root;
    let info;
    for (let index = 0; index < parts.length; index++) {
      current = join(current, parts[index]);
      info = await lstat(current);
      if (info.isSymbolicLink()) throw Error('Skill asset links are not supported');
      if (index < parts.length - 1 && !info.isDirectory()) throw Error('Invalid skill asset directory');
    }
    info ??= await lstat(current);
    const actual = await realpath(current);
    if (!inside(root, actual) || (kind === 'directory' ? !info.isDirectory() : !info.isFile())) throw Error('Invalid skill asset');
    if (kind !== 'directory' && info.nlink > 1) throw Error('Skill assets must be package-owned files');
    if (kind === 'file' && info.size > this.limits.contentBytes) throw Error('Skill asset exceeds limit');
    signal?.throwIfAborted();
    return { path: current, info };
  }

  async validate(value, signal) {
    const out = { ...value };
    if (value.path !== undefined) out.path = (await this.asset(value.path, 'file', signal)).path;
    if (value.locator !== undefined) out.locator = (await this.asset(value.locator, 'file', signal)).path;
    const base = value.resourceBase?.path ?? (out.path || out.locator ? dirname(out.path ?? out.locator) : undefined);
    if (base !== undefined) out.resourceBase = { kind: 'directory', path: (await this.asset(base, 'directory', signal)).path };
    return out;
  }

  summary(value) {
    const { content, locator, ...summary } = value;
    return structuredClone(summary);
  }

  async catalog(options = {}) {
    options.signal?.throwIfAborted();
    const selected = new Map(), issues = [];
    let complete = true, bytes = 0;
    const issue = (record, error) => {
      complete = false;
      const message = (error?.timeout ? 'Skill provider timed out' : String(error?.message ?? error)).slice(0, 1000);
      const provider = record.provider?.name ?? record.definition?.provider ?? 'runtime';
      issues.push({ provider, message });
      this.report(`Skill provider ${provider}: ${message}`);
    };
    for (const record of [...this.records]) {
      const signal = options.signal ? AbortSignal.any([options.signal, record.controller.signal]) : record.controller.signal;
      try {
        let candidates;
        if (record.definition) candidates = [record.definition];
        else {
          const result = await bounded(s => record.provider.list({ signal: s }), signal, this.limits.timeoutMs);
          candidates = Array.isArray(result) ? result : result?.candidates ?? result?.skills;
          if (result?.complete === false) complete = false;
          if (!Array.isArray(candidates)) throw Error('Skill provider list must return candidates');
        }
        if (!this.records.has(record)) continue;
        if (candidates.length > this.limits.skills) throw Error('Skill candidate count exceeds limit');
        for (const raw of candidates) {
          try {
            const value = await this.validate(this.definition(raw, record.provider?.name), signal);
            if (!this.records.has(record)) break;
            const previous = selected.get(value.name);
            if (previous && (previous.value.rank < value.rank || previous.value.rank === value.rank && previous.record.serial > record.serial)) continue;
            const size = Buffer.byteLength(JSON.stringify(this.summary(value)));
            const total = bytes - (previous?.bytes ?? 0) + size;
            if (selected.size + (previous ? 0 : 1) > this.limits.skills || total > this.limits.metadataBytes) throw Error('Skill catalog exceeds limit');
            bytes = total;
            selected.set(value.name, { record, value, raw, bytes: size });
          } catch (error) { if (options.signal?.aborted) throw error; if (this.records.has(record)) issue(record, error); }
        }
      } catch (error) { if (options.signal?.aborted) throw error; if (this.records.has(record)) issue(record, error); }
    }
    return { entries: [...selected.values()].filter(item => this.records.has(item.record)).sort((a, b) => a.value.name.localeCompare(b.value.name)), complete, issues };
  }

  async snapshot(options) {
    const { entries, complete, issues } = await this.catalog(options);
    return { skills: entries.map(item => this.summary(item.value)), complete, issues };
  }

  async list(options) { return (await this.snapshot(options)).skills; }

  async find(name, options) {
    if (!isSkillName(name)) throw Error('Invalid skill name');
    return (await this.catalog(options)).entries.find(item => item.value.name === name);
  }

  async read(path, signal, base) {
    const { path: file, info } = await this.asset(path, 'file', signal, base);
    const handle = await open(file, constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0));
    try {
      const opened = await handle.stat();
      if (!opened.isFile() || opened.ino !== info.ino || opened.dev !== info.dev || opened.size > this.limits.contentBytes) throw Error('Skill asset changed while reading');
      const bytes = Buffer.alloc(Math.min(opened.size, this.limits.contentBytes) + 1);
      let length = 0;
      while (length < bytes.length) {
        signal?.throwIfAborted();
        const { bytesRead } = await handle.read(bytes, length, bytes.length - length, null);
        if (!bytesRead) break;
        length += bytesRead;
      }
      if (length > this.limits.contentBytes) throw Error('Skill asset exceeds limit');
      return this.content(new TextDecoder('utf-8', { fatal: true }).decode(bytes.subarray(0, length)));
    } finally { await handle.close(); }
  }

  async get(name, options = {}) {
    const entry = await this.find(name, options);
    if (!entry) return undefined;
    const { record, value, raw } = entry;
    const signal = options.signal ? AbortSignal.any([options.signal, record.controller.signal]) : record.controller.signal;
    let loaded = value;
    if (record.provider?.get) {
      let result;
      try { result = await bounded(s => record.provider.get(raw, { signal: s }), signal, this.limits.timeoutMs); }
      catch (error) {
        if (!this.records.has(record) && !options.signal?.aborted) return undefined;
        if (error?.timeout) throw Error('Skill provider timed out');
        throw error;
      }
      if (!this.records.has(record) || result === undefined) return undefined;
      if (!isPlainObject(result)) throw Error('Invalid loaded skill');
      loaded = await this.validate(this.definition({ ...value, ...result }, value.provider), signal);
      if (loaded.name !== value.name) throw Error('Loaded skill name does not match its candidate');
      if (loaded.path !== value.path || loaded.locator !== value.locator || loaded.resourceBase?.path !== value.resourceBase?.path) throw Error('Loaded skill asset does not match its candidate');
    }
    const content = loaded.content ?? await this.read(value.path ?? value.locator, signal);
    signal.throwIfAborted();
    if (!this.records.has(record)) return undefined;
    return { ...this.summary(loaded), content: this.content(content) };
  }

  async listResources(name, options = {}) {
    const entry = await this.find(name, options);
    const base = entry?.value.resourceBase?.path;
    if (!base) return [];
    const signal = options.signal ? AbortSignal.any([options.signal, entry.record.controller.signal]) : entry.record.controller.signal;
    const files = [];
    let count = 0;
    const walk = async (directory, prefix, depth) => {
      if (depth > this.limits.depth) throw Error('Skill resource depth exceeds limit');
      await this.asset(directory, 'directory', signal, base);
      const children = await readdir(directory, { withFileTypes: true });
      count += children.length;
      if (count > this.limits.directoryEntries) throw Error('Skill resource entry count exceeds limit');
      for (const child of children.sort((a, b) => a.name.localeCompare(b.name))) {
        signal.throwIfAborted();
        if (privatePart(child.name) || child.isSymbolicLink()) continue;
        const path = join(directory, child.name), rel = prefix + child.name;
        if (child.isDirectory()) await walk(path, rel + '/', depth + 1);
        else if (child.isFile()) {
          // A large optional index must not hide the skill body or its smaller references.
          const { info } = await this.asset(path, 'resource', signal, base);
          if (info.size > this.limits.contentBytes) continue;
          files.push(rel);
          if (files.length > this.limits.resources) throw Error('Skill resource count exceeds limit');
        }
      }
    };
    await walk(base, '', 0);
    signal.throwIfAborted();
    return this.records.has(entry.record) ? files : [];
  }

  async readResource(name, path, options = {}) {
    if (typeof path === 'string' && path.startsWith('./')) path = path.slice(2);
    if (typeof path !== 'string' || !path || isAbsolute(path) || /[\\\u0000-\u001f]/u.test(path) || path.split('/').some(part => !part || part === '..' || privatePart(part))) throw Error('Invalid skill resource path');
    const entry = await this.find(name, options);
    if (!entry) return undefined;
    const base = entry.value.resourceBase?.path;
    if (!base) throw Error('Skill has no package resource directory');
    const signal = options.signal ? AbortSignal.any([options.signal, entry.record.controller.signal]) : entry.record.controller.signal;
    const content = await this.read(path, signal, base);
    signal.throwIfAborted();
    return this.records.has(entry.record) ? { name, path, content } : undefined;
  }

  async close() {
    if (this.closed) return;
    this.closed = true;
    const records = [...this.records];
    this.records.clear();
    this.revision++;
    for (const record of records) {
      record.controller.abort(Error('Plugin skill registry is closed'));
      try { await record.provider?.dispose?.(); } catch (error) { this.report(`Skill provider cleanup: ${error.message}`); }
    }
  }
}
