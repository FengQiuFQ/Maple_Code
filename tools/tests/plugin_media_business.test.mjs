import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, readFile, symlink, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import test from 'node:test';
import { mediaLoadHook } from '../../app/src/main/assets/plugin_host/compat-media.mjs';
import { available, open, originalHashes, sha256 } from './plugin_business_helpers.mjs';

const pkg = ['@ccch1mneyyy__dsh-media-0.4.0.tgz',
  'sha512-Fknoy6rAWehLOkrWyTWkBBjtI1efP7v0GUFYhisrZHSic5knK3lMgkZHB2hfdiLb40LZ2MrZu0S/WB0fhYchtA=='];
const imageSize = [fileURLToPath(new URL('../../work/plugin-dev/vendor23/image-size-2.0.2.tgz', import.meta.url)),
  'sha512-IRqXKlaXwgSMAMtpNzZa1ZAe8m+Sa1770Dhk8VkSsP9LS+iHD62Zd8FQKs8fbPiagBE7BzoFX23cxFnwshpV6w=='];
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j6ZkAAAAASUVORK5CYII=', 'base64');
const config = {
  services: [
    { id: 'images', enabled: true, provider: 'fixture', baseUrl: 'https://media.fixture.invalid/v1',
      profile: 'openai-gpt-image', models: 'gpt-image-2.5-flare', keyRef: 'PRIVATE_MEDIA_REFERENCE' },
    { id: 'video', enabled: true, provider: 'fixture', baseUrl: 'https://ark.cn-beijing.volces.com',
      profile: 'ark-video', models: 'doubao-seedance-2-5-260628', keyRef: 'PRIVATE_VIDEO_REFERENCE' },
    { id: 'disabled', enabled: false, provider: 'fixture', baseUrl: 'https://media.fixture.invalid/v1',
      profile: 'openai-gpt-image', models: 'gpt-image-2.5-flare', keyRef: 'PRIVATE_DISABLED_REFERENCE' },
  ],
  defaults: { imageServiceId: 'images', imageModelId: 'gpt-image-2.5-flare', videoServiceId: 'video' },
  limits: { maxImages: 2 },
};

