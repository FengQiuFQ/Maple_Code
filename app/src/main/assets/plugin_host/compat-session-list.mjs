import { pinnedModules } from './pinned-entry.mjs';

export function sessionListLoadHook(dir, manifest) {
  if (manifest.name !== 'dshgo-session-admin' || manifest.version !== '0.2.1'
      || manifest.main !== './lib/plugin.js' || manifest.exports?.['.'] !== './lib/plugin.js') return;
  return pinnedModules(dir, {
    'lib/plugin.js': {
      digest: '2fe460de42f092cd7e37c253df220155e9fe695a0903c2fad608001454d4142b',
      replacements: [
        ["export const inject = ['tools', 'sessions', 'sessionPersistence']", "export const inject = ['tools']"],
        ["includeSubagents: { type: 'boolean', description: '是否包含子代理会话，默认 false' }",
          "includeSubagents: { type: 'boolean', enum: [false], description: '仅返回主会话，此参数仅支持 false' }"],
        ["withTitles: { type: 'boolean', description: '是否读取每个会话的标题（较慢，默认 true）' }",
          "withTitles: { type: 'boolean', enum: [false], description: '仅返回会话 id，此参数仅支持 false' }"],
        [`          title: { type: 'string' },
          createdAt: { type: 'number' },
          cwd: { type: 'string' },
          sizeBytes: { type: 'number' },
`, ''],
        [`async function runList(args, exec, ctx) {
  const persistence = ctx.get('sessionPersistence')
  if (persistence === undefined || persistence === null) {
    throw new Error('当前引擎没有 sessionPersistence 服务，无法列出会话')
  }
  const limit = typeof args.limit === 'number' && args.limit > 0 ? Math.min(Math.floor(args.limit), 2000) : 500
  const includeSubagents = args.includeSubagents === true
  const withTitles = args.withTitles !== false
  const snapshots = await persistence.list()
  const visible = snapshots.filter((snapshot) => includeSubagents || snapshot?.header?.origin !== 'subagent')
  const sessions = []
  for (const snapshot of visible) {
    const header = snapshot?.header ?? {}
    const sessionId = str(header.id)
    if (sessionId.length === 0) continue
    const title = withTitles ? await readTitle(persistence, sessionId) : ''
    sessions.push({
      sessionId,
      title,
      ...(header.createdAt === undefined ? {} : { createdAt: header.createdAt }),
      ...(str(header.cwd).length > 0 ? { cwd: str(header.cwd) } : {}),
      ...(snapshot.sizeBytes === undefined ? {} : { sizeBytes: snapshot.sizeBytes }),
    })
  }
  sessions.sort((left, right) => (right.createdAt ?? 0) - (left.createdAt ?? 0))
  const returned = sessions.slice(0, limit)
  return { total: sessions.length, returned: returned.length, sessions: returned }
}`, `async function runList(args, exec, ctx) {
  if (args === null || typeof args !== 'object' || Array.isArray(args)
      || Object.keys(args).some(key => !['limit', 'includeSubagents', 'withTitles'].includes(key))) {
    throw new Error('Unsupported session list argument')
  }
  if (Object.hasOwn(args, 'limit') && (typeof args.limit !== 'number' || !Number.isFinite(args.limit))) {
    throw new Error('Session list limit must be finite')
  }
  for (const key of ['includeSubagents', 'withTitles']) {
    if (Object.hasOwn(args, key) && args[key] !== false) throw new Error('Unsupported session list option')
  }
  const limit = typeof args.limit === 'number' && args.limit > 0 ? Math.min(Math.floor(args.limit), 2000) : 500
  const directory = exec?.sessionDirectory
  if (directory === undefined) throw new Error('Session list not granted')
  if (directory === null || typeof directory !== 'object' || Array.isArray(directory)
      || Object.keys(directory).length !== 2 || !Object.hasOwn(directory, 'total') || !Object.hasOwn(directory, 'ids')
      || !Number.isSafeInteger(directory.total) || directory.total < 0 || !Array.isArray(directory.ids)
      || directory.ids.length !== Math.min(directory.total, limit) || new Set(directory.ids).size !== directory.ids.length) {
    throw new Error('Invalid session directory')
  }
  for (const id of directory.ids) {
    if (typeof id !== 'string' || !/^[A-Za-z0-9_.:-]{1,128}$/.test(id)) throw new Error('Invalid session directory id')
  }
  const sessions = directory.ids.map(sessionId => ({ sessionId }))
  return { total: directory.total, returned: sessions.length, sessions }
}`],
        ["    const when = session.createdAt === undefined ? '' : new Date(session.createdAt).toISOString().slice(0, 16).replace('T', ' ')\n" +
          "    lines.push(`- ${session.sessionId}  ${session.title || '(无标题)'}  ${when}`)",
          "    lines.push(`- ${session.sessionId}`)"],
        ["'列出本机引擎里的会话（id、标题、创建时间），用于核对库里到底有哪些会话。'",
          "'列出本次主机授权的会话 id 和会话总数。'"],
        ["'默认不含子代理会话；withTitles=false 可跳过标题读取（更快）。'",
          "'按创建时间倒序返回；withTitles 和 includeSubagents 仅接受 false。'"],
        ['\n\n  ctx.tools.register({\n    name: DELETE_TOOL,', '\n  return\n\n  ctx.tools.register({\n    name: DELETE_TOOL,'],
      ],
    },
  });
}
