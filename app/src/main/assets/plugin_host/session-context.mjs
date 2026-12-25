import { createHash, randomUUID } from 'node:crypto';
import { lstat, mkdir, rename, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { isPlainObject, normalizeScope } from './native/util.js';

const text = (value, label, max = 256) => {
  if (typeof value !== 'string' || !value.trim() || value.length > max || /[\u0000-\u001f\u007f]/u.test(value)) throw Error(`Invalid host context ${label}`);
  return value;
};
const digest = value => createHash('sha256').update(value).digest('hex');
export function modelRoute(raw) {
  if (!isPlainObject(raw) || !raw.provider || !raw.model) return undefined;
  return Object.freeze({ provider: text(raw.provider, 'provider'), model: text(raw.model, 'model'),
    ...(raw.reasoningEffort !== undefined && { reasoningEffort: text(raw.reasoningEffort, 'reasoningEffort') }) });
}

const leaf = label => {
  const value = label.replace(/[<>:"/\\|?*]/gu, '_').replace(/[. ]+$/u, '').slice(0, 100);
  return !value || /^\.+$/u.test(value) || /^(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\.|$)/iu.test(value) ? '_' + value : value;
};

// These directories contain only plugin-owned files. They never point to an
// application workspace or to the user's existing DSH home.
export class SessionContext {
  constructor(directory, workspaceRoot) {
    this.root = directory;
    this.workspaceRoot = workspaceRoot;
    // Keep the former homedir()/.dsh location so updates retain budgets, history and settings.
    this.home = join(directory, '.maple-data', '.dsh');
    this.contexts = new Map();
    this.workspaces = new Map();
    this.globalWorkspace = undefined;
    this.pending = Promise.resolve();
  }

  directory(...parts) {
    return this.ensureDirectory(this.root, parts);
  }

  workspaceDirectory(...parts) {
    return this.workspaceRoot ? this.ensureDirectory(this.workspaceRoot, parts)
      : this.directory('.maple-data', 'host-workspaces', ...parts);
  }

  async ensureDirectory(path, parts) {
    for (const part of parts) {
      path = join(path, part);
      try { await mkdir(path, { mode: 0o700 }); }
      catch (error) { if (error.code !== 'EEXIST') throw error; }
      const info = await lstat(path);
      if (!info.isDirectory() || info.isSymbolicLink()) throw Error('Invalid plugin context directory');
    }
    return path;
  }

  async prepare() {
    const storage = await this.directory('.maple-data', '.dsh', 'storages');
    const owner = join(storage, '.maple-workspace');
    const exists = path => lstat(path).then(() => true, error => {
      if (error.code === 'ENOENT') return false;
      throw error;
    });
    this.ownsRegistry = await exists(owner) || !await exists(join(storage, 'workspace.json'));
    if (this.ownsRegistry) {
      if (!await exists(owner)) await writeFile(owner, '', { flag: 'wx', mode: 0o600 });
      await this.registry();
    }
    const defaultDirectory = await this.workspaceDirectory('default');
    const get = session => {
      const id = this.contexts.get(session?.id ?? '')?.workspace?.id;
      return this.workspaces.get(id)?.path ?? defaultDirectory;
    };
    this.workingDirectory = Object.freeze({
      defaultDirectory, get,
      async ensure(agent, signal) {
        signal?.throwIfAborted();
        return get(agent?.session);
      },
    });
    process.env.DSH_HOME = this.home;
    delete process.env.DSH_WORKSPACE_ROOT;
  }

  async registry(globalWorkspace) {
    if (!this.ownsRegistry) return;
    const storage = await this.directory('.maple-data', '.dsh', 'storages');
    const file = join(storage, 'workspace.json');
    const registry = { global: { workspaceIds: globalWorkspace ? [globalWorkspace] : [] }, tables: { workspaces: Object.fromEntries(this.workspaces) } };
    const temporary = file + '.' + randomUUID() + '.tmp';
    await writeFile(temporary, JSON.stringify(registry), { mode: 0o600, flag: 'wx' });
    await rename(temporary, file);
    this.globalWorkspace = globalWorkspace;
  }

  update(raw) {
    if (raw === undefined) return Promise.resolve();
    if (!isPlainObject(raw)) throw Error('Invalid host context');
    const sessionId = raw.sessionId === '' ? '' : text(raw.sessionId, 'sessionId');
    if (sessionId && !normalizeScope({ sessionId })) throw Error('Invalid host context sessionId');
    const context = { sessionId };
    if (sessionId && raw.lastModelRequest !== undefined) {
      const config = modelRoute(raw.lastModelRequest);
      context.lastRequest = config ? Object.freeze({ config }) : null;
    }
    if (raw.contextTokens !== undefined) {
      if (!sessionId || !Number.isSafeInteger(raw.contextTokens) || raw.contextTokens < 0) throw Error('Invalid host context tokens');
      context.contextTokens = raw.contextTokens;
    }
    if (raw.model !== undefined) {
      if (!isPlainObject(raw.model)) throw Error('Invalid host context model');
      context.model = { id: text(raw.model.id, 'model.id') };
      if (raw.model.provider !== undefined) context.model.provider = text(raw.model.provider, 'model.provider');
      if (raw.model.contextWindow !== undefined) {
        const window = raw.model.contextWindow;
        if (!Number.isSafeInteger(window) || window <= 0) throw Error('Invalid host context window');
        context.model.contextWindow = window;
      }
    }
    if (raw.workspace !== undefined) {
      if (!isPlainObject(raw.workspace)) throw Error('Invalid host context workspace');
      const label = text(raw.workspace.label, 'workspace.label');
      context.workspace = { label, id: digest(raw.workspace.key === undefined ? label : text(raw.workspace.key, 'workspace.key')) };
    }
    const run = this.pending.then(async () => {
      const previous = this.contexts.get(sessionId);
      if (context.lastRequest && previous?.lastRequest &&
          JSON.stringify(context.lastRequest) === JSON.stringify(previous.lastRequest)) context.lastRequest = previous.lastRequest;
      const globalWorkspace = sessionId === '' ? context.workspace?.id : undefined;
      const globalChanged = this.globalWorkspace !== globalWorkspace;
      const workspaceChanged = previous?.workspace?.id !== context.workspace?.id ||
        previous?.workspace?.label !== context.workspace?.label;
      const sid = sessionId.startsWith('session-') ? sessionId : 'session-' + sessionId;
      if (sessionId && workspaceChanged) {
        for (const entry of this.workspaces.values()) entry.sessionIds = entry.sessionIds.filter(value => value !== sid);
      }
      if (workspaceChanged && context.workspace) {
        const { label, id } = context.workspace;
        const workspace = this.workspaces.get(id) ?? { path: await this.workspaceDirectory(id, leaf(label)), sessionIds: [] };
        workspace.title = label;
        if (sessionId) workspace.sessionIds.push(sid);
        this.workspaces.set(id, workspace);
      }
      if (globalChanged || workspaceChanged) await this.registry(globalWorkspace);
      this.contexts.set(sessionId, context);
      const usageChanged = previous?.contextTokens !== context.contextTokens ||
        previous?.model?.id !== context.model?.id || previous?.model?.provider !== context.model?.provider ||
        previous?.model?.contextWindow !== context.model?.contextWindow;
      return { sessionId, workspaceChanged, globalChanged, usageChanged };
    });
    this.pending = run.catch(() => {});
    return run;
  }

  get(sessionId) {
    const context = this.contexts.get(sessionId);
    return context ? structuredClone(context) : undefined;
  }

  requestHeader(sessionId) {
    return this.contexts.get(sessionId)?.lastRequest ?? undefined;
  }

  requestContext(sessionId) {
    const model = this.contexts.get(sessionId)?.model;
    if (!model) return undefined;
    return { model: model.id, ...(model.provider && { provider: model.provider }),
      ...(model.contextWindow && { contextWindow: model.contextWindow }) };
  }
}
