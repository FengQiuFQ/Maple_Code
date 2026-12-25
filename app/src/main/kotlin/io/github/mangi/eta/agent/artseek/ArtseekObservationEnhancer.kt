package io.github.mangi.eta.agent.artseek

import android.content.Context
import android.os.SystemClock
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.device.RootShellDeviceController
import io.github.mangi.eta.agent.model.AgentScreenObservationContract
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import org.json.JSONObject

/** Ephemeral, read-only supplement to an existing observation, never a source of action IDs. */
internal class ArtseekObservationEnhancer(
    private val context: Context,
    private val enabled: () -> Boolean,
) : AutoCloseable {
    private val controller = AgentRunController()

    override fun close() = controller.cancel()

    fun enhance(
        observation: RootShellDeviceController.Observation,
        options: AgentScreenObservationContract.Options,
        targetLabel: String? = null,
    ): RootShellDeviceController.Observation {
        if (!enabled() || !options.includeUiTree) return observation
        val elements = observation.elementObservation ?: return observation
        if (targetLabel.isNullOrBlank() || targetLabel.length > 120) {
            if (elements.nodes.size >= 8) return observation
        } else {
            // 标签只在本地比对，不传给原生进程；补充结构不产生可操作的节点 ID。
            val target = elements.nodes.singleOrNull { it.text == targetLabel || it.desc == targetLabel }
            if (!elements.truncated && target != null && target.enabled && (target.clickable || target.editable)) return observation
        }
        val result = runCatching { JSONObject(observation.content) }.getOrNull() ?: return observation
        if (!result.optBoolean("ok")) return observation
        var supplement = JSONObject().put("available", false)
        try {
            controller.throwIfCancelled()
            val original = elements.accessibilitySnapshot
                ?: throw ArtseekRuntime.Unavailable(context.getString(R.string.maple_dive_artseek_window_unverified))
            val focus = result.optJSONObject("focus")
            if (original.displayId != 0 || focus == null || !focus.optBoolean("focused") ||
                focus.optString("package") != original.packageName || focus.optInt("window_id", -1) != original.windowId
            ) throw ArtseekRuntime.Unavailable(context.getString(R.string.maple_dive_artseek_window_unverified))
            when (val state = ArtseekRuntime.status.value) {
                ArtseekStatus.Idle -> {
                    ArtseekRuntime.probe(context)
                    throw ArtseekRuntime.Unavailable(context.getString(R.string.maple_dive_artseek_checking))
                }
                ArtseekStatus.Checking -> throw ArtseekRuntime.Unavailable(context.getString(R.string.maple_dive_artseek_checking))
                is ArtseekStatus.Unavailable -> throw ArtseekRuntime.Unavailable(state.message)
                is ArtseekStatus.Ready -> Unit
            }
            val originalStamp = original.stamp()
            if (SystemClock.elapsedRealtime() - originalStamp.capturedAtElapsedMs !in 0L..ArtseekProtocol.MAX_OBSERVATION_AGE_MS) {
                throw ArtseekRuntime.Unavailable(context.getString(R.string.maple_dive_artseek_stale))
            }
            val client = ArtseekRuntime.Client(context, controller)
            val response = client.tree(original.packageName)
            val current = AgentAccessibilityService.current()?.observeNodeSnapshot(
                maxNodes = 1,
                displayId = original.displayId,
                timeoutMillis = 300L,
            )?.snapshot
            if (!enabled() || current == null || !originalStamp.matches(current.stamp(), SystemClock.elapsedRealtime())) {
                throw ArtseekRuntime.Unavailable(context.getString(R.string.maple_dive_artseek_stale))
            }
            val screen = result.getJSONObject("screen")
            supplement = ArtseekProtocol.visibleTree(response.getJSONObject("data"), screen.getInt("width"),
                screen.getInt("height"), options.maxNodes)
                .put("available", true).put("source", "native_view_structure")
                .put("package", original.packageName).put("observation_id", original.id)
                .put("display_id", original.displayId).put("backend", client.identity?.kind?.wire)
                .put("uid", client.identity?.uid)
                .put("expires_after_ms", (ArtseekProtocol.MAX_OBSERVATION_AGE_MS -
                    (SystemClock.elapsedRealtime() - original.capturedAtElapsedMs)).coerceAtLeast(0L))
                .put("note", context.getString(R.string.maple_dive_artseek_structure_note))
        } catch (cancelled: AgentRunCancelledException) {
            throw cancelled
        } catch (failure: Exception) {
            supplement.put("message", if (failure is ArtseekRuntime.Unavailable) failure.message
                else context.getString(R.string.maple_dive_artseek_failed))
        }
        result.put("runtime_view", supplement)
        return observation.copy(content = result.toString())
    }

    private fun AgentAccessibilityService.NodeSnapshot.stamp() = ArtseekProtocol.WindowStamp(
        packageName, windowId, displayId, serviceToken, contentGeneration, capturedAtElapsedMs,
    )
}
