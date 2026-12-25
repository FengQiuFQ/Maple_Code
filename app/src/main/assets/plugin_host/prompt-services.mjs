import { bounded } from './native-adapter.mjs';
import { isPlainObject, normalizeScope } from './native/util.js';
import { modelRoute } from './session-context.mjs';

function sessionView(header, { requestContext, requestHeader, snapshotEvents, sessionView: createView }) {
  const { id } = header;
  const view = createView?.(id, header);
  if (view) return view;
  const session = { id, header: Object.freeze(header) };
  session.requestHeader = () => requestHeader?.(id);
  if (requestContext) session.requestContext = () => requestContext(id);
  if (!snapshotEvents) return Object.freeze(session);
  const read = () => snapshotEvents(id);
  const range = (from = 0, until = Infinity) => read().filter(e => e.seq >= from && e.seq < until);
  // Define getters on the final object: spreading them would subscribe even
  // non-readers and freeze an empty snapshot when the agent is first created.
  return Object.freeze({
    ...session,
    snapshotEvents: range,
    readEvents: async (from, until) => range(from, until),
    eventAt: seq => read().find(event => event.seq === seq),
    get seq() { return (read().at(-1)?.seq ?? -1) + 1; },
    get events() { return read(); },
    // Absolute event keys can be sparse across interleaved sessions.
    get surface() { return { nodes: read().filter(e => e.surfaceOp === 'append').map(e => e.seq) }; },
  });
}

// Placement values from dsh-system-prompt 0.3.0-rc.2, checked against the
// package integrity pinned by the upstream runtime lock. These order only
// plugin contributions; the application prompt never enters this service.
const SECTION_ORDERS = Object.freeze({
  HARNESS_IDENTITY: -1000, DEPLOYMENT_PERSONA_PREFIX: 0, PLAN_POLICY: 500,
  TEAM_POLICY: 600, PTC_ONLY: 800, FILE_REFERENCE: 900, TOOL_BASH: 1000,
  TOOL_PWSH: 1010, TOOL_READ: 1100, TOOL_WRITE: 1200, TOOL_EDIT: 1300,
  TOOL_APPLY_PATCH: 1350, TOOL_GLOB: 1400, TOOL_GREP: 1500, TOOL_JOBS: 1600,
  TOOL_PTY: 1700, TOOL_PTY_PANEL: 1710, TOOL_WEB_SEARCH: 2000,
  TOOL_WEB_FETCH: 2100, TOOL_LSP: 2200, TOOL_SESSION_QUERY: 2300,
  TOOL_GOAL: 2400, TOOL_SCHEDULE: 2500, TOOL_WORKFLOW: 2600, TOOL_RALPH: 2700,
  TOOL_SUBAGENT: 2800, TOOL_REPORT: 2900, TOOL_COMPUTER_USE: 3000,
  MCP_SERVERS: 3100, TOOLS_SDK: 5000, DELIVERABLE_FILE_REFERENCES: 9000,
  STRUCTURED_OUTPUT: 9900, HARNESS_SOURCE: 10000, WEB_SURFACE: 10100,
  DEPLOYMENT_PERSONA_SUFFIX: 10200,
});
const CONTEXT_ORDERS = Object.freeze({
  WORKING_DIRECTORY: 100, SANDBOX_POLICY: 110, APPROVAL_POLICY: 115,
  SUBAGENT_DELEGATION: 120, HARNESS_SOURCE: 200, WEB_SURFACE: 210, PLUGIN_CLIS: 220,
});
const LIMITS = { registrations: 128, nameChars: 160, textBytes: 64 * 1024, responseBytes: 128 * 1024, timeoutMs: 5000 };
const VARIABLE = /^[a-z][a-z0-9_]{0,63}$/;
const FORBIDDEN = new Set(['__proto__', 'prototype', 'constructor']);
const placement = (values, name) => Object.hasOwn(values, name) ? values[name] : undefined;
const compareSections = (a, b) => a.order - b.order || (a.name < b.name ? -1 : a.name > b.name ? 1 : 0);

