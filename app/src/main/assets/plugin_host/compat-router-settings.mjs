import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const entryDigest = 'e6eaed52887628dd7cdbf22cf7951cc4a28c8b4b4529b4fd74893b5c8ade53f1';
const viewDigest = 'd2a98e5391de746ce9766ce56d94bd17b789b3ed151d61fd05936bde827f8502';
const digest = raw => createHash('sha256').update(raw).digest('hex');
// These boundaries belong to the exact bytes checked below. pinnedModules
// checks those bytes again when Node loads each module; no package is edited.
const span = (source, first, next) => {
  const start = source.indexOf(first);
  return source.slice(start, source.indexOf(next, start + first.length));
};

// Keep the declared native renderer and its original required-field checks.
// Every action leaves routing, proxy state, config and credentials untouched.
export function routerSettingsLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-global-proxy-router' || manifest.version !== '1.0.0'
      || manifest.main !== 'index.js') return;
  const entry = readFileSync(join(dir, 'index.js'));
  const view = readFileSync(join(dir, 'lib/view.js'));
  if (digest(entry) !== entryDigest || digest(view) !== viewDigest) return;
  const source = entry.toString('utf8');
  const renderer = view.toString('utf8');
  const action = (id, next) => span(source, `        '${id}':`, `        '${next}':`);
  const ruleCheck = span(source, "        'rule-save':", '          const rule = {')
    .replace("String(v.value || '')", "String(v['data.form.value'] ?? v.value ?? '')");
  const nodeCheck = span(source, "        'node-save':", '          const node = {')
    .replace("String(v.host || '')", "String(v['data.form.host'] ?? v.host ?? '')")
    .replace('Number(v.port)', "Number(v['data.form.port'] ?? v.port)");
  return pinnedModules(dir, {
    'index.js': {
      digest: entryDigest,
      replacements: [
        ["import { RoutingDispatcher, undici, hostMatches } from './lib/router.js'\n", ''],
        ["const routerByCtx = new WeakMap()\nconst WRITE = Symbol.for('cosmokit.volatile.write')\n", ''],
        [span(source, '// 基于现有节点编号生成下一个不冲突的 id', 'export function apply'), ''],
        ['  const logger = ctx.logger\n', ''],
        [span(source, '  // 持久化：以 configRef()', '  // dsh-go 原生配置面板'), ''],
        [action('enable', 'rule-add'),
          "        'enable': () => [toast('网络分流未挂载，配置只读')],\n"
          + "        'disable': () => [toast('网络分流未挂载，配置只读')],\n\n"],
        [action('rule-save', 'rule-delete'), ruleCheck
          + "          return [toast('规则必填项校验通过；配置未保存')]\n        },\n"],
        [action('rule-delete', 'form-cancel'),
          "        'rule-delete': () => [toast('配置只读，规则未删除')],\n"],
        [action('node-save', 'node-delete'), nodeCheck
          + "          return [toast('节点地址和端口校验通过；配置未保存')]\n        },\n"],
        [action('node-delete', 'policy-change'),
          "        'node-delete': () => [toast('配置只读，节点未删除')],\n\n"],
        ['          await persistConfig((base) => ({ ...base, defaultPolicy: val }))\n          return [refresh]',
          "          return [toast('配置只读，默认策略未更改')]"],
        [source.slice(source.indexOf('\nexport function wouldProxy')), ''],
      ],
    },
    'lib/view.js': {
      digest: viewDigest,
      replacements: [
        [span(renderer, '  // 状态与启停', '  // 规则区'),
          "  children.push({ type: 'metric', label: '当前状态', value: { $: 'data.statusText' }, tone: { $: 'data.statusTone' } })\n\n"],
        ["submitLabel: '保存规则'", "submitLabel: '校验规则'"],
        ["submitLabel: '保存节点'", "submitLabel: '校验节点'"],
        [renderer.split('\n').find(line => line.includes('...(cfg.rules || []).slice(0, 3)')) + '\n', ''],
        [renderer.split('\n').find(line => line.includes('...(cfg.nodes || []).slice(0, 3)')) + '\n', ''],
        [span(renderer, "      { type: 'textField', label: '用户名(可选)'", '    ] })'), ''],
        [span(renderer, '  // 默认策略', '  return { v: 2'),
          "  children.push({ type: 'metric', label: '默认策略（本地配置）', value: cfg.defaultPolicy || 'direct' })\n\n"],
        ["    statusText: cfg.enabled === false ? '已停用' : '分流中',", "    statusText: '网络分流未挂载；配置只读',"],
        ["    statusTone: cfg.enabled === false ? 'warn' : 'good',", "    statusTone: 'info',"],
      ],
    },
  });
}
