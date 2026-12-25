import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const releases = {
  '@undertale11121/dsh-phone-bridge@0.6.20': ['web/index.js', phone,
    '6b448dd41f96b91c6954453e8db81afbf82d4ab0a69d80ea3d3e8d77a37ea720',
    'deb4f1c12e3f7679fdd58f39345a29037264face010d69fccbe095da30dd84d0'],
  'dsh-remote-bridge@4.4.0': ['lib/index.js', remote,
    'b1e535aa136ee0378a782895a71e18dc2b4fba420bf6e711ceaf3851c7b918a9',
    'e1ff35258a0e4456543d42796956b7b88e9364a14b9bbca50da194173202c14c'],
  'dshgo-vmbridge@1.0.0': ['lib/index.js', vm,
    '8f9ab092c5f31a0325b47c5d5177d93d4dddbdd59b446a821a8902c134fdcdeb',
    '0c1c12d08efeb516cf3af1d4cb7dfdabf6b86f22788c16aeb1d692cae60aa658'],
};

// Bind to an existing bridge only. Never start a desktop listener, edit an
// engine profile or spawn adb in the plugin process.
export async function remoteServicesLoadHook(dir, manifest) {
  const release = releases[manifest.name + '@' + manifest.version];
  if (!release) return;
  const [file, adapt, identity, digest] = release;
  const bytes = await readFile(join(dir, file));
  if (createHash('sha256').update(await readFile(join(dir, 'package.json'))).digest('hex') !== identity ||
      createHash('sha256').update(bytes).digest('hex') !== digest) return;
  const src = bytes.toString('utf8');
  function section(first, last) {
    const start = src.indexOf(first), end = src.indexOf(last, start + first.length);
    if (start < 0 || end < 0) throw Error('Missing bridge release section');
    return src.slice(start, end);
  }
  return pinnedModules(dir, { [file]: { digest, replacements: [[src, adapt(section)]] } });
}

function phone(section) {
  // The desktop receiver authenticates /collab via x-phone-auth, not
  // body.auth. A POST for a missing link creates a session even for off=true.
  return `import { linkPhone } from ${JSON.stringify(import.meta.url)};
export const inject = ['tools'];
export const Config = { type: 'object', properties: {
  url: { type: 'string' }, token: { type: 'string', format: 'password', writeOnly: true }
} };
${section('const HOST_TOOL_OUTPUT = {', '// defineTool ')}
${section('function installPhoneLinkTool(ctx)', 'function installHostTools(ctx)')}
let phoneLinkToolRun;
export function apply(ctx, config) {
  phoneLinkToolRun = (args, exec) => linkPhone(config, args, exec);
  installPhoneLinkTool(ctx);
}`;
}

export async function linkPhone(config, args, exec) {
  const phoneId = exec.agent?.session?.id;
  if (!phoneId) throw Error('A current chat is required');
  if (!config.url || !config.token) throw Error('Configure the paired desktop URL and token');
  const url = new URL(config.url);
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password ||
      url.pathname !== '/' || url.search || url.hash) throw Error('Invalid desktop URL');
  const signal = AbortSignal.any([exec.signal, AbortSignal.timeout(15000)]);
  const auth = Buffer.from(JSON.stringify({ k: 'token', token: config.token })).toString('base64');
  const request = async body => {
    const response = await fetch(new URL('/collab', url), {
      signal, redirect: 'error', headers: { 'x-phone-auth': auth, 'content-type': 'application/json' },
      ...(body && { method: 'POST', body: JSON.stringify(body) }),
    });
    if (!response.ok) throw Error('Desktop HTTP ' + response.status);
    const value = await response.json();
    if (value?.ok !== true) throw Error('Desktop rejected link request');
    return value;
  };
  const off = args.off === true;
  const linked = value => Object.values(value.links ?? {}).some(row => row?.phoneId === phoneId);
  if (off && !linked(await request())) return { ok: true, text: 'No desktop link for this chat.' };
  const result = await request({ phoneId, off });
  if (result.pending) return { ok: true, text: 'Desktop chat creation pending.' };
  if (!result.links || linked(result) === off) throw Error('Desktop did not confirm link change');
  return { ok: true, text: off ? 'Desktop link removed.' : 'Desktop link saved.' };
}

function remote(section) {
  return `import { monitorRemote } from ${JSON.stringify(import.meta.url)};
export const inject = ['dshGo'];
export const Config = { type: 'object', properties: { port: { type: 'integer', minimum: 1, maximum: 65535 } } };
${section('const QR_ASSETS = [', 'const POLL_MS =')}
${section('const WORDINGS = {', 'function copyText(')}
${section('function truncate(text, max)', '/**')}
export function apply(ctx, config) { monitorRemote(ctx.dshGo, config.port, { stripData, accessView, accessData }); }`;
}