test('dsh-media validates original local references and prepares catalog requests without generation',
  { skip: !available(pkg), timeout: 35000 }, async t => {
    const record = { package: pkg, starts: [], transcript: [], verified: false, originalFilesUnchanged: false,
      hostWiring: 'integrated host source',
      businessScope: 'original Config/catalog, generation-header and request validation, current-workspace reference inspection',
      unconnected: ['generate_image', 'edit_image', 'generate_video', 'get_media_result', 'resume_media'],
      limits: 'No provider calls, credential resolution, approvals, owned background jobs, generation or recovery are mounted.' };
    t.after(async () => {
      const output = process.env.MAPLE_MEDIA_EVIDENCE_DIR;
      if (!output) return;
      await mkdir(output, { recursive: true });
      await writeFile(join(output, 'business.json'), JSON.stringify(record, null, 2) + '\n');
    });
    let p = await open(t, pkg, async dir => {
      record.originals = await originalHashes(dir);
      assert.equal(Object.keys(record.originals).length, 19);
      const manifest = JSON.parse(await readFile(join(dir, 'package.json')));
      const hook = await mediaLoadHook(dir, manifest);
      assert.equal(typeof hook, 'function');
      for (const file of ['src/index.js', 'src/media-engine.js']) {
        const bytes = await readFile(join(dir, file));
        const entry = pathToFileURL(join(dir, file)).href;
        assert.notEqual(hook(entry, {}, () => ({ source: bytes, format: 'module' })).source, bytes);
        const changed = { source: Buffer.concat([bytes, Buffer.from('\n')]), format: 'module' };
        assert.equal(hook(entry, {}, () => changed), changed);
        const wrongFormat = { source: bytes, format: 'commonjs' };
        assert.equal(hook(entry, {}, () => wrongFormat), wrongFormat);
      }
      assert.equal(await mediaLoadHook(dir, { ...manifest, version: '0.4.1' }), undefined);
      assert.equal(await mediaLoadHook(dir, { ...manifest, main: './src/index.js' }), undefined);
      assert.equal('sha512-' + createHash('sha512').update(await readFile(imageSize[0])).digest('base64'), imageSize[1]);
      const dependency = join(dir, 'node_modules', 'image-size');
      await mkdir(dependency, { recursive: true });
      const extracted = spawnSync('tar', ['-xf', imageSize[0], '-C', dependency, '--strip-components', '1'], { encoding: 'utf8' });
      assert.equal(extracted.status, 0, extracted.stderr);
      const dep = JSON.parse(await readFile(join(dependency, 'package.json')));
      assert.equal(dep.name, 'image-size');
      assert.equal(dep.version, '2.0.2');
      record.dependency = { name: dep.name, version: dep.version, integrity: imageSize[1] };
    }, [], { initConfig: config });
    const send = async (op, params = {}) => {
      try {
        const result = await p.request(op, params);
        record.transcript.push({ op, params, result });
        return result;
      } catch (error) {
        record.transcript.push({ op, params, error: error.message });
        throw error;
      }
    };
    const call = async (name, args, sessionId = 'offline-business', hostContext) =>
      JSON.parse((await send('tool', { name, arguments: args, ...(sessionId && { sessionId }), ...(hostContext && { hostContext }) })).text);
    const inspect = (path, session, context) => call('media_inspect_reference', { path }, session, context);
    const prepare = (message, refs) => call('media_prepare_request', { message, ...(refs === undefined ? {} : { refs }) });
    const started = () => {
      record.starts.push(p.init);
      assert.deepEqual(p.init.issues, []);
      assert.deepEqual(p.init.tools.map(tool => tool.function.name), ['media_inspect_reference', 'media_prepare_request']);
      assert.equal(p.init.registeredLlmStream, false);
      assert.equal(p.init.registeredPrompts, 0);
      assert.equal(p.init.schema.properties.services.items.type, 'array');
      assert.equal(p.init.schema.properties.limits.properties.maxImages.default, 4);
      assert.equal(p.init.schema.properties.credentials.properties.slot1.properties.apiKey.writeOnly, true);
      assert.equal(p.init.config.limits.maxImages, 2);
      assert.doesNotMatch(JSON.stringify(p.init.config), /apiKey|dshHome/);
    };
    started();
    const path = join(p.workspace, 'reference.dat');
    await writeFile(path, png);
    const expected = { path, mime: 'image/png', extension: 'png', width: 1, height: 1, bytes: png.length };
    assert.deepEqual(await inspect(path), expected);
    assert.equal(sha256(await readFile(path)), sha256(png));
    await assert.rejects(inspect('reference.dat'), /Invalid media reference path/);
    await assert.rejects(inspect(path, ''), /current chat/);
    await assert.rejects(inspect(join(p.pkg, 'README.md')), /当前会话不允许/);
    await assert.rejects(call('media_inspect_reference', { path, extra: true }), /Invalid media inspection input/);
    const bad = join(p.workspace, 'bad.png');
    await writeFile(bad, Buffer.from('ordinary fixture text, not an image'));
    await assert.rejects(inspect(bad), /识别的结果/);
    const large = Buffer.from(png);
    large.writeUInt32BE(16385, 16);
    await writeFile(bad, large);
    await assert.rejects(inspect(bad), /识别的结果/);
    await writeFile(bad, Buffer.from('R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==', 'base64'));
    await assert.rejects(inspect(bad), /生成参数无效/);

    const imageMessage = '〔生成图像 · 3:2 · 2 张 · 质量=high · GPT Image 2.5 Flare〈images/gpt-image-2.5-flare〉〕\nA blue geometric card';
    const preview = await prepare(imageMessage);
    assert.equal(preview.status, 'prepared');
    assert.equal(preview.submitted, false);
    assert.equal(preview.credentials, 'not-checked');
    assert.equal(preview.tool, 'generate_image');
    assert.equal(preview.message, imageMessage);
    assert.equal(preview.request.n, 2);
    assert.equal(preview.request.aspect, '3:2');
    assert.equal(preview.request.quality, 'high');
    assert.equal(preview.request.model.id, 'gpt-image-2.5-flare');
    assert.equal(preview.catalogRevision, '2026-12-21.0.4.0');
    assert.deepEqual(preview.references, []);
    assert.doesNotMatch(JSON.stringify(preview), /PRIVATE_|fixture.invalid|keyRef|baseUrl|dsh-go\/media|data:image|"meta"/);
    const edit = await prepare('〔生成图像 · 1 张〕\nMake the supplied reference blue', [path]);
    assert.equal(edit.tool, 'edit_image');
    assert.deepEqual(edit.references, [expected]);
    assert.equal(edit.request.model.id, preview.request.model.id);
    const video = await prepare('〔生成视频 · 16:9 · 5 秒 · 720p · Seedance 2.5〈video/doubao-seedance-2-5-260628〉〕\nA blue geometric shape rotates');
    assert.equal(video.tool, 'generate_video');
    assert.equal(video.request.seconds, 5);
    assert.equal(video.request.resolution, '720p');
    assert.equal(video.request.service.id, 'video');
    await assert.rejects(prepare('〔生成图像 · 3 张〕\nA blue card'), /生成参数无效/);
    await assert.rejects(prepare('〔生成图像 · 9:9〕\nA blue card'), /生成参数无效/);
    await assert.rejects(prepare('〔生成视频 · 15 秒〕\nA blue shape'), /生成参数无效/);
    await assert.rejects(prepare('〔生成图像 · GPT Image 2.5 Flare〈disabled/gpt-image-2.5-flare〉〕\nA blue card'), /one enabled service/);
    await assert.rejects(prepare('〔生成图像 · Different label〈images/gpt-image-2.5-flare〉〕\nA blue card'), /one enabled service/);
    await assert.rejects(prepare('Quoted 〔生成图像〕\nA blue card'), /Generation header is required/);
    await assert.rejects(prepare('〔生成图像 · 质量=high · 1 张〕\nA blue card'), /顺序或数量/);
    await assert.rejects(prepare('〔生成图像〕\n' + '图'.repeat(1366)), /长度上限/);
    await assert.rejects(prepare('〔生成图像〕\nA blue card', [join(p.pkg, 'README.md')]), /当前会话不允许/);
    await assert.rejects(call('media_prepare_request', { message: imageMessage, refs: [path, path] }), /Invalid media preparation input/);

    const hostContext = { sessionId: 'media-a', workspace: { key: 'media-a', label: 'Media A' } };
    await send('status', { hostContext });
    const otherDirectory = join(dirname(p.workspace), sha256('media-a'), 'Media A');
    const otherPath = join(otherDirectory, 'reference.png');
    await writeFile(otherPath, png);
    assert.deepEqual(await inspect(otherPath, 'media-a'), { ...expected, path: otherPath });
    await assert.rejects(inspect(path, 'media-a'), /当前会话不允许/);
    await assert.rejects(inspect(otherPath, 'offline-business'), /当前会话不允许/);
    const link = join(p.workspace, 'linked-workspace');
    await symlink(otherDirectory, link, process.platform === 'win32' ? 'junction' : 'dir');
    await assert.rejects(inspect(join(link, 'reference.png')), /当前会话不允许/);
    for (const name of record.unconnected) await assert.rejects(call(name, {}), /No registered tool/);

    await p.close();
    p = await p.restart();
    started();
    assert.deepEqual(await inspect(path), expected);
    assert.deepEqual(await prepare(imageMessage), preview);
    await p.close();
    for (const [file, digest] of Object.entries(record.originals)) {
      assert.equal(sha256(await readFile(join(p.pkg, file))), digest);
    }
    assert.equal(sha256(await readFile(path)), sha256(png));
    record.originalFilesUnchanged = true;
    record.verified = true;
  });
