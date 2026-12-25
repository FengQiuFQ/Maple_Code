import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

const releases = {
  '0.1.2': ['6d7480cab19665f7791d2498e4e3e780d28f2df6698b139d82832620b3cbf39d', 'c80978cdded000b756178c17cb9c3bc556fa208d2b4e309a5c74eb80b69938a9'],
  '0.1.5': ['85c28bf361ba786a5b71650801f3e18e99fa842ccb3c3d0c082bd877e38a985c', '674ef718947b1e0dccb91b595113c170f94ede825ce91cbb814ccee276289db6'],
};

export async function screenConfirmLoadHook(dir, manifest) {
  if (manifest?.name !== 'dsh-screen-read-confirm' || !Object.hasOwn(releases, manifest.version) ||
      manifest.exports?.['.'] !== './index.mjs' || manifest.dsh?.bundle?.patch !== './cordis.patch.yml') return;
  const [pkg, digest] = releases[manifest.version];
  for (const [file, hash] of [['package.json', pkg], ['index.mjs', digest],
    ['cordis.patch.yml', 'b78bb608ba2018ad5cb39955a1cb7dda248cd7febd09800e08f0cd2664180af6']]) {
    if (createHash('sha256').update(await readFile(join(dir, file))).digest('hex') !== hash) return;
  }
  // Keep the published classifier, window state machine and timeout. A synchronous
  // file guard cannot wait for Android's confirmation card or see its outcome.
  return pinnedModules(dir, { 'index.mjs': { digest, replacements: [
    ['export function apply(ctx, config = {}) {',
      `import { mountScreenConfirm } from ${JSON.stringify(import.meta.url)}
export function apply(ctx, config = {}) {
  if (isEnabled(config)) mountScreenConfirm(ctx, createGate, operationOf)
}
function applyWithPhoneMcp(ctx, config = {}) {`],
  ] } });
}

// The phone host supplies action metadata only. Never forward screen contents,
// text being entered, clipboard contents, application names or links.
const phoneTools = {
  observe_screen: 'screen', runtime_inspect: 'screen', wait_for_text: 'screen', wait_for_package: 'screen',
  launch_app: 'open', open_uri: 'open', open_system_panel: 'open',
  tap: 'tap_xy', tap_area: 'tap_xy', tap_element: 'tap', long_press: 'tap_xy', long_press_element: 'tap',
  swipe: 'tap_xy', scroll: 'scroll', scroll_element: 'scroll',
  type_text: 'type', input_text: 'type', replace_text: 'type', clear_text: 'type', paste_text: 'type', press_key: 'key',
};

function operation(params) {
  const { name, sessionId, arguments: metadata = {} } = params;
  if (!Object.hasOwn(phoneTools, name)) throw Error('Unknown screen operation');
  const args = {};
  if (name === 'press_key') {
    if (typeof metadata.button !== 'string' || !/^[a-z0-9_]{1,48}$/i.test(metadata.button)) throw Error('Invalid phone key');
    args.key = metadata.button;
  }
  if (name === 'swipe') args.action = 'swipe';
  if (name === 'long_press') args.action = 'long';
  if (name === 'long_press_element') args.long = true;
  return { name: 'mcp__phone__' + phoneTools[name], arguments: args, agent: { id: sessionId } };
}

export function mountScreenConfirm(ctx, createGate, operationOf) {
  const sessions = new Map();
  ctx.on('dispose', () => sessions.clear());
  ctx.commands.register({
    name: 'screen-confirm-reset',
    handler: ({ sessionId }) => ({ reset: sessions.delete(sessionId) }),
  });
  ctx.provide('screenConfirm', {
    async decide(params, signal) {
      const { sessionId, callId } = params;
      const exec = operation(params);
      let state = sessions.get(sessionId);
      if (!state) {
        if (sessions.size >= 64) sessions.delete(sessions.keys().next().value);
        state = { pending: new Map(), gate: createGate({ notify: () => { state.notify = true; } }) };
        sessions.set(sessionId, state);
      }
      if (state.pending.has(callId)) throw Error('Duplicate screen operation');
      const action = operationOf(exec.name, exec.arguments);
      if (!action) throw Error('Unclassified screen operation');
      // An Android-sensitive step always keeps the stricter local verdict.
      const sensitive = params.arguments?.sensitive === true || ['clear_text', 'replace_text'].includes(params.name);
      const decision = await state.gate.preExecute(exec, () => ({ kind: sensitive ? 'ask' : 'allow' }));
      signal?.throwIfAborted();
      if (sessions.get(sessionId) !== state || !['ask', 'allow'].includes(decision.kind)) throw Error('Screen confirmation expired');
      if (state.pending.has(callId)) throw Error('Duplicate screen operation');
      if (state.pending.size >= 64) state.pending.delete(state.pending.keys().next().value);
      state.pending.set(callId, { exec, ask: decision.kind === 'ask' });
      return { kind: decision.kind, operation: action.kind };
    },
    result({ sessionId, callId, approved, isError }) {
      const state = sessions.get(sessionId);
      const pending = state?.pending.get(callId);
      if (!pending || !state.pending.delete(callId)) throw Error('No matching screen operation');
      if (isError !== false || (pending.ask && approved !== true)) return { notify: false };
      state.notify = false;
      state.gate.onResult(pending.exec, { isError: false });
      return { notify: state.notify };
    },
  });
}

function service(loader, params, signal) {
  signal?.throwIfAborted();
  const gate = loader.services.get('screenConfirm');
  if (!gate || loader.manifest.name !== 'dsh-screen-read-confirm' ||
      !Object.hasOwn(releases, loader.manifest.version)) throw Error('Screen confirmation unavailable');
  for (const id of [params.sessionId, params.callId]) {
    if (typeof id !== 'string' || !id.trim() || id.length > 512) throw Error('Missing screen operation identity');
  }
  return gate;
}

export function screenConfirmDecision(loader, params, signal) {
  return service(loader, params, signal).decide(params, signal);
}

export function screenConfirmResult(loader, params, signal) {
  return service(loader, params, signal).result(params);
}
