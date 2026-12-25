package io.github.mangi.eta.agent.voice

import android.content.Context
import android.content.Intent
import android.provider.Settings
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.artseek.ArtseekRuntime
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.core.AndroidAgentLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 只有输入栏真正挂载后才标记为活动。操作前临时让出窗口不结束会话。 */
internal object MapleDiveEntry {
    const val CAPTION_INTERVAL_MS = 16L

    private val session = MutableStateFlow(false)
    val active = session.asStateFlow()

    fun missingPermission(context: Context): Int? = when {
        !AgentAccessibilityService.isAvailable() -> R.string.maple_dive_accessibility_required
        !Settings.canDrawOverlays(context) -> R.string.maple_dive_overlay_permission
        else -> null
    }

    fun open(context: Context) {
        context.startService(
            Intent(context, EtaAssistantOverlayService::class.java)
                .setAction(EtaAssistantOverlayService.ACTION_MAPLE_DIVE),
        )
    }

    fun setActive(value: Boolean) {
        session.value = value
    }

    fun prepareObservation(context: Context) {
        if (MapleDiveSettingsStore.current(context).artseekEnabled) ArtseekRuntime.prepare(context)
    }

    // 隐藏输入框时，聊天本身拥有完整会话。只投影本轮回答，不转发 prompt、推理或工具内容。
    data class Caption(val runId: String, val text: String = "", val complete: Boolean = false, val round: Int = 0)
    private val projection = MutableStateFlow<Caption?>(null)
    val mirror = projection.asStateFlow()

    fun startMirror(appContext: Context, runId: String) {
        if (missingPermission(appContext) != null) return
        prepareObservation(appContext)
        projection.value = Caption(runId)
        try {
            appContext.startService(
                Intent(appContext, EtaAssistantOverlayService::class.java)
                    .setAction(EtaAssistantOverlayService.ACTION_DIVE_MIRROR),
            )
        } catch (e: RuntimeException) {
            clearMirror(runId)
            AndroidAgentLogger.warn("MapleDive caption unavailable: ${e.javaClass.simpleName}")
        }
    }

    fun isMirroring(runId: String): Boolean = projection.value?.runId == runId

    // 工具事件不是一次新回答。保留正文到新文本到达，只有重试或用户改口才撤下旧内容。
    fun clearsCaption(event: AgentEvent): Boolean = when (event) {
        is AgentEvent.ModelRetryScheduled, is AgentEvent.UserSupplementReceived -> true
        else -> false
    }

    fun textRound(event: AgentEvent): Int? = when (event) {
        is AgentEvent.AssistantBlockDelta -> event.round.takeIf { event.kind == AgentEvent.AssistantBlockKind.TEXT }
        is AgentEvent.AssistantBlockEnd -> event.round.takeIf { event.kind == AgentEvent.AssistantBlockKind.TEXT }
        else -> null
    }

    fun mirrorText(runId: String, content: String, round: Int = 0) {
        projection.update { current ->
            if (current?.runId == runId && !current.complete) current.copy(text = content, round = round) else current
        }
    }

    fun finishMirror(context: Context, runId: String, result: AgentRuntimeWire.RunResult) {
        projection.update { current ->
            if (current?.runId != runId || result.runId != runId || current.complete) current
            else current.copy(text = answer(context, result, current.text), complete = true)
        }
    }

    fun answer(context: Context, result: AgentRuntimeWire.RunResult, streamed: String = ""): String = when {
        result.ok && !result.showCaption -> ""
        result.ok -> result.content.ifBlank { streamed.ifBlank { context.getString(R.string.system_notice_empty_result) } }
        result.error == "eta_status:stopped" || result.error == "Stopped" || result.error == "已停止" ->
            context.getString(R.string.runtime_err_stopped)
        result.error.isNullOrBlank() || result.error.startsWith("eta_status:") ->
            context.getString(R.string.system_notice_runtime_failed)
        else -> result.error
    }

    fun clearMirror(runId: String) {
        projection.update { if (it?.runId == runId) null else it }
    }
}
