import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const digests = {
  'package.json': 'd127c0d129ac105419d0a4be2cbb2f1cd8a2086f9a3ab1a735d5c3fdda3d2cab',
  'cordis.patch.yml': 'ca6fa67e0290caba0ebea53a7276c730f743e930d001908b154464e0e3ab062f',
  'lib/index.js': '81a83836e2741042012373b529e2d51a6f26ae06df7f781c3c09f371cef41df4',
  'lib/lit.js': '39a87f59d4758ef178675a863c9145f0a818c0ee28092066577e81d7f68e2694',
};

const entrySource = `import { registerLitTools } from './lit.js';
export const name = 'dsh-science';
export const inject = ['tools'];
export function apply(ctx) { registerLitTools(ctx); }
`;

// The original DOI tool is independent of the Web workbench and project store.
// Keep its implementation intact; the other suite services are not mounted.
export async function suitesLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-science-plugin' || manifest.version !== '0.15.1'
      || manifest.type !== 'module' || manifest.main !== 'lib/index.js'
      || manifest.exports?.['.'] !== './lib/index.js'
      || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') return;
  const verified = await Promise.all(Object.entries(digests).map(async ([file, digest]) => {
    const bytes = await readFile(join(dir, file)).catch(() => null);
    return bytes && createHash('sha256').update(bytes).digest('hex') === digest;
  }));
  if (verified.some(value => !value)) return;
  const indexUrl = pathToFileURL(join(dir, 'lib/index.js')).href;
  const modules = new Map(['lib/index.js', 'lib/lit.js'].map(file => [pathToFileURL(join(dir, file)).href, digests[file]]));
  // The published patch evaluates Web-profile expressions for action cards.
  // Loader's empty-patch path mounts this package's own exported entry.
  manifest.dsh = { ...manifest.dsh, bundle: { ...manifest.dsh.bundle, patch: [] } };
  return (url, context, next) => {
    const result = next(url, context);
    if (!modules.has(url)) return result;
    if (result.format !== 'module' || result.source == null
        || createHash('sha256').update(Buffer.from(result.source)).digest('hex') !== modules.get(url)) {
      throw Error('Fixed Science module identity changed');
    }
    return url === indexUrl ? { ...result, source: entrySource } : result;
  };
}
