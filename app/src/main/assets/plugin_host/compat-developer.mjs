import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const bridge = JSON.stringify(import.meta.url);
const span = (source, first, after) => {
  const start = source.indexOf(first);
  const end = after === undefined ? source.length : source.indexOf(after, start + first.length);
  if (start < 0 || end <= start) throw Error('Developer plugin source boundary changed');
  return source.slice(start, end);
};

function settings(ctx, name) {
  const service = ctx.get('settings');
  const namespace = ctx.fiber.entry.options.id ?? name;
  return { read: () => service.get(namespace), update: patch => service.update(namespace, patch) };
}

// Reuse the host's existing Config persistence and revision checks.
export function developerSettingsTool(ctx, name, tool) {
  const store = settings(ctx, name);
  ctx.effect(() => ctx.tools.register({
    name: tool, description: 'Read or persist this plugin configuration. Its external service is not mounted.',
    parameters: { type: 'object', properties: { patch: { type: 'object' } }, additionalProperties: false },
    async execute(args) {
      if (args.patch !== undefined) await store.update(args.patch);
      return { configuration: store.read(), externalServiceMounted: false };
    },
  }));
}

const releases = {
  'dsh-plugin-vscode': { version: '1.4.0', main: undefined, entry: 'index.js', exported: './index.js', files: {
    'index.js': '1d00b5840d48014e92c302eaca058b8ebeb862343f5fc0f6e7ce566a0da6f0c7',
  } },
  'dsh-plugin-jetbrains-mono': { version: '1.1.3', main: undefined, entry: 'index.js', exported: './index.js', files: {
    'index.js': 'f811d63d3025a7fa0752e220f4e11f0fcf8d96b3b32bf0c07ed8e8c433aefd08',
  } },
  'dsh-go-git-panel': { version: '0.3.1', main: 'lib/index.js', entry: 'lib/index.js', files: {
    'lib/index.js': 'e45a61bc915591c3085453220babe05918f24cf004d5d65059a76f14720984ab',
    'lib/data.js': '6712e6eee9c11d58130edc67475cf2bc0845c16a817d2be23e9a787e6986c00c',
    'lib/views.js': '6175332edd5acd0134338dbf7b57a60709de57e8f07c2fa131c24923ff79a293',
    'lib/i18n.js': '61dbd8ae8574c21e6f9538507cb870f4bfde5d231c863a8a936ef2e38dc4573b',
  } },
  '@song860/dshgo-backup': { version: '0.2.12', main: 'lib/index.js', entry: 'lib/index.js', files: {
    'lib/index.js': 'ee1f3995eed30982ada0ce01129f4d8e1d41495f7ed71e0d049416e44cb7ee69',
    'lib/core/scope.mjs': 'cc8ba216d81df580b76974894ebfe5dd40b5d539495aeb2263676c570b84d935',
    'lib/core/prefs.mjs': 'b4e9bce4d048240eeb0cc97b5ed09a0b17d5659a55ba08a741eb7e15c960be93',
  } },
  'dsh-github-bot': { version: '0.10.6', main: 'lib/index.js', entry: 'lib/index.js', exported: './lib/index.js', files: {
    'lib/index.js': 'f98d178694bd5820fb2c4ee9506ea7bd47245a784656bd365eaea90de60cd2c0',
    'lib/config.js': '2f6874e0144ccd27860509347536357f50df525c010533ba116a4ca7cb3a7471',
    'lib/review.js': '95313da95a218ecb02f23ff55415e0ce7ded93a3b7d1b5b8513e1d20a81151f4',
  } },
};

