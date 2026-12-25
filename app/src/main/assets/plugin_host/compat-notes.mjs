import { pinnedEntry, pinnedModules } from './pinned-entry.mjs';

export function notesLoadHook(dir, manifest) {
  if (manifest.name === 'dsh-go-presetboard' && manifest.version === '1.0.1') {
    // A failed rename otherwise leaves a phantom edit and reports success.
    // Seed and legacy migration pass an explicit board before state exists.
    return pinnedEntry(dir, '9dfbb8a59ba50974ebe449e9ee4280e9a4af30e996a60f54349f2f183c846cec', [
      ['let state = load()', 'let state = load()\nlet savedBoard = JSON.stringify(state)'],
      ['writeFileSync(temp, JSON.stringify({ v: 2, groups: board.groups, presets: board.presets }, null, 2))',
        'const json = JSON.stringify({ v: 2, groups: board.groups, presets: board.presets }, null, 2)\n    writeFileSync(temp, json)'],
      ['renameSync(temp, DATA_FILE)\n  } catch {',
        `renameSync(temp, DATA_FILE)
    if (!arguments.length) savedBoard = json
  } catch (error) {
    if (!arguments.length) {
      state = JSON.parse(savedBoard)
      throw error
    }`],
    ]);
  }
  if (manifest.name === 'local-recall' && manifest.version === '0.1.1') {
    return pinnedEntry(dir, '4b20b1dfadec42255528623d3772807f59933979bae243c8168ac08e8b469de4', [
      ["await loadHostPackage('@deepseek-ai/dsh-tools')", "await import('@deepseek-ai/dsh-tools')"],
      ['[sessionDigest(others[0], zh), sessionDigest(others[1], zh)].filter(Boolean)',
        'others.slice(0, 2).map(session => sessionDigest(session, zh))'],
    ]);
  }
  if (manifest.name === 'dsh-go-notes' && manifest.version === '1.0.1') {
    // The parent of the install directory is not private to this plugin.
    return pinnedModules(dir, {
      'index.js': {
        digest: '24d27b27574e3e9df81756afc9a5e5bc59e9345bb8e5e385556364c3d1ddf6ab',
        replacements: [
          ["join(dirname(fileURLToPath(import.meta.url)), '..', 'data', 'notes.json')",
            "join(dirname(fileURLToPath(import.meta.url)), '.maple-data', 'notes', 'notes.json')"],
          // Composer invocations don't have an implicit source panel to refresh.
          ["'已存进便签', refresh: true", "'已存进便签', refresh: 'notes'"],
          [" 条`, refresh: true", " 条`, refresh: 'notes'"],
        ],
      },
    });
  }
  if (manifest.name === 'dsh-go-memo' && manifest.version === '0.11.0') {
    // Both registrations expect an object; the native message action supplies text.
    return pinnedModules(dir, {
      'lib/panel.js': {
        digest: '49ecb652313ca1adf833fa2b11628527820c35dfc631dceb8c240941033169de',
        replacements: [
          ["scope?.message?.text || scope?.text || ''", "typeof scope?.message === 'string' ? scope.message : scope?.message?.text || scope?.text || ''"],
          ["scope?.text || scope?.message?.text || ''", "scope?.text || (typeof scope?.message === 'string' ? scope.message : scope?.message?.text) || ''"],
        ],
      },
    });
  }
}
