import { operations } from './transform.js';

const binding = key => ({ $: `data.${key}` });
const button = (label, action, icon) => ({ type: 'actions', items: [{ label, action, icon }] });

export function escapeView(t, canEdit, literal = false) {
  const preview = path => ({ type: 'text', text: binding(path),
    ...(literal ? { spans: [{ text: binding(path), mono: true }] } : {}) });
  return {
    v: literal ? 2 : 1, type: 'stack', title: t.title,
    children: [
      { type: 'text', text: t.intro, tone: 'muted' },
      { type: 'metric', label: t.source, value: binding('inputCount'), caption: t.sourceHint },
      preview('inputText'),
      ...(canEdit ? [button(t.edit, 'edit', 'edit')] : [{ type: 'text', text: t.editUnavailable, tone: 'muted' }]),
      { type: 'text', text: t.conversions, tone: 'muted' },
      ...operations.map(operation => button(t[operation], operation, 'code')),
      { type: 'text', text: binding('errorText'), tone: 'warn' },
      { type: 'metric', label: t.result, value: binding('resultCount'), caption: binding('operationLabel') },
      ...[0, 1, 2].map(index => preview(`resultParts[${index}]`)),
      button(t.copy, 'copy', 'copy'),
      button(t.insert, 'insert', 'add'),
    ],
  };
}