// Use only read-only endpoints of an already running, local bridge. The
// desktop owns its pairing flow, root permissions, listeners and tunnels.
export function monitorRemote(go, port, api) {
  const endpoint = 'http://127.0.0.1:' + port;
  const feeds = new Set();
  let state, error;
  const observe = render => (_scope, emit, caps) => {
    const push = () => emit(render(caps?.locale));
    feeds.add(push);
    push();
    return () => feeds.delete(push);
  };
  const read = async (path, signal) => {
    const res = await fetch(endpoint + path, { signal, redirect: 'error' });
    if (!res.ok) throw Error('Bridge HTTP ' + res.status);
    return res.json();
  };
  const refresh = async () => {
    try {
      if (!Number.isInteger(port) || port < 1 || port > 65535) throw Error('Invalid bridge port');
      const signal = AbortSignal.timeout(1800);
      const health = await read('/api/v1/healthz', signal);
      if (!health.ok || health.version !== 'v1' || !health.pluginVersion) throw Error('Invalid bridge response');
      const info = await read('/manage/status', signal);
      if (!Array.isArray(info.devices) ||
          info.devices.some(d => typeof d?.name !== 'string') || !Array.isArray(info.roots) ||
          info.port !== port || typeof info.host !== 'string' || typeof info.remoteEnabled !== 'boolean')
        throw Error('Invalid bridge status');
      state = { host: info.host, port, remoteEnabled: info.remoteEnabled, devices: info.devices,
        rootCount: info.roots.length, endpoints: [endpoint], now: Date.now() };
      error = undefined;
    } catch (cause) { state = undefined; error = cause.message; }
    for (const push of feeds) push();
    return { refresh: true };
  };
  go.panel('access', {
    view(_scope, caps) {
      const view = api.accessView(caps?.locale);
      const [status, metrics, address] = view.children;
      address.items = address.items.slice(0, 2);
      const buttons = view.children.find(node => node.type === 'actions');
      buttons.items = buttons.items.filter(item => item.action === 'copy');
      buttons.items.unshift({ label: '↻', action: 'refresh' });
      view.children = [status, metrics, address, buttons];
      return view;
    },
    data: observe(locale => {
      const data = state && api.accessData(state, locale);
      return { statusTone: error ? 'bad' : 'info', statusText: error ?? endpoint, port: String(port),
        listen: data?.listen ?? '—', endpoint, deviceCount: data?.deviceCount ?? '—', rootCount: data?.rootCount ?? '—' };
    }),
    actions: { refresh, copy: () => ({ copy: endpoint }) },
  });
  go.strip('remote', observe(locale => state ? api.stripData(state, locale)
    : { text: '127.0.0.1:' + port, icon: 'server', tone: error ? 'warn' : 'muted' }));
}

function vm(section) {
  const view = section('      view: (scope, caps) => {', '      data: (scope, emit, caps)')
    .replace(/^[^\n]+(?:data\.os|data\.root|action: 'devices')[^\n]*\n/gm, '')
    .replace("en ? 'Connect & save' : '连接并保存'", "en ? 'Check & save' : '检查并保存'");
  return `import { monitorVm } from ${JSON.stringify(import.meta.url)};
export const inject = ['tools', 'dshGo'];
${section('const objSchema = {', 'const dbgFile =')}
${section('  function pickPort(event)', "  ctx.inject(['dshGo']")}
export async function apply(ctx) {
  await monitorVm(ctx, { pickPort, output: { schema: objSchema, render }, ${view} });
}`;
}

// Ask an existing local adb server about just the selected emulator. No
// enumeration, connection attempts to guests or privileged shell commands.
async function adbState(port, signal) {
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw Error('Invalid ADB port');
  const { createConnection } = await import('node:net');
  const command = 'host-serial:127.0.0.1:' + port + ':get-state';
  const socket = createConnection({ host: '127.0.0.1', port: 5037,
    signal: AbortSignal.any([AbortSignal.timeout(1500), ...(signal ? [signal] : [])]) });
  try {
    socket.write(command.length.toString(16).padStart(4, '0') + command);
    let reply = Buffer.alloc(0);
    for await (const bytes of socket) {
      reply = Buffer.concat([reply, bytes]);
      if (reply.length < 8) continue;
      const head = reply.toString('ascii', 0, 8);
      if (!/^(?:OKAY|FAIL)[a-fA-F0-9]{4}$/.test(head)) break;
      const size = parseInt(head.slice(4), 16);
      if (size > 1024 || !size) break;
      if (reply.length < 8 + size) continue;
      const value = reply.toString('utf8', 8, 8 + size);
      if (head.startsWith('FAIL')) throw Error(value);
      return value;
    }
    throw Error('Invalid ADB server response');
  } finally { socket.destroy(); }
}

export async function monitorVm(ctx, api) {
  const go = ctx.dshGo;
  let port = await go.storage.get('vmbridge.port');
  let state;
  const feeds = new Set();
  const refresh = async (selected = port, signal) => {
    let current;
    try {
      current = await adbState(selected, signal);
      if (selected !== port) {
        await go.storage.set('vmbridge.port', selected);
        port = selected;
      }
      state = current;
      return current;
    } catch (error) {
      if (port === selected) state = error.message;
      throw error;
    } finally { for (const push of feeds) push(); }
  };
  go.panel('vmbridge', {
    view: api.view,
    data(_scope, emit) {
      const push = () => emit({ port: port ? String(port) : '', serial: port ? '127.0.0.1:' + port : '—',
        state: state ?? '—', hint: 'ADB · 127.0.0.1:5037' });
      feeds.add(push); push(); return () => feeds.delete(push);
    },
    actions: {
      async setport(_scope, event) {
        const input = String(api.pickPort(event)).normalize('NFKC').trim();
        const match = /^(?:(?:127\.0\.0\.1|tcp)?:)?(\d{1,5})$/.exec(input);
        await refresh(Number(match?.[1]));
        return { refresh: true };
      },
      async refresh() { await refresh(); return { refresh: true }; },
    },
  });
  ctx.tools.register({
    name: 'vm_status', description: 'Read the selected local emulator state from the running ADB server.',
    parameters: {}, output: api.output,
    async execute(_args, exec) {
      const selected = port;
      const status = await refresh(selected, exec.signal);
      return { ok: status === 'device', serial: '127.0.0.1:' + selected, state: status };
    },
  });
}
