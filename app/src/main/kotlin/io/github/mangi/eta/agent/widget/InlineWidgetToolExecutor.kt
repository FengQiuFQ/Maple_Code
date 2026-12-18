package io.github.mangi.eta.agent.widget

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.core.AppStrings
import org.json.JSONArray
import org.json.JSONObject

/**
 * 执行 `show_widget`：校验参数 → 沙箱预跑 → 把结论写回模型。
 *
 * 通过时界面显示图示；未通过时界面只留一条失败记录，模型拿到带行号的错误后改正重发。
 * 结果不回传代码本身，`message` 面向用户，`next` 面向模型。
 */
internal class InlineWidgetToolExecutor(
    private val verifier: InlineWidgetVerifier,
    private val cancelled: () -> Boolean = { false },
) {
    fun execute(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        val spec = when (val parsed = InlineWidget.parse(call.argumentsJson)) {
            is InlineWidget.Parsed.Invalid -> return invalid(parsed)
            is InlineWidget.Parsed.Valid -> parsed.spec
        }
        if (cancelled()) return unavailable("cancelled")
        val check = runCatching { verifier.verify(spec.code, cancelled) }.getOrElse {
            InlineWidgetCheck(InlineWidgetCheck.Status.UNVERIFIED, detail = "the check could not run")
        }
        if (cancelled()) return unavailable("cancelled")
        return when (check.status) {
            InlineWidgetCheck.Status.FAILED -> failed(check)
            InlineWidgetCheck.Status.PASSED -> shown(check, spec.mediaCount)
            InlineWidgetCheck.Status.UNVERIFIED -> unavailable(check.detail)
        }
    }

    private fun unavailable(detail: String?): AgentModelClient.ToolResult = AgentModelClient.ToolResult(
        JSONObject().put("ok", false).put("code", "WIDGET_UNVERIFIED").put("checked", false)
            .put("message", AppStrings.get(R.string.maple_widget_result_unverified, "本机未完成运行检查，未显示交互图示"))
            .put("check_skipped", detail)
            .put("next", "No widget was shown. The runtime did not complete verification; this is not evidence of a formula, CSS or script bug. " +
                "Do not remove styles or change calculations in response. Do not retry this device check. Continue in plain text without referring to a visible widget.")
            .toString(),
    )

    private fun shown(check: InlineWidgetCheck, mediaCount: Int): AgentModelClient.ToolResult {
        val json = JSONObject()
            .put("ok", true)
            .put("code", "WIDGET_SHOWN")
            .put("message", AppStrings.get(R.string.maple_widget_result_shown, "已显示交互图示"))
            .put("checked", true)
        check.heightCssPx?.let { json.put("height_px", it) }
        check.controls?.let { json.put("controls", it) }
        if (mediaCount > 0) json.put("external_media", JSONObject().put("count", mediaCount).put("checked", false))
        if (check.warnings.isNotEmpty()) json.put("warnings", check.warnings.toJson())
        json.put("next", buildString {
            append("The card was added inline. Continue in text, referring to its controls. Do not repeat the widget code or submit another copy.")
            if (mediaCount > 0) append(" Remote media loads only on display. Do not claim it loaded, played or was verified.")
            if (check.warnings.isNotEmpty()) append(" Mention any significant limitation affecting the explanation.")
        })
        return AgentModelClient.ToolResult(json.toString())
    }

    private fun failed(check: InlineWidgetCheck): AgentModelClient.ToolResult {
        val first = check.errors.firstOrNull()?.brief().orEmpty()
        val json = JSONObject()
            .put("ok", false)
            .put("code", "WIDGET_SCRIPT_ERROR")
            .put("message", AppStrings.get(R.string.maple_widget_result_failed, "交互图示运行出错：%1\$s", first))
            .put("errors", check.errors.toJson())
        if (check.warnings.isNotEmpty()) json.put("warnings", check.warnings.toJson())
        json.put(
            "next",
            "The user did not see this widget. Fix every error (line numbers refer to widget_code) and call show_widget again " +
                "with the complete corrected widget_code. Keep the same design unless the error requires changing it.",
        )
        return AgentModelClient.ToolResult(json.toString())
    }

    private fun invalid(parsed: InlineWidget.Parsed.Invalid): AgentModelClient.ToolResult {
        val message = when (parsed.code) {
            "EXTERNAL_RESOURCE_BLOCKED" -> AppStrings.get(R.string.maple_widget_result_external, "外部资源仅支持公开的 HTTPS 图片和视频直链")
            "WIDGET_TOO_LARGE" -> AppStrings.get(R.string.maple_widget_result_too_large, "交互图示代码超过 %1\$d 字符", InlineWidget.MAX_CODE_CHARS)
            else -> AppStrings.get(R.string.maple_widget_result_invalid, "交互图示参数无效：%1\$s", parsed.message)
        }
        return AgentModelClient.ToolResult(
            JSONObject()
                .put("ok", false)
                .put("code", parsed.code)
                .put("message", message)
                .put("detail", parsed.message)
                .put("next", "The user did not see this widget. Correct the arguments and call show_widget again.")
                .toString(),
        )
    }

    private fun List<InlineWidgetIssue>.toJson(): JSONArray = JSONArray().also { array -> forEach { array.put(it.toJson()) } }
}
