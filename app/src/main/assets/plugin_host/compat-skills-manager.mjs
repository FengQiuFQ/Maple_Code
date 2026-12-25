import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { pinnedEntry } from './pinned-entry.mjs';
export { withSkillWorkspace } from './skills-manager-hub.mjs';

// Keep the release's panel, forms, workspace selection and action handlers.
// Its CLI is normally spawned even for a read. Translate only the operations
// used by that panel into the private, in-process skill registry.
export function skillsManagerLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-go-skills-manager' || manifest.version !== '1.0.8' || manifest.main !== 'lib/index.js') return;
  const source = readFileSync(join(dir, 'lib/index.js'), 'utf8');
  const between = (start, end) => source.slice(source.indexOf(start), source.indexOf(end, source.indexOf(start)));
  return pinnedEntry(dir, '54f4e84f09ae94a7215866be1984c11d4b02506e2cafbd824e18841b9dd9a862', [
    ["import { spawn } from 'node:child_process'", `import { createManager } from ${JSON.stringify(new URL('./skills-manager-hub.mjs', import.meta.url).href)}
let manager`],
    ["const HUB = process.env.SKILL_HOME || join(process.env.HOME || '/root', '.skills-manager')",
      "const HUB = join(HOME, '.skills-manager')"],
    ['w.sessionIds.includes(sid)', "w.sessionIds.includes(sid.startsWith('session-') ? sid : 'session-' + sid)"],
    [between('function runCli(', 'async function cliJson('), 'const runCli = args => manager.cli(args)\n'],
    [between('function hubReady()', 'async function collect('), 'async function ensureHub() { return ensureCatalog() }\n'],
    ['export function apply(ctx) {', `export function apply(ctx) {
  manager = createManager(ctx, PKG_ROOT, HUB, ghProxy, workspaces)`],
    ["isEntry(join(w.path, '.dsh', 'skills', nm))", 'manager.enabled(nm, w.id)'],
    ['const isGlobal = isEntry(join(GLOBAL_SKILLS, nm))', 'const isGlobal = manager.enabled(nm)'],
    ["if (isEntry(join(cur.path, '.dsh', 'skills', nm))) {", 'if (manager.enabled(nm, cur.id)) {'],
    ['const on = isEntry(join(GLOBAL_SKILLS, nm))', 'const on = manager.enabled(nm)'],
    ["if (!nm || !path) return", "if (!nm || !path || path !== currentWorkspace(scope, workspaces())?.path) return"],
    ['v?.values?.proxyDraft', "v?.values?.['data.proxyDraft'] ?? v?.values?.proxyDraft"],
    ["'点技能行开关；装技能说「装个技能」。'", "'点技能行开关；导入请填写 GitHub SKILL.md 地址。'"],
    ['          proxyBlock,', `          ...(hasV2 ? [{ type: 'form', label: 'SKILL.md', submit: 'install', submitLabel: '保存',
            children: [{ type: 'textField', label: 'GitHub URL', bind: 'data.sourceUrl', placeholder: 'https://github.com/…/blob/…/SKILL.md' }] }] : []),
          proxyBlock,`],
    ['            proxyDraft: proxy,', "            sourceUrl: '', proxyDraft: proxy,"],
    [between("        'update-all': (scope, event)", '\n      },\n    })'), `        install: (scope, event) => transfer(scope, event.value?.values?.['data.sourceUrl'] ?? event.value?.values?.sourceUrl ?? ''),
        'update-all': scope => transfer(scope),`],
    ["  ctx.inject(['dshGo'], (ctx) => {", `  const transfer = (scope, input) => ({
    pending: { label: 'SKILL.md', timeoutMs: 24000 },
    result: async signal => {
      try {
        const updated = await manager.sync(input, signal)
        if (!updated.length) return { toast: '没有可更新的技能' }
        const data = await collect(scope)
        return { patch: { ...data, sourceUrl: '' }, toast: '已保存：' + short(updated.join('、'), 30) }
      } catch (error) {
        signal.throwIfAborted()
        return { toast: short(error.message, 90) }
      }
    },
  })
  ctx.inject(['dshGo'], (ctx) => {`],
  ]);
}