function nameOf(value) {
  if (typeof value !== 'string' || !value.trim() || value.length > LIMITS.nameChars || /[\u0000-\u001f\u007f]/u.test(value) || FORBIDDEN.has(value)) throw Error('Invalid prompt contribution name');
  return value;
}

function textOf(value) {
  if (typeof value !== 'string') throw Error('Prompt contribution text must be a string');
  if (Buffer.byteLength(value) > LIMITS.textBytes) throw Error(`Prompt contribution exceeds ${LIMITS.textBytes} bytes`);
  return value;
}

function definitionOf(value) {
  if (!isPlainObject(value)) throw Error('Invalid prompt contribution');
  const name = nameOf(value.name);
  if (!Number.isFinite(value.order)) throw Error(`Prompt contribution ${name} order must be finite`);
  if (typeof value.text !== 'function') textOf(value.text);
  for (const key of ['interpolate', 'required', 'complete', 'retire']) if (value[key] !== undefined && typeof value[key] !== 'boolean') throw Error(`Invalid prompt contribution ${key}`);
  return { name, order: value.order, text: value.text,
    interpolate: value.interpolate !== false, required: value.required === true,
    complete: value.complete === true, retire: value.retire === true };
}

// Only locally registered variables are expanded, once. Referenced text is
// data, so substituted values and literal sections never undergo evaluation.
function interpolate(text, variables, name) {
  let result = '', offset = 0;
  for (let start = text.indexOf('{{'); start >= 0; start = text.indexOf('{{', offset)) {
    const end = text.indexOf('}}', start + 2);
    if (end < 0) break;
    const key = text.slice(start + 2, end);
    if (!VARIABLE.test(key)) throw Error(`Malformed prompt variable in ${name}`);
    if (!Object.hasOwn(variables, key)) throw Error(`Unknown prompt variable ${key} in ${name}`);
    if (variables[key] === undefined) throw Error(`Prompt variable ${key} has no value in ${name}`);
    result += text.slice(offset, start) + variables[key];
    if (Buffer.byteLength(result) > LIMITS.textBytes) throw Error(`Prompt contribution exceeds ${LIMITS.textBytes} bytes`);
    offset = end + 2;
  }
  return textOf(result + text.slice(offset));
}

export class PromptServices {
  constructor(loader, options = {}) {
    this.loader = loader;
    this.options = options;
    this.sections = new Map();
    this.contexts = new Map();
    this.variables = new Map();
    this.suppressors = new Set();
    this.sessions = new Map();
    this.steps = new WeakMap();
    this.revision = 0;
    this.closed = false;
    this.service = Object.freeze({
      section: value => this.register(this.sections, definitionOf(value), true),
      context: value => this.register(this.contexts, definitionOf(value)),
      variable: (name, provider) => {
        if (typeof name !== 'string' || !VARIABLE.test(name) || FORBIDDEN.has(name) || typeof provider !== 'function') throw Error('Invalid prompt variable');
        return this.register(this.variables, { name, provider });
      },
      suppressRuntimeContext: () => this.suppress(),
      getSectionOrder: name => placement(SECTION_ORDERS, name),
      getContextOrder: name => placement(CONTEXT_ORDERS, name),
      // Diagnostic callers may assemble their own contributions without a
      // session. Supplied Agent/Session objects are reduced to an ID.
      assemble: (context = {}) => this.build({ scope: { sessionId: context.agent?.session?.id ?? context.session?.id ?? context.scope?.sessionId }, toolStep: context.toolStep }, context.signal, false),
    });
  }

  get count() {
    if (this.closed) return 0;
    return [...this.sections.values()].reduce((sum, stack) => sum + stack.length, 0)
      + this.contexts.size + this.variables.size + this.suppressors.size
      + (this.loader.events.get('system-prompt/assemble')?.size ?? 0)
      + (this.loader.events.get('agent/pre-step')?.size ?? 0);
  }

  change() {
    this.revision++;
    if (typeof this.loader.emit === 'function') void Promise.resolve(this.loader.emit('system-prompt/change')).catch(error => this.loader.report(error.message));
  }

  assertOpen() {
    if (this.closed || this.loader.closed) throw Error('Prompt service is closed');
  }

