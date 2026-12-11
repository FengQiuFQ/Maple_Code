package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.agent.model.format.AgentFileReference
import io.github.mangi.eta.data.repository.ConversationBranchBoundary
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.branchMessageOutline

internal data class AgentChatMetadata(
    val finalResultMessageIds: Set<String>,
    val turnFileReferences: Map<String, List<AgentFileReference>>,
    val branchMessageIds: Set<String>,
    val streamingMessageIds: Set<String>,
)

/**
 * 正文 token、耗时与统计变化不会改变轮次边界。只在影响边界的字段改变时重建元数据，
 * 避免每个 token 都为所有历史消息分配分支概要、文件列表和 ID 集合。
 * 仅保留最近一份输入，替换正文后即可释放旧内容。
 */
internal class AgentChatMetadataCache {
    private var previousMessages: List<AgentChatMessageUi> = emptyList()
    private var previousStreaming = false
    private var metadata: AgentChatMetadata? = null

    fun resolve(messages: List<AgentChatMessageUi>, isStreaming: Boolean): AgentChatMetadata {
        val cached = metadata
        val reusable = cached != null && previousStreaming == isStreaming &&
            hasSameMetadataInputs(previousMessages, messages)
        previousMessages = messages
        previousStreaming = isStreaming
        if (reusable) return checkNotNull(cached)

        return AgentChatMetadata(
            finalResultMessageIds = resolveFinalResultMessageIds(messages, isStreaming),
            turnFileReferences = resolveTurnFileReferences(messages, isStreaming),
            branchMessageIds = ConversationBranchBoundary.eligibleMessageIds(
                messages.branchMessageOutline(), running = isStreaming,
            ),
            streamingMessageIds = messages.mapNotNullTo(mutableSetOf()) { message ->
                when (message) {
                    is AgentMessageUi -> message.id.takeIf { message.isStreaming }
                    is ThinkingMessageUi -> message.id.takeIf { message.isStreaming }
                    else -> null
                }
            },
        ).also { metadata = it }
    }

    private fun hasSameMetadataInputs(
        previous: List<AgentChatMessageUi>,
        next: List<AgentChatMessageUi>,
    ): Boolean {
        if (previous === next) return true
        if (previous.size != next.size) return false
        return previous.indices.all { index ->
            val before = previous[index]
            val after = next[index]
            when {
                before === after -> true
                before.id != after.id || before.javaClass != after.javaClass -> false
                before is AgentMessageUi && after is AgentMessageUi ->
                    before.isStreaming == after.isStreaming &&
                        (before.isStreaming || before.content.isBlank() == after.content.isBlank())
                before is ThinkingMessageUi && after is ThinkingMessageUi -> before.isStreaming == after.isStreaming
                before is ToolActivityMessageUi && after is ToolActivityMessageUi ->
                    before.status == after.status && before.command == after.command
                before is SystemNoticeMessageUi && after is SystemNoticeMessageUi -> before.code == after.code
                else -> true
            }
        }
    }
}
