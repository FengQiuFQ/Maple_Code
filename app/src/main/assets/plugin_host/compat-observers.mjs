import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const releases = {
  'dsh-go-status-overview': ['0.1.2', 'lib/index.js', '8e892f4fa1acbcd36df2855166524ac75cffcdac675c7015203cd3ab65f2d914'],
  'dsh-privacy': ['1.0.0', 'index.js', '40df1c226dd9c060813cb710c8c363ca72fe81f73cf88949bcda48c18d640956'],
  'dsh-permission-rules': ['0.10.2', 'lib/index.js', '84adeef6e9cf94bb9744885d154bddad3c196a72cd1dd7dc2c585ebe60e89ad4'],
};

// Only known original blocks are selected; pinnedModules checks the digest
// again at load time and leaves all installed files untouched.
export async function observersLoadHook(dir, manifest) {
  const release = releases[manifest.name];
  if (!release || manifest.version !== release[0]) return;
  const [, file, digest] = release;
  if (manifest.name === 'dsh-go-status-overview') {
    if (manifest.main !== 'lib/index.js') return;
  } else if (manifest.name === 'dsh-privacy') {
    if (manifest.exports?.['.'] !== './index.js') return;
  } else if (manifest.main !== './lib/index.js' || manifest.exports?.['.']?.default !== './lib/index.js') return;
  const bytes = await readFile(join(dir, file));
  if (createHash('sha256').update(bytes).digest('hex') !== digest) return;
  const source = bytes.toString('utf8');
  const replacements = [];
  const block = (from, until, after) => {
    const start = source.indexOf(from);
    const end = source.indexOf(until, start + from.length);
    if (start < 0 || end < 0 || source.lastIndexOf(from) !== start) throw Error('Unexpected observer source block');
    replacements.push([source.slice(start, end), after]);
  };

  if (manifest.name === 'dsh-go-status-overview') {
    replacements.push(["import fs from 'node:fs'\n", ''],
      ["import os from 'node:os'\n", ''],
      ["import path from 'node:path'\n", ''],
      ["import { spawnSync } from 'node:child_process'\n", ''],
      ["import { DatabaseSync } from 'node:sqlite'\n", '']);
    block('const HOME = process.env.DSH_HOME', 'const QWEN_PORT =', '');
    block('const NODE_BIN =', 'const BEIJING_OFFSET =', '');
    block('function readPricing() {', '\nfunction resolvePrice(', 'function readPricing() { return {} }\n');
    block('const ROW_SQL = [', 'function queryRows(sessionId, since) {', '');
    block('function queryRows(sessionId, since) {', '\nfunction aggregate(', `const receivedUsage = new Map()
let usageTruncated = false
function retainUsage(session, event) {
  const sid = session && session.id
  if (!sid || !event) return
  const entry = receivedUsage.get(sid) || { events: [] }
  receivedUsage.delete(sid)
  if (event.type === 'request/context') {
    entry.config = { provider: event.data?.provider, model: event.data?.model }
  }
  const u = event.type === 'assistant/message' ? event.data?.usage : undefined
  const route = event.data?.message?.source || entry.config || {}
  const row = u ? { sid, ts: event.time, provider: route.provider, model: route.model,
    input: u.inputTokens, output: u.outputTokens, cacheRead: u.cacheReadTokens, cacheWrite: u.cacheWriteTokens } : null
  entry.events.push(row)
  if (entry.events.length > 128) { entry.events.shift(); usageTruncated = true }
  receivedUsage.set(sid, entry)
  if (receivedUsage.size > 64) { receivedUsage.delete(receivedUsage.keys().next().value); usageTruncated = true }
}
function queryRows(sessionId, since) {
  return [...receivedUsage.values()].flatMap(entry => entry.events)
    .filter(row => row && (row.ts >= since || row.sid === sessionId))
}
`);
    replacements.push([
      "  if (!Number.isFinite(n)) return '—'",
      "  if (!Number.isFinite(n) || unpriced > 0) return '—'",
    ]);
    block('  let note\n  if (!fs.existsSync(DB_FILE))', '\n  return {\n    todayCost:', `  const note = en
    ? 'Received usage metadata only; up to 128 events per session and 64 active sessions. ' + (usageTruncated ? 'Older events were removed. ' : '') + 'Prices are not reported.'
    : '仅统计收到的用量元数据；每会话最近 128 条事件、最近 64 个活跃会话。' + (usageTruncated ? '较早事件已移出。' : '') + '价格未回传。'
`);
    // Keep the release's TCP probe, refresh action and polling lifetime. A
    // listener alone does not establish which route an Android model uses.
    block('function runQwenCtl(cmd) {', '\nexport function apply(ctx)', `async function qwenPayload(en) {
  const port = await probeQwen()
  const value = port ? (en ? 'Listening' : '监听中') : (en ? 'Closed' : '未监听')
  const cap = '127.0.0.1:' + QWEN_PORT
  return { value, cap, tone: port ? 'good' : 'muted', stateLabel: cap + ' · ' + value,
    items: [{ label: en ? 'Proxy port' : '代理端口', value: String(QWEN_PORT) }],
    note: en ? 'This checks the local port only, not the model route.' : '仅检测本地端口，未核实模型请求的实际路由。' }
}
`);
    block('        if (!hasQwen()) {', "\n        return {\n          v: 2, type: 'stack', title: en ? 'Qwen cleaning'", '');
    block("              { label: en ? 'Enable' : '启用', action: 'on'", "              { label: en ? 'Refresh' : '刷新', action: 'refresh'", '');
    block("        on: () => { const r = runQwenCtl('on');", '        refresh: () => ({ refresh: true }),', '');
    replacements.push([
      "        const header = typeof session.requestHeader === 'function' ? session.requestHeader() : undefined\n        if (header && header.config && typeof header.config === 'object') config = header.config",
      "        const header = typeof session.requestHeader === 'function' ? session.requestHeader() : undefined\n        if (header && header.config && typeof header.config === 'object') config = header.config\n        else config = receivedUsage.get(sid)?.config || {}",
    ]);
    block('    const hasLedger = () =>', '    const hasBody = () =>',
      '    const hasLedger = () => [...receivedUsage.values()].some(entry => entry.events.some(Boolean))\n');
    block('    const hasQwen = () =>', '\n\n    const bodyPayload =', "    const hasQwen = () => typeof net.connect === 'function'");
    replacements.push([
      "      const type = event && event.type\n      if (type !== 'request/header' && type !== 'model/selection') return",
      "      retainUsage(session, event)\n      const type = event && event.type\n      if (type !== 'request/header' && type !== 'model/selection' && type !== 'request/context' && type !== 'assistant/message') return",
    ], [
      "'No usage ledger yet — install and enable dsh-bottom-info-bar.' : '还没有用量账本；安装并启用 dsh-bottom-info-bar 后这里会有数据。'",
      "'No usage metadata received yet.' : '尚未收到用量元数据。'",
    ]);
  } else if (manifest.name === 'dsh-privacy') {
    // The isolated plugin process does not own Android's HTTP dispatcher.
    // Retain the original configured TCP probe and expose its actual result.
    replacements.push([
      'Route every outbound HTTP(S) request through the Tor proxy.',
      'Check the Tor proxy on startup. This does not route model requests.',
    ], [
      'Number(url.port || 80)', "Number(url.port || (url.protocol === 'https:' ? 443 : 80))",
    ], [
      'throw new Error(`torProxyUrl is not a valid URL: ${JSON.stringify(raw)}`)',
      "throw new Error('torProxyUrl is not a valid URL')",
    ]);
    block('  noProxy: z.string()', '  redactStrings: z.array(', '');
    block('/**\n * Install Tor egress for the whole process.', '/** Failures already reported,', `async function checkProxy(config) {
  const reachable = await proxyReachable(parseProxyUrl(field(config.torProxyUrl)))
  return (reachable ? 'Proxy port reachable.' : 'Proxy port unreachable.') + ' Model routing was not changed.'
}

`);
    block('  if (!field(config.tor)) {', '\n}\n', `  ctx.commands.register({
    name: 'privacy-proxy-status',
    description: 'Check connectivity to the configured Tor proxy',
    handler: () => checkProxy(config),
  })
  if (!field(config.tor)) return
  try {
    notify(ctx, 'info', await checkProxy(config))
  } catch (error) {
    notify(ctx, 'error', error.message)
  }`);
  } else {
    // Keep the original runtime, rules, approvals, quotas, and monotonic guard.
    // The original catch already records proxyError and fails closed. Widen
    // its scope to include NetworkProxy construction and registration failures.
    replacements.push([
      '\t\tthis.captureAmbientUpstream();\n\t\tconst proxy = new NetworkProxy({',
      '\t\tthis.captureAmbientUpstream();\n\t\ttry {\n\t\tconst proxy = new NetworkProxy({',
    ], [
      '\t\ttry {\n\t\t\tconst port = await proxy.start();',
      '\t\t\tconst port = await proxy.start();',
    ]);
  }
  return pinnedModules(dir, { [file]: { digest, replacements } });
}
