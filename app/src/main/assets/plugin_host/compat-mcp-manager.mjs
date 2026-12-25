import { pinnedModules } from './pinned-entry.mjs';

export function managerLoadHook(dir) {
  return pinnedModules(dir, {
    'lib/controller.js': {
      digest: '9e89bfc2a6fed1597aa3a183ba260037a56f1951ffbfa61c399aec2d833302f0',
      // Draft callbacks update editor state only. An empty object is an
      // invalid effect; an empty list means no effects.
      replacements: [
        'draft:connectionDraft(screen,{[v.field]:value})})\n   ',
        'query.length>120)',
        'draftQuery:query})\n   ',
      ].map(prefix => [prefix + 'return {}', prefix + 'return []']),
    },
    'lib/store.js': {
      digest: '19dd5358677814b6193debe787a743c58175161d81dd6cf037f7dcc20d957598',
      // FileHandle.chmod is unavailable in permission mode. The original
      // exclusive open already requested 0600. Check that same descriptor
      // before publishing, never reopen a path to change permissions.
      replacements: [['await fd.chmod(0o600)',
        "if (!process.permission) await fd.chmod(0o600); else if (process.platform !== 'win32' && ((await fd.stat()).mode & 0o777) !== 0o600) throw Error('Expected private file mode 0600')"]],
    },
  });
}
