export function apply(ctx) {
  ctx.inject(['dshGo'], ctx => {
    ctx.dshGo.mention('memo', (query, scope, context) => [{
      label: 'Memo: ' + query,
      insertText: `Selected(${query})`,
      detail: `${scope.sessionId}|${context.prefix}|${context.locale}|${context.surface}`,
    }]);
    ctx.dshGo.mention('docs', query => [{ label: 'Document: ' + query, insertText: `Document(${query})` }]);
  });
}
