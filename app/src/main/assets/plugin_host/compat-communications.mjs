import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const releases = {
  'dsh-xiaomi-tts@5.8.1': { main: 'lib/index.js', files: {
    'lib/src--KGlBM-V.js': '41646404cc00e2956cdc8190765cd49c97c355b7b5432a184ccac74826d1f940',
    'lib/speech-data-DyjLds-n.js': 'f58ebdb2564e00dd3a3d7a3a0addd382d90cf894fc91a20635cdf075c1506cbe',
    'lib/passport.js': '3c2227c9ea7423fe676884a8873b93bd7384e209bf5e6ca995da165669f44374',
  } },
  'dsh-talk@0.3.43': { main: './lib/index.js', files: {
    'lib/index.js': '714e4becf35be5ebc77db22b63bd87751f7d79fb71a77f0ac122d2061218278a',
  } },
  'dsh-realtime-assistant@0.2.1': { main: 'lib/index.js', files: {
    'lib/config.js': 'ce23059ea18b1b2da50ff2c11d07cb01c276febae681313d113bb39179829fad',
    'lib/index.js': '864c0918328b448e9bd07ee858788690ddb4f8adea7dbb12dd78ae195836cb7b',
    'lib/call.js': '0242bf28d8bbeb700c4f8af72b89302285420e5b4b0d4f95471704e651870c89',
    'lib/voices.js': '84c5011bb5760c8b84c205598102bb059d8a13008289fd729ccfe0e1db4d3d78',
    'lib/voice-panel.js': '25e4f51de6fa494c6427b831cd52abe1158a32bb924702d2031361e5c9fb65a2',
  } },
  '@sophiacyl/dsh-plugin-waves@0.1.0-beta.2': { main: 'lib/index.js', files: {
    'lib/index.js': 'e4efd4a23379f7c65e7fad755aba761de3b2a58b9c44cc5d312624f3ec3782bc',
    'lib/host/service.js': '04bce48a2cf320210e42378a11d534e63bcc84c7c4c3f64beaafbf99ba50a232',
  } },
  'dsh-aiyayi@1.32.4': { main: 'lib/index.js', files: {
    'lib/index.js': '3ccaf34a9a6ce014d6fc128f0ee9315bae08b266a834967d19cabb5d721ea8f6',
    'lib/home.js': '2de762b2916bc513806da974509863432a54adbff7aa9ea4efd670eb6cd6a3d2',
  } },
};

