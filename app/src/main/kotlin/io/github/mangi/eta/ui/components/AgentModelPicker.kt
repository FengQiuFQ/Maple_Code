package io.github.mangi.eta.ui.components

import io.github.mangi.eta.ui.components.MapleIcons
import io.github.mangi.eta.ui.components.maple.MapleMotion
import androidx.compose.foundation.Image
import io.github.mangi.eta.ui.components.maple.MapleDimens
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.AgentModelProviderGroupUi
import io.github.mangi.eta.ui.screens.account.formatRatio
import io.github.mangi.eta.ui.screens.account.rememberRetained
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import io.github.mangi.eta.ui.app.LocalGlassPageBackdrop
import io.github.mangi.eta.ui.theme.pluginHeaderSurface
import io.github.mangi.eta.ui.model.AgentModelOptionUi
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.filterGroups
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * 聊天首页顶栏的复合标题与模型切换入口：
 * - 新对话：居中呈现轻盈的模型胶囊 `[ ✦ 模型名 ▾ ]`
 * - 对话进行中：上行会话标题，下行紧凑模型副标题，整块可点切换模型
 * - 角色对话：左侧头像直达角色详情，右侧双行展示会话标题（无标题时回落角色名）与当前模型
 */
@Composable
internal fun AgentTopBarChatHeader(
    conversationTitle: String?,
    character: RoleplayChatUi?,
    state: AgentModelPickerUiState,
    isStreaming: Boolean,
    onModelSelected: (String) -> Unit,
    onOpenCharacter: () -> Unit,
    modifier: Modifier = Modifier,
    onSetupModels: () -> Unit = {},
) {
    var showSheet by remember { mutableStateOf(false) }
    var sheetSession by remember { mutableIntStateOf(0) }
    val selected = state.selectedModel
    // 没有可用模型时顶栏照样能点：点了去补齐配置（填 Key、登录或添加服务商），而不是毫无反应。
    val hasModels = state.hasUsableModels
    val enabled = !isStreaming
    val canTriggerPicker = enabled && !state.isChanging
    LaunchedEffect(enabled, hasModels) {
        if (!enabled || !hasModels) {
            showSheet = false
        }
    }

    val currentModel = selected?.displayName ?: stringResource(R.string.model_not_selected)
    val switchModelDescription = stringResource(R.string.model_switch_current, currentModel)
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    val ink = MiuixTheme.colorScheme.onSurface.copy(alpha = 1f)
    val subtitleColor = ink.copy(alpha = if (isDark) 0.56f else 0.52f)
    val chevronColor = ink.copy(alpha = if (isDark) 0.46f else 0.42f)
    val interactionSource = remember { MutableInteractionSource() }
    val pageBackdrop = LocalGlassPageBackdrop.current

    // 模型切换固定用与设置里默认模型相同的底部面板（搜索、服务商筛选、Maple_AI 分组切换），不按模型数量换样式。
    val triggerModelPicker: () -> Unit = {
        if (canTriggerPicker) {
            if (!hasModels) {
                onSetupModels()
            } else {
                sheetSession += 1
                showSheet = true
            }
        }
    }

    val slashRequest = io.github.mangi.eta.ui.components.chat.LocalSlashHost.current?.requestModel
    if (slashRequest?.value == true) {
        LaunchedEffect(Unit) {
            slashRequest.value = false
            triggerModelPicker()
        }
    }

    Box(modifier = modifier) {
        when {
            character != null -> {
                val avatarInteractionSource = remember { MutableInteractionSource() }
                val avatarBorderColor = if (isDark) {
                    Color.White.copy(alpha = 0.14f)
                } else {
                    Color.Black.copy(alpha = 0.08f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .glassPress(avatarInteractionSource, enabled = true)
                            .clickable(
                                interactionSource = avatarInteractionSource,
                                indication = null,
                                role = Role.Button,
                                onClick = onOpenCharacter,
                            )
                            .semantics { contentDescription = character.characterName }
                            .padding(2.dp),
                    ) {
                        CharacterAvatar(
                            name = character.characterName,
                            avatarPath = character.avatarPath,
                            size = 28.dp,
                            shape = CircleShape,
                            borderWidth = 0.5.dp,
                            borderColor = avatarBorderColor,
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(10.dp))
                            .glassPress(interactionSource, enabled = enabled)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                enabled = enabled,
                                role = Role.Button,
                                onClick = triggerModelPicker,
                            )
                            .semantics { contentDescription = switchModelDescription }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    ) {
                        val headerTitle = conversationTitle?.takeIf(String::isNotBlank) ?: character.characterName
                        Text(
                            text = headerTitle,
                            style = MiuixTheme.textStyles.body1.copy(
                                fontSize = 15.5.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ModelSubtitleRow(
                            selected = selected,
                            modelName = currentModel,
                            textColor = subtitleColor,
                            chevronColor = chevronColor,
                            showChevron = enabled,
                        )
                    }
                }
            }

            !conversationTitle.isNullOrBlank() -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .glassPress(interactionSource, enabled = enabled)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            enabled = enabled,
                            role = Role.Button,
                            onClick = triggerModelPicker,
                        )
                        .semantics { contentDescription = switchModelDescription }
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = conversationTitle,
                        style = MiuixTheme.textStyles.body1.copy(
                            fontSize = 15.5.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ModelSubtitleRow(
                        selected = selected,
                        modelName = currentModel,
                        textColor = subtitleColor,
                        chevronColor = chevronColor,
                        showChevron = enabled,
                    )
                }
            }

            else -> {
                val pillShape = GlassShape(20.dp)
                val capsuleSurface = pluginHeaderSurface(pillShape) ?: Modifier.glassPanel(
                    backdrop = pageBackdrop,
                    shape = pillShape,
                    style = GlassDefaults.style(isDark),
                    material = GlassMaterials.puredThinGlass(isDark),
                    stroke = GlassEdgeStrokes.forTheme(
                        isDark = isDark,
                        light = GlassEdgeStrokes.SmallLight,
                        dark = GlassEdgeStrokes.SmallDark,
                    ),
                    shadow = GlassShadows.Float,
                    shading = false,
                    fallback = Modifier
                        .clip(CircleShape)
                        .background(GlassTopAppBarDefaults.buttonFill()),
                )
                val capsuleModifier = Modifier
                    .heightIn(min = 40.dp)
                    .glassPress(interactionSource, enabled = enabled)
                    .then(capsuleSurface)
                    .padding(start = 13.dp, end = if (enabled) 10.dp else 14.dp, top = 8.dp, bottom = 8.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            enabled = enabled,
                            role = Role.Button,
                            onClick = triggerModelPicker,
                        )
                        .semantics { contentDescription = switchModelDescription }
                        .then(capsuleModifier),
                ) {
                    ModelBrandMark(
                        modelId = selected?.modelId,
                        sourceType = selected?.providerSourceType,
                        size = 15.dp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = currentModel,
                        style = MiuixTheme.textStyles.body2.copy(
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp),
                    )
                    if (enabled) {
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = chevronColor,
                        )
                    }
                }
            }
        }

        val overlayBackdrop = currentGlassOverlayBackdrop() ?: pageBackdrop
        GlassBottomSheet(
            show = showSheet,
            backdrop = overlayBackdrop,
            progressiveBlur = false,
            title = stringResource(R.string.model_picker_title),
            onDismissRequest = { showSheet = false },
            insideMargin = DpSize(0.dp, 0.dp),
        ) { _ ->
            key(sheetSession) {
                ModelSheetContent(
                    state = state,
                    onModelSelected = { modelId ->
                        showSheet = false
                        onModelSelected(modelId)
                    },
                    onFixKey = {
                        showSheet = false
                        onSetupModels()
                    },
                )
            }
        }
    }
}

