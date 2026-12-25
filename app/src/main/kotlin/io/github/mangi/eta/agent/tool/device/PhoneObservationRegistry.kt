package io.github.mangi.eta.agent.tool.device

import io.github.mangi.eta.agent.device.RootShellDeviceController

/**
 * 最近一次发给模型的元素观察。确认策略据此知道模型要点的是哪个控件（只看控件自身文字判断是否为发送、
 * 删除、付款这类一步），不另做一次屏幕读取。同一时刻只有一个运行持有手机操作权，因此只保留最新一份。
 */
internal object PhoneObservationRegistry {
    @Volatile
    private var latest: RootShellDeviceController.ElementObservation? = null

    fun publish(observation: RootShellDeviceController.ElementObservation?) {
        latest = observation
    }

    fun packageName(): String? = latest?.packageName?.takeIf(String::isNotBlank)

    /** 模型引用的节点；observation_id 不一致时返回 null，不猜测。 */
    fun node(observationId: String?, index: Int?): RootShellDeviceController.UiNode? {
        val current = latest ?: return null
        if (index == null) return null
        if (!observationId.isNullOrBlank() && observationId != current.id) return null
        return current.nodes.firstOrNull { it.index == index }
    }

    /** 在确认策略之前绑定目标。确认期间如果屏幕刷新，执行端会拒绝旧快照。 */
    fun diveInputTarget(observationId: String?): Pair<String, Int>? {
        val current = latest ?: return null
        if (!observationId.isNullOrBlank() && observationId != current.id) return null
        val field = current.diveEditor() ?: return null
        return current.id to field.index
    }

    /** 没有指定 index 的输入写入当前焦点所在的输入框。 */
    fun focusedEditable(): RootShellDeviceController.UiNode? =
        latest?.nodes?.firstOrNull { it.focused && it.editable }
}
