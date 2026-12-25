import { createHash } from 'node:crypto';
import { mkdir, readFile } from 'node:fs/promises';
import { isIPv4 } from 'node:net';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const releases = {
  'package.json': 'c565a42a585661898bf15b13d5c46ce9b5317dbfcb89bcab8e63ddfaf942fb9b',
  'cordis.patch.yml': 'a2646559209a4784252182881b9c1c19dea6c36b7f15a063418bdc48be0e9911',
  'index.js': 'f8dd709b38d0dde24b3b24c715761e8309689bb0908a179bcca2ff7126e39a76',
  'pairing.js': '2e9cb8510c5fc10976621a619a4415cc0785c7a6b7edf2cf32d44915547e33c2',
  'center.js': 'b961cd38f0fb10796ea7d89cb212168696a71452db926f4cbf8bca70846bfc95',
  'policy.js': '9b503d02d37409a2cc5a8c6fe8eddb7327fa276434e82add72484d5c0ab93b8a',
  'manual.js': 'a42fb9e308c211eab6013c5546b5fb79f5d169d7ca7b28144a69a365be1a6dc4',
  'lan.js': 'e09a9ce03c0704d22396b7842676ac9e3073987ef40ceec769f69ef648f6792e',
  'extras.js': '333588aaeb1c34d836d1022126d56bf5c8b8f4996eafbed60584ede723bbdb71',
};

// Join an invitation as the outbound peer. A separate shared folder for each
// pairing prevents a file received from one peer from reaching another.
export function fileLink(home, config, { links, linkKey, LinkPolicy, ManualSession, manualRPC, exchange, syncFiles }) {
  const directory = join(home, 'peer-sync-devices');
  const id = config.exchange?.slice(directory.length + 1).split(/[\\/]/)[0];
  if (!/^[a-f0-9-]{36}$/.test(id) || config.device !== 'phone-b' ||
      config.exchange !== join(directory, id, 'exchange') || config.lan?.certFile !== join(directory, id, 'peer.crt') ||
      config.lan.bind || !isIPv4(config.lan.host) || !/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|127\.)/.test(config.lan.host) ||
      !Number.isInteger(config.lan.port) || config.lan.port < 1 || config.lan.port > 65535) throw Error('Invalid peer configuration');
  const sharedDirectory = join(directory, id, 'shared');
  const cfg = { ...config, workspace: sharedDirectory, sharedDirectory };
  const policy = new LinkPolicy(cfg, 'phone-a');
  const ready = policy.load();
  const link = { cfg, policy, other: 'phone-a', contact: 0, tick: () => ready };
  const mine = join(cfg.exchange, cfg.device), peer = join(cfg.exchange, link.other);
  const manual = new ManualSession(link, {
    prepare: () => syncFiles(cfg, mine, peer, 'export'),
    apply: names => syncFiles(cfg, mine, peer, 'import', new Set(names)),
  });
  const lan = { ...cfg.lan, policy, onContact: address => { link.contact = Date.now(); link.lastAddress = address; } };
  policy.allowed = name => /^data-[a-f0-9]{64}\.json$/.test(name);
  link.request = async kind => {
    await ready;
    await Promise.all([mine, peer].map(path => mkdir(path, { recursive: true, mode: 0o700 })));
    if (manual.polling) throw Error('Sync already in progress');
    if (policy.value.master.role !== link.other) manual.request(kind);
    else link.note = '等待对端发送 / Waiting for peer';
    try {
      await manual.poll(message => manualRPC(lan, message), (token, send, receive) =>
        exchange({ ...lan, token, send, receive }, mine, peer));
    } finally { manual.pending = null; }
  };
  links.set(linkKey(cfg), link);
  return ready;
}

export async function peerSyncLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-peer-sync' || manifest.version !== '0.9.3' || manifest.main !== 'index.js') return;
  const source = {};
  for (const [file, hash] of Object.entries(releases)) {
    const bytes = await readFile(join(dir, file));
    if (createHash('sha256').update(bytes).digest('hex') !== hash) return;
    source[file] = bytes.toString('utf8');
  }
  const span = (file, start, end) => {
    const text = source[file];
    const first = text.indexOf(start), last = text.indexOf(end, first + start.length);
    if (first < 0 || last <= first) throw Error('Peer sync entry changed');
    return text.slice(first, last);
  };
  const center = 'center.js';
  const entry = `import { fileLink } from ${JSON.stringify(import.meta.url)}
import { ManualSession } from './manual.js'
import { LinkPolicy } from './policy.js'
import { links, linkKey, setupCenter } from './center.js'
import { manualRPC, exchange } from './lan.js'
import { syncFiles } from './extras.js'
export const inject = ['dshGo']
export async function apply(ctx) {
 const home = process.env.DSH_HOME
 const start = cfg => fileLink(home, cfg, { links, linkKey, LinkPolicy, ManualSession, manualRPC, exchange, syncFiles })
 const center = setupCenter(ctx, home, async () => ({}), start)
 await center.ready
 ${span('index.js', "ctx.inject?.(['dshGo']", '  if(initial)startLink').replace('!status.paired', '!links.size')}
}`;
  const modules = {
    'index.js': [[source['index.js'], entry]],
    'pairing.js': [
      [span('pairing.js', '  this.udp=dgram.createSocket', ' async config('), ' }\n'],
      ['this.start(c)}catch', 'await this.start(c)}catch'],
      ['this.start(c);return c', 'await this.start(c);return c'],
    ],
    'lan.js': [
      [span('lan.js', ' try{const value=await call()', '\r\n}\r\nasync function direct'), ' const value=await call();cfg.onContact?.(cfg.host);return value'],
      [span('lan.js', '  try{return await direct(cfg,mine,peer)', '\n}'), '  return direct(cfg,mine,peer)'],
    ],
    [center]: [
      [span(center, '    if(v.master.role===link.other)controls.push', '  const target='), '  }\n'],
      [span(center, '  const selectionText=', '  const workspace='), "  const selectionText=link?tr('仅同步此设备的共享文件','Shared files for this device only'):''\n"],
      ["l.request(p.value.master.role==='both'?'both':'push')", "await l.request(p.value.master.role==='both'?'both':'push')"],
      [span(center, ' const act=[', ' ctx.inject?.'), " const act=['pushOn','pushOff','device','join','sync','both','local','peer']\n"],
      ["['peer-chats','chats'],", ''], [",['peer-delete','delete']", ''],
      [span(center, '    const home=[', '    const chats='), "    const home=[list('devices'),text('target'),text('selectionText'),primary(tr('同步一次','Sync once'),'sync'),buttons(btn('设备设置','Device settings','openSettings'),btn('配对新设备','Pair a device','openPair'))]\n"],
      [span(center, '    const pair=[', "form('join'"), '    const pair=['],
      ["if(kind==='home'||kind==='pair')void scan()", ''],
      ["maxLength:100", "maxLength:100,password:key==='code'"],
    ],
  };
  return pinnedModules(dir, Object.fromEntries(Object.entries(modules).map(([file, replacements]) =>
    [file, { digest: releases[file], replacements }])));
}