// No original package file is rewritten. Every reused module is checked both
// before selecting its source and again at the Node load boundary.
export async function developerLoadHook(dir, manifest) {
  const release = releases[manifest?.name];
  const exported = manifest?.exports?.['.'];
  if (!release || manifest.version !== release.version || manifest.main !== release.main
      || (typeof exported === 'object' ? exported?.import : exported) !== release.exported) return;
  const sources = {};
  for (const [file, digest] of Object.entries(release.files)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || hash(bytes) !== digest) return;
    sources[file] = bytes.toString('utf8');
  }
  const raw = sources[release.entry];
  let selected;
  if (manifest.name === 'dsh-plugin-vscode') {
    // Keep the original schema only. No token, data-directory discovery,
    // download, editor process, proxy, WebView or server lifecycle is imported.
    const config = span(raw, 'export const Config = z.object({', '\n\nconst HEALTH_PATH')
      .replace('export const Config =', 'const OriginalConfig =');
    selected = `import z from '@deepseek-ai/schemastery';
import { developerSettingsTool } from ${bridge};
${config}
export const Config = z.object(Object.fromEntries(Object.entries(OriginalConfig.dict).map(([key, field]) => [key, field.volatile()])));
export const inject = ['tools', 'settings'];
export function apply(ctx) { developerSettingsTool(ctx, 'dsh-plugin-vscode', 'vscode_settings'); }
`;
  } else if (manifest.name === 'dsh-plugin-jetbrains-mono') {
    selected = span(raw, '/**', "/** This plugin needs the web server") + `
export const inject = ['tools'];
export function apply(ctx) {
  ctx.effect(() => ctx.tools.register({
    name: 'jetbrains_mono_font', description: 'Read an original bundled JetBrains Mono font file; no system font setting is changed.',
    parameters: { type: 'object', properties: { file: { type: 'string', enum: [...FONTS.keys()] } }, required: ['file'], additionalProperties: false },
    async execute(args) {
      if (!FONTS.has(args.file)) throw Error('Unknown bundled font file');
      const response = await serveFont(new Request('http://localhost' + ROUTE + '/' + encodeURIComponent(args.file)));
      if (!response.ok) throw Error('Bundled font file was not found');
      const bytes = Buffer.from(await response.arrayBuffer());
      return { file: args.file, mediaType: response.headers.get('content-type'), bytes: bytes.length, base64: bytes.toString('base64') };
    },
  }));
}
`;
  } else if (manifest.name === 'dsh-go-git-panel') {
    const data = sources['lib/data.js'].replace(/\r\n?/g, '\n');
    const views = sources['lib/views.js'].replace(/\r\n?/g, '\n');
    const chunks = span(data, 'function lineClass(', 'export function buildDiffData(');
    const view = span(views, 'export function diffView(')
      .replace(/  const s = ui\(scope\)\s+const kind = s\.diff\?\.kind \?\? 'none'/, "  const kind = 'submitted'")
      .replace('      ...statusLines(scope),', '');
    selected = `import { L, setLocale } from './i18n.js';
export const name = 'dsh-go-git-panel';
export const inject = ['tools', 'dshGo'];
${span(views, 'const ROOT =', '// 错误 / 操作提示')}
${chunks}
${view}
export function apply(ctx) {
  const drafts = new Map();
  const key = scope => scope?.sessionId ?? '';
  const checked = value => { if (typeof value !== 'string' || value.length > 32000) throw Error('Diff text must contain at most 32000 characters'); return value; };
  ctx.effect(() => () => drafts.clear());
  ctx.effect(() => ctx.tools.register({
    name: 'git_diff_preview', description: 'Render submitted unified diff text with the original Git panel renderer. No repository is inspected.',
    parameters: { type: 'object', properties: { diff: { type: 'string', maxLength: 32000 } }, required: ['diff'], additionalProperties: false },
    execute(args) { return { chunks: diffChunks(checked(args.diff)) }; },
  }));
  for (const panel of ['home', 'diff']) ctx.dshGo.panel(panel, {
    view(scope, caps) {
      setLocale(caps?.locale);
      const view = diffView(scope, caps);
      view.children.unshift({ type: 'form', submit: 'preview', submitLabel: L('预览差异', 'Preview diff'), children: [
        { type: 'textField', label: L('粘贴差异', 'Paste diff'), bind: 'data.diffInput' },
      ] });
      return view;
    },
    data(scope, emit, caps) { setLocale(caps?.locale); const text = drafts.get(key(scope)) ?? ''; emit({ diffInput: text, diffLabel: L('本次提交的差异文本', 'Submitted diff text'), diffInfo: [], diffChunks: diffChunks(text) }); },
    actions: { preview(scope, event) {
      const text = checked(event.value?.values?.['data.diffInput'] ?? event.value?.['data.diffInput'] ?? '');
      if (drafts.size >= 64 && !drafts.has(key(scope))) drafts.delete(drafts.keys().next().value);
      drafts.set(key(scope), text); return { refresh: true };
    } },
  });
}
`;
  } else if (manifest.name === '@song860/dshgo-backup') {
    selected = `import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { DEFAULT_SCOPE, PRESETS, SCOPE_KINDS, kindLabel, validateScope, scopeLabel } from './core/scope.mjs';
import { readPanelPrefs, writePanelPrefs } from './core/prefs.mjs';
export const name = '@song860/dshgo-backup';
export const inject = ['tools', 'dshGo'];
export function apply(ctx) {
  const file = join(dirname(fileURLToPath(ctx.baseUrl)), '.maple-data', 'backup-scope-prefs.json');
  const read = () => { const saved = readPanelPrefs(file); return { kinds: saved.backupRange ?? [...DEFAULT_SCOPE], includeArchived: saved.includeArchived === true }; };
  const update = args => {
    const before = read();
    const scope = validateScope({ kinds: args.preset ? PRESETS[args.preset] : args.kinds ?? before.kinds, includeArchived: args.includeArchived ?? before.includeArchived });
    if (!writePanelPrefs(file, { backupRange: scope.kinds, includeArchived: scope.includeArchived })) throw Error('Backup scope preferences could not be saved');
    return scope;
  };
  ctx.effect(() => ctx.tools.register({
    name: 'backup_scope_preferences', description: 'Read or persist original backup-scope preferences. No backup or restore is started.',
    parameters: { type: 'object', properties: { kinds: { type: 'array', items: { type: 'string', enum: [...SCOPE_KINDS] } }, preset: { type: 'string', enum: Object.keys(PRESETS) }, includeArchived: { type: 'boolean' } }, additionalProperties: false },
    execute(args) { const scope = Object.keys(args).length ? update(args) : read(); return { ...scope, label: scopeLabel(scope), backupStarted: false }; },
  }));
  ctx.dshGo.panel('backup', {
    view: { v: 2, type: 'stack', children: [
      { type: 'text', text: { $: 'data.label' } },
      { type: 'text', text: SCOPE_KINDS.map(kind => kind + ': ' + kindLabel(kind)).join(' · ') },
      { type: 'form', submit: 'scope-save', submitLabel: 'Save scope preferences', children: [
        { type: 'textField', label: 'Backup scope (comma-separated)', bind: 'data.kindsInput' },
        { type: 'toggle', label: 'Include archived sessions', bind: 'data.includeArchived' },
      ] },
    ] },
    data(_scope, emit) { const value = read(); emit({ kindsInput: value.kinds.join(','), includeArchived: value.includeArchived, label: scopeLabel(value) }); },
    actions: { 'scope-save'(_scope, event) {
      const values = event.value?.values ?? event.value ?? {};
      const value = values['data.kindsInput'];
      if (typeof value !== 'string') throw Error('Backup scope is required');
      update({ kinds: value.split(',').map(kind => kind.trim()).filter(Boolean), includeArchived: values['data.includeArchived'] === true });
      return { refresh: true };
    } },
  });
}
`;
  } else {
    selected = `import z from '@deepseek-ai/schemastery';
import { Config as OriginalConfig } from './config.js';
import { analyzeDiff, parseDiffStats, formatSuggestionBlock } from './review.js';
import { developerSettingsTool } from ${bridge};
export const name = 'dsh-github-bot';
const fields = ['maxDiffChars', 'renderExcerptChars', 'maxFindings', 'maxLineLength'];
export const Config = z.object(Object.fromEntries(fields.map(key => [key, OriginalConfig.dict[key].volatile()])));
export const inject = ['tools', 'settings'];
export function apply(ctx) {
  developerSettingsTool(ctx, name, 'github_review_settings');
  const current = () => ctx.settings.get(ctx.fiber.entry.options.id ?? name);
  ctx.effect(() => ctx.tools.register({
    name: 'github_review_diff', description: 'Analyze submitted unified diff text using the original deterministic reviewer. No GitHub request or git command runs.',
    parameters: { type: 'object', properties: { diff: { type: 'string', maxLength: 64000 } }, required: ['diff'], additionalProperties: false },
    execute(args) {
      if (typeof args.diff !== 'string' || args.diff.length > 64000) throw Error('Diff text must contain at most 64000 characters');
      const config = current(), limit = Math.min(config.maxDiffChars, 64000);
      return { ...analyzeDiff(args.diff, limit, config), files: parseDiffStats(args.diff, limit) };
    },
  }));
  ctx.effect(() => ctx.tools.register({
    name: 'github_format_suggestion', description: 'Format submitted text with the original GitHub suggestion-block formatter. No comment is published.',
    parameters: { type: 'object', properties: { replacement: { type: 'string', maxLength: 16000 }, comment: { type: 'string', maxLength: 4000 } }, required: ['replacement'], additionalProperties: false },
    execute(args) {
      if (typeof args.replacement !== 'string' || args.replacement.length > 16000 || args.comment !== undefined && (typeof args.comment !== 'string' || args.comment.length > 4000)) throw Error('Invalid suggestion text');
      return { text: formatSuggestionBlock(args.replacement, args.comment) };
    },
  }));
}
`;
  }
  const modules = Object.fromEntries(Object.entries(release.files).map(([file, digest]) => [file, { digest, replacements: [] }]));
  modules[release.entry].replacements = [[raw, selected]];
  return pinnedModules(dir, modules);
}
