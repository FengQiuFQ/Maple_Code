/*
 * Adapted from @deepseek-ai/dsh-launch-environment@0.3.0-rc.2, lib/index.js.
 * Source: https://registry.npmjs.org/@deepseek-ai/dsh-launch-environment/-/dsh-launch-environment-0.3.0-rc.2.tgz
 * Lock SRI: sha512-8H3tYcps6nXlHSjEBZpxhjGzDZYnHxREb99rktezs8qO9Bv+FoN4GMKSsVN8TTC07S2lyZl8M0/nyVZKsrOEuA==
 * Repository: https://github.com/deepseek-ai/deepseek-harness/tree/main/packages/util/launch-environment
 *
 * MIT License
 *
 * Copyright (c) 2026 DeepSeek
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

const SOURCE_ORDER = ['process', 'project-env', 'user-env'];
const lookupKey = name => process.platform === 'win32' ? name.toUpperCase() : name;

// Copy only values explicitly supplied by the caller. The host owns which
// launch-time variables enter its snapshot; this module performs no discovery.
export function createLaunchEnvironmentSnapshot(layers) {
  const bySource = new Map();
  for (const layer of layers) bySource.set(layer.source, {
    ...(layer.path === undefined ? {} : { path: layer.path }),
    values: new Map(Object.entries(layer.values).map(([name, value]) => [lookupKey(name), value])),
  });
  const getFrom = (name, sources) => {
    const key = lookupKey(name);
    for (const source of SOURCE_ORDER) {
      if (!sources.includes(source)) continue;
      const layer = bySource.get(source), value = layer?.values.get(key);
      if (value === undefined) continue;
      return { value, source, ...(layer.path === undefined ? {} : { path: layer.path }) };
    }
  };
  return { get: name => getFrom(name, SOURCE_ORDER), getFrom };
}

export const DSH_LAUNCH_ENVIRONMENT_KEY = 'launchEnvironment';

export function launchEnvironmentOf(ctx) {
  const snapshot = ctx.get(DSH_LAUNCH_ENVIRONMENT_KEY);
  if (snapshot === undefined || snapshot === null) throw Error('Launch environment snapshot is not available');
  return snapshot;
}

export function launchedThroughSsh(environment) {
  return ['SSH_CONNECTION', 'SSH_TTY'].some(name => {
    const value = environment.getFrom(name, ['process'])?.value;
    return value !== undefined && value !== '';
  });
}
