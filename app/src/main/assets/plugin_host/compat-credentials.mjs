// Context helpers from @deepseek-ai/dsh-credentials 0.3.0-rc.2, lib/index.js.
// MIT, Copyright (c) 2026 DeepSeek. See assets/licenses/dsh-go-runtime-peers-MIT.txt.
import { brandString } from './vendor/dsh-brand.mjs';
import { launchEnvironmentOf } from './compat-launch-environment.mjs';

const REF_PATTERN = /^[A-Za-z_][A-Za-z0-9_]*$/;
const KEY_SEGMENT_PATTERN = /^[a-z][a-z0-9-]*$/;
const LEGAL_API_KEY = /^[\x21-\x7e]+$/;

export function normalizeApiKey(raw) {
  const value = raw.trim();
  if (!value) return { ok: false, reason: 'empty' };
  if (!LEGAL_API_KEY.test(value)) return { ok: false, reason: 'illegalCharacters' };
  return { ok: true, value };
}

// The host exposes only its explicitly scoped snapshot, never process.env.
export async function resolveCredentialRef(ctx, ref) {
  const credentials = ctx.get('credentials');
  if (credentials !== undefined) return (await credentials.resolve(ref))?.value;
  const value = launchEnvironmentOf(ctx).get(ref)?.value;
  return value === undefined || value.length === 0 ? undefined : value;
}

export function credentialRef(value) {
  if (!REF_PATTERN.test(value)) throw new TypeError(`credential ref "${value}" must match ${String(REF_PATTERN)}`);
  return brandString(value);
}

export function credentialKey(scope, id) {
  for (const segment of [scope, id]) {
    if (!KEY_SEGMENT_PATTERN.test(segment)) throw new TypeError(`credential key segment "${segment}" must match ${String(KEY_SEGMENT_PATTERN)}`);
  }
  return brandString(`${scope}/${id}`);
}
