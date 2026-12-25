import { pinnedEntry, pinnedModules } from './pinned-entry.mjs';

// dsh-free-balance-display@0.1.0, MIT (2026 contributors).
// Original archive SRI: sha512-vy5y7QaXww0itim2Ujz9OE7G0KsEFYnS0n048Xyox0gqP5HMw92piuN78++Q7UIe/5mIZFZPBwaqOG1RCjJtOw==
// The fourth allSettled result is check-in metadata, not a balance row.
// Adapt only these exact source bytes during import; installed files stay intact.
const digest = 'a399ccb570ae429960fdd13d26c035b7a887eb3f274769c59e124125c7b1c69f';
const original = 'for (let i = 0; i < results.length; i++) {';
const corrected = 'for (let i = 0; i < results.length - 1; i++) {';

export function balanceLoadHook(dir, manifest) {
  if (manifest.name === 'dsh-go-api-balance' && manifest.version === '0.7.9') {
    // FileHandle.sync is disabled in permission mode. Synchronize the exclusive
    // write instead and verify it before the original directory checks/rename.
    return pinnedModules(dir, {
      'lib/config.js': {
        digest: '7a08cc11d749df074b9273aa529db187b01c636d0860475af5bc0e37e39bcb6f',
        replacements: [
          ["fs.open(tmp, 'wx', 0o600)", 'fs.open(tmp, fsConstants.O_CREAT | fsConstants.O_EXCL | fsConstants.O_WRONLY | fsConstants.O_SYNC, 0o600)'],
          ['await handle.sync()', "const info = await handle.stat()\n      if (!info.isFile() || info.size !== Buffer.byteLength(data)) throw Error('Incomplete configuration write')"],
        ],
      },
    });
  }
  if (manifest.name !== 'dsh-free-balance-display' || manifest.version !== '0.1.0') return;
  return pinnedEntry(dir, digest, [[original, corrected]]);
}