@Composable
private fun ModelSubtitleRow(
    selected: AgentModelOptionUi?,
    modelName: String,
    textColor: Color,
    chevronColor: Color,
    showChevron: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 1.dp),
    ) {
        ModelBrandMark(
            modelId = selected?.modelId,
            sourceType = selected?.providerSourceType,
            size = 11.dp,
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = modelName,
            style = MiuixTheme.textStyles.footnote2.copy(
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
        if (showChevron) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = chevronColor,
            )
        }
    }
}

internal data class ModelPickerFollowOption(
    val title: String,
    val subtitle: String?,
    val modelId: String?,
    val sourceType: String?,
)

internal sealed interface ModelSheetEntry {
    val key: String

    data class Follow(val option: ModelPickerFollowOption) : ModelSheetEntry {
        override val key: String get() = "follow_primary"
    }

    data class Header(val providerId: String, val name: String) : ModelSheetEntry {
        override val key: String get() = "header:$providerId"
    }

    data class Option(val model: AgentModelOptionUi) : ModelSheetEntry {
        override val key: String get() = "model:${model.providerId}:${model.id}"
    }

    /** 选中模型所在服务商没填 Key：列在最前，点按去填写。 */
    data class KeyMissing(val model: AgentModelOptionUi, val providerId: String, val providerName: String) : ModelSheetEntry {
        override val key: String get() = "key_missing:$providerId:${model.id}"
    }
}

