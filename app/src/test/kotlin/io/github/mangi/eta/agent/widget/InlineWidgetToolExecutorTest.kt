package io.github.mangi.eta.agent.widget

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineWidgetToolExecutorTest {
    private fun call(code: String = InlineWidgetTest.SAMPLE) = AgentModelClient.ToolCall(
        id = "call-1",
        name = InlineWidget.TOOL_NAME,
        argumentsJson = JSONObject().put("title", "曲柄滑槽机构").put("widget_code", code).toString(),
    )

    private fun run(check: InlineWidgetCheck, code: String = InlineWidgetTest.SAMPLE): Pair<JSONObject, List<String>> {
        val verified = mutableListOf<String>()
        val result = InlineWidgetToolExecutor(verifier = { widgetCode, _ -> verified += widgetCode; check }).execute(call(code))
        assertEquals("工具结果不回传代码，也不改写界面快照", null, result.command)
        return JSONObject(result.content) to verified
    }

    @Test
    fun coldStartupDoesNotConsumeTheInteractionCheckBudget() {
        val progress = InlineWidgetCheckProgress(1_000)
        assertEquals("WebView startup", progress.stage)
        assertEquals(1_000L, progress.remainingMillis(15_000))
        progress.ready("script", 15_000)
        assertEquals(7_000L, progress.remainingMillis(16_000))
        progress.ready("checking", 18_000)
        assertEquals("interaction check", progress.stage)
        assertEquals(8_000L, progress.remainingMillis(18_000))
        progress.ready("checking", 25_000)
        assertEquals(1_000L, progress.remainingMillis(25_000))
        assertEquals(0L, progress.remainingMillis(26_000))
    }

    @Test
    fun runtimeTimeoutDoesNotTellTheModelToChangeItsFormulasOrStyles() {
        val (json, _) = run(InlineWidgetCheck(InlineWidgetCheck.Status.UNVERIFIED,
            detail = "WebView check timed out during document initialization; no script error was established"))
        assertEquals("WIDGET_UNVERIFIED", json.getString("code"))
        assertFalse(json.has("errors"))
        assertTrue(json.getString("next").contains("Do not remove styles or change calculations"))
    }

    @Test
    fun passedCheckShowsTheWidgetAndTellsTheModelToContinueInText() {
        val controls = JSONObject().put("sliders", 1).put("buttons", 3)
        val (json, verified) = run(InlineWidgetCheck(InlineWidgetCheck.Status.PASSED, heightCssPx = 412, controls = controls))
        assertEquals(listOf(InlineWidgetTest.SAMPLE.trim()), verified)
        assertTrue(json.getBoolean("ok"))
        assertEquals("WIDGET_SHOWN", json.getString("code"))
        assertTrue(json.getBoolean("checked"))
        assertEquals(412, json.getInt("height_px"))
        assertEquals(1, json.getJSONObject("controls").getInt("sliders"))
        assertFalse(json.has("warnings"))
        assertTrue(json.getString("next").contains("Do not repeat the widget code"))
        assertFalse(json.toString().contains("addEventListener"))
    }

    @Test
    fun failedCheckReturnsLineNumberedErrorsAndAsksForACompleteFix() {
        val (json, _) = run(InlineWidgetCheck(
            InlineWidgetCheck.Status.FAILED,
            errors = listOf(InlineWidgetIssue("ReferenceError: omega is not defined", line = 7, phase = "moving slider \"#phi\" to 360")),
            warnings = listOf(InlineWidgetIssue("Visible text shows \"NaN\" after the controls were used")),
        ))
        assertFalse(json.getBoolean("ok"))
        assertEquals("WIDGET_SCRIPT_ERROR", json.getString("code"))
        val error = json.getJSONArray("errors").getJSONObject(0)
        assertEquals(7, error.getInt("line"))
        assertEquals("moving slider \"#phi\" to 360", error.getString("when"))
        assertTrue(json.getString("message").contains("ReferenceError: omega is not defined (line 7)"))
        assertEquals(1, json.getJSONArray("warnings").length())
        assertTrue(json.getString("next").contains("call show_widget again"))
    }

    @Test
    fun warningsDoNotInviteDuplicateCards() {
        val (json, _) = run(InlineWidgetCheck(
            InlineWidgetCheck.Status.PASSED,
            warnings = listOf(InlineWidgetIssue("Content is 520px wide but the card is 345px; the right side is cut off")),
        ))
        assertTrue(json.getBoolean("ok"))
        assertEquals(1, json.getJSONArray("warnings").length())
        assertTrue(json.getString("next").contains("or submit another copy"))
    }

    @Test
    fun unavailableOrInterruptedChecksDoNotAnnounceSuccess() {
        val (json, _) = run(InlineWidgetCheck(InlineWidgetCheck.Status.UNVERIFIED, detail = "WebView is unavailable on this device"))
        assertFalse(json.getBoolean("ok"))
        assertEquals("WIDGET_UNVERIFIED", json.getString("code"))
        assertTrue(json.getString("next").contains("Do not retry"))
        assertFalse(json.getBoolean("checked"))
        assertEquals("WebView is unavailable on this device", json.getString("check_skipped"))

        val crashed = InlineWidgetToolExecutor(verifier = { _, _ -> error("boom") }).execute(call())
        assertFalse(JSONObject(crashed.content).getBoolean("ok"))
        assertFalse(JSONObject(crashed.content).getBoolean("checked"))
        val cancelled = InlineWidgetToolExecutor(verifier = { _, _ -> error("not reached") }, cancelled = { true }).execute(call())
        assertEquals("cancelled", JSONObject(cancelled.content).getString("check_skipped"))
    }

    @Test
    fun offlineVerificationDoesNotClaimThatMediaLoadedOrEchoItsAddress() {
        val (json, _) = run(InlineWidgetCheck(InlineWidgetCheck.Status.PASSED),
            "<img src='https://example.com/photo.jpg'><video src='https://example.com/demo.mp4'></video>")
        assertTrue(json.getBoolean("ok"))
        assertTrue(json.getBoolean("checked"))
        assertEquals(2, json.getJSONObject("external_media").getInt("count"))
        assertFalse(json.getJSONObject("external_media").getBoolean("checked"))
        assertFalse(json.toString().contains("example.com"))
    }

    @Test
    fun invalidArgumentsNeverReachTheSandbox() {
        val (json, verified) = run(
            InlineWidgetCheck(InlineWidgetCheck.Status.PASSED),
            code = "<script src=\"https://cdn.jsdelivr.net/npm/chart.js\"></script><canvas></canvas>",
        )
        assertTrue(verified.isEmpty())
        assertFalse(json.getBoolean("ok"))
        assertEquals("EXTERNAL_RESOURCE_BLOCKED", json.getString("code"))
        assertTrue(json.getString("detail").contains("Inline scripts and styles"))
    }

    @Test
    fun checkReportsParseErrorsWarningsAndRendererConsoleMessages() {
        val report = """
            {"errors":[{"message":"TypeError: x is null","line":12,"phase":"tapping button \"播放\""}],
             "warnings":[{"message":"console.error: bad","line":0,"phase":"run"}],
             "height":318,"controls":{"sliders":2}}
        """.trimIndent()
        val check = InlineWidgetCheck.fromReport(report, listOf(
            "Uncaught TypeError: x is null",
            "bad",
            "Error: <circle> attribute cx: Expected length, \"NaN\".",
            "Error: <circle> attribute cx: Expected length, \"NaN\".",
        ))
        assertEquals(InlineWidgetCheck.Status.FAILED, check.status)
        assertEquals(12, check.errors.single().line)
        assertEquals(318, check.heightCssPx)
        assertEquals(
            listOf("console.error: bad", "Error: <circle> attribute cx: Expected length, \"NaN\"."),
            check.warnings.map { it.message },
        )

        val clean = InlineWidgetCheck.fromReport("""{"errors":[],"warnings":[],"height":200}""")
        assertEquals(InlineWidgetCheck.Status.PASSED, clean.status)
        assertEquals(InlineWidgetCheck.Status.UNVERIFIED, InlineWidgetCheck.fromReport("garbage").status)
        assertEquals(InlineWidgetCheck.Status.UNVERIFIED, InlineWidgetCheck.fromReport("{}").status)
        assertEquals(InlineWidgetCheck.Status.UNVERIFIED, InlineWidgetCheck.fromReport("""{"errors":[],"height":0}""").status)
    }
}
