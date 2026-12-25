import Schema from '@deepseek-ai/schemastery';
import { createRequire } from 'node:module';
import { createUserMessage } from '@deepseek-ai/dsh-llm';
import { KNOWN_SESSION_EVENT_TYPES } from '@deepseek-ai/dsh-session';
import { isSkillName } from '@deepseek-ai/dsh-skill';
import { redactSecrets } from '@deepseek-ai/dsh-settings';

export const inject = ['systemPrompt', 'skills', 'workingDirectory', 'sessions'];
export const Config = Schema.object({
  prefix: Schema.string().default('Fixture').volatile(),
  enabled: Schema.boolean().default(true),
  token: Schema.string().role('secret'),
  credentials: Schema.dict(Schema.string().role('secret')).default({}),
});

export function apply(ctx, config) {
  if (redactSecrets(Config, { token: 'private' }).value.token !== undefined) throw Error('Missing secret redaction');
  if (typeof createRequire(import.meta.url)('@deepseek-ai/schemastery').object !== 'function') throw Error('Missing CommonJS peer');
  if (!isSkillName('example') || !Array.from(KNOWN_SESSION_EVENT_TYPES).includes('assistant/message') ||
      createUserMessage({ content: [{ type: 'text', text: 'Fixture' }] }).role !== 'user') throw Error('Missing runtime helpers');
  ctx.commands.register({
    name: 'fixture', input: { hint: 'on | off' },
    handler: ({ rawInput, agent, session, sessionId, signal, attachments, commandId }) => {
      if (!commandId || session !== agent.session || sessionId !== session.id || signal.aborted || attachments.length) throw Error('Bad invocation');
      if (rawInput === ' fail') return { kind: 'error', text: 'fixture error' };
      return { kind: 'success', text: session.id + ':' + rawInput };
    },
  });
  const sessions = new WeakMap();
  ctx.on('session/event', (session, event) => {
    if (session !== ctx.sessions.get(session.id)) throw Error('Wrong session identity');
    sessions.set(session, event.type);
  });
  ctx.effect(() => ctx.systemPrompt.section({
    name: 'session', order: 2,
    text: ({ agent, toolStep }) => config.prefix.get() + ':' + agent.session.id + ':' + toolStep,
  }));
  ctx.systemPrompt.context({
    name: 'usage', order: 10, interpolate: false,
    text: ({ session }) => {
      const events = session.snapshotEvents();
      if (!events.length) return '';
      return JSON.stringify({ event: sessions.get(session), events, cwd: ctx.workingDirectory.get(session) });
    },
  });
  ctx.skills.register({ name: 'example', description: 'Example skill', content: 'Example body' });
}
