package io.github.mangi.eta.agent.runtime

/**
 * Ultra 轮次追加到系统上下文的编排指引。
 *
 * 只在入口请求标记了 Ultra 且本轮确实开放了子代理委派时注入；子代理自己的轮次不带这段指引。
 * 带原生 `ultra` 档的 GPT 型号由思考强度承担 Ultra，运行时不注入；服务端不接受 `ultra` 时，
 * 请求层改发最高档并把这段指引作为系统消息补上（见 NativeUltraEffort）。
 * 指引位于系统前缀，会话内切换 Ultra 时提示缓存会失效一次，属预期行为。
 */
internal object AgentUltraGuidance {
    const val SYSTEM_GUIDANCE: String =
        "Ultra 编排：简单请求直接处理。复杂任务先明确交付物、约束和依赖；用户只要求分析时，委派也限于分析。\n" +
            "- 自己推进决定下一步的主线。仅在能节省时间或独立核验关键假设时委派；可并行的 subagent 调用在同一轮连续发出，明确各自的输入、范围和所需证据，避免多人同时改同一文件。\n" +
            "- 不影响下一步的耗时任务可设 run_in_background=true，继续处理其余工作。后台结果会自动送达，不重复派发。\n" +
            "- 主动核对关键结论和实际交付物。结果冲突时查原始证据，补齐遗漏，再按用户要求统一答复；区分已核实的结果与待确认事项。"
}
