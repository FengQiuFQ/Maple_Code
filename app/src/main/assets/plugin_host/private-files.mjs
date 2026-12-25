import { constants } from 'node:fs';
import { lstat, open } from 'node:fs/promises';
import { isAbsolute, join, relative, resolve, sep } from 'node:path';
import { FsError, fsErrorFromErrno } from './vendor/dsh-fs.mjs';

const limit = 5 * 1024 * 1024;

// Targets are capabilities local to one plugin instance, not Android paths.
export function privateFileReader(context) {
  const targets = new WeakMap();
  const allowed = cwd => cwd === context.workingDirectory.defaultDirectory ||
    [...context.workspaces.values()].some(workspace => workspace.path === cwd);
  const denied = () => new FsError('File outside private workspace', 'FS_SANDBOX_DENIED');
  async function readBytes(target, signal, maxBytes) {
    signal?.throwIfAborted();
    const cwd = targets.get(target);
    if (!cwd || !allowed(cwd)) throw denied();
    if (!Number.isSafeInteger(maxBytes) || maxBytes < 0) throw new FsError('Invalid byte limit', 'FS_TOO_LARGE');
    const cap = Math.min(limit, maxBytes);
    let file;
    try {
      let path = cwd;
      if (!(await lstat(path)).isDirectory()) throw denied();
      for (const part of target.displayPath.split(sep)) {
        path = join(path, part);
        if ((await lstat(path)).isSymbolicLink()) throw denied();
      }
      file = await open(path, constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0) | (constants.O_NONBLOCK ?? 0));
      const info = await file.stat();
      if (!info.isFile()) throw new FsError('Not a regular file', 'FS_NOT_REGULAR_FILE');
      if (info.size > cap) throw new FsError('File exceeds byte limit', 'FS_TOO_LARGE');
      const bytes = Buffer.alloc(info.size);
      for (let offset = 0; offset < bytes.length;) {
        signal?.throwIfAborted();
        const { bytesRead } = await file.read(bytes, offset, bytes.length - offset);
        if (!bytesRead) throw new FsError('File changed during read', 'FS_STALE_VERSION');
        offset += bytesRead;
      }
      signal?.throwIfAborted();
      return bytes;
    } catch (error) {
      throw fsErrorFromErrno('read', target.displayPath, error);
    } finally {
      await file?.close();
    }
  }
  return Object.freeze({
    async resolve(path, { cwd = context.workingDirectory.defaultDirectory, signal } = {}) {
      signal?.throwIfAborted();
      if (!allowed(cwd) || typeof path !== 'string' || !path || path.includes('\0')) throw denied();
      const targetKey = resolve(cwd, path);
      const displayPath = relative(cwd, targetKey);
      if (!displayPath || isAbsolute(displayPath) || displayPath.split(sep).some(part => part.startsWith('.') || part.includes(':'))) throw denied();
      const target = Object.freeze({ targetKey, displayPath });
      targets.set(target, cwd);
      return target;
    },
    readBytes,
    async readText(target, signal) {
      const data = await readBytes(target, signal, limit);
      if (data.includes(0)) throw new FsError('Binary file, expected UTF-8', 'FS_NOT_TEXT');
      try { return new TextDecoder('utf-8', { fatal: true }).decode(data); }
      catch { throw new FsError('Invalid UTF-8', 'FS_NOT_TEXT'); }
    },
  });
}
