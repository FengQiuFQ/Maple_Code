/*
 * Selected environment helpers from DeepSeek Harness 0.3.0-rc.2:
 * @deepseek-ai/dsh-subprocess, lib/index.js (scrubbedParentEnv):
 * sha512-fgCYqvw2ZpiYWFIUB4bPu+oNj1j4WxS6aJw76CeUClmCGrLNIGv0lZW2se7bXzUnyTqszG0webfh+6lYjf0BOQ==
 * @deepseek-ai/dsh-http-proxy, lib/index.js (proxyEnvironmentForChild):
 * sha512-yy095RkPS95PuToR7k+XWb+JIQp+sTl4SOxIbGJtbgs9r1w7L5v7IPwxMFVEt5kJaGWmFhI03lU+NKkyk8TxoA==
 * Registry source: https://registry.npmjs.org/@deepseek-ai/{package}/-/{package}-0.3.0-rc.2.tgz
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

const SENSITIVE_ENV_PATTERN = /KEY|PASSWORD|SECRET|TOKEN/i;
const POLICY_ENV_NAMES = {
  httpProxy: ['http_proxy', 'HTTP_PROXY'],
  httpsProxy: ['https_proxy', 'HTTPS_PROXY'],
  noProxy: ['no_proxy', 'NO_PROXY'],
};
const SUPPORTED_PROTOCOLS = new Set(['http:', 'https:']);

function isSupportedProxyUrl(value) {
  const parsed = URL.parse(value);
  return parsed !== null && SUPPORTED_PROTOCOLS.has(parsed.protocol);
}

// The only adaptations are explicit parent-environment and proxy-state inputs.
// Proxy installation/transport belongs to the host; this helper neither installs
// a policy nor reads any files. The peer never exposes these private inputs.
export function createSubprocessEnvironment(readParentEnvironment, proxyState = {}) {
  function proxyEnvironmentForChild() {
    const policy = proxyState.active;
    const inherited = proxyState.inheritedProxyEnv;
    if (policy === void 0 || policy.source === 'none' || inherited === void 0) return {};
    const overlay = { NODE_USE_ENV_PROXY: '1' };
    for (const [field, names] of Object.entries(POLICY_ENV_NAMES)) {
      const resolved = policy[field];
      const named = field !== 'noProxy' && names.some(name => inherited[name] !== void 0);
      for (const name of names) overlay[name] = named ? inherited[name] : resolved;
    }
    if ([...POLICY_ENV_NAMES.httpProxy, ...POLICY_ENV_NAMES.httpsProxy].some(name => overlay[name] !== void 0 && !isSupportedProxyUrl(overlay[name]))) delete overlay.NODE_USE_ENV_PROXY;
    return overlay;
  }

  function scrubbedParentEnv() {
    const env = {};
    for (const [key, value] of Object.entries(readParentEnvironment())) if (value !== void 0 && !SENSITIVE_ENV_PATTERN.test(key) && !key.toUpperCase().startsWith('DSH_')) env[key] = value;
    for (const [name, value] of Object.entries(proxyEnvironmentForChild())) if (value === void 0) Reflect.deleteProperty(env, name);
    else env[name] = value;
    return env;
  }

  return { scrubbedParentEnv, proxyEnvironmentForChild };
}