// Keep each release's real services, tools and native registrations. Only its
// optional browser/process integration and private persistence paths change.
// No package is imported, no transport is opened and no media is produced here.
export async function communicationsLoadHook(dir, manifest) {
  const release = releases[manifest.name + '@' + manifest.version];
  if (!release || manifest.main !== release.main) return;
  const modules = {};
  for (const [file, digest] of Object.entries(release.files)) {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
    modules[file] = { digest, source: bytes.toString('utf8') };
  }
  const change = (file, before, after) => {
    const module = modules[file];
    const text = module.changed ?? module.source;
    if (text.indexOf(before) < 0 || text.indexOf(before) !== text.lastIndexOf(before)) {
      throw Error('Communication release section changed: ' + file);
    }
    module.changed = text.replace(before, () => after);
  };
  const section = (file, begin, end, replacement) => {
    const text = modules[file].changed ?? modules[file].source;
    const a = text.indexOf(begin), b = text.indexOf(end, a + begin.length);
    if (a < 0 || b <= a) throw Error('Communication release section missing: ' + file);
    change(file, text.slice(a, b), replacement);
  };
  const helper = names => 'import { ' + names + ' } from ' + JSON.stringify(import.meta.url) + ';\n';
  const prepend = (file, text) => { modules[file].changed = text + (modules[file].changed ?? modules[file].source); };

  if (manifest.name === 'dsh-xiaomi-tts') {
    const file = 'lib/src--KGlBM-V.js';
    prepend(file, helper('communicationsContext'));
    change(file, 'Hn=[`webServer`]', 'Hn=[]');
    change(file, 'function apply(e,t){let current=', 'function apply(e,t){e=communicationsContext(e);let current=');
    change(file,
      'e.inject([`webServer`],n=>{n.plugin(SpeechHost,{current,updates:subscribeEngineUpdates,onExternalActivated:()=>activateExternalProvider(e,t)})})',
      'new SpeechHost(e,{current,updates:subscribeEngineUpdates,onExternalActivated:()=>activateExternalProvider(e,t)})');
    change(file, "e.get(`loader`)?.config.baseUrl", "e.get(`loader`)?.config?.baseUrl");
    change(file, 'e.inject([`speechSynthesis`],e=>{mt(', 'e.inject([`speechSynthesis`,`webServer`],e=>{mt(');
    change(file, 'e.inject([`speechStudio`],e=>{registerStudioRoutes(e)})',
      'e.inject([`speechStudio`,`webServer`],e=>{registerStudioRoutes(e)})');
    change(file, 'e.inject([`settings`],t=>{t.effect(', 'e.inject([`settings`,`webServer`],t=>{t.effect(');
    change(file, 'let n=[...Object.entries(ne).map(', 'if(!e.get(`webServer`))return;let n=[...Object.entries(ne).map(');
    change('lib/speech-data-DyjLds-n.js', 'D=_(b(),E),O=_(b(),`.dsh-xiaomi-tts-maintenance`)',
      'D=' + JSON.stringify(join(dir, '.maple-data', 'speech')) + ',O=' + JSON.stringify(join(dir, '.maple-data', 'speech-maintenance')));
    change('lib/passport.js', 'e.inject([`settings`],t=>{t.effect(', 'e.inject([`settings`,`webServer`],t=>{t.effect(');
  } else if (manifest.name === 'dsh-realtime-assistant') {
    change('lib/index.js', "export const inject = ['credentials', 'webServer'];", "export const inject = ['credentials'];");
    // The launcher takes the secret out of the config before apply(). Keep
    // the original empty sentinel as the only plugin-visible config value.
    section('lib/config.js', 'const SecretSentinel =', 'const choice =',
      "const SecretSentinel = z.string().default('').role('secret');\n\n");
    change('lib/index.js', "    injected.dshGo.realtime(scope => new HostRealtimeCall(ctx, config, scope.sessionId));",
      "    if (typeof injected.dshGo.realtime === 'function') {\n      injected.dshGo.realtime(scope => new HostRealtimeCall(ctx, config, scope.sessionId));\n    }");
    for (const file of ['lib/call.js', 'lib/voices.js']) {
      change(file, 'await this.ctx.credentials.resolve(credentialRef(', "await this.ctx.get('credentials')?.resolve(credentialRef(");
    }
    change('lib/voice-panel.js', '  const editor = ctx.get(\'configEditor\');', `  const settings = ctx.get('settings');
  if (settings?.writable && typeof settings.update === 'function') {
    await settings.update(ctx.fiber.entry.options.id, { conversation: { voiceName: value } });
    return;
  }
  const editor = ctx.get('configEditor');`);
  } else if (manifest.name === 'dsh-talk') {
    const file = 'lib/index.js';
    prepend(file, helper('registerTalkTranscription'));
    change(file, 'const inject = ["tools", "subprocess"];', 'const inject = ["tools"];');
    change(file, 'static inject = ["subprocess"];', 'static inject = [];');
    change(file, '\tconst resolved = resolveConfig(config);', `\tconst resolved = { ...resolveConfig(config),
\t  ...(!ctx.get('subprocess') ? { announceEnabled: false } : {}),
\t  ...(!ctx.get('webServer') ? { ttsFallbackToBrowser: false } : {}),
\t};`);
    change(file, '\tawait ctx.plugin(function mountTalkService(ctx) {\n\t\tnew TalkService(ctx, config, resolved, 5);\n\t});',
      '\tnew TalkService(ctx, config, resolved, 5);');
    change(file, '\tconst service = ctx.get("talk");', '\tconst service = ctx.get("talk");\n\tregisterTalkTranscription(ctx, service);');
    change(file, '\t\tconst engine = resolveTtsEngine(options.engine, this.resolved);', `\t\tconst engine = resolveTtsEngine(options.engine, this.resolved);
\t\tif (engine === 'browser') throw new EngineFailure('Browser speech playback requires the original connected browser client', false);
\t\tif (!this.ctx.get('subprocess')) throw new EngineFailure('Local speech synthesis requires the host subprocess service', false);`);
    change(file, 'const DEFAULT_EXPORT_DIRECTORY = ".dsh-talk/audio";', 'const DEFAULT_EXPORT_DIRECTORY = "audio";');
    change(file, 'function resolveExportDir(raw, home = homedir()) {',
      'function resolveExportDir(raw, home = ' + JSON.stringify(join(dir, '.maple-data', 'talk')) + ') {');
  } else if (manifest.name === '@sophiacyl/dsh-plugin-waves') {
    change('lib/index.js', "  if (config.autoStart !== false && process.env.WAVES_AUTOSTART !== '0') {",
      "  if (config.autoStart !== false && process.env.WAVES_AUTOSTART !== '0' && ctx.get('subprocess')) {");
    // A private package must not discover another profile's Python service/data.
    section('lib/host/service.js', 'export function resolveServiceDir(config) {', '\n// 服务配置里的模型可见开关;', `export function resolveServiceDir(config) {
  const directory = join(ROOT, 'service')
  if (config?.servicePath && config.servicePath !== directory) throw Error('Service path must use this plugin private service directory')
  return directory
}
`);
  } else if (manifest.name === 'dsh-aiyayi') {
    change('lib/index.js', '    prewarmDriveBusTypes()', '    // The private host does not discover other drives.');
    change('lib/index.js', '  autostartDashboard()', "  if (ctx.get('webServer') && ctx.get('subprocess')) autostartDashboard()");
    change('lib/index.js', '    const selfBootResult = ensureModelInstalled()',
      "    const selfBootResult = ctx.get('subprocess') ? ensureModelInstalled() : undefined");
    change('lib/home.js', 'const HOME = homedir()', 'const HOME = ' + JSON.stringify(join(dir, '.maple-data')));
    section('lib/home.js', 'const POINTER_FALLBACK_PATH =', '\n/**\n * 测试唯一入口', 'const POINTER_FALLBACK_PATH = null\n');
    change('lib/home.js', '  const env = process.env.AIYAYI_HOME', '  const env = undefined');
    change('lib/home.js', '      if (!isAbsolute(primary)) {', '      if (!isAbsolute(primary) || !isInside(primary, HOME)) {');
    change('lib/home.js', '      value = { exists: true, data: { ...parsed, primary,', `      if (legacy.some(path => !isAbsolute(path) || !isInside(path, HOME))
          || parsed.root && (typeof parsed.root !== 'string' || !isInside(parsed.root, HOME))) {
        throw Error('Memory pointer must remain in this plugin private directory')
      }
      value = { exists: true, data: { ...parsed, primary,`);
    change('lib/home.js', 'export function setRoot(root) {', `export function setRoot(root) {
  if (root && !isInside(resolve(root), HOME)) throw Error('Memory path must remain in this plugin private directory')`);
    change('lib/home.js', 'export function preflight(target, opts = {}) {', `export function preflight(target, opts = {}) {
  if (typeof target !== 'string' || !isInside(resolve(target), HOME)) return reject('Memory path must remain in this plugin private directory')`);
    change('lib/home.js', '  if (isInside(absolute, PKG_DIR)) {', '  if (isInside(absolute, PKG_DIR) && !isInside(absolute, HOME)) {');
    section('lib/home.js', 'export function listCandidatePaths(opts = {}) {', '\n/* ------------------------------------------------------------------ *\n * 健康检查',
      'export function listCandidatePaths() { return { candidates: [], excluded: [] } }\n');
  }
  return pinnedModules(dir, Object.fromEntries(Object.entries(modules).map(([file, module]) => [file, {
    digest: module.digest, replacements: [[module.source, module.changed ?? module.source]],
  }])));
}