  register(registry, definition, stack = false) {
    this.assertOpen();
    if (this.count >= LIMITS.registrations) throw Error('Prompt registration limit exceeded');
    if (!stack && registry.has(definition.name)) throw Error(`Prompt contribution ${definition.name} is already registered`);
    const entries = stack ? registry.get(definition.name) ?? [] : undefined;
    if (stack) { entries.push(definition); registry.set(definition.name, entries); }
    else registry.set(definition.name, definition);
    this.change();
    let active = true;
    return this.loader.own(() => {
      if (!active) return;
      active = false;
      if (stack) {
        const index = entries.indexOf(definition);
        if (index >= 0) entries.splice(index, 1);
        if (!entries.length && registry.get(definition.name) === entries) registry.delete(definition.name);
      } else if (registry.get(definition.name) === definition) registry.delete(definition.name);
      this.change();
    });
  }

  suppress() {
    this.assertOpen();
    if (this.count >= LIMITS.registrations) throw Error('Prompt registration limit exceeded');
    const token = {};
    this.suppressors.add(token);
    this.change();
    return this.loader.own(() => { if (this.suppressors.delete(token)) this.change(); });
  }

  projection(params, signal, required) {
    if (!isPlainObject(params) || (params.v !== undefined && params.v !== 1)) throw Error('Invalid prompt protocol version');
    const scope = normalizeScope(params.scope);
    if (!scope || (required && !scope.scope.sessionId)) throw Error('Prompt assembly requires a session');
    if (params.toolStep !== undefined && (!Number.isSafeInteger(params.toolStep) || params.toolStep < 0)) throw Error('Invalid prompt model step');
    if (params.includeRuntimeContext !== undefined && typeof params.includeRuntimeContext !== 'boolean') throw Error('Invalid prompt runtime-context flag');
    const sessionId = scope.scope.sessionId;
    const context = { signal, ...(params.toolStep === undefined ? {} : { toolStep: params.toolStep }) };
    if (sessionId) {
      // A host-provided function supplies only app-approved metadata. Unknown
      // fields, caller-provided messages, credentials and paths are discarded.
      const source = this.options.context?.(sessionId);
      const header = { id: sessionId };
      if (typeof source?.cwd === 'string' && source.cwd && source.cwd.length <= 4096 && !/[\u0000-\u001f\u007f]/u.test(source.cwd)) header.cwd = source.cwd;
      const model = source?.model;
      const options = {};
      for (const [key, value] of [['model', model?.id], ['provider', model?.provider]]) {
        if (typeof value === 'string' && value && value.length <= 256 && !/[\u0000-\u001f\u007f]/u.test(value)) options[key] = value;
      }
      const stamp = JSON.stringify([header, options]);
      let cached = this.sessions.get(sessionId);
      if (cached?.stamp !== stamp) {
        // A model switch changes agent options, not the session key used by WeakMap-based plugins.
        const session = cached && cached.session.header.cwd === header.cwd ? cached.session : sessionView(header, this.options);
        cached = { stamp, session, agent: Object.freeze({ id: sessionId, session, options: Object.freeze(options) }) };
        this.sessions.set(sessionId, cached);
        if (this.sessions.size > 256) this.sessions.delete(this.sessions.keys().next().value);
      }
      Object.assign(context, { scope: Object.freeze({ sessionId }), session: cached.session, agent: cached.agent });
    }
    return Object.freeze(context);
  }

