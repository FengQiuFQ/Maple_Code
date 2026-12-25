import { readFileSync } from 'node:fs';
import { changesText, operations, transform } from './transform.js';
import { escapeView } from './view.js';

export const name = 'maple-text-escape';
const maxInput = 500;
const locales = Object.fromEntries(['en', 'zh-Hans', 'zh-Hant'].map(locale => [locale,
  JSON.parse(readFileSync(new URL(`../locales/${locale}.json`, import.meta.url), 'utf8')),
]));
const strings = locale => locales[/^en(?:[-_]|$)/i.test(locale ?? '') ? 'en'
  : /(?:hant|[-_](?:tw|hk|mo)(?:[-_]|$))/i.test(locale ?? '') ? 'zh-Hant' : 'zh-Hans'];
const length = text => [...text].length;
const previewParts = text => {
  const parts = [''];
  for (const character of text) {
    if (parts.at(-1).length + character.length > 2000) parts.push('');
    parts[parts.length - 1] += character;
  }
  return [...parts, '', ''].slice(0, 3);
};

function snapshot(state, locale) {
  const t = strings(locale);
  return {
    inputText: state.input || t.noSource,
    inputCount: `${length(state.input)}/${maxInput}`,
    resultText: state.result === null ? t.noResult : state.result || t.emptyText,
    resultParts: previewParts(state.result === null ? t.noResult : state.result || t.emptyText),
    resultCount: state.result === null ? '—' : String(length(state.result)),
    operationLabel: state.operation ? t[state.operation] : t.notConverted,
    errorText: state.error ? t[state.error] : '',
  };
}

export function apply(ctx) {
  const sessions = new Map();
  const stateOf = scope => {
    const key = scope.sessionId ?? '';
    if (!sessions.has(key)) sessions.set(key, { input: '', result: null, operation: null, error: null });
    return sessions.get(key);
  };
  ctx.inject(['dshGo'], ctx => {
    const refresh = scope => ctx.dshGo.refresh('escape', scope.sessionId ? { sessionId: scope.sessionId } : {});
    const changed = (scope, event) => {
      refresh(scope);
      return { patch: snapshot(stateOf(scope), event.locale) };
    };
    const fail = (scope, event, reason) => {
      stateOf(scope).error = reason;
      return changed(scope, event);
    };
    const replaceInput = (scope, text) => {
      Object.assign(stateOf(scope), { input: text, result: null, operation: null, error: null });
    };

    ctx.dshGo.on('read-draft', (scope, event) => {
      const text = scope.draft ?? '';
      if (!text.length || length(text) > maxInput) {
        stateOf(scope).error = text.length ? 'inputTooLong' : 'emptyDraft';
        refresh(scope);
        return { open: 'panel:escape' };
      }
      replaceInput(scope, text);
      refresh(scope);
      return { open: 'panel:escape' };
    });

    const actions = {
      edit: (scope, event) => {
        const t = strings(event.locale);
        const state = stateOf(scope);
        if (changesText(state.input)) return fail(scope, event, 'editorControl');
        return {
          type: 'prompt', title: t.edit, submitLabel: t.save, action: 'edited',
          fields: [{ name: 'text', type: 'text', label: t.source, required: true, maxLength: maxInput, default: state.input }],
        };
      },
      edited: (scope, event) => {
        if (!event.value?.submitted) return [];
        const text = event.value.values?.text;
        if (typeof text !== 'string' || !text.length) return fail(scope, event, 'emptyInput');
        if (length(text) > maxInput) return fail(scope, event, 'inputTooLong');
        replaceInput(scope, text);
        return changed(scope, event);
      },
      copy: (scope, event) => {
        const result = stateOf(scope).result;
        if (result === null) return fail(scope, event, 'convertFirst');
        if (!result.length) return fail(scope, event, 'emptyOutput');
        return { copy: result };
      },
      insert: (scope, event) => {
        const result = stateOf(scope).result;
        if (result === null) return fail(scope, event, 'convertFirst');
        if (!result.length) return fail(scope, event, 'emptyOutput');
        if (!scope.sessionId) return fail(scope, event, 'openChat');
        if (length(result) > 2000) return fail(scope, event, 'insertTooLong');
        return { insert: result };
      },
    };
    for (const operation of operations) {
      actions[operation] = (scope, event) => {
        const state = stateOf(scope);
        if (!state.input.length) return fail(scope, event, 'emptyInput');
        let result;
        try { result = transform(operation, state.input); }
        catch (error) { return fail(scope, event, error.message); }
        Object.assign(state, { result, operation, error: null });
        return changed(scope, event);
      };
    }
    ctx.dshGo.panel('escape', {
      view: (_scope, caps) => escapeView(strings(caps.locale), caps.features?.includes('prompt') === true,
        caps.components?.includes('codeBlock') === true),
      data: (scope, emit, caps) => { emit(snapshot(stateOf(scope), caps.locale)); },
      actions,
    });
  });
}
