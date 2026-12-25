package io.github.mangi.eta.ui.model

import androidx.compose.runtime.Immutable
import io.github.mangi.eta.agent.goal.ConversationTaskState
import io.github.mangi.eta.agent.model.AgentFileReference
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionnaire
import io.github.mangi.eta.agent.question.UserQuestionReply
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.ui.components.RoleplayChatUi

@Immutable
internal data class AgentChatUiState(
    val messages: List<AgentChatMessageUi>,
    val history: List<AgentModelClient.ConversationMessage> = emptyList(),
    // 完整脱敏历史独立于模型投影；摘要替换 history 时不覆盖 journal。
    val journal: List<AgentModelClient.ConversationMessage> = emptyList(),
    val input: String,
    val isStreaming: Boolean,
    val isCompacting: Boolean = false,
    val thinkingEnabled: Boolean,
    val reasoningEffort: ReasoningEffort = ReasoningEffort.fromLegacy(thinkingEnabled),
    val availableReasoningEfforts: List<ReasoningEffort> = emptyList(),
    val pendingImages: List<PendingImageUi> = emptyList(),
    val pendingFileReferences: List<PendingFileReferenceUi> = emptyList(),
    val queuedMessages: List<QueuedMessageUi> = emptyList(),
    val questionDrafts: Map<String, UserQuestionDraftUi> = emptyMap(),
    val inputSyncVersion: Int = 0,
    val focusInputOnSync: Boolean = true,
    val appliedRuntimeRunIds: List<String> = emptyList(),
    val messageEdit: MessageEditUiState? = null,
    val roleplay: RoleplayBinding? = null,
    val roleplayMessages: RoleplayMessageState = RoleplayMessageState(),
    val replyVersions: Map<String, ReplyVersions<ReplyTail>> = emptyMap(),
    /** 窗口外但参与正文修订的同批消息原文；仅按需加载，不写入会话元数据。 */
    val roleplayOriginalContents: Map<String, String> = emptyMap(),
    /** 会话最近一次发送使用的本地 Model.id；null 表示尚未绑定，跟随默认模型。 */
    val modelId: String? = null,
    /** 未打开的会话仅保留侧栏预览，不能把占位状态写回消息和上下文。 */
    val isConversationLoaded: Boolean = true,
    /** 当前展示窗口首条消息的持久化 sort_index，保存只更新这一位置之后的后缀。 */
    val messageStartIndex: Int = 0,
    val hasEarlierMessages: Boolean = false,
    val conversationCharacterId: String? = null,
    val conversationCharacterName: String? = null,
    val conversationCharacterAvatarPath: String? = null,
    /**
     * Ultra：本会话的 run 用模型最高思考档、开放子代理并带编排指令。与 [reasoningEffort] 分开保存，
     * 不扩展 ReasoningEffort 这一协议枚举；开启时 [reasoningEffort] 恒为当前模型的最高档。
     */
    val ultraMode: Boolean = false,
    /** 目标模式已开启：下一条发出的消息成为本会话的目标。只在内存里保留，发出后自动关闭。 */
    val goalModeArmed: Boolean = false,
    /** 下一条正常发送的消息使用 MapleDive；只保留在草稿与排队状态中。 */
    val mapleDiveArmed: Boolean = false,
    /** 未绑定会话的轮数设置；首次发送时写入该会话的 ConversationTaskRepository。 */
    val draftGoalMaxContinuations: Int = ConversationTaskState.DEFAULT_MAX_CONTINUATIONS,
) {
    val canCompactContext: Boolean get() = !isStreaming && messageEdit == null && history.any {
        !it.contextSummary && (it.role == "assistant" || it.role == "tool")
    }
}

@Immutable
internal data class ReplyTail(
    val messages: List<AgentChatMessageUi>,
    val journal: List<AgentModelClient.ConversationMessage>,
    val compactedHistory: List<AgentModelClient.ConversationMessage>?,
)

/** 当前版本保存在正常消息与检查点中；重新生成期间先将它也放入备选列表，成功后才切换。 */
@kotlinx.serialization.Serializable
internal data class ReplyVersions<T>(
    val selected: Int = 0,
    val alternatives: List<T> = emptyList(),
    val pendingRunId: String? = null,
) {
    fun <R> map(transform: (T) -> R) = ReplyVersions(selected, alternatives.map(transform), pendingRunId)
}

@Immutable
sealed interface AgentChatMessageUi {
    val id: String
}

@Immutable
data class UserMessageUi(
    override val id: String,
    val content: String,
    val images: List<String> = emptyList(),
    val isEdited: Boolean = false,
    /** Original send time; zero means an older/imported message has no recorded timestamp. */
    val sentAtMillis: Long = 0L,
) : AgentChatMessageUi

@Immutable
data class MessageSourceUi(
    val url: String,
    val title: String = "",
)