internal class ModelSheetRequest(
    val pickerState: AgentModelPickerUiState,
    val selectedModelId: String?,
    val query: String,
    val providerFilter: String?,
    val followOption: ModelPickerFollowOption?,
    val showKeyMissing: Boolean,
    /** 服务商切换模式：列表一次只显示一个服务商，缺 Key 提示等前置行照常列在最前。 */
    val providerTabs: Boolean = false,
) {
    override fun equals(other: Any?): Boolean = other is ModelSheetRequest &&
        pickerState.providerGroups === other.pickerState.providerGroups &&
        pickerState.selectedKeyMissing == other.pickerState.selectedKeyMissing &&
        pickerState.selectedModel == other.pickerState.selectedModel &&
        selectedModelId == other.selectedModelId && query == other.query &&
        providerFilter == other.providerFilter && followOption == other.followOption &&
        showKeyMissing == other.showKeyMissing && providerTabs == other.providerTabs

    // 目录只按引用识别，缓存查询不遍历模型列表。
    override fun hashCode(): Int =
        (System.identityHashCode(pickerState.providerGroups) * 31 + query.hashCode()) * 31 + selectedModelId.hashCode()
}

internal class ModelSheetProjection(
    val request: ModelSheetRequest,
    val entries: List<ModelSheetEntry>,
    val selectedIndex: Int,
)

/** 仅保存最近两份完整结果；弹层销毁重入可直接复用，目录或筛选变化不会冒用旧结果。 */
private object ModelSheetProjectionCache {
    private const val CAPACITY = 2
    private val recent = LinkedHashMap<ModelSheetRequest, ModelSheetProjection>(CAPACITY, 0.75f, true)

    @Synchronized
    fun get(request: ModelSheetRequest): ModelSheetProjection? = recent[request]?.let {
        ModelSheetProjection(request, it.entries, it.selectedIndex)
    }

    @Synchronized
    fun put(projection: ModelSheetProjection) {
        recent[projection.request] = projection
        while (recent.size > CAPACITY) recent.remove(recent.keys.first())
    }
}

internal class ModelSheetState(val projection: ModelSheetProjection?, val listState: LazyListState)

/** 复用目录里的已排序模型，仅在后台搜索、展开列表与定位；搜索框和分组无需等待这一步。 */
@Composable
internal fun rememberModelSheetState(
    pickerState: AgentModelPickerUiState,
    selectedModelId: String?,
    query: String,
    providerFilter: String?,
    followOption: ModelPickerFollowOption?,
    showKeyMissing: Boolean,
    providerTabs: Boolean = false,
): ModelSheetState {
    val request = remember(
        PageDataKey(pickerState.providerGroups),
        pickerState.selectedKeyMissing,
        pickerState.selectedModel,
        selectedModelId,
        query,
        providerFilter,
        followOption,
        showKeyMissing,
        providerTabs,
    ) {
        ModelSheetRequest(pickerState, selectedModelId, query, providerFilter, followOption, showKeyMissing, providerTabs)
    }
    val cached = remember(request) { ModelSheetProjectionCache.get(request) }
    val prepared by produceState(cached, request) {
        value = cached ?: withContext(Dispatchers.Default) { projectModelSheet(request) }.also {
            currentCoroutineContext().ensureActive()
            ModelSheetProjectionCache.put(it)
        }
    }
    // produceState 换键时会保留旧值；旧查询或旧目录的列表不可作为当前查询结果显示。
    val projection = prepared?.takeIf { it.request === request } ?: cached
    val listState = rememberLazyListState()
    var displayedFilters by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val filters = query to providerFilter
    SideEffect {
        if (projection != null && displayedFilters != filters) {
            // 切换服务商后，回到当前模型所在的服务商时同样定位到它；其他服务商从顶部开始。
            val initialPosition = if (query.isBlank() && (providerTabs || (displayedFilters == null && providerFilter == null))) {
                (projection.selectedIndex - 2).coerceAtLeast(0)
            } else {
                0
            }
            // 在新结果首帧布局前设置位置，避免先显示列表顶部再跳到当前模型。
            listState.requestScrollToItem(initialPosition)
            displayedFilters = filters
        }
    }
    return ModelSheetState(projection, listState)
}