  async build(params, signal, required = true) {
    this.assertOpen();
    try { return await bounded(async innerSignal => {
      const context = this.projection(params, innerSignal, required);
      const revision = this.revision;
      const handlers = [...this.loader.events.get('system-prompt/assemble') ?? []];
      const check = () => {
        innerSignal.throwIfAborted();
        this.assertOpen();
        if (revision !== this.revision) throw Error('Prompt contributions changed during assembly');
      };
      const variables = Object.create(null);
      for (const [name, definition] of this.variables) {
        check();
        const value = await definition.provider(context);
        check();
        if (value !== undefined) textOf(value);
        variables[name] = value;
      }
      const sectionDefinitions = [...this.sections.values()].map(stack => stack.at(-1));
      const complete = sectionDefinitions.filter(def => def.complete && !def.retire);
      if (complete.length > 1) throw Error('Multiple complete plugin prompt sections are active');
      const resolve = async definition => {
        check();
        const text = textOf(typeof definition.text === 'function' ? await definition.text(context) : definition.text);
        check();
        return { ...definition, text };
      };
      const sections = [];
      for (const definition of sectionDefinitions.sort(compareSections)) if (!definition.retire) sections.push(await resolve(definition));
      const completeSection = complete.length ? { ...sections.find(def => def.name === complete[0].name) } : undefined;
      const suppressed = this.suppressors.size > 0 || params.includeRuntimeContext === false;
      const contexts = [];
      for (const definition of [...this.contexts.values()].sort((a, b) => a.order - b.order)) if ((!suppressed || definition.required) && !definition.retire) contexts.push(await resolve(definition));
      const assembly = { sections, contexts, variables };
      const next = async index => {
        check();
        if (index === handlers.length) return assembly;
        let called = false;
        return handlers[index](assembly, context, () => {
          if (called) throw Error('Prompt assembly continuation was already consumed');
          called = true;
          return next(index + 1);
        });
      };
      const transformed = await next(0);
      if (!isPlainObject(transformed) || !Array.isArray(transformed.sections) || !Array.isArray(transformed.contexts)) throw Error('Invalid plugin prompt assembly result');
      if (!isPlainObject(transformed.variables)) throw Error('Invalid plugin prompt variables');
      const acceptedVariables = Object.create(null);
      for (const [name, value] of Object.entries(transformed.variables)) {
        if (!VARIABLE.test(name) || FORBIDDEN.has(name)) throw Error('Invalid prompt variable');
        if (value !== undefined) textOf(value);
        acceptedVariables[name] = value;
      }
      const output = (entries, sort) => {
        if (entries.length > LIMITS.registrations) throw Error('Prompt contribution limit exceeded');
        const seen = new Set(), result = [];
        for (const raw of entries) {
          // Upstream waterfall contexts carry name/text without their registry
          // order. Keep known placement when such a context is transformed.
          const def = definitionOf(!sort && isPlainObject(raw) && raw.order === undefined ? { ...raw, order: this.contexts.get(raw.name)?.order ?? 0 } : raw);
          if (typeof def.text !== 'string') throw Error('Assembled prompt text must be a string');
          if (seen.has(def.name)) throw Error(`Duplicate assembled prompt contribution ${def.name}`);
          seen.add(def.name);
          if (def.retire) continue;
          const text = (def.interpolate ? interpolate(def.text, acceptedVariables, def.name) : def.text).trim();
          if (text) result.push({ name: def.name, order: def.order, text });
        }
        return sort ? result.sort(compareSections) : result;
      };
      // A complete section controls this plugin's text only. It never signals
      // replacement of the application's independently held prompt.
      const finalSections = completeSection ? [completeSection] : transformed.sections;
      const requiredNames = new Set([...this.contexts.values()].filter(def => def.required).map(def => def.name));
      const result = { sections: output(finalSections, true), contexts: output(suppressed ? transformed.contexts.filter(def => requiredNames.has(def.name)) : transformed.contexts, false), variables: acceptedVariables };
      check();
      const currentHandlers = [...this.loader.events.get('system-prompt/assemble') ?? []];
      if (revision !== this.revision || currentHandlers.length !== handlers.length || handlers.some((handler, index) => handler !== currentHandlers[index])) throw Error('Prompt contributions changed during assembly');
      if (Buffer.byteLength(JSON.stringify(result)) > LIMITS.responseBytes) throw Error(`Prompt assembly exceeds ${LIMITS.responseBytes} bytes`);
      return result;
    }, signal, this.options.timeoutMs ?? LIMITS.timeoutMs); }
    catch (error) {
      if (error?.timeout === true) throw Error('Plugin prompt assembly timed out');
      throw error;
    }
  }

