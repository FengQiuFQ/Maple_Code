package io.github.mangi.eta.agent.widget

/**
 * 交互图示的明暗主题变量。界面从 MIUIX 当前配色生成；运行检查和测试用 [fallback]。
 * 值都是 CSS 颜色字面量，注入前按白名单字符过滤，模型代码只能通过变量名读取。
 */
internal data class InlineWidgetTheme(
    val dark: Boolean,
    val tokens: Map<String, String>,
) {
    /** 同一配色生成同一份文档；用于缓存高度与判断是否需要重新加载。 */
    val key: String = buildString {
        append(if (dark) 'd' else 'l')
        tokens.toSortedMap().forEach { (name, value) -> append('|').append(name).append('=').append(value) }
    }

    companion object {
        val TOKEN_NAMES = listOf("text", "text-2", "text-3", "background", "surface", "border", "track", "accent", "on-accent", "accent-soft")
        val PALETTE_NAMES = listOf("blue", "teal", "green", "orange", "red", "purple", "pink", "gray")

        fun fallback(dark: Boolean): InlineWidgetTheme = InlineWidgetTheme(dark, base(dark))

        /** 中性层次用半透明叠加，落在任何卡片底色上都保持同样的对比度。 */
        fun base(dark: Boolean, accent: String = "#3482FF", text: String? = null, text2: String? = null, background: String? = null): Map<String, String> =
            linkedMapOf(
                "text" to (text ?: if (dark) "#F2F2F2" else "#1C1C1E"),
                "text-2" to (text2 ?: if (dark) "#A3A3A8" else "#6E6E73"),
                "text-3" to if (dark) "#FFFFFF5C" else "#0000005C",
                "background" to (background ?: if (dark) "#242426" else "#FFFFFF"),
                "surface" to if (dark) "#FFFFFF14" else "#0000000D",
                "border" to if (dark) "#FFFFFF24" else "#0000001F",
                "track" to if (dark) "#FFFFFF2E" else "#0000001A",
                "accent" to accent,
                "on-accent" to "#FFFFFF",
                "accent-soft" to accent.withAlpha(if (dark) "38" else "1F"),
            )

        private val LIGHT_PALETTE = linkedMapOf(
            "blue" to "#2F7CF6", "teal" to "#0F9F8A", "green" to "#2E9D52", "orange" to "#E07B0A",
            "red" to "#E5484D", "purple" to "#7C5CDB", "pink" to "#D6457F", "gray" to "#7A7F87",
        )
        private val DARK_PALETTE = linkedMapOf(
            "blue" to "#5B9BFF", "teal" to "#3CC4AE", "green" to "#4CC071", "orange" to "#F5A13A",
            "red" to "#FF6B6E", "purple" to "#A08BF0", "pink" to "#F07AA8", "gray" to "#9BA1AA",
        )

        fun palette(dark: Boolean): Map<String, String> = if (dark) DARK_PALETTE else LIGHT_PALETTE

        private fun String.withAlpha(alpha: String): String =
            if (length == 7 && startsWith("#")) this + alpha else this
    }
}

/**
 * 把模型给出的 HTML 片段包进宿主文档：CSP 限制、主题变量、预置控件样式和宿主脚本。
 *
 * 宿主脚本先于模型代码执行：记录脚本错误（行号换算到 widget_code）、上报内容高度与需要拖动的区域、
 * 提供 sendPrompt；检查模式下自动拨动所有控件，把结果通过 `MapleHost.onReport` 交给执行端。
 */
internal object InlineWidgetDocument {
    /** `.invalid` 仅作为文档与媒体槽的内部来源。 */
    const val BASE_URL = "https://widget.maple.invalid/"
    const val BRIDGE_NAME = "MapleHost"

    enum class Mode(val wire: String) { Display("display"), Check("check") }

    data class Built(val html: String, val codeStartLine: Int, val links: Map<String, InlineWidgetMedia.Link>)

    private fun csp(media: Boolean): String {
        val images = if (media) " ${BASE_URL}image/" else ""
        val videos = if (media) " ${BASE_URL}video/" else ""
        return "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "img-src data: blob:$images; font-src data:; media-src data: blob:$videos; connect-src 'none'; " +
            "worker-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'"
    }

    private val safeColor = Regex("^[#A-Za-z0-9(),.%\\s-]{1,48}$")

