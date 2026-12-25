package io.github.mangi.eta.agent.phone

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.model.AgentScreenObservationContract
import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.AgentLogger
import java.util.WeakHashMap
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** A bounded coordinator. The delegate owns approval, GUI ownership and observation freshness. */
internal object MapleDivePlan {
    const val NAME = "phone_plan"
    private const val MAX_TEXT = 4_000
    private const val MAX_WAIT_MS = 2_000L
    private const val MAX_TOTAL_WAIT_MS = 4_000L
    private const val MAX_OBSERVATIONS = 13
    private const val OBSERVATION_WAIT_MS = 500L
    private const val INTERRUPTION_CHECK_MS = 50L
    private val usedCalls = WeakHashMap<AgentModelClient.ToolExecutor, MutableSet<String>>()

    fun receiptOptions(properties: JSONObject): JSONObject = properties
        .put("finish_on_success", JSONObject().put("type", "boolean")
            .put("description", "核验即完成全部请求时设 true；需继续时省略。"))
        .put("show_caption", JSONObject().put("type", "boolean")
            .put("description", "默认显示；仅可隐藏已核验的最终回执。"))

    fun schema(allowLaunch: Boolean = false): JSONObject = AgentToolSchema.function(
        NAME,
        "同一前台应用内自动观察并逐步核验。点击须唯一精确匹配且 expect_text 从无到唯一；写入仅限唯一可用非密码框，不提交；核对文本须唯一。总等待≤4000ms。歧义、截断、过期、切应用或结果未知即停止，不重放动作。",
        objectSchema(
            receiptOptions(JSONObject())
                .put("package_name", stringSchema(1, 255).put("description", "精确 Android 包名，执行时全程核对。"))
                .apply {
                    if (allowLaunch) put("open_app", JSONObject().put("type", "boolean")
                        .put("description", "仅需先打开目标时设 true。主屏确认后再读屏，首步须核对文字或按标签点击。"))
                }
                .put("steps", JSONObject().put("type", "array").put("minItems", 1).put("maxItems", 4)
                    .put("items", objectSchema(JSONObject()
                        .put("action", JSONObject().put("type", "string").put("enum", JSONArray()
                            .put("tap_element").put("type_text").put("verify_text")))
                        .put("text", stringSchema(0, MAX_TEXT).put("description", "tap: exact nonblank label; type: replacement value (empty clears); verify: exact nonblank visible text."))
                        .put("desc", stringSchema(1, MAX_TEXT).put("description", "tap_element only: exact description, instead of text."))
                        .put("wait_ms", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", MAX_WAIT_MS)
                            .put("description", "Optional readiness and verification wait budget for this step; defaults to 0. Observes again without retrying actions."))
                        .put("expect_text", stringSchema(1, MAX_TEXT).put("description", "Required only for tap_element: new exact text to verify after the tap.")),
                        listOf("action")))),
            listOf("package_name", "steps"),
        ),
    )

    // 仅做纯解析。最终回包可修正流内参数，轮次、调用 ID、工具名和原文必须全部一致。
    class Prepared(private val round: Int, private val id: String, private val raw: String) {
        val plan = parsePlan(raw)

        fun matches(attempt: Int, call: AgentModelClient.ToolCall): Boolean =
            attempt == round && call.name == NAME && call.id == id && call.argumentsJson == raw
    }

    fun prepare(round: Int, id: String, raw: String): Prepared? = try {
        Prepared(round, id, raw)
    } catch (_: PlanStop) {
        null // 参数尚未完成或不合法；由最终工具调用按原路径报告。
    }

