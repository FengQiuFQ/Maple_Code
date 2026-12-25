import { installModelSelection } from '@deepseek-ai/dsh-agent';
import { createUserMessage } from '@deepseek-ai/dsh-llm';

const message = (kind, text, form) => createUserMessage({
  content: [{ type: 'text', text }], source: { kind, ...(form && { form, summary: text }) },
});
const mutate = value => { if (value) try { value.model = 'fixture-mutated'; } catch {} };

export function apply(ctx) {
  const dispose = installModelSelection(ctx);
  const modes = new Map(), seen = new Map();
  ctx.on('agent/pre-step', async (payload, next) => {
    const { session } = payload.agent;
    const selection = payload.modelSelection;
    const before = structuredClone(selection ?? null);
    mutate(selection);
    seen.set(session.id, { calls: (seen.get(session.id)?.calls ?? 0) + 1,
      selection: before, readonly: JSON.stringify(selection ?? null) === JSON.stringify(before) });
    const decision = await next();
    if (modes.get(session.id) === 'empty') return { ...decision, messages: [] };
    if (modes.get(session.id) !== 'snapshots') return decision;
    return { ...decision, messages: [...decision.messages,
      message('fixture-input', 'Fixture user input'),
      message('fixture-runtime', 'Fixture runtime snapshot', 'snapshot'),
      message('fixture-time', 'Fixture time snapshot', 'snapshot'),
    ] };
  });
  ctx.command('model-selection-mode <mode>').action(({ sessionId }, args) => {
    modes.set(sessionId, args.trim());
    return args.trim();
  });
  ctx.command('model-selection-dispose').action(() => { dispose(); return 'disposed'; });
  ctx.command('model-selection-inspect').action(({ sessionId }) => {
    const agent = ctx.get('agents').get(sessionId);
    if (!agent) return 'unknown';
    const { session } = agent;
    const projections = ctx.get('sessionProjections');
    const readHeader = () => session.requestHeader()?.config ?? null;
    const header = structuredClone(readHeader());
    mutate(readHeader());
    return JSON.stringify({ header,
      headerReadonly: JSON.stringify(readHeader()) === JSON.stringify(header),
      options: agent.options,
      state: projections.stateOf(session, 'modelSelection') ?? null,
      wire: projections.snapshot(session, ['modelSelection']).values.modelSelection ?? null,
      seen: seen.get(sessionId) ?? null,
    });
  });
}
