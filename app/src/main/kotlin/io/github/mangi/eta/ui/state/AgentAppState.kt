package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.model.AgentContextSnapshot

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.model.AgentFileReference
import io.github.mangi.eta.agent.model.AgentFileReferencePolicy
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.ConversationTitleGenerator
import io.github.mangi.eta.agent.model.ConversationReferenceCodec
import io.github.mangi.eta.agent.plugin.PluginHooks
import io.github.mangi.eta.agent.plugin.PluginHostContext
import io.github.mangi.eta.agent.plugin.PluginModelCatalog
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.agent.roleplay.CharacterMacros
import io.github.mangi.eta.agent.roleplay.CharacterProfile
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.agent.roleplay.RoleplayMessageLink
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.data.repository.ConversationBranchUnavailable
import io.github.mangi.eta.data.repository.ConversationBranchBoundary
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.CharacterRepository
import io.github.mangi.eta.data.repository.ConversationTaskRepository
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.question.QuestionAnswerStatus
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionnaire
import io.github.mangi.eta.agent.question.UserQuestionSnapshot
import io.github.mangi.eta.agent.runtime.AgentConversationIdentity
import io.github.mangi.eta.agent.runtime.AgentConversationIdentity.archiveConversationId
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.agent.runtime.AgentExecutionService
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.archive.AgentRunArchiveStore
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointStore
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeClient
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.agent.voice.MapleDiveEntry
import io.github.mangi.eta.agent.scheduler.ScheduledTaskRunContext
import io.github.mangi.eta.data.model.ScheduledTaskSessionMode
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.repository.backup.EtaBackupRepository
import io.github.mangi.eta.data.repository.backup.EtaBackupSummary
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.data.sync.ConversationSyncAccess
import io.github.mangi.eta.data.share.SharedChatDocument
import io.github.mangi.eta.data.share.SharedChatMessage
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.ui.IncomingShareRequest
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.ConversationPaneUiState
import io.github.mangi.eta.ui.model.ConversationHistoryLoadState
import io.github.mangi.eta.ui.model.MessageEditUiState
import io.github.mangi.eta.ui.model.PendingFileReferenceUi
import io.github.mangi.eta.ui.model.PendingImageUi
import io.github.mangi.eta.ui.model.QueuedMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserQuestionDraftUi
import io.github.mangi.eta.ui.model.latestContextTokens
import java.io.InputStream
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class AgentAppState(
    context: Context,
    private val scope: CoroutineScope,
    initialConversations: AgentConversationStore.Snapshot = AgentConversationStore.load(context),
    private val titleGenerator: ConversationTitleGenerator = ConversationTitleGenerator(),
) : ConversationSyncAccess {
    private val appContext = context.applicationContext
    private val runMessageProjector = AgentRunMessageProjector()
    private val runStore = AgentRunStore(scope) { runId, event ->
        conversationIdForRun(runId)?.let { conversationId ->
            if (conversationsById[conversationId]?.isCompacting != true && !isReplyRewrite(runId)) {
                pluginLiveRunIds += runId
                PluginHooks.runtimeEvent(conversationId, runId, event)
            }
        }
        applyRunEvent(runId, event)
    }
    private val pendingConversationDeletes = mutableSetOf<String>()
    private val pluginLiveRunIds = mutableSetOf<String>()
    private val persistenceLock = Any()
    private var persistenceJob: Job? = null
    // 导入期间暂停保存：旧状态的增量保存会删除刚导入的会话；导入成功后整体重载，失败时数据库已回滚。
    private var persistencePaused = false
    private val runtimeRecoveryInProgress = AtomicBoolean(false)
    @Volatile
    private var conversationPersistence = AgentConversationPersistence(initialConversations)
    private var currentReasoningCapabilities: ModelReasoningCapabilities? = null
    private var currentDraftReasoningCustomized = false
    private var localPrefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var providers: List<ProviderSetting> = emptyList()
    private var modelPickerCatalog = AgentModelPickerProjector.prepare(emptyList(), includeImageModels = true)
    // 服务商仓库首次回传之前 providers 只是初始空表，不能据此判定“没有可用模型”。
    private var providersLoaded = false
    private var defaultModelId: String? = null
    private var defaultProviderId: String? = null
    private val attachmentController = AgentAttachmentController(
        appContext = appContext,
        scope = scope,
        currentHomeState = { homeState },
        selectedConversationId = { selectedConversationId },
        createConversation = ::createConversation,
        updateCurrentConversation = { next, updateTimestamp ->
            updateCurrentConversation(next, updateTimestamp = updateTimestamp)
        },
    )
    private val summaryProjector = ConversationSummaryProjector(
        appContext = appContext,
        noticeText = ::noticeText,
        guiStatus = runStore::guiStatus,
    )
    private val conversationLoadMutex = Mutex()
    private val conversationContentPins = mutableMapOf<String, Int>()
    private var conversationSelectionJob: Job? = null
    private var conversationSelectionVersion = 0L
    private var pluginSendJob: Job? = null
    private var historyPageJob: Job? = null
    private var historyPageVersion = 0L
    private var historyPageReleasesEarlier = false
    private var conversationSearchJob: Job? = null
    private var persistedSearchMatches: Set<String> = emptySet()
    private val pendingAutoTitleFallbacks = mutableMapOf<String, String>()
    private val autoTitleAttemptedIds = mutableSetOf<String>()
    private val autoGeneratedTitleIds = mutableSetOf<String>()
    private val manuallyRenamedConversationIds = mutableSetOf<String>()
    private val titleGenerationJobs = mutableMapOf<String, Job>()
    private val steeringJobs = mutableMapOf<String, Pair<String, Job>>()

    private var branchingConversationId by mutableStateOf<String?>(null)
    val isBranchingCurrentConversation: Boolean
        get() = branchingConversationId != null && branchingConversationId == selectedConversationId

    var isLoadingConversation by mutableStateOf(false)
        private set
    var conversationLoadFailed by mutableStateOf(false)
        private set
    var historyLoadState by mutableStateOf(ConversationHistoryLoadState.Idle)
        private set
    val isLoadingEarlierMessages: Boolean get() = historyLoadState == ConversationHistoryLoadState.Loading

    private var selectedConversationId: String? = initialConversations.selectedConversationId
        set(value) {
            if (field == value) return
            pluginSendJob?.cancel()
            PluginHooks.cancelPrompt(field.orEmpty())
            field = value
            value?.let(PluginHooks::sessionOpened)
        }
    private var conversationsById: Map<String, AgentChatHomeUiState> = initialConversations.conversationsById
    private var conversationTitles by mutableStateOf(initialConversations.titles)
    val conversationReferenceTitles: Map<String, String> get() = conversationTitles
    private var conversationUpdatedAt: Map<String, Long> = initialConversations.updatedAt
    private var conversationPinnedIds: Set<String> = initialConversations.pinnedIds

    var homeState by mutableStateOf(
        selectedConversationId?.let(conversationsById::get) ?: emptyChatState(defaultReasoningEffort(null))
    )
        private set

    var modelPickerState by mutableStateOf(AgentModelPickerUiState())
        private set

    /** 模型服务余额或额度用尽时的提示；null 表示不显示。 */
    var balancePrompt by mutableStateOf<BalancePromptUi?>(null)
        private set

    var conversationPaneState by mutableStateOf(
        ConversationPaneUiState(
            conversations = emptyList(),
            selectedConversationId = selectedConversationId,
            searchQuery = "",
        )
    )
        private set

    val currentConversationTitle: String?
        get() {
            val state = homeState
            if (state.roleplay == null && state.messages.isEmpty() && !state.hasEarlierMessages) return null
            val id = conversationPaneState.selectedConversationId ?: return null
            return conversationTitles[id]?.takeIf(String::isNotBlank)
        }

    init {
        val unbindPluginContext = PluginHooks.bindHostContext { sessionId ->
            val state = if (sessionId == selectedConversationId || sessionId.isEmpty() && selectedConversationId == null) {
                homeState
            } else conversationsById[sessionId]
            if (sessionId.isNotEmpty() && state == null) null else {
                val model = state?.let { providers.enabledModel(it.effectiveModelId) }
                val workspace = WorkspaceSelectionStore.state.value
                PluginHostContext(
                    sessionId = sessionId,
                    workspaceLabel = workspace.takeIf { it.unavailable == null }?.current?.displayName
                        ?.takeIf { it.isNotBlank() },
                    workspaceKey = UUID.nameUUIDFromBytes(workspace.current.path.toByteArray()),
                    modelId = model?.model?.modelId,
                    provider = model?.provider?.id,
                    contextTokens = state?.let { latestContextTokens(it.messages) },
                    contextWindow = model?.model?.effectiveContextWindow,
                )
            }
        }
        val unbindPluginImporter = PluginHooks.bindTranscriptImporter(::importPluginConversation)
        scope.coroutineContext[Job]?.invokeOnCompletion {
            unbindPluginContext()
            unbindPluginImporter()
        }
        selectedConversationId?.let(PluginHooks::sessionOpened)
        refreshConversationSummaries()
        observeRuntimeSelection()
        observeDefaultReasoningPreferences()
        observeCharacterUpdates()
        observeBalanceRecovery()
        runtimeRecoveryInProgress.set(true)
        scope.launch(Dispatchers.IO) {
            try {
                recoverRuntimeRuns()
                importArchivedExternalRuns()
            } finally {
                runtimeRecoveryInProgress.set(false)
            }
        }
    }

    private fun observeRuntimeSelection() {
        scope.launch(Dispatchers.IO) {
            var preparedProviders: List<ProviderSetting>? = null
            var preparedCatalog = AgentModelPickerProjector.prepare(emptyList(), includeImageModels = true)
            combine(
                RuntimeConfigRepository.selectedProviderIdFlow(),
                RuntimeConfigRepository.selectedModelIdFlow(),
                combine(ProviderRepository.providersFlow(), PluginStore.installed) { providers, entries ->
                    providers + PluginModelCatalog.providers(entries)
                }.distinctUntilChanged(),
            ) { providerId, modelId, providers ->
                Triple(providerId, modelId, providers)
            }
                .distinctUntilChanged()
                .collectLatest { (providerId, modelId, providers) ->
                    if (preparedProviders !== providers) {
                        preparedCatalog = AgentModelPickerProjector.prepare(providers, includeImageModels = true)
                        preparedProviders = providers
                    }
                    withContext(Dispatchers.Main) {
                        this@AgentAppState.providers = providers
                        modelPickerCatalog = preparedCatalog
                        providersLoaded = true
                        defaultProviderId = providerId
                        defaultModelId = modelId?.takeUnless(PluginModelCatalog::isModelId)
                        refreshConversationModel()
                    }
                }
        }
    }

    /** 充值到账后的换用结果：把 Maple_AI 模型绑定到当初失败的会话。 */
    private fun observeBalanceRecovery() {
        scope.launch {
            MapleBalanceRecovery.outcome.collect { outcome ->
                when (outcome) {
                    is MapleBalanceRecovery.Outcome.Switch -> {
                        bindConversationModel(outcome.conversationId, outcome.modelId)
                        Toast.makeText(appContext, appContext.getString(R.string.maple_balance_switched), Toast.LENGTH_SHORT).show()
                    }
                    MapleBalanceRecovery.Outcome.Recharged ->
                        Toast.makeText(appContext, appContext.getString(R.string.maple_balance_recharged), Toast.LENGTH_SHORT).show()
                    is MapleBalanceRecovery.Outcome.Failed ->
                        Toast.makeText(
                            appContext,
                            appContext.getString(R.string.maple_balance_switch_failed, outcome.message),
                            Toast.LENGTH_LONG,
                        ).show()
                }
            }
        }
    }

    /**
     * 把 [modelId] 绑定到会话：当前会话走聊天内切换（同时改默认模型）；
     * 其他会话直接改它的绑定，默认模型一并更新，新会话也用 Maple_AI。
     */
    private fun bindConversationModel(conversationId: String?, modelId: String) {
        if (conversationId == null || conversationId == selectedConversationId) {
            selectModel(modelId)
            return
        }
        conversationsById[conversationId]?.let { conversation ->
            updateConversation(conversationId, conversation.copy(modelId = modelId), updateTimestamp = false)
            persistConversations()
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                RuntimeConfigRepository.setSelectedModelId(modelId)
                RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
            }
        }
    }

    /** 失败运行所在会话用的是不是 Maple_AI：会话没有单独绑定模型时按默认模型算。 */
    private fun showBalancePrompt(conversationId: String?) {
        val modelId = conversationId?.let { conversationsById[it]?.modelId }?.takeIf(String::isNotBlank) ?: defaultModelId
        val providerId = providers.enabledModel(modelId)?.provider?.id
        balancePrompt = BalancePromptUi(conversationId, mapleAi = providerId == MapleBrand.PROVIDER_ID)
    }

    /** 错误卡片上的“去充值 / 换用 Maple_AI”：重新打开同一个提示。 */
    fun reopenBalancePrompt(conversationId: String?) {
        showBalancePrompt(conversationId ?: selectedConversationId)
    }

    fun dismissBalancePrompt() {
        balancePrompt = null
    }

    /** 确认提示：记下会话并请求打开充值面板；不是 Maple_AI 时到账后换用 Maple_AI。界面随后打开账户页。 */
    fun acceptBalancePrompt() {
        val prompt = balancePrompt ?: return
        balancePrompt = null
        MapleBalanceRecovery.requestTopUp(prompt.conversationId, switchModel = !prompt.mapleAi)
    }

    private fun observeCharacterUpdates() {
        scope.launch(Dispatchers.IO) {
            CharacterRepository.characterUpdates().collect { profile ->
                val cardJson = CharacterCardCodec.encodeJson(profile.card)
                withContext(Dispatchers.Main.immediate) {
                    syncCharacterProfile(profile, cardJson)
                }
            }
        }
    }

    private fun syncCharacterProfile(profile: CharacterProfile, cardJson: String) {
        val newName = profile.card.name
        val newAvatar = profile.avatarPath
        val updatedConversations = conversationsById.toMutableMap()
        val updatedTitles = conversationTitles.toMutableMap()
        val unloadedMatchedIds = mutableSetOf<String>()
        var changed = false

        for ((id, state) in conversationsById) {
            val loadedRoleplay = state.roleplay
            when {
                state.isConversationLoaded && loadedRoleplay?.characterId == profile.id -> {
                    val updatedBinding = loadedRoleplay.copy(
                        cardSnapshotJson = cardJson,
                        characterName = newName,
                        avatarPath = newAvatar,
                    )
                    if (updatedBinding != loadedRoleplay) {
                        updatedConversations[id] = state.copy(roleplay = updatedBinding)
                        changed = true
                    }
                    if (id !in manuallyRenamedConversationIds &&
                        updatedTitles[id] == loadedRoleplay.characterName &&
                        loadedRoleplay.characterName != newName
                    ) {
                        updatedTitles[id] = newName
                        if (pendingAutoTitleFallbacks[id] == loadedRoleplay.characterName) {
                            pendingAutoTitleFallbacks[id] = newName
                        }
                        changed = true
                    }
                }

                !state.isConversationLoaded && state.conversationCharacterId == profile.id -> {
                    unloadedMatchedIds += id
                    val oldName = state.conversationCharacterName
                    if (oldName != newName || state.conversationCharacterAvatarPath != newAvatar) {
                        updatedConversations[id] = state.copy(
                            conversationCharacterName = newName,
                            conversationCharacterAvatarPath = newAvatar,
                        )
                        changed = true
                    }
                    if (oldName != null &&
                        id !in manuallyRenamedConversationIds &&
                        updatedTitles[id] == oldName &&
                        oldName != newName
                    ) {
                        updatedTitles[id] = newName
                        changed = true
                    }
                }
            }
        }

        if (!changed && unloadedMatchedIds.isEmpty()) return
        if (changed) {
            conversationsById = updatedConversations
            conversationTitles = updatedTitles
            selectedConversationId?.let { id ->
                updatedConversations[id]?.let { homeState = it }
            }
            refreshConversationSummaries()
        }
        if (unloadedMatchedIds.isNotEmpty()) {
            synchronized(persistenceLock) {
                if (!persistencePaused) {
                    val previous = persistenceJob
                    persistenceJob = scope.launch(Dispatchers.IO) {
                        try {
                            previous?.join()
                            AgentConversationStore.syncCharacterBindings(
                                context = appContext,
                                conversationIds = unloadedMatchedIds,
                                characterId = profile.id,
                                cardSnapshotJson = cardJson,
                                characterName = newName,
                                avatarPath = newAvatar,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            AndroidAgentLogger.error(
                                "Character conversation sync failed: type=${failure.safeLogType()}",
                            )
                        }
                    }
                }
            }
        }
        if (changed) {
            persistConversations()
        }
    }

    /**
     * 选择器、思考强度与上下文窗口统一投影自当前会话的有效模型：
     * 普通模型不可用时回落到默认模型；插件会话只用显式绑定的路由，卸载或重启时保留原绑定。
     * 回落只影响显示与发送，真正发送后才把实际模型写入绑定。
     */
    private fun refreshConversationModel() {
        val bound = providers.enabledModel(homeState.modelId)
        // 选择器只列设置里勾选的服务商；会话绑定到其他服务商的模型时仍照常显示与发送。
        val pickerState = modelPickerCatalog.project(
            selectedProviderId = bound?.provider?.id ?: defaultProviderId,
            selectedModelId = bound?.model?.id
                ?: homeState.modelId?.takeIf(PluginModelCatalog::isModelId)
                ?: defaultModelId,
            visibleProviderId = defaultProviderId,
            includePluginModels = homeState.roleplay == null,
        )
        modelPickerState = pickerState.copy(isChanging = modelPickerState.isChanging, isLoaded = providersLoaded)
        val effective = bound ?: providers.enabledModel(pickerState.selectedModel?.id)
        currentReasoningCapabilities = effective?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
        if (!homeState.isConversationLoaded) return
        // 插件重启时目录会短暂清空；等原路由恢复后再收敛，避免把已保存的思考档位写成默认值。
        if (bound == null && PluginModelCatalog.isModelId(homeState.modelId)) return
        val resolved = if (isUnboundBlankDraft() && !currentDraftReasoningCustomized) {
            val effort = defaultReasoningEffort(currentReasoningCapabilities)
            homeState.copy(
                thinkingEnabled = effort.enablesReasoning,
                reasoningEffort = effort,
                availableReasoningEfforts = AgentUltraMode.selectableEfforts(currentReasoningCapabilities),
                ultraMode = false,
            )
        } else {
            homeState.withCurrentReasoningCapabilities()
        }
        val conversationId = selectedConversationId
        if (conversationId == null) homeState = resolved
        else updateConversation(conversationId, resolved, updateTimestamp = false)
    }

    private fun isUnboundBlankDraft(): Boolean =
        selectedConversationId == null &&
            homeState.messages.isEmpty() &&
            !homeState.hasEarlierMessages

    private fun defaultReasoningEffort(
        capabilities: ModelReasoningCapabilities? = currentReasoningCapabilities,
    ): ReasoningEffort {
        // 没有能力信息的模型只有“默认”一档（见 AgentUltraMode.selectableEfforts），默认值与之一致。
        if (capabilities == null) return ReasoningEffort.DEFAULT
        if (!agentBooleanForUi(Prefs.Keys.AGENT_THINKING_ENABLED)) {
            return capabilities.normalize(ReasoningEffort.OFF)
        }
        val requested = Prefs.defaultReasoningEffort(Prefs.localAgentPreferences())
        return capabilities.normalize(requested)
    }

    private fun observeDefaultReasoningPreferences() {
        val prefs = Prefs.localAgentPreferences() ?: return
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != Prefs.Keys.AGENT_THINKING_ENABLED &&
                key != Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT
            ) {
                return@OnSharedPreferenceChangeListener
            }
            scope.launch(Dispatchers.Main.immediate) {
                syncUnboundDraftDefaultReasoning()
            }
        }
        localPrefsListener = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
        scope.coroutineContext[Job]?.invokeOnCompletion {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    private fun syncUnboundDraftDefaultReasoning() {
        if (!homeState.isConversationLoaded || !isUnboundBlankDraft() || currentDraftReasoningCustomized) return
        val effort = defaultReasoningEffort(currentReasoningCapabilities)
        homeState = homeState.copy(
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
            availableReasoningEfforts = AgentUltraMode.selectableEfforts(currentReasoningCapabilities),
            ultraMode = false,
        )
    }

    // Ultra 与普通档位共用同一收敛规则：新模型没有高于 Default 的档位时 Ultra 关闭，强度按原 normalize 回落。
    private fun AgentChatHomeUiState.withCurrentReasoningCapabilities(): AgentChatHomeUiState =
        withReasoningCapabilities(currentReasoningCapabilities)

    private val AgentChatHomeUiState.effectiveModelId: String?
        get() = modelId?.takeIf(PluginModelCatalog::isModelId)
            ?: providers.enabledModel(modelId)?.model?.id
            ?: modelPickerCatalog.project(defaultProviderId, defaultModelId).selectedModel?.id

    fun refreshRuntimeResults() {
        if (!runtimeRecoveryInProgress.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                recoverRuntimeRuns()
                importArchivedExternalRuns()
            } finally {
                runtimeRecoveryInProgress.set(false)
            }
        }
    }

    suspend fun exportBackup(output: OutputStream): EtaBackupSummary =
        EtaBackupRepository.export(appContext, output)

    override suspend fun flushConversations() {
        check(withContext(Dispatchers.Main.immediate) { persistConversations() }.await()) {
            appContext.getString(R.string.conversation_persistence_failed)
        }
    }

    override suspend fun applyConversations(changed: Set<String>, write: suspend () -> Unit) {
        withContext(Dispatchers.Main.immediate) {
            conversationLoadMutex.withLock {
                check(changed.none { id ->
                    val state = conversationsById[id]
                    state?.isStreaming == true || state?.messageEdit != null || state?.isCompacting == true ||
                        runStore.activeRunId(id) != null || id in conversationContentPins || id in pendingConversationDeletes
                }) { appContext.getString(R.string.data_sync_conversation_changed) }
                val saved = synchronized(persistenceLock) {
                    check(!persistencePaused && branchingConversationId == null) {
                        appContext.getString(R.string.ui_misc_backup_wait_persistence)
                    }
                    persistConversations().also { persistencePaused = true }
                }
                var needsReload = false
                try {
                    check(saved.await()) { appContext.getString(R.string.conversation_persistence_failed) }
                    needsReload = true
                    withContext(Dispatchers.IO) { write() }
                } finally {
                    // 取消可能发生在 Room 提交后、切回主线程前。先对齐侧栏与增量基线再放开保存。
                    withContext(NonCancellable) {
                        if (needsReload) mergeSyncedConversations(changed, AgentConversationStore.loadAsync(appContext))
                        synchronized(persistenceLock) { persistencePaused = false }
                        persistConversations()
                    }
                }
            }
        }
    }

    private suspend fun mergeSyncedConversations(changed: Set<String>, snapshot: AgentConversationStore.Snapshot) {
        val restored = snapshot.conversationsById.filterKeys { it in changed }.toMutableMap()
        for (id in changed) {
            titleGenerationJobs.remove(id)?.cancel()
            pendingAutoTitleFallbacks.remove(id)
            val state = restored[id]
            if (state == null) {
                conversationPersistence.forgetConversation(id)
                continue
            }
            val previous = conversationsById[id]
            if (previous != null) restored[id] = state.copy(
                input = previous.input, pendingImages = previous.pendingImages,
                pendingFileReferences = previous.pendingFileReferences, queuedMessages = previous.queuedMessages,
                goalModeArmed = previous.goalModeArmed, mapleDiveArmed = previous.mapleDiveArmed,
                draftGoalMaxContinuations = previous.draftGoalMaxContinuations,
            )
            conversationPersistence.adoptConversation(id, state, snapshot.titles[id].orEmpty(),
                snapshot.updatedAt.getValue(id), id in snapshot.pinnedIds)
        }
        conversationsById = (conversationsById - changed) + restored
        conversationTitles = (conversationTitles - changed) + snapshot.titles.filterKeys { it in changed }
        conversationUpdatedAt = (conversationUpdatedAt - changed) + snapshot.updatedAt.filterKeys { it in changed }
        conversationPinnedIds = (conversationPinnedIds - changed) + snapshot.pinnedIds.intersect(changed)
        val selected = selectedConversationId
        if (selected != null && selected in changed) {
            cancelHistoryPageLoad()
            val state = restored[selected]
            if (state == null) moveCurrentDraftToNewConversation() else homeState = state
            if (state?.isConversationLoaded == false) selectConversation(selected) else refreshConversationModel()
        }
        updateSearchQuery(conversationPaneState.searchQuery)
    }

    suspend fun importBackup(input: InputStream): EtaBackupSummary {
        val locallyBusy = withContext(Dispatchers.Main.immediate) {
            branchingConversationId != null || runStore.hasActiveRuns || conversationsById.values.any { it.isStreaming }
        }
        if (locallyBusy) {
            throw IllegalStateException(appContext.getString(R.string.ui_misc_backup_stop_active_runs))
        }

        val activeRunQuery = withContext(Dispatchers.IO) {
            AgentRuntimeClient(appContext, AndroidAgentLogger).queryActiveRuns()
        }
        when (val active = activeRunQuery) {
            is AgentRuntimeClient.ActiveRunsQuery.Known -> {
                if (active.runIds.isNotEmpty()) {
                    throw IllegalStateException(appContext.getString(R.string.ui_misc_backup_stop_active_runs))
                }
            }
            AgentRuntimeClient.ActiveRunsQuery.Unavailable -> {
                throw IllegalStateException(appContext.getString(R.string.ui_misc_backup_runtime_unavailable))
            }
        }

        val pendingPersistence = synchronized(persistenceLock) {
            check(!persistencePaused && branchingConversationId == null) {
                appContext.getString(R.string.ui_misc_backup_wait_persistence)
            }
            persistencePaused = true
            persistenceJob
        }
        var imported = false
        var reloaded = false
        try {
            pendingPersistence?.join()
            return conversationLoadMutex.withLock {
                try {
                    val summary = EtaBackupRepository.import(appContext, input, onCommitted = { imported = true })
                    reloadConversationsAfterBackup()
                    reloaded = true
                    summary
                } catch (failure: Throwable) {
                    if (imported && !reloaded) {
                        try {
                            withContext(NonCancellable) { reloadConversationsAfterBackup() }
                            reloaded = true
                        } catch (reloadFailure: Throwable) {
                            failure.addSuppressed(reloadFailure)
                        }
                    }
                    throw failure
                }
            }
        } finally {
            // 导入已提交但重载失败时内存仍是旧状态，继续暂停，避免覆盖导入结果；重启后按库内数据加载。
            if (!imported || reloaded) {
                synchronized(persistenceLock) { persistencePaused = false }
            }
            // 仅提交前失败才回写旧内存；提交后的清理失败或取消仍以导入数据为准。
            if (!imported) withContext(Dispatchers.Main.immediate + NonCancellable) { persistConversations() }
        }
    }

    private suspend fun reloadConversationsAfterBackup() {
        val snapshot = withContext(Dispatchers.IO) {
            AgentConversationStore.load(appContext)
        }
        withContext(Dispatchers.Main.immediate) {
            conversationSelectionVersion += 1
            cancelHistoryPageLoad()
            conversationSelectionJob?.cancel()
            isLoadingConversation = false
            conversationLoadFailed = false
            summaryProjector.clearCache()
            conversationSearchJob?.cancel()
            persistedSearchMatches = emptySet()
            titleGenerationJobs.values.forEach(Job::cancel)
            titleGenerationJobs.clear()
            pendingAutoTitleFallbacks.clear()
            autoTitleAttemptedIds.clear()
            autoGeneratedTitleIds.clear()
            manuallyRenamedConversationIds.clear()
            selectedConversationId = snapshot.selectedConversationId
            conversationsById = snapshot.conversationsById
            conversationTitles = snapshot.titles
            conversationUpdatedAt = snapshot.updatedAt
            conversationPinnedIds = snapshot.pinnedIds
            conversationPersistence = AgentConversationPersistence(snapshot)
            attachmentController.invalidatePendingOwner()
            currentDraftReasoningCustomized = false
            homeState = selectedConversationId
                ?.let(conversationsById::get)
                ?: emptyChatState(defaultReasoningEffort(null))
            refreshConversationModel()
            conversationPaneState = conversationPaneState.copy(
                selectedConversationId = selectedConversationId,
                searchQuery = "",
            )
            refreshConversationSummaries()
        }
    }

    /** 用 checkpoint、终态 outbox 与 active session 一次性对账，避免用进程存活推断 run 状态。 */
    private suspend fun recoverRuntimeRuns() {
        val client = AgentRuntimeClient(appContext, AndroidAgentLogger)
        val checkpoints = withContext(Dispatchers.IO) {
            AgentRunCheckpointStore.list(appContext)
        }
        val initialCompletedQuery = runInterruptible { client.queryCompletedRuns() }
        if (initialCompletedQuery is AgentRuntimeClient.CompletedRunsQuery.Unavailable) {
            AndroidAgentLogger.warnThrottled("agent_ui_drain_results_failed") {
                "Agent UI pending result recovery failed"
            }
        }
        val initialCompletedRuns =
            (initialCompletedQuery as? AgentRuntimeClient.CompletedRunsQuery.Known)
                ?.runs
                .orEmpty()
        val activeRunQuery = runInterruptible { client.queryActiveRuns() }
        val terminalRaceQuery = if (
            activeRunQuery is AgentRuntimeClient.ActiveRunsQuery.Known
        ) {
            runInterruptible { client.queryCompletedRuns() }
        } else {
            initialCompletedQuery
        }
        val terminalRaceCompletedRuns =
            (terminalRaceQuery as? AgentRuntimeClient.CompletedRunsQuery.Known)
                ?.runs
                .orEmpty()
        val completedRuns = (initialCompletedRuns + terminalRaceCompletedRuns)
            .associateBy { completed ->
                completed.result.runId.ifBlank { completed.handoff.id }
            }
            .values
            .toList()
        val activeStateKnown = activeRunQuery is AgentRuntimeClient.ActiveRunsQuery.Known
        val terminalStateKnown = terminalRaceQuery is AgentRuntimeClient.CompletedRunsQuery.Known
        val activeRunIds = (activeRunQuery as? AgentRuntimeClient.ActiveRunsQuery.Known)?.runIds.orEmpty()
        val locallyObservedRunIds = withContext(Dispatchers.Main) { runStore.observedRunIds }
        val plan = AgentRunRecoveryCoordinator.plan(
            checkpoints = checkpoints,
            completedRuns = completedRuns,
            activeStateKnown = activeStateKnown,
            terminalStateKnown = terminalStateKnown,
            activeRunIds = activeRunIds,
            locallyObservedRunIds = locallyObservedRunIds,
        )
        val knownRunIds = checkpoints.mapTo(mutableSetOf()) { it.runId }.apply {
            addAll(completedRuns.map { it.result.runId.ifBlank { it.handoff.id } })
            addAll(locallyObservedRunIds)
        }
        val preparingRuns = (activeRunQuery as? AgentRuntimeClient.ActiveRunsQuery.Known)?.runs.orEmpty()
            .filter { it.handoffSource == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE && it.runId !in knownRunIds }
        val recoveringConversationIds = buildSet {
            plan.completed.forEach { add(AgentUiHandoffPayload.from(it.result.handoff.payload).conversationId) }
            plan.interrupted.forEach { add(AgentUiHandoffPayload.from(it.handoff.payload).conversationId) }
            plan.reattach.forEach { add(AgentUiHandoffPayload.from(it.handoff.payload).conversationId) }
            preparingRuns.forEach { add(it.conversationId) }
        }
        withLoadedConversations(recoveringConversationIds) {
            val orphanRewrites = if (activeStateKnown && terminalStateKnown) withContext(Dispatchers.Main) {
                val observed = checkpoints.mapTo(mutableSetOf()) { it.runId }.apply {
                    addAll(completedRuns.map { it.result.runId })
                    addAll(activeRunIds)
                    addAll(runStore.observedRunIds)
                }
                conversationsById.flatMap { (id, state) ->
                    (state.roleplayMessages.pendingRewrites.keys + state.replyVersions.values.mapNotNull { it.pendingRunId })
                        .filterNot { it in observed }.map { id to it }
                }
            } else emptyList()
            if (
                plan.completed.isEmpty() &&
                plan.interrupted.isEmpty() &&
                plan.reattach.isEmpty() && preparingRuns.isEmpty() && orphanRewrites.isEmpty()
            ) {
                return@withLoadedConversations
            }

            val acknowledgeAfterSave = mutableListOf<String>()
            val removeAfterSave = mutableListOf<String>()
            val changed = withContext(Dispatchers.Main) {
                var stateChanged = false
                plan.completed.forEach { recoveryPlan ->
                    val completedRun = recoveryPlan.result
                    val runId = completedRun.result.runId.ifBlank { completedRun.handoff.id }
                    val payload = AgentUiHandoffPayload.from(completedRun.handoff.payload)
                    val conversationId = payload.conversationId
                    val state = conversationsById[conversationId]
                    if (state == null) {
                        // App 请求先保存会话才启动；缺失会话的结果已被用户删除或备份替换，不能重新建会话。
                        acknowledgeAfterSave += runId
                        return@forEach
                    }
                    recoveryPlan.checkpoint?.let { checkpoint ->
                        stateChanged = restoreCheckpointTrace(
                            checkpoint = checkpoint,
                            interrupted = false,
                        ) || stateChanged
                    }
                    val result = completedRun.result
                    val recovery = AgentPendingResultRecovery.apply(
                        state = conversationsById[conversationId] ?: state,
                        runId = runId,
                        result = result,
                        promptSupplement = payload.promptSupplement,
                        supplements = payload.supplements,
                    )
                    if (recovery.alreadyApplied) {
                        acknowledgeAfterSave += runId
                        return@forEach
                    }
                    updateConversation(conversationId, recovery.state)
                    acknowledgeAfterSave += runId
                    stateChanged = true
                    // 不在前台时结束的运行因余额用尽失败：正在看的会话照常给出充值提示，其他会话只在错误框留按钮。
                    if (!result.ok && result.errorCode == AgentRuntimeWire.ERROR_BALANCE_EXHAUSTED &&
                        conversationId == selectedConversationId
                    ) {
                        showBalancePrompt(conversationId)
                    }
                }

                plan.interrupted.forEach { checkpoint ->
                    removeAfterSave += checkpoint.runId
                    stateChanged = restoreCheckpointTrace(
                        checkpoint = checkpoint,
                        interrupted = true,
                    ) || stateChanged
                }
                orphanRewrites.forEach { (conversationId, runId) ->
                    conversationsById[conversationId]?.let { state ->
                        val restored = if (runId in state.roleplayMessages.pendingRewrites) {
                            RoleplayConversationReducer.applyRewrite(state, runId,
                                AgentRuntimeWire.RunResult(runId, false, "", appContext.getString(R.string.ui_misc_rewrite_interrupted),
                                    operation = AgentRuntimeWire.OP_REWRITE_REPLY))
                        } else {
                            ReplyVersionReducer.finish(state, runId, success = false)
                        }
                        updateConversation(conversationId, restored)
                        stateChanged = true
                    }
                }
                if (stateChanged) refreshConversationSummaries()
                stateChanged || acknowledgeAfterSave.isNotEmpty() || removeAfterSave.isNotEmpty()
            }

            if (changed) {
                val saved = withContext(Dispatchers.Main) { persistConversations() }.await()
                if (saved) {
                    val acknowledged = acknowledgeAfterSave.filterTo(mutableSetOf(), client::ackResult)
                    removeAfterSave.forEach { runId ->
                        AgentRunCheckpointStore.remove(appContext, runId)
                    }
                    withContext(Dispatchers.Main) {
                        plan.completed.forEach { completed ->
                            val runId = completed.result.result.runId.ifBlank { completed.result.handoff.id }
                            val id = AgentUiHandoffPayload.from(completed.result.handoff.payload).conversationId
                            if (id in pendingConversationDeletes && runStore.activeRunId(id) == null) {
                                if (runId in acknowledged) deleteSettledConversation(id)
                                else abortPendingConversationDelete(id)
                            }
                        }
                        plan.interrupted.forEach { checkpoint ->
                            val id = AgentUiHandoffPayload.from(checkpoint.handoff.payload).conversationId
                            if (id in pendingConversationDeletes && runStore.activeRunId(id) == null) {
                                deleteSettledConversation(id)
                            }
                        }
                    }
                }
            }

            plan.reattach.forEach { checkpoint ->
                withContext(Dispatchers.Main) {
                    startReattachedRun(checkpoint.runId,
                        AgentUiHandoffPayload.from(checkpoint.handoff.payload).conversationId,
                        checkpoint.operation, checkpoint.rewriteTargetMessageId)
                }
            }
            preparingRuns.forEach { run ->
                withContext(Dispatchers.Main) { startReattachedRun(run.runId, run.conversationId, run.operation) }
            }
        }
    }

    /** 把安全事件恢复为 UI 轨迹；半截回复不进入模型 history，设备工具也不会重放。 */
    private fun restoreCheckpointTrace(
        checkpoint: AgentRunCheckpointStore.Checkpoint,
        interrupted: Boolean,
    ): Boolean {
        val runId = checkpoint.runId
        if (runId.isBlank()) return false
        val conversationId = AgentUiHandoffPayload
            .from(checkpoint.handoff.payload)
            .conversationId
        val existing = conversationsById[conversationId] ?: return false
        if (AgentRuntimeHistoryReducer.wasApplied(existing, runId)) return false
        if (checkpoint.operation == AgentRuntimeWire.OP_REWRITE_REPLY) {
            val restored = RoleplayConversationReducer.restorePendingRewrite(existing, runId, checkpoint.rewriteTargetMessageId)
            if (interrupted) updateConversation(conversationId, RoleplayConversationReducer.applyRewrite(
                restored, runId, AgentRuntimeWire.RunResult(runId, false, "", appContext.getString(R.string.ui_misc_rewrite_interrupted),
                    operation = AgentRuntimeWire.OP_REWRITE_REPLY, rewriteTargetMessageId = checkpoint.rewriteTargetMessageId),
            )) else updateConversation(conversationId, restored)
            return interrupted || restored != existing
        }

        if (!runStore.register(runId, conversationId, observed = false)) return false
        updateConversation(conversationId, existing.copy(isStreaming = true, isCompacting = checkpoint.operation == AgentRuntimeWire.OP_COMPACT))
        restoreRunEvents(runId, checkpoint.events, replayEpochMs = checkpoint.updatedAt)
        flushPendingRunDelta(runId)
        updateRunTrace(runId) { messages ->
            val finalizedThinking = runMessageProjector.finalizeThinking(runId, messages)
            val finalizedText = runMessageProjector.finalizeText(runId, finalizedThinking)
            if (interrupted) {
                val interruptedTools = runMessageProjector.interruptRunningTools(
                    reason = appContext.getString(R.string.system_notice_interrupted),
                    messages = runMessageProjector.finishContextCompaction(
                        runId,
                        finalizedText,
                        appContext.getString(R.string.ui_misc_compaction_interrupted),
                    ),
                )
                val noticeId = "interrupted-$runId"
                if (interruptedTools.any { it.id == noticeId }) {
                    interruptedTools
                } else {
                    interruptedTools + SystemNoticeMessageUi(
                        id = noticeId,
                        code = SystemNoticeCode.Interrupted,
                    )
                }
            } else {
                runMessageProjector.finalizeRun(runId, finalizedText)
            }
        }
        if (interrupted && (checkpoint.contextSnapshot != null || checkpoint.transcript.isNotEmpty())) {
            applyConversationHistoryResult(runId, checkpoint.transcript, checkpoint.contextSnapshot, true)
        }
        conversationsById[conversationId]?.let { state ->
            val linked = RoleplayConversationReducer.linkRun(state, runId)
            updateConversation(conversationId, if (interrupted) ReplyVersionReducer.finish(linked, runId, false) else linked)
        }
        setConversationStreaming(runId, false)
        runMessageProjector.clearRun(runId)
        runStore.remove(runId)
        conversationUpdatedAt = conversationUpdatedAt +
            (conversationId to checkpoint.updatedAt)
        return true
    }

    private fun startReattachedRun(
        runId: String,
        conversationId: String,
        operation: String,
        rewriteTargetMessageId: String? = null,
    ) {
        val existing = conversationsById[conversationId] ?: return
        if (AgentRuntimeHistoryReducer.wasApplied(existing, runId) ||
            !runStore.register(runId, conversationId)) return
        val restored = if (operation == AgentRuntimeWire.OP_REWRITE_REPLY) {
            RoleplayConversationReducer.restorePendingRewrite(existing, runId, rewriteTargetMessageId)
        } else existing
        updateConversation(conversationId, restored.copy(isStreaming = true, isCompacting = operation == AgentRuntimeWire.OP_COMPACT))
        refreshConversationSummaries()
        val observationJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val client = AgentRuntimeClient(appContext, AndroidAgentLogger)
            val outcome = client.attachRun(
                runId = runId,
                onReplay = { events -> restoreRunEvents(runId, events, replayEpochMs = System.currentTimeMillis()) },
                onEvent = { event -> enqueueRunEvent(runId, event) },
            )
            when (outcome) {
                is AgentRuntimeClient.AttachOutcome.Completed -> {
                    withContext(Dispatchers.Main) {
                        applyRunResult(
                            runId = runId,
                            result = outcome.result,
                            acknowledgeRuntimeResult = true,
                        )
                    }
                    AgentRunArchiveStore.remove(appContext, runId)
                }
                AgentRuntimeClient.AttachOutcome.NotActive -> {
                    withContext(Dispatchers.Main) {
                        setConversationStreaming(runId, false)
                        runStore.remove(runId)
                    }
                    recoverRuntimeRuns()
                    withContext(Dispatchers.Main) {
                        if (runStore.activeRunId(conversationId) == null) abortPendingConversationDelete(conversationId)
                    }
                }
                AgentRuntimeClient.AttachOutcome.Unavailable -> withContext(Dispatchers.Main) {
                    setConversationStreaming(runId, false)
                    runStore.remove(runId)
                    abortPendingConversationDelete(conversationId)
                    refreshConversationSummaries()
                }
            }
        }
        runStore.observe(runId, observationJob)
        observationJob.start()
    }

    private suspend fun importArchivedExternalRuns(
        includeIsolatedScheduledKey: String? = null,
    ) {
        val archivedRuns = withContext(Dispatchers.IO) {
            AgentRunArchiveStore.list(appContext)
                .filter { run ->
                    val payload = AgentExternalArchivePayload.from(run.handoff.payload) ?: return@filter false
                    if (run.handoff.source != AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE) return@filter true
                    val scheduled = ScheduledTaskRunContext.fromAdapterPayload(payload.adapterPayload)
                    scheduled?.sessionMode == ScheduledTaskSessionMode.DEDICATED ||
                        (includeIsolatedScheduledKey != null && payload.conversationKey == includeIsolatedScheduledKey)
                }
        }
        if (archivedRuns.isEmpty()) return

        for (archivedRun in archivedRuns) {
            val payload = AgentExternalArchivePayload.from(archivedRun.handoff.payload) ?: continue
            val conversationId = archiveConversationId(archivedRun.handoff.source, payload.conversationKey)
            val saved = withLoadedConversations(setOf(conversationId)) {
                val importedRunId = withContext(Dispatchers.Main) {
                    importExternalRun(archivedRun).also { refreshConversationSummaries() }
                } ?: return@withLoadedConversations true
                if (!withContext(Dispatchers.Main) { persistConversations() }.await()) return@withLoadedConversations false
                AgentRunArchiveStore.remove(appContext, importedRunId)
                true
            }
            if (!saved) break
        }
    }

    suspend fun openAssistantConversation(conversationKey: String): Boolean =
        openArchivedConversation(AgentRuntimeWire.ETA_VOICE_HANDOFF_SOURCE, conversationKey)

    /** 打开外部入口按 [source] 与 [conversationKey] 归档的会话；先导入尚未入库的归档结果。 */
    suspend fun openArchivedConversation(source: String, conversationKey: String): Boolean {
        if (source.isBlank() || conversationKey.isBlank()) return false
        val targetScheduledKey = if (source == AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE) {
            conversationKey
        } else {
            null
        }
        importArchivedExternalRuns(includeIsolatedScheduledKey = targetScheduledKey)
        val conversationId = archiveConversationId(
            source = source,
            conversationKey = conversationKey,
        )
        val exists = withContext(Dispatchers.Main.immediate) { conversationsById[conversationId] != null }
        if (!exists) return false
        ensureConversationLoaded(conversationId)
        withContext(Dispatchers.Main.immediate) {
            selectConversation(conversationId)
        }
        return true
    }

    /**
     * 打开定时任务的某次运行：
     * - 若该次 run 正在后台运行，立即在主聊天中挂载实时事件流（回放已有轨迹 + 实时流式更新）；
     * - 若该次 run 已完成，按需导入归档并切到对应会话以供阅读和继续追问。
     */
    suspend fun openScheduledTaskRun(
        runId: String,
        archiveConversationKey: String,
        taskTitle: String,
        taskPrompt: String,
        isRunning: Boolean,
    ): Boolean {
        if (archiveConversationKey.isBlank()) return false
        importArchivedExternalRuns(includeIsolatedScheduledKey = archiveConversationKey)
        val conversationId = archiveConversationId(
            source = AgentRuntimeWire.SCHEDULED_TASK_HANDOFF_SOURCE,
            conversationKey = archiveConversationKey,
        )
        val shouldAttachLive = isRunning && runId.isNotBlank() && run {
            val active = withContext(Dispatchers.IO) {
                AgentRuntimeClient(appContext, AndroidAgentLogger).queryActiveRuns()
            }
            active is AgentRuntimeClient.ActiveRunsQuery.Known && runId in active.runIds
        }

        if (shouldAttachLive) {
            if (withContext(Dispatchers.Main.immediate) { conversationsById[conversationId] != null }) {
                ensureConversationLoaded(conversationId)
            }
            withContext(Dispatchers.Main.immediate) {
                val now = System.currentTimeMillis()
                val effort = defaultReasoningEffort(null)
                val existing = conversationsById[conversationId] ?: emptyChatState(effort)
                if (conversationTitles[conversationId].isNullOrBlank()) {
                    conversationTitles = conversationTitles + (conversationId to taskTitle.ifBlank {
                        appContext.getString(R.string.ui_misc_scheduled_task_default_title)
                    })
                }
                val alreadyHasRun = AgentRuntimeHistoryReducer.wasApplied(existing, runId) ||
                    runStore.activeRunId(conversationId) == runId ||
                    existing.messages.any { it.id == "assistant-$runId" || it.id.startsWith("assistant-$runId-") }
                if (!alreadyHasRun) {
                    updateConversation(
                        conversationId,
                        existing.copy(
                            input = "",
                            isStreaming = true,
                            messages = existing.messages +
                                UserMessageUi(
                                    id = "user-$runId",
                                    content = taskPrompt,
                                ) +
                                AgentMessageUi(
                                    id = "assistant-$runId",
                                    content = "",
                                    isStreaming = true,
                                    renderMarkdown = false,
                                ),
                        ),
                    )
                    conversationUpdatedAt = conversationUpdatedAt + (conversationId to now)
                    startReattachedRun(
                        runId = runId,
                        conversationId = conversationId,
                        operation = AgentRuntimeWire.OP_CHAT,
                    )
                } else {
                    if (conversationsById[conversationId] == null) {
                        updateConversation(conversationId, existing)
                    }
                    if (runStore.activeRunId(conversationId) != runId &&
                        !AgentRuntimeHistoryReducer.wasApplied(existing, runId)
                    ) {
                        startReattachedRun(
                            runId = runId,
                            conversationId = conversationId,
                            operation = AgentRuntimeWire.OP_CHAT,
                        )
                    }
                }
                refreshConversationSummaries()
                selectConversation(conversationId)
            }
            return true
        }

        // 若刚刚在查询活跃态瞬间结束，再补扫一次归档避免漏掉最后几十毫秒落盘的结果。
        importArchivedExternalRuns(includeIsolatedScheduledKey = archiveConversationKey)
        val exists = withContext(Dispatchers.Main.immediate) { conversationsById[conversationId] != null }
        if (!exists) return false
        ensureConversationLoaded(conversationId)
        withContext(Dispatchers.Main.immediate) {
            selectConversation(conversationId)
        }
        return true
    }

    private fun importExternalRun(archivedRun: AgentRunArchiveStore.ArchivedRun): String? {
        val runId = archivedRun.result.runId.ifBlank { archivedRun.handoff.id }
        if (runId.isBlank()) return null
        val payload = AgentExternalArchivePayload.from(archivedRun.handoff.payload) ?: return null
        val conversationId = archiveConversationId(
            source = archivedRun.handoff.source,
            conversationKey = payload.conversationKey,
        )
        val archivedEffort = payload.reasoningEffort
            ?: payload.thinkingEnabled?.let(ReasoningEffort::fromLegacy)
            ?: defaultReasoningEffort(null)
        val existingState = conversationsById[conversationId] ?: emptyChatState(
            archivedEffort.enablesReasoning
        ).copy(reasoningEffort = archivedEffort)
        val alreadyImported = AgentRuntimeHistoryReducer.wasApplied(existingState, runId) ||
            existingState.messages.any {
                it is AgentMessageUi &&
                    (it.id == "assistant-$runId" || it.id.startsWith("assistant-$runId-")) &&
                    !it.isStreaming
            }
        if (alreadyImported) return runId

        if (conversationTitles[conversationId].isNullOrBlank()) {
            conversationTitles = conversationTitles + (conversationId to payload.title)
        }
        if (runStore.activeRunId(conversationId) != null ||
            !runStore.register(runId, conversationId, observed = false)) return null
        updateConversation(
            conversationId,
            existingState.copy(
                input = "",
                isStreaming = true,
                thinkingEnabled = archivedEffort.enablesReasoning,
                reasoningEffort = archivedEffort,
                pendingImages = emptyList(),
                messages = existingState.messages +
                    UserMessageUi(
                        id = "user-$runId",
                        content = payload.userText,
                        images = archivedRun.userImagePreviews,
                        sentAtMillis = payload.sentAtMillis,
                    ) +
                    AgentMessageUi(
                        id = "assistant-$runId",
                        content = "",
                        isStreaming = true,
                        renderMarkdown = false,
                    ),
            )
        )
        archivedRun.events.forEach { event -> applyRunEvent(runId, event) }
        applyRunResult(runId, archivedRun.result)
        conversationUpdatedAt = conversationUpdatedAt + (conversationId to archivedRun.createdAt)
        return runId
    }

    fun updateThinkingEnabled(enabled: Boolean) {
        updateReasoningEffort(ReasoningEffort.fromLegacy(enabled))
    }

    fun updateReasoningEffort(effort: ReasoningEffort) {
        if (!homeState.isConversationLoaded) return
        if (isUnboundBlankDraft()) {
            currentDraftReasoningCustomized = true
        }
        // 选择任何普通档位都会关闭 Ultra。
        updateCurrentConversation(homeState.withReasoningEffortSelected(effort, currentReasoningCapabilities))
        if (selectedConversationId != null) persistConversations()
    }

    /** Ultra 是拉条的最后一档；当前模型没有高于 Default 的档位时忽略开启请求。 */
    fun updateUltraMode(enabled: Boolean) {
        if (!homeState.isConversationLoaded || homeState.ultraMode == enabled) return
        val next = homeState.withUltraModeSelected(enabled, currentReasoningCapabilities) ?: return
        if (isUnboundBlankDraft()) {
            currentDraftReasoningCustomized = true
        }
        updateCurrentConversation(next)
        if (selectedConversationId != null) persistConversations()
    }

    /** 目标模式开关：开启后下一条发出的消息成为本会话目标（见 dispatchMessageToConversation）。角色会话不提供。 */
    fun updateGoalModeArmed(armed: Boolean) {
        if (!homeState.isConversationLoaded || homeState.goalModeArmed == armed) return
        if (armed && homeState.roleplay != null) return
        updateCurrentConversation(homeState.copy(goalModeArmed = armed), updateTimestamp = false)
    }

    fun updateMapleDiveArmed(armed: Boolean) {
        if (!homeState.isConversationLoaded || homeState.mapleDiveArmed == armed) return
        updateCurrentConversation(homeState.copy(mapleDiveArmed = armed), updateTimestamp = false)
    }

    fun updateDraftGoalMaxContinuations(limit: Int) {
        if (selectedConversationId != null || !homeState.isConversationLoaded || homeState.roleplay != null || limit <= 0) return
        updateCurrentConversation(homeState.copy(draftGoalMaxContinuations = limit), updateTimestamp = false)
    }

    /**
     * 把运行中的前台子代理转到后台：父级调用立即返回、主对话继续，子代理结束后结果送回模型。
     * 是否转成以 Runtime 推送的子代理快照为准（后台标记），这里不预先改界面状态。
     */
    fun moveSubagentToBackground(messageId: String) {
        val (runId, toolCallId) = AgentRunMessageProjector.toolActivityRunAndCall(messageId) ?: return
        if (conversationIdForRun(runId) == null) return
        scope.launch(Dispatchers.IO) {
            AgentRuntimeClient(appContext, AndroidAgentLogger).moveSubagentToBackground(runId, toolCallId)
        }
    }

    fun toggleQuestionOption(messageId: String, questionId: String, optionId: String) {
        changeQuestionDraft(messageId) { request, draft ->
            draft.toggleOption(request, questionId, optionId)
        }
    }

    fun focusQuestionCustomAnswer(messageId: String, questionId: String) {
        changeQuestionDraft(messageId) { request, draft -> draft.focusCustomAnswer(request, questionId) }
    }

    fun updateQuestionCustomText(messageId: String, questionId: String, text: String) {
        changeQuestionDraft(messageId) { request, draft ->
            draft.withCustomText(request, questionId, text)
        }
    }

    fun navigateQuestion(messageId: String, questionId: String) {
        changeQuestionDraft(messageId, requirePending = false) { request, draft ->
            draft.navigate(request, questionId)
        }
    }

    private fun changeQuestionDraft(
        messageId: String,
        requirePending: Boolean = true,
        transform: (UserQuestionnaire, UserQuestionDraftUi) -> UserQuestionDraftUi,
    ) {
        val current = homeState
        val (runId, _) = AgentRunMessageProjector.toolActivityRunAndCall(messageId) ?: return
        if (requirePending && (!current.isStreaming || conversationIdForRun(runId) != selectedConversationId)) return
        val message = current.messages.filterIsInstance<ToolActivityMessageUi>().find { it.id == messageId } ?: return
        if (message.toolName != UserQuestion.TOOL_NAME) return
        val snapshot = UserQuestionSnapshot.decode(message.command) ?: return
        if (requirePending && (snapshot.answer != null || message.status != ToolActivityStatusUi.Running)) return
        val draft = current.questionDrafts[messageId] ?: UserQuestionDraftUi()
        if (draft.submitting) return
        updateCurrentConversation(current.copy(questionDrafts = current.questionDrafts +
            (messageId to transform(snapshot.request, draft))), updateTimestamp = false)
    }

    fun submitQuestionAnswer(messageId: String, questionId: String, customText: String) {
        val conversationId = selectedConversationId ?: return
        val (runId, toolCallId) = AgentRunMessageProjector.toolActivityRunAndCall(messageId) ?: return
        if (conversationIdForRun(runId) != conversationId || !homeState.isStreaming) return
        val message = homeState.messages.filterIsInstance<ToolActivityMessageUi>().find { it.id == messageId } ?: return
        if (message.toolName != UserQuestion.TOOL_NAME ||
            message.status != ToolActivityStatusUi.Running
        ) return
        val snapshot = UserQuestionSnapshot.decode(message.command) ?: return
        if (snapshot.answer != null || snapshot.request.questions.none { it.id == questionId }) return
        val draft = homeState.questionDrafts[messageId] ?: UserQuestionDraftUi()
        if (draft.submitting) return
        val confirmedDraft = draft.withCustomText(snapshot.request, questionId, customText)
        val answer = runCatching { snapshot.request.answer(confirmedDraft.replies(snapshot.request)) }.getOrNull()
        updateCurrentConversation(homeState.copy(questionDrafts = homeState.questionDrafts + (messageId to
            confirmedDraft.copy(submitting = answer != null, error =
                QuestionAnswerStatus.InvalidAnswer.takeIf { answer == null }))),
            updateTimestamp = false)
        if (answer == null) return
        scope.launch(Dispatchers.IO) {
            val receipt = AgentRuntimeClient(appContext, AndroidAgentLogger).answerQuestion(
                AgentRuntimeWire.QuestionAnswerRequest(runId, conversationId, toolCallId, answer.answers),
            )
            withContext(Dispatchers.Main) {
                val current = conversationsById[conversationId] ?: return@withContext
                val target = current.messages.filterIsInstance<ToolActivityMessageUi>().find { it.id == messageId }
                    ?: return@withContext
                val received = receipt.snapshot?.takeIf { it.request == snapshot.request && it.answer != null }
                // 确认回执与事件流可能先后抵达；同一个消息 ID 幂等合并，切换会话也只更新原会话。
                if (received != null && receipt.status in setOf(
                        QuestionAnswerStatus.Accepted,
                        QuestionAnswerStatus.AlreadyAnswered,
                    )
                ) {
                    val event = AgentEvent.ToolFinished(
                        round = AgentRunMessageProjector.toolActivityRound(messageId) ?: return@withContext,
                        toolCallId = toolCallId, name = target.toolName,
                        resultSummary = target.resultSummary.orEmpty(), imageCount = 0, imageBytes = 0,
                        success = true, command = received.encode(),
                    )
                    updateConversation(conversationId, current.copy(
                        messages = runMessageProjector.finishTool(runId, event, current.messages),
                        questionDrafts = current.questionDrafts + (messageId to UserQuestionDraftUi(
                            activeQuestionId = confirmedDraft.activeQuestionId,
                        )),
                    ))
                    persistConversations()
                } else if (target.status == ToolActivityStatusUi.Running &&
                    UserQuestionSnapshot.decode(target.command)?.answer == null
                ) {
                    updateConversation(conversationId, current.copy(questionDrafts = current.questionDrafts +
                        (messageId to confirmedDraft.copy(submitting = false, error = receipt.status))), updateTimestamp = false)
                }
            }
        }
    }

    /** 插件模型仅绑定当前会话；普通模型还会更新新会话和系统助手入口的默认模型。 */
    fun selectModel(modelId: String) {
        val pluginModel = PluginModelCatalog.isModelId(modelId)
        if (
            !homeState.isConversationLoaded ||
            homeState.isStreaming ||
            modelPickerState.isChanging ||
            (pluginModel && (homeState.roleplay != null || providers.enabledModel(modelId) == null)) ||
            modelPickerState.selectedModel?.id == modelId
        ) {
            return
        }
        updateCurrentConversation(homeState.copy(modelId = modelId))
        refreshConversationModel()
        if (selectedConversationId != null) persistConversations()
        if (pluginModel) return
        modelPickerState = modelPickerState.copy(isChanging = true)
        scope.launch(Dispatchers.IO) {
            try {
                RuntimeConfigRepository.setSelectedModelId(modelId)
                RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, appContext.getString(R.string.state_ui_model_switching_failed_please_try_again_later_4af439), Toast.LENGTH_SHORT).show()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    modelPickerState = modelPickerState.copy(isChanging = false)
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        conversationPaneState = conversationPaneState.copy(searchQuery = query)
        conversationSearchJob?.cancel()
        persistedSearchMatches = emptySet()
        summaryProjector.clearCache()
        refreshConversationSummaries()
        if (query.isBlank()) return
        conversationSearchJob = scope.launch {
            delay(200)
            try {
                persistedSearchMatches = AgentConversationStore.searchConversationIds(
                    appContext, query.trim(),
                    SystemNoticeCode.entries.filter { noticeText(it).contains(query.trim(), ignoreCase = true) },
                )
                refreshConversationSummaries()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AndroidAgentLogger.warn("Agent conversation search failed: type=${failure.safeLogType()}")
            }
        }
    }

    fun selectConversation(conversationId: String) {
        if (homeState.messageEdit != null) cancelMessageEdit()
        val state = conversationsById[conversationId] ?: return
        val selectionVersion = ++conversationSelectionVersion
        cancelHistoryPageLoad()
        conversationSelectionJob?.cancel()
        attachmentController.invalidatePendingOwner()
        currentDraftReasoningCustomized = false
        selectedConversationId = conversationId
        homeState = state
        conversationLoadFailed = false
        isLoadingConversation = !state.isConversationLoaded
        conversationPaneState = conversationPaneState.copy(selectedConversationId = conversationId)
        conversationSelectionJob = scope.launch {
            try {
                if (!ensureConversationLoaded(conversationId)) {
                    if (conversationSelectionVersion == selectionVersion) conversationLoadFailed = true
                    return@launch
                }
                if (conversationSelectionVersion != selectionVersion) return@launch
                refreshConversationModel()
                if (homeState.roleplayMessages.pendingRewrites.isNotEmpty() ||
                    homeState.replyVersions.values.any { it.pendingRunId != null }) refreshRuntimeResults()
                if (homeState.modelId != null && providers.enabledModel(homeState.modelId) == null) {
                    modelPickerState.selectedModel?.let { fallback ->
                        Toast.makeText(appContext, appContext.getString(
                            R.string.conversation_model_unavailable, fallback.displayName,
                        ), Toast.LENGTH_SHORT).show()
                    }
                }
                persistConversations()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AndroidAgentLogger.error("Agent conversation load failed: type=${failure.safeLogType()}")
                if (conversationSelectionVersion == selectionVersion) conversationLoadFailed = true
            } finally {
                if (conversationSelectionVersion == selectionVersion) isLoadingConversation = false
            }
        }
    }

    fun retryConversationLoad() {
        selectedConversationId?.let(::selectConversation)
    }

    private suspend fun ensureConversationLoaded(conversationId: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            conversationLoadMutex.withLock {
                val state = conversationsById[conversationId] ?: return@withLock false
                if (state.isConversationLoaded) return@withLock true
                synchronized(persistenceLock) { persistenceJob }?.join()
                var loaded = AgentConversationStore.loadConversation(appContext, conversationId)
                    ?: return@withLock false
                val current = conversationsById[conversationId] ?: return@withLock false
                if (current.conversationCharacterId != null &&
                    loaded.roleplay?.characterId == current.conversationCharacterId &&
                    (loaded.roleplay.characterName != current.conversationCharacterName ||
                        loaded.roleplay.avatarPath != current.conversationCharacterAvatarPath)
                ) {
                    synchronized(persistenceLock) { persistenceJob }?.join()
                    loaded = AgentConversationStore.loadConversation(appContext, conversationId)
                        ?: return@withLock false
                }
                val restored = loaded.copy(
                    input = current.input,
                    pendingImages = current.pendingImages,
                    pendingFileReferences = current.pendingFileReferences,
                )
                conversationPersistence.adoptConversation(
                    conversationId, restored, conversationTitles[conversationId].orEmpty(),
                    conversationUpdatedAt[conversationId] ?: 0L,
                    conversationId in conversationPinnedIds,
                )
                val latest = conversationsById[conversationId] ?: return@withLock false
                updateConversation(conversationId, restored.copy(
                    input = latest.input,
                    pendingImages = latest.pendingImages,
                    pendingFileReferences = latest.pendingFileReferences,
                ), updateTimestamp = false)
                refreshConversationSummaries()
                true
            }
        }

    private suspend fun <T> withLoadedConversations(ids: Set<String>, block: suspend () -> T): T {
        withContext(Dispatchers.Main.immediate) {
            ids.forEach { conversationContentPins[it] = (conversationContentPins[it] ?: 0) + 1 }
        }
        try {
            ids.forEach { id ->
                val loaded = ensureConversationLoaded(id)
                check(loaded || withContext(Dispatchers.Main.immediate) { id !in conversationsById }) {
                    "Conversation content unavailable"
                }
            }
            return block()
        } finally {
            withContext(Dispatchers.Main.immediate + NonCancellable) {
                ids.forEach { id ->
                    val count = (conversationContentPins[id] ?: 1) - 1
                    if (count == 0) conversationContentPins.remove(id) else conversationContentPins[id] = count
                }
                if (ids.isNotEmpty()) persistConversations()
            }
        }
    }

    fun loadEarlierMessages() = changeMessageWindow(loadEarlier = true)

    fun updateHistoryViewport(atLatest: Boolean) {
        if (!atLatest) {
            if (historyPageReleasesEarlier) cancelHistoryPageLoad()
        } else if (AgentConversationStore.shouldReleaseEarlierMessages(homeState.messages.size)) {
            changeMessageWindow(loadEarlier = false)
        }
    }

    private fun changeMessageWindow(loadEarlier: Boolean) {
        val conversationId = selectedConversationId ?: return
        if (historyPageJob?.isActive == true || !homeState.isConversationLoaded ||
            (loadEarlier && !homeState.hasEarlierMessages) ||
            homeState.isStreaming || homeState.messageEdit != null) return
        val pageVersion = ++historyPageVersion
        historyPageReleasesEarlier = !loadEarlier
        historyLoadState = ConversationHistoryLoadState.Loading
        historyPageJob = scope.launch {
            try {
                conversationLoadMutex.withLock {
                    if (historyPageVersion != pageVersion) return@withLock
                    // 翻页或释放旧页都先提交当前窗口，避免覆盖编辑结果或丢弃未保存的记录。
                    val state = conversationsById[conversationId] ?: return@withLock
                    val title = conversationTitles[conversationId].orEmpty()
                    val updatedAt = conversationUpdatedAt[conversationId] ?: 0L
                    check(persistConversations().await()) { "Conversation persistence failed" }
                    if (historyPageVersion != pageVersion) return@withLock
                    val page = if (loadEarlier) {
                        AgentConversationStore.loadEarlierMessages(appContext, conversationId, state.messageStartIndex)
                    } else {
                        AgentConversationStore.loadRecentMessages(appContext, conversationId)
                    }
                    if (historyPageVersion != pageVersion) return@withLock
                    val current = conversationsById[conversationId] ?: return@withLock
                    if (!current.canReplaceMessageWindowOf(state)) return@withLock
                    var window = RoleplayConversationReducer.decorate(state.copy(
                        messages = if (loadEarlier) page.messages + state.messages else page.messages,
                        messageStartIndex = page.startIndex,
                        hasEarlierMessages = page.hasEarlierMessages,
                    ))
                    window = window.copy(roleplayOriginalContents = AgentConversationStore.loadRoleplayMessageContents(
                        appContext, conversationId, RoleplayConversationReducer.requiredOriginalContentIds(window),
                    ))
                    // 取消发生在最后一个挂起点之后时，不再提交已作废的旧窗口，避免回滚刚发起的下一次翻页。
                    if (historyPageVersion != pageVersion) return@withLock
                    conversationPersistence.adoptConversation(
                        conversationId, window, title, updatedAt,
                        conversationId in conversationPinnedIds,
                    )
                    val latest = conversationsById[conversationId] ?: return@withLock
                    if (historyPageVersion != pageVersion || !latest.canReplaceMessageWindowOf(state)) return@withLock
                    updateConversation(conversationId, latest.copy(
                        messages = window.messages,
                        messageStartIndex = window.messageStartIndex,
                        hasEarlierMessages = window.hasEarlierMessages,
                        roleplayOriginalContents = window.roleplayOriginalContents,
                    ), updateTimestamp = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AndroidAgentLogger.error("Agent message page load failed: type=${failure.safeLogType()}")
                if (historyPageVersion == pageVersion && loadEarlier) {
                    historyLoadState = ConversationHistoryLoadState.Failed
                }
            } finally {
                if (historyPageVersion == pageVersion) {
                    historyPageReleasesEarlier = false
                    if (historyLoadState == ConversationHistoryLoadState.Loading) {
                        historyLoadState = ConversationHistoryLoadState.Idle
                    }
                }
            }
        }
    }

    private fun cancelHistoryPageLoad() {
        historyPageVersion += 1
        historyPageReleasesEarlier = false
        historyPageJob?.cancel()
        historyPageJob = null
        historyLoadState = ConversationHistoryLoadState.Idle
    }

    private suspend fun releaseInactiveConversations(saved: Map<String, AgentChatHomeUiState>) {
        conversationLoadMutex.withLock {
            for ((id, state) in saved) {
                // 较旧的排队保存可能在卸载后重新持有该会话基线，必须再次释放。
                if (conversationsById[id]?.isConversationLoaded != true) {
                    conversationPersistence.forgetConversation(id)
                    continue
                }
                if (!state.isConversationLoaded || id == selectedConversationId || id in conversationContentPins ||
                    state.isStreaming || runStore.activeRunId(id) != null ||
                    state.messageEdit != null || conversationsById[id] !== state) continue
                conversationPersistence.forgetConversation(id)
                if (id == selectedConversationId || id in conversationContentPins ||
                    runStore.activeRunId(id) != null || conversationsById[id] !== state) continue
                conversationsById = conversationsById + (id to AgentConversationStore.unloadConversation(state))
                summaryProjector.evict(id)
            }
        }
    }

    fun createConversation() {
        conversationSelectionVersion += 1
        cancelHistoryPageLoad()
        conversationSelectionJob?.cancel()
        isLoadingConversation = false
        conversationLoadFailed = false
        if (homeState.messageEdit != null) cancelMessageEdit()
        attachmentController.invalidatePendingOwner()
        currentDraftReasoningCustomized = false
        selectedConversationId = null
        homeState = emptyChatState(defaultReasoningEffort())
        refreshConversationModel()
        conversationPaneState = conversationPaneState.copy(
            selectedConversationId = null,
            searchQuery = "",
        )
        refreshConversationSummaries()
        persistConversations()
    }

    fun branchConversation(conversationId: String, messageId: String? = null, draftText: String = homeState.input) {
        val source = conversationsById[conversationId] ?: return
        if (branchingConversationId != null || persistencePaused || source.isStreaming || source.isCompacting ||
            source.messageEdit != null || source.roleplayMessages.pendingRewrites.isNotEmpty() ||
            (messageId != null && (selectedConversationId != conversationId || !source.isConversationLoaded)) ||
            runStore.activeRunId(conversationId) != null || conversationId in pendingConversationDeletes) return
        val selectionVersion = conversationSelectionVersion
        val sourceSelectionId = selectedConversationId
        val branchId = newConversationId()
        val baseTitle = appContext.getString(R.string.conversation_branch_title,
            conversationTitles[conversationId].orEmpty().ifBlank { appContext.getString(R.string.conversation_unnamed) })
        val taken = conversationTitles.values.toSet()
        var title = baseTitle
        var number = 2
        while (title in taken) title = "$baseTitle ${number++}"
        branchingConversationId = conversationId
        if (selectedConversationId == conversationId) {
            updateCurrentConversation(homeState.copy(input = draftText), updateTimestamp = false)
        }
        val sourceSaved = persistConversations()
        scope.launch {
            try {
                check(sourceSaved.await()) { "conversation_branch_source_save_failed" }
                // 事务提交后必须完成保存基线和 Main 状态的登记；页面销毁不能留下会被旧快照删除的分支。
                withContext(NonCancellable) {
                    val now = System.currentTimeMillis()
                    val created = synchronized(persistenceLock) {
                        check(!persistencePaused) { "conversation_branch_persistence_paused" }
                        val previous = persistenceJob
                        val persistence = conversationPersistence
                        async(Dispatchers.IO) {
                            previous?.join()
                            val targetId = messageId ?: run {
                                val outline = EtaDatabase.get(appContext).conversationDao().branchMessages(conversationId)
                                ConversationBranchBoundary.eligibleMessageIds(outline).lastOrNull()
                                    ?: throw ConversationBranchUnavailable()
                            }
                            persistence.branch(appContext, conversationId, targetId, branchId, title, now)
                        }.also { persistenceJob = it }
                    }.await()
                    withContext(Dispatchers.Main.immediate) {
                        // 分支沿用源对话的分组，共享同一份组内记忆。
                        io.github.mangi.eta.data.repository.ConversationGroupRepository.copyAssignment(conversationId, branchId)
                        conversationTitles = conversationTitles + (branchId to title)
                        conversationUpdatedAt = conversationUpdatedAt + (branchId to now)
                        updateConversation(branchId, created, updateTimestamp = false)
                        refreshConversationSummaries()
                        if (selectedConversationId == sourceSelectionId && conversationSelectionVersion == selectionVersion) {
                            selectConversation(branchId)
                        }
                        persistConversations()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ConversationBranchUnavailable) {
                Toast.makeText(appContext, R.string.conversation_branch_unavailable, Toast.LENGTH_LONG).show()
            } catch (failure: Exception) {
                AndroidAgentLogger.error("Conversation branch failed: type=${failure.safeLogType()}")
                Toast.makeText(appContext, R.string.conversation_branch_failed, Toast.LENGTH_LONG).show()
            } finally {
                branchingConversationId = null
            }
        }
    }

    fun startCharacterConversation(binding: RoleplayBinding, greeting: String) {
        createConversation()
        val id = newConversationId()
        val greetingId = "greeting-$id"
        val text = CharacterMacros.expand(
            text = greeting, card = CharacterCardCodec.decodeJson(binding.cardSnapshotJson),
            userName = binding.userName, userDescription = binding.userDescription,
        )
        val transcript = if (text.isBlank()) emptyList() else listOf(
            AgentModelClient.ConversationMessage(role = "assistant", content = text, messageId = greetingId),
        )
        currentDraftReasoningCustomized = false
        selectedConversationId = id
        homeState = emptyChatState(defaultReasoningEffort()).withCurrentReasoningCapabilities().copy(
            roleplay = binding,
            history = transcript,
            journal = transcript,
            messages = if (text.isBlank()) emptyList() else listOf(AgentMessageUi(greetingId, text, characterEditable = true)),
            roleplayMessages = RoleplayMessageState(links = if (text.isBlank()) emptyMap() else mapOf(
                greetingId to RoleplayMessageLink(greetingId),
            )),
        )
        conversationTitles = conversationTitles + (id to binding.characterName)
        updateConversation(id, homeState)
        refreshConversationModel()
        conversationPaneState = conversationPaneState.copy(selectedConversationId = id, searchQuery = "")
        refreshConversationSummaries()
        persistConversations()
    }

    /**
     * 把分享文件（maple_chat_v1）导入为一个新会话并切换过去，返回新会话 ID。
     * 消息按原顺序写入模型上下文与界面，后续可以直接接着问。
     */
    fun importSharedConversation(document: io.github.mangi.eta.data.share.SharedChatDocument): String {
        createConversation()
        val id = newConversationId()
        currentDraftReasoningCustomized = false
        selectedConversationId = id
        homeState = sharedConversationState(id, document)
        val title = document.title.trim().ifBlank {
            io.github.mangi.eta.core.AppStrings.get(R.string.data_share_import_default_title, "Imported conversation")
        }
        conversationTitles = conversationTitles + (id to title)
        updateConversation(id, homeState)
        conversationPaneState = conversationPaneState.copy(selectedConversationId = id, searchQuery = "")
        refreshConversationSummaries()
        persistConversations()
        return id
    }

    internal suspend fun importPluginConversation(
        document: SharedChatDocument,
        ensureAllowed: () -> Unit,
    ): String = withContext(Dispatchers.Main.immediate) {
        require(document.messages.isNotEmpty() && document.messages.all { message ->
            (message.role == SharedChatMessage.ROLE_USER || message.role == SharedChatMessage.ROLE_ASSISTANT) &&
                message.content.isNotBlank()
        }) { "conversation_import_invalid_messages" }
        ensureAllowed()
        val id = newConversationId()
        val state = sharedConversationState(id, document)
        val title = document.title.trim().ifBlank {
            io.github.mangi.eta.core.AppStrings.get(R.string.data_share_import_default_title, "Imported conversation")
        }
        val now = System.currentTimeMillis()
        applyConversations(setOf(id)) {
            AgentConversationStore.importConversation(appContext, id, title, state, now, ensureAllowed)
        }
        id
    }

    private fun sharedConversationState(id: String, document: SharedChatDocument): AgentChatHomeUiState {
        val transcript = document.messages.mapIndexed { index, message ->
            AgentModelClient.ConversationMessage(
                role = message.role,
                content = message.content,
                messageId = "import-$id-$index",
            )
        }
        val uiMessages = transcript.mapIndexed { index, message ->
            val messageId = message.messageId
            if (message.role == io.github.mangi.eta.data.share.SharedChatMessage.ROLE_USER) {
                val seconds = document.messages[index].createdAt
                UserMessageUi(id = messageId, content = message.content,
                    sentAtMillis = if (seconds in 1..Long.MAX_VALUE / 1_000) seconds * 1_000 else 0L)
            } else {
                AgentMessageUi(messageId, message.content)
            }
        }
        return emptyChatState(defaultReasoningEffort()).withCurrentReasoningCapabilities().copy(
            history = transcript,
            journal = transcript,
            messages = uiMessages,
        )
    }

    fun selectReplyCandidate(messageId: String, index: Int) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        val updated = if (homeState.roleplay != null) {
            RoleplayConversationReducer.select(homeState, messageId, index)
        } else {
            ReplyVersionReducer.select(homeState, messageId, index)
        } ?: return
        updateCurrentConversation(updated)
        refreshConversationSummaries()
        persistConversations()
    }

    fun deleteConversation(conversationId: String) {
        val runId = runStore.activeRunId(conversationId)
        if (runId != null) {
            pendingConversationDeletes.add(conversationId)
            stopRun(runId)
            return
        }
        deleteSettledConversation(conversationId)
    }

    private fun deleteSettledConversation(conversationId: String) {
        pendingConversationDeletes.remove(conversationId)
        titleGenerationJobs.remove(conversationId)?.cancel()
        pendingAutoTitleFallbacks.remove(conversationId)
        autoTitleAttemptedIds.remove(conversationId)
        autoGeneratedTitleIds.remove(conversationId)
        manuallyRenamedConversationIds.remove(conversationId)
        BrowserSessionRegistry.requestRemove(conversationId)
        io.github.mangi.eta.agent.subagent.SubagentSessionStore.clearConversation(conversationId)
        io.github.mangi.eta.data.repository.ConversationGroupRepository.forgetConversation(conversationId)
        scope.launch(Dispatchers.IO) { ConversationTaskRepository.delete(appContext, conversationId) }
        val wasSelected = selectedConversationId == conversationId
        conversationsById = conversationsById - conversationId
        conversationTitles = conversationTitles - conversationId
        conversationUpdatedAt = conversationUpdatedAt - conversationId
        conversationPinnedIds = conversationPinnedIds - conversationId
        if (wasSelected) {
            conversationSelectionVersion += 1
            cancelHistoryPageLoad()
            conversationSelectionJob?.cancel()
            isLoadingConversation = false
            conversationLoadFailed = false
            attachmentController.invalidatePendingOwner()
            val nextId = conversationsById.keys.firstOrNull()
            if (nextId != null) {
                selectedConversationId = nextId
                homeState = conversationsById.getValue(nextId)
            } else {
                currentDraftReasoningCustomized = false
                selectedConversationId = null
                homeState = emptyChatState(defaultReasoningEffort())
            }
            if (nextId != null) selectConversation(nextId) else refreshConversationModel()
        }
        conversationPaneState = conversationPaneState.copy(selectedConversationId = selectedConversationId)
        refreshConversationSummaries()
        persistConversations()
    }

    private fun abortPendingConversationDelete(conversationId: String) {
        if (pendingConversationDeletes.remove(conversationId)) {
            Toast.makeText(appContext, R.string.conversation_delete_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    fun renameConversation(conversationId: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isBlank()) return
        titleGenerationJobs.remove(conversationId)?.cancel()
        pendingAutoTitleFallbacks.remove(conversationId)
        autoTitleAttemptedIds.remove(conversationId)
        autoGeneratedTitleIds.remove(conversationId)
        manuallyRenamedConversationIds.add(conversationId)
        conversationTitles = conversationTitles + (conversationId to trimmed)
        conversationUpdatedAt = conversationUpdatedAt + (conversationId to System.currentTimeMillis())
        refreshConversationSummaries()
        persistConversations()
    }

    fun toggleConversationPin(conversationId: String) {
        if (conversationId !in conversationsById) return
        conversationPinnedIds = if (conversationId in conversationPinnedIds) {
            conversationPinnedIds - conversationId
        } else {
            conversationPinnedIds + conversationId
        }
        refreshConversationSummaries()
        persistConversations()
    }

    suspend fun exportConversationMarkdown(conversationId: String): String? {
        if (conversationId !in conversationsById) return null
        if (!persistConversations().await()) error(appContext.getString(R.string.conversation_persistence_failed))
        val title = conversationTitles[conversationId]?.takeIf { it.isNotBlank() }
            ?: appContext.getString(R.string.conversation_unnamed)
        return withContext(Dispatchers.IO) { ConversationMarkdownExporter.export(
            title = title,
            messages = AgentConversationStore.loadAllMessages(appContext, conversationId),
            labels = ConversationMarkdownExporter.Labels(
                user = appContext.getString(R.string.conversation_export_user),
                assistant = appContext.getString(R.string.conversation_export_assistant),
                thinking = appContext.getString(R.string.conversation_export_thinking),
                toolLineFormat = appContext.getString(R.string.conversation_export_tool_line),
                toolsLineFormat = appContext.getString(R.string.conversation_export_tools_line),
                argumentsFormat = appContext.getString(R.string.conversation_export_tool_arguments),
                resultFormat = appContext.getString(R.string.conversation_export_tool_result),
                imagesFormat = appContext.getString(R.string.conversation_export_images),
                toolStatusRunning = appContext.getString(R.string.tool_status_running),
                toolStatusSuccess = appContext.getString(R.string.tool_status_success),
                toolStatusFailed = appContext.getString(R.string.tool_status_failed),
                toolStatusUnknown = appContext.getString(R.string.tool_status_unknown),
                noticeStopped = noticeText(SystemNoticeCode.Stopped),
                noticeEmptyResult = noticeText(SystemNoticeCode.EmptyResult),
                noticeModelRetry = noticeText(SystemNoticeCode.ModelRetry),
                noticeContextCompaction = noticeText(SystemNoticeCode.ContextCompaction),
                noticeGoalContinued = noticeText(SystemNoticeCode.GoalContinued),
                noticeBackgroundSubagentsReturned = noticeText(SystemNoticeCode.BackgroundSubagentsReturned),
                noticeRuntimeFailed = noticeText(SystemNoticeCode.RuntimeFailed),
                noticeInterrupted = noticeText(SystemNoticeCode.Interrupted),
            ),
        ) }
    }

    private fun noticeText(code: SystemNoticeCode): String = appContext.getString(
        when (code) {
            SystemNoticeCode.Stopped -> R.string.system_notice_stopped
            SystemNoticeCode.EmptyResult -> R.string.system_notice_empty_result
            SystemNoticeCode.ContextCompaction -> R.string.context_compaction
            SystemNoticeCode.GoalContinued -> R.string.goal_notice_continued
            SystemNoticeCode.BackgroundSubagentsReturned -> R.string.subagent_notice_background_returned
            SystemNoticeCode.ModelRetry -> R.string.system_notice_model_retry
            SystemNoticeCode.RuntimeFailed -> R.string.system_notice_runtime_failed
            SystemNoticeCode.Interrupted -> R.string.system_notice_interrupted
        },
    )

    fun sendCurrentMessage(submittedText: String? = null) {
        submitOrQueueCurrentMessage(submittedText = submittedText, immediateInterrupt = false)
    }

    fun interruptAndSendCurrentMessage(submittedText: String? = null) {
        submitOrQueueCurrentMessage(submittedText = submittedText, immediateInterrupt = true)
    }

    fun steerQueuedMessage(id: String) {
        if (!homeState.isConversationLoaded) return
        val target = homeState.queuedMessages.firstOrNull { it.id == id } ?: return
        if (homeState.isStreaming && !homeState.isCompacting) {
            if (!target.canSteer) {
                val headState = AgentMessageQueueReducer.promoteToQueueHead(homeState, id)
                if (headState !== homeState) {
                    updateCurrentConversation(headState, updateTimestamp = false)
                }
                return
            }
            val fileReferences = target.pendingFileReferences.map { it.reference }
            if (
                !AgentFileReferencePolicy.canSend(
                    references = fileReferences,
                    terminalToolsEnabled = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS) &&
                        (Prefs.isToolEnabled("read_file") || Prefs.isToolEnabled("terminal")),
                )
            ) {
                Toast.makeText(
                    appContext,
                    appContext.getString(R.string.state_ui_file_path_reference_requires_opening_the_termina_deca4c),
                    Toast.LENGTH_SHORT,
                ).show()
                return
            }
            val (nextState, promoted) = AgentMessageQueueReducer.promoteToInterrupt(homeState, id)
            if (promoted == null) return
            updateCurrentConversation(nextState, updateTimestamp = false)
            steerToActiveRun(selectedConversationId, promoted)
        } else if (!homeState.isStreaming) {
            val (nextState, promoted) = AgentMessageQueueReducer.promoteToInterrupt(homeState, id)
            if (promoted == null) return
            updateCurrentConversation(nextState, updateTimestamp = false)
            dispatchQueuedMessage(selectedConversationId, promoted)
        }
    }

    fun recallQueuedMessage(id: String, currentDraftText: String) {
        if (!homeState.isConversationLoaded) return
        val nextState = AgentMessageQueueReducer.recallToDraft(
            state = homeState,
            currentInputText = currentDraftText,
            id = id,
        ) ?: return
        updateCurrentConversation(nextState, updateTimestamp = false)
    }

    fun removeQueuedMessage(id: String) {
        if (!homeState.isConversationLoaded) return
        val nextState = AgentMessageQueueReducer.remove(homeState, id)
        if (nextState !== homeState) {
            updateCurrentConversation(nextState, updateTimestamp = false)
        }
    }

    private fun submitOrQueueCurrentMessage(
        submittedText: String?,
        immediateInterrupt: Boolean,
        pluginProcessed: Boolean = false,
        mapleDive: Boolean = homeState.mapleDiveArmed,
    ) {
        if (!homeState.isConversationLoaded || homeState.isCompacting ||
            selectedConversationId in pendingConversationDeletes) return
        if (mapleDive) MapleDiveEntry.missingPermission(appContext)?.let {
            Toast.makeText(appContext, it, Toast.LENGTH_LONG).show()
            return
        }
        val prompt = if (pluginProcessed) submittedText.orEmpty() else ConversationReferenceCodec.format(
            (submittedText ?: homeState.input).trim(), conversationTitles,
            appContext.getString(R.string.conversation_unnamed),
        )
        val pendingImages = homeState.pendingImages
        val pendingFileReferences = homeState.pendingFileReferences
        if (prompt.isBlank() && pendingImages.isEmpty() && pendingFileReferences.isEmpty()) {
            return
        }
        if (!homeState.isStreaming) {
            homeState.messageEdit?.takeIf { it.preserveFollowingMessages }?.let { edit ->
                val updated = RoleplayConversationReducer.edit(homeState, edit.targetMessageId, prompt) ?: return
                updateCurrentConversation(updated.copy(
                    input = edit.previousInput,
                    pendingImages = edit.previousImages,
                    pendingFileReferences = edit.previousFileReferences,
                    messageEdit = null,
                ))
                refreshConversationSummaries()
                persistConversations()
                return
            }
        }
        val fileReferences = pendingFileReferences.map { it.reference }
        if (
            !AgentFileReferencePolicy.canSend(
                references = fileReferences,
                terminalToolsEnabled = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS) &&
                    (Prefs.isToolEnabled("read_file") || Prefs.isToolEnabled("terminal")),
            )
        ) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.state_ui_file_path_reference_requires_opening_the_termina_deca4c),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }

        if (!pluginProcessed && PluginHooks.hasBeforeSend()) {
            val conversationId = selectedConversationId
            val selectionVersion = conversationSelectionVersion
            val submissionModelId = homeState.effectiveModelId
            val edit = homeState.messageEdit
            if (pluginSendJob?.isActive == true) {
                restorePluginSubmission(conversationId, prompt, edit)
                return
            }
            val job = scope.launch(start = CoroutineStart.LAZY) {
                var accepted = false
                try {
                    val result = PluginHooks.beforeSend(conversationId.orEmpty(), prompt) { warning ->
                        Toast.makeText(appContext, warning, Toast.LENGTH_LONG).show()
                    }
                    result.blockedBy?.let { title ->
                        Toast.makeText(appContext, appContext.getString(R.string.maple_plugin_hooks_blocked, title),
                            Toast.LENGTH_LONG).show()
                    }
                    if (!result.allowed || selectedConversationId != conversationId ||
                        conversationSelectionVersion != selectionVersion || homeState.messageEdit != edit ||
                        homeState.effectiveModelId != submissionModelId ||
                        homeState.pendingImages != pendingImages ||
                        homeState.pendingFileReferences != pendingFileReferences) return@launch
                    accepted = true
                    pluginSendJob = null
                    submitOrQueueCurrentMessage(result.text, immediateInterrupt, pluginProcessed = true, mapleDive = mapleDive)
                } finally {
                    if (!accepted) restorePluginSubmission(conversationId, prompt, edit)
                    if (pluginSendJob === coroutineContext[Job]) pluginSendJob = null
                }
            }
            pluginSendJob = job
            job.start()
            return
        }

        if (homeState.isStreaming) {
            val queued = QueuedMessageUi(
                id = "queue-${UUID.randomUUID()}",
                content = prompt,
                pendingImages = pendingImages,
                pendingFileReferences = pendingFileReferences,
                immediateInterrupt = immediateInterrupt && !mapleDive,
                mapleDive = mapleDive,
            )
            if (immediateInterrupt && !queued.canSteer) {
                updateCurrentConversation(
                    state = AgentMessageQueueReducer.enqueueAtHead(homeState, queued),
                    updateTimestamp = false,
                )
                return
            }
            updateCurrentConversation(
                state = AgentMessageQueueReducer.enqueue(homeState, queued),
                updateTimestamp = false,
            )
            if (immediateInterrupt) {
                steerToActiveRun(selectedConversationId, queued)
            }
            return
        }

        val edit = homeState.messageEdit
        if (edit == null && selectedConversationId?.isReadOnlyExternalArchiveConversation() == true) {
            moveCurrentDraftToNewConversation()
        }

        val editBoundary = edit?.let {
            AgentConversationRevisionReducer.boundary(homeState, it.targetMessageId)
        }
        if (edit != null && editBoundary == null) {
            cancelMessageEdit()
            return
        }

        val conversationId = selectedConversationId ?: newConversationId().also {
            selectedConversationId = it
            // 侧栏正在看某个分组时新建的对话，归入该分组。
            io.github.mangi.eta.data.repository.ConversationGroupRepository.assignNewConversation(it)
        }
        dispatchMessageToConversation(
            conversationId = conversationId,
            state = homeState,
            prompt = prompt,
            pendingImages = pendingImages,
            pendingFileReferences = pendingFileReferences,
            editBoundary = editBoundary,
            mapleDive = mapleDive,
        )
    }

    private fun restorePluginSubmission(conversationId: String?, prompt: String, edit: MessageEditUiState?) {
        val state = if (conversationId == selectedConversationId) homeState else conversationsById[conversationId]
        if (state == null) {
            if (ComposerDraftStore.text(appContext).isBlank()) ComposerDraftStore.update(appContext, prompt)
            return
        }
        if (state.messageEdit != edit) return
        val currentDraft = if (conversationId == selectedConversationId && state.messageEdit == null) {
            ComposerDraftStore.text(appContext)
        } else state.input
        val restored = if (currentDraft.isNotBlank() && currentDraft != prompt) "$prompt\n$currentDraft" else prompt
        if (conversationId == selectedConversationId && state.messageEdit == null) {
            ComposerDraftStore.update(appContext, restored)
        }
        val next = state.copy(input = restored, inputSyncVersion = state.inputSyncVersion + 1)
        if (conversationId == selectedConversationId) updateCurrentConversation(next, updateTimestamp = false)
        else if (conversationId != null) updateConversation(conversationId, next, updateTimestamp = false)
    }

    private fun steerToActiveRun(
        conversationId: String?,
        item: QueuedMessageUi,
    ) {
        if (item.id in steeringJobs) return
        val targetConversationId = conversationId ?: return
        fun demoteToQueueHead() {
            val current = conversationsById[targetConversationId] ?: return
            val demoted = AgentMessageQueueReducer.clearInterruptFlag(current, item.id)
            if (demoted !== current) {
                updateConversation(targetConversationId, demoted, updateTimestamp = false)
            }
        }
        val activeRunId = runStore.activeRunId(targetConversationId)
        if (!item.canSteer) {
            demoteToQueueHead()
            return
        }
        val steerPrompt = AgentFileReferencePromptCodec.format(
            item.content,
            item.pendingFileReferences.map { it.reference },
        ).trim()
        if (activeRunId == null || runStore.isSettling(activeRunId) || (steerPrompt.isBlank() && item.pendingImages.isEmpty())) {
            demoteToQueueHead()
            return
        }
        val previousSteeringJob = steeringJobs.values.lastOrNull { it.first == activeRunId }?.second
        val steeringJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            previousSteeringJob?.join()
            val outcome = runInterruptible {
                AgentRuntimeClient(appContext, AndroidAgentLogger).steerRun(
                    runId = activeRunId,
                    text = steerPrompt,
                    images = item.pendingImages.map { image ->
                        AgentModelClient.ModelImage(
                            reference = image.uri,
                            mimeType = image.mimeType,
                            bytes = 0,
                            source = "user_attach",
                        )
                    },
                    clientMessageId = item.id,
                    imagePreviews = item.pendingImages.map { it.dataUrl },
                )
            }
            withContext(Dispatchers.Main) {
                val current = conversationsById[targetConversationId] ?: return@withContext
                if (current.queuedMessages.none { it.id == item.id }) return@withContext
                when (outcome) {
                    is AgentRuntimeClient.SteerOutcome.Accepted -> {
                        if (outcome.supplementIndex > 0) {
                            insertSupplementMessage(
                                runId = activeRunId,
                                index = outcome.supplementIndex,
                                text = steerPrompt,
                                images = item.pendingImages.map { it.dataUrl },
                                removeQueuedMessageId = item.id,
                                persist = true,
                            )
                        } else {
                            val updated = AgentMessageQueueReducer.remove(current, item.id)
                            if (updated !== current) {
                                updateConversation(targetConversationId, updated, updateTimestamp = false)
                            }
                        }
                    }
                    AgentRuntimeClient.SteerOutcome.Rejected,
                    AgentRuntimeClient.SteerOutcome.Unavailable,
                    -> demoteToQueueHead()
                }
            }
        }
        steeringJobs[item.id] = activeRunId to steeringJob
        steeringJob.invokeOnCompletion {
            scope.launch(Dispatchers.Main.immediate) { steeringJobs.remove(item.id) }
        }
        steeringJob.start()
    }

    private fun dispatchQueuedMessage(
        conversationId: String?,
        item: QueuedMessageUi,
    ) {
        val targetConversationId = conversationId ?: return
        if (targetConversationId in pendingConversationDeletes) return
        val state = conversationsById[targetConversationId] ?: return
        if (state.isStreaming || state.isCompacting) return
        val fileReferences = item.pendingFileReferences.map { it.reference }
        if (
            !AgentFileReferencePolicy.canSend(
                references = fileReferences,
                terminalToolsEnabled = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS) &&
                    (Prefs.isToolEnabled("read_file") || Prefs.isToolEnabled("terminal")),
            )
        ) {
            Toast.makeText(
                appContext,
                appContext.getString(R.string.state_ui_file_path_reference_requires_opening_the_termina_deca4c),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        dispatchMessageToConversation(
            conversationId = targetConversationId,
            state = state,
            prompt = item.content,
            pendingImages = item.pendingImages,
            pendingFileReferences = item.pendingFileReferences,
            editBoundary = null,
            preserveCurrentDraft = true,
            mapleDive = item.mapleDive,
        )
    }

    private fun dispatchMessageToConversation(
        conversationId: String,
        state: AgentChatHomeUiState,
        prompt: String,
        pendingImages: List<PendingImageUi>,
        pendingFileReferences: List<PendingFileReferenceUi>,
        editBoundary: AgentConversationRevisionReducer.Boundary?,
        preserveCurrentDraft: Boolean = false,
        mapleDive: Boolean = false,
    ) {
        val fileReferences = pendingFileReferences.map { it.reference }
        val runtimePrompt = AgentFileReferencePromptCodec.format(prompt, fileReferences)
        val runId = "run-${UUID.randomUUID()}"
        val userMessage = UserMessageUi(
            id = editBoundary?.userMessage?.id ?: "user-$runId",
            content = runtimePrompt,
            images = pendingImages.map { it.dataUrl },
            isEdited = editBoundary != null,
            sentAtMillis = editBoundary?.userMessage?.sentAtMillis ?: System.currentTimeMillis(),
        )
        val history = editBoundary?.historyPrefix ?: state.history
        val messages = if (editBoundary == null) {
            state.messages + userMessage
        } else {
            state.messages.take(editBoundary.userMessageIndex) + userMessage
        }
        val userHistoryMessage = AgentModelClient.buildUserHistoryMessage(
            text = runtimePrompt,
            images = pendingImages.toHistoryImages(),
        ).copy(messageId = userMessage.id)

        val currentTitle = conversationTitles[conversationId]
        val roleplay = state.roleplay
        // 目标模式下发出的这条消息成为会话目标；Runtime 读取目标前在准备阶段写入，发出后关闭开关。
        val goalObjective = prompt.trim().takeIf { state.goalModeArmed && roleplay == null && it.isNotEmpty() }
        val oldAutoTitle = editBoundary
            ?.takeIf { it.userMessageIndex == 0 }
            ?.userMessage
            ?.content
            ?.defaultConversationTitleFromMessage()
        val nextAutoTitle = defaultConversationTitle(prompt, fileReferences)
        val hasPriorUserMessages = state.hasEarlierMessages || state.messages.any { it is UserMessageUi }
        val isInitialTurn = editBoundary == null &&
            !conversationId.isReadOnlyExternalArchiveConversation() &&
            if (roleplay == null) {
                state.messages.isEmpty() && !state.hasEarlierMessages
            } else {
                // 角色会话在用户首次发言前可能已包含开场白，按是否存在用户消息判定首轮。
                !hasPriorUserMessages
            }
        val canAutoTitleInitialTurn = isInitialTurn &&
            conversationId !in manuallyRenamedConversationIds &&
            conversationId !in autoGeneratedTitleIds &&
            (currentTitle.isNullOrBlank() || (roleplay != null && currentTitle == roleplay.characterName))
        val isEditingFirstTurnWithAutoTitle = editBoundary?.userMessageIndex == 0 &&
            roleplay == null &&
            conversationId !in manuallyRenamedConversationIds &&
            (currentTitle == oldAutoTitle || currentTitle.isNullOrBlank() || conversationId in autoGeneratedTitleIds)
        val title = when {
            isEditingFirstTurnWithAutoTitle -> nextAutoTitle
            canAutoTitleInitialTurn -> nextAutoTitle.ifBlank { roleplay?.characterName.orEmpty() }
            else -> currentTitle?.takeIf(String::isNotBlank) ?: nextAutoTitle
        }
        if (canAutoTitleInitialTurn || isEditingFirstTurnWithAutoTitle) {
            titleGenerationJobs.remove(conversationId)?.cancel()
            autoTitleAttemptedIds.remove(conversationId)
            autoGeneratedTitleIds.remove(conversationId)
            pendingAutoTitleFallbacks[conversationId] = title
        } else {
            pendingAutoTitleFallbacks.remove(conversationId)
        }

        conversationTitles = conversationTitles + (conversationId to title)
        if (selectedConversationId == conversationId) {
            conversationPaneState = conversationPaneState.copy(selectedConversationId = conversationId)
        }
        // 编辑后重发：被裁掉的消息不再保留旧问题的候选与正文链接。
        val sendState = editBoundary?.let {
            RoleplayConversationReducer.pruneForResend(
                ReplyVersionReducer.prune(state, it.userMessageIndex), messages, it.userMessage.id,
            )
        } ?: state
        launchConversationRun(
            conversationId = conversationId,
            runId = runId,
            prompt = runtimePrompt,
            images = pendingImages,
            history = history,
            userHistoryMessage = userHistoryMessage,
            messages = messages,
            state = if (preserveCurrentDraft) {
                sendState.copy(
                    history = history,
                    journal = editBoundary?.journalPrefix ?: state.journal,
                    messageEdit = null,
                    goalModeArmed = state.goalModeArmed && goalObjective == null,
                )
            } else {
                sendState.copy(
                    history = history,
                    journal = editBoundary?.journalPrefix ?: state.journal,
                    input = "",
                    pendingImages = emptyList(),
                    pendingFileReferences = emptyList(),
                    messageEdit = null,
                    mapleDiveArmed = false,
                    goalModeArmed = state.goalModeArmed && goalObjective == null,
                )
            },
            reasoningEffort = state.reasoningEffort,
            goalObjective = goalObjective,
            mapleDive = mapleDive,
        )
    }

    fun beginMessageEdit(messageId: String) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        // 角色会话里只有角色回复原地改写（留下改写候选、后续消息不动）；用户自己的消息与普通会话一样，
        // 编辑后从这条消息起重新发送。
        val characterReply = if (homeState.roleplay != null) {
            homeState.messages.firstOrNull { it.id == messageId } as? AgentMessageUi
        } else {
            null
        }
        if (characterReply != null) {
            if (messageId !in homeState.roleplayMessages.links) return
            updateCurrentConversation(homeState.copy(
                input = characterReply.content, pendingImages = emptyList(), pendingFileReferences = emptyList(),
                messageEdit = MessageEditUiState(messageId, homeState.input, homeState.pendingImages,
                    homeState.pendingFileReferences, hasLaterTurns = false, preserveFollowingMessages = true),
            ))
            return
        }
        val boundary = revisionBoundary(messageId) ?: return
        val images = boundary.userMessage.images.mapIndexed { index, dataUrl ->
            PendingImageUi(
                id = "edit-${boundary.userMessage.id}-$index",
                uri = dataUrl,
                dataUrl = dataUrl,
                mimeType = dataUrl.imageMimeType(),
            )
        }
        val parsedPrompt = AgentFileReferencePromptCodec.parse(boundary.userMessage.content)
        val fileReferences = parsedPrompt.references.mapIndexed { index, reference ->
            PendingFileReferenceUi(
                id = "edit-${boundary.userMessage.id}-file-$index",
                reference = reference,
            )
        }
        updateCurrentConversation(
            homeState.copy(
                input = parsedPrompt.request,
                pendingImages = images,
                pendingFileReferences = fileReferences,
                messageEdit = MessageEditUiState(
                    targetMessageId = boundary.userMessage.id,
                    previousInput = homeState.input,
                    previousImages = homeState.pendingImages,
                    previousFileReferences = homeState.pendingFileReferences,
                    hasLaterTurns = boundary.laterTurnCount > 0,
                ),
            )
        )
        if (boundary.contextWasCompacted) showCompactedRevisionNotice()
    }

    fun cancelMessageEdit() {
        val edit = homeState.messageEdit ?: return
        updateCurrentConversation(
            homeState.copy(
                input = edit.previousInput,
                pendingImages = edit.previousImages,
                pendingFileReferences = edit.previousFileReferences,
                messageEdit = null,
            )
        )
    }

    fun messageRevisionImpact(messageId: String): MessageRevisionImpact? =
        if (homeState.roleplay != null && messageId.startsWith("greeting-")) MessageRevisionImpact(0)
        else revisionBoundary(messageId)?.let { boundary ->
            MessageRevisionImpact(laterTurnCount = boundary.laterTurnCount)
        }

    fun messageRegenerateImpact(messageId: String): MessageRevisionImpact? {
        val answer = homeState.messages.firstOrNull { it.id == messageId } is AgentMessageUi
        if (answer && homeState.roleplay != null && messageId in homeState.roleplayMessages.links) {
            return MessageRevisionImpact(0, keepsReply = true)
        }
        return messageRevisionImpact(messageId)?.copy(keepsReply = answer && homeState.roleplay == null)
    }

    private fun revisionBoundary(messageId: String): AgentConversationRevisionReducer.Boundary? =
        AgentConversationRevisionReducer.boundary(homeState, messageId).also { boundary ->
            if (boundary == null && homeState.hasEarlierMessages) {
                Toast.makeText(appContext, R.string.conversation_load_turn_start, Toast.LENGTH_SHORT).show()
            }
        }

    fun deleteMessageTurn(messageId: String) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        val conversationId = selectedConversationId ?: return
        if (homeState.roleplay != null && messageId.startsWith("greeting-")) {
            val originalId = homeState.roleplayMessages.links[messageId]?.transcriptMessageId ?: return
            val updated = homeState.copy(
                messages = homeState.messages.filterNot { it.id == messageId },
                journal = homeState.journal.filterNot { it.messageId == originalId },
                history = homeState.history.filterNot { it.messageId == originalId || it.contextSummary },
                roleplayMessages = homeState.roleplayMessages.copy(
                    links = homeState.roleplayMessages.links - messageId,
                    revisions = homeState.roleplayMessages.revisions - messageId,
                ),
            )
            val history = RoleplayConversationReducer.projectJournal(updated) ?: return
            updateConversation(conversationId, updated.copy(history = history))
            refreshConversationSummaries()
            persistConversations()
            return
        }
        if (revisionBoundary(messageId) == null) return
        val removed = AgentConversationRevisionReducer.deleteFromTurn(homeState, messageId) ?: return
        val removedIds = homeState.messages.mapTo(mutableSetOf()) { it.id }.apply {
            removeAll(removed.messages.map { it.id }.toSet())
        }
        val revised = if (removed.roleplay == null) removed else removed.copy(roleplayMessages = removed.roleplayMessages.copy(
            links = removed.roleplayMessages.links.filterKeys { it !in removedIds },
            revisions = removed.roleplayMessages.revisions.filterKeys { it !in removedIds },
        ))
        if (revised.messages.isEmpty() && !revised.hasEarlierMessages) {
            titleGenerationJobs.remove(conversationId)?.cancel()
            pendingAutoTitleFallbacks.remove(conversationId)
            autoTitleAttemptedIds.remove(conversationId)
            autoGeneratedTitleIds.remove(conversationId)
            manuallyRenamedConversationIds.remove(conversationId)
            conversationsById = conversationsById - conversationId
            conversationTitles = conversationTitles - conversationId
            conversationUpdatedAt = conversationUpdatedAt - conversationId
            attachmentController.invalidatePendingOwner()
            currentDraftReasoningCustomized = false
            selectedConversationId = null
            homeState = emptyChatState(defaultReasoningEffort())
            refreshConversationModel()
            conversationPaneState = conversationPaneState.copy(selectedConversationId = null)
            refreshConversationSummaries()
            persistConversations()
            return
        }
        updateConversation(conversationId, revised)
        refreshConversationSummaries()
        persistConversations()
    }

    fun regenerateMessage(messageId: String) {
        if (homeState.isStreaming || homeState.messageEdit != null || isBranchingCurrentConversation) return
        val conversationId = selectedConversationId ?: return
        // 已关联的角色正文沿用原地改写候选；普通回复保留包含工具记录的整轮版本。
        val characterReply = if (homeState.roleplay != null && messageId in homeState.roleplayMessages.links) {
            homeState.messages.firstOrNull { it.id == messageId } as? AgentMessageUi
        } else {
            null
        }
        if (characterReply != null) {
            val prefix = RoleplayConversationReducer.rewriteHistory(homeState, messageId) ?: return
            val runId = "run-${UUID.randomUUID()}"
            launchConversationRun(
                conversationId, runId, characterReply.content, emptyList(), prefix, null, homeState.messages,
                homeState.copy(roleplayMessages = homeState.roleplayMessages.copy(
                    pendingRewrites = homeState.roleplayMessages.pendingRewrites + (runId to messageId),
                )), homeState.reasoningEffort, operation = AgentRuntimeWire.OP_REWRITE_REPLY,
                rewriteTargetMessageId = messageId,
            )
            return
        }
        val boundary = revisionBoundary(messageId) ?: return
        val images = boundary.userMessage.images.mapIndexed { index, dataUrl ->
            PendingImageUi(
                id = "regenerate-${boundary.userMessage.id}-$index",
                uri = dataUrl,
                dataUrl = dataUrl,
                mimeType = dataUrl.imageMimeType(),
            )
        }
        val runId = "run-${UUID.randomUUID()}"
        val userHistoryMessage = AgentModelClient.buildUserHistoryMessage(
            text = boundary.userMessage.content,
            images = images.toHistoryImages(),
        ).copy(messageId = boundary.userMessage.id)
        if (boundary.contextWasCompacted) showCompactedRevisionNotice()
        val keptMessages = homeState.messages.take(boundary.userMessageIndex + 1)
        val revised = if (homeState.roleplay == null) {
            ReplyVersionReducer.begin(homeState, boundary, runId)
        } else {
            RoleplayConversationReducer.pruneForResend(homeState, keptMessages, boundary.userMessage.id)
        }
        launchConversationRun(
            conversationId = conversationId,
            runId = runId,
            prompt = boundary.userMessage.content,
            images = images,
            history = boundary.historyPrefix,
            userHistoryMessage = userHistoryMessage,
            messages = keptMessages,
            state = revised.copy(
                history = boundary.historyPrefix,
                journal = boundary.journalPrefix,
            ),
            reasoningEffort = homeState.reasoningEffort,
        )
    }

    fun compactCurrentContext() {
        val conversationId = selectedConversationId ?: return
        if (isBranchingCurrentConversation || runStore.activeRunId(conversationId) != null || !homeState.canCompactContext || modelPickerState.isChanging) return
        launchConversationRun(
            conversationId = conversationId,
            runId = java.util.UUID.randomUUID().toString(),
            prompt = "", images = emptyList(), history = homeState.history,
            userHistoryMessage = null, messages = homeState.messages, state = homeState,
            reasoningEffort = homeState.reasoningEffort, operation = AgentRuntimeWire.OP_COMPACT,
        )
    }

    private fun launchConversationRun(
        conversationId: String,
        runId: String,
        prompt: String,
        images: List<PendingImageUi>,
        history: List<AgentModelClient.ConversationMessage>,
        userHistoryMessage: AgentModelClient.ConversationMessage?,
        messages: List<AgentChatMessageUi>,
        state: AgentChatHomeUiState,
        reasoningEffort: ReasoningEffort,
        operation: String = AgentRuntimeWire.OP_CHAT,
        rewriteTargetMessageId: String? = null,
        goalObjective: String? = null,
        mapleDive: Boolean = false,
    ) {
        if (conversationId in pendingConversationDeletes || !runStore.register(runId, conversationId)) return
        if (mapleDive && operation == AgentRuntimeWire.OP_CHAT) MapleDiveEntry.startMirror(appContext, runId)
        if (operation == AgentRuntimeWire.OP_CHAT) pluginLiveRunIds += runId
        // 发送即绑定：会话记住本轮实际使用的模型，回落到默认模型时也随之更新。
        val runModelId = state.effectiveModelId
        val runCapabilities = providers.enabledModel(runModelId)?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
        // Ultra 按本轮实际模型重新收敛：仍可用时强度取最高档；普通档位与原 normalize 结果一致。
        val runSelection = AgentUltraMode.normalize(reasoningEffort, state.ultraMode, runCapabilities)
        val runReasoningEffort = runSelection.effort
        // 只有普通对话轮次按 Ultra 编排；压缩与角色改写不开放子代理。
        val ultraRun = runSelection.ultraMode && operation == AgentRuntimeWire.OP_CHAT
        val draftGoalMaxContinuations = state.draftGoalMaxContinuations.takeIf {
            operation == AgentRuntimeWire.OP_CHAT && state.roleplay == null && conversationId !in conversationsById
        }

        updateConversation(
            conversationId,
            state.copy(
                modelId = runModelId,
                isStreaming = true,
                history = if (operation == AgentRuntimeWire.OP_REWRITE_REPLY) state.history else history + listOfNotNull(userHistoryMessage),
                journal = state.journal.ifEmpty { state.history } + listOfNotNull(userHistoryMessage),
                isCompacting = operation == AgentRuntimeWire.OP_COMPACT,
                messages = messages,
                messageEdit = null,
            )
        )
        refreshConversationSummaries()
        val initialPersistence = persistConversations()

        val preparationJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            // write-ahead：用户消息未提交前不把可能产生副作用的 run 交给 Runtime。
            if (!initialPersistence.await()) {
                withContext(Dispatchers.Main) {
                    applyRunResult(
                        runId,
                        AgentRuntimeWire.RunResult(
                            runId = runId,
                            ok = false,
                            content = "",
                            error = appContext.getString(R.string.conversation_persistence_failed),
                        )
                    )
                }
                return@launch
            }
            state.roleplay?.let { binding ->
                try {
                    CharacterRepository.initialize(appContext)
                    CharacterRepository.get(binding.characterId)?.let { profile ->
                        val updatedBinding = binding.copy(
                            cardSnapshotJson = CharacterCardCodec.encodeJson(profile.card),
                            characterName = profile.card.name, avatarPath = profile.avatarPath,
                        )
                        val saved = withContext(Dispatchers.Main) {
                            conversationsById[conversationId]?.let { current ->
                                updateConversation(conversationId, current.copy(roleplay = updatedBinding))
                            }
                            persistConversations()
                        }.await()
                        check(saved) { appContext.getString(R.string.ui_misc_character_save_failed) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    AndroidAgentLogger.warnThrottled("character_run_prepare_failed") {
                        "Character preparation failed: type=${failure.safeLogType()}"
                    }
                    withContext(Dispatchers.Main) {
                        applyRunResult(runId, AgentRuntimeWire.RunResult(runId, false, "", appContext.getString(R.string.ui_misc_character_prepare_failed),
                            operation = operation, rewriteTargetMessageId = rewriteTargetMessageId))
                    }
                    return@launch
                }
            }
            val config = RuntimeConfigRepository.runtimeConfigFor(
                runModelId, allowPluginModels = state.roleplay == null,
            )?.copy(
                terminalTools = agentBooleanForUi(Prefs.Keys.AGENT_TERMINAL_TOOLS),
                browserTools = agentBooleanForUi(Prefs.Keys.AGENT_BROWSER_TOOLS),
                deviceDirectTools = agentBooleanForUi(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
                deviceSensitiveReadTools =
                    agentBooleanForUi(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
                deviceSensitiveActionTools =
                    agentBooleanForUi(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
                // Ultra 本会话的 run 即使全局子代理开关关闭也开放委派工具。
                subagentTools = AgentUltraMode.subagentToolsForRun(
                    globalEnabled = agentBooleanForUi(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
                    ultraRun = ultraRun,
                ),
                ultraMode = ultraRun,
                thinkingEnabled = runReasoningEffort.enablesReasoning,
                reasoningEffort = runReasoningEffort,
            )
            if (config == null) {
                withContext(Dispatchers.Main) {
                    applyRunResult(
                        runId,
                        AgentRuntimeWire.RunResult(
                            runId = runId,
                            ok = false,
                            content = "",
                            error = appContext.getString(
                                if (PluginModelCatalog.isModelId(runModelId)) R.string.maple_inference_model_unavailable
                                else R.string.state_ui_please_configure_the_model_provider_and_model_fi_a36e15,
                            ),
                        )
                    )
                }
                return@launch
            }
            if (draftGoalMaxContinuations != null || (goalObjective != null && operation == AgentRuntimeWire.OP_CHAT)) {
                // 草稿轮数和目标必须在 Runtime 开始本轮之前落盘。
                val goalFailure = runCatching {
                    draftGoalMaxContinuations?.let {
                        ConversationTaskRepository.setMaxContinuations(appContext, conversationId, it)
                    }
                    if (goalObjective != null) {
                        ConversationTaskRepository.startGoal(appContext, conversationId, goalObjective)
                    }
                }.exceptionOrNull()
                if (goalFailure != null) {
                    AndroidAgentLogger.warnThrottled("goal_start_failed") {
                        "Goal could not be saved: type=${goalFailure.safeLogType()}"
                    }
                    withContext(Dispatchers.Main) {
                        applyRunResult(
                            runId,
                            AgentRuntimeWire.RunResult(
                                runId = runId,
                                ok = false,
                                content = "",
                                error = appContext.getString(
                                    R.string.goal_start_failed,
                                    goalFailure.localizedMessage?.takeIf(String::isNotBlank) ?: goalFailure.safeLogType(),
                                ),
                            ),
                        )
                    }
                    return@launch
                }
            }
            val modelImages = images.map { p ->
                AgentModelClient.ModelImage(
                    reference = p.uri,
                    mimeType = p.mimeType,
                    bytes = 0,
                    source = "user_attach",
                )
            }
            if (withContext(Dispatchers.Main) { runStore.isStopRequested(runId) }) {
                withContext(Dispatchers.Main) {
                    applyRunResult(runId, AgentRuntimeWire.RunResult(runId, false, "", "已停止", operation = operation))
                }
                return@launch
            }
            val result = runInterruptible {
                AgentRuntimeClient(appContext, AndroidAgentLogger).run(
                    request = AgentRuntimeWire.RunRequest(
                        operation = operation,
                        rewriteTargetMessageId = rewriteTargetMessageId,
                        runId = runId,
                        prompt = prompt,
                        config = config,
                        images = modelImages,
                        history = history,
                        handoff = AgentRuntimeWire.EntryHandoff(
                            id = runId,
                            source = AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE,
                            payload = if (mapleDive) AgentUiHandoffPayload(conversationId, mapleDive = true).toJson()
                                else conversationId,
                        ),
                    ),
                    onEvent = { event -> enqueueRunEvent(runId, event) },
                )
            }
            withContext(Dispatchers.Main) {
                applyRunResult(runId, result, acknowledgeRuntimeResult = true)
            }
        }
        runStore.observe(runId, preparationJob)
        if (!RootAccess.isGranted) {
            val leaseId = "prepare:$runId"
            val acquired = AgentExecutionService.acquire(appContext, leaseId) {
                scope.launch(Dispatchers.Main.immediate) {
                    if (runId in runStore.observedRunIds) stopRun(runId)
                }
            }
            if (!acquired) {
                preparationJob.cancel()
                applyRunResult(runId, AgentRuntimeWire.RunResult(
                    runId = runId,
                    ok = false,
                    content = "",
                    error = appContext.getString(R.string.capability_background_failed),
                ))
                return
            }
            preparationJob.invokeOnCompletion { AgentExecutionService.release(leaseId) }
        }
        preparationJob.start()
    }

    private fun List<PendingImageUi>.toHistoryImages(): List<AgentModelClient.ModelImage> =
        map { image ->
            AgentModelClient.ModelImage(
                reference = image.dataUrl,
                mimeType = image.mimeType,
                bytes = image.dataUrl.length,
                source = image.uri,
            )
        }

    private fun String.imageMimeType(): String =
        takeIf { startsWith("data:") }
            ?.substringAfter("data:")
            ?.substringBefore(';')
            ?.takeIf { it.startsWith("image/") }
            ?: "image/jpeg"

    private fun String.defaultConversationTitle(): String =
        lineSequence().firstOrNull().orEmpty().trim().take(MAX_TITLE_CHARS)

    private fun defaultConversationTitle(
        request: String,
        references: List<AgentFileReference>,
    ): String = AgentFileReferencePolicy
        .titleSource(ConversationReferenceCodec.display(
            request, conversationTitles, appContext.getString(R.string.conversation_unnamed),
        ), references)
        .defaultConversationTitle()

    private fun String.defaultConversationTitleFromMessage(): String {
        val parsed = AgentFileReferencePromptCodec.parse(this)
        return defaultConversationTitle(parsed.request, parsed.references)
    }

    private fun showCompactedRevisionNotice() {
        Toast.makeText(
            appContext,
            appContext.getString(R.string.state_ui_the_earlier_context_has_been_compressed_and_will_cf6c86),
            Toast.LENGTH_LONG,
        ).show()
    }

    fun attachImage(uri: String) = attachmentController.attachImage(uri)

    suspend fun attachPluginAttachment(file: File, mediaType: String, current: () -> Boolean) =
        attachmentController.attachPluginAttachment(file, mediaType, current)

    fun removePendingImage(id: String) = attachmentController.removePendingImage(id)

    fun attachFiles(uris: List<String>) = attachmentController.attachFiles(uris)

    fun attachFolder(uri: String) = attachmentController.attachFolder(uri)

    fun attachFilePath(path: String) = attachmentController.attachFilePath(path)

    fun removePendingFileReference(id: String) = attachmentController.removePendingFileReference(id)

    fun acceptSharedContent(request: IncomingShareRequest) = attachmentController.acceptSharedContent(request)

    fun stopCurrentRun() {
        val runId = runStore.activeRunId(selectedConversationId) ?: return
        stopRun(runId)
    }

    private fun stopRun(runId: String) {
        conversationIdForRun(runId)?.let { id ->
            conversationsById[id]?.let { state ->
                val cleared = AgentMessageQueueReducer.clearInterruptFlags(state)
                if (cleared !== state) {
                    updateConversation(id, cleared, updateTimestamp = false)
                }
            }
        }
        requestCancelRun(runId, byUser = true)
    }

    private fun requestCancelRun(runId: String, byUser: Boolean = false) {
        if (!runStore.requestStop(runId, byUser)) return
        scope.launch(Dispatchers.IO) {
            AgentRuntimeClient(appContext, AndroidAgentLogger).cancelRun(runId)
        }
    }

    private fun isReplyRewrite(runId: String): Boolean =
        conversationsById[conversationIdForRun(runId)]?.roleplayMessages?.pendingRewrites?.containsKey(runId) == true

    private fun restoreRunEvents(
        runId: String,
        events: List<AgentEvent>,
        replayEpochMs: Long? = null,
    ) {
        if (isReplyRewrite(runId)) return
        // 恢复是完整快照：先清除同一 run 的旧投影，再一次发布，避免历史增量重复追加
        // 或中途的 Running 状态使已结束的思考重新展开、播放动画。
        Snapshot.withMutableSnapshot {
            flushPendingRunDelta(runId)
            updateMessages(runId, updateTimestamp = false) { messages ->
                runMessageProjector.resetForReplay(
                    runId = runId,
                    messages = messages,
                    replaySupplementIndexes = events.filterIsInstance<AgentEvent.UserSupplementReceived>()
                        .mapTo(mutableSetOf()) { it.index },
                    replayQuestionCallIds = events.filterIsInstance<AgentEvent.ToolFinished>()
                        .filter { it.name == UserQuestion.TOOL_NAME && UserQuestionSnapshot.decode(it.command)?.answer != null }
                        .mapTo(mutableSetOf()) { it.toolCallId },
                )
            }
            events.forEach { event ->
                applyRunEvent(runId, event, persistSupplement = false, replayEpochMs = replayEpochMs)
            }
        }
    }

    private fun enqueueRunEvent(runId: String, event: AgentEvent) {
        if (event is AgentEvent.AssistantBlockDelta && event.kind == AgentEvent.AssistantBlockKind.TEXT) {
            val mirror = MapleDiveEntry.mirror.value
            if (mirror != null && mirror.runId == runId && !mirror.complete) {
                runStore.enqueue(runId, event, MapleDiveEntry.CAPTION_INTERVAL_MS)
                if (mirror.text.isEmpty() || mirror.round != event.round) runStore.flush(runId)
                return
            }
        }
        runStore.enqueue(runId, event)
    }

    private fun flushPendingRunDelta(runId: String) {
        runStore.flush(runId)
    }

    private fun applyRunEvent(
        runId: String,
        event: AgentEvent,
        persistSupplement: Boolean = true,
        replayEpochMs: Long? = null,
    ) {
        if (isReplyRewrite(runId)) {
            if (event is AgentEvent.RunStarted && runStore.isStopRequested(runId)) scope.launch(Dispatchers.IO) {
                AgentRuntimeClient(appContext, AndroidAgentLogger).cancelRun(runId)
            }
            return
        }
        if (MapleDiveEntry.isMirroring(runId) && MapleDiveEntry.clearsCaption(event)) {
            MapleDiveEntry.mirrorText(runId, "")
        }
        when (event) {
            is AgentEvent.GuiControlChanged -> {
                runStore.updateGuiStatus(runId, event.status)
                refreshConversationSummaries()
            }
            is AgentEvent.UserSupplementReceived -> insertSupplementMessage(
                runId, event.index, event.text,
                images = event.images,
                removeQueuedMessageId = event.clientMessageId.takeIf(String::isNotBlank),
                persist = persistSupplement,
                sentAtMillis = event.sentAtMillis,
            )
            is AgentEvent.RunStarted -> if (runStore.isStopRequested(runId)) scope.launch(Dispatchers.IO) {
                AgentRuntimeClient(appContext, AndroidAgentLogger).cancelRun(runId)
            }
            // 流式增量与 Subagent 过程快照只刷新消息，不推进会话时间戳，也不重算侧栏摘要；其余可见变化两者都更新。
            is AgentEvent.AssistantBlockDelta,
            is AgentEvent.SubagentProgress,
            -> updateMessages(runId, updateTimestamp = false) { messages ->
                runMessageProjector.applyEvent(runId, event, messages, replayEpochMs = replayEpochMs)
            }
            else -> updateRunTrace(runId) { messages ->
                runMessageProjector.applyEvent(runId, event, messages, replayEpochMs = replayEpochMs)
            }
        }
        if (MapleDiveEntry.isMirroring(runId)) MapleDiveEntry.textRound(event)?.let { round ->
            val text = runMessageProjector.captionText(runId, round, conversationStateForRun(runId).messages)
            MapleDiveEntry.mirrorText(runId, text, round)
        }
    }

    private fun applyRunResult(
        runId: String,
        result: AgentRuntimeWire.RunResult,
        acknowledgeRuntimeResult: Boolean = false,
    ) {
        flushPendingRunDelta(runId)
        val completedConversationId = conversationIdForRun(runId) ?: return
        if (!runStore.beginSettlement(runId)) return
        MapleDiveEntry.finishMirror(appContext, runId, result)
        val explicitlyStoppedByUser = runStore.wasStoppedByUser(runId)
        val rewriting = result.operation == AgentRuntimeWire.OP_REWRITE_REPLY || isReplyRewrite(runId)
        if (pluginLiveRunIds.remove(runId) && result.operation == AgentRuntimeWire.OP_CHAT && !rewriting) {
            val reason = when {
                result.ok -> "completed"
                explicitlyStoppedByUser || isStoppedResultError(result.error) -> "stopped"
                else -> "failed"
            }
            PluginHooks.turnCompleted(completedConversationId, runId, reason)
        }
        if (rewriting) {
            val conversationId = conversationIdForRun(runId)
            val existing = conversationsById[conversationId]
            if (conversationId != null && existing != null && result.contextSnapshotRef.isBlank()) {
                updateConversation(conversationId, RoleplayConversationReducer.applyRewrite(existing, runId, result).copy(isStreaming = true))
            }
            runMessageProjector.clearRun(runId)
            refreshConversationSummaries()
            persistRunResult(runId, completedConversationId, result, acknowledgeRuntimeResult,
                explicitlyStoppedByUser, resumeQueue = false)
            return
        }
        val compactionErrorDetail = if (isStoppedResultError(result.error)) {
            appContext.getString(R.string.ui_misc_compaction_stopped)
        } else {
            result.error
        }
        updateRunTrace(runId) { messages ->
            runMessageProjector.finishContextCompaction(runId,
                runMessageProjector.finalizeRun(runId, messages),
                if (result.ok) {
                    appContext.getString(R.string.ui_misc_compaction_completed)
                } else {
                    compactionErrorDetail ?: appContext.getString(R.string.ui_misc_compaction_stopped)
                })
        }
        if (result.contextSnapshotRef.isBlank()) {
            applyConversationHistoryResult(runId, result.transcript, result.contextSnapshot, !result.ok || result.contextSnapshot != null)
        }
        when {
            result.operation == AgentRuntimeWire.OP_COMPACT ||
                conversationsById[conversationIdForRun(runId)]?.isCompacting == true -> updateMessages(runId) { messages ->
                    AgentRunMessageProjector.mergeCompactionResultNotice(
                        runId = runId,
                        messages = messages,
                        ok = result.ok,
                        detail = if (result.ok) {
                            appContext.getString(R.string.ui_misc_compaction_completed)
                        } else {
                            compactionErrorDetail ?: appContext.getString(R.string.ui_misc_compaction_failed)
                        },
                    )
                }
            else -> {
                val notice = when {
                    result.ok && result.content.isNotBlank() -> null
                    result.ok -> SystemNoticeCode.EmptyResult
                    isStoppedResultError(result.error) ->
                        SystemNoticeCode.Stopped
                    else -> SystemNoticeCode.RuntimeFailed
                }
                val balanceExhausted = notice == SystemNoticeCode.RuntimeFailed &&
                    result.errorCode == AgentRuntimeWire.ERROR_BALANCE_EXHAUSTED
                updateMessages(runId) { messages ->
                    AgentRunMessageProjector.applyResult(
                        runId, messages, result.content, notice,
                        detail = result.error.takeIf { notice == SystemNoticeCode.RuntimeFailed },
                        balanceExhausted = balanceExhausted,
                    )
                }
                if (balanceExhausted) showBalancePrompt(completedConversationId)
            }
        }
        conversationIdForRun(runId)?.let { id -> conversationsById[id]?.let {
            val linked = RoleplayConversationReducer.linkRun(it, runId)
            updateConversation(id, ReplyVersionReducer.finish(linked, runId, result.ok && result.content.isNotBlank()))
        } }
        runMessageProjector.clearRun(runId)
        refreshConversationSummaries()
        persistRunResult(runId, completedConversationId, result, acknowledgeRuntimeResult,
            explicitlyStoppedByUser, resumeQueue = true)
    }

    private fun isStoppedResultError(error: String?): Boolean {
        if (error.isNullOrBlank()) return false
        return error == LEGACY_STOPPED_ERROR ||
            error == SYNTHETIC_STATUS_STOPPED ||
            error == "Stopped" ||
            error == appContext.getString(R.string.runtime_err_stopped)
    }

    private fun persistRunResult(
        runId: String,
        conversationId: String,
        result: AgentRuntimeWire.RunResult,
        acknowledgeRuntimeResult: Boolean,
        explicitlyStoppedByUser: Boolean,
        resumeQueue: Boolean,
    ) {
        scope.launch {
            // 图片物化可能晚于当前回合结束；先完成插话确认，队列才可继续出队。
            steeringJobs.values.filter { it.first == runId }.map { it.second }.forEach { it.join() }
            var acknowledged = !acknowledgeRuntimeResult
            val saved = persistConversations(
                onSaved = if (acknowledgeRuntimeResult && result.contextSnapshotRef.isBlank()) {
                    {
                        acknowledged = AgentRuntimeClient(appContext, AndroidAgentLogger).ackResult(runId)
                    }
                } else {
                    null
                }
            )
            val resultSaved = saved.await() && result.contextSnapshotRef.isBlank()
            val stoppedDuringSettlement = runStore.wasStoppedByUser(runId)
            setConversationStreaming(runId, false)
            runStore.remove(runId)
            refreshConversationSummaries()
            if (conversationId in pendingConversationDeletes) {
                if (resultSaved && acknowledged) {
                    deleteSettledConversation(conversationId)
                } else {
                    abortPendingConversationDelete(conversationId)
                }
                return@launch
            }
            if (!resultSaved || !resumeQueue || runStore.activeRunId(conversationId) != null) return@launch
            if (acknowledgeRuntimeResult && result.operation == AgentRuntimeWire.OP_CHAT &&
                result.ok && result.content.isNotBlank()
            ) {
                if (result.isImageGeneration) {
                    pendingAutoTitleFallbacks.remove(conversationId)
                } else {
                    maybeGenerateConversationTitle(conversationId, result.content)
                }
            }
            val finishedState = conversationsById[conversationId]
            if (finishedState != null && finishedState.queuedMessages.isNotEmpty()) {
                val stoppedByUser = explicitlyStoppedByUser || stoppedDuringSettlement ||
                    (!result.ok && isStoppedResultError(result.error))
                val (afterPopState, nextQueued) = AgentMessageQueueReducer.pollNextToSendAfterRun(
                    state = finishedState,
                    stoppedByUser = stoppedByUser,
                )
                updateConversation(conversationId, afterPopState, updateTimestamp = false)
                if (nextQueued != null) {
                    dispatchQueuedMessage(conversationId, nextQueued)
                }
            }
        }
    }

    internal fun maybeGenerateConversationTitle(
        conversationId: String,
        assistantReply: String,
    ) {
        if (conversationId in pendingConversationDeletes ||
            conversationId in manuallyRenamedConversationIds ||
            conversationId.isReadOnlyExternalArchiveConversation()
        ) {
            pendingAutoTitleFallbacks.remove(conversationId)
            return
        }
        val state = conversationsById[conversationId] ?: return
        // 消费首轮待生成标记，避免生成失败或关闭开关时在后续轮次反复触发改写。
        val pendingFallback = pendingAutoTitleFallbacks.remove(conversationId)
        val users = state.messages.filterIsInstance<UserMessageUi>()
        val expectedFallback = pendingFallback ?: run {
            if (state.hasEarlierMessages ||
                users.size != 1 ||
                conversationId in autoTitleAttemptedIds ||
                conversationId in autoGeneratedTitleIds
            ) {
                return@run null
            }
            users.first().content.defaultConversationTitleFromMessage()
                .ifBlank { state.roleplay?.characterName.orEmpty() }
        } ?: return
        val currentTitle = conversationTitles[conversationId].orEmpty()
        if (currentTitle != expectedFallback && currentTitle.isNotBlank()) return
        autoTitleAttemptedIds.add(conversationId)
        val firstUserPrompt = users.firstOrNull()?.content.orEmpty()
        val conversationModelId = state.modelId
        titleGenerationJobs.remove(conversationId)?.cancel()
        val job = scope.launch {
            val generatedTitle = try {
                titleGenerator.generate(
                    userPrompt = firstUserPrompt,
                    assistantReply = assistantReply,
                    conversationModelId = conversationModelId,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                AndroidAgentLogger.warnThrottled("auto_conversation_title_failed") {
                    "Auto conversation title generation failed: type=${failure.safeLogType()}"
                }
                null
            }
            if (generatedTitle.isNullOrBlank()) return@launch
            if (conversationId !in conversationsById ||
                conversationId in pendingConversationDeletes ||
                conversationId in manuallyRenamedConversationIds
            ) {
                return@launch
            }
            val latestTitle = conversationTitles[conversationId].orEmpty()
            if (latestTitle != expectedFallback && latestTitle.isNotBlank()) return@launch
            autoGeneratedTitleIds.add(conversationId)
            conversationTitles = conversationTitles + (conversationId to generatedTitle)
            refreshConversationSummaries()
            persistConversations()
        }
        titleGenerationJobs[conversationId] = job
        job.invokeOnCompletion {
            if (titleGenerationJobs[conversationId] === job) {
                titleGenerationJobs.remove(conversationId)
            }
        }
    }

    private fun updateRunTrace(
        runId: String,
        transform: (List<AgentChatMessageUi>) -> List<AgentChatMessageUi>,
    ) {
        if (updateMessages(runId, transform = transform)) refreshConversationSummaries()
    }

    private fun insertSupplementMessage(
        runId: String,
        index: Int,
        text: String,
        images: List<String> = emptyList(),
        removeQueuedMessageId: String? = null,
        persist: Boolean = true,
        sentAtMillis: Long? = null,
    ) {
        val conversationId = conversationIdForRun(runId) ?: return
        val current = conversationsById[conversationId] ?: return
        val withoutQueuedMessage = removeQueuedMessageId?.let {
            AgentMessageQueueReducer.remove(current, it)
        } ?: current
        val id = AgentPendingResultRecovery.supplementMessageId(runId, index)
        val existingIndex = withoutQueuedMessage.messages.indexOfFirst { it.id == id }
        val messages = if (existingIndex < 0) {
            withoutQueuedMessage.messages + UserMessageUi(id = id, content = text, images = images,
                sentAtMillis = sentAtMillis ?: System.currentTimeMillis())
        } else {
            val existing = withoutQueuedMessage.messages[existingIndex] as? UserMessageUi
            val updated = if (existing == null) null else existing.copy(
                images = images.takeIf { it.isNotEmpty() && existing.images.isEmpty() } ?: existing.images,
                sentAtMillis = sentAtMillis?.takeIf { it > 0L } ?: existing.sentAtMillis,
            )
            if (updated == null || updated == existing) {
                withoutQueuedMessage.messages
            } else {
                withoutQueuedMessage.messages.toMutableList().also { messages ->
                    messages[existingIndex] = updated
                }
            }
        }
        if (withoutQueuedMessage !== current || messages !== withoutQueuedMessage.messages) {
            updateConversation(
                conversationId = conversationId,
                state = withoutQueuedMessage.copy(messages = messages),
            )
        }
        refreshConversationSummaries()
        if (persist) persistConversations()
    }

    private fun updateMessages(
        runId: String,
        updateTimestamp: Boolean = true,
        transform: (List<AgentChatMessageUi>) -> List<AgentChatMessageUi>,
    ): Boolean {
        val conversationId = conversationIdForRun(runId) ?: return false
        val state = conversationsById[conversationId] ?: return false
        val messages = transform(state.messages)
        // 投影对无可见变化的事件返回原列表；此时不推进会话时间戳，避免请求开始、轮次开始等事件改变排序。
        if (messages === state.messages) return false
        updateConversation(
            conversationId = conversationId,
            state = state.copy(messages = messages),
            updateTimestamp = updateTimestamp,
        )
        return true
    }

    private fun applyConversationHistoryResult(
        runId: String,
        additions: List<AgentModelClient.ConversationMessage>,
        snapshot: AgentContextSnapshot? = null,
        retainPendingSupplements: Boolean = snapshot != null,
    ) {
        val conversationId = conversationIdForRun(runId) ?: return
        val state = conversationsById[conversationId] ?: return
        val outcome = AgentRuntimeHistoryReducer.apply(state, runId, additions, snapshot, retainPendingSupplements)
        if (!outcome.alreadyApplied) updateConversation(conversationId, outcome.state)
    }

    private fun updateCurrentConversation(
        state: AgentChatHomeUiState,
        updateTimestamp: Boolean = true,
    ) {
        val conversationId = selectedConversationId
        if (conversationId == null) {
            homeState = state
        } else {
            updateConversation(conversationId, state, updateTimestamp = updateTimestamp)
        }
    }

    private fun moveCurrentDraftToNewConversation() {
        val draft = homeState
        selectedConversationId = null
        currentDraftReasoningCustomized = draft.reasoningEffort != defaultReasoningEffort() || draft.ultraMode
        homeState = emptyChatState(defaultReasoningEffort()).copy(
            input = draft.input,
            thinkingEnabled = draft.reasoningEffort.enablesReasoning,
            reasoningEffort = draft.reasoningEffort,
            availableReasoningEfforts = AgentUltraMode.selectableEfforts(currentReasoningCapabilities),
            ultraMode = draft.ultraMode,
            goalModeArmed = draft.goalModeArmed,
            mapleDiveArmed = draft.mapleDiveArmed,
            draftGoalMaxContinuations = draft.draftGoalMaxContinuations,
            pendingImages = draft.pendingImages,
            pendingFileReferences = draft.pendingFileReferences,
            modelId = draft.modelId,
        )
        conversationPaneState = conversationPaneState.copy(selectedConversationId = null)
    }

    private fun updateConversation(
        conversationId: String,
        state: AgentChatHomeUiState,
        updateTimestamp: Boolean = true,
    ) {
        conversationsById = conversationsById + (conversationId to state)
        if (updateTimestamp) {
            conversationUpdatedAt = conversationUpdatedAt + (conversationId to System.currentTimeMillis())
        }
        if (conversationId == selectedConversationId) {
            homeState = state
        }
    }

    private fun setConversationStreaming(runId: String, isStreaming: Boolean) {
        val conversationId = conversationIdForRun(runId) ?: return
        val state = conversationsById[conversationId] ?: return
        updateConversation(conversationId, state.copy(
            isStreaming = isStreaming,
            isCompacting = state.isCompacting && isStreaming,
            questionDrafts = if (isStreaming) state.questionDrafts else state.questionDrafts.mapValues { (id, draft) ->
                if (id.startsWith("$runId-tool-")) UserQuestionDraftUi(activeQuestionId = draft.activeQuestionId) else draft
            },
        ))
    }

    private fun conversationIdForRun(runId: String): String? = runStore.conversationId(runId)

    private fun conversationStateForRun(runId: String): AgentChatHomeUiState {
        val conversationId = conversationIdForRun(runId) ?: return emptyChatState(defaultReasoningEffort())
        return conversationsById[conversationId] ?: emptyChatState(defaultReasoningEffort())
    }

    fun refreshConversationSummaries() {
        conversationPaneState = conversationPaneState.copy(
            selectedConversationId = selectedConversationId,
            conversations = summaryProjector.project(
                conversationsById = conversationsById,
                titles = conversationTitles,
                updatedAt = conversationUpdatedAt,
                pinnedIds = conversationPinnedIds,
                searchQuery = conversationPaneState.searchQuery,
                persistedSearchMatches = persistedSearchMatches,
            ),
        )
    }

    private fun persistConversations(onSaved: (() -> Unit)? = null): Deferred<Boolean> {
        val selected = selectedConversationId
        val conversations = conversationsById
        val titles = conversationTitles
        val timestamps = conversationUpdatedAt
        val pinned = conversationPinnedIds
        return synchronized(persistenceLock) {
            // 未保存会阻止结果回执和 write-ahead 运行，由导入后的重载或失败后的补写收尾。
            if (persistencePaused) return CompletableDeferred(false)
            val previous = persistenceJob
            val persistence = conversationPersistence
            scope.async(Dispatchers.IO) {
                try {
                    previous?.join()
                    persistence.save(appContext,
                        AgentConversationStore.Snapshot(selected, conversations, titles, timestamps, pinned))
                    onSaved?.invoke()
                    scope.launch(Dispatchers.Main.immediate) { releaseInactiveConversations(conversations) }
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    AndroidAgentLogger.error(
                        "Agent conversation persistence failed: type=${throwable.safeLogType()}"
                    )
                    false
                }
            }.also { persistenceJob = it }
        }
    }

    private companion object {
        const val MAX_TITLE_CHARS = 24
        const val LEGACY_STOPPED_ERROR = "已停止"
        const val SYNTHETIC_STATUS_STOPPED = "eta_status:stopped"

        fun emptyChatState(thinkingEnabled: Boolean): AgentChatHomeUiState =
            emptyChatState(ReasoningEffort.fromLegacy(thinkingEnabled))

        fun emptyChatState(reasoningEffort: ReasoningEffort): AgentChatHomeUiState =
            AgentChatHomeUiState(
                messages = emptyList(),
                history = emptyList(),
                journal = emptyList(),
                input = "",
                isStreaming = false,
                thinkingEnabled = reasoningEffort.enablesReasoning,
                reasoningEffort = reasoningEffort,
            )

        fun newConversationId(): String = "conv-${UUID.randomUUID()}"
    }
}

internal data class MessageRevisionImpact(
    val laterTurnCount: Int,
    val keepsReply: Boolean = false,
)

private fun AgentChatHomeUiState.canReplaceMessageWindowOf(saved: AgentChatHomeUiState): Boolean =
    isConversationLoaded && !isStreaming && messageEdit == null &&
        messages === saved.messages && messageStartIndex == saved.messageStartIndex &&
        history === saved.history && journal === saved.journal && roleplayMessages == saved.roleplayMessages

private fun String.isReadOnlyExternalArchiveConversation(): Boolean =
    startsWith(AgentConversationIdentity.EXTERNAL_ARCHIVE_PREFIX)

private fun agentBooleanForUi(key: String): Boolean {
    return Prefs.isEnabled(key)
}
