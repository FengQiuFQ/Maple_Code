package io.github.mangi.eta.agent.tool.device

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.Display
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.device.RootShellDeviceController
import io.github.mangi.eta.agent.model.AgentScreenObservationContract
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.overlay.AgentHapticFeedback
import io.github.mangi.eta.agent.overlay.AgentOverlayClearance
import io.github.mangi.eta.agent.overlay.ui.GestureIndicator
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.tool.AgentAfterActionSummary
import io.github.mangi.eta.agent.tool.AgentScreenObservationProjection
import io.github.mangi.eta.agent.tool.ObservationReferencePolicy
import io.github.mangi.eta.agent.tool.requiredText
import io.github.mangi.eta.agent.virtualdisplay.CanvasRoutingPolicy
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.core.AgentLogger
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

internal class InvalidToolArgumentException(message: String) : IllegalArgumentException(message)

internal class ActiveDisplayUnavailableException : IllegalStateException(
    "当前虚拟屏已关闭，旧观察已失效；请重新启动目标应用后再观察和操作",
)

/**
 * 负责屏幕观察状态维护、坐标空间换算、GUI 触控/输入/剪贴板/等待动作以及动作后轻量 UI 树回读。
 */
internal class GuiInteractionTools(
    private val context: Context,
    private val logger: AgentLogger,
    private val deviceController: RootShellDeviceController,
    private val screenObservationProvider: (
        (AgentScreenObservationContract.Options) -> RootShellDeviceController.Observation
    )?,
    private val requireContext: () -> Context,
    private val activeDisplayId: () -> Int,
    private val setActiveDisplayId: (Int) -> Unit,
    private val isClosed: () -> Boolean,
    private val checkCancellation: () -> Unit,
    private val mapleDive: Boolean = false,
    private val requireVirtualDisplay: () -> Boolean = { false },
    private val supportsImageInput: () -> Boolean = { false },
) {

    private val publishedObservation = AtomicReference(PublishedObservation())

    fun clearObservation() {
        publishedObservation.set(PublishedObservation())
    }

    fun matchesGeneration(generation: Long): Boolean =
        publishedObservation.get().generation == generation

    fun observeScreen(
        args: JSONObject,
        generation: Long?,
        supplement: io.github.mangi.eta.agent.artseek.ArtseekObservationEnhancer? = null,
        forModel: Boolean = true,
    ): AgentModelClient.ToolResult {
        val options = AgentScreenObservationContract.resolve(args)
        val displayId = currentActiveDisplayId()
        if (options.index != null) {
            if (options.includeScreenshot || !options.includeUiTree) {
                throw InvalidToolArgumentException("单节点续读只读取原快照；需要截图时请重新观察")
            }
            val snapshot = requireElementObservation(args)
                ?: return AgentModelClient.ToolResult(observationError(args))
            if ((snapshot.accessibilitySnapshot?.displayId ?: Display.DEFAULT_DISPLAY) != displayId) {
                return AgentModelClient.ToolResult(errorResult("STALE_OBSERVATION", "目标屏幕已切换，请重新观察"))
            }
            return AgentModelClient.ToolResult(deviceController.readNode(snapshot, options.index, options.textWindow))
        }
        clearObservation()
        val startedAt = SystemClock.elapsedRealtime()
        val observation = screenObservationProvider?.takeIf { displayId == Display.DEFAULT_DISPLAY }?.invoke(options)
            ?: deviceController.observe(
                includeScreenshot = options.includeScreenshot,
                includeUiTree = options.includeUiTree,
                maxNodes = options.maxNodes,
                displayId = displayId,
                allowAutoScreenshotFallback = forModel,
                textWindow = options.textWindow,
            )
        publishObservation(
            observation.snapshot(generation),
        )
        logger.debug {
            "Agent local tool action=observe_screen outcome=completed " +
                "display=$displayId observation=${observation.elementObservation?.id} " +
                "nodes=${observation.elementObservation?.nodes?.size ?: 0} " +
                "image=${observation.image?.bytes ?: 0} elapsed_ms=${SystemClock.elapsedRealtime() - startedAt} " +
                "coordinate=${observation.coordinateSpace?.summary()}"
        }
        val enhanced = if (forModel && supplement != null) {
            val enhanceStart = SystemClock.elapsedRealtime()
            supplement.enhance(observation, options, args.opt("target_label") as? String).also {
                logger.debug { "MapleDive artseek_ms=${SystemClock.elapsedRealtime() - enhanceStart} supplemented=${it !== observation}" }
            }
        } else observation
        return AgentModelClient.ToolResult(
            content = if (mapleDive && forModel) AgentScreenObservationProjection.compact(enhanced.content) else enhanced.content,
            images = listOfNotNull(observation.image),
            sensitive = enhanced !== observation,
        )
    }

    /**
     * 动作后只读一次；MapleDive 视觉模型随结果获得截图，本地计划的中间步骤只校验节点。
     * 模型据此确认动作生效并直接用新的 observation_id 继续操作，不必再单独 observe_screen；
     * 失败或结果未知的动作不附带，保持"先重新观察"的既有约束。
     */
    fun afterAction(raw: String, forPlan: Boolean = false, planFeedback: Boolean = false): AgentModelClient.ToolResult {
        checkCancellation()
        val result = runCatching { JSONObject(raw) }.getOrNull()
        if (result == null || !result.optBoolean("ok")) return AgentModelClient.ToolResult(raw)
        val before = publishedObservation.get().elements
        // 本地计划按全树核对唯一性，使用和首次观察一样的上限，避免轻量回读在第 31 个节点截断。
        val base = if (forPlan) PLAN_ACTION_OPTIONS else AFTER_ACTION_OPTIONS
        val options = if (mapleDive && (!forPlan || planFeedback) && supportsImageInput()) {
            base.copy(includeScreenshot = true)
        } else base
        val startedAt = SystemClock.elapsedRealtime()
        val after = runCatching {
            val displayId = currentActiveDisplayId()
            screenObservationProvider?.takeIf { displayId == Display.DEFAULT_DISPLAY }?.invoke(options)
                ?: deviceController.observe(
                    includeScreenshot = options.includeScreenshot,
                    includeUiTree = true,
                    captureAlongsideTree = options.includeScreenshot,
                    maxNodes = options.maxNodes,
                    displayId = displayId,
                )
        }.getOrElse { throwable ->
            clearObservation()
            checkCancellation()
            if (throwable is AgentRunCancelledException) throw throwable
            logger.debug { "Agent local tool after-action observation failed: type=${throwable.javaClass.simpleName}" }
            RootShellDeviceController.Observation(
                content = JSONObject()
                    .put("ok", false)
                    .put("ui_tree_status", "query_failed")
                    .put("code", if (throwable is ActiveDisplayUnavailableException) "DISPLAY_UNAVAILABLE" else "OBSERVATION_FAILED")
                    .put("ui_tree_note", "动作已执行，但后续观察失败；旧节点与坐标已失效，请先重新观察，不要重复动作")
                    .toString(),
                image = null,
                coordinateSpace = null,
                elementObservation = null,
            )
        }
        // 新快照取代动作前的快照：旧 index 在界面变化后本就不可靠，继续保留只会让模型误用。
        if (mapleDive) logger.debug { "MapleDive after_ms=${SystemClock.elapsedRealtime() - startedAt} plan=$forPlan" }
        publishObservation(
            if (after.elementObservation == null && after.coordinateSpace == null) PublishedObservation()
            else after.snapshot(publishedObservation.get().generation),
        )
        // 计划只在本机读取原始节点（包括跨包信息），不生成给模型的压缩副本。
        result.put("after", if (forPlan && after.elementObservation != null) JSONObject(after.content)
            else AgentAfterActionSummary.build(before, after))
        return AgentModelClient.ToolResult(result.toString(), images = listOfNotNull(after.image.takeIf { options.includeScreenshot }))
    }

    fun tap(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val point = convertPoint(
            x = args.coordinate("x"),
            y = args.coordinate("y"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        return dispatchTap(displayId, point)
    }

    fun tapArea(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val x1 = args.coordinate("x1")
        val y1 = args.coordinate("y1")
        val x2 = args.coordinate("x2")
        val y2 = args.coordinate("y2")
        val coordinateSpace = args.optString("coordinate_space")
        val first = convertPoint(x1, y1, coordinateSpace, displayId)
        val second = convertPoint(x2, y2, coordinateSpace, displayId)
        val point = ScreenPoint(
            x = ((first.x.toLong() + second.x.toLong()) / 2L).toInt(),
            y = ((first.y.toLong() + second.y.toLong()) / 2L).toInt(),
        )
        return dispatchTap(displayId, point)
    }

    private fun dispatchTap(displayId: Int, point: ScreenPoint, holdMs: Int? = null): String =
        clearOverlay(displayId, point) {
            val snapshot = publishedObservation.get().elements?.accessibilitySnapshot
            if (mapleDive && snapshot != null &&
                AgentAccessibilityService.current()?.matchesTapTarget(snapshot, point.x, point.y) != true) {
                clearObservation()
                return@clearOverlay errorResult("STALE_OBSERVATION", context.getString(
                    io.github.mangi.eta.R.string.maple_dive_tap_target_moved))
            }
            checkCancellation()
            if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                AgentHapticFeedback.perform(context, if (holdMs == null) AgentHapticFeedback.Type.TAP
                    else AgentHapticFeedback.Type.LONG_PRESS)
            }
            if (holdMs == null) {
                showTap(point.x, point.y, displayId)
                deviceController.tap(point.x, point.y, displayId)
            } else {
                showLongPress(point.x, point.y, holdMs, displayId)
                deviceController.longPress(point.x, point.y, holdMs, displayId)
            }
        }

    fun tapElement(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val index = args.optNullableInt("index") ?: -1
        val observation = requireElementObservation(args) ?: return observationError(args)
        val node = observation.nodes.firstOrNull { it.index == index }
            ?: return errorResult("INVALID_NODE_INDEX", "观察快照中不存在节点 index=$index")
        if (mapleDive && !args.isNull("expected_label")) {
            val label = args.getString("expected_label").trim()
            if (label.isEmpty() || label != node.text.trim() && label != node.desc.trim()) {
                return errorResult("TARGET_MISMATCH", "标签与节点不一致，未点击。请核对最新节点或重新观察")
            }
        }
        return clearOverlay(displayId, ScreenPoint(node.centerX, node.centerY)) {
            deviceController.tapElement(
                observation = observation,
                index = index,
                onDispatch = { bounds ->
                    if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                        AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.TAP)
                    }
                    showTap(bounds.centerX(), bounds.centerY(), displayId)
                },
            )
        }
    }

    fun longPressElement(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val index = args.optNullableInt("index") ?: -1
        val observation = requireElementObservation(args) ?: return observationError(args)
        val node = observation.nodes.firstOrNull { it.index == index }
        val durationMs = args.optInt("duration_ms", 800)
        if (node == null) {
            return errorResult("INVALID_NODE_INDEX", "观察快照中不存在节点 index=$index")
        }
        return clearOverlay(displayId, ScreenPoint(node.centerX, node.centerY)) {
            deviceController.longPressElement(
                observation = observation,
                index = index,
                durationMs = durationMs,
                onDispatch = { bounds, visualHoldMs ->
                    if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                        AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.LONG_PRESS)
                    }
                    showLongPress(bounds.centerX(), bounds.centerY(), visualHoldMs, displayId)
                },
            )
        }
    }

    fun longPress(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val point = convertPoint(
            x = args.coordinate("x"),
            y = args.coordinate("y"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        val durationMs = args.optInt("duration_ms", 800).coerceIn(300, 3_000)
        return dispatchTap(displayId, point, durationMs)
    }

    fun swipe(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val start = convertPoint(
            x = args.coordinate("x1"),
            y = args.coordinate("y1"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        val end = convertPoint(
            x = args.coordinate("x2"),
            y = args.coordinate("y2"),
            coordinateSpace = args.optString("coordinate_space"),
            displayId = displayId,
        )
        val durationMs = args.optInt("duration_ms", 500).coerceIn(100, 2_000)
        return clearOverlay(displayId, start, end) {
            if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.SWIPE)
            }
            showSwipe(start.x, start.y, end.x, end.y, durationMs, displayId)
            deviceController.swipe(
                start.x,
                start.y,
                end.x,
                end.y,
                durationMs,
                displayId,
            )
        }
    }

    fun scroll(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        return deviceController.scroll(
            direction = args.optString("direction"),
            amount = args.optString("amount"),
            displayId = displayId,
            onScrollDispatch = { hint ->
                if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                    AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.SWIPE)
                }
                showScroll(
                    x1 = hint.startX,
                    y1 = hint.startY,
                    x2 = hint.endX,
                    y2 = hint.endY,
                    durationMs = hint.durationMs,
                    isNodeAction = hint.isNodeAction,
                    displayId = displayId,
                )
            },
        )
    }

    fun scrollElement(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val observation = requireElementObservation(args) ?: return observationError(args)
        val index = args.optNullableInt("index") ?: -1
        val direction = args.optString("direction")
        val amount = args.optString("amount")
        val node = observation.nodes.firstOrNull { it.index == index }
        val execute: () -> String = {
            deviceController.scrollElement(
                observation = observation,
                index = index,
                direction = direction,
                amount = amount,
                onScrollDispatch = { hint ->
                    if (!CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
                        AgentHapticFeedback.perform(context, AgentHapticFeedback.Type.SWIPE)
                    }
                    showScroll(
                        x1 = hint.startX,
                        y1 = hint.startY,
                        x2 = hint.endX,
                        y2 = hint.endY,
                        durationMs = hint.durationMs,
                        isNodeAction = hint.isNodeAction,
                        displayId = displayId,
                    )
                },
            )
        }
        if (node == null) return execute()
        val dir = direction.trim().lowercase(Locale.ROOT)
        val sweepStart = if (dir == "left" || dir == "right") {
            ScreenPoint(node.bounds.left, node.centerY)
        } else {
            ScreenPoint(node.centerX, node.bounds.top)
        }
        val sweepEnd = if (dir == "left" || dir == "right") {
            ScreenPoint(node.bounds.right, node.centerY)
        } else {
            ScreenPoint(node.centerX, node.bounds.bottom)
        }
        return clearOverlay(displayId, sweepStart, sweepEnd, gesture = execute)
    }

    /**
     * 统一的文本输入：replace（默认）整体替换为 text，text 为空即清空；append 在光标处插入。
     * 指定 index 时先确认节点来自最近一次观察；不指定时作用于当前输入焦点。
     * submit=true 在写入成功后按输入法回车，用于搜索、发送等提交动作。
     */
    fun typeText(args: JSONObject): String {
        val displayId = currentActiveDisplayId()
        val text = args.requiredText("text")
        val mode = args.optString("mode", "replace").trim().lowercase(Locale.ROOT).ifBlank { "replace" }
        val written = when (mode) {
            "replace" -> {
                if (mapleDive && args.isNull("index")) {
                    val current = publishedObservation.get().elements
                    if (current == null || !args.isNull("observation_id") && args.optString("observation_id") != current.id) {
                        return observationError(args)
                    }
                    return errorResult("EDITOR_REQUIRED",
                        "未确定唯一输入框。请从最新观察选 editable 节点，传 observation_id 和 index 直接写入")
                } else replaceText(args)
            }
            "append" -> {
                if (text.isEmpty()) return errorResult("INVALID_ARGUMENT", "append 模式的 text 不能为空")
                if (args.optNullableInt("index") != null) {
                    return errorResult("INVALID_ARGUMENT", "append 只作用于当前输入焦点；要写入指定输入框请用 mode=replace")
                }
                deviceController.inputText(text, displayId)
            }
            else -> return errorResult("INVALID_ARGUMENT", "mode 只能是 replace 或 append")
        }
        val json = runCatching { JSONObject(written) }.getOrNull() ?: return written
        json.put("tool", "type_text").put("mode", mode)
        if (!json.optBoolean("ok") || !args.optBoolean("submit")) return json.toString()
        checkCancellation()
        val submitted = runCatching { JSONObject(deviceController.pressKey("ENTER", displayId)) }.getOrNull()
        json.put("submitted", submitted?.optBoolean("ok") == true)
        if (submitted?.optBoolean("ok") != true) {
            // 文本已写入但提交失败：整体仍算成功，避免模型重复输入；由 submitted=false 提示单独补按回车或点按钮。
            json.put("submit_error", submitted?.optString("code").orEmpty().ifBlank { "SUBMIT_FAILED" })
        }
        return json.toString()
    }

    fun inputText(args: JSONObject): String {
        val text = args.requiredText("text")
        if (text.length > 1_000) {
            return errorResult("TEXT_TOO_LONG", "input_text 最多支持 1000 个字符")
        }
        return when (args.optString("mode", "append").lowercase(Locale.ROOT)) {
            "replace" -> replaceText(args)
            "paste" -> pasteText(args)
            else -> deviceController.inputText(text, currentActiveDisplayId())
        }
    }

    fun replaceText(args: JSONObject): String {
        val index = args.optNullableInt("index")
        val observation = if (index != null) {
            requireElementObservation(args) ?: return observationError(args)
        } else {
            null
        }
        return deviceController.replaceText(
            text = args.requiredText("text"),
            index = index,
            observation = observation,
            displayId = currentActiveDisplayId(),
        )
    }

    fun clearText(args: JSONObject): String {
        val index = args.optNullableInt("index")
        val observation = if (index != null) {
            requireElementObservation(args) ?: return observationError(args)
        } else {
            null
        }
        return deviceController.clearText(index = index, observation = observation, displayId = currentActiveDisplayId())
    }

    fun setClipboard(args: JSONObject): String =
        deviceController.clipboardSet(requireContext(), args.requiredText("text"))

    fun getClipboard(): String =
        deviceController.clipboardGet(requireContext())

    /** method=auto 直接写入、拒绝时回退粘贴；method=clipboard 强制临时剪贴板粘贴并还原原剪贴板。 */
    fun pasteText(args: JSONObject): String {
        val method = args.optString("method", "auto").trim().lowercase(Locale.ROOT).ifBlank { "auto" }
        if (method != "auto" && method != "clipboard") {
            return errorResult("INVALID_ARGUMENT", "method 只能是 auto 或 clipboard")
        }
        return deviceController.pasteText(
            text = args.requiredText("text"),
            displayId = currentActiveDisplayId(),
            viaClipboard = method == "clipboard",
        )
    }

    fun pressKey(args: JSONObject): String =
        deviceController.pressKey(args.optString("button"), currentActiveDisplayId())

    fun waitMs(args: JSONObject): String =
        deviceController.waitMs(args.optInt("duration_ms", 1_000))

    fun waitForText(args: JSONObject): String =
        deviceController.waitForText(
            text = args.requiredText("text"),
            timeoutMs = args.optInt("timeout_ms", 10_000),
            includeDesc = args.optBoolean("include_desc", true),
            matchMode = args.optString("match", "contains"),
            displayId = currentActiveDisplayId(),
            textWindow = AgentScreenObservationContract.textWindow(args, single = true),
        )

    fun waitForPackage(args: JSONObject): String =
        deviceController.waitForPackage(
            packageName = args.optString("package_name"),
            timeoutMs = args.optInt("timeout_ms", 10_000),
            displayId = currentActiveDisplayId(),
        )

    fun openSystemPanel(args: JSONObject): String {
        if (requireVirtualDisplay() || CanvasRoutingPolicy.isVirtualDisplay(activeDisplayId())) {
            return JSONObject().put("ok", false).put("code", "SYSTEM_ACTION_REQUIRES_MAIN")
                .put("message", context.getString(io.github.mangi.eta.R.string.maple_virtual_system_action_main)).toString()
        }
        clearObservation()
        setActiveDisplayId(Display.DEFAULT_DISPLAY)
        return deviceController.openSystemPanel(args.optString("panel"))
    }

    private fun currentActiveDisplayId(): Int {
        val id = activeDisplayId()
        if (requireVirtualDisplay() && !CanvasRoutingPolicy.isVirtualDisplay(id)) throw ActiveDisplayUnavailableException()
        if (!CanvasRoutingPolicy.isVirtualDisplay(id)) return Display.DEFAULT_DISPLAY
        val vd = VirtualDisplayController.snapshots.value
        return if (vd.active && vd.displayId == id && VirtualDisplayController.isSessionAlive(id)) {
            id
        } else {
            clearObservation()
            throw ActiveDisplayUnavailableException()
        }
    }

    private fun publishObservation(observation: PublishedObservation) {
        checkCancellation()
        publishedObservation.set(observation)
        PhoneObservationRegistry.publish(observation.elements)
        if (isClosed() || Thread.currentThread().isInterrupted) {
            publishedObservation.compareAndSet(observation, PublishedObservation())
            throw AgentRunCancelledException()
        }
    }

    /**
     * 坐标系必须显式声明。旧版按"上一次观察是否带截图"隐式切换默认值，模型无从得知，
     * 经常把截图像素当成屏幕像素；缺省时直接报参数错误，让模型在下一步改正。
     */
    private fun convertPoint(
        x: Int,
        y: Int,
        coordinateSpace: String,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): ScreenPoint {
        val latest = publishedObservation.get()
        val space = latest.coordinateSpace
        if (mapleDive) {
            val window = latest.windowId?.let {
                AgentAccessibilityService.current()?.observeNodeSnapshot(1, displayId, includeNodes = false)?.window
            }
            if (latest.displayId != displayId || latest.dimensions != deviceController.screenDimensions(displayId) ||
                latest.windowId != null && (window?.windowId != latest.windowId || window.packageName != latest.packageName)) {
                clearObservation()
                throw InvalidToolArgumentException("屏幕尺寸、方向或窗口已改变，请重新观察后定位")
            }
        }
        val requestedSpace = coordinateSpace.trim().lowercase(Locale.ROOT)
        if (requestedSpace.isBlank()) {
            throw InvalidToolArgumentException(
                "缺少 coordinate_space：看截图定位用 normalized（0–999），坐标来自 ui_nodes 用 screen",
            )
        }
        if (requestedSpace == "normalized") {
            if (x !in 0..NORMALIZED_MAX || y !in 0..NORMALIZED_MAX) {
                throw InvalidToolArgumentException("normalized 坐标必须在 0–$NORMALIZED_MAX 之间：($x,$y)")
            }
            val (width, height) = space?.let { it.screenWidth to it.screenHeight }
                ?: deviceController.screenDimensions(displayId)
            return ScreenPoint(
                x = normalizedPixel(x, width),
                y = normalizedPixel(y, height),
            )
        }
        if (requestedSpace == "screen") {
            val (width, height) = space?.let { it.screenWidth to it.screenHeight }
                ?: deviceController.screenDimensions(displayId)
            if (x !in 0 until width || y !in 0 until height) {
                throw InvalidToolArgumentException(
                    "屏幕坐标超出范围：($x,$y) not in ${width}x$height",
                )
            }
            return ScreenPoint(x, y)
        }
        if (requestedSpace != "screenshot") {
            throw InvalidToolArgumentException("coordinate_space 只能是 normalized、screen 或 screenshot")
        }
        if (space == null) {
            throw InvalidToolArgumentException(
                "最近一次观察没有附图，没有 screenshot 坐标系；看截图定位请用 normalized，或先带截图重新观察",
            )
        }
        val point = runCatching { space.fromScreenshot(x, y) }
            .getOrElse { throwable ->
                throw InvalidToolArgumentException(
                    throwable.message ?: "截图坐标超出范围",
                )
            }
        return ScreenPoint(point.x, point.y)
    }

    private fun requireElementObservation(
        args: JSONObject,
    ): RootShellDeviceController.ElementObservation? {
        val current = publishedObservation.get().elements ?: return null
        val requestedId = args.optString("observation_id").trim()
        return current.takeIf {
            ObservationReferencePolicy.validate(current.id, requestedId) ==
                ObservationReferencePolicy.Status.MATCH
        }
    }

    private fun observationError(args: JSONObject): String {
        val current = publishedObservation.get().elements
        val requestedId = args.optString("observation_id").trim()
        return when (ObservationReferencePolicy.validate(current?.id, requestedId)) {
            ObservationReferencePolicy.Status.NO_OBSERVATION ->
                errorResult("NO_OBSERVATION", "请先调用 observe_screen 获取 UI 节点")
            ObservationReferencePolicy.Status.ID_REQUIRED -> errorResult(
                "OBSERVATION_ID_REQUIRED",
                "节点动作必须携带同一次 observe_screen 返回的 observation_id",
            )
            ObservationReferencePolicy.Status.STALE -> errorResult(
                "STALE_OBSERVATION",
                "observation_id=$requestedId 已过期；当前为 ${current?.id}，请重新观察屏幕",
            )
            ObservationReferencePolicy.Status.MATCH -> errorResult(
                "OBSERVATION_ERROR",
                "观察快照状态异常，请重新观察屏幕",
            )
        }
    }

    /** 手势经过状态胶囊时让它暂时穿透并淡出；在虚拟屏内操作时不干扰物理屏胶囊。 */
    private fun <T> clearOverlay(displayId: Int, vararg points: ScreenPoint, gesture: () -> T): T {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            return gesture()
        }
        val area = Rect(
            points.minOf { it.x },
            points.minOf { it.y },
            points.maxOf { it.x } + 1,
            points.maxOf { it.y } + 1,
        )
        return AgentOverlayClearance.around(area) {
            checkCancellation()
            gesture()
        }
    }

    private fun showTap(x: Int, y: Int, displayId: Int = Display.DEFAULT_DISPLAY) {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            VirtualDisplayController.emitTapEffect(x, y, longPress = false)
        } else {
            GestureIndicator.showTap(context, x, y)
        }
    }

    private fun showLongPress(
        x: Int,
        y: Int,
        durationMs: Int,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ) {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            VirtualDisplayController.emitTapEffect(x, y, longPress = true, durationMs = durationMs)
        } else {
            GestureIndicator.showLongPress(context, x, y, durationMs)
        }
    }

    private fun showSwipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Int,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ) {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            VirtualDisplayController.emitSwipeEffect(x1, y1, x2, y2, durationMs, isScrollAction = false)
        } else {
            GestureIndicator.showSwipe(context, x1, y1, x2, y2, durationMs)
        }
    }

    private fun showScroll(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Int,
        isNodeAction: Boolean,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ) {
        if (CanvasRoutingPolicy.isVirtualDisplay(displayId)) {
            VirtualDisplayController.emitSwipeEffect(x1, y1, x2, y2, durationMs, isScrollAction = isNodeAction)
        } else {
            GestureIndicator.showScroll(context, x1, y1, x2, y2, durationMs, isNodeAction)
        }
    }

    // JSONObject.getInt 会把 0.52 之类的小数截成 0，甚至将溢出值绕回屏幕内。
    private fun JSONObject.coordinate(name: String): Int =
        optNullableInt(name) ?: throw InvalidToolArgumentException("$name 必须是整数")

    private fun JSONObject.optNullableInt(name: String): Int? =
        if (isNull(name)) null else opt(name)?.toString()?.toIntOrNull()
            ?: throw InvalidToolArgumentException("$name 必须是整数")

    private fun errorResult(code: String, message: String): String =
        JSONObject()
            .put("ok", false)
            .put("code", code)
            .put("message", message)
            .toString()

    private data class ScreenPoint(val x: Int, val y: Int)

    private fun RootShellDeviceController.Observation.snapshot(generation: Long?): PublishedObservation {
        val metadata = JSONObject(content)
        val focus = metadata.optJSONObject("focus")
        val screen = metadata.optJSONObject("screen")
        return PublishedObservation(
            elements = elementObservation,
            coordinateSpace = coordinateSpace,
            generation = generation.takeIf { metadata.optBoolean("ok") },
            displayId = metadata.optInt("display_id", Display.DEFAULT_DISPLAY),
            dimensions = screen?.let { it.optInt("width") to it.optInt("height") }
                ?: coordinateSpace?.let { it.screenWidth to it.screenHeight },
            windowId = focus?.optNullableInt("window_id"),
            packageName = focus?.optString("package"),
        )
    }

    private data class PublishedObservation(
        val elements: RootShellDeviceController.ElementObservation? = null,
        val coordinateSpace: RootShellDeviceController.CoordinateSpace? = null,
        val generation: Long? = null,
        val displayId: Int? = null,
        val dimensions: Pair<Int, Int>? = null,
        val windowId: Int? = null,
        val packageName: String? = null,
    )
}

/** 缺少 index 时不猜多个编辑框，也不覆盖未聚焦的已有内容。最终写入仍走快照身份复核。 */
internal fun RootShellDeviceController.ElementObservation.diveEditor(): RootShellDeviceController.UiNode? {
    if (truncated || packageName.isBlank()) return null
    val fields = nodes.filter { it.editable }
    val target = fields.singleOrNull { it.focused } ?: fields.singleOrNull() ?: return null
    return target.takeIf { it.enabled && !it.password && it.packageName == packageName &&
        (it.focused || it.text.isEmpty()) }
}

internal fun normalizedPixel(value: Int, extent: Int): Int =
    ((value.toLong() * (extent - 1) + NORMALIZED_MAX / 2) / NORMALIZED_MAX).toInt()

private val AFTER_ACTION_OPTIONS = AgentScreenObservationContract.Options(
    includeScreenshot = false,
    includeUiTree = true,
    maxNodes = 30,
)
private val PLAN_ACTION_OPTIONS = AFTER_ACTION_OPTIONS.copy(maxNodes = AgentScreenObservationContract.MAX_MAX_NODES)

/** 归一化坐标上界：0–999，与主流 GUI 模型的输出习惯一致。 */
private const val NORMALIZED_MAX = 999
