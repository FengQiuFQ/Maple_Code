import { spawn } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { createInterface } from 'node:readline';

// This fixture belongs to Maple_Code and is inspected, never installed or executed.
const root = import.meta.dirname;
const fixture = path.join(root, 'verification/probe.apk');
const expectedHash = createHash('sha256').update(await readFile(fixture)).digest('hex');
const child = spawn(process.execPath, [path.join(root, 'runtime/scripts/rea.mjs'), 'mcp'], {
  cwd: root, env: process.env, stdio: ['pipe', 'pipe', 'pipe'],
});
const pending = new Map();
let nextId = 1;
let stderr = '';
let exited = false;
const closed = new Promise(resolve => child.once('close', () => { exited = true; resolve(); }));
child.once('error', error => {
  for (const request of pending.values()) request.reject(error);
});
child.stderr.on('data', data => { stderr = (stderr + data).slice(-4000); });
createInterface({ input: child.stdout }).on('line', line => {
  let response;
  try { response = JSON.parse(line); } catch { return; }
  const request = pending.get(response.id);
  if (!request) return;
  pending.delete(response.id);
  clearTimeout(request.timeout);
  response.error ? request.reject(new Error(JSON.stringify(response.error))) : request.resolve(response.result);
});
function request(method, params, timeoutMs = 60000) {
  return new Promise((resolve, reject) => {
    const id = nextId++;
    const timeout = setTimeout(() => {
      pending.delete(id);
      reject(new Error(`${method} timed out; ${stderr}`));
    }, timeoutMs);
    pending.set(id, { resolve, reject, timeout });
    child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', id, method, params })}\n`);
  });
}
function requireResult(result, operation) {
  if (result.isError || !result.structuredContent) {
    throw new Error(`${operation}: ${JSON.stringify(result).slice(0, 3000)}`);
  }
  return result.structuredContent.normalized_result;
}
try {
  const init = await request('initialize', {
    protocolVersion: '2025-11-25', capabilities: {}, clientInfo: { name: 'Maple_Code', version: '1' },
  });
  if (init.serverInfo?.version !== '6.10.1') throw new Error('REA runtime version mismatch');
  child.stdin.write(`${JSON.stringify({ jsonrpc: '2.0', method: 'notifications/initialized' })}\n`);
  const listed = await request('tools/list', {});
  for (const name of ['inspect_byte_entropy', 'inspect_android_package']) {
    if (!listed.tools?.some(tool => tool.name === name)) throw new Error(`Missing tool: ${name}`);
  }
  console.log(`REA stdio: ${listed.tools.length} tools, protocol ${init.protocolVersion}`);
  const entropy = requireResult(await request('tools/call', {
    name: 'inspect_byte_entropy', arguments: { path: fixture, detail: 'summary' },
  }), 'inspect_byte_entropy');
  if (entropy.summary?.artifact?.sha256 !== expectedHash) throw new Error('File analysis hash mismatch');
  console.log(`REA file analysis: sha256 ${expectedHash}`);
  const android = requireResult(await request('tools/call', {
    name: 'inspect_android_package', arguments: { path: fixture, detail: 'summary' },
  }, 120000), 'inspect_android_package');
  const summary = android.summary;
  if (summary?.package_name !== 'dev.mapleai.fixture' || summary.class_count < 1 ||
      summary.engine?.version !== '0.7.1' ||
      summary.engine?.artifact_sha256 !== '6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75') {
    throw new Error(`JADX verification mismatch: ${JSON.stringify(summary)}`);
  }
  console.log(`REA JADX: ${summary.package_name}, ${summary.class_count} classes, provider ${summary.engine.version}`);
  await request('tools/call', { name: 'close_binary', arguments: {} });
} finally {
  child.stdin.end();
  const timer = setTimeout(() => { if (!exited) child.kill('SIGTERM'); }, 10000);
  timer.unref();
  await closed;
  clearTimeout(timer);
  for (const request of pending.values()) clearTimeout(request.timeout);
}