@Immutable
data class AgentMessageUi(
    override val id: String,
    val content: String,
    val isStreaming: Boolean = false,
    val renderMarkdown: Boolean = true,
    val usage: TokenUsageUi? = null,
    val characterEditable: Boolean = false,
    val candidateCount: Int = 1,
    val selectedCandidate: Int = 0,
    val sources: List<MessageSourceUi> = emptyList(),
) : AgentChatMessageUi

enum class SystemNoticeCode(val wireValue: String) {
    Stopped("stopped"),
    EmptyResult("empty_result"),
    RuntimeFailed("runtime_failed"),
    ModelRetry("model_retry"),
    ContextCompaction("context_compaction"),
    GoalContinued("goal_continued"),
    BackgroundSubagentsReturned("background_subagents_returned"),
    Interrupted("interrupted");

    companion object {
        fun fromWireValue(value: String): SystemNoticeCode? = entries.firstOrNull {
            it.wireValue == value
        }
    }
}

/** Maple_Code 自己生成的消息只保存稳定状态码，展示时再按当前语言解析。 */
@Immutable
data class SystemNoticeMessageUi(
    override val id: String,
    val code: SystemNoticeCode,
    val detail: String? = null,
    val contextTokens: Int? = null,
    /** 仅运行期存在的进行中标记，不随消息持久化；恢复的历史通知始终视为已结束。 */
    val running: Boolean = false,
    val usage: TokenUsageUi? = null,
    val archiveId: String = "",
    val tokensBefore: Int? = null,
    /**
     * 模型重试提示：第几次、共几次，以及下一次请求发出的时刻（elapsedRealtime）。
     * 只在运行期存在，供提示框实时倒计时；为 0 表示没有这些信息，只显示 [detail]。
     */
    val retryAttempt: Int = 0,
    val retryMaxAttempts: Int = 0,
    val retryAtElapsedMs: Long = 0L,
    /** 倒计时刷新只替换等待说明，错误详情保持可见；持久化的完整内容在 [detail]。 */
    val retryErrorDetail: String = "",
    /** 运行失败于余额用尽：错误框多一个“去充值 / 换用 Maple_AI”。随消息保存，重新打开会话后按钮仍在。 */
    val balanceExhausted: Boolean = false,
) : AgentChatMessageUi

@Immutable
data class TokenUsageUi(
    val contextTokens: Int? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val reasoningTokens: Int? = null,
    val cachedTokens: Int? = null,
    val cacheWriteTokens: Int? = null,
    val requestKind: String? = null,
    val stepCount: Int? = null,
    val llmMs: Long? = null,
    val toolMs: Long? = null,
    val ttftMs: Long? = null,
    val ttftSteps: Int? = null,
    val decodeMs: Long? = null,
    val decodeTokens: Int? = null,
) {
    val isEmpty: Boolean
        get() = contextTokens == null &&
            inputTokens == null &&
            outputTokens == null &&
            reasoningTokens == null &&
            cachedTokens == null &&
            cacheWriteTokens == null &&
            stepCount == null &&
            llmMs == null &&
            toolMs == null &&
            ttftMs == null &&
            ttftSteps == null &&
            decodeMs == null &&
            decodeTokens == null

    val hasPerformanceStats: Boolean
        get() = (llmMs != null && llmMs > 0L) ||
            (toolMs != null && toolMs > 0L) ||
            (ttftMs != null && (ttftSteps ?: 1) > 0) ||
            (decodeMs != null && decodeMs > 0L && (decodeTokens ?: outputTokens ?: 0) > 0)
}

@Immutable
data class ThinkingMessageUi(
    override val id: String,
    val content: String,
    val isStreaming: Boolean,
    val elapsedSeconds: Int? = null,
    val collapsed: Boolean = false,
    /** 本进程单调时钟起点，仅用于流式计时，不随会话持久化。 */
    val startedAtElapsedMs: Long? = null,
) : AgentChatMessageUi

/**
 * 首页的 Run trace 入口卡片：展示 Agent 当前可调用的能力分组。
 */
@Immutable
data class RunTraceMessageUi(
    override val id: String,
    val capabilities: List<CapabilityUi>,
) : AgentChatMessageUi

@Immutable
data class CapabilityUi(
    val title: String,
    val items: List<String>,
)

/**
 * 工具调用摘要：出现在消息流中，显示当前/最近一步调用了哪些工具。
 */
@Immutable
data class ToolSummaryMessageUi(
    override val id: String,
    val tools: List<String>,
) : AgentChatMessageUi