  // A pre-step middleware may append user text or queue it in the inbox.
  // It sees that a user turn exists, not its content, tool results or history.
  async preStep(params, signal) {
    const handlers = [...this.loader.events.get('agent/pre-step') ?? []];
    const turnId = params.scope?.turnId;
    if (!handlers.length || !turnId) return [];
    const { session, agent } = this.projection(params, signal, true);
    const previous = this.steps.get(session);
    const step = (params.toolStep ?? 0) + 1;
    const sameTurn = previous?.id === turnId;
    const modelSelection = modelRoute(params.modelSelection);
    const route = JSON.stringify(modelSelection);
    const sameRoute = sameTurn && previous.route === route;
    const sameListeners = previous && handlers.length === previous.handlers.length &&
      handlers.every((handler, index) => handler === previous.handlers[index]);
    if (sameRoute && sameListeners && previous.step === step) return previous.output;
    const turn = sameTurn ? previous.turn : (previous?.turn ?? 0) + 1;
    const marker = Object.freeze({ id: turnId, role: 'user', source: Object.freeze({ kind: 'user' }), content: Object.freeze([]) });
    const messages = Object.freeze(step === 1 ? [marker] : []);
    const pending = [];
    const inbox = Object.freeze({
      get nextStep() { return [...pending]; },
      prepend(target, message) {
        if (target !== 'next-step' || pending.length >= 16) throw Error('Unsupported plugin inbox operation');
        pending.unshift(message);
      },
    });
    const payload = Object.freeze({ agent: Object.freeze({ ...agent, inbox }), messages, signal, step, turn, modelSelection });
    const next = async index => {
      signal?.throwIfAborted();
      if (index === handlers.length) return { kind: 'enter', messages: [...messages] };
      let called = false;
      return handlers[index](payload, () => {
        if (called) throw Error('Pre-step continuation was already consumed');
        called = true;
        return next(index + 1);
      });
    };
    const decision = await next(0);
    signal?.throwIfAborted();
    this.assertOpen();
    if (decision?.kind !== 'enter' || !Array.isArray(decision.messages) || decision.messages.length > 17) {
      throw Error('Unsupported plugin pre-step decision');
    }
    // Snapshot sources replace themselves. Ordinary additions last only for this
    // run, including its tool continuations. Neither goes to the saved transcript.
    const snapshots = new Map(sameListeners ? previous.snapshots : undefined);
    const additions = sameTurn && sameListeners ? previous.additions.filter(item => sameRoute || item.name !== 'model-selection') : [];
    for (const message of [...pending, ...decision.messages]) {
      if (message === marker || message?.id === marker.id) continue;
      if (message?.role !== 'user' || !Array.isArray(message.content) || message.content.length > 32 ||
          !message.content.every(part => part?.type === 'text' && typeof part.text === 'string')) {
        throw Error('Pre-step contributions must be user text');
      }
      const text = textOf(message.content.map(part => part.text).join('\n')).trim();
      if (!text) continue;
      const name = nameOf(message.source?.kind ?? 'agent/pre-step');
      if (message.source?.form === 'snapshot') snapshots.set(name, { name, text });
      else if (!additions.some(item => item.name === name && item.text === text)) additions.push({ name, text });
    }
    // A switch notice follows input and precedes the first context snapshot.
    const output = [...additions, ...snapshots.values()].map((part, order) => ({ ...part, order }));
    if (output.length > 32 || Buffer.byteLength(JSON.stringify(output)) > LIMITS.textBytes) throw Error('Pre-step contributions exceed limit');
    this.steps.set(session, { id: turnId, turn, step, route, handlers, snapshots, additions, output });
    return output;
  }

  async assemble(params = {}, signal) {
    const value = await this.build(params, signal);
    const result = { sections: value.sections, context: value.contexts };
    try {
      const user = await this.preStep(params, signal);
      if (user.length) result.user = user;
    } catch (error) {
      signal?.throwIfAborted();
      this.loader.report(`Plugin pre-step: ${error.message}`);
    }
    return result;
  }

  close() {
    if (this.closed) return;
    this.closed = true;
    this.sections.clear();
    this.contexts.clear();
    this.variables.clear();
    this.suppressors.clear();
    this.sessions.clear();
    this.steps = new WeakMap();
    this.loader.events.delete('system-prompt/assemble');
    this.revision++;
  }
}
