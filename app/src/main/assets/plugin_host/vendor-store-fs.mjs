// The pinned vendors.mjs uses exactly one exclusive UTF-8 write per temporary file.
// Permission mode disallows FileHandle.sync(); retain the original rename and cleanup.
import { constants, open as openFile } from 'node:fs/promises';
import { basename, dirname } from 'node:path';
export * from 'node:fs/promises';

export async function open(path, flags, mode) {
  if (typeof path !== 'string' || flags !== 'wx' || mode !== 0o600 ||
      dirname(path) !== process.env.DSH_HOME || !/^\.imagegen-vendors\.json\.\d+\.\d+\.\d+\.tmp$/u.test(basename(path))) {
    return openFile(path, flags, mode);
  }
  const handle = await openFile(path, constants.O_CREAT | constants.O_WRONLY | constants.O_EXCL |
    (constants.O_SYNC ?? 0) | (constants.O_NOFOLLOW ?? 0), mode);
  let expected;
  return {
    async writeFile(data, encoding) {
      await handle.writeFile(data, encoding);
      expected = Buffer.byteLength(data, encoding);
    },
    async sync() {
      const info = await handle.stat();
      if (!info.isFile() || info.size !== expected) throw Error('Incomplete vendor store write');
    },
    close: () => handle.close(),
  };
}
