import { pinnedModules } from './pinned-entry.mjs';

// dsh-go-rice-meter@1.2.1, MIT, xiawangao.
// SRI: sha512-LLtJTIktbwQcNMIBF5VZscPS6oIiKt148hxCrNnfjKEAWxJkmBO4aHrOdDON8R/5zgJm/0lBOi4earlsSEepYA==
// Keep the original event observers, pricing, ring buffer and day totals.
// Replace only the unavailable HTTP outlet with the real command registry.
// Balance resolution remains uncalled; live stream snapshots carry session IDs
// and are deliberately kept private to the original collector.
export function riceMeterLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-go-rice-meter' || manifest.version !== '1.2.1') return;
  return pinnedModules(dir, {
    'lib/index.js': {
      digest: '42238cd78ad2f3d4510d252d44ab5f2ad757146a1308ab9a6b932bdec734033c',
      replacements: [
        ["export const inject = ['webServer'];", "export const inject = ['commands'];"],
        [
          `  const route = { kind: 'exact', path: ROUTE, auth: 'required', handler };
  if (typeof ctx.effect === 'function') {
    ctx.effect(() => ctx.webServer.register(route), 'dsh-go-rice-meter: feed route');
  } else {
    ctx.webServer.register(route);
  }`,
          `  ctx.effect(() => ctx.commands.register({
    name: 'rice-meter',
    handler(invocation) {
      const raw = invocation.rawInput.trim();
      const value = raw === '' ? 0 : Number(raw);
      if (!Number.isFinite(value) || value < 0)
        return { kind: 'error', text: 'bad after' };
      const at = Date.now();
      return { kind: 'success', text: JSON.stringify({
        ok: true, now: at, seq: store.latest(), hits: store.after(Math.floor(value)),
        recent: store.recent(12), today: store.today(at), market: marketInfo(at),
      }) };
    },
  }), 'dsh-go-rice-meter: usage command');`,
        ],
      ],
    },
  });
}
