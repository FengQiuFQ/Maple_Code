package io.github.mangi.eta.agent.widget

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Separate cold WebView startup from script execution; duplicate readiness callbacks never extend a deadline. */
internal class InlineWidgetCheckProgress(private val createdAt: Long) {
    private val scriptAt = AtomicLong(-1)
    private val checkingAt = AtomicLong(-1)
    val stage: String get() = when {
        checkingAt.get() >= 0 -> "interaction check"
        scriptAt.get() >= 0 -> "document initialization"
        else -> "WebView startup"
    }

    fun ready(stage: String, now: Long) {
        when (stage) {
            "script" -> scriptAt.compareAndSet(-1, now)
            "checking" -> checkingAt.compareAndSet(-1, now)
        }
    }

    fun remainingMillis(now: Long): Long {
        val checking = checkingAt.get()
        val script = scriptAt.get()
        val deadline = when {
            checking >= 0 -> checking + 8_000
            script >= 0 -> script + 8_000
            else -> createdAt + 15_000
        }
        return minOf(deadline, createdAt + 31_000) - now
    }
}

/** 一条脚本错误或可疑表现；[line] 是 widget_code 内的行号，0 表示未知。 */
internal data class InlineWidgetIssue(
    val message: String,
    val line: Int = 0,
    val phase: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("message", message).also { json ->
        if (line > 0) json.put("line", line)
        if (phase.isNotBlank()) json.put("when", phase)
    }

    /** 给用户看的短句：错误本身 + 行号，不带内部阶段名。 */
    fun brief(): String = if (line > 0) "$message (line $line)" else message
}

/** 运行检查的结论。UNVERIFIED 表示本机无法完成检查（没有 WebView、被取消），不代表代码有错。 */
internal data class InlineWidgetCheck(
    val status: Status,
    val errors: List<InlineWidgetIssue> = emptyList(),
    val warnings: List<InlineWidgetIssue> = emptyList(),
    val heightCssPx: Int? = null,
    val controls: JSONObject? = null,
    val detail: String? = null,
) {
    enum class Status { PASSED, FAILED, UNVERIFIED }

    companion object {
        /** 解析宿主脚本 `onReport` 的 JSON；控制台额外报告的渲染错误（如 SVG 属性 NaN）并入警告。 */
        fun fromReport(json: String, consoleErrors: List<String> = emptyList()): InlineWidgetCheck {
            val report = runCatching { JSONObject(json) }.getOrNull()
                ?: return InlineWidgetCheck(Status.UNVERIFIED, detail = "The check returned an unreadable report")
            val reportedErrors = report.optJSONArray("errors")
                ?: return InlineWidgetCheck(Status.UNVERIFIED, detail = "Missing check result")
            val errors = reportedErrors.issues()
            if (errors.isEmpty() && (reportedErrors.length() != 0 || report.optInt("height", 0) <= 0)) {
                return InlineWidgetCheck(Status.UNVERIFIED, detail = "Incomplete check result")
            }
            val reported = (errors + report.optJSONArray("warnings").issues())
            val extra = consoleErrors.asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("Uncaught") }
                .filter { message -> reported.none { message in it.message || it.message.removePrefix("console.error: ") in message } }
                .distinct()
                .take(4)
                .map { InlineWidgetIssue(it.take(300), phase = "render") }
                .toList()
            val warnings = (report.optJSONArray("warnings").issues() + extra).take(10)
            return InlineWidgetCheck(
                status = if (errors.isEmpty()) Status.PASSED else Status.FAILED,
                errors = errors,
                warnings = warnings,
                heightCssPx = report.optInt("height", -1).takeIf { it >= 0 },
                controls = report.optJSONObject("controls"),
            )
        }

        private fun JSONArray?.issues(): List<InlineWidgetIssue> {
            if (this == null) return emptyList()
            return (0 until minOf(length(), 10)).mapNotNull { index ->
                val item = optJSONObject(index) ?: return@mapNotNull null
                val message = item.optString("message").trim().takeIf(String::isNotEmpty) ?: return@mapNotNull null
                InlineWidgetIssue(message.take(500), item.optInt("line", 0).coerceAtLeast(0), item.optString("phase").take(150))
            }
        }
    }
}

/** 在与界面相同的沙箱里预跑图示；实现必须可被取消，且不得抛出到 Agent loop。 */
internal fun interface InlineWidgetVerifier {
    fun verify(code: String, cancelled: () -> Boolean): InlineWidgetCheck
}
