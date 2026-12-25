import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const digests = {
  'package.json': '6133f7850e0c62886f1399addca2ae1f00d7c0be5bb74a7bc75e53aaeec932b0',
  'cordis.patch.yml': 'b515abe2ec88eb6343e56d18d6b11cf59d73506595b2684628cac40a3428f370',
  'plugin.js': '729c2f611767fdc242a01f18bf661c4ae6de57006894a77847d15c16b8c9179c',
  'adapter.mjs': 'f8a5dcf7337da0c7a9acadc4654a89d04293327fc5504008393cd3f691cec12d',
  'call-policy.mjs': '16a9674940fbd04802201fb6bf64a273843629cd62dfc5d8f54b4747adad933b',
  'carrier.mjs': '16cdcc96be17430e87e727fe32bbd1896cebe0fc7c1112c7676b565abee0b472',
  'identity.mjs': '20e2efbd339ea2bca2495c7dd14dc69996cd44c741dc224cb81f0e3172bb243f',
  'local-http.mjs': 'd97b2c0ca71e75138810f5d353d4b092f602c0f08324ab9b81dfd66fb54e0890',
  'manager.mjs': 'c6cce5e991501056cfba95beef2dc7ab49023ea940773a696f3c86f7b700545e',
  'native-panel.mjs': 'd86edcb602ee18377e2b2928399c71f39891708b765f787b83137bc911909d97',
  'proactive.mjs': '6a680d7d6545b137bb17572b036ab75f57ff6e3834ef9c7c26f5eae30bbf3b2d',
  'relay.mjs': '03ac39aba3179df196438ef9fab4c49bfe595bbb4d257bf31556ad9bd6cf0607',
  'speech.mjs': 'a7cc90405dcf24b37dbf4a06cabb86dcb4a3fc41aaaacb0454893d539ce00c96',
};

// The native panel talks to LocalManager directly; the browser's five HTTP
// routes are not required. Keep the release's loopback proof and user pairing.
export async function live2dLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-go-live2d-call' || manifest.version !== '0.2.19'
      || manifest.exports?.['.'] !== './plugin.js' || manifest.main !== 'plugin.js') return;
  for (const [file, hash] of Object.entries(digests)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== hash) return;
  }
  return pinnedModules(dir, {
    'plugin.js': { digest: digests['plugin.js'], replacements: [
      ['export function apply(ctx, _config = {}, options = {}) {', `export function apply(ctx, _config = {}, options = {}) {
  if (!ctx.connection || !ctx.credentials || !ctx.sessionController || !ctx.llm) {
    const storage = ctx.dshGo.storage;
    const key = name + '/local-phone';
    const manager = new LocalManager(ctx.sessionController, {
      read: () => storage.get(key),
      save: payload => storage.set(key, payload),
    }, {
      getSpeechController: () => ctx.speechController,
      getProactiveRoute: () => ctx.agentDefaultModel && ctx.llm ? defaultTextModel(ctx) : undefined,
      inspectModel: ctx.llm?.resolveModelInfo?.bind(ctx.llm),
    });
    ctx.on('dispose', () => manager.dispose());
    registerNativePanel(ctx.dshGo, manager);
    void manager.restore();
    return;
  }`],
    ] },
    'relay.mjs': { digest: digests['relay.mjs'], replacements: [
      // A verified link is not an inference grant. Reject a text frame before
      // creating a job when there is no session controller to run the turn.
      ['if (this.seen.size >= 4096 || this.jobs.size >= 32) {',
        'if (!this.adapter.controller || this.seen.size >= 4096 || this.jobs.size >= 32) {'],
    ] },
  });
}