    fun execute(
        call: AgentModelClient.ToolCall,
        delegate: AgentModelClient.ToolExecutor,
        allowFinish: Boolean = true,
        hasPendingSteering: () -> Boolean = { false },
        prepareWait: (Int) -> UiWait = ::prepareUiWait,
        logger: AgentLogger? = null,
        checkCancellation: () -> Unit,
    ): AgentModelClient.ToolResult {
        checkCancellation()
        val results = JSONArray()
        var observations = 0
        var afterReads = 0
        var waits = 0
        var remainingWait = MAX_TOTAL_WAIT_MS
        var launchStatus: String? = null
        val started = System.nanoTime()
        var latestId: String? = null
        var feedback = emptyList<AgentModelClient.ModelImage>()
        fun finish(code: String? = null, cause: String? = null, reply: String? = null): AgentModelClient.ToolResult {
            val verified = (0 until results.length()).count { results.getJSONObject(it).optBoolean("verified") }
            logger?.debug {
                "MapleDive plan_ms=${(System.nanoTime() - started) / 1_000_000L} observations=$observations " +
                    "after_reads=$afterReads waits=$waits wait_ms=${MAX_TOTAL_WAIT_MS - remainingWait} " +
                    "verified=$verified status=${if (cause == "PLAN_INTERRUPTED") cause else code ?: "OK"}"
            }
            return AgentModelClient.ToolResult(
                JSONObject().put("ok", code == null).put("tool", NAME)
                    .put("steps", results).put("observations", observations)
                    .put("verified_steps", verified)
                    .put("observation_id", latestId ?: JSONObject.NULL)
                    .apply {
                        launchStatus?.let { put("launch_status", it) }
                        code?.let { put("code", it) }
                        cause?.let { put("cause_code", it) }
                    }.toString(),
                images = if (code == null && reply == null) feedback else emptyList(),
                sensitive = true,
                isError = code != null,
                verifiedPlanReply = reply,
            )
        }

        fun checkpoint() {
            checkCancellation()
            stopUnless(!hasPendingSteering(), "PLAN_INTERRUPTED")
        }

        try {
            checkpoint()
            stopUnless(call.name == NAME && call.id.isNotBlank(), "PLAN_INVALID_ARGUMENT")
            val plan = call.preparedPlan?.takeIf { it.matches(call.round, call) }?.plan ?: parsePlan(call.argumentsJson)
            // Claim before the first delegated call, including when that call later fails or is cancelled.
            stopUnless(synchronized(usedCalls) { usedCalls.getOrPut(delegate) { hashSetOf() }.add(call.id) }, "PLAN_ALREADY_EXECUTED")
            val seenIds = hashSetOf<String>()
            var displayId: Int? = if (plan.openApp) 0 else null
            var waitDisplay: Int? = null
            var uiWait: UiWait? = null
            val mayWait = plan.steps.any { it.waitMs > 0L }
            fun prepareObservationWait() {
                if (mayWait) {
                    waitDisplay = displayId ?: 0
                    uiWait = prepareWait(checkNotNull(waitDisplay))
                }
            }
            fun read(tree: JSONObject): Screen = readScreen(tree, plan.packageName).also {
                stopUnless(seenIds.add(it.id), "PLAN_STALE_OBSERVATION")
                stopUnless(displayId == null || displayId == it.displayId, "PLAN_DISPLAY_CHANGED")
                if (plan.openApp) stopUnless(tree.optJSONObject("focus")?.opt("focused") == true, "PLAN_FOCUS_CHANGED")
                if (displayId == null) displayId = it.displayId
                if (mayWait && displayId != null && waitDisplay != displayId) prepareObservationWait()
                latestId = it.id
            }
            fun observe(): Screen {
                checkpoint()
                stopUnless(observations < MAX_OBSERVATIONS, "PLAN_WAIT_LIMIT")
                prepareObservationWait()
                observations++
                feedback = emptyList()
                val result = delegate.execute(call.copy(
                    id = "${call.id}:observe:$observations", name = "observe_screen",
                    planObservation = true,
                    preparedPlan = null,
                    argumentsJson = JSONObject().put("include_screenshot", false).put("include_ui_tree", true)
                        .put("max_nodes", AgentScreenObservationContract.MAX_MAX_NODES).toString(),
                ))
                checkCancellation()
                val content = readResult(result)
                return read(content)
            }
            if (plan.openApp) {
                stopUnless(call.planLaunchAvailable, "TOOL_NOT_AVAILABLE")
                checkpoint()
                launchStatus = "unconfirmed"
                val launch = delegate.execute(AgentModelClient.ToolCall(
                    id = "${call.id}:launch", name = "launch_app", round = call.round,
                    argumentsJson = JSONObject().put("package_name", plan.packageName).put("display", "main")
                        .put("finish_on_success", true).toString(),
                ))
                checkpoint()
                readResult(launch)
                // 仅本机窗口确认回调可生成回执；启动意图已提交或 JSON 自称成功均不足以继续。
                stopUnless(launch.verifiedPlanReply != null, "PLAN_LAUNCH_UNCONFIRMED")
                launchStatus = "window_observed"
            }
            val lastWrite = plan.steps.indexOfLast { it.action != "verify_text" }
            var screen = observe()
            for ((index, step) in plan.steps.withIndex()) {
                checkpoint()
                val entry = JSONObject().put("step", index + 1).put("action", step.action)
                    .put("delegated", false).put("dispatched", false).put("verified", false)
                results.put(entry)
                var stepWait = step.waitMs
                fun <T> awaitReady(evaluate: () -> T): T {
                    while (true) {
                        try {
                            return evaluate()
                        } catch (pending: PlanPending) {
                            checkpoint()
                            stopUnless(stepWait > 0L, pending.code)
                            stopUnless(remainingWait > 0L && observations < MAX_OBSERVATIONS, "PLAN_WAIT_LIMIT")
                            stopUnless(screen.displayId != null, "PLAN_DISPLAY_CHANGED")
                            val timeout = minOf(stepWait, remainingWait, OBSERVATION_WAIT_MS)
                            waits++
                            val elapsed = checkNotNull(uiWait).await(timeout, ::checkpoint).coerceIn(1L, timeout)
                            stepWait -= elapsed
                            remainingWait -= elapsed
                            checkpoint()
                            screen = observe()
                        }
                    }
                }
                if (step.action == "verify_text") {
                    awaitReady {
                        val matches = screen.nodes.count { it.text == step.text }
                        stopUnless(matches <= 1, "PLAN_TEXT_NOT_UNIQUE")
                        if (matches == 0) throw PlanPending("PLAN_TEXT_NOT_UNIQUE")
                    }
                    entry.put("verified", true)
                    continue
                }
                val target = awaitReady {
                    if (step.action == "tap_element") {
                        // Count every same-label node, including disabled nodes, before checking actionability.
                        val label = step.desc ?: step.text
                        val matches = screen.nodes.filter { it.text == label || it.desc == label }
                        stopUnless(matches.size <= 1, "PLAN_TARGET_NOT_UNIQUE")
                        val target = matches.singleOrNull() ?: throw PlanPending("PLAN_TARGET_NOT_UNIQUE")
                        stopUnless(if (step.desc != null) target.desc == step.desc else target.text == step.text,
                            "PLAN_TARGET_NOT_UNIQUE")
                        stopUnless(screen.nodes.none { it.text == step.expectText }, "PLAN_EXPECTATION_ALREADY_PRESENT")
                        stopUnless(!target.password, "PLAN_TARGET_NOT_ACTIONABLE")
                        if (!target.clickable || !target.enabled) throw PlanPending("PLAN_TARGET_NOT_ACTIONABLE")
                        target
                    } else {
                        val fields = screen.nodes.filter { it.editable }
                        stopUnless(fields.size <= 1, "PLAN_EDITOR_NOT_UNIQUE")
                        val field = fields.singleOrNull() ?: throw PlanPending("PLAN_EDITOR_NOT_UNIQUE")
                        stopUnless(!field.password, "PLAN_EDITOR_NOT_ACTIONABLE")
                        if (!field.enabled) throw PlanPending("PLAN_EDITOR_NOT_ACTIONABLE")
                        field
                    }
                }
                if (step.action == "type_text" && target.text == step.text) {
                    entry.put("verified", true).put("already_matches", true)
                    continue
                }
                val args = JSONObject().put("index", target.index).put("observation_id", screen.id)
                if (step.action == "type_text") args.put("text", step.text).put("mode", "replace").put("submit", false)
                checkpoint()
                prepareObservationWait()
                entry.put("delegated", true).put("dispatched", JSONObject.NULL)
                val result = delegate.execute(call.copy(
                    id = "${call.id}:step:${index + 1}", name = step.action, argumentsJson = args.toString(),
                    planObservation = true,
                    planFeedback = index == lastWrite && !(allowFinish && plan.finishOnSuccess),
                    preparedPlan = null,
                ))
                checkCancellation()
                if (index == lastWrite) feedback = result.images
                val raw = parseObject(result.content, "PLAN_TOOL_RESULT_INVALID")
                if (raw.opt("ok") == false && raw.optString("code") in notDispatchedCodes) entry.put("dispatched", false)
                val content = readResult(result, raw)
                entry.put("dispatched", true)
                stopUnless(content.nodeBoolean("verified", true) && !content.nodeBoolean("submitted"), "PLAN_ACTION_UNVERIFIED")
                // A malformed/truncated after snapshot is terminal. Only an absent after uses a new observation.
                screen = if (content.has("after")) {
                    val after = content.opt("after") as? JSONObject ?: throw PlanStop("PLAN_OBSERVATION_INVALID")
                    afterReads++
                    read(after)
                } else observe()
                if (step.action == "tap_element") {
                    awaitReady {
                        val matches = screen.nodes.count { it.text == step.expectText }
                        stopUnless(matches <= 1, "PLAN_EXPECTATION_NOT_VERIFIED")
                        if (matches == 0) throw PlanPending("PLAN_EXPECTATION_NOT_VERIFIED")
                    }
                } else {
                    awaitReady {
                        val fields = screen.nodes.filter { it.editable }
                        stopUnless(fields.size <= 1, "PLAN_EDITOR_NOT_UNIQUE")
                        val field = fields.singleOrNull() ?: throw PlanPending("PLAN_EDITOR_NOT_UNIQUE")
                        stopUnless(!field.password && field.sameEditor(target), "PLAN_INPUT_NOT_VERIFIED")
                        if (!field.enabled || field.text != step.text) throw PlanPending("PLAN_INPUT_NOT_VERIFIED")
                    }
                }
                entry.put("verified", true)
            }
            checkpoint()
            return finish(reply = if (allowFinish && plan.finishOnSuccess) plan.receipt() else null)
        } catch (stop: PlanStop) {
            return finish(stop.code, stop.causeCode)
        }
    }

