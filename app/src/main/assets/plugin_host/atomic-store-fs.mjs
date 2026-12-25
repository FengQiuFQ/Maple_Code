// Only used by the two pinned atomic-store modules selected in host.mjs.
// Node permission mode rejects fsyncSync even for a package-owned temp file.
// Use synchronous writes on Linux, verify the complete file, and leave the
// store's original close/rename and error handling in charge of publication.
import * as fs from 'node:fs';
export * from 'node:fs';

const writes = new Map();
export function openSync(path, flags, mode) {
  if (typeof path !== 'string' || !/\.tmp(?:-[\w-]+)?$/u.test(path) || !['w', 'wx'].includes(flags)) {
    return fs.openSync(path, flags, mode);
  }
  const c = fs.constants;
  const fd = fs.openSync(path, c.O_WRONLY | c.O_CREAT | c.O_TRUNC | (flags === 'wx' ? c.O_EXCL : 0) |
    (c.O_SYNC ?? 0) | (c.O_NOFOLLOW ?? 0), mode);
  writes.set(fd, 0);
  return fd;
}

export function writeSync(fd, buffer, offset, length) {
  if (!writes.has(fd)) return fs.writeSync(...arguments);
  const count = fs.writeSync(fd, buffer, offset, length);
  if (count !== length) throw Error('Incomplete temporary store write');
  writes.set(fd, writes.get(fd) + count);
  return count;
}

export function fsyncSync(fd) {
  if (!writes.has(fd)) return fs.fsyncSync(fd);
  const info = fs.fstatSync(fd);
  if (!info.isFile() || info.size !== writes.get(fd)) throw Error('Incomplete temporary store file');
}

export function closeSync(fd) {
  writes.delete(fd);
  return fs.closeSync(fd);
}
