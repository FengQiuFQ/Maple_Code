import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const digests = {
  'package.json': '895238040b12b5d884afe14e28b07758f65b755fe47dfc28e3f3476f2bb3d4df',
  'index.js': '944652c52d4a314976decae4e5eb586dea9e03de709efa6fa96d8a1af25d6cdf',
  'cordis.patch.yml': '3baf5c94b0bc7057de2805577d593e5948ecf3a394879227ed6af5f8bebfcf23',
  'asr-server.mjs': 'd8ad4ed8caa015527887092376141acd4968eee978099f61330df9548237d575',
};

// The published patch still mounts its development name @local/engine-bridge.
// In the mobile host the package is a client of an existing loopback service.
// Never start the original inbox watcher, HTTP listeners or native children.
export async function assistLoadHook(dir, manifest) {
  if (manifest?.name !== '@hi_wonderful/dsh-go-assist' || manifest.version !== '1.0.0'
      || manifest.type !== 'module' || manifest.main !== undefined
      || manifest.exports?.['.'] !== './index.js'
      || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') return;
  const files = await Promise.all(Object.entries(digests).map(async ([file, digest]) => {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    return bytes && createHash('sha256').update(bytes).digest('hex') === digest;
  }));
  if (files.some(verified => !verified)) return;
  const hook = pinnedModules(dir, {
    'index.js': { digest: digests['index.js'], replacements: [
      ["export const inject = ['agents', 'sessions'];", `import { registerAssist } from ${JSON.stringify(import.meta.url)};
export const inject = ['commands', 'workingDirectory'];`],
      ['export function apply(ctx, config = {}) {', `export const Config = { type: 'object', properties: {
  httpPort: { type: 'integer', minimum: 1, maximum: 65535, default: DEFAULTS.httpPort },
  asrPort: { type: 'integer', minimum: 1, maximum: 65535, default: DEFAULTS.asrPort },
  asrToken: { type: 'string', writeOnly: true, format: 'password' },
} };
export function apply(ctx, config) { registerAssist(ctx, config, DEFAULTS); }
function applyWithEngine(ctx, config = {}) {`],
    ] },
  });
  // Loader's empty-patch path mounts the manifest's own exported entry. Only
  // this in-memory manifest changes; installed package and patch bytes stay intact.
  manifest.dsh = { ...manifest.dsh, bundle: { ...manifest.dsh.bundle, patch: [] } };
  return hook;
}

export function registerAssist(ctx, config, defaults) {
  async function request(port, path, signal, init) {
    if (!Number.isInteger(port) || port < 1 || port > 65535) throw Error('Invalid bridge port');
    const response = await fetch('http://127.0.0.1:' + port + path, { ...init, signal, redirect: 'error' });
    if (!response.ok) {
      await response.body?.cancel();
      throw Error('Assist ' + path + ': HTTP ' + response.status);
    }
    const parts = [];
    let size = 0;
    for await (const part of response.body) {
      if ((size += part.length) > 256 * 1024) throw Error('Assist response exceeds limit');
      parts.push(part);
    }
    return JSON.parse(Buffer.concat(parts).toString('utf8'));
  }
  ctx.commands.register({
    name: 'assist-status',
    async handler({ signal }) {
      const { ok, status, asr, router } = await request(config.httpPort, '/health', signal);
      if (ok !== true || typeof status !== 'string') throw Error('Invalid Assist health response');
      return { status, asr, router };
    },
  });
  ctx.commands.register({
    name: 'assist-ask', input: { hint: 'text' },
    async handler({ rawInput, signal }) {
      if (!rawInput.trim()) throw Error('Assist: text is required');
      const { reply } = await request(config.httpPort, '/ask', signal, {
        method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ text: rawInput }),
      });
      if (typeof reply !== 'string') throw Error('Invalid Assist reply');
      return reply;
    },
  });
  ctx.commands.register({
    name: 'assist-transcribe', input: { hint: 'audio.wav' },
    async handler({ rawInput, session, signal }) {
      const { privateFileReader } = await import('./private-files.mjs');
      const cwd = ctx.workingDirectory.get(session);
      const fs = privateFileReader({ workingDirectory: { defaultDirectory: cwd }, workspaces: new Map() });
      const target = await fs.resolve(rawInput.trim(), { signal });
      const wav = await fs.readBytes(target, signal, defaults.asrMaxAudioBytes);
      if (wav.length <= 44 || wav.toString('ascii', 0, 4) !== 'RIFF' || wav.toString('ascii', 8, 16) !== 'WAVEfmt ' ||
          wav.readUInt32LE(16) !== 16 || wav.readUInt16LE(20) !== 1 || wav.readUInt16LE(22) !== 1 ||
          wav.readUInt32LE(24) !== 16000 || wav.readUInt16LE(34) !== 16 || wav.toString('ascii', 36, 40) !== 'data' ||
          wav.readUInt32LE(40) !== wav.length - 44 || wav.length % 2) throw Error('Expected mono PCM16 16 kHz WAV');
      const token = config.asrToken || defaults.asrToken;
      const { text } = await request(config.asrPort, '/transcribe', signal, {
        method: 'POST', headers: { 'x-dsh-token': token, 'content-type': 'audio/wav' }, body: wav,
      });
      if (typeof text !== 'string') throw Error('Invalid Assist transcription');
      return text.trim();
    },
  });
}
