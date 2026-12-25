import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open } from './plugin_business_helpers.mjs';

const original = ['dsh-craft-anything-0.6.1.tgz',
  'sha512-JowX6duMO+RyoLguiMONzoKXpNiE/fE1vPdoUUkX7M8omhap0zSMoTQjpVuHFFGb9b8n+uiGLx+QqAhjA/YLrQ=='];

test('Craft persists its own mode without mounting an external MCP client or launching its CLI',
  { skip: !available(original) }, async t => {
    const first = await open(t, original, undefined, [
      'Unsupported injected services: webServer',
      'Unsupported external patch mount: @deepseek-ai/dsh-mcp-client',
      'Web client contributions require the original web host',
    ]);
    assert.deepEqual(first.init.tools.map(tool => tool.function.name),
      ['craft_status', 'craft_cli', 'craft_install', 'craft_mode', 'craft_bridge']);
    const root = join(first.pkg, '.home', '.dsh', 'plugins-data', 'craft-anything');
    const state = async () => JSON.parse(await readFile(join(root, 'mode.json'), 'utf8'));
    assert.equal((await first.tool('craft_mode')).text, 'Craft Anything mode: clean room');
    await assert.rejects(first.tool('craft_mode', { mode: 'invalid' }), /mode must be/);
    const saved = await first.tool('craft_mode', { mode: 'deep' });
    assert.match(saved.text, /bridge is not running/);
    assert.equal((await state()).mode, 'deep');
    await assert.rejects(readFile(join(root, 'mcp.state.json')), { code: 'ENOENT' });
    await first.close();
    const restored = await first.restart();
    assert.equal((await restored.tool('craft_mode')).text, 'Craft Anything mode: deep');
    await restored.tool('craft_mode', { mode: 'clean' });
    assert.equal((await state()).mode, 'clean');
  });
