import { pinnedEntry } from './pinned-entry.mjs';

// dsh-go-printable-doc@1.1.0, MIT (aishenkiki).
// Original archive SRI: sha512-MLdZOZ225eGS5eqREbC/vr6LOJbYacW+7ELFdPMnGpZARYd55t90fgMHHj6q5dbJaaQa7RpTkrxtkhf1XNAXfg==
// A denied child process is an unperformed check, not a missing dependency.
// Adapt only these exact source bytes in memory; deployment files stay intact.
const digest = 'd028e7ba861168d36355533ef8b915b360b263c21e06ae1106129be6c0ebbb4c';
const replacements = [
  ['        const checks = selfCheck()', `        const checksBlocked = process.permission?.has('child') === false
        const checks = checksBlocked ? [] : selfCheck()`],
  ['        } else if (!bad.length) {', `        } else if (checksBlocked) {
          tip = t('环境自检未执行：插件进程未启用子进程', 'Checks not run: child process execution is disabled')
          tipTone = 'warn'
        } else if (!bad.length) {`],
  ['          checksSummary: bad.length ?',
    "          checksSummary: checksBlocked ? t('环境自检未执行：插件进程未启用子进程', 'Checks not run: child process execution is disabled') : bad.length ?"],
];

export function printableLoadHook(dir, manifest) {
  if (manifest.name !== 'dsh-go-printable-doc' || manifest.version !== '1.1.0') return;
  return pinnedEntry(dir, digest, replacements);
}
