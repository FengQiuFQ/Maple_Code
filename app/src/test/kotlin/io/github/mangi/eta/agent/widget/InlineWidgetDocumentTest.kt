package io.github.mangi.eta.agent.widget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineWidgetDocumentTest {
    private val code = InlineWidgetTest.SAMPLE.trim()

    @Test
    fun optionalMiuixStylesDoNotReplaceFreeformModelContentOrSetAPageHeight() {
        val custom = """<style>.custom{display:grid;grid-template-columns:1fr 2fr}</style><section class="custom"><canvas></canvas><div>Custom controls</div></section>"""
        val built = InlineWidgetDocument.build(custom, InlineWidgetTheme.fallback(true), InlineWidgetDocument.Mode.Display)
        assertTrue(built.html.contains(custom))
        listOf(".widget{", ".plot{", ".controls{", ".control-head", ".widget .seg>button").forEach {
            assertTrue("Optional style missing: $it", built.html.contains(it))
        }
        assertTrue(built.html.contains("fill:currentColor"))
        assertTrue(built.html.contains("Math.max(rect.height, root.scrollHeight)"))
        assertTrue(built.html.contains("JSON.stringify({height:h,width:w})"))
        assertTrue(built.html.contains("w !== lastWidth"))
        assertFalse(built.html.contains("#__maple_root{height:"))
    }

    @Test
    fun offlineCheckStartsAfterDomParsingWithoutWaitingForWindowLoadAndIsIdempotent() {
        val html = InlineWidgetDocument.build(code, InlineWidgetTheme.fallback(false), InlineWidgetDocument.Mode.Check).html
        assertTrue("DOMContentLoaded" in html)
        assertTrue("if (initialized) return" in html)
        assertTrue("call('onReady', 'checking')" in html)
        assertFalse("nativeAdd.call(window, 'load', start)" in html)
    }

    @Test
    fun documentIsSandboxedAndOffline() {
        val html = InlineWidgetDocument.build(code, InlineWidgetTheme.fallback(dark = false), InlineWidgetDocument.Mode.Display).html
        val csp = Regex("""Content-Security-Policy" content="([^"]+)"""").find(html)!!.groupValues[1]
        assertTrue(csp.startsWith("default-src 'none'"))
        assertTrue("connect-src 'none'" in csp)
        assertTrue("form-action 'none'" in csp)
        assertTrue("base-uri 'none'" in csp)
        assertFalse("http" in csp)
        assertTrue(html.contains("<div id=\"__maple_root\">\n$code\n</div>"))
        assertTrue(html.contains("window.MapleHost"))
        assertFalse(html.contains("__OFFSET__"))
        assertFalse(html.contains("__MODE__"))
        assertTrue(html.contains("MODE = 'display'"))
    }

    @Test
    fun codeStartLinePointsAtTheFirstLineOfWidgetCode() {
        listOf(InlineWidgetDocument.Mode.Display, InlineWidgetDocument.Mode.Check).forEach { mode ->
            val built = InlineWidgetDocument.build(code, InlineWidgetTheme.fallback(dark = true), mode)
            val lines = built.html.lines()
            assertEquals(code.lines().first(), lines[built.codeStartLine - 1])
            assertEquals(code.lines()[3], lines[built.codeStartLine + 2])
            assertTrue(built.html.contains("var OFFSET = ${built.codeStartLine}, MODE = '${mode.wire}'"))
        }
    }

    @Test
    fun themeExposesEveryDocumentedVariableInBothModes() {
        listOf(false, true).forEach { dark ->
            val html = InlineWidgetDocument.build(code, InlineWidgetTheme.fallback(dark), InlineWidgetDocument.Mode.Display).html
            assertTrue(html.contains("color-scheme:${if (dark) "dark" else "light"}"))
            (InlineWidgetTheme.TOKEN_NAMES + InlineWidgetTheme.PALETTE_NAMES).forEach { name ->
                assertTrue("--$name missing", html.contains("--$name:"))
            }
            InlineWidgetTheme.PALETTE_NAMES.forEach { name -> assertTrue(html.contains("--$name-soft:")) }
            listOf(".row{", ".seg{", ".panel{", ".stats{", ".stat{", ".label{", ".value{", ".muted{").forEach {
                assertTrue("$it missing", html.contains(it))
            }
        }
        // 工具说明里列出的每个变量都必须真实存在，避免模型写出不生效的颜色（滑轨色只供预置滑块使用）。
        val description = InlineWidgetToolCatalog.schema().getJSONObject("function")
            .getJSONObject("parameters").getJSONObject("properties").getJSONObject("widget_code").getString("description")
        (InlineWidgetTheme.TOKEN_NAMES - "track" + InlineWidgetTheme.PALETTE_NAMES).forEach { name ->
            assertTrue("--$name not documented", description.contains("--$name"))
        }
    }

    @Test
    fun themeValuesCannotBreakOutOfTheStyleBlock() {
        val hostile = InlineWidgetTheme(false, InlineWidgetTheme.base(false) + mapOf(
            "accent" to "red;}</style><script>alert(1)</script>",
            "Bad Name" to "#fff",
        ))
        val html = InlineWidgetDocument.build(code, hostile, InlineWidgetDocument.Mode.Display).html
        assertFalse(html.contains("alert(1)"))
        assertFalse(html.contains("--Bad Name"))
        assertEquals(1, Regex("</style>").findAll(html).count())
    }

    @Test
    fun themeKeyChangesWithColorsAndMode() {
        val light = InlineWidgetTheme.fallback(false)
        assertEquals(light.key, InlineWidgetTheme.fallback(false).key)
        assertFalse(light.key == InlineWidgetTheme.fallback(true).key)
        assertFalse(light.key == InlineWidgetTheme(false, InlineWidgetTheme.base(false, accent = "#FF0000")).key)
    }

    /**
     * 验收用：设置 MAPLE_WIDGET_PREVIEW_SRC（若干 .html 片段）与 MAPLE_WIDGET_PREVIEW_DIR 后，
     * 用真实宿主文档生成浅色 / 深色展示页和检查页，供桌面浏览器截图与自检。未设置时跳过。
     */
    @Test
    fun exportPreviewDocumentsWhenRequested() {
        val source = System.getenv("MAPLE_WIDGET_PREVIEW_SRC")?.let(::File) ?: return
        val output = System.getenv("MAPLE_WIDGET_PREVIEW_DIR")?.let(::File) ?: return
        output.mkdirs()
        source.listFiles { file -> file.extension == "html" }.orEmpty().forEach { file ->
            val fragment = InlineWidget.normalize(file.readText())
            listOf(false, true).forEach { dark ->
                val theme = InlineWidgetTheme.fallback(dark)
                val suffix = if (dark) "dark" else "light"
                File(output, "${file.nameWithoutExtension}.display.$suffix.html")
                    .writeText(InlineWidgetDocument.build(fragment, theme, InlineWidgetDocument.Mode.Display).html)
            }
            File(output, "${file.nameWithoutExtension}.check.html")
                .writeText(InlineWidgetDocument.build(fragment, InlineWidgetTheme.fallback(false), InlineWidgetDocument.Mode.Check).html)
        }
    }
}
