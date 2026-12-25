import { pinnedModules } from './pinned-entry.mjs';

export function purgeLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-purge-community' || manifest.version !== '1.8.24' ||
      manifest.main !== 'lib/index.js' || manifest.exports?.['.']?.default !== './lib/index.js') return;
  const descriptor = 'desc = Object.getOwnPropertyDescriptor(prompt, "assemble");';
  return pinnedModules(dir, {
    // The service is frozen. Keep the supported assembly event instead of retrying a property write.
    'lib/identity.js': {
      digest: '4a503dd22ce8aa5be540bffa8fe806150d5e960be2643005b276381f28b83661',
      replacements: [[descriptor, descriptor + '\n    if (desc?.configurable === false) return NOOP_DISPOSE;']],
    },
    // The installed manifest is beside the loaded module, not in a desktop profile's node_modules.
    'lib/index.js': {
      digest: '4aa94958c151b2c730b54c9b6345fcbae9ae3252b960e60224cc15c744ec6285',
      replacements: [['readInstalledVersion: () => updater.installedVersion(updateHome),',
        'readInstalledVersion: () => updater.localVersion(),']],
    },
  });
}
