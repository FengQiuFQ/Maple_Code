package io.github.mangi.eta.ui.components

import androidx.compose.animation.animateColorAsState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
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
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.AgentModelProviderGroupUi
import io.github.mangi.eta.ui.screens.account.formatRatio
import io.github.mangi.eta.ui.screens.account.rememberRetained
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import io.github.mangi.eta.ui.app.LocalGlassPageBackdrop
import io.github.mangi.eta.ui.model.AgentModelOptionUi
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.filterGroups
import io.github.mangi.eta.ui.model.modelCount
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.glass.Ok
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    var showPopup by remember { mutableStateOf(false) }
    var showSheet by remember { mutableStateOf(false) }
    var sheetSession by remember { mutableIntStateOf(0) }
    val selected = state.selectedModel
    // 没有可用模型时顶栏照样能点：点了去补齐配置（填 Key、登录或添加服务商），而不是毫无反应。
    val hasModels = state.hasUsableModels
    val enabled = !isStreaming
    val canTriggerPicker = enabled && !state.isChanging
    LaunchedEffect(enabled, hasModels) {
        if (!enabled || !hasModels) {
            showPopup = false
            showSheet = false
        }
    }

    val currentModel = selected?.displayName ?: stringResource(R.string.model_not_selected)
    val switchModelDescription = stringResource(R.string.model_switch_current, currentModel)
    val popupAnchor = rememberGlassPopupAnchor()
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    val ink = MiuixTheme.colorScheme.onSurface.copy(alpha = 1f)
    val subtitleColor = ink.copy(alpha = if (isDark) 0.56f else 0.52f)
    val chevronColor = ink.copy(alpha = if (isDark) 0.46f else 0.42f)
    val interactionSource = remember { MutableInteractionSource() }
    val pageBackdrop = LocalGlassPageBackdrop.current

    val triggerModelPicker: () -> Unit = {
        if (canTriggerPicker) {
            when {
                !hasModels -> onSetupModels()
                state.modelCount <= ModelPopupLimit -> showPopup = true
                else -> {
                    sheetSession += 1
                    showSheet = true
                }
            }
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
                            .glassPopupAnchor(
                                anchor = popupAnchor,
                                cornerRadius = 10.dp,
                            )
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
                        .glassPopupAnchor(
                            anchor = popupAnchor,
                            cornerRadius = 12.dp,
                        )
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
                val capsuleModifier = Modifier
                    .heightIn(min = 40.dp)
                    .glassPress(interactionSource, enabled = enabled)
                    .glassPanel(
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
                    .padding(start = 13.dp, end = if (enabled) 10.dp else 14.dp, top = 8.dp, bottom = 8.dp)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .glassPopupAnchor(
                            anchor = popupAnchor,
                            cornerRadius = 20.dp,
                            floating = true,
                        )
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
        val select = rememberConfirmedSelection { modelId ->
            showPopup = false
            if (modelId != null) onModelSelected(modelId)
        }
        val selectedId = select.pending?.let { it.modelId } ?: state.selectedModel?.id
        val showGroupLabels = state.providerGroups.size > 1

        TopLayer {
            GlassTransformPopup(
                show = showPopup,
                onDismissRequest = { showPopup = false },
                anchor = popupAnchor,
                backdrop = overlayBackdrop,
                sizing = GlassPopupSizing(
                    minWidth = ModelPopupWidth,
                    maxWidth = 300.dp,
                    maxHeight = 380.dp,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                anchorContent = {
                    when {
                        character != null -> {
                            val headerTitle = conversationTitle?.takeIf(String::isNotBlank) ?: character.characterName
                            Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)) {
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
                        !conversationTitle.isNullOrBlank() -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .padding(start = 13.dp, end = if (enabled) 10.dp else 14.dp, top = 8.dp, bottom = 8.dp),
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
                },
            ) {
                MapleGroupSwitcher(providerGroups = state.providerGroups)
                // 选中的模型所在服务商没填 Key：它不在可选分组里，单独列在最前，点按去填写。
                val keyMissing = state.selectedKeyMissing
                val keyMissingModel = state.selectedModel?.takeIf { keyMissing != null }
                if (keyMissing != null && keyMissingModel != null) {
                    GlassModelPopupItem(
                        model = keyMissingModel,
                        summary = stringResource(R.string.maple_model_key_missing_row, keyMissing.providerName),
                        selected = true,
                        onClick = {
                            showPopup = false
                            onSetupModels()
                        },
                    )
                    if (state.providerGroups.isNotEmpty()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(
                                horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                                vertical = GlassPopupDefaults.DividerPaddingVertical,
                            ),
                            thickness = GlassPopupDefaults.DividerThickness,
                        )
                    }
                }
                state.providerGroups.forEachIndexed { groupIndex, group ->
                    if (showGroupLabels && groupIndex > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(
                                horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                                vertical = GlassPopupDefaults.DividerPaddingVertical,
                            ),
                            thickness = GlassPopupDefaults.DividerThickness,
                        )
                    }
                    group.models.forEach { model ->
                        GlassModelPopupItem(
                            model = model,
                            summary = if (showGroupLabels) group.providerName else null,
                            selected = model.id == selectedId,
                            onClick = { select(model.id) },
                        )
                    }
                }
            }
        }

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
private fun GlassModelPopupItem(
    model: AgentModelOptionUi,
    summary: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressedColor = GlassPopupDefaults.itemPressedColor()
    val pressFill by animateColorAsState(
        targetValue = if (pressed) pressedColor else Color.Transparent,
        // 按下时快速着色、松开时按标准时长淡去，不硬切。
        animationSpec = if (pressed) MapleMotion.fast() else MapleMotion.standard(),
        label = "glassModelPopupItemPress",
    )
    val selectedColor = MiuixTheme.colorScheme.primary
    val textColor = if (selected) selectedColor else MiuixTheme.colorScheme.onSurfaceContainer
    val summaryColor = MiuixTheme.colorScheme.onSurfaceContainerVariant

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = GlassPopupDefaults.ItemMinHeight)
            .padding(horizontal = GlassPopupDefaults.ItemPressInset)
            .drawBehind {
                drawRoundRect(
                    color = pressFill,
                    cornerRadius = CornerRadius(GlassPopupDefaults.ItemPressRadius.toPx()),
                )
            }
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(
                horizontal = GlassPopupDefaults.ItemPaddingHorizontal - GlassPopupDefaults.ItemPressInset,
                vertical = GlassPopupDefaults.ItemPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModelBrandMark(
            modelId = model.modelId,
            sourceType = model.providerSourceType,
            size = 20.dp,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.displayName,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                fontWeight = FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = MiuixTheme.textStyles.body2,
                    color = summaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = MiuixIcons.Basic.Check,
            contentDescription = null,
            modifier = Modifier
                .padding(start = GlassPopupDefaults.ItemIconGap)
                .size(GlassPopupDefaults.ItemTickSize),
            tint = if (selected) selectedColor else Color.Transparent,
        )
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

private sealed interface ModelSheetEntry {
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
        header = { MapleGroupSwitcher(providerGroups = state.providerGroups) },
        onFixKey = { onFixKey() },
    )
}

@Composable
internal fun ModelPickerSheetContent(
    pickerState: AgentModelPickerUiState,
    selectedModelId: String?,
    followOption: ModelPickerFollowOption?,
    onSelectModel: (String?) -> Unit,
    /** 搜索框下方的附加内容（对话页用来放 Maple_AI 分组切换）；其他入口不传。 */
    header: (@Composable () -> Unit)? = null,
    /**
     * 默认模型所在服务商没填 Key 时，把它列在最前并在点按时打开该服务商。
     * 只有选择的就是默认模型的入口（对话顶栏、设置里的默认模型）才传；其余入口不显示这一行。
     */
    onFixKey: ((providerId: String) -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    var providerFilter by remember { mutableStateOf<String?>(null) }
    val showKeyMissing = onFixKey != null
    val entries = remember(
        pickerState.providerGroups,
        pickerState.selectedKeyMissing,
        pickerState.selectedModel,
        query,
        providerFilter,
        followOption,
        showKeyMissing,
    ) {
        val followEntries = if (followOption != null && query.isBlank() && providerFilter == null) {
            listOf(ModelSheetEntry.Follow(followOption))
        } else {
            emptyList()
        }
        val keyMissing = pickerState.selectedKeyMissing
        val keyMissingModel = pickerState.selectedModel
        val keyMissingEntries = if (showKeyMissing && keyMissing != null && keyMissingModel != null &&
            query.isBlank() && providerFilter == null
        ) {
            listOf(ModelSheetEntry.KeyMissing(keyMissingModel, keyMissing.providerId, keyMissing.providerName))
        } else {
            emptyList()
        }
        val groupEntries = pickerState.filterGroups(query)
            .filter { providerFilter == null || it.providerId == providerFilter }
            .flatMap { group ->
                // 只看一个服务商时，筛选标签已经说明了归属，分组标题只会重复。
                val header = if (providerFilter == null) {
                    listOf(ModelSheetEntry.Header(group.providerId, group.providerName))
                } else {
                    emptyList()
                }
                header + group.models.map(ModelSheetEntry::Option)
            }
        followEntries + keyMissingEntries + groupEntries
    }
    val selectedIndex = entries.indexOfFirst { entry ->
        when (entry) {
            is ModelSheetEntry.Follow -> selectedModelId == null
            is ModelSheetEntry.Option -> entry.model.id == selectedModelId
            is ModelSheetEntry.KeyMissing -> true
            is ModelSheetEntry.Header -> false
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 2).coerceAtLeast(0))
    LaunchedEffect(listState) {
        snapshotFlow { query to providerFilter }.drop(1).collect { listState.scrollToItem(0) }
    }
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
        header?.invoke()
        if (pickerState.providerGroups.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                item(key = "all") {
                    ChoiceChip(
                        text = stringResource(R.string.model_picker_filter_all),
                        selected = providerFilter == null,
                        onClick = { providerFilter = null },
                    )
                }
                items(pickerState.providerGroups, key = { it.providerId }) { group ->
                    ChoiceChip(
                        text = group.providerName,
                        selected = providerFilter == group.providerId,
                        onClick = {
                            providerFilter = if (providerFilter == group.providerId) null else group.providerId
                        },
                    )
                }
            }
        }
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (entries.isEmpty()) {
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
                    is ModelSheetEntry.Header -> ModelProviderLabel(entry.name)
                    is ModelSheetEntry.KeyMissing -> ModelPickerOptionRow(
                        title = entry.model.displayName,
                        subtitle = stringResource(R.string.maple_model_key_missing_row, entry.providerName),
                        modelId = entry.model.modelId,
                        sourceType = entry.model.providerSourceType,
                        selected = select.pending == null,
                        onClick = { onFixKey?.invoke(entry.providerId) },
                    )
                    is ModelSheetEntry.Option -> ModelPickerOptionRow(
                        title = entry.model.displayName,
                        subtitle = entry.model.modelId.takeIf {
                            !it.equals(entry.model.displayName, ignoreCase = true)
                        },
                        modelId = entry.model.modelId,
                        sourceType = entry.model.providerSourceType,
                        selected = entry.model.id == effectiveSelectedId,
                        onClick = { select(entry.model.id) },
                    )
                }
            }
        }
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
) {
    val isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f
    val containerColor = if (selected) {
        MiuixTheme.colorScheme.primary.copy(alpha = if (isDark) 0.16f else 0.08f)
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
    val checkIcon = MiuixIcons.Glass.Ok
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
        ModelBrandMark(
            modelId = modelId,
            sourceType = sourceType,
            size = 20.dp,
        )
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
                contentDescription = stringResource(R.string.ui_current_model_a0af8f),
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

private val ModelPopupWidth = 248.dp

/** 不超过这个数量时弹窗一眼就能看完，不需要搜索。 */
private const val ModelPopupLimit = 8

private const val SelectionConfirmMs = 140L

/**
 * Maple_AI 分组切换：已登录 Maple_AI、账户可用分组多于一个、且模型列表里有 Maple_AI 时出现。
 * 切换走账户层 selectGroup：按新分组取推理密钥并重新同步模型，模型列表随后自动更新。
 * 切换中显示进度，失败显示服务端或系统给出的原因；同一时间只允许一次切换。
 */
@Composable
private fun MapleGroupSwitcher(providerGroups: List<AgentModelProviderGroupUi>) {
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

    MapleExpand(visible = visible) {
        val current = retained ?: return@MapleExpand
        val selected = pending ?: current.selectedGroup
        val status = when {
            pending != null -> stringResource(R.string.maple_account_group_switching, pending.orEmpty()) to MapleTone.Accent
            failure != null -> failure.orEmpty() to MapleTone.Danger
            current.connectionError != null -> current.connectionError.orEmpty() to MapleTone.Danger
            else -> null
        }
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Text(
                text = stringResource(R.string.maple_account_picker_group),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                current.groups.forEach { group ->
                    ChoiceChip(
                        text = if (group.automatic) {
                            stringResource(R.string.maple_account_group_option_auto, group.name)
                        } else {
                            stringResource(R.string.maple_account_group_option, group.name, formatRatio(group.ratio))
                        },
                        selected = group.name == selected,
                        enabled = pending == null,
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
                                            failure = result.message
                                            haptics.reject()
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
                    modifier = Modifier.padding(horizontal = 16.dp).padding(top = 6.dp),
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