    class Plan(val packageName: String, val steps: List<Step>, val finishOnSuccess: Boolean, val openApp: Boolean) {
        // 只描述最后一个实际核对过的结果，不复述输入、控件文本或模型预写的成功断言。
        fun receipt(): String = when (steps.lastOrNull { it.action != "verify_text" }?.action) {
            "type_text" -> AppStrings.get(R.string.maple_dive_verified_input, "已核对输入框内容，未提交。")
            "tap_element" -> AppStrings.get(R.string.maple_dive_verified_tap, "已点击，目标文字已出现。")
            else -> AppStrings.get(R.string.maple_dive_verified_text, "已找到目标文字。")
        }
    }
    class Step(
        val action: String, val text: String?, val desc: String? = null, val expectText: String? = null,
        val waitMs: Long = 0L,
    )
    private data class Screen(val id: String, val displayId: Int?, val nodes: List<Node>)
    private data class Node(
        val index: Int, val text: String?, val desc: String?, val clickable: Boolean, val editable: Boolean,
        val enabled: Boolean, val password: Boolean, val className: String, val viewId: String, val hint: String,
    ) {
        fun sameEditor(other: Node): Boolean = className == other.className &&
            if (other.viewId.isNotEmpty()) viewId == other.viewId else desc != null && desc == other.desc && hint == other.hint
    }

