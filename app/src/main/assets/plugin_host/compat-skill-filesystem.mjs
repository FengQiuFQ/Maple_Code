// Package-only projection of @deepseek-ai/dsh-skill-filesystem@0.3.0-rc.2 (MIT).
// Lock SRI: sha512-naDQLYAaIIxioYw9AUX3A/GARuAFZr+Du/Y8c45MYmVCD1Woa1/GG/bDGnb4colcUOnBARNBDP5qSaDTchciwQ==
// dsh-industry-research@0.3.41 uses only this class, with explicit custom roots,
// includeDefaultRoots:false and watch:false. The host binds its package directory.
import { readdir } from 'node:fs/promises';
import { dirname, isAbsolute, join, relative, resolve, sep } from 'node:path';
import { PluginSkillServices, parseSkill } from './skill-services.mjs';

const configuredDirectory = new URL(import.meta.url).searchParams.get('directory');
if (!configuredDirectory || !isAbsolute(configuredDirectory) || /[\u0000-\u001f\u007f]/u.test(configuredDirectory)) {
  throw Error('Plugin skill package directory is not configured');
}
const packageDirectory = resolve(configuredDirectory);
const inside = (root, path) => {
  const value = relative(root, path);
  return !isAbsolute(value) && value !== '..' && !value.startsWith('..' + sep);
};
const absent = error => ['ENOENT', 'ENOTDIR'].includes(error?.code);

export class FileSystemSkillProvider {
  #files;
  #roots;
  #ctx;
  #controller = new AbortController();
  #candidates = new WeakMap();
  #control;
  #abort;
  #disposal;

  constructor(ctx, control, config = {}) {
    if (config.includeDefaultRoots !== false || config.watch !== false ||
        ['dshHome', 'agentsHome', 'bundledSkillDir'].some(key => config[key] !== undefined)) {
      throw Error('Filesystem skills require package custom roots, includeDefaultRoots: false and watch: false');
    }
    this.name = config.providerName ?? 'filesystem';
    if (typeof this.name !== 'string' || !this.name.trim() || this.name.length > 128) throw Error('Invalid skill provider name');
    if (!Array.isArray(config.customSkillDirs) || config.customSkillDirs.length > 64) throw Error('Invalid custom skill directories');
    this.#roots = config.customSkillDirs.map(path => {
      if (typeof path !== 'string' || !path || /[\u0000-\u001f\u007f]/u.test(path)) throw Error('Invalid custom skill directory');
      const root = resolve(packageDirectory, path);
      if (!inside(packageDirectory, root)) throw Error('Skill asset leaves its package directory');
      return root;
    });
    this.#ctx = ctx;
    this.#files = new PluginSkillServices(packageDirectory);
    this.#control = control;
    this.#abort = () => { void this.dispose(); };
    control?.signal?.addEventListener('abort', this.#abort, { once: true });
    if (control?.signal?.aborted) this.#abort();
  }

  #signal(options) {
    const signal = options.signal ? AbortSignal.any([options.signal, this.#controller.signal]) : this.#controller.signal;
    signal.throwIfAborted();
    return signal;
  }

  async list(options = {}) {
    const signal = this.#signal(options), candidates = [];
    let complete = true, bytes = 0, entries = 0;
    for (const root of this.#roots) {
      const offset = candidates.length, previousBytes = bytes;
      try {
        await this.#files.asset(root, 'directory', signal);
        const children = await readdir(root, { withFileTypes: true });
        entries += children.length;
        if (entries > this.#files.limits.directoryEntries) throw Error('Skill directory entry count exceeds limit');
        for (const child of children.sort((a, b) => a.name.localeCompare(b.name))) {
          signal.throwIfAborted();
          if (child.name.startsWith('.') || child.isSymbolicLink()) continue;
          const path = child.isDirectory() ? join(root, child.name, 'SKILL.md') : child.isFile() && child.name.endsWith('.md') ? join(root, child.name) : undefined;
          if (!path) continue;
          let raw;
          try { raw = await this.#files.read(path, signal, root); }
          catch (error) { if (absent(error)) continue; throw error; }
          bytes += Buffer.byteLength(raw);
          if (bytes > this.#files.limits.totalContentBytes) throw Error('Skill discovery content exceeds total limit');
          let parsed;
          try { parsed = parseSkill(raw, path); }
          catch (error) { this.#ctx.logger?.warn?.(`skill file ${path} ignored: ${error.message}`); continue; }
          const { content, ...summary } = parsed;
          const directory = dirname(path);
          const candidate = { ...summary, provider: this.name, source: 'custom', rank: 300,
            locator: { path, directory }, resourceBase: { kind: 'directory', path: directory } };
          this.#candidates.set(candidate, path);
          candidates.push(candidate);
          if (candidates.length > this.#files.limits.skills) throw Error('Skill candidate count exceeds limit');
        }
      } catch (error) {
        signal.throwIfAborted();
        candidates.length = offset;
        bytes = previousBytes;
        if (absent(error)) continue;
        complete = false;
        this.#ctx.logger?.warn?.(`skill root ${root} ignored: ${error.message}`);
      }
    }
    signal.throwIfAborted();
    return complete ? candidates : { candidates, complete };
  }

  async get(candidate, options = {}) {
    const signal = this.#signal(options), path = this.#candidates.get(candidate);
    if (!path) throw Error('Skill candidate is not owned by this provider');
    let raw;
    try { raw = await this.#files.read(path, signal); }
    catch (error) { signal.throwIfAborted(); if (absent(error)) return undefined; throw error; }
    let parsed;
    try { parsed = parseSkill(raw, path); }
    catch (error) { this.#ctx.logger?.warn?.(`skill file ${path} ignored: ${error.message}`); return undefined; }
    signal.throwIfAborted();
    return { ...parsed, provider: this.name, source: 'custom', resourceBase: { kind: 'directory', path: dirname(path) } };
  }

  dispose() {
    if (this.#disposal) return this.#disposal;
    this.#control?.signal?.removeEventListener('abort', this.#abort);
    this.#controller.abort(Error('Skill provider is disposed'));
    return this.#disposal = this.#files.close();
  }
}