internal fun projectModelSheet(request: ModelSheetRequest): ModelSheetProjection = with(request) {
    val entries = buildList<ModelSheetEntry> {
        if (query.isBlank() && (providerFilter == null || providerTabs)) {
            followOption?.let { add(ModelSheetEntry.Follow(it)) }
            val missing = pickerState.selectedKeyMissing
            val selected = pickerState.selectedModel
            if (showKeyMissing && missing != null && selected != null) {
                add(ModelSheetEntry.KeyMissing(selected, missing.providerId, missing.providerName))
            }
        }
        pickerState.filterGroups(query).forEach { group ->
            if (providerFilter == null || group.providerId == providerFilter) {
                // 单个服务商的筛选标签已说明归属，不重复显示标题。
                if (providerFilter == null) add(ModelSheetEntry.Header(group.providerId, group.providerName))
                group.models.forEach { add(ModelSheetEntry.Option(it)) }
            }
        }
    }
    val selectedIndex = entries.indexOfFirst { entry ->
        when (entry) {
            is ModelSheetEntry.Follow -> selectedModelId == null
            is ModelSheetEntry.Option -> entry.model.id == selectedModelId
            is ModelSheetEntry.KeyMissing -> true
            is ModelSheetEntry.Header -> false
        }
    }
    ModelSheetProjection(request, entries, selectedIndex)
}

@Composable
private fun ModelSheetContent(
    state: AgentModelPickerUiState,
    onModelSelected: (String) -> Unit,
    onFixKey: () -> Unit,
) {
    ModelPickerSheetContent(
        pickerState = state,
        selectedModelId = state.selectedModel?.id,
        followOption = null,
        onSelectModel = { modelId ->
            if (modelId != null) onModelSelected(modelId)
        },
        header = { groups -> MapleGroupSwitcher(providerGroups = groups) },
        onFixKey = { onFixKey() },
        providerTabs = true,
    )
}

/** 只预览服务商；已停用或被移除时优先回到当前模型所在的服务商。 */
internal fun AgentModelPickerUiState.providerTab(
    previewId: String?,
    secondaryModelId: String? = null,
): AgentModelProviderGroupUi? {
    val groups = availableProviderGroups
    if (groups.size < 2) return null
    return groups.firstOrNull { it.providerId == previewId }
        ?: secondaryModelId?.let { id -> groups.firstOrNull { group -> group.models.any { it.id == id } } }
        ?: groups.firstOrNull { it.providerId == selectedModel?.providerId }
        ?: groups.first()
}

