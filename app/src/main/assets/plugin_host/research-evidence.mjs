import { realpath } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { isAbsolute, join, relative } from 'node:path';
import { pathToFileURL } from 'node:url';

// The research packages ship their own REP provider. Mount the declared local
// peer instead of substituting a host implementation of its store or protocol.
export async function mountResearchEvidence(loader, getRoot) {
  if (loader.services.has('researchEvidence')) return loader.services.get('researchEvidence');
  const declared = { ...loader.manifest.peerDependencies, ...loader.manifest.dependencies };
  const require = createRequire(join(loader.dir, 'package.json'));
  for (const name of ['dsh-research-core', '@perrylink/dsh-research-core']) {
    if (!Object.hasOwn(declared, name)) continue;
    let entry;
    try { entry = await realpath(require.resolve(name)); }
    catch (error) {
      if (error.code === 'MODULE_NOT_FOUND' || error.code === 'ERR_MODULE_NOT_FOUND') continue;
      loader.report(`Research evidence provider: ${error.message}`);
      return;
    }
    let provided;
    try {
      const rel = relative(join(loader.dir, 'node_modules', name), entry);
      if (!rel || rel.startsWith('..') || isAbsolute(rel)) throw Error('Research core must be package-local');
      const core = await import(pathToFileURL(entry).href);
      const root = await getRoot();
      if (typeof root !== 'string' || !isAbsolute(root)) throw Error('Research evidence root must be an absolute path');
      const ctx = {
        logger: loader.logger(),
        get: key => loader.services.get(key),
        reflect: {
          provide(key, value, check) {
            if (key !== 'researchEvidence' || check) throw Error('Unsupported research core service registration');
            if (loader.services.has(key)) throw Error(`Service already registered: ${key}`);
            provided = value;
            loader.services.set(key, value);
            return loader.own(() => { if (loader.services.get(key) === value) loader.services.delete(key); });
          },
        },
      };
      await core.apply(ctx, { root });
      const service = loader.services.get('researchEvidence');
      if (!service) throw Error('Research core did not register its evidence service');
      return service;
    } catch (error) {
      if (provided && loader.services.get('researchEvidence') === provided) loader.services.delete('researchEvidence');
      loader.report(`Research evidence provider: ${error.message}`);
      return;
    }
  }
}
