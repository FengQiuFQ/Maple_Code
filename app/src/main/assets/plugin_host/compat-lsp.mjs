import { pinnedModules } from './pinned-entry.mjs';

// dsh-lsp-actions@0.5.36, Apache-2.0, PerryLink.
// SRI: sha512-xinoJ5kvTvZa06CAPNy3AGfWofTfFlhpBCDCT8HNGQDjUU0GXLpe+X4iaso38tOonE+0/xvi2juarIVBi2oAug==
// The original pure capability checks can run without a server. The full
// activation still imports the original sandbox before publishing any tools.
export function registerLspChecks(ctx, config, protocol) {
  if (config.enableWriteTools || config.editor?.enabled || Object.keys(config.servers ?? {}).length) {
    throw Error('LSP server, editor and write tools require filesystem, subprocess and sandbox services');
  }
  ctx.effect(() => ctx.commands.register({
    name: 'lsp-check',
    description: 'Check caller-supplied LSP initialize capabilities without contacting a server',
    handler({ rawInput, signal }) {
      signal?.throwIfAborted();
      const result = { mode: 'caller-supplied-capability-check', serverContacted: false,
        services: Object.fromEntries(['fs', 'subprocess', 'lsp', 'sandboxPolicy'].map(key => [key, ctx[key] !== undefined])) };
      if (!rawInput.trim()) return { kind: 'success', text: JSON.stringify(result) };
      const input = JSON.parse(rawInput);
      const capabilities = input?.capabilities;
      if (!input || Array.isArray(input) || typeof input !== 'object' || Object.keys(input).some(key => key !== 'capabilities')
          || !capabilities || Array.isArray(capabilities) || typeof capabilities !== 'object') {
        throw Error('Expected a JSON object with a capabilities object');
      }
      result.positionEncoding = protocol.negotiatePositionEncoding(capabilities.positionEncoding);
      result.pullDiagnostics = protocol.supportsPullDiagnostics(capabilities);
      result.transientOpen = protocol.supportsTransientOpen(capabilities.textDocumentSync);
      result.actions = Object.fromEntries(['diagnostics', 'completion', 'documentSymbol', 'workspaceSymbol',
        'signatureHelp', 'inlayHint', 'formatDocument', 'codeAction', 'rename'].map(operation => [operation, {
        method: protocol.requestMethod({ operation }), supported: protocol.supportsAction(capabilities, operation, false),
      }]));
      result.rangeFormatting = { method: protocol.requestMethod({ operation: 'formatDocument', range: {} }),
        supported: protocol.supportsAction(capabilities, 'formatDocument', true) };
      return { kind: 'success', text: JSON.stringify(result) };
    },
  }), 'lsp-actions.capabilityCheck');
}

export function lspLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-lsp-actions' || manifest.version !== '0.5.36' || manifest.main !== 'lib/index.js'
      || manifest.exports?.['.']?.import !== './lib/index.js') return;
  return pinnedModules(dir, {
    'lib/index.js': {
      digest: '13961cc2fb9d4d8ed507b25111d4b19b3b28eca623a0536ce5d47815690a2e6d',
      replacements: [
        ['import { registerCodeActionTool, registerInlayHintsTool, registerSignatureTool, registerSymbolsTool } from "./extra-tools.js";', ''],
        ['import { startEditorProtocol } from "./editor/server.js";', ''],
        ['import { FormatSandboxController } from "./sandbox.js";', ''],
        ['import { registerCompletionTool, registerDiagnosticsTool, registerFormatTool, registerRenameTool } from "./tools.js";', ''],
        ['export { EditorActionService } from "./editor/service.js";', ''],
        ['export { EditorJsonRpcServer, EDITOR_METHOD_EVENTS, EDITOR_METHOD_LIST, EDITOR_METHOD_RUN } from "./editor/server.js";', ''],
        ["export const inject = ['tools', 'fs', 'subprocess'];", "export const inject = ['tools', 'commands'];"],
        ['export async function apply(ctx, config) {',
          `import { registerLspChecks } from ${JSON.stringify(import.meta.url)};
import * as protocol from "./translate.js";
export async function apply(ctx, config) {
    if (ctx.fs === undefined || ctx.subprocess === undefined) {
        registerLspChecks(ctx, config, protocol);
        return;
    }
    const { FormatSandboxController } = await import("./sandbox.js");
    const { registerCompletionTool, registerDiagnosticsTool, registerFormatTool, registerRenameTool } = await import("./tools.js");
    const { registerCodeActionTool, registerInlayHintsTool, registerSignatureTool, registerSymbolsTool } = await import("./extra-tools.js");
    const { startEditorProtocol } = await import("./editor/server.js");`],
      ],
    },
  });
}
