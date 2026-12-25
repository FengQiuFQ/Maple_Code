import assert from 'node:assert/strict';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import test from 'node:test';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const spec = ['dsh-go-plugin-alias-1.0.2.tgz',
  'sha512-DEM1Eod4v0KDiSemdiYg3Sn1hT5PfUPwosXWLEJoBAg49kK+joV+dWtOdSN5Q1gASXM05xXb5QaDuogF+FH/1w=='];

test('market alias distinguishes an empty private profile from saved aliases and restores names after restart',
  { skip: !available(spec), timeout: 25_000 }, async t => {
    let originals;
    const first = await open(t, spec, async pkg => { originals = await originalHashes(pkg); });
    const record = { archive: spec, originals, transcript: [], syntheticProfile: true, verified: false };
    const name = 'dsh-go-token-usage';
    const profile = join(first.home, 'profiles', 'web');
    const file = join(profile, 'package.json');
    const store = join(first.home, 'cache', 'local-alias', 'aliases.json');
    let p = first;
    const call = async (op, params) => {
      try {
        const result = await p.request(op, params);
        record.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        record.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const command = async args => (await call('command', { name: 'alias', args, sessionId: 'alias-test' })).text;
    const view = () => call('view', { id: 'aliases', locale: 'zh-CN', scope: {} });
    const invoke = async (action, value) => {
      await new Promise(resolve => setTimeout(resolve, 270));
      return (await call('invoke', { surface: 'panel', id: 'aliases', action, value, locale: 'zh-CN',
        scope: {}, userGesture: true })).effects;
    };
    assert.match(await command('list'), /插件别名（0 个）/);
    assert.equal((await view()).view.type, 'stack');
    await p.close();
    // The app does not project its installed catalog into this private web profile.
    const fixture = JSON.stringify({ dsh: { profile: { bundles: [name, name, 'not-installed'] } },
      dependencies: { [name]: '1.0.1' } });
    await mkdir(profile, { recursive: true });
    await writeFile(file, fixture);
    p = await first.restart();
    assert.match(await command('list'), /插件别名（1 个）：\nToken 用量  ←  dsh-go-token-usage$/);
    assert.match(await command(name + ' 合成名称'), /已改名/);
    assert.deepEqual(JSON.parse(await readFile(store)), { [name]: '合成名称' });
    await assert.rejects(command(name + ' ' + '字'.repeat(25)), /名字太长/);
    await p.close();
    p = await first.restart();
    assert.match(await command('list'), /合成名称（Token 用量）/);
    const panel = await view();
    const row = panel.view.children.flatMap(node => node.children ?? []).find(node => node.type === 'collapsible');
    assert.match(row.label, /合成名称（Token 用量）/);
    const form = row.children.find(node => node.type === 'form');
    const key = form.children[0].bind.replace(/^data\./, '');
    const effects = await invoke(form.submit.id, { ...form.submit.args, values: { [key]: '从表单修改' } });
    assert.ok(effects.some(effect => effect.type === 'toast' && effect.text.includes('已改名')));
    assert.match(await command('list'), /从表单修改（Token 用量）/);
    assert.ok((await invoke('enable', { pkg: name })).some(effect => effect.text === '当前主机不支持开关插件'));
    assert.match(await command(name + ' reset'), /已恢复默认名/);
    assert.deepEqual(JSON.parse(await readFile(store)), {});
    await p.close();
    p = await first.restart();
    assert.match(await command('list'), /\nToken 用量  ←  dsh-go-token-usage$/);
    await p.close();
    assert.equal(await readFile(file, 'utf8'), fixture);
    for (const [path, digest] of Object.entries(originals))
      assert.equal(sha256(await readFile(join(first.pkg, path))), digest);
    if (process.env.MAPLE_ALIAS_EVIDENCE_DIR) {
      await mkdir(process.env.MAPLE_ALIAS_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_ALIAS_EVIDENCE_DIR, 'business.json'),
        JSON.stringify({ ...record, verified: true, originalFilesUnchanged: true, fixture, realCatalog: false }, null, 2));
    }
  });

test('market alias uses each read-only installed catalog without a profile and isolates names across requests and restart',
  { skip: !available(spec), timeout: 60_000 }, async t => {
    const record = { archive: spec, transcript: [], syntheticProfile: false, realCatalog: true, offlineImports: true, verified: false };
    t.after(async () => {
      if (!process.env.MAPLE_ALIAS_EVIDENCE_DIR) return;
      await mkdir(process.env.MAPLE_ALIAS_EVIDENCE_DIR, { recursive: true });
      await writeFile(join(process.env.MAPLE_ALIAS_EVIDENCE_DIR, 'catalog.json'), JSON.stringify(record, null, 2) + '\n');
    });
    const archive = new URL('../../work/dsh-go-audit-233/packages/' + spec[0], import.meta.url);
    record.archiveSha256 = sha256(await readFile(archive));
    const first = await open(t, spec, async pkg => {
      record.originals = await originalHashes(pkg);
      assert.equal(Object.keys(record.originals).length, 6);
      assert.equal(record.originals['lib/index.js'], 'eb34e19b23a82c3c4a4e114e1370d9eb8c98feb636a846052d39d45996884452');
    }, [], { offlineImports: true });
    const on = 'dsh-go-token-usage', off = '@liustack/modlens', extra = 'synthetic-alias-extra';
    const catalog = [{ name: on, enabled: true }, { name: off, enabled: false }, { name: extra, enabled: false }];
    record.catalog = catalog;
    const directory = join(first.home, 'cache', 'local-alias');
    const store = join(directory, 'catalog-aliases.json');
    const privateStore = join(directory, 'aliases.json');
    const profile = join(first.home, 'profiles', 'web', 'package.json');
    const absent = path => assert.rejects(readFile(path), error => error.code === 'ENOENT');
    const nodes = value => value && typeof value === 'object' ? [value, ...Object.values(value).flatMap(nodes)] : [];
    const rows = panel => new Map(nodes(panel.view).filter(node => node.type === 'collapsible')
      .map(node => [node.children.find(child => child.type === 'text').text, node]));
    const form = (panel, name) => rows(panel).get(name).children.find(node => node.type === 'form');
    const field = row => row.children[0].bind.replace(/^data\./, '');
    const toast = result => result.effects.find(effect => effect.type === 'toast')?.text;
    let p = first;
    const call = async (op, params, pluginCatalog) => {
      const input = { ...params, ...(pluginCatalog === undefined ? {} : { pluginCatalog }) };
      try {
        const result = await p.request(op, input);
        record.transcript.push({ op, params: input, result });
        return result;
      } catch (error) {
        record.transcript.push({ op, params: input, error: error.message });
        throw error;
      }
    };
    const command = async (args, source) => (await call('command', { name: 'alias', args, sessionId: 'alias-catalog-test' }, source)).text;
    const view = source => call('view', { id: 'aliases', locale: 'zh-CN', scope: {} }, source);
    const invoke = async (action, value, source) => {
      await new Promise(resolve => setTimeout(resolve, 270));
      const result = await call('invoke', { surface: 'panel', id: 'aliases', action, value,
        locale: 'zh-CN', scope: {}, userGesture: true }, source);
      assert.deepEqual(result.issues, []);
      return result;
    };
    const panelMatches = (panel, source, aliases = {}) => {
      assert.deepEqual(panel.issues, []);
      assert.equal(nodes(panel.view).some(node => ['enable', 'disable'].includes(node.id)), false);
      assert.doesNotMatch(JSON.stringify(panel.view), /开关点了立刻生效|Switches apply at once/);
      assert.deepEqual([...rows(panel).keys()], source.map(item => item.name));
      const visibleAliases = Object.fromEntries(source.filter(item => aliases[item.name]).map(item => [item.name, aliases[item.name]]));
      assert.deepEqual(panel.data.aliases, visibleAliases);
      for (const item of source) {
        const row = rows(panel).get(item.name), nameField = field(form(panel, item.name));
        assert.ok(row.label.startsWith(item.enabled ? '● 已启用  ' : '○ 已停用  '));
        assert.equal(panel.data[nameField], aliases[item.name] ?? '');
        assert.equal(panel.data[nameField.slice(0, -'_name'.length)], item.enabled);
      }
    };
    const isolated = panel => {
      assert.equal(rows(panel).size, 0);
      for (const marker of [on, off, extra, '目录命令名', '目录表单名', 'sw_dsh_go_token_usage', 'sw__liustack_modlens'])
        assert.equal(JSON.stringify(panel).includes(marker), false, 'catalog data leaked: ' + marker);
    };
    try {
      assert.deepEqual(first.init.tools, []);
      assert.deepEqual(first.init.commands.map(command => command.name), ['alias']);
      await absent(profile);
      assert.equal(await command('list'), '插件别名（0 个）：\n');
      isolated(await view());
      panelMatches(await view(catalog), catalog);
      const listed = await command('list', catalog);
      assert.match(listed, /^插件别名（3 个）：\nToken 用量  ←  dsh-go-token-usage\n识图  ←  @liustack\/modlens\nsynthetic-alias-extra  ←  synthetic-alias-extra$/);
      assert.equal(await command(on + ' 目录命令名', catalog), '已改名：' + on + ' → 目录命令名');
      const named = await view(catalog), onForm = form(named, on), offForm = form(named, off);
      const link = nodes(rows(named).get(on)).find(node => node.id === 'openPlugins');
      const opened = await invoke(link.id, link.args, catalog);
      assert.ok(opened.effects.some(effect => effect.type === 'copy' && effect.text === on));
      assert.ok(opened.effects.some(effect => effect.type === 'open' && effect.page === 'plugins'));
      assert.equal(toast(await invoke(offForm.submit.id, {
        ...offForm.submit.args, values: { [field(offForm)]: '目录表单名' },
      }, catalog)), '已改名：目录表单名');
      const aliases = { [on]: '目录命令名', [off]: '目录表单名' };
      assert.deepEqual(JSON.parse(await readFile(store)), aliases);
      const saved = await readFile(store, 'utf8');
      panelMatches(await view(catalog), catalog, aliases);
      for (const source of [undefined, []]) {
        assert.equal(await command('list', source), '插件别名（0 个）：\n');
        isolated(await view(source));
        await assert.rejects(command(on + ' 隔离命令写入', source), /不认识的插件/);
        assert.match(toast(await invoke(onForm.submit.id, {
          ...onForm.submit.args, values: { [field(onForm)]: '隔离表单写入' },
        }, source)), /^插件未安装：/);
        assert.equal(await readFile(store, 'utf8'), saved);
        await absent(privateStore);
      }
      panelMatches(await view(catalog), catalog, aliases);
      assert.match(await command('list', catalog), /目录命令名（Token 用量）/);
      const [granted, omitted] = await Promise.all([command('list', catalog), command('list')]);
      assert.match(granted, /目录表单名（识图）/);
      assert.equal(omitted, '插件别名（0 个）：\n');
      for (const [action, name] of [['disable', on], ['enable', off]]) {
        assert.equal(toast(await invoke(action, { pkg: name }, catalog)), '当前主机不支持开关插件');
        panelMatches(await view(catalog), catalog, aliases);
        assert.equal(await readFile(store, 'utf8'), saved);
        await absent(profile);
        await absent(join(directory, 'known.json'));
      }
      const changed = [{ name: on, enabled: false }, { name: 'synthetic-alias-added', enabled: true }];
      const changedPanel = await view(changed);
      panelMatches(changedPanel, changed, aliases);
      for (const marker of [off, extra, '目录表单名', field(offForm)])
        assert.equal(JSON.stringify(changedPanel).includes(marker), false, 'removed catalog row leaked: ' + marker);
      assert.match(await command('list', changed), /^插件别名（2 个）：/);
      await assert.rejects(command(off + ' 已卸载写入', changed), /不认识的插件/);
      assert.match(toast(await invoke(offForm.submit.id, {
        ...offForm.submit.args, values: { [field(offForm)]: '已卸载表单写入' },
      }, changed)), /^插件未安装：/);
      assert.equal(await readFile(store, 'utf8'), saved);
      panelMatches(await view(catalog), catalog, aliases);

      const invalid = [null, {}, 'catalog', true, [null], ['name'], [[]], [{}],
        [{ name: on }], [{ enabled: true }], [{ name: on, enabled: 'false' }], [{ name: on, enabled: 0 }],
        [{ name: on, enabled: null }], [{ name: 1, enabled: true }],
        [{ name: on, enabled: true, path: 'synthetic-path' }], [{ name: on, enabled: true }, { name: on, enabled: false }],
        ...['', 'Uppercase', '../outside', '@scope', '@scope/Uppercase', '@scope/pkg/extra', '@scope/pkg@1',
          'has space', 'has\\slash', 'a?b', 'a\0b', 'a'.repeat(215)]
          .map(name => [{ name, enabled: true }]),
        Array.from({ length: 513 }, (_, i) => ({ name: 'synthetic-limit-' + i, enabled: false })),
      ];
      for (const source of invalid) {
        await assert.rejects(view(source), /^Error: Invalid plugin catalog$/);
        await assert.rejects(command(on + ' 无效清单写入', source), /^Error: Invalid plugin catalog$/);
        await assert.rejects(call('invoke', { surface: 'panel', id: 'aliases', action: onForm.submit.id,
          value: { ...onForm.submit.args, values: { [field(onForm)]: '无效表单写入' } },
          locale: 'zh-CN', scope: {}, userGesture: true }, source), /^Error: Invalid plugin catalog$/);
      }
      record.invalidCatalogs = invalid.length;
      const atLimit = Array.from({ length: 512 }, (_, i) => ({ name: 'synthetic-limit-' + i, enabled: false }));
      assert.match(await command('list', atLimit), /^插件别名（512 个）：/);
      const longNames = [{ name: 'a'.repeat(214), enabled: true }, { name: '@s/' + 'b'.repeat(211), enabled: false }];
      const longList = await command('list', longNames);
      for (const item of longNames) assert.ok(longList.includes(item.name));
      const combined = ['sample-a', 'sample.a', 'sample_a', 'sample', 'sample-name', 'sample_name']
        .map((name, i) => ({ name, enabled: i % 2 === 0 }));
      const paged = [...combined, ...Array.from({ length: 6 }, (_, n) => ({
        name: 'm' + n + 'x'.repeat(212), enabled: n % 2 === 1,
      })), extra].map(row => typeof row === 'string' ? { name: row, enabled: false } : row);
      const firstPage = await view(paged);
      panelMatches(firstPage, combined);
      assert.equal(new Set(combined.map(r => field(form(firstPage, r.name)))).size, combined.length);
      const changePage = async (current, page) => {
        const action = nodes(current.view).find(n => n.id === 'catalogPage' && n.args?.page === page);
        assert.ok(action);
        assert.ok((await invoke(action.id, action.args, paged)).effects.some(effect => effect.type === 'refresh'));
        return view(paged);
      };
      const second = await changePage(firstPage, 1);
      panelMatches(second, paged.slice(6, 12));
      const scoped = await call('view', { id: 'aliases', locale: 'zh-CN', scope: { sessionId: 'another' } }, paged);
      panelMatches(scoped, combined);
      const last = await changePage(second, 2);
      panelMatches(last, paged.slice(12));
      panelMatches(await changePage(last, 1), paged.slice(6, 12));
      record.pages = [firstPage, second, last].map(p => ({ size: rows(p).size, stats: p.stats }));
      assert.equal(await readFile(store, 'utf8'), saved);
      isolated(await view());
      panelMatches(await view(catalog), catalog, aliases);
      await p.close();
      p = await first.restart();
      assert.deepEqual(p.init, first.init);
      assert.equal(await command('list'), '插件别名（0 个）：\n');
      isolated(await view());
      panelMatches(await view(catalog), catalog, aliases);
      assert.match(await command('list', catalog), /目录表单名（识图）/);
      assert.equal(await readFile(store, 'utf8'), saved);
      await absent(profile);
      await absent(privateStore);
      await absent(join(directory, 'known.json'));
      await p.close();
      for (const [path, digest] of Object.entries(record.originals))
        assert.equal(sha256(await readFile(join(first.pkg, path))), digest, path);
      assert.equal(sha256(await readFile(archive)), record.archiveSha256);
      Object.assign(record, { verified: true, originalFilesUnchanged: true, profileNeverCreated: true,
        requestCatalogIsolated: true, restartNamesPreserved: true, pluginToggleWrites: false });
    } catch (error) {
      record.failure = error.message;
      throw error;
    }
  });