@Immutable
data class ToolActivityMessageUi(
    override val id: String,
    val toolName: String,
    val status: ToolActivityStatusUi,
    val argumentsSummary: String,
    val command: String? = null,
    val resultSummary: String? = null,
    val imageCount: Int = 0,
    val preparation: ToolPreparationUi? = null,
    /** 写文件工具参数生成中的路径与行数；从准备阶段带到执行与结束，只在本次运行内存在，不保存。 */
    val writeProgress: io.github.mangi.eta.agent.model.format.AgentFileWriteProgress? = null,
    /**
     * 这条工具活动接替的参数准备占位的 id。时间线用它作为条目身份，准备 → 执行 → 结束
     * 始终是同一行，过渡连续而不是整行重建；不保存。
     */
    val slotId: String? = null,
    /** 插件工具返回的独立展示快照；不参与模型上下文，历史回放不重新执行插件。 */
    val presentationJson: String? = null,
) : AgentChatMessageUi

/** 参数生成期间的轻量进度；不保存参数正文，也不代表工具已经执行。 */
@Immutable
data class ToolPreparationUi(
    val blockIndex: Int,
    val callId: String? = null,
    val receivedChars: Long = 0,
    val startedAtElapsedMs: Long,
)

enum class ToolActivityStatusUi {
    Running,
    Success,
    Failed,
    Unknown,
}

@Immutable
internal data class UserQuestionDraftUi(
    val activeQuestionId: String? = null,
    val answers: Map<String, UserQuestionAnswerDraftUi> = emptyMap(),
    val submitting: Boolean = false,
    val error: io.github.mangi.eta.agent.question.QuestionAnswerStatus? = null,
) {
    fun forQuestion(questionId: String): UserQuestionAnswerDraftUi = answers[questionId] ?: UserQuestionAnswerDraftUi()

    fun navigate(request: UserQuestionnaire, questionId: String): UserQuestionDraftUi =
        if (submitting || request.questions.none { it.id == questionId }) this else copy(activeQuestionId = questionId)

    fun toggleOption(request: UserQuestionnaire, questionId: String, optionId: String): UserQuestionDraftUi {
        if (submitting) return this
        val question = request.questions.find { it.id == questionId } ?: return this
        if (question.options.none { it.id == optionId }) return this
        val draft = forQuestion(questionId)
        return copy(answers = answers + (questionId to draft.copy(
            selectedOptionIds = question.toggle(draft.selectedOptionIds, optionId),
        )), error = null)
    }

    fun focusCustomAnswer(request: UserQuestionnaire, questionId: String): UserQuestionDraftUi {
        if (submitting || (activeQuestionId ?: request.questions.first().id) != questionId) return this
        if (request.questions.none { it.id == questionId && it.allowCustomAnswer }) return this
        val answer = forQuestion(questionId)
        if (answer.selectedOptionIds.isEmpty()) return this
        return copy(answers = answers + (questionId to answer.copy(selectedOptionIds = emptyList())), error = null)
    }

    fun withCustomText(request: UserQuestionnaire, questionId: String, text: String): UserQuestionDraftUi {
        if (submitting || request.questions.none { it.id == questionId && it.allowCustomAnswer }) return this
        return copy(answers = answers + (questionId to forQuestion(questionId).copy(
            customText = text.take(UserQuestion.MAX_CUSTOM_CHARS),
        )), error = null)
    }

    fun replies(request: UserQuestionnaire): List<UserQuestionReply> = request.questions.map { question ->
        val draft = forQuestion(question.id)
        UserQuestionReply(question.id, draft.selectedOptionIds, draft.customText)
    }
}

@Immutable
internal data class UserQuestionAnswerDraftUi(
    val selectedOptionIds: List<String> = emptyList(),
    val customText: String = "",
)

/**
 * 建议语 chip 行。
 */
@Immutable
data class SuggestionChipsMessageUi(
    override val id: String,
    val prompts: List<String>,
) : AgentChatMessageUi

@Immutable
data class PendingImageUi(
    val id: String,
    val uri: String,
    val dataUrl: String,
    val mimeType: String,
)

@Immutable
data class PendingFileReferenceUi(
    val id: String,
    val reference: AgentFileReference,
)

@Immutable
internal data class QueuedMessageUi(
    val id: String,
    val content: String,
    val pendingImages: List<PendingImageUi> = emptyList(),
    val pendingFileReferences: List<PendingFileReferenceUi> = emptyList(),
    val immediateInterrupt: Boolean = false,
    val mapleDive: Boolean = false,
) {
    val canSteer: Boolean get() = !mapleDive
}

@Immutable
data class MessageEditUiState(
    val targetMessageId: String,
    val previousInput: String,
    val previousImages: List<PendingImageUi>,
    val previousFileReferences: List<PendingFileReferenceUi>,
    val hasLaterTurns: Boolean,
    val preserveFollowingMessages: Boolean = false,
)

/** 角色对话在界面上的身份投影；普通对话返回 null。 */
internal fun AgentChatHomeUiState.roleplayChatUi(): RoleplayChatUi? = roleplay?.let {
    RoleplayChatUi(characterName = it.characterName, avatarPath = it.avatarPath, userName = it.userName)
}
