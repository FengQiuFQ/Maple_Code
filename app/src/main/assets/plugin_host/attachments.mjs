// Stdio chunk transport for upstream single-use, connection-scoped attachments.
import { randomBytes } from 'node:crypto';
import { closeSync, fstatSync, openSync, readSync, realpathSync } from 'node:fs';
import { extname, isAbsolute, relative } from 'node:path';
import { AttachmentRuntime } from './native/attachment-runtime.js';
import { insidePackage } from './native/manifest.js';

const CHUNK_BYTES = 24 * 1024;
const TOKEN = /^[A-Za-z0-9_-]{32}$/;
const IMAGE_TYPES = { '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp': 'image/webp', '.gif': 'image/gif' };

function assetSnapshot(rec, src, limit) {
  const path = src.slice('asset:'.length);
  const mediaType = IMAGE_TYPES[extname(path).toLowerCase()];
  const candidate = rec.parsed.assetsDir && insidePackage(rec.parsed.assetsDir, path);
  if (!mediaType || !candidate) throw Error('Invalid attachment asset path');
  const dir = realpathSync(rec.parsed.assetsDir), file = realpathSync(candidate);
  const rel = relative(dir, file);
  if (!rel || rel.startsWith('..') || isAbsolute(rel)) throw Error('Invalid attachment asset path');
  const fd = openSync(file, 'r');
  try {
    const info = fstatSync(fd);
    if (!info.isFile() || info.size < 1 || info.size > limit) throw Error('Attachment asset exceeds limit');
    // Read no more than the checked size, even if the plugin appends concurrently.
    const body = Buffer.allocUnsafe(info.size);
    let offset = 0;
    while (offset < body.length) {
      const count = readSync(fd, body, offset, body.length - offset, offset);
      if (!count) throw Error('Attachment asset changed while reading');
      offset += count;
    }
    if (readSync(fd, Buffer.allocUnsafe(1), 0, 1, offset)) throw Error('Attachment asset changed while reading');
    return { body, mediaType };
  } finally { closeSync(fd); }
}

export function createAttachments(core, pkg) {
  const conn = { id: randomBytes(24).toString('base64url'), helloed: true,
    ws: { closed: false }, features: ['attach'] };
  const grants = new Map(); // Only opaque stage tokens and metadata; buffers stay in the bounded upstream pool.
  const fail = (status, code, message) => { throw Object.assign(Error(message), { status, code }); };
  const runtime = new AttachmentRuntime(core, { fail });
  const stage = (name, spec) => {
    if (conn.ws.closed || name !== pkg) throw Error('Attachment does not belong to this plugin process');
    return runtime.stage(name, spec);
  };
  core.stageAttachmentFn = stage;

  function current(rec) {
    const now = core.plugin(pkg);
    return !conn.ws.closed && now && core.stateOf(now) === 'ok' && now.pkg === rec.pkg
      && now.uid === rec.uid && now.stamp === rec.stamp && now.parsed.capabilities?.includes('attach');
  }

  function prune() {
    for (const [src, grant] of grants) if (!runtime.staged.has(grant.token)) grants.delete(src);
  }

  return {
    features: ['attach'],
    bind(effects, rec, issues) {
      prune();
      return effects.filter(effect => {
        if (effect.type !== 'attach') return true;
        const reject = message => {
          issues.push({ path: '/runtime/effects', code: 'bad-effect', severity: 'warn', message });
          return false;
        };
        if (rec.pkg !== pkg || !current(rec)) return reject('Attachment plugin is no longer active');
        if (typeof effect.src !== 'string' || (!effect.src.startsWith('asset:')
          && (!effect.src.startsWith('stage:') || !TOKEN.test(effect.src.slice(6))))) return reject('Invalid attachment source');
        if (grants.has(effect.src)) return reject('Attachment is already bound to this connection');
        let src = effect.src, stagedAsset;
        try {
          if (src.startsWith('asset:')) {
            const snapshot = assetSnapshot(rec, src, Math.min(core.limits.assetBytes, core.limits.attachmentBytes));
            src = stagedAsset = stage(pkg, { name: effect.name, ...snapshot });
            // Assets share staged-attachment lifetime, count and memory budgets.
            effect.mediaType = snapshot.mediaType;
          }
          const bound = { ...effect, src };
          if (!runtime.bind([bound], rec, conn, issues).length) {
            const entry = stagedAsset && runtime.staged.get(stagedAsset.slice(6));
            if (entry) runtime.revoke(entry);
            return false;
          }
          const token = src.slice(6);
          grants.set(effect.src, { token, name: effect.name, mediaType: bound.mediaType, next: 0 });
          effect.bytes = bound.bytes;
          effect.mediaType = bound.mediaType;
          return true;
        } catch (error) {
          if (stagedAsset) {
            const entry = runtime.staged.get(stagedAsset.slice(6));
            if (entry) runtime.revoke(entry);
          }
          return reject(error.message);
        }
      });
    },
    read(params, rec) {
      prune();
      if (params.pkg !== undefined && params.pkg !== pkg) fail(404, 'not-found', 'No active attachment');
      const grant = typeof params.src === 'string' && grants.get(params.src);
      const entry = grant && runtime.staged.get(grant.token);
      if (!entry || !entry.bound || entry.pkg !== pkg || entry.conn !== conn) fail(404, 'not-found', 'No active attachment');
      if (!current(rec) || entry.uid !== rec.uid || entry.stamp !== rec.stamp) {
        grants.delete(params.src);
        runtime.revoke(entry);
        fail(410, 'cancelled', 'Attachment expired');
      }
      if (!Number.isSafeInteger(params.offset) || params.offset !== grant.next
        || !Number.isSafeInteger(params.maxBytes) || params.maxBytes < 1 || params.maxBytes > CHUNK_BYTES) {
        fail(400, 'bad-request', 'Invalid attachment chunk offset or size');
      }
      const end = Math.min(entry.bytes, params.offset + params.maxBytes);
      const result = { name: grant.name, mediaType: grant.mediaType, bytes: entry.bytes,
        data: entry.buffer.subarray(params.offset, end).toString('base64'), offset: params.offset, eof: end === entry.bytes };
      grant.next = end;
      if (result.eof) { grants.delete(params.src); runtime.revoke(entry); }
      return result;
    },
    dispose() {
      conn.ws.closed = true;
      grants.clear();
      runtime.drop(conn);
      runtime.dispose();
      if (core.stageAttachmentFn === stage) core.stageAttachmentFn = undefined;
    },
  };
}
