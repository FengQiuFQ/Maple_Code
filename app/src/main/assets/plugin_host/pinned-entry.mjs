import { createHash } from 'node:crypto';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

// Apply the entire correction to a known ESM entry or pass through unchanged.
// No package file is rewritten; the installed bytes still identify the release.
export function pinnedEntry(dir, digest, replacements) {
  return pinnedModules(dir, { 'lib/index.js': { digest, replacements } });
}

export function pinnedModules(dir, modules) {
  const entries = new Map(Object.entries(modules).map(([file, spec]) => [pathToFileURL(join(dir, file)).href, spec]));
  return (url, context, next) => {
    const result = next(url, context);
    if (!entries.has(url) || result.format !== 'module' || result.source == null) return result;
    const { digest, replacements } = entries.get(url);
    const bytes = Buffer.from(result.source);
    if (createHash('sha256').update(bytes).digest('hex') !== digest) return result;
    let source = bytes.toString('utf8');
    for (const [before, after] of replacements) {
      if (source.indexOf(before) < 0 || source.indexOf(before) !== source.lastIndexOf(before)) return result;
      source = source.replace(before, () => after);
    }
    return { ...result, source };
  };
}
