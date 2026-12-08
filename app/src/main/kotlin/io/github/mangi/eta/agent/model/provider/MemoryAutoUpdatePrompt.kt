package io.github.mangi.eta.agent.model.provider

/** 设置里开启“记忆自动更新”时附加到系统上下文的说明；记忆工具本身不变。 */
internal object MemoryAutoUpdatePrompt {
    val INSTRUCTION = """
        <memory_auto_update>
        用户已开启记忆自动更新。在完成本次任务、给出最终回复之前，检查本轮对话里是否出现了值得长期保留的信息
        （用户的偏好、身份背景、长期目标、反复使用的约定、对你做法的纠正）。有则用记忆工具新增或修改对应条目，
        已过时或被用户否定的条目一并更新；没有则不要改动记忆。不要把一次性的任务细节、临时文件内容或敏感凭据写入记忆。
        </memory_auto_update>
    """.trimIndent()

    fun extend(extraSystemContext: String, enabled: Boolean): String {
        if (!enabled) return extraSystemContext
        return if (extraSystemContext.isBlank()) INSTRUCTION else extraSystemContext.trimEnd() + "\n\n" + INSTRUCTION
    }
}
