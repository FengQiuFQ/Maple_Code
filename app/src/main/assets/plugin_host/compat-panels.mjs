import { pinnedEntry, pinnedModules } from './pinned-entry.mjs';

export function panelLoadHook(dir, manifest) {
  if (manifest.name === 'dshgo-daily-brief' && manifest.version === '1.0.0') {
    // Native changes carry {bind, value}; scalar args are not form submissions.
    return pinnedEntry(dir, '9622f0cd8c56b23b99ef3f393f49d1ac565dde0869b20652e62551bf14b636a8', [
      ["onChange: { id: 'typed', args: { $: 'data.topic' } },", "onChange: 'typed',"],
      ["onChange: { id: 'typed', args: { $: 'data.topic2' } },", "onChange: 'typed',"],
      ["const val = String(event?.value ?? '').trim()", "const val = String(event?.value?.value ?? event?.value ?? '').trim()"],
    ]);
  }
  if (manifest.name === 'dsh-go-exam-helper' && manifest.version === '1.7.15') {
    return pinnedEntry(dir, '9d18783bc231c63393c8286bc3f4d346cf1ea786b59a0bfbfe8947a45d56b956', [
      ["const raw = event && event.value\n  let p = ''",
        "const raw = event?.value?.values?.['data.manualPath'] ?? event?.value\n  let p = ''"],
    ]);
  }
  if (manifest.name === 'dsh-model-dial' && manifest.version === '0.2.0') {
    // The route cache can outlive a resize or be shared by two different sessions.
    return pinnedEntry(dir, '3c3c2484847a4246fbea17ab90a85be643c5e1ecbda59e123ba70d873e599050', [
      ['const window = (info &&', 'const window = selection.contextWindow || (info &&'],
      ['(cached && cached.info &&', 'selection.contextWindow || (cached && cached.info &&'],
    ]);
  }
  if (manifest.name === 'dsh-usage-dock' && manifest.version === '1.0.0') {
    // With no web server, the module returns before initializing strip observers.
    // Preserve settings.update and cache invalidation, not the unbound callback.
    return pinnedModules(dir, {
      'index.js': {
        digest: '1a2045a9331840f101489e1aeb82d34d2d7543a531a98c996a196cfdc3b38847',
        replacements: [
          ['markStripConfigDirty()\n      void Promise.resolve()',
            'if (ctx.webServer == null) return\n      markStripConfigDirty()\n      void Promise.resolve()'],
        ],
      },
    });
  }
}