@Composable
internal fun ModelPickerSheetContent(
    pickerState: AgentModelPickerUiState,
    selectedModelId: String?,
    followOption: ModelPickerFollowOption?,
    onSelectModel: (String?) -> Unit,
    /**
     * 搜索框下方的附加内容（对话页与设置里的默认模型用来放 Maple_AI 分组切换）；其他入口不传。
     * 参数是列表当前显示的服务商，切到 Maple_AI 以外的服务商时分组切换据此收起。
     */
    header: (@Composable (listedGroups: List<AgentModelProviderGroupUi>) -> Unit)? = null,
    /**
     * 默认模型所在服务商没填 Key 时，把它列在最前并在点按时打开该服务商。
     * 只有选择的就是默认模型的入口（对话顶栏、设置里的默认模型）才传；其余入口不显示这一行。
     */
    onFixKey: ((providerId: String) -> Unit)? = null,
    /**
     * 显示服务商设置项（对话顶栏与设置里的默认模型）：搜索框下方一整行显示当前列出的服务商，点按弹出
     * 服务商面板，可选全部已配置好的服务商。默认停在当前模型所在的那个；选了别的服务商面板自动收起，
     * 列表换成它的模型，选了模型才真正换过去。
     */
    providerTabs: Boolean = false,
) {
    var query by remember { mutableStateOf("") }
    val hasTabs = providerTabs && pickerState.availableProviderGroups.size > 1
    val secondaryId = selectedModelId.takeIf { providerTabs && followOption != null }
    var providerFilter by remember(hasTabs, pickerState.selectedModel?.providerId, secondaryId) { mutableStateOf<String?>(null) }
    var showProviderSheet by remember(hasTabs) { mutableStateOf(false) }
    var providerSheetSession by remember { mutableIntStateOf(0) }
    val tab = if (hasTabs) pickerState.providerTab(providerFilter, secondaryId) else null
    val activeFilter = tab?.providerId ?: providerFilter?.takeIf { id ->
        !providerTabs && pickerState.providerGroups.any { it.providerId == id }
    }
    val listedGroups = remember(PageDataKey(pickerState.providerGroups), PageDataKey(tab), activeFilter) {
        when {
            tab != null -> listOf(tab)
            activeFilter == null -> pickerState.providerGroups
            else -> pickerState.providerGroups.filter { it.providerId == activeFilter }
        }
    }
    // 只在当前服务商内搜索，复用目录的模型列表，切换预览不提交模型选择。
    val sheetState = remember(PageDataKey(pickerState), PageDataKey(listedGroups)) {
        if (tab != null) pickerState.copy(providerGroups = listedGroups) else pickerState
    }
    val accountIdentity by MapleAccountRepository.sessionIdentity.collectAsStateWithLifecycle()
    val refreshMapleGroups = header != null &&
        (activeFilter ?: sheetState.providerGroups.singleOrNull()?.providerId ?: sheetState.selectedModel?.providerId) == MapleBrand.PROVIDER_ID
    // 每次进入 Maple_AI 面板刷新一次；分组结果和选择变化不触发重复请求。
    LaunchedEffect(accountIdentity, refreshMapleGroups) {
        if (accountIdentity != null && refreshMapleGroups) MapleAccountRepository.refreshGroups()
    }
    val list = rememberModelSheetState(
        sheetState, selectedModelId, query, activeFilter, followOption,
        // 当前模型所在服务商缺 Key 的提示只放在默认那一页，不在每个服务商下重复。
        showKeyMissing = onFixKey != null && (tab == null || tab === pickerState.providerTab(null)),
        providerTabs = hasTabs,
    )
    val entries = list.projection?.entries.orEmpty()
    val select = rememberConfirmedSelection(onSelectModel)
    val effectiveSelectedId = select.pending?.let { it.modelId } ?: selectedModelId
    val isFollowSelected = if (select.pending != null) {
        select.pending?.modelId == null
    } else {
        selectedModelId == null
    }
    val density = LocalDensity.current
    val sheetHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.68f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(sheetHeight)
            .navigationBarsPadding(),
    ) {
        InputField(
            query = query,
            onQueryChange = { query = it },
            onSearch = {},
            expanded = false,
            onExpandedChange = {},
            label = stringResource(R.string.ui_search_model_df5586),
            color = glassOverlayFieldBackgroundColor(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 8.dp),
        )
        if (tab != null) {
            ModelProviderSwitchRow(
                group = tab,
                onClick = {
                    providerSheetSession += 1
                    showProviderSheet = true
                },
            )
        }
        header?.invoke(listedGroups)
        if (tab == null && pickerState.providerGroups.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                item(key = "all") {
                    ChoiceChip(
                        text = stringResource(R.string.model_picker_filter_all),
                        selected = activeFilter == null,
                        onClick = { providerFilter = null },
                    )
                }
                items(pickerState.providerGroups, key = { it.providerId }) { group ->
                    ChoiceChip(
                        text = BuiltinProviders.defaultNameRes(group.providerId, group.providerName)
                            ?.let { stringResource(it) } ?: group.providerName,
                        selected = activeFilter == group.providerId,
                        onClick = {
                            providerFilter = if (activeFilter == group.providerId) null else group.providerId
                        },
                    )
                }
            }
        }
        LazyColumn(
            state = list.listState,
            contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (list.projection == null) {
                item(key = "loading") { MapleLoadingState(text = stringResource(R.string.maple_state_loading)) }
            } else if (entries.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(R.string.page_no_matching_model_found_ae7e96),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 48.dp),
                    )
                }
            }
            items(entries, key = ModelSheetEntry::key, contentType = { it::class }) { entry ->
                when (entry) {
                    is ModelSheetEntry.Follow -> ModelPickerOptionRow(
                        title = entry.option.title,
                        subtitle = entry.option.subtitle,
                        modelId = entry.option.modelId,
                        sourceType = entry.option.sourceType,
                        selected = isFollowSelected,
                        onClick = { select(null) },
                    )
                    is ModelSheetEntry.Header -> ModelProviderLabel(
                        BuiltinProviders.defaultNameRes(entry.providerId, entry.name)?.let { stringResource(it) } ?: entry.name,
                    )
                    is ModelSheetEntry.KeyMissing -> ModelPickerOptionRow(
                        title = entry.model.displayName,
                        subtitle = stringResource(
                            R.string.maple_model_key_missing_row,
                            BuiltinProviders.defaultNameRes(entry.providerId, entry.providerName)
                                ?.let { stringResource(it) } ?: entry.providerName,
                        ),
                        modelId = entry.model.modelId,
                        sourceType = entry.model.providerSourceType,
                        selected = select.pending == null,
                        onClick = { onFixKey?.invoke(entry.providerId) },
                    )
                    is ModelSheetEntry.Option -> ModelPickerOptionRow(
                        title = entry.model.displayName,
                        subtitle = entry.model.modelId.takeUnless { isSameModelName(it, entry.model.displayName) },
                        modelId = entry.model.modelId,
                        sourceType = entry.model.providerSourceType,
                        selected = entry.model.id == effectiveSelectedId,
                        onClick = { select(entry.model.id) },
                    )
                }
            }
        }
    }
    if (providerTabs) {
        ModelProviderPickerSheet(
            // 打开期间可选服务商减到一个时面板随设置项一起收起。
            show = showProviderSheet,
            session = providerSheetSession,
            groups = pickerState.availableProviderGroups,
            selectedProviderId = activeFilter,
            onSelect = { providerId ->
                providerFilter = providerId
                showProviderSheet = false
            },
            onDismissRequest = { showProviderSheet = false },
        )
    }
}

