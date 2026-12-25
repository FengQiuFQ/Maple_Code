import { readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

export const codeartsDigests = Object.freeze({
  'lib/index.js': '1f20c6f80636259ded6dd3fa4d842ddfc4a6f03431038c7c054b4311854c0e88',
  'lib/core.mjs': 'd02da7e8a0898b13c42c59e56db8c6dc6dc27ac1fb361b0ee0e30dba7d22eabe',
  'lib/upstream-Cr5tUI75.mjs': '100fc493b4d5aad5f96cd3934e9957188b4a894880b3bf5aecec67638b314f69',
});

function between(source, begin, end) {
  const start = source.indexOf(begin);
  const stop = source.indexOf(end, start);
  if (start < 0 || stop <= start) throw Error('CodeArts release section missing');
  return source.slice(start, stop);
}

// Keep the release's settings callbacks and packaged parameter table. The
// provider activation, account documents, OAuth and keeper modules are omitted.
export function codeartsLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-go-codearts' || manifest.version !== '1.6.7'
      || manifest.main !== 'lib/index.js' || manifest.exports?.['.'] !== './lib/index.js'
      || manifest.exports?.['./package.json'] !== './package.json') return;
  const originals = Object.fromEntries(Object.keys(codeartsDigests)
    .map(file => [file, readFileSync(join(dir, file), 'utf8')]));
  if (Object.entries(codeartsDigests).some(([file, digest]) =>
    createHash('sha256').update(originals[file]).digest('hex') !== digest)) return;
  const index = originals['lib/index.js'];
  const core = originals['lib/core.mjs'];
  const upstream = originals['lib/upstream-Cr5tUI75.mjs'];
  let panels = between(index, '    // ── 自动任务面板：', '\n  })\n}\n// ── 积分与用量：');
  panels = panels
    .replace('const cred = await resolveCredential()\n            let models = []\n            if (cred !== null) {\n              try {\n                models = await fetchModelsCached(cred)\n              } catch (e) {\n                console.warn(\'[local-codearts] fetchModels failed:\', String(e?.message ?? e))\n              }\n            }', 'let models = []')
    .replace('const cred = await resolveCredential()\n              let all = []\n              if (cred !== null) {\n                try {\n                  all = await fetchModelsCached(cred)\n                } catch {}\n              }', 'let all = []')
    .replace('const cred2 = await resolveCredential()\n            let list2 = []\n            if (cred2 !== null) {\n              try {\n                list2 = await fetchModelsCached(cred2)\n              } catch {}\n            }', 'let list2 = []')
    .replace("refresh: () => { __modelCache = { at: 0, key: '', list: [] }; return { refresh: true } }", 'refresh: () => ({ refresh: true })')
    .replace('改完立即写入 provider。切换账号请回主面板。', '保存本地 CodeArts 配置。当前仅挂载配置与包内参数表。')
    .replace('Changes apply immediately. Switch accounts from the main panel.', 'Save local CodeArts configuration. Only configuration and the packaged parameter table are mounted.')
    .replace('点一行切换是否启用。上下文、并发、思考深度、看图等细节请回网页版。', '包内参数表；点一行保存模型选择。此表不表示当前服务可用。')
    .replace('Tap a row to enable or disable. Details live in the web card.', 'Packaged parameter table. Tap a row to save model selection. This table does not report service availability.');
  const projected = "import Schema from '@deepseek-ai/schemastery';\nimport * as core from './core.mjs';\n"
    + "export const name = 'dsh-go-codearts';\nexport const inject = [];\nlet settingsRef = null;\nconst CODEARTS_PROVIDER_ENTRY = 'dsh-go-codearts';\n"
    + between(index, 'function clip(text, limit)', '// 模型列表短时缓存：')
    + between(index, 'async function writeCodeartsConfigBatch(entries)', '/** 取当前账号的凭据')
    + between(index, 'const ZH_DESC = {', 'export async function apply(ctx, rawConfig)')
    + "export function apply(ctx) {\n  ctx.inject(['settings'], sctx => { settingsRef = sctx.settings; });\n  ctx.inject(['dshGo'], ctx => {\n"
    + panels + '\n  });\n}\n';
  const schema = between(core, 'const Config = z.object({', '\nfunction settingsCompatNamespace');
  const tableStart = upstream.indexOf('const FALLBACK_CODEARTS_MODELS = [');
  const tableEnd = upstream.indexOf('\n];', tableStart) + '\n];'.length;
  if (tableStart < 0 || tableEnd <= tableStart) throw Error('CodeArts parameter table missing');
  const transformed = {
    'lib/index.js': projected,
    'lib/core.mjs': 'import z from "@deepseek-ai/schemastery";\n' + schema
      + '\nexport { Config };\nexport { V as FALLBACK_CODEARTS_MODELS } from "./upstream-Cr5tUI75.mjs";\n',
    'lib/upstream-Cr5tUI75.mjs': upstream.slice(tableStart, tableEnd)
      + '\nexport { FALLBACK_CODEARTS_MODELS as V };\n',
  };
  return pinnedModules(dir, Object.fromEntries(Object.entries(codeartsDigests).map(([file, digest]) =>
    [file, { digest, replacements: [[originals[file], transformed[file]]] }])));
}
