import { pinnedModules } from './pinned-entry.mjs';

// The original handlers publish their data directly. Empty objects count as
// invalid effects and degrade the panel after five otherwise successful taps.
export function calendarLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-gacha-calendar-go' || manifest.version !== '0.13.1') return;
  return pinnedModules(dir, {
    'lib/runtime.mjs': {
      digest: '1ab699f5226be1fd3bc6b22dad0a30d329a4959dbda1786d6ea9d5c94967ca92',
      replacements: [
        "'settings'].includes(page)) return {}",
        "typeof value !== 'boolean') return {}",
        'await save; await publish(); return {} } catch',
        's.pageIndex = 0; await publish(); return {}',
        'pageIndex--; await publish(); return {}',
        'pageIndex++; await publish(); return {}',
        'game: event.value.id, pageIndex: 0 }); await publish(); return {}',
        'await save; await publish(); return {} }\n',
      ].map(source => [source, source.replace('return {}', 'return []')]),
    },
  });
}
