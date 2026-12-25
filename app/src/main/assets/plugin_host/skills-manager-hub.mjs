import { AsyncLocalStorage } from 'node:async_hooks';
import { createHash, randomUUID } from 'node:crypto';
import { lstatSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { parseSkill } from './skill-services.mjs';

const workspace = new AsyncLocalStorage();
const hash = bytes => createHash('sha256').update(bytes).digest('hex');
// Match SessionContext's workspace key without retaining the last request globally.
export const withSkillWorkspace = (value, callback) =>
  workspace.run(typeof value === 'string' ? value : value && hash(value.key ?? value.label), callback);
const managerHash = 'e2bd20e5ead5a011eb7f8c25f064513bcc1df357404704bd124f81d122641dd1';
const limit = 256 * 1024;
const cap = 2 * 1024 * 1024;

function document(bytes, url, pin) {
  if (bytes.length > limit || bytes.includes(0)) throw Error('Invalid SKILL.md size or content');
  const sha256 = hash(bytes);
  if (pin && pin !== sha256) throw Error('SKILL.md SHA-256 mismatch');
  const raw = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes);
  const skill = parseSkill(raw.replace(/^\uFEFF/u, ''));
  if (!skill.content || [skill.description, skill.whenToUse ?? ''].some(s => s.length > 4096 || /[\u0000-\u001f\u007f]/u.test(s))) {
    throw Error('Invalid SKILL.md metadata or body');
  }
  return { name: skill.name, raw, sha256, url, pin, global: true, projects: [] };
}

// One Markdown document, no archive extraction, installation scripts, redirects or credentials.
async function download(input, proxy, signal) {
  const parts = String(input).trim().split('#sha256=');
  if (parts.length > 2 || parts.length === 2 && !/^[a-f0-9]{64}$/iu.test(parts[1])) throw Error('Invalid SHA-256');
  const url = parts[0].replace(/^https:\/\/github\.com\/([^/]+\/[^/]+)\/blob\//u, 'https://raw.githubusercontent.com/$1/');
  if (url.length > 1024 || !/^https:\/\/raw\.githubusercontent\.com\/(?:[\w.-]+\/){3,}SKILL\.md$/u.test(url)
      || url.split('/').some(p => p === '.' || p === '..')) throw Error('Expected a GitHub SKILL.md URL');
  const pin = parts[1]?.toLowerCase();
  if (proxy && (!pin || !/^https:\/\/[\w.-]+(?:\/[\w.-]+)*$/iu.test(proxy))) throw Error('Proxy requires HTTPS and #sha256=…');
  const response = await fetch(proxy ? proxy + '/' + url : url, { signal, redirect: 'error', credentials: 'omit' });
  if (!response.ok) {
    await response.body?.cancel();
    throw Error('SKILL.md: HTTP ' + response.status);
  }
  const chunks = [];
  let size = 0;
  for await (const chunk of response.body) {
    signal.throwIfAborted();
    if ((size += chunk.length) > limit) throw Error('SKILL.md exceeds 256 KiB');
    chunks.push(chunk);
  }
  return document(Buffer.concat(chunks), url, pin);
}

// Store content, provenance and distribution together. No network-supplied filename
// or workspace path is ever a filesystem target.
export function createManager(ctx, root, hub, proxy, workspaces) {
  for (const path of [hub, join(hub, '.skills')]) {
    mkdirSync(path, { recursive: true, mode: 0o700 });
    if (!lstatSync(path).isDirectory()) throw Error('Invalid skill hub');
  }
  const file = join(hub, 'skills.json');
  const manager = document(readFileSync(join(root, 'cli/skills/skills-manager/SKILL.md')), undefined, managerHash);
  let entries, changed;
  function save(next) {
    const raw = JSON.stringify(next);
    if (next.length > 20 || Buffer.byteLength(raw) > cap) throw Error('Skill hub is full');
    const temp = file + '.' + randomUUID();
    try {
      writeFileSync(temp, raw, { flag: 'wx', mode: 0o600 });
      renameSync(temp, file);
    } finally { rmSync(temp, { force: true }); }
    entries = next;
    changed?.();
  }
  const stat = lstatSync(file, { throwIfNoEntry: false });
  if (stat) {
    if (!stat.isFile() || stat.size > cap) throw Error('Invalid skill hub');
    entries = JSON.parse(readFileSync(file, 'utf8'));
    if (!Array.isArray(entries) || entries.length > 20) throw Error('Invalid skill hub');
    for (const row of entries) {
      if (row.name === manager.name ? row.sha256 !== managerHash : !row.url) throw Error('Invalid skill source');
      const item = document(Buffer.from(row.raw), row.url, row.sha256);
      if (item.name !== row.name || (row.pin && row.pin !== item.sha256) ||
          typeof row.global !== 'boolean' || !Array.isArray(row.projects)) throw Error('Invalid skill entry');
    }
  } else save([manager]);

  ctx.skills.registerProvider(({ invalidate }) => {
    changed = invalidate;
    return { name: 'skills-manager', list: () => entries
      .filter(row => row.global || row.projects.includes(workspace.getStore()))
      .map(row => parseSkill(row.raw.replace(/^\uFEFF/u, ''))) };
  });

  async function sync(input, signal) {
    const incoming = [];
    if (input !== undefined) {
      const row = await download(input, proxy(), signal);
      if (entries.some(s => s.name === row.name)) throw Error('Skill already installed: ' + row.name);
      incoming.push(row);
    } else {
      for (const current of entries.filter(s => s.url)) {
        const row = await download(current.url + (current.pin ? '#sha256=' + current.pin : ''), proxy(), signal);
        if (row.name !== current.name) throw Error('Updated SKILL.md changed name');
        if (row.sha256 !== current.sha256) incoming.push(row);
      }
    }
    signal.throwIfAborted();
    if (incoming.length) {
      const next = entries.slice();
      for (const row of incoming) {
        const i = next.findIndex(item => item.name === row.name);
        if (i < 0) next.push(row);
        else next[i] = { ...row, global: next[i].global, projects: next[i].projects };
      }
      save(next);
    }
    return incoming.map(s => s.name);
  }
  return {
    async cli([op, ...args]) {
      const ok = result => ({ code: 0, out: JSON.stringify(result) });
      try {
        if (op === 'list') return ok(entries.map(({ name, url }) => ({ name, source: { url } })));
        if (op === 'doctor') {
          const managedEntries = entries.reduce((n, s) => n + Number(s.global) + s.projects.length, 0);
          return ok({ skillCount: entries.length, distribution: { managedEntries } });
        }
        if (op !== 'distribute' && op !== 'undistribute') throw Error('Unknown skill operation');
        const entry = entries.find(s => s.name === args.at(-1));
        if (!entry) throw Error('Unknown skill');
        const enabled = op === 'distribute';
        const copy = { ...entry };
        if (args[1] === 'user') copy.global = enabled;
        else {
          const project = workspaces().find(w => w.path === args[3])?.id;
          if (!project) throw Error('Unknown workspace');
          const ids = new Set(entry.projects);
          if (enabled) ids.add(project);
          else ids.delete(project);
          copy.projects = [...ids];
        }
        save(entries.map(row => row === entry ? copy : row));
        return ok({});
      } catch (error) { return { code: 1, out: error.message }; }
    },
    enabled(name, id) {
      const row = entries.find(s => s.name === name);
      return id ? row?.projects.includes(id) : row?.global;
    },
    async sync(input, signal) {
      if (this.busy) throw Error('Skill update in progress');
      this.busy = true;
      try { return await sync(input, signal); }
      finally { this.busy = false; }
    },
  };
}