    private fun parsePlan(raw: String): Plan {
        stopUnless(raw.length <= 32_768, "PLAN_INVALID_ARGUMENT")
        val args = parseObject(raw, "PLAN_INVALID_ARGUMENT")
        val finish = if (args.has("finish_on_success")) {
            args.remove("finish_on_success") as? Boolean ?: throw PlanStop("PLAN_INVALID_ARGUMENT")
        } else false
        if (args.has("show_caption")) stopUnless(args.remove("show_caption") is Boolean, "PLAN_INVALID_ARGUMENT")
        val open = if (args.has("open_app")) {
            args.remove("open_app") as? Boolean ?: throw PlanStop("PLAN_INVALID_ARGUMENT")
        } else false
        args.exactKeys(setOf("package_name", "steps"))
        val pkg = args.string("package_name", 1, 255)
        stopUnless(pkg.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")), "PLAN_INVALID_ARGUMENT")
        val steps = args.opt("steps") as? JSONArray ?: throw PlanStop("PLAN_INVALID_ARGUMENT")
        stopUnless(steps.length() in 1..4, "PLAN_INVALID_ARGUMENT")
        return Plan(pkg, (0 until steps.length()).map { index ->
            val step = steps.opt(index) as? JSONObject ?: throw PlanStop("PLAN_INVALID_ARGUMENT")
            val waitMs = if (step.has("wait_ms")) {
                val value = step.remove("wait_ms")
                stopUnless((value is Int || value is Long) && (value as Number).toLong() in 0L..MAX_WAIT_MS,
                    "PLAN_INVALID_ARGUMENT")
                (value as Number).toLong()
            } else 0L
            when (val action = step.string("action", 1, 32)) {
                "tap_element" -> {
                    val selector = if (step.has("text")) "text" else "desc"
                    step.exactKeys(setOf("action", selector, "expect_text"))
                    val value = step.string(selector, 1, MAX_TEXT)
                    val expected = step.string("expect_text", 1, MAX_TEXT)
                    Step(action, value.takeIf { selector == "text" }, value.takeIf { selector == "desc" }, expected, waitMs)
                }
                "type_text", "verify_text" -> {
                    stopUnless(!open || index > 0 || action != "type_text", "PLAN_INVALID_ARGUMENT")
                    step.exactKeys(setOf("action", "text"))
                    Step(action, step.string("text", if (action == "type_text") 0 else 1, MAX_TEXT), waitMs = waitMs)
                }
                else -> throw PlanStop("PLAN_INVALID_ARGUMENT")
            }
        }, finish, open)
    }

    private fun readResult(result: AgentModelClient.ToolResult, raw: JSONObject = parseObject(result.content, "PLAN_TOOL_RESULT_INVALID")): JSONObject {
        if (result.isError || raw.opt("ok") != true || raw.optString("code").contains("UNKNOWN")) {
            val cause = (raw.opt("code") as? String)?.takeIf { it.matches(Regex("[A-Z][A-Z0-9_]{0,79}")) }
            throw PlanStop("PLAN_TOOL_STOPPED", cause)
        }
        return raw
    }

    private fun readScreen(tree: JSONObject, pkg: String): Screen {
        stopUnless((!tree.has("ok") || tree.opt("ok") == true) &&
            tree.opt("ui_tree_status") == "available" && tree.opt("ui_tree_truncated") == false,
            "PLAN_OBSERVATION_INCOMPLETE")
        stopUnless(!tree.nodeBoolean("package_changed"), "PLAN_APP_CHANGED")
        val focusPackage = tree.optJSONObject("focus")?.opt("package")
        val topPackage = tree.opt("package")
        stopUnless((focusPackage == pkg || topPackage == pkg) &&
            (focusPackage == null || focusPackage == pkg) && (topPackage == null || topPackage == pkg), "PLAN_APP_CHANGED")
        val id = tree.opt("observation_id") as? String ?: throw PlanStop("PLAN_OBSERVATION_INVALID")
        stopUnless(id.isNotBlank() && id.length <= 512, "PLAN_OBSERVATION_INVALID")
        val display = tree.optionalDisplayId()
        val focusDisplay = tree.optJSONObject("focus")?.optionalDisplayId()
        stopUnless(display == null || focusDisplay == null || display == focusDisplay, "PLAN_DISPLAY_CHANGED")
        val nodes = tree.opt("ui_nodes") as? JSONArray ?: throw PlanStop("PLAN_OBSERVATION_INVALID")
        stopUnless(nodes.length() in 1..AgentScreenObservationContract.MAX_MAX_NODES, "PLAN_OBSERVATION_INVALID")
        val indices = hashSetOf<Int>()
        return Screen(id, display ?: focusDisplay, (0 until nodes.length()).map { index ->
            val node = nodes.opt(index) as? JSONObject ?: throw PlanStop("PLAN_OBSERVATION_INVALID")
            val number = node.opt("index")
            stopUnless((number is Int || number is Long) && (number as Number).toLong() in 0..Int.MAX_VALUE.toLong(),
                "PLAN_OBSERVATION_INVALID")
            val nodeIndex = (number as Number).toInt()
            stopUnless(indices.add(nodeIndex), "PLAN_OBSERVATION_INVALID")
            stopUnless(!node.has("package") || node.opt("package") == pkg, "PLAN_APP_CHANGED")
            // 截断的前缀不算精确命中，尤其不能据此点击或确认已写入。
            Node(nodeIndex, node.nodeString("text").takeUnless { node.nodeBoolean("text_truncated") },
                node.nodeString("desc").takeUnless { node.nodeBoolean("desc_truncated") }, node.nodeBoolean("clickable"),
                node.nodeBoolean("editable"), node.nodeBoolean("enabled", true), node.nodeBoolean("password"),
                node.nodeString("class").substringAfterLast('.'), node.nodeString("view_id").substringAfterLast('/'),
                node.nodeString("hint"))
        })
    }

    private fun JSONObject.exactKeys(keys: Set<String>) =
        stopUnless(keys().asSequence().toSet() == keys, "PLAN_INVALID_ARGUMENT")

    private fun JSONObject.string(key: String, min: Int, max: Int): String {
        val value = opt(key) as? String ?: throw PlanStop("PLAN_INVALID_ARGUMENT")
        stopUnless(value.length in min..max && (min == 0 || value.isNotBlank()), "PLAN_INVALID_ARGUMENT")
        return value
    }

    private fun JSONObject.nodeString(key: String): String =
        if (!has(key)) "" else opt(key) as? String ?: throw PlanStop("PLAN_OBSERVATION_INVALID")

    private fun JSONObject.nodeBoolean(key: String, default: Boolean = false): Boolean =
        if (!has(key)) default else opt(key) as? Boolean ?: throw PlanStop("PLAN_OBSERVATION_INVALID")

    private fun JSONObject.optionalDisplayId(): Int? {
        if (!has("display_id") || isNull("display_id")) return null
        val value = opt("display_id")
        stopUnless((value is Int || value is Long) && (value as Number).toLong() in 0..Int.MAX_VALUE.toLong(),
            "PLAN_OBSERVATION_INVALID")
        return (value as Number).toInt()
    }

    private fun parseObject(raw: String, code: String): JSONObject = try {
        val tokener = JSONTokener(raw)
        val value = tokener.nextValue()
        if (value !is JSONObject || tokener.nextClean() != '\u0000') throw PlanStop(code)
        value
    } catch (_: org.json.JSONException) {
        throw PlanStop(code)
    }

    private fun stopUnless(condition: Boolean, code: String) {
        if (!condition) throw PlanStop(code)
    }

    /** Prepared before reading, so UI events during the read also wake the next wait. */
    fun interface UiWait {
        fun await(timeoutMillis: Long, checkpoint: () -> Unit): Long
    }

    private fun prepareUiWait(displayId: Int): UiWait {
        val service = AgentAccessibilityService.current()
        val sequence = service?.currentUiActivitySequence(displayId)
        return UiWait { timeout, checkpoint ->
            val started = System.nanoTime()
            while ((System.nanoTime() - started) / 1_000_000L < timeout) {
                checkpoint()
                if (Thread.currentThread().isInterrupted) throw AgentRunCancelledException()
                val remaining = timeout - (System.nanoTime() - started) / 1_000_000L
                val slice = minOf(remaining, INTERRUPTION_CHECK_MS)
                if (slice <= 0L) break
                val sliceStarted = System.nanoTime()
                if (service != null && sequence != null && service.awaitUiActivity(sequence, slice, displayId)) break
                checkpoint()
                val rest = slice - (System.nanoTime() - sliceStarted) / 1_000_000L
                if (rest > 0L) {
                    try {
                        Thread.sleep(rest)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw AgentRunCancelledException()
                    }
                }
            }
            checkpoint()
            ((System.nanoTime() - started + 999_999L) / 1_000_000L).coerceIn(1L, timeout)
        }
    }

    private class PlanPending(val code: String) : RuntimeException()
    private class PlanStop(val code: String, val causeCode: String? = null) : RuntimeException()

    private fun stringSchema(min: Int, max: Int): JSONObject =
        JSONObject().put("type", "string").put("minLength", min).put("maxLength", max)

    private fun objectSchema(properties: JSONObject, required: List<String>): JSONObject =
        JSONObject().put("type", "object").put("properties", properties)
            .put("required", JSONArray(required)).put("additionalProperties", false)

    private val notDispatchedCodes = setOf(
        "USER_DECLINED", "CONFIRMATION_TIMED_OUT", "PHONE_CONTROL_OFF", "TOOL_DISABLED", "TOOL_NOT_AVAILABLE",
        "NO_OBSERVATION", "OBSERVATION_ID_REQUIRED", "OBSERVATION_MISMATCH", "STALE_OBSERVATION", "STALE_NODE", "INVALID_NODE_INDEX", "INVALID_ARGUMENT",
        "ROOT_REQUIRED", "ACCESSIBILITY_REQUIRED", "ACCESSIBILITY_UNAVAILABLE", "PLAN_INTERRUPTED",
    )
}
