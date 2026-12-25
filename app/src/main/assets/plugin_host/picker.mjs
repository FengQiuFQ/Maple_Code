// Stdio transport for the upstream single-use native file and prompt runtimes.
import { randomBytes } from 'node:crypto';
import { PassThrough } from 'node:stream';
import { FilePickerRuntime } from './native/file-picker-runtime.js';
import { PromptRuntime } from './native/prompt-runtime.js';
import { FILE_LIMITS } from './native/capabilities.js';

const CHUNK_BYTES = 24 * 1024;
const TOKEN = /^[A-Za-z0-9_-]{32}$/;

export function createPicker(core) {
  const conn = { id: randomBytes(24).toString('base64url'), helloed: true,
    ws: { closed: false }, features: ['files', 'prompt'] };
  const uploads = new Map();
  const fail = (status, code, message) => { throw Object.assign(Error(message), { status, code }); };
  const sendJson = (res, status, value) => { res.result = value; };
  const files = new FilePickerRuntime(core, { fail, sendJson });
  const prompts = new PromptRuntime(core, { fail });

  function entry(request) {
    const e = typeof request === 'string' && TOKEN.test(request) && files.requests.get(request);
    if (!e) fail(404, 'not-found', 'No active file selection');
    if (!files.alive(e)) { files.revoke(e); fail(410, 'cancelled', 'File selection expired'); }
    return e;
  }

  function upload(token) {
    const state = typeof token === 'string' && uploads.get(token);
    if (!state) fail(404, 'not-found', 'No active file upload');
    entry(state.request);
    if (state.error) throw state.error;
    return state;
  }

  async function abandon(request) {
    for (const [key, state] of uploads) {
      if (state.request !== request) continue;
      uploads.delete(key);
      state.req.destroy();
      await state.done.catch(() => {});
    }
  }

  return {
    features: [...conn.features],
    capture(rec, invocation) {
      return { files: files.captureInvocation(rec, invocation),
        prompt: prompts.captureInvocation(rec, invocation) };
    },
    bind(effects, rec, scope, locale, source, issues, invocation) {
      let result = files.bind(effects, rec, conn, scope, locale, source, issues, invocation?.files);
      if (source.promptId === undefined) {
        result = prompts.bind(result, rec, conn, scope, locale, source, issues, invocation?.prompt);
      }
      return result;
    },
    consume(promptId, body) { return prompts.consume(promptId, body, conn); },
    async request(op, params) {
      if (op === 'picker.begin') {
        const e = entry(params.request);
        if (e.uploading || e.delivering) fail(409, 'busy', 'File selection is busy');
        if (typeof params.name !== 'string' || typeof params.mediaType !== 'string') {
          fail(400, 'bad-request', 'File name and media type are required');
        }
        if (params.bytes !== undefined && (!Number.isSafeInteger(params.bytes) || params.bytes < 0 || params.bytes > FILE_LIMITS.bytes)) {
          fail(413, 'too-large', 'File exceeds 8 MiB');
        }
        const token = randomBytes(24).toString('base64url');
        const req = new PassThrough({ highWaterMark: CHUNK_BYTES });
        req.headers = { 'content-type': 'application/octet-stream' };
        if (params.bytes !== undefined) req.headers['content-length'] = String(params.bytes);
        req.on('close', () => { if (!req.readableEnded) req.emit('aborted'); });
        // Keep only display metadata. URI and device paths never enter this API.
        const url = new URL('http://stdio.invalid/');
        url.searchParams.set('name', params.name);
        url.searchParams.set('mediaType', params.mediaType);
        const res = { destroyed: false };
        const state = { request: params.request, req, done: undefined, error: undefined };
        const aborted = () => { uploads.delete(token); req.destroy(); };
        e.controller.signal.addEventListener('abort', aborted, { once: true });
        state.done = files.upload(req, res, url, e).then(() => res.result).catch(error => {
          state.error = error;
          uploads.delete(token);
          req.destroy();
          throw error;
        }).finally(() => e.controller.signal.removeEventListener('abort', aborted));
        state.done.catch(() => {});
        if (state.error) throw state.error;
        uploads.set(token, state);
        return { upload: token, chunkBytes: CHUNK_BYTES };
      }
      if (op === 'picker.chunk') {
        const state = upload(params.upload);
        const data = params.data;
        if (typeof data !== 'string' || data.length > CHUNK_BYTES * 4 / 3
          || data.length % 4 !== 0 || !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(data)) {
          fail(400, 'bad-request', 'Invalid file chunk');
        }
        const buffer = Buffer.from(data, 'base64');
        if (!buffer.length || buffer.length > CHUNK_BYTES) fail(400, 'bad-request', 'Invalid file chunk size');
        await new Promise((resolve, reject) => state.req.write(buffer, error => error ? reject(error) : resolve()));
        if (state.error) throw state.error;
        return {};
      }
      if (op === 'picker.end') {
        const state = upload(params.upload);
        state.req.end();
        try { return await state.done; }
        finally { uploads.delete(params.upload); }
      }
      if (op === 'picker.complete') {
        if (!['selected', 'cancelled', 'error'].includes(params.status)) fail(400, 'bad-request', 'Invalid file selection status');
        if (params.status !== 'selected') await abandon(params.request);
        const e = entry(params.request);
        if (e.uploading || e.delivering) fail(409, 'busy', 'File selection is busy');
        const res = { destroyed: false };
        await files.complete(res, e, params.status);
        return res.result;
      }
      throw Error(`Unknown picker operation: ${op}`);
    },
    dispose() {
      conn.ws.closed = true;
      for (const state of uploads.values()) state.req.destroy();
      uploads.clear();
      files.dispose();
      prompts.dispose();
    },
  };
}
