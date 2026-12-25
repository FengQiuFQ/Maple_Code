export function apply(ctx) {
  let calls = 0, generation = 1;
  const render = async ({ language, content }, scope, event) => {
    const current = ++calls;
    const before = generation;
    if (content === 'slow' || content === 'expired') await new Promise((resolve, reject) => {
      const timer = setTimeout(resolve, content === 'slow' ? 3000 : 150);
      event.signal.addEventListener('abort', () => { clearTimeout(timer); reject(Error('render aborted')); }, { once: true });
    });
    if (content === 'oversized') return { type: 'text', value: 'x'.repeat(17000) };
    if (content === 'invalid-data') return { view: { type: 'text', value: 'text' }, data: [] };
    if (content === 'oversized-data') return { view: { type: 'text', value: 'text' }, data: { text: 'x'.repeat(33000) } };
    if (content === 'invalid-view') return 'text';
    return {
      view: { type: 'stack', children: [
        { type: 'text', value: content },
        { type: 'actions', items: [{ label: 'Copy', action: { id: 'copy', args: { text: content } } }] },
      ] },
      data: { language, scope, surface: event.surface, locale: event.locale, calls: current, generation: before, omitted: null },
    };
  };
  let off = ctx.dshGo.fence('card', render);
  ctx.dshGo.on('card', (_scope, event) => ({ copy: event.value.text }));
  ctx.command('replace', 'Replace the fence registration').action(() => {
    generation++;
    off();
    off = ctx.dshGo.fence('card', render);
    return String(generation);
  });
}