private class PendingModelSelection(val modelId: String?)

/**
 * 点选后先把对勾移到新模型上，停留片刻再收起弹层，让人看清选中了谁。
 * 弹层收起会让作用域随组合一起离开，未完成的确认随之取消，不会回写已关闭的界面。
 */
private class ConfirmedSelection(
    private val onConfirm: (String?) -> Unit,
    private val launch: (suspend () -> Unit) -> Unit,
) {
    var pending by mutableStateOf<PendingModelSelection?>(null)
        private set

    operator fun invoke(modelId: String?) {
        if (pending != null) return
        pending = PendingModelSelection(modelId)
        launch {
            try {
                delay(SelectionConfirmMs)
                onConfirm(modelId)
                // 等待关闭动画完成后再清状态，避免淡出期间对勾回跳，也防止未销毁宿主再次打开时锁定点击。
                delay(400L)
            } finally {
                pending = null
            }
        }
    }
}

@Composable
private fun rememberConfirmedSelection(onConfirm: (String?) -> Unit): ConfirmedSelection {
    val scope = rememberCoroutineScope()
    val currentOnConfirm by rememberUpdatedState(onConfirm)
    return remember { ConfirmedSelection({ currentOnConfirm(it) }) { block -> scope.launch { block() } } }
}

/**
 * 模型面板里的服务商设置项：一条细长行，左边是“模型提供商”，右边是当前列出的服务商（标识与名称），
 * 点按弹出服务商面板。底色与搜索框相同，高度压到最低，不抢模型列表的位置。
 */
@Composable
private fun ModelProviderSwitchRow(
    group: AgentModelProviderGroupUi,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.CardContentPadding)
            .padding(bottom = MapleDimens.PageTopSpacing),
        cornerRadius = MapleDimens.ButtonCorner,
        insideMargin = PaddingValues(horizontal = MapleDimens.CardContentPadding),
        colors = CardDefaults.defaultColors(color = glassOverlayFieldBackgroundColor()),
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = rememberHapticClick(onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MapleDimens.CommandRowHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ui_model_provider_e8c7f5),
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.width(MapleDimens.GroupSpacing))
            MapleCrossfade(
                state = group,
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterEnd,
                contentKey = { it.providerId },
            ) { shown ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ModelProviderMark(
                        providerId = shown.providerId,
                        providerName = shown.providerName,
                        sourceType = shown.providerSourceType,
                        size = MapleDimens.ButtonIconSize,
                    )
                    Spacer(modifier = Modifier.width(MapleDimens.IconEndPadding))
                    Text(
                        text = BuiltinProviders.defaultNameRes(shown.providerId, shown.providerName)
                            ?.let { stringResource(it) } ?: shown.providerName,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(MapleDimens.IconEndPadding))
            Icon(
                imageVector = MapleIcons.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(MapleDimens.ButtonIconSize),
                tint = colors.onSurfaceVariantActions,
            )
        }
    }
}

/**
 * 服务商面板：叠在模型面板上方，行样式与模型面板一致，列出全部已配置好的服务商，对勾标出当前列出的那个。
 * 点选后对勾先移过去，停留片刻自动收起，回到模型面板显示它的模型；点当前服务商同样直接收回。
 * [session] 每次打开递增，确认状态与滚动位置随之重置。
 */
