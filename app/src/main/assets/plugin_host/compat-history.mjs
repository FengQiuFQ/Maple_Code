import { createHash, randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { pinnedEntry, pinnedModules } from './pinned-entry.mjs';

const historyDigest = 'e68a0408632a0fd6f3cedc07afa8d7379f658057ee1e3d2b03d10b00999e6457';
const originalHistoryApply = `export function apply(ctx) {
  ctx.inject(['dshGo', 'sessionPersistence', 'workspaceRegistry'], inner => {
    inner.dshGo.panel(PANEL, createPanel(inner))
  })
}`;

// Keep the ZIP and parsed directory in the picker process. Each explicit selection
// replaces the previous ticket. Only the Android import confirmation can commit.
let selection;
export function selectHistoryImport(archive, rows, withArchive, buildSession) {
  if (!archive?.bytes || !rows.length || rows.length > 65534) throw Error('Invalid history selection');
  const ticket = randomBytes(9).toString('base64url');
  selection = { ticket, rows, buildSession, next: 0, expires: Date.now() + 300000,
    open: () => withArchive(archive, read => read) };
  // Native toast payloads are limited to 40 characters; no archive content in effects.
  return { toast: 'maple:history_import:' + ticket + ':' + rows.length };
}

export function clearHistoryImport() {
  selection = undefined;
}

export async function readHistoryImport({ ticket, index }, signal) {
  signal.throwIfAborted();
  const current = selection;
  if (!current || current.ticket !== ticket || current.next !== index || Date.now() > current.expires) {
    throw Error('History selection expired');
  }
  current.next++;
  current.expires = Date.now() + 300000;
  const row = current.rows[index];
  try {
    // withArchive parses the central directory once. Its reader closes over
    // the selected in-memory bytes, never a local path or an open file handle.
    const read = await (current.reader ??= current.open());
    const session = await read(row);
    signal.throwIfAborted();
    if (selection !== current) throw Error('History selection changed');
    const { title, events } = current.buildSession(session, row.title);
    const messages = [];
    let bytes = 0;
    for (const { type, data } of events) {
      if (type !== 'user/message' && type !== 'assistant/message') continue;
      const { role, content } = type === 'user/message' ? data : data.message;
      const text = content.filter(part => part.type === 'text').map(part => part.text).join('');
      bytes += Buffer.byteLength(text);
      if (messages.length >= 500 || bytes > 512 * 1024) throw Error('History conversation exceeds import limit');
      messages.push({ role, content: text });
    }
    return { transcriptImport: { title, messages } };
  } finally {
    if (selection === current && index === current.rows.length - 1) clearHistoryImport();
  }
}

function historyPicker(dir) {
  for (const [file, digest] of [
    ['archive.mjs', '8327c07ec22baf6391ef7ab82f9591bd82af76621842e9622bd1f21716bb3a31'],
    ['session.mjs', '2764be814ebefc2a93a15c03de6f20ea41a52438d208f37fb461c017e6637115'],
  ]) {
    if (createHash('sha256').update(readFileSync(join(dir, file))).digest('hex') !== digest) return;
  }
  return pinnedModules(dir, {
    'index.mjs': { digest: historyDigest, replacements: [
      ["import { persistConversation } from './session.mjs'", `import { buildSession, persistConversation } from './session.mjs'
import { selectHistoryImport, clearHistoryImport } from ${JSON.stringify(import.meta.url)}`],
      ["请先从 DeepSeek 导出聊天。扫描会在手机「下载」里找原始 ZIP。", '点选要使用的 DeepSeek 导出 ZIP。'],
      ["选取文件失败。可再选一次。若 ZIP 超过 8 MB，请放到手机「下载」，再点扫描。", '选取文件失败。请选择 8 MB 以内的 ZIP。'],
      ["buttons: [{ label: '扫描手机下载', action: 'scan', icon: 'search' }]", 'buttons: []'],
      ["{ label: '重新扫描', action: 'scan', icon: 'search' },", ''],
      ["action: 'import-all', style: 'primary'", "action: { id: 'import-all', args: { generation } }, style: 'primary'"],
      ['    archive = selected', '    clearHistoryImport()\n    archive = selected'],
      ['        return importDestination(scope, row)', '        return selectHistoryImport(archive, [row], withArchive, buildSession)'],
      ["      'import-all': scope => {", `      'import-all': (scope, event) => {
        if (!archive || event.value?.generation !== generation) return { toast: '列表已更新，请重新选择聊天。' }`],
      ['        return importDestination(scope, null)', '        return selectHistoryImport(archive, conversations, withArchive, buildSession)'],
      [originalHistoryApply, `export function apply(ctx) {
  ctx.inject(['dshGo'], inner => {
    const panel = createPanel(inner)
    panel.actions.scan = panel.actions['choose-zip']
    for (const key of ['archive', 'workspace', 'create-workspace', 'workspace-previous', 'workspace-next', 'stop-import']) delete panel.actions[key]
    inner.effect(() => clearHistoryImport)
    inner.dshGo.panel(PANEL, panel)
  })
}`],
    ] },
  });
}

export function historyLoadHook(dir, manifest, historyImport = false) {
  if (manifest.name === 'dsh-claude-move' && manifest.version === '0.4.30') {
    // A new migration plan has no conflict reason. Omit the optional field
    // instead of returning undefined through the lossless JSON tool boundary.
    return pinnedModules(dir, {
      'index.mjs': {
        digest: 'b92f2ee631350abea23ce4ba095cd146072ae0cc9eb1fad2222a93e3473903ec',
        replacements: [['reason: p.reason,', '...(p.reason !== undefined && { reason: p.reason }),']],
      },
    });
  }
  if (manifest.name === 'dsh-local-history' && manifest.version === '0.1.5') {
    if (historyImport && manifest.main === './index.mjs') return historyPicker(dir);
    return pinnedModules(dir, {
      'index.mjs': {
        digest: historyDigest,
        replacements: [[
          originalHistoryApply,
          `export function apply(ctx) {
  let registered = false
  ctx.inject(['dshGo', 'sessionPersistence', 'workspaceRegistry'], inner => {
    registered = true
    inner.dshGo.panel(PANEL, createPanel(inner))
  })
  if (registered) return
  ctx.inject(['dshGo'], inner => {
    const panel = createPanel(inner)
    for (const action of ['import', 'import-all', 'workspace', 'create-workspace']) {
      panel.actions[action] = () => ({ toast: 'maple:history_import' })
    }
    inner.dshGo.panel(PANEL, panel)
  })
}`,
        ]],
      },
    });
  }
  if (manifest.name === 'dshgo-continue' && manifest.version === '1.0.1') {
    return pinnedEntry(dir, '440ad627977941aabb1c9462db16780b6a0ac188a2536573fb8414047f094375', [[
      `if (!sessionController || !workspaceRegistry) {
        return {}
      }`,
      `if (!sessionController || !workspaceRegistry) {
        return { toast: 'maple:session_continue' }
      }`,
    ]]);
  }
  if (manifest.name === 'dsha-to-dshgo' && manifest.version === '0.2.0') {
    const unavailable = "if (!services) return { type: 'toast', text: 'maple:session_migrate' }";
    return pinnedEntry(dir, '2a75f5cc235959ee6a59a25da826fcfeee45b717b90f304079e812c3aa359a5a', [
      ...['approve', 'start', 'resume', 'unlock', 'devlist', 'p0cap', 'p0write', 'p0writeB', 'p0g6', 'scanDownload'].map(action => [
        `${action}: async () => {`,
        `${action}: async () => {\n          ${unavailable}`,
      ]),
      ["if (selection.status === 'error') throw new Error(String(selection.error ?? 'picker error'))",
        "if (selection.status === 'error') throw new Error(String(selection.error ?? 'picker error'))\n            " + unavailable],
      ['pickedP0: async (_scope, event) => {',
        'pickedP0: async (_scope, event) => {\n          ' + unavailable],
    ]);
  }
}
