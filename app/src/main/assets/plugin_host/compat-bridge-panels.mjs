import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

// These are the original service declarations, not replacement service objects.
// Keep missing prerequisites visible; a native declaration alone is no backend.
export const bridgePanelRequirements = Object.freeze({
  'dsh-peer-sync': {
    version: '0.9.3', main: 'index.js',
    entrySha256: 'f8dd709b38d0dde24b3b24c715761e8309689bb0908a179bcca2ff7126e39a76',
    required: ['workspaceRegistry', 'sessionPersistence'], injected: ['dshGo'],
    panels: ['peer-home', 'peer-pair', 'peer-chats', 'peer-settings', 'peer-roles', 'peer-delete'],
  },
  'dsh-remote-bridge': {
    version: '4.4.0', main: 'lib/index.js',
    entrySha256: 'e1ff35258a0e4456543d42796956b7b88e9364a14b9bbca50da194173202c14c',
    required: ['sessionController', 'workspaceController', 'workspaceRegistry', 'settingsController',
      'credentialsController', 'agentPresets', 'llm', 'webServer', 'agents', 'commands'],
    injected: ['dshGo'], panels: ['access'],
  },
  '@undertale11121/dsh-phone-bridge': {
    version: '0.6.20', main: './web/index.js',
    entrySha256: 'deb4f1c12e3f7679fdd58f39345a29037264face010d69fccbe095da30dd84d0',
    required: [], injected: ['tools', 'agents', 'webServer'], panels: [],
  },
  '@mist-rill/dsh-remote-dshgo': {
    version: '1.6.0-dshgo.1', main: 'lib/boot.js',
    entrySha256: 'eadfef1824f10ec08aff80a1b35aa19188755a7ee4e64293275efa82a9054211',
    required: ['tools', 'systemPrompt'], injected: ['dshGo'],
    panels: ['remote', 'machines', 'machine', 'browse'],
  },
  'local-pc-link': {
    version: '2.0.0', main: './lib/index.js',
    entrySha256: '508da0800ec2da567bcaae0e10be861c476e8645ac016f822577cdfea3e58d24',
    required: ['tools'], injected: ['dshGo'], panels: ['pc-link'],
  },
  'dshgo-ego-remote': {
    version: '0.1.1', main: 'lib/index.js',
    entrySha256: '63ec237979065aca5c93bb7cb1105777fb1b860a3ca7819710fcf94701be3c98',
    required: [], injected: ['dshGo'], panels: ['remote'],
  },
});

const corrections = {
  'local-pc-link': {
    'lib/panel.js': {
      digest: 'd8f4780f2223b341ae1b24ce6a53a1fe822497be7a4c7461a473096e16fd35b3',
      replacements: [
        ['      } catch { /* 读状态失败不能崩面板 */ }',
          `      } catch (error) {
        const message = error instanceof Error ? error.message : String(error)
        const failure = {
          tone: 'bad', statusText: message, deviceInfo: message, issue: message,
          homeBody: [{ type: 'callout', tone: 'bad', text: message }],
        }
        STATE.last = failure
        if (alive) emit(failure)
      }`],
      ],
    },
  },
  'dshgo-ego-remote': {
    'lib/index.js': {
      digest: '63ec237979065aca5c93bb7cb1105777fb1b860a3ca7819710fcf94701be3c98',
      replacements: [
        ['      } finally {\n        state.busy = false\n        pushData()\n      }',
          `      } catch (error) {
        state.note = '启动失败：' + (error instanceof Error ? error.message : String(error))
        throw error
      } finally {
        state.busy = false
        pushData()
      }`],
        ["            { type: 'text', text: { $: 'data.headline' }, style: { size: 'title', weight: 'bold' } },",
          "            { type: 'text', text: { $: 'data.headline' }, style: { size: 'title', weight: 'bold' } },\n"
          + "            { type: 'text', text: { $: 'data.note' }, tone: 'warn' },"],
        ['    ensureRunning()\n    ctx.logger',
          '    void ensureRunning().catch(error => ctx.logger?.warn?.(error))\n    ctx.logger'],
      ],
    },
  },
  '@mist-rill/dsh-remote-dshgo': {
    'lib/native.js': {
      digest: 'dc97d75c654ba6dedd5354c1beeaccd1262c4e444f69b09af4e1af950de97bcc',
      replacements: [
        ['    result: null,', "    result: null,\n    loadError: '',"],
        ['      const list = await hostApi.listMachines()',
          `      const list = await hostApi.listMachines()
      if (state.loadError && state.result?.text === state.loadError) state.result = null
      state.loadError = ''`],
        ["      state.machines = []\n      state.currentId = ''\n      note((err && err.message) || err, 'bad')",
          "      state.loadError = text((err && err.message) || err)\n      note(state.loadError, 'bad')"],
        ['    const headline = !state.machines.length', '    const headline = state.loadError || (!state.machines.length'],
        ["        : t('未选择当前主机', 'No current host')", "        : t('未选择当前主机', 'No current host'))"],
        ["[t('主机', 'Hosts'), String(state.machines.length)]",
          "[t('主机', 'Hosts'), state.loadError ? '—' : String(state.machines.length)]"],
        ['        const label = current', '        const label = state.loadError || (current'],
        ["          : t('未选择主机', 'No host')", "          : t('未选择主机', 'No host'))"],
        ["          tone: connected ? 'good' : current ? 'warn' : 'info',",
          "          tone: state.loadError ? 'bad' : connected ? 'good' : current ? 'warn' : 'info',"],
      ],
    },
  },
};

// Preserve every original registration, successful data path and operation.
// Only real failures that the original native panels hid are made visible.
// No permission flags, injected prerequisites, transports or credentials change.
export async function bridgePanelsLoadHook(dir, manifest) {
  if (!Object.hasOwn(corrections, manifest?.name)) return;
  const release = bridgePanelRequirements[manifest?.name];
  const modules = corrections[manifest?.name];
  if (!release || !modules || manifest.version !== release.version || manifest.main !== release.main) return;
  const entry = await readFile(join(dir, release.main));
  if (createHash('sha256').update(entry).digest('hex') !== release.entrySha256) return;
  return pinnedModules(dir, modules);
}
