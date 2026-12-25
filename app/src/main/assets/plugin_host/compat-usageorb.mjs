import { pinnedModules } from './pinned-entry.mjs';

// dsh-go-usageorb@0.5.2: retain its record conversion, day/month folding and
// token formatting. The records below are received host events, never files or
// reconstructed transcripts. Budget lookup and the browser outlet stay unused.
export function usageOrbLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-go-usageorb' || manifest.version !== '0.5.2'
      || manifest.exports?.['.'] !== './index.js' || (manifest.main && manifest.main !== './index.js')) return;
  return pinnedModules(dir, {
    'index.js': {
      digest: 'ad5684787f108ea92fb0525d8db9652c3dd208f6100bfeb06ab80061153fc879',
      replacements: [
        ["export const inject = ['webServer']", "export const inject = ['commands']"],
        ['const fileCache = new Map()', 'const fileCache = new Map()\nlet windowTruncated = false'],
        [`async function parseSession(file) {
  let buf
  try {
    buf = await fsp.readFile(file)
  } catch {
    return null
  }
  let text
  try {
    text = file.endsWith('.zstd') ? zlib.zstdDecompressSync(buf).toString('utf8') : buf.toString('utf8')
  } catch {
    // 正在写入的日志尾部可能还没落好，下次再算。
    return null
  }
  const recs = []
  for (const line of text.split('\\n')) {
    if (line === '' || line.charCodeAt(0) !== 123) continue
    let rec
    try {
      rec = JSON.parse(line)
    } catch {
      continue
    }
`, `async function parseSession(file, records) {
  const recs = []
  for (const rec of records) {
`],
        [`  const files = await listSessionFiles()
  const next = new Map()
  const queue = []
  for (const file of files) {
    let st
    try {
      st = await fsp.stat(file)
    } catch {
      continue
    }
    const sig = \`\${st.size}:\${Math.round(st.mtimeMs)}\`
    const hit = fileCache.get(file)
    if (hit && hit.sig === sig) {
      next.set(file, hit)
      continue
    }
    queue.push({ file, sig, prev: hit })
  }
  const worker = async () => {
    for (;;) {
      const job = queue.shift()
      if (!job) return
      const recs = await parseSession(job.file)
      if (recs) next.set(job.file, { sig: job.sig, recs })
      else if (job.prev) next.set(job.file, job.prev)
    }
  }
  await Promise.all([worker(), worker(), worker(), worker()])
  fileCache.clear()
  for (const [k, v] of next) fileCache.set(k, v)
`, `  const next = fileCache
`],
        ['  const fresh = await readBudget(ctx)', '  const fresh = null'],
        [`    tokens,
    at: Date.now(),`, `    tokens,
    window: {
      source: 'received-session-events', totalsScope: 'retained-event-window',
      maxSessions: 64, maxEventsPerSession: 128, sessions: fileCache.size,
      events: [...fileCache.values()].reduce((sum, entry) => sum + entry.events.length, 0),
      truncated: windowTruncated, completeHistory: false,
    },
    at: Date.now(),`],
        [`export function apply(ctx) {
  ctx.effect(() =>
    ctx.webServer.register({
      kind: 'exact',
      path: ROUTE,
      handler: async (req, res) => {
        try {
          const data = await snapshot(ctx)
          res.writeHead(200, {
            'content-type': 'application/json; charset=utf-8',
            'cache-control': 'no-store',
          })
          res.end(JSON.stringify(data))
        } catch {
          res.writeHead(500, { 'content-type': 'application/json; charset=utf-8' })
          res.end(JSON.stringify({ budget: null, tokens: null }))
        }
      },
    }),
  )
}`, `export function apply(ctx) {
  ctx.on('session/event', async (session, event) => {
    const recs = await parseSession(session.id, [event])
    const entry = fileCache.get(session.id) ?? { events: [], recs: [] }
    fileCache.delete(session.id)
    entry.events.push({ seq: event.seq, recs })
    if (entry.events.length > 128) {
      entry.events.shift()
      windowTruncated = true
    }
    entry.recs = entry.events.flatMap(item => item.recs)
    fileCache.set(session.id, entry)
    if (fileCache.size > 64) {
      fileCache.delete(fileCache.keys().next().value)
      windowTruncated = true
    }
    cache = { at: 0, data: null }
  })
  ctx.effect(() => ctx.commands.register({
    name: 'usage-orb',
    async handler() {
      return { kind: 'success', text: JSON.stringify(await snapshot(ctx)) }
    },
  }))
}`],
      ],
    },
  });
}