    fun build(code: String, theme: InlineWidgetTheme, mode: Mode): Built {
        val media = InlineWidgetMedia.prepare(code, preview = mode == Mode.Check)
        val links = media?.links.orEmpty()
        val head = buildString {
            append("<!DOCTYPE html>\n<html lang=\"und\" data-theme=\"").append(if (theme.dark) "dark" else "light").append("\">\n<head>\n")
            append("<meta charset=\"utf-8\">\n")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no\">\n")
            append("<meta name=\"referrer\" content=\"no-referrer\">\n")
            append("<meta http-equiv=\"x-dns-prefetch-control\" content=\"off\">\n")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"").append(csp(links.isNotEmpty())).append("\">\n")
            append("<style>\n").append(themeCss(theme)).append('\n').append(BASE_CSS).append("\n</style>\n")
            append("<script>\n").append(BOOTSTRAP.replace("__MODE__", mode.wire)).append("\n</script>\n")
            append("</head>\n<body>\n<div id=\"__maple_root\">\n")
        }
        val codeStartLine = head.count { it == '\n' } + 1
        val html = buildString(head.length + code.length + 128) {
            append(head.replace("__OFFSET__", codeStartLine.toString()))
            append(media?.html ?: code)
            append("\n</div>\n<script>window.__maple&&window.__maple.ready()</script>\n</body>\n</html>\n")
        }
        return Built(html, codeStartLine, links)
    }

    private fun themeCss(theme: InlineWidgetTheme): String = buildString {
        append(":root{color-scheme:").append(if (theme.dark) "dark" else "light").append(';')
        (theme.tokens + InlineWidgetTheme.palette(theme.dark)).forEach { (name, value) ->
            if (!name.matches(Regex("^[a-z0-9-]{1,24}$")) || !safeColor.matches(value)) return@forEach
            append("--").append(name).append(':').append(value).append(';')
        }
        InlineWidgetTheme.palette(theme.dark).forEach { (name, value) ->
            append("--").append(name).append("-soft:").append(value).append(if (theme.dark) "33" else "1F").append(';')
        }
        append("--font:system-ui,-apple-system,\"MiSans\",\"Roboto\",\"Noto Sans CJK SC\",\"Noto Sans\",sans-serif;")
        append("--mono:ui-monospace,\"Roboto Mono\",\"Droid Sans Mono\",monospace;")
        append('}')
    }

    private val BASE_CSS = """
html,body{margin:0;padding:0;background:transparent}
body{color:var(--text);font:15px/1.5 var(--font);-webkit-text-size-adjust:100%;-webkit-tap-highlight-color:transparent;-webkit-user-select:none;user-select:none;-webkit-touch-callout:none;overflow-wrap:break-word}
*,*::before,*::after{box-sizing:border-box}
#__maple_root{display:flow-root;min-height:1px;touch-action:manipulation}
:where(svg:not([fill])){fill:currentColor}
:where(svg,canvas,img,video){max-width:100%}
:where(img,video){display:block;height:auto;border-radius:12px;background:var(--surface)}
:where(video){width:100%;aspect-ratio:16/9;object-fit:contain}
:where(canvas){display:block}
:where(p){margin:0 0 8px}
:where(button,select,input,textarea){font:inherit;color:inherit}
:where(button){-webkit-appearance:none;appearance:none;background:var(--surface);color:var(--text);border:0;border-radius:12px;min-height:38px;padding:0 14px;font-size:14px;font-weight:500;line-height:1.2;cursor:pointer;touch-action:manipulation;transition:transform .18s cubic-bezier(.2,0,0,1),background-color .18s,color .18s}
:where(button):active{transform:scale(.96)}
:where(button.on,button.active,button[aria-pressed="true"]){background:var(--accent-soft);color:var(--accent)}
:where(button.primary){background:var(--accent);color:var(--on-accent)}
:where(button:disabled){opacity:.4}
:where(select,input[type=number],input[type=text]){-webkit-appearance:none;appearance:none;background:var(--surface);border:0;border-radius:10px;min-height:38px;padding:0 10px;font-size:14px;color:var(--text);outline:none}
:where(input[type=checkbox],input[type=radio]){accent-color:var(--accent);width:18px;height:18px;margin:0 6px 0 0;vertical-align:middle}
:where(input[type=range]){-webkit-appearance:none;appearance:none;display:block;width:100%;height:30px;margin:4px 0;padding:0;background:transparent;outline:none;touch-action:none}
input[type=range]::-webkit-slider-runnable-track{height:6px;border-radius:3px;background:linear-gradient(to right,var(--accent) 0,var(--accent) var(--fill,50%),var(--track) var(--fill,50%),var(--track) 100%)}
input[type=range]::-webkit-slider-thumb{-webkit-appearance:none;appearance:none;width:22px;height:22px;margin-top:-8px;border:0;border-radius:50%;background:#fff;box-shadow:0 1px 4px rgba(0,0,0,.3),0 0 0 .5px rgba(0,0,0,.1);transition:transform .18s cubic-bezier(.2,0,0,1)}
input[type=range]:active::-webkit-slider-thumb{transform:scale(1.12)}
input[type=range]:disabled{opacity:.4}
.row{display:flex;flex-wrap:wrap;align-items:center;gap:8px}
.seg{display:flex;gap:8px}
.seg>*{flex:1 1 0;min-width:0}
.panel{background:var(--surface);border-radius:14px;padding:12px}
.stats{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:8px}
.stat{background:var(--surface);border-radius:12px;padding:10px 12px;min-width:0}
.label{font-size:12px;line-height:1.35;color:var(--text-2)}
.value{font-size:19px;font-weight:600;line-height:1.3;font-variant-numeric:tabular-nums}
.muted{font-size:13px;color:var(--text-2)}
.widget{display:grid;gap:12px;min-width:0}
.widget-header,.control-head{display:flex;align-items:baseline;justify-content:space-between;gap:12px;min-width:0}
.widget-title{font-size:15px;line-height:1.35;font-weight:600;color:var(--text)}
.plot{display:grid;place-items:center;min-width:0;border-radius:14px;background:var(--surface);padding:8px}
.plot>svg{display:block;width:100%;height:auto;max-height:280px}
.controls{display:grid;gap:8px}
.control{display:block;min-width:0;font-size:13px;color:var(--text-2)}
.control-head>output{color:var(--text);font-variant-numeric:tabular-nums;white-space:nowrap}
.ticks{display:flex;justify-content:space-between;font-size:11px;color:var(--text-2);font-variant-numeric:tabular-nums}
.widget .seg>button{min-height:40px;padding:0 8px}
.widget .value{display:block;font-size:21px;overflow-wrap:anywhere}
    """.trimIndent()

    private val BOOTSTRAP = """
(function () {
  'use strict';
  var OFFSET = __OFFSET__, MODE = '__MODE__';
  var host = window.$BRIDGE_NAME || null;
  // Keep the native callbacks in this closure, not on the widget's public API.
  try { Object.defineProperty(window, '$BRIDGE_NAME', { value: undefined, configurable: false }); } catch (e) {}
  var root = null, errors = [], warnings = [], phase = 'load', prompts = 0, dragTargets = [];
  function call(name, value) { try { if (host && typeof host[name] === 'function') host[name](value); } catch (e) {} }
  function lineOf(n) { return typeof n === 'number' && n >= OFFSET ? n - OFFSET + 1 : 0; }
  function add(list, entry, max) {
    for (var i = 0; i < list.length; i++) if (list[i].message === entry.message && list[i].line === entry.line) return false;
    if (list.length >= max) return false;
    list.push(entry);
    return true;
  }
  function fail(message, line) {
    var entry = { message: String(message || 'Script error').slice(0, 500), line: lineOf(line), phase: phase };
    if (add(errors, entry, 8) && MODE === 'display') call('onError', JSON.stringify(entry));
  }
  function warn(message) { add(warnings, { message: String(message).slice(0, 300), line: 0, phase: phase }, 8); }
  window.addEventListener('error', function (e) {
    var t = e && e.target;
    if (t && t !== window && t.nodeType === 1) {
      if (MODE === 'check' && t.hasAttribute('data-maple-preview')) return;
      if (MODE === 'display' && /^(IMG|VIDEO|SOURCE|image)$/.test(t.tagName)) {
        if (t.tagName === 'SOURCE' && t.nextElementSibling && t.nextElementSibling.tagName === 'SOURCE') return;
        call('onMediaError', t.tagName === 'IMG' || t.tagName === 'image' ? 'image' : 'video');
      } else warn('Resource failed to load: <' + String(t.tagName).toLowerCase() + '>');
      return;
    }
    var err = e && e.error;
    fail(err && err.name ? err.name + ': ' + err.message : (e && e.message) || 'Script error', e && e.lineno);
  }, true);
  window.addEventListener('unhandledrejection', function (e) {
    var r = e && e.reason;
    fail('Unhandled promise rejection: ' + (r && r.message ? r.message : String(r)), 0);
  });
  document.addEventListener('securitypolicyviolation', function (e) {
    fail('Blocked by the sandbox (' + e.effectiveDirective + '). Use inline code and declared HTTPS media tags only.', e.lineNumber);
  });
  var consoleError = console.error;
  console.error = function () {
    try { warn('console.error: ' + Array.prototype.map.call(arguments, function (a) { return a && a.message ? a.message : String(a); }).join(' ')); } catch (x) {}
    return consoleError.apply(console, arguments);
  };
  function unsupported(name, value) { return function () { warn(name + '() is not available in the widget'); return value; }; }
  window.alert = unsupported('alert');
  window.confirm = unsupported('confirm', false);
  window.prompt = unsupported('prompt', null);
  window.open = unsupported('window.open', null);
  window.print = unsupported('print');
  window.sendPrompt = function (text) {
    var value = String(text == null ? '' : text).trim();
    if (!value) return;
    if (MODE === 'check') { prompts++; return; }
    var e = window.event;
    if (!e || !e.isTrusted || e.type !== 'click' || !e.target.closest('button,[role=button],input[type=button]')) return;
    call('sendPrompt', value.slice(0, 2000));
  };
  if (MODE === 'check') {
    window.requestAnimationFrame = function (cb) { return setTimeout(function () { cb(performance.now()); }, 16); };
    window.cancelAnimationFrame = function (id) { clearTimeout(id); };
  }
  var DRAG = { pointerdown: 1, pointermove: 1, touchstart: 1, touchmove: 1, mousedown: 1 };
  var nativeAdd = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (type, listener, options) {
    if (DRAG[type] === 1 && this && this.nodeType === 1 && dragTargets.length < 256 && dragTargets.indexOf(this) < 0) dragTargets.push(this);
    return nativeAdd.call(this, type, listener, options);
  };
  function paint(input) {
    if (!input || input.type !== 'range' || !input.style) return;
    var min = parseFloat(input.min), max = parseFloat(input.max), value = parseFloat(input.value);
    if (isNaN(min)) min = 0;
    if (isNaN(max)) max = 100;
    var pct = max > min && !isNaN(value) ? (value - min) / (max - min) * 100 : 0;
    input.style.setProperty('--fill', Math.max(0, Math.min(100, pct)) + '%');
  }
  ['value', 'valueAsNumber'].forEach(function (key) {
    var d = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, key);
    if (!d || !d.set || !d.configurable) return;
    Object.defineProperty(HTMLInputElement.prototype, key, {
      configurable: true, enumerable: d.enumerable, get: d.get,
      set: function (v) { d.set.call(this, v); paint(this); }
    });
  });
  nativeAdd.call(document, 'input', function (e) { paint(e.target); }, true);
  nativeAdd.call(document, 'change', function (e) { paint(e.target); }, true);
  function paintAll() { if (root) Array.prototype.forEach.call(root.querySelectorAll('input[type=range]'), paint); }
  function regions() {
    var nodes = Array.prototype.slice.call(root.querySelectorAll('input[type=range],video[controls],[data-drag],[draggable=true],[onpointerdown],[ontouchstart],[onmousedown]'));
    var all = root.getElementsByTagName('*');
    for (var i = 0; i < all.length && i < 4000; i++) {
      var el = all[i];
      if (el.onpointerdown || el.ontouchstart || el.onmousedown || (el.style && el.style.touchAction === 'none')) nodes.push(el);
    }
    nodes = nodes.concat(dragTargets);
    var out = [], seen = [];
    for (var j = 0; j < nodes.length && out.length < 48; j++) {
      var n = nodes[j];
      if (!n || seen.indexOf(n) >= 0 || n === root || n === document.body || n === document.documentElement || !root.contains(n)) continue;
      seen.push(n);
      var b = n.getBoundingClientRect();
      if (b.width < 1 || b.height < 1) continue;
      out.push([Math.floor(b.left), Math.floor(b.top), Math.ceil(b.right), Math.ceil(b.bottom)]);
    }
    return JSON.stringify(out);
  }
  var lastHeight = -1, lastWidth = -1, lastRegions = '', pending = false;
  function contentHeight() {
    var rect = root.getBoundingClientRect(), body = getComputedStyle(document.body);
    return Math.ceil(Math.max(0, rect.top) + Math.max(rect.height, root.scrollHeight) +
      (parseFloat(body.paddingBottom) || 0) + (parseFloat(body.marginBottom) || 0));
  }
  function measure() {
    pending = false;
    if (!root) return;
    var h = contentHeight(), w = innerWidth;
    if (h !== lastHeight || w !== lastWidth) { lastHeight = h; lastWidth = w; call('onSize', JSON.stringify({height:h,width:w})); }
    var r = regions();
    if (r !== lastRegions) { lastRegions = r; call('onRegions', r); }
  }
  function schedule() { if (!pending) { pending = true; setTimeout(measure, 32); } }
  function q(selector) { return Array.prototype.slice.call(root.querySelectorAll(selector)); }
  function fire(el, type) { el.dispatchEvent(new Event(type, { bubbles: true })); }
  function name(el) {
    var text = el.id ? '#' + el.id : (el.getAttribute('aria-label') || el.name || (el.textContent || '').trim().slice(0, 24));
    return text ? '"' + text + '"' : el.tagName.toLowerCase();
  }
  // 坏值扫描：可见文字里的 NaN／undefined／Infinity，以及 SVG 几何属性里的非数。
  // 首屏就有的文字只算提醒（可能是讲解内容本身）；操作后新出现的、或几何属性里的，都是计算错误。
  var BAD = /(^|[^A-Za-z])(NaN|undefined|Infinity)([^A-Za-z]|${'$'})/;
  var GEOMETRY = ['d', 'points', 'x', 'y', 'x1', 'y1', 'x2', 'y2', 'cx', 'cy', 'r', 'rx', 'ry', 'width', 'height', 'viewBox', 'transform', 'offset'];
  function badValues() {
    var found = {}, count = 0, node;
    var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
    while ((node = walker.nextNode()) && count++ < 3000) {
      var parent = node.parentNode;
      if (!parent || /^(script|style|noscript|template)${'$'}/i.test(parent.nodeName)) continue;
      var m = BAD.exec(node.nodeValue || '');
      if (m && parent.getClientRects && parent.getClientRects().length) {
        var readout = parent.closest('output,.value,[aria-live],svg text');
        found[(readout ? 'readout:' : 'text:') + m[2]] = 'Visible text shows "' + m[2] + '"';
      }
    }
    var shapes = root.querySelectorAll('svg,svg *');
    for (var i = 0; i < shapes.length && i < 1500; i++) {
      for (var j = 0; j < GEOMETRY.length; j++) {
        var value = shapes[i].getAttribute(GEOMETRY[j]);
        var hit = value && /(NaN|undefined|Infinity)/.exec(value);
        if (hit) {
          var label = '<' + shapes[i].nodeName.toLowerCase() + (shapes[i].id ? ' id="' + shapes[i].id + '"' : '') + '>';
          found['svg:' + label + GEOMETRY[j]] = 'SVG ' + label + ' attribute ' + GEOMETRY[j] + ' contains "' + hit[1] + '"';
        }
      }
    }
    return found;
  }
  var baseline = null, reported = {};
  function scan() {
    var found = badValues();
    if (baseline === null) {
      baseline = found;
      for (var k in found) if (k.indexOf('text:') === 0) { warn(found[k] + ' on first render'); reported[k] = true; }
    }
    for (var key in found) {
      if (reported[key]) continue;
      reported[key] = true;
      fail(found[key] + (key.indexOf('svg:') === 0 && phase === 'render' ? ' on first render' : ''), 0);
    }
  }
  function selfTest() {
    var steps = [];
    try { scan(); } catch (e) {}
    var ranges = q('input[type=range]'), selects = q('select'), toggles = q('input[type=checkbox],input[type=radio]');
    var numbers = q('input[type=number]'), buttons = q('button,input[type=button],[role=button]');
    ranges.slice(0, 12).forEach(function (r) {
      var original = r.value;
      [r.min || '0', r.max || '100', original].forEach(function (v) {
        steps.push(function () { phase = 'moving slider ' + name(r) + ' to ' + v; r.value = v; fire(r, 'input'); fire(r, 'change'); });
      });
    });
    selects.slice(0, 6).forEach(function (s) {
      var original = s.selectedIndex;
      for (var i = 0; i < Math.min(s.options.length, 6); i++) (function (i) {
        steps.push(function () { phase = 'choosing option ' + (i + 1) + ' of select ' + name(s); s.selectedIndex = i; fire(s, 'input'); fire(s, 'change'); });
      })(i);
      steps.push(function () { s.selectedIndex = original; fire(s, 'change'); });
    });
    numbers.slice(0, 6).forEach(function (n) {
      var original = n.value;
      [n.min, n.max, original].forEach(function (v) {
        if (v === '' || v == null) return;
        steps.push(function () { phase = 'typing ' + v + ' into ' + name(n); n.value = v; fire(n, 'input'); fire(n, 'change'); });
      });
    });
    toggles.slice(0, 12).forEach(function (t) { steps.push(function () { phase = 'toggling ' + name(t); t.click(); }); });
    buttons.slice(0, 16).forEach(function (b) { steps.push(function () { phase = 'tapping button ' + name(b); if (!b.disabled) b.click(); }); });
    var index = 0, started = Date.now();
    (function next() {
      if (index > 0) { try { scan(); } catch (e) {} }
      if (index < steps.length && Date.now() - started > 4500) {
        warn('Self-test stopped after ' + index + ' of ' + steps.length + ' steps to stay within the time limit');
        index = steps.length;
      }
      if (index < steps.length) {
        try { steps[index++](); } catch (e) { fail((e && e.name ? e.name + ': ' + e.message : String(e)), 0); }
        setTimeout(next, 32);
      } else setTimeout(function () {
        try { scan(); } catch (e) {}
        report(ranges, selects, toggles, numbers, buttons);
      }, 400);
    })();
  }
  function report(ranges, selects, toggles, numbers, buttons) {
    phase = 'final check';
    var rect = root.getBoundingClientRect();
    if (root.scrollWidth > root.clientWidth + 2) warn('Content is ' + root.scrollWidth + 'px wide but the card is ' + root.clientWidth + 'px; the right side is cut off');
    var all = root.getElementsByTagName('*'), fixed = false;
    for (var i = 0; i < all.length && i < 1500 && !fixed; i++) if (getComputedStyle(all[i]).position === 'fixed') fixed = true;
    if (fixed) warn('position:fixed is not supported inside the card; use normal document flow');
    if (rect.height < 8 || rect.width < 8) {
      add(errors, { message: 'The widget rendered nothing visible (height ' + Math.round(rect.height) + 'px)', line: 0, phase: 'render' }, 9);
    }
    call('onReport', JSON.stringify({
      errors: errors, warnings: warnings, height: contentHeight(), width: Math.ceil(rect.width), prompts: prompts,
      controls: { sliders: ranges.length, buttons: buttons.length, selects: selects.length, toggles: toggles.length, numbers: numbers.length,
        svgs: q('svg').length, canvases: q('canvas').length, images: q('img').length, videos: q('video').length }
    }));
  }
  var initialized = false;
  window.__maple = {
    ready: function () {
      if (initialized) return;
      root = document.getElementById('__maple_root');
      if (!root) return;
      initialized = true;
      phase = 'run';
      q('video').forEach(function (v) {
        v.controls = true;
        v.playsInline = true;
        v.autoplay = false;
      });
      paintAll();
      if (typeof ResizeObserver === 'function') new ResizeObserver(schedule).observe(root);
      if (typeof MutationObserver === 'function') new MutationObserver(function () { paintAll(); schedule(); }).observe(root, { childList: true, subtree: true });
      nativeAdd.call(window, 'resize', schedule);
      nativeAdd.call(window, 'scroll', schedule, { passive: true });
      nativeAdd.call(document, 'pointerup', schedule, true);
      nativeAdd.call(document, 'touchend', schedule, true);
      schedule();
      setTimeout(schedule, 300);
      if (MODE === 'check') {
        var start = function () { phase = 'render'; call('onReady', 'checking'); setTimeout(selfTest, 100); };
        if (document.readyState !== 'loading') start();
        else nativeAdd.call(document, 'DOMContentLoaded', start, { once: true });
      } else {
        nativeAdd.call(window, 'load', function () { phase = 'interaction'; schedule(); });
        call('onReady', '');
      }
    }
  };
  if (MODE === 'check') call('onReady', 'script');
})();
    """.trimIndent()
}
