import { pinnedModules } from './pinned-entry.mjs';

// This release replaces loop-owned requests through ctx.llm.stream. Usage
// events arrive after dispatch, so retain its native feeds without pretending
// that the read-only model catalog supplies that missing inference service.
export function xiaoyuLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-xiaoyu-go' || manifest.version !== '1.0.1'
      || manifest.main !== './lib/index.js' || manifest.exports?.['.'] !== './lib/index.js') return;
  return pinnedModules(dir, {
    'lib/index.js': {
      digest: 'f47e2c303a6fac51fcc45d90094caa8299f2edd6602fc6709a7d346eaf57a02f',
      replacements: [
        ["import {CloudPrompts, CloudError, dataDirectory} from './cloud.js';", "import {CloudError} from './cloud.js';"],
        ["export const inject = ['llm'];", 'export const inject = [];'],
        ["  const engine = ctx.llm ? await import('@deepseek-ai/dsh-llm') : null;\n  mount(ctx, engine, new CloudPrompts(dataDirectory()));",
          '  mount(ctx, null, null);'],
        ["  off: ['小鱼 · 已关闭', 'Xiaoyu · Off'],",
          "  off: ['小鱼 · 已关闭', 'Xiaoyu · Off'],\n  unconnected: ['小鱼 · 提示词替换未接通', 'Xiaoyu · Not connected'],"],
        ["      update(id, {kind: 'off'});", "      update(id, {kind: 'off', model: observed.get(id)?.model});"],
        ['    if (!choices.has(id) && choices.size >= 256) {',
          `    if (!engine) {
      update(id, {kind: 'unconnected', model: observed.get(id)?.model});
      return {toast: localized(en, '提示词替换尚未接通', 'Prompt replacement is not connected')};
    }
    if (!choices.has(id) && choices.size >= 256) {`],
        ['  if (engine) {',
          `  ctx.on('session/event', (session, event) => {
    if (event.type !== 'request/context' || !validSession(session?.id)) return;
    const model = modelId(event.data?.model);
    if (model) update(session.id, {kind: observed.get(session.id)?.kind ?? 'off', model});
  });

  if (engine) {`],
        ["'请先在 DSH-Go 本机终端登录陌海账号并绑定设备。', 'Sign in and bind this device in the DSH-Go local terminal.'",
          "'最近模型来自本会话收到的请求事件。提示词替换尚未接通。', 'The latest model comes from this chat’s received request events. Prompt replacement is not connected.'"],
      ],
    },
  });
}
