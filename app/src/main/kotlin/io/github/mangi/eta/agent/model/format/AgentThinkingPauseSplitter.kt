package io.github.mangi.eta.agent.model.format

/**
 * 思考的显示分段：同一思考块停顿 [PAUSE_MS] 以上再传回的文字另起一行。
 *
 * GPT 一类模型（以及部分中转）把推理摘要按条传回，每条只是一句标题，前后没有标点也没有换行，
 * 直接拼接会连成一整句；逐字流式的推理在句中几乎不会停这么久。按到达停顿换行后，
 * 界面的思考链（按行、按句排成条目）每条各成一项。
 *
 * 只作用于界面与会话记录里的显示文本；回传给模型的推理原文不经过这里。每个思考块一个实例。
 */
internal class AgentThinkingPauseSplitter(private val pauseMs: Long = PAUSE_MS) {
    private var lastAtMs: Long? = null
    private var tail: Char? = null

    /** 返回这段增量的显示文本：停顿之后、上一行还没结束时在前面补一个换行，并去掉行首空格。 */
    fun accept(delta: String, nowMs: Long): String {
        if (delta.isEmpty()) return delta
        val previousAt = lastAtMs
        val paused = previousAt != null && tail != null && nowMs - previousAt >= pauseMs
        // 停顿后先到的只是空格：原样显示，也不刷新到达时间，紧随其后的文字仍按停顿另起一行。
        if (paused && delta.isBlank() && '\n' !in delta) {
            tail = delta.last()
            return delta
        }
        lastAtMs = nowMs
        val body = delta.trimStart(' ', '\t')
        val shown = if (paused && tail != '\n' && !body.startsWith('\n')) "\n$body" else delta
        tail = shown.last()
        return shown
    }

    companion object {
        /** 摘要条目之间通常隔三四秒，逐字流式的增量间隔是几十毫秒。 */
        const val PAUSE_MS = 1_500L
    }
}
