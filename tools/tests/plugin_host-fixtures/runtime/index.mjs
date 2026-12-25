import { writeFile } from 'node:fs/promises';
import { defineTool } from '@deepseek-ai/dsh-tools';

export const Config = { type: 'object', dict: {
  prefix: { type: 'string', meta: { default: 'Default' } },
  secret: { type: 'string', meta: { role: 'secret' } },
  nested: { type: 'object', dict: { count: { type: 'number', meta: { default: 2 } } } },
} };

export function apply(ctx, config) {
  console.log('plugin logs stay off protocol stdout');
  process.stdout.write('direct stdout stays off protocol\n');
  let enabled = false, turns = 0, closed = 0;
  ctx.dshGo.onEvent('turn.completed', () => { turns++; ctx.dshGo.refresh('status'); });
  ctx.dshGo.onBeforeSend(({ text }) => ({ allow: true, modifiedText: config.prefix + ':' + text }));
  ctx.dshGo.panel('status', {
    view: { type: 'metric', label: 'Turns', value: { $: 'data.turns' } },
    data: (_scope, emit) => emit({ turns, closed }),
    actions: {
      overlay: () => ({ type: 'overlay', op: 'show', id: 'subtitle', instance: 'caption' }),
      hide: () => ({ type: 'overlay', op: 'hide', id: 'subtitle', instance: 'caption' }),
      deferred: () => ({ pending: { timeoutMs: 2000 }, result: async signal => {
        await new Promise((resolve, reject) => { const timer = setTimeout(resolve, 40); signal.addEventListener('abort', () => { clearTimeout(timer); reject(signal.reason); }, { once: true }); });
        return { copy: 'deferred result' };
      } }),
      prompt: () => ({ type: 'prompt', title: 'Name', action: 'submitted', fields: [{ name: 'name', type: 'text', label: 'Name', required: true }] }),
      submitted: (_scope, event) => ({ copy: event.value.submitted ? event.value.values.name : 'cancelled' }),
      save: async () => { const store = ctx.dshGo.storage; await store.set('count', (await store.get('count') ?? 0) + 1); return { toast: 'stored' }; },
    },
  });
  ctx.dshGo.micro('caption', (_scope, emit) => {
    emit({ text: 'Maple 原生字幕 🍁', progress: 0.25 });
    const timer = setTimeout(() => emit({ text: 'Maple 更新字幕', progress: 0.75 }), 120);
    return () => clearTimeout(timer);
  });
  ctx.dshGo.onCapability((_scope, event) => { if (event.event === 'overlay.closed') { closed++; ctx.dshGo.refresh('status'); } });
  ctx.dshGo.settings((_scope, emit) => emit({ enabled: { checked: enabled } }));
  ctx.dshGo.on('enabled', (_scope, event) => { enabled = event.value; ctx.dshGo.refresh('settings.items'); return { toast: String(enabled) }; });
  ctx.inject(['notConnected'], () => { throw Error('missing service injection must not execute'); });
  ctx.command('echo <text>', 'Echo text').action((_argv, ...args) => config.prefix + ':' + args.join(' '));
  ctx.tools.register(defineTool({
    name: 'echo', host: 'independent', parameters: { text: { type: 'string', required: true } },
    execute: args => ({ value: config.prefix + ':' + args.text, secretWasUsed: Boolean(config.secret), count: config.nested.count }),
    output: {
      render: (_args, value) => [{ type: 'text', text: value.value }],
      presentationMeta: (_args, value) => ({ 'dsh-go/view': { type: 'metric', label: 'Count', value: String(value.count) } }),
    },
  }));
  ctx.tools.register(defineTool({
    name: 'cancel', parameters: {},
    execute: (_args, { signal }) => new Promise((resolve, reject) => {
      const timer = setTimeout(async () => { await writeFile('cancel-side-effect.txt', 'late'); resolve('late'); }, 300);
      signal.addEventListener('abort', () => { clearTimeout(timer); reject(signal.reason); }, { once: true });
    }),
  }));
}
