package io.github.mangi.eta.ui.model

import io.github.mangi.eta.data.model.ReasoningEffort

sealed interface AgentHomeAction {
    data object LoadEarlierMessages : AgentHomeAction
    data class HistoryViewportChanged(val atLatest: Boolean) : AgentHomeAction
    data object RetryConversationLoad : AgentHomeAction
    data object CompactContext : AgentHomeAction
    data class ReasoningEffortChanged(val effort: ReasoningEffort) : AgentHomeAction
    data class UltraModeChanged(val enabled: Boolean) : AgentHomeAction
    data class GoalModeArmedChanged(val armed: Boolean) : AgentHomeAction
    data class MapleDiveArmedChanged(val armed: Boolean) : AgentHomeAction
    data class DraftGoalMaxContinuationsChanged(val limit: Int) : AgentHomeAction
    /** 把子代理工具行 [messageId] 对应的前台子代理转到后台。 */
    data class MoveSubagentToBackground(val messageId: String) : AgentHomeAction
    data class QuestionOptionToggled(val messageId: String, val questionId: String, val optionId: String) : AgentHomeAction
    data class QuestionCustomAnswerFocused(val messageId: String, val questionId: String) : AgentHomeAction
    data class QuestionCustomTextChanged(val messageId: String, val questionId: String, val text: String) : AgentHomeAction
    data class QuestionPageChanged(val messageId: String, val questionId: String) : AgentHomeAction
    data class SubmitQuestionAnswer(val messageId: String, val questionId: String, val customText: String) : AgentHomeAction
    /** 余额不足错误卡片上的按钮：重新打开去充值 / 换用 Maple_AI 的提示。 */
    data object OpenBalancePrompt : AgentHomeAction
    data class ModelSelected(val modelId: String) : AgentHomeAction
    data class SubmitMessage(val text: String) : AgentHomeAction
    data class InterruptAndSubmitMessage(val text: String) : AgentHomeAction
    data class SteerQueuedMessage(val id: String) : AgentHomeAction
    data class RecallQueuedMessage(val id: String, val currentDraftText: String) : AgentHomeAction
    data class RemoveQueuedMessage(val id: String) : AgentHomeAction
    data object StopRun : AgentHomeAction
    data class ImageAttached(val uri: String) : AgentHomeAction
    data class RemoveImage(val id: String) : AgentHomeAction
    data class FilesAttached(val uris: List<String>) : AgentHomeAction
    data class FolderAttached(val uri: String) : AgentHomeAction
    data class FilePathAttached(val path: String) : AgentHomeAction
    data class RemoveFileReference(val id: String) : AgentHomeAction
    data class EditMessage(val id: String) : AgentHomeAction
    data object CancelMessageEdit : AgentHomeAction
    data class DeleteMessage(val id: String) : AgentHomeAction
    data class RegenerateMessage(val id: String) : AgentHomeAction
    data class BranchConversation(val conversationId: String, val messageId: String) : AgentHomeAction
    data class SelectReplyCandidate(val id: String, val index: Int) : AgentHomeAction
    data object OpenTools : AgentHomeAction
    data object OpenSkills : AgentHomeAction
    data object OpenPermissions : AgentHomeAction
    data object OpenSystemEnhance : AgentHomeAction
    data object OpenSettings : AgentHomeAction
    data object OpenBrowser : AgentHomeAction
    data object ExpandRunTrace : AgentHomeAction
    /** 首页接入引导：前往 Maple_AI 账户页登录或处理接入失败。 */
    data object OpenMapleAccount : AgentHomeAction
    /** 首页接入引导：前往模型服务商列表自行添加。 */
    data object OpenModelProviders : AgentHomeAction
    data class OpenModelProvider(val providerId: String) : AgentHomeAction
    data class OpenRecentConversation(val conversationId: String) : AgentHomeAction
}

sealed interface PermissionHealthAction {
    data class OpenItemAction(val itemId: String) : PermissionHealthAction
    data object NavigateBack : PermissionHealthAction
}

sealed interface AgentToolsAction {
    data object OpenEnhancements : AgentToolsAction
    data object OpenPermissions : AgentToolsAction
    data object NavigateBack : AgentToolsAction
    data object OpenBrowser : AgentToolsAction
    data object OpenWebToolsSettings : AgentToolsAction
    data object OpenImageGenSettings : AgentToolsAction
}

sealed interface AgentSkillsAction {
    data object NavigateBack : AgentSkillsAction
    data class ImportZip(val uri: String) : AgentSkillsAction
    data object OpenLibrary : AgentSkillsAction
    data object ConfirmZipReplacement : AgentSkillsAction
    data object CancelZipReplacement : AgentSkillsAction
    data object DismissNotice : AgentSkillsAction
    data class ToggleSkill(val skillId: String, val enabled: Boolean) : AgentSkillsAction
    data class DeleteSkill(val skillId: String) : AgentSkillsAction
    data class ReinstallBuiltin(val skillId: String) : AgentSkillsAction
    data class SelectImportGroup(val groupId: String) : AgentSkillsAction
    data class CreateGroup(val name: String) : AgentSkillsAction
    data class MoveSkill(val skillId: String, val groupId: String) : AgentSkillsAction
    data class MoveGroup(val groupId: String, val offset: Int) : AgentSkillsAction
    data class ToggleGroup(val groupId: String, val enabled: Boolean) : AgentSkillsAction
}

sealed interface AgentSystemEnhanceAction {
    data object NavigateBack : AgentSystemEnhanceAction
    data object RequestRoot : AgentSystemEnhanceAction
    data object RefreshRoot : AgentSystemEnhanceAction
}

sealed interface AgentMemoryAction {
    data object NavigateBack : AgentMemoryAction
    data class ToggleEnabled(val enabled: Boolean) : AgentMemoryAction
    data class DraftChanged(val content: String) : AgentMemoryAction
    data object Save : AgentMemoryAction
    data object Clear : AgentMemoryAction
    data object DismissNotice : AgentMemoryAction
}
