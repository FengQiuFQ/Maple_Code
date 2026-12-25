import { pinnedModules } from './pinned-entry.mjs';

export const anysearchEntryDigest = '410f1f7bb2410c5e53dbaacebcd430f46b15c6935770c7eb5d3da388a80e76ac';

// @anysearch/anysearch-dsh@0.2.0, MIT, AnySearch Team.
// The shared Web host supplies web_fetch after provider registration. Keep
// the package's own providers, status, invalidation and independent tools.
export function anysearchLoadHook(dir, manifest) {
  if (manifest?.name !== '@anysearch/anysearch-dsh' || manifest.version !== '0.2.0'
      || manifest.main !== 'lib/index.js') return;
  return pinnedModules(dir, {
    'lib/index.js': {
      digest: anysearchEntryDigest,
      replacements: [
        ["import { applyWebFetchTool, DEFAULT_FETCH_MAX_OUTPUT_CHARS, DEFAULT_WEB_TOOL_TIMEOUT_MS, inject as TOOL_WEB_INJECT, } from '@deepseek-ai/dsh-tool-web';\n", ''],
        ["    if (!hasTool(ctx, 'web_fetch')) {\n        registerFallbackFetch(ctx);\n    }\n", ''],
        ["export const Config = z.object({", "export const Config = z.object({\n    apiKey: z.string().role('secret'),"],
      ],
    },
  });
}
