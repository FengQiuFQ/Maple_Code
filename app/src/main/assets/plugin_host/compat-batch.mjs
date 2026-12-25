import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

// The distributed toolbarAction is a label outside the actions object. Reuse
// the four existing handlers as real buttons, not a synthetic onChange gesture.
export async function batchLoadHook(dir, manifest) {
  if (manifest.name !== 'dshgo-batch-requirements' || manifest.version !== '1.0.1' || manifest.main !== 'lib/index.js') return;
  const lib = join(dir, 'lib');
  const entry = pathToFileURL(join(lib, 'index.js')).href;
  const files = {
    'index.js': '074a218f1e685a1552592602204afdfbb723819e4f9c55c368c99278fb3c86e0',
    'organize.js': '5bcba44b50b83f9c172788149c0f644f0f2adf67cafcb39defc83e4a835d5738',
    'split.js': '8d8b52a67bba506b764962e661b38fce4ea98bb224b043aa9f6c9279565fa63b',
  };
  for (const [name, digest] of Object.entries(files)) {
    const bytes = await readFile(join(lib, name)).catch(() => null);
    if (!bytes || createHash('sha256').update(bytes).digest('hex') !== digest) return;
  }
  return (url, context, next) => {
    const result = next(url, context);
    if (url !== entry || result.format !== 'module' || result.source == null) return result;
    const bytes = Buffer.from(result.source);
    if (createHash('sha256').update(bytes).digest('hex') !== files['index.js']) return result;
    const source = bytes.toString('utf8')
      .replace(/type: 'chips',[\s\S]*?onChange: 'toolbarAction',/, toolbar => "type: 'actions',\n      items: [" +
        toolbar.slice(toolbar.indexOf('options: [') + 'options: ['.length, toolbar.indexOf('onChange:')).replaceAll('value:', 'action:'))
      .replace("mode: 'format',", "mode: 'format', callerSignal: signal,")
      .replace("log('log', 'organize invoked', { eventValue: JSON.stringify(event?.value) })", '')
      .replace("log('log', 'split invoked', { eventValue: JSON.stringify(event?.value) })", '')
      .replace('patch: { organizing: false, ...formattedSlots(state.formatted) }', 'patch: { input: text, organizing: false, ...formattedSlots(state.formatted) }')
      .replace('function renderView(scope, caps, s)', 'async function renderView(scope, caps, s)')
      .replace('// Model picker row - compact', `// The host exposes the current route, not a configurable session catalog.
    if (!s.sessions) {
      const provider = s.llm?.listProviders()[0]?.id
      const model = provider && (await s.llm.listModels(provider))[0]?.id
      if (model) children.push({ type: 'text', text: (zh ? '模型' : 'Model') + ' · ' + provider + ' · ' + model })
    } else`);
    return { ...result, source };
  };
}
