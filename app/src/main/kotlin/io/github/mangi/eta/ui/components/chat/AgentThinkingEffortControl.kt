package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.state.AgentUltraMode
import io.github.mangi.eta.ui.state.ThinkingStop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

/**
 * 思考强度胶囊。任何模型都显示：点开玻璃面板，用分档拉条选择；最后一档永远是 Ultra，
 * 调到最大档即进入 Ultra 样式。没有能力信息的模型只有“默认”与 Ultra 两档。
 * 写入路径与原胶囊一致（[onEffortChange] → ReasoningEffortChanged），Ultra 单独走 [onUltraModeChange]。
 */
@Composable
internal fun ThinkingEffortControl(
    effort: ReasoningEffort,
    ultraMode: Boolean,
    options: List<ReasoningEffort>,
    enabled: Boolean,
    onEffortChange: (ReasoningEffort) -> Unit,
    onUltraModeChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** 只显示图标：运行中打开输入框时给停止与发送让出宽度，档位文字收起。 */
    compact: Boolean = false,
) {
    val haptics = rememberMapleHaptics()
    var showSheet by rememberSaveable { mutableStateOf(false) }
    val stops = remember(options) {
        AgentUltraMode.thinkingStops(options.ifEmpty { listOf(ReasoningEffort.DEFAULT) })
    }
    val interactive = enabled && stops.size > 1
    // 运行中禁用胶囊时同步收起面板，避免面板里的选择在 run 进行中改写本轮之后的配置。
    LaunchedEffect(interactive) {
        if (!interactive) showSheet = false
    }

    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val ink = colors.onSurface.copy(alpha = 1f)
    val active = ultraMode || effort != ReasoningEffort.OFF
    // Ultra 下胶囊换成与选择面板同一套 Ultra 紫：图标、底色、描边取 Ultra 色板，文字画品牌渐变；
    // 其他已开启档位用主题主色，关闭时用中性色。三种状态之间颜色走短缓动，不硬切。
    val palette = ultraPalette()
    val contentColor by animateColorAsState(
        targetValue = when {
            ultraMode -> palette.thumbRing
            active -> colors.primary
            else -> ink.copy(alpha = if (isDark) 0.58f else 0.54f)
        },
        animationSpec = MapleMotion.fast(),
        label = "thinking_content",
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            ultraMode -> palette.wordEnd.copy(alpha = if (isDark) 0.24f else 0.13f)
            active -> colors.primary.copy(alpha = if (isDark) 0.18f else 0.10f)
            else -> ink.copy(alpha = if (isDark) 0.06f else 0.038f)
        },
        animationSpec = MapleMotion.fast(),
        label = "thinking_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            ultraMode -> palette.thumbRing.copy(alpha = if (isDark) 0.48f else 0.34f)
            active -> colors.primary.copy(alpha = if (isDark) 0.30f else 0.22f)
            else -> ink.copy(alpha = if (isDark) 0.10f else 0.065f)
        },
        animationSpec = MapleMotion.fast(),
        label = "thinking_border",
    )

    val currentStop = ThinkingStop(effort, ultraMode)
    val accessibilityLabel = stringResource(R.string.chat_reasoning_effort, thinkingStopName(currentStop))
    val interactionSource = remember { MutableInteractionSource() }
    // 只剩图标时边距收窄，胶囊接近圆形；与文字收起同一套空间弹簧。
    val horizontalPadding by animateDpAsState(
        targetValue = if (compact) 8.dp else 10.dp,
        animationSpec = MapleMotion.spatial(),
        label = "thinking_padding",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = 30.dp)
            .clip(CircleShape)
            .background(bgColor, CircleShape)
            .border(0.5.dp, borderColor, CircleShape)
            .glassPress(interactionSource, enabled = interactive)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = interactive,
                role = Role.Button,
                onClick = {
                    haptics.click()
                    showSheet = true
                },
            )
            .semantics { contentDescription = accessibilityLabel }
            .padding(horizontal = horizontalPadding, vertical = 5.dp),
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.ic_atom),
            contentDescription = null,
            modifier = Modifier.size(14.5.dp),
            tint = contentColor,
        )
        AnimatedVisibility(
            visible = !compact,
            enter = fadeIn(MapleMotion.fast()) +
                expandHorizontally(MapleMotion.spatial(), expandFrom = Alignment.Start),
            exit = fadeOut(MapleMotion.exit()) +
                shrinkHorizontally(MapleMotion.spatial(), shrinkTowards = Alignment.Start),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(5.dp))
                // 档位变化时文字交叉淡入，胶囊宽度随文字长度弹簧过渡。
                MapleCrossfade(state = currentStop) { stop ->
                    val label = thinkingChipLabel(stop)
                    val labelStyle = MiuixTheme.textStyles.footnote1.copy(
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (stop.ultra) {
                        // MIUIX Text 会用颜色盖掉渐变，Ultra 字样与面板标题一样用 BasicText 画渐变。
                        BasicText(
                            text = label,
                            style = labelStyle.copy(
                                brush = palette.wordBrush,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.4.sp,
                            ),
                            maxLines = 1,
                        )
                    } else {
                        Text(
                            text = label,
                            style = labelStyle,
                            color = contentColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    GlassBottomSheet(
        show = showSheet && interactive,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.maple_chat_effort_sheet_title),
        onDismissRequest = { showSheet = false },
    ) { innerPadding ->
        ThinkingEffortSheetContent(
            stops = stops,
            selectedIndex = AgentUltraMode.stopIndex(stops, effort, ultraMode),
            contentPadding = innerPadding,
            onStopSelected = { stop ->
                if (stop.ultra) {
                    // 进入 Ultra 是全应用唯一的重震：上扬 + 重击 + 收尾点按，拉条同时换成像素轨道。
                    haptics.ultra()
                    onUltraModeChange(true)
                } else {
                    onEffortChange(stop.effort)
                }
            },
        )
    }
}

@Composable
private fun ThinkingEffortSheetContent(
    stops: List<ThinkingStop>,
    selectedIndex: Int,
    contentPadding: PaddingValues,
    onStopSelected: (ThinkingStop) -> Unit,
) {
    val lastIndex = (stops.size - 1).coerceAtLeast(1)
    val safeIndex = selectedIndex.coerceIn(0, stops.lastIndex.coerceAtLeast(0))
    var dragValue by remember { mutableFloatStateOf(safeIndex.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    // 回调到状态层后，新的 selectedIndex 要到下一次重组才传回来；这期间按最近一次提交的档位比较，
    // 避免同一档在一帧内被重复写入。
    var committedIndex by remember { mutableIntStateOf(-1) }
    val currentOnStopSelected by rememberUpdatedState(onStopSelected)
    val shownValue = if (dragging) dragValue else safeIndex.toFloat()
    val shownIndex = shownValue.roundToInt().coerceIn(0, stops.lastIndex.coerceAtLeast(0))
    val shownStop = stops.getOrNull(shownIndex) ?: return
    val ultraShown = shownStop.ultra
    val palette = ultraPalette()
    val presence = animateUltraPresence(ultraShown)
    val clock = rememberUltraClock(ultraShown)
    val trackField = rememberUltraTrackField(palette)
    val ambientField = rememberUltraAmbientField(palette)
    val jolt = remember { Animatable(1f) }
    var wasUltra by remember { mutableStateOf(ultraShown) }
    LaunchedEffect(ultraShown) {
        // 只在“刚跨进 Ultra”时回弹一下；打开面板时已在 Ultra 只播像素扫描，不再弹。
        if (ultraShown && !wasUltra) jolt.ultraJolt()
        wasUltra = ultraShown
    }
    // Ultra 下轨道换成像素点阵：MIUIX 的轨道与填充淡出，滑块保持原样（白色圆钮），刻度换成品牌紫。
    val sliderColors = SliderDefaults.sliderColors(
        foregroundColor = lerp(MiuixTheme.colorScheme.primary, Color.Transparent, presence),
        backgroundColor = lerp(MiuixTheme.colorScheme.sliderBackground, Color.Transparent, presence),
        keyPointColor = lerp(MiuixTheme.colorScheme.sliderKeyPoint, palette.thumbRing.copy(alpha = 0.55f), presence),
        keyPointForegroundColor = lerp(MiuixTheme.colorScheme.sliderKeyPointForeground, palette.thumb, presence),
    )
    val cardColor = lerp(MiuixTheme.colorScheme.surfaceContainer, palette.base, presence)
    val summaryColor = lerp(MiuixTheme.colorScheme.onSurfaceVariantSummary, palette.wordStart, presence * 0.55f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(contentPadding)
            .navigationBarsPadding()
            .padding(top = 4.dp, bottom = 24.dp),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = jolt.value
                    scaleY = jolt.value
                },
            insideMargin = PaddingValues(0.dp),
            colors = CardDefaults.defaultColors(color = cardColor),
        ) {
            // 点阵画在卡片表面之内，由卡片的圆角裁切；整张调整卡片在 Ultra 下都铺满像素。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .ultraPixelBackdrop(field = ambientField, clock = clock, presence = presence)
                    .padding(MapleDimens.CardContentPadding),
            ) {
                MapleCrossfade(state = shownStop) { stop ->
                    if (stop.ultra) {
                        // MIUIX Text 会把颜色合并进样式并盖掉渐变，品牌字样直接用 BasicText 画渐变。
                        BasicText(
                            text = thinkingStopName(stop),
                            style = MiuixTheme.textStyles.title2.copy(
                                brush = palette.wordBrush,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.5.sp,
                            ),
                            maxLines = 1,
                        )
                    } else {
                        Text(
                            text = thinkingStopName(stop),
                            style = MiuixTheme.textStyles.title2,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                MapleCrossfade(state = shownStop) { stop ->
                    Text(
                        text = thinkingStopDescription(stop),
                        style = MiuixTheme.textStyles.body2,
                        color = summaryColor,
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                if (stops.size > 1) {
                    Slider(
                        value = shownValue,
                        onValueChange = { raw ->
                            dragging = true
                            dragValue = raw
                            val index = raw.roundToInt().coerceIn(0, stops.lastIndex)
                            val baseline = if (committedIndex >= 0) committedIndex else safeIndex
                            if (index != baseline) {
                                committedIndex = index
                                currentOnStopSelected(stops[index])
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .ultraPixelTrack(
                                field = trackField,
                                clock = clock,
                                fraction = shownValue / lastIndex.toFloat(),
                                presence = presence,
                                trackHeight = SliderDefaults.MinHeight,
                            ),
                        valueRange = 0f..lastIndex.toFloat(),
                        steps = (lastIndex - 1).coerceAtLeast(0),
                        onValueChangeFinished = {
                            dragging = false
                            committedIndex = -1
                        },
                        colors = sliderColors,
                        hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                        showKeyPoints = true,
                        keyPoints = List(lastIndex + 1) { it.toFloat() },
                    )
                }
            }
        }
    }
}

@Composable
private fun thinkingChipLabel(stop: ThinkingStop): String = when {
    stop.ultra -> stringResource(R.string.maple_chat_effort_name_ultra)
    stop.effort == ReasoningEffort.OFF -> stringResource(R.string.reasoning_chip_off)
    stop.effort == ReasoningEffort.DEFAULT -> stringResource(R.string.reasoning_chip_default)
    else -> thinkingStopName(stop)
}

@Composable
private fun thinkingStopName(stop: ThinkingStop): String = stringResource(
    if (stop.ultra) {
        R.string.maple_chat_effort_name_ultra
    } else {
        when (stop.effort) {
            ReasoningEffort.OFF -> R.string.maple_chat_effort_name_off
            ReasoningEffort.DEFAULT -> R.string.maple_chat_effort_name_default
            ReasoningEffort.MINIMAL -> R.string.maple_chat_effort_name_minimal
            ReasoningEffort.LOW -> R.string.maple_chat_effort_name_low
            ReasoningEffort.MEDIUM -> R.string.maple_chat_effort_name_medium
            ReasoningEffort.HIGH -> R.string.maple_chat_effort_name_high
            ReasoningEffort.XHIGH -> R.string.maple_chat_effort_name_xhigh
            ReasoningEffort.MAX -> R.string.maple_chat_effort_name_max
        }
    },
)

@Composable
private fun thinkingStopDescription(stop: ThinkingStop): String = stringResource(
    if (stop.ultra) {
        R.string.maple_chat_effort_desc_ultra
    } else {
        when (stop.effort) {
            ReasoningEffort.OFF -> R.string.maple_chat_effort_desc_off
            ReasoningEffort.DEFAULT -> R.string.maple_chat_effort_desc_default
            ReasoningEffort.MINIMAL -> R.string.maple_chat_effort_desc_minimal
            ReasoningEffort.LOW -> R.string.maple_chat_effort_desc_low
            ReasoningEffort.MEDIUM -> R.string.maple_chat_effort_desc_medium
            ReasoningEffort.HIGH -> R.string.maple_chat_effort_desc_high
            ReasoningEffort.XHIGH -> R.string.maple_chat_effort_desc_xhigh
            ReasoningEffort.MAX -> R.string.maple_chat_effort_desc_max
        }
    },
)