@Composable
private fun ModelProviderPickerSheet(
    show: Boolean,
    session: Int,
    groups: List<AgentModelProviderGroupUi>,
    selectedProviderId: String?,
    onSelect: (String) -> Unit,
    onDismissRequest: () -> Unit,
) {
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(R.string.maple_model_picker_provider_title),
        onDismissRequest = onDismissRequest,
        insideMargin = DpSize(0.dp, 0.dp),
    ) { _ ->
        key(session) {
            val haptics = rememberMapleHaptics()
            val select = rememberConfirmedSelection { providerId -> if (providerId != null) onSelect(providerId) }
            val shownId = select.pending?.modelId ?: selectedProviderId
            val listState = rememberLazyListState(
                initialFirstVisibleItemIndex = (groups.indexOfFirst { it.providerId == selectedProviderId } - 2)
                    .coerceAtLeast(0),
            )
            val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.68f
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = MapleDimens.CardContentPadding),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .navigationBarsPadding(),
            ) {
                items(groups, key = { it.providerId }) { group ->
                    ModelPickerOptionRow(
                        title = BuiltinProviders.defaultNameRes(group.providerId, group.providerName)
                            ?.let { stringResource(it) } ?: group.providerName,
                        subtitle = pluralStringResource(
                            R.plurals.provider_models_count,
                            group.models.size,
                            group.models.size,
                        ),
                        modelId = null,
                        sourceType = group.providerSourceType,
                        selected = group.providerId == shownId,
                        selectedDescription = stringResource(R.string.provider_selected),
                        leading = {
                            ModelProviderMark(
                                providerId = group.providerId,
                                providerName = group.providerName,
                                sourceType = group.providerSourceType,
                                size = MapleDimens.ButtonIconSize,
                            )
                        },
                        onClick = {
                            if (select.pending == null && group.providerId != shownId) haptics.step()
                            select(group.providerId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelProviderLabel(name: String, horizontalPadding: Dp = 24.dp) {
    Text(
        text = name,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun ModelPickerOptionRow(
    title: String,
    subtitle: String?,
    modelId: String?,
    sourceType: String?,
    selected: Boolean,
    onClick: () -> Unit,
    horizontalPadding: Dp = 12.dp,
    /** 对勾的无障碍说明；模型行默认读作“当前模型”。 */
    selectedDescription: String? = null,
    /** 行首标识；不传时按模型 ID 与服务商类型取品牌图标。 */
    leading: (@Composable () -> Unit)? = null,
) {
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val containerColor = if (selected) {
        MiuixTheme.colorScheme.primary.copy(alpha = if (isDark) 0.16f else 0.08f)
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
    val checkIcon = MapleIcons.Ok
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 2.dp)
            .then(
                if (selected) {
                    Modifier.squircleSurface(color = containerColor, cornerRadius = 14.dp)
                } else {
                    Modifier.clip(RoundedCornerShape(14.dp))
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
        } else {
            ModelBrandMark(
                modelId = modelId,
                sourceType = sourceType,
                size = 20.dp,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = checkIcon,
                contentDescription = selectedDescription ?: stringResource(R.string.ui_current_model_a0af8f),
                modifier = Modifier.size(18.dp),
                tint = contentColor,
            )
        }
    }
}

@Composable
internal fun ModelBrandMark(
    modelId: String?,
    sourceType: String?,
    size: Dp,
) {
    val logo = modelOrProviderBrandLogoRes(modelId, sourceType)
    if (logo != null) {
        Image(
            painter = painterResource(logo),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(size)
                .clip(CircleShape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .background(MiuixTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Dns,
                contentDescription = null,
                modifier = Modifier.size(size * 0.56f),
                tint = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * 服务商标识：Maple_AI 用枫叶，已知厂商用品牌图标，自定义服务商（以及没有品牌图标的类型）用名称首字。
 * Maple_AI 走 OpenAI 兼容协议，必须先按固定 ID 识别，否则会被当成 OpenAI。
 */
@Composable
internal fun ModelProviderMark(
    providerId: String,
    providerName: String,
    sourceType: String?,
    size: Dp,
) {
    if (isMapleProvider(providerId)) {
        MapleLeafMark(size = size)
        return
    }
    val logo = sourceType?.let(::providerBrandLogoRes)
    if (logo != null) {
        Image(
            painter = painterResource(logo),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(size)
                .clip(CircleShape),
        )
        return
    }
    // 中文首字的字号取直径的六成。
    val glyph = (size.value * 0.6f).sp
    Box(
        modifier = Modifier
            .size(size)
            .background(MiuixTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = providerInitial(providerName),
            color = MiuixTheme.colorScheme.primary,
            fontSize = glyph,
            lineHeight = glyph,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** 名称的第一个字符（按码点取，中文与表情不会被截半）；名称为空时用“?”。 */
internal fun providerInitial(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    return String(Character.toChars(trimmed.codePointAt(0))).uppercase()
}

/**
 * 显示名只是把模型 ID 换了大小写、空格或连字符（如 DeepSeek V4 / deepseek-v4、Claude Opus 5.5 /
 * claude-opus-5-5）时视为同名，模型行不再在名称下重复列出 ID；带了别的信息（如路由前缀）才显示。
 */
internal fun isSameModelName(modelId: String, displayName: String): Boolean {
    fun String.nameKey() = filter(Char::isLetterOrDigit).lowercase()
    return modelId.nameKey() == displayName.nameKey()
}

private const val SelectionConfirmMs = 140L

/**
 * Maple_AI 分组切换：已登录 Maple_AI、账户可用分组多于一个、且模型列表里有 Maple_AI 时出现。
 * 切换走账户层 selectGroup：按新分组取推理密钥并重新同步模型，模型列表随后自动更新。
 * 切换中显示进度，失败显示服务端或系统给出的原因；同一时间只允许一次切换。
 */
@Composable
internal fun MapleGroupSwitcher(
    providerGroups: List<AgentModelProviderGroupUi>,
    /** 与所在容器的行内容对齐：弹窗里对齐模型行的图标，面板里对齐搜索框。 */
    horizontalPadding: Dp = 16.dp,
) {
    val account by MapleAccountRepository.state.collectAsStateWithLifecycle()
    val signedIn = account as? MapleAccountState.SignedIn
    val visible = signedIn != null &&
        signedIn.groups.size > 1 &&
        providerGroups.any { it.providerId == MapleBrand.PROVIDER_ID }
    // 退出登录时分组切换要收起一段，收起期间保留最后一份账户数据，不会闪空。
    val retained = rememberRetained(signedIn)
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var pending by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val chipScroll = rememberScrollState()
    var selectedChipX by remember { mutableStateOf<Int?>(null) }
    var chipsPositioned by remember { mutableStateOf(false) }
    // 打开时让当前分组的胶囊落在可见范围内：分组多时它可能排在一行的后面。只在打开时定位一次，不跟用户的滑动抢。
    LaunchedEffect(selectedChipX) {
        val x = selectedChipX ?: return@LaunchedEffect
        if (!chipsPositioned) {
            chipScroll.scrollTo(x)
            chipsPositioned = true
        }
    }

    MapleExpand(visible = visible) {
        val current = retained ?: return@MapleExpand
        val selected = pending ?: current.selectedGroup
        val status = when {
            pending != null -> stringResource(R.string.maple_account_group_switching, current.groupDisplayName(pending.orEmpty())) to MapleTone.Accent
            failure != null -> failure.orEmpty() to MapleTone.Danger
            current.connectionError != null -> current.connectionError.orEmpty() to MapleTone.Danger
            else -> null
        }
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Text(
                text = stringResource(R.string.maple_account_picker_group),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = horizontalPadding).padding(top = 6.dp, bottom = 8.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(chipScroll)
                    .padding(horizontal = horizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                current.groups.forEach { group ->
                    ChoiceChip(
                        text = if (group.automatic) {
                            stringResource(R.string.maple_account_group_option_auto, group.displayName)
                        } else {
                            stringResource(R.string.maple_account_group_option, group.displayName, formatRatio(group.ratio))
                        },
                        selected = group.name == selected,
                        enabled = pending == null,
                        modifier = if (group.name == current.selectedGroup && !chipsPositioned) {
                            Modifier.onPlaced { coordinates -> selectedChipX = coordinates.positionInParent().x.roundToInt() }
                        } else {
                            Modifier
                        },
                        onClick = {
                            if (pending == null && group.name != selected) {
                                pending = group.name
                                failure = null
                                scope.launch {
                                    val result = MapleAccountRepository.selectGroup(group.name)
                                    pending = null
                                    when (result) {
                                        is MapleResult.Success -> haptics.confirm()
                                        is MapleResult.Failure -> {
                                            val active = MapleAccountRepository.state.value as? MapleAccountState.SignedIn
                                            if (active?.inferenceVerification == null) {
                                                failure = result.message
                                                haptics.reject()
                                            }
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
            MapleExpand(visible = status != null) {
                val shown = rememberRetained(status)
                Row(
                    modifier = Modifier.padding(horizontal = horizontalPadding).padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MapleCrossfade(state = pending != null) { busy ->
                        if (busy) {
                            InfiniteProgressIndicator(
                                size = 14.dp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    Text(
                        text = shown?.first.orEmpty(),
                        style = MiuixTheme.textStyles.footnote1,
                        color = (shown?.second ?: MapleTone.Neutral).color(),
                    )
                }
            }
        }
    }
}
