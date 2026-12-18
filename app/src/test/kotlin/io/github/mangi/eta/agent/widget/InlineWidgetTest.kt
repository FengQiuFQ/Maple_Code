package io.github.mangi.eta.agent.widget

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineWidgetTest {
    private fun args(title: String = "曲柄滑槽机构", code: String = SAMPLE) =
        JSONObject().put("title", title).put("widget_code", code).toString()

    @Test
    fun validArgumentsKeepCodeAndCollapseTitleWhitespace() {
        val parsed = InlineWidget.parse(args(title = "  曲柄  滑槽\n机构 ")) as InlineWidget.Parsed.Valid
        assertEquals("曲柄 滑槽 机构", parsed.spec.title)
        assertEquals(SAMPLE.trim(), parsed.spec.code)
    }

    @Test
    fun fullDocumentsAreUnwrappedButKeepStylesMarkupAndScripts() {
        val wrapped = """
            <!DOCTYPE html>
            <html lang="zh"><head><meta charset="utf-8"><title>x</title><style>.a{color:var(--text)}</style></head>
            <body><div class="a">φ</div><script>document.querySelector('.a').textContent='ok'</script></body></html>
        """.trimIndent()
        val code = (InlineWidget.parse(args(code = wrapped)) as InlineWidget.Parsed.Valid).spec.code
        assertFalse(code.contains("<html", ignoreCase = true))
        assertFalse(code.contains("<body", ignoreCase = true))
        assertFalse(code.contains("<head", ignoreCase = true))
        assertFalse(code.contains("<meta", ignoreCase = true))
        assertFalse(code.contains("<title", ignoreCase = true))
        assertTrue(code.contains("<style>.a{color:var(--text)}</style>"))
        assertTrue(code.contains("<script>document.querySelector('.a').textContent='ok'</script>"))
    }

    @Test
    fun missingOrOversizedArgumentsAreRejectedWithSpecificCodes() {
        assertEquals("INVALID_ARGUMENTS", (InlineWidget.parse("not json") as InlineWidget.Parsed.Invalid).code)
        assertEquals("INVALID_TITLE", (InlineWidget.parse(args(title = " ")) as InlineWidget.Parsed.Invalid).code)
        assertEquals("INVALID_TITLE", (InlineWidget.parse(args(title = "x".repeat(81))) as InlineWidget.Parsed.Invalid).code)
        assertEquals("EMPTY_WIDGET", (InlineWidget.parse(args(code = "  ")) as InlineWidget.Parsed.Invalid).code)
        assertEquals("EMPTY_WIDGET", (InlineWidget.parse(args(code = "<html><body></body></html>")) as InlineWidget.Parsed.Invalid).code)
        val tooLarge = InlineWidget.parse(args(code = "<div>" + "x".repeat(InlineWidget.MAX_CODE_CHARS) + "</div>"))
        assertEquals("WIDGET_TOO_LARGE", (tooLarge as InlineWidget.Parsed.Invalid).code)
    }

    @Test
    fun externalResourcesAndFramesAreRejectedBeforeRendering() {
        listOf(
            "<script src=\"https://cdn.jsdelivr.net/npm/chart.js\"></script>",
            "<script src='//unpkg.com/d3'></script>",
            "<img src=http://example.com/a.png>",
            "<img src='//example.com/a.png'>",
            "<img srcset='https://example.com/a.png 1x'>",
            "<img src='https://example.com/a.png' onload=\"this.src='https://example.com/b.png'\">",
            "<audio src='https://example.com/music.mp3'></audio>",
            "<video src='file:///sdcard/a.mp4'></video>",
            "<video poster='https://example.com/a.png' src='https://localhost/movie.mp4'></video>",
            "<img src='https://127.0.0.1/a.png'>",
            "<img src='https://user:password@example.com/a.png'>",
            "<img src='https://example.com/a.png'>".repeat(InlineWidgetMedia.MAX_LINKS + 1),
            "<link rel=\"stylesheet\" href=\"https://fonts.googleapis.com/css\">",
            "<style>@import 'x.css';</style>",
            "<div style=\"background:url(https://example.com/bg.png)\"></div>",
            "<iframe srcdoc=\"<p>x</p>\"></iframe>",
            "<object data=\"x\"></object>",
            "<base href=\"/\">",
            "<script>const img = new Image(); img.src = 'https://example.com/a.png'</script>",
        ).forEach { code ->
            val parsed = InlineWidget.parse(args(code = code))
            assertTrue(code, parsed is InlineWidget.Parsed.Invalid)
            assertEquals(code, "EXTERNAL_RESOURCE_BLOCKED", (parsed as InlineWidget.Parsed.Invalid).code)
        }
    }

    @Test
    fun rejectNonStringToolArgumentsInsteadOfRenderingJsonOrNull() {
        listOf("null", "true", "42", "{}", "[]").forEach { value ->
            assertTrue(InlineWidget.parse("""{"title":$value,"widget_code":"<p>A</p>"}""") is InlineWidget.Parsed.Invalid)
            assertTrue(InlineWidget.parse("""{"title":"A","widget_code":$value}""") is InlineWidget.Parsed.Invalid)
        }
    }

    @Test
    fun svgNamespacesLocalReferencesAndDataUrisAreAllowed() {
        listOf(
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 10 10\"><use href=\"#a\"/></svg>",
            "<script>const c = document.createElementNS('http://www.w3.org/2000/svg', 'circle');</script>",
            "<img src=\"data:image/png;base64,iVBORw0KGgo=\">",
            "<svg><path fill=\"url(#grad)\" d=\"M0 0\"/></svg>",
            "<a href=\"#detail\">detail</a>",
        ).forEach { code ->
            assertTrue(code, InlineWidget.parse(args(code = code)) is InlineWidget.Parsed.Valid)
        }
    }

    @Test
    fun snapshotRoundTripsAndRejectsForeignCommands() {
        val snapshot = InlineWidgetSnapshot.initial(args())!!
        assertEquals("曲柄滑槽机构", snapshot.title)
        assertEquals(snapshot, InlineWidgetSnapshot.decode(snapshot.encode()))
        assertNull(InlineWidgetSnapshot.decode(null))
        assertNull(InlineWidgetSnapshot.decode("ls -la"))
        assertNull(InlineWidgetSnapshot.decode("{\"kind\":\"user_question\",\"v\":1,\"code\":\"x\"}"))
        assertNull(InlineWidgetSnapshot.decode("{\"kind\":\"inline_widget\",\"v\":2,\"title\":\"t\",\"code\":\"x\"}"))
        assertNull(InlineWidgetSnapshot.decode("{\"kind\":\"inline_widget\",\"v\":1,\"title\":\"t\",\"code\":\" \"}"))
        assertNull(InlineWidgetSnapshot.initial(args(code = "<script src=\"https://x.y/z.js\"></script>")))
    }

    companion object {
        val SAMPLE = """
            <svg viewBox="0 0 320 180" style="width:100%;height:auto"><circle id="p" cx="160" cy="90" r="6" fill="var(--accent)"/></svg>
            <input type="range" id="phi" min="0" max="360" value="30">
            <script>
            const phi = document.getElementById('phi');
            phi.addEventListener('input', () => {
              const a = phi.value * Math.PI / 180;
              document.getElementById('p').setAttribute('cx', (160 + 60 * Math.cos(a)).toFixed(1));
            });
            </script>
        """.trimIndent() + "\n"
    }
}