// Provided services enter this package during apply. Read their live ownership
// through the host context, including callbacks made by optional injections.
export function communicationsContext(ctx) {
  const view = Object.create(ctx);
  for (const name of ['speechSynthesis', 'speechStudio', 'passportRecognition', 'qqbotSpeechRules']) {
    Object.defineProperty(view, name, { get: () => ctx.get(name) });
  }
  view.inject = (keys, callback) => ctx.inject(keys, inner => callback(communicationsContext(inner)));
  return view;
}

// The original Talk service already owns FunASR/Whisper parsing, limits and
// cancellation. Expose that business method where the browser Typert UI is absent.
export function registerTalkTranscription(ctx, service) {
  ctx.tools.register({
    name: 'talk_transcribe',
    description: 'Transcribe explicitly supplied base64 16 kHz mono WAV with the configured Talk FunASR or Whisper engine.',
    parameters: { type: 'object', additionalProperties: false, required: ['audioData'], properties: {
      audioData: { type: 'string', minLength: 4, maxLength: 22369624 },
    } },
    isConcurrencySafe: () => true,
    async execute(args, exec) {
      if (!args || typeof args.audioData !== 'string' || !args.audioData.length || args.audioData.length > 22369624
          || Object.keys(args).some(key => key !== 'audioData')) throw Error('Expected base64 WAV audioData');
      const bytes = Buffer.from(args.audioData, 'base64');
      if (bytes.toString('base64') !== args.audioData || bytes.length < 44 || bytes.length > 16777216
          || bytes.toString('ascii', 0, 4) !== 'RIFF' || bytes.toString('ascii', 8, 12) !== 'WAVE') {
        throw Error('Expected a base64 WAV file of at most 16 MiB');
      }
      exec.signal?.throwIfAborted();
      return JSON.stringify(await service.transcribe(args.audioData, exec.signal));
    },
  });
}
