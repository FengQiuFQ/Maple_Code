// 剪贴板工具箱 —— dsh-go 原生插件
export const name = 'dsh-go-clipboard-toolbox';

let lastText = '';
let lastResult = '';

function detectKind(text) {
  const t = String(text || '').trim();
  if (!t) return 'empty';
  if (/^[\[{]/.test(t)) { try { JSON.parse(t); return 'json'; } catch { /* continue */ } }
  if (/^https?:\/\/\S+$/i.test(t)) return 'url';
  if (/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(t)) return 'email';
  if (/^1[3-9]\d{9}$/.test(t)) return 'phone';
  if (/^\d{10}$/.test(t) || /^\d{13}$/.test(t)) return 'timestamp';
  const compact = t.replace(/\s+/g, '');
  if (compact.length >= 8 && compact.length % 4 === 0 && /^[A-Za-z0-9+/]+={0,2}$/.test(compact)) {
    try {
      const decoded = Buffer.from(compact, 'base64').toString('utf8');
      if (decoded && !decoded.includes('\uFFFD') && /[\x20-\x7e\u4e00-\u9fff]/.test(decoded)) return 'base64';
    } catch { /* continue */ }
  }
  return 'text';
}
function kindName(kind, zh) {
  const names = {
    zh: { empty: '空', json: 'JSON', url: '网址', email: '邮箱', phone: '手机号', timestamp: '时间戳', base64: 'Base64', text: '普通文本' },
    en: { empty: 'Empty', json: 'JSON', url: 'URL', email: 'Email', phone: 'Phone', timestamp: 'Timestamp', base64: 'Base64', text: 'Plain text' },
  };
  return (zh ? names.zh : names.en)[kind] || kind;
}
function makeData(zh) {
  const has = Boolean(lastText.trim());
  const kind = has ? detectKind(lastText) : 'empty';
  return {
    kind: has ? kindName(kind, zh) : (zh ? '未读取剪贴板' : 'No clipboard yet'),
    tone: has ? 'info' : 'warn',
    lengthText: has ? (zh ? `${lastText.length} 字符` : `${lastText.length} chars`) : '',
    preview: has
      ? lastText.slice(0, 320).replace(/\s+/g, ' ')
      : (zh ? '请复制文字后点输入框上方「剪贴板」；直接在本页打开时读不到剪贴板。' : 'Copy text, then tap Clipboard above the composer. This page alone cannot read the clipboard.'),
    resultText: lastResult || (zh ? '点上面的操作，结果会显示在这里，并自动复制到剪贴板。' : 'Pick an action. The result appears here and is copied to the clipboard.'),
  };
}
function clipOut(s, zh, toast) {
  const out = String(s).slice(0, 8000);
  lastResult = out.slice(0, 2000);
  return { copy: out, toast: toast || (zh ? '已复制到剪贴板' : 'Copied'), patch: { resultText: lastResult } };
}
function emitResult(out, zh) {
  lastResult = String(out).slice(0, 2000);
  return { copy: String(out).slice(0, 8000), toast: zh ? '已复制到剪贴板' : 'Copied', patch: { resultText: lastResult } };
}

export function apply(ctx) {
  ctx.inject(['dshGo'], (ctx) => {
    ctx.dshGo.on('clip-tools', (scope, event) => {
      const zh = !String(event?.locale || 'zh').startsWith('en');
      const text = String(scope?.clipboard || '');
      if (!text.trim()) return { toast: zh ? '剪贴板里没有文字' : 'The clipboard is empty' };
      lastText = text;
      lastResult = '';
      return { open: 'panel:clipboard' };
    });

    ctx.dshGo.panel('clipboard', {
      view: (scope, caps) => {
        const zh = !String(caps?.locale || 'zh').startsWith('en');
        return {
          type: 'stack',
          title: zh ? '剪贴板工具箱' : 'Clipboard Toolbox',
          children: [
            { type: 'metric', label: zh ? '识别类型' : 'Type', value: { $: 'data.kind' }, tone: { $: 'data.tone' }, caption: { $: 'data.lengthText' } },
            { type: 'text', text: { $: 'data.preview' }, tone: 'muted' },
            {
              type: 'actions',
              items: [
                { label: zh ? 'JSON 格式化' : 'Pretty JSON', action: 'json', icon: 'code' },
                { label: zh ? 'Base64 解码' : 'Decode Base64', action: 'b64dec', icon: 'download' },
                { label: zh ? 'Base64 编码' : 'Encode Base64', action: 'b64enc', icon: 'share' },
                { label: zh ? '时间戳转日期' : 'Timestamp → Date', action: 'time', icon: 'clock' },
              ],
            },
            {
              type: 'actions',
              items: [
                { label: zh ? '提取链接' : 'Extract URLs', action: 'links', icon: 'link' },
                { label: zh ? '复制原文' : 'Copy raw', action: 'copyraw', icon: 'copy' },
                { label: zh ? '清空' : 'Clear', action: 'clear', icon: 'remove' },
              ],
            },
            { type: 'text', text: { $: 'data.resultText' }, tone: 'muted' },
          ],
        };
      },
      data: (scope, emit, caps) => {
        const zh = !String(caps?.locale || 'zh').startsWith('en');
        emit(makeData(zh));
        return () => {};
      },
      actions: {
        json: (scope, event) => {
          const zh = !String(event?.locale || 'zh').startsWith('en');
          try { return emitResult(JSON.stringify(JSON.parse(lastText), null, 2), zh); }
          catch { return { toast: zh ? '这不是有效的 JSON' : 'Not valid JSON' }; }
        },
        b64dec: (scope, event) => {
          const zh = !String(event?.locale || 'zh').startsWith('en');
          try {
            const compact = lastText.replace(/\s+/g, '');
            const out = Buffer.from(compact, 'base64').toString('utf8');
            if (!out || out.includes('\uFFFD')) return { toast: zh ? 'Base64 解码失败' : 'Base64 decode failed' };
            return emitResult(out, zh);
          } catch { return { toast: zh ? 'Base64 解码失败' : 'Base64 decode failed' }; }
        },
        b64enc: (scope, event) => {
          const zh = !String(event?.locale || 'zh').startsWith('en');
          return emitResult(Buffer.from(lastText, 'utf8').toString('base64'), zh);
        },
        time: (scope, event) => {
          const zh = !String(event?.locale || 'zh').startsWith('en');
          const s = lastText.trim();
          const n = /^\d{10}$/.test(s) ? Number(s) * 1000 : (/^\d{13}$/.test(s) ? Number(s) : NaN);
          if (!Number.isFinite(n)) return { toast: zh ? '剪贴板不是 10/13 位时间戳' : 'Not a 10/13-digit timestamp' };
          return emitResult(new Date(n).toLocaleString('zh-CN', { hour12: false }), zh);
        },
        links: (scope, event) => {
          const zh = !String(event?.locale || 'zh').startsWith('en');
          const found = [...new Set(lastText.match(/https?:\/\/[^\s<>"'）】]+/gi) || [])];
          if (!found.length) return { toast: zh ? '没有找到链接' : 'No URL found' };
          return emitResult(found.join('\n'), zh, zh ? `找到 ${found.length} 个链接，已复制` : `Copied ${found.length} URL(s)`);
        },
        copyraw: (scope, event) => {
          const zh = !String(event?.locale || 'zh').startsWith('en');
          return clipOut(lastText, zh);
        },
        clear: (scope, event) => {
          const zh = !String(event?.locale || 'zh').startsWith('en');
          lastText = '';
          lastResult = '';
          return { toast: zh ? '已清空' : 'Cleared', patch: { kind: zh ? '未读取剪贴板' : 'No clipboard yet', tone: 'warn', lengthText: '', preview: '', resultText: '' } };
        },
      },
    });
  });
}
