package io.github.mangi.eta.ui.components.maple

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.StatusSuccess
import io.github.mangi.eta.ui.components.StatusWarning
import io.github.mangi.eta.ui.theme.LocalPluginTheme
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Maple_Code 设置类页面的统一尺寸。所有二级页的分组卡片、图标、按钮都取这里的值，
 * 不在页面里另写间距或圆角。
 */
object MapleDimens {
    /** 分组卡片距屏幕两侧。 */
    val PageHorizontal: Dp = 12.dp

    /** 页面大标题（宽屏为顶栏）与第一项内容之间。MIUIX 大标题下方只留 4dp，第一张卡片会贴着标题。 */
    val PageTopSpacing: Dp = 8.dp

    /** 相邻分组卡片之间。 */
    val GroupSpacing: Dp = 12.dp

    /** 卡片内自绘内容（非 MIUIX 行）的内边距。 */
    val CardContentPadding: Dp = 16.dp

    /** 行首图标。 */
    val IconSize: Dp = 24.dp
    val IconEndPadding: Dp = 8.dp

    /** 整行主按钮。 */
    val ButtonHeight: Dp = 48.dp
    val ButtonCorner: Dp = 16.dp
    val ButtonIconSize: Dp = 20.dp

    /** 行尾的小按钮（安装、重试、日志等）。 */
    val InlineButtonHeight: Dp = 32.dp
    val CommandRowHeight: Dp = 40.dp
    val CommandMenuHeight: Dp = 240.dp
    val PhoneModeDialogMaxHeight: Dp = 500.dp
    val InlineButtonPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp)

    /** 插件内容按可用宽度排版，不依赖设备屏宽。 */
    val PluginGalleryMinCell: Dp = 72.dp
    val PluginGalleryThreeFrom: Dp = 320.dp
    val PluginTableMaxColumn: Dp = 200.dp
    val PluginCompareMinColumn: Dp = 140.dp

    /** 聊天输入框上方的插件状态行、快捷胶囊与折叠卡片。 */
    val HomeBannerWidth: Dp = 220.dp
    val HomeActionTwoColumnMinWidth: Dp = 320.dp
    val HomeActionMinHeight: Dp = 72.dp
    val PluginStripHeight: Dp = 36.dp
    val PluginCapsuleHeight: Dp = 34.dp
    val PluginStripEndPadding: Dp = 14.dp
    val PluginCapsuleIconSize: Dp = 16.dp
    val PluginDockBodyMaxHeight: Dp = 180.dp

    /** Small message timestamps sit just below the bubble's trailing edge. */
    val MessageTimeGap: Dp = 4.dp
    val MessageTimeEndInset: Dp = 4.dp

    /** 聊天内浏览器与分屏工作台共用的布局。 */
    object Browser {
        val StageCorner: Dp = 24.dp
        val CanvasCorner: Dp = 18.dp
        val AddressCorner: Dp = 17.dp
        val ControlCorner: Dp = 14.dp
        val ContentInset: Dp = 6.dp
        val CompactGap: Dp = 4.dp
        val AddressInset: Dp = 10.dp
        val ToolbarHeight: Dp = 34.dp
        val ControlIcon: Dp = 16.dp
        val CollapseControl: Dp = 30.dp
        val CollapseIcon: Dp = 14.dp
        val StatusDot: Dp = 7.dp
        val CapsuleMinWidth: Dp = 168.dp
        val CapsuleMaxWidth: Dp = 264.dp
        val StageMinHeight: Dp = 168.dp
        val StageMobileHeight: Dp = 176.dp
        val StageDesktopMaxHeight: Dp = 224.dp
    }
}

/** 状态文字与状态点的语义色。页面只选语义，不直接写颜色。 */
enum class MapleTone { Neutral, Accent, Positive, Warning, Danger, Info }

@Composable
fun MapleTone.color(): Color = when (this) {
    MapleTone.Neutral -> MiuixTheme.colorScheme.onSurfaceVariantActions
    MapleTone.Accent -> MiuixTheme.colorScheme.primary
    MapleTone.Info -> LocalPluginTheme.current?.color("info") ?: MiuixTheme.colorScheme.primary
    MapleTone.Positive -> LocalPluginTheme.current?.color("success") ?: StatusSuccess
    MapleTone.Warning -> LocalPluginTheme.current?.color("warning") ?: StatusWarning
    MapleTone.Danger -> MiuixTheme.colorScheme.error
}

/** 设置分组卡片：统一左右边距与组间距，内部直接放 MIUIX 的 Preference 行。 */
@Composable
fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        content = content,
    )
}

/**
 * 在 `ScaffoldPage` 的 Lazy 列表里声明一个“小标题 + 分组卡片”。
 * 标题与卡片是两个稳定 key 的条目，增删时带统一的位移动画。
 */
fun LazyListScope.settingsGroup(
    key: String,
    @StringRes titleRes: Int? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (titleRes != null) {
        item(key = "${key}_title", contentType = "settings_group_title") {
            SmallTitle(
                text = stringResource(titleRes),
                modifier = mapleAnimateItem(),
            )
        }
    }
    item(key = key, contentType = "settings_group") {
        SettingsGroupCard(modifier = mapleAnimateItem(), content = content)
    }
}

/** 长分组按稳定行标识懒组合；首尾仍绘制与整张设置卡片相同的圆角和间距。 */
internal fun LazyListScope.settingsGroupItems(
    key: String,
    @StringRes titleRes: Int? = null,
    rowKeys: List<String>,
    content: @Composable (String) -> Unit,
) {
    if (titleRes != null) {
        item(key = "${key}_title", contentType = "settings_group_title") {
            SmallTitle(text = stringResource(titleRes), modifier = mapleAnimateItem())
        }
    }
    items(
        count = rowKeys.size,
        key = { index -> "${key}_${rowKeys[index]}" },
        contentType = { "settings_group_row" },
    ) { index ->
        PreferenceGroupItem(
            isFirst = index == 0,
            isLast = index == rowKeys.lastIndex,
            modifier = mapleAnimateItem(),
        ) {
            content(rowKeys[index])
        }
    }
}

/** 行首图标：24dp，右侧 8dp；禁用时随行一起变淡。 */
@Composable
fun SettingsIcon(
    icon: ImageVector,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
) {
    val resolved = when {
        !enabled -> MiuixTheme.colorScheme.disabledOnSecondaryVariant
        tint != Color.Unspecified -> tint
        else -> MiuixTheme.colorScheme.onBackground
    }
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier
            .padding(end = MapleDimens.IconEndPadding)
            .size(MapleDimens.IconSize),
        tint = resolved,
    )
}

/** 行尾状态文字（已启用、未授权、已安装、失败…），切换时淡入淡出。 */
@Composable
fun StatusText(
    text: String,
    tone: MapleTone = MapleTone.Neutral,
    modifier: Modifier = Modifier,
) {
    MapleCrossfade(state = text to tone, modifier = modifier, contentAlignment = Alignment.CenterEnd) { (label, labelTone) ->
        Text(
            text = label,
            fontSize = MiuixTheme.textStyles.body2.fontSize,
            color = labelTone.color(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 带触感的跳转行；用法与 MIUIX `ArrowPreference` 一致。 */
@Composable
fun MapleArrowPreference(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    endActions: @Composable RowScope.() -> Unit = {},
) {
    ArrowPreference(
        title = title,
        modifier = modifier,
        summary = summary,
        startAction = icon?.let { { SettingsIcon(icon = it, enabled = enabled) } },
        endActions = endActions,
        onClick = rememberHapticClick(onClick),
        enabled = enabled,
    )
}

/**
 * 卡片里的动作行：行首图标 + 动词标题，整行都是点按区。用来替代挤在状态文字旁、
 * 或孤零零贴在卡片左下角的小按钮，让“重新检测”“授权”这类动作与其他设置行同样的排版。
 * [primary] 用主色标出这一组里推荐先做的那一步；[destructive] 用错误色标出删除、移除这类动作；
 * [loading] 时行尾转圈并暂停点按。
 * 所在卡片的其他行没有行首图标时 [icon] 传 null，保持同一张卡片里左缘对齐。
 */
@Composable
fun MapleActionRow(
    text: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    primary: Boolean = false,
    loading: Boolean = false,
    destructive: Boolean = false,
) {
    val accent = when {
        destructive -> MiuixTheme.colorScheme.error
        primary -> MiuixTheme.colorScheme.primary
        else -> Color.Unspecified
    }
    BasicComponent(
        modifier = modifier,
        title = text,
        titleColor = if (accent != Color.Unspecified) BasicComponentDefaults.titleColor(color = accent) else BasicComponentDefaults.titleColor(),
        summary = summary,
        startAction = icon?.let {
            {
                SettingsIcon(icon = it, enabled = enabled && !loading, tint = accent)
            }
        },
        endActions = {
            MapleExpand(visible = loading) {
                InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurfaceVariantSummary, size = 18.dp)
            }
        },
        onClick = rememberHapticClick(onClick),
        enabled = enabled && !loading,
    )
}

/**
 * 列表行尾的图标动作（编辑、移除、复制…）。一行里已有开关或状态时用它代替文字小按钮，
 * 不再把标题和摘要挤成好几行；[contentDescription] 必填，读屏与长按提示都靠它。
 */
@Composable
fun MapleRowIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
) {
    IconButton(
        onClick = rememberHapticClick(onClick),
        modifier = modifier,
        enabled = enabled,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(MapleDimens.ButtonIconSize),
            tint = when {
                !enabled -> MiuixTheme.colorScheme.disabledOnSecondaryVariant
                tint != Color.Unspecified -> tint
                else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
            },
        )
    }
}

/** 整行主按钮：主色填充，带触感；[loading] 时显示转圈并禁止重复点击。 */
@Composable
fun MaplePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        TextButton(
            text = if (loading) "" else text,
            onClick = rememberHapticClick(onClick),
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled && !loading,
            cornerRadius = MapleDimens.ButtonCorner,
            minHeight = MapleDimens.ButtonHeight,
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
        if (loading) {
            InfiniteProgressIndicator(
                color = MiuixTheme.colorScheme.disabledOnPrimaryButton,
                size = 20.dp,
            )
        }
    }
}

/** 整行次按钮：与主按钮同高同圆角，中性底色。 */
@Composable
fun MapleSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    Button(
        onClick = rememberHapticClick(onClick),
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        cornerRadius = MapleDimens.ButtonCorner,
        minHeight = MapleDimens.ButtonHeight,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(MapleDimens.ButtonIconSize),
            )
            Spacer(Modifier.width(MapleDimens.IconEndPadding))
        }
        Text(text = text, style = MiuixTheme.textStyles.button)
    }
}

/** 行尾小按钮（安装 / 重试 / 日志 / 复制）；[primary] 用主色强调当前可执行的动作。 */
@Composable
fun MapleInlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    TextButton(
        text = text,
        onClick = rememberHapticClick(onClick),
        modifier = modifier,
        enabled = enabled,
        minWidth = 0.dp,
        minHeight = MapleDimens.InlineButtonHeight,
        insideMargin = MapleDimens.InlineButtonPadding,
        colors = if (primary) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
    )
}

/**
 * 离散档位拉条：每一档等距、松手吸附，跨档时由 MIUIX `Slider` 给出步进触感。
 * 用于思考强度这类“有序的少量选项”。[labels] 至少两项才可拖动。
 *
 * 拖动中只更新本地位置，落到新档位才回调 [onSelectedIndexChange]，
 * 因此持久化写入每跨一档一次，而不是每一帧。
 */
@Composable
fun SteppedSliderPreference(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val lastIndex = (labels.size - 1).coerceAtLeast(1)
    val safeIndex = selectedIndex.coerceIn(0, lastIndex)
    val usable = enabled && labels.size > 1
    var dragValue by remember { mutableFloatStateOf(safeIndex.toFloat()) }
    var dragging by remember { androidx.compose.runtime.mutableStateOf(false) }
    val currentOnChange by rememberUpdatedState(onSelectedIndexChange)
    val shownValue = if (dragging) dragValue else safeIndex.toFloat()
    val shownIndex = shownValue.roundToInt().coerceIn(0, lastIndex)

    SliderPreference(
        value = shownValue,
        onValueChange = { raw ->
            dragging = true
            dragValue = raw
            val index = raw.roundToInt().coerceIn(0, lastIndex)
            if (index != safeIndex) currentOnChange(index)
        },
        modifier = modifier,
        title = title,
        summary = summary,
        startAction = icon?.let { { SettingsIcon(icon = it, enabled = usable) } },
        valueText = labels.getOrNull(shownIndex),
        enabled = usable,
        valueRange = 0f..lastIndex.toFloat(),
        steps = (lastIndex - 1).coerceAtLeast(0),
        onValueChangeFinished = { dragging = false },
        hapticEffect = SliderDefaults.SliderHapticEffect.Step,
        showKeyPoints = true,
        keyPoints = List(lastIndex + 1) { it.toFloat() },
    )
}

/** 页面或卡片内的加载态：转圈 + 一句正在做什么。 */
@Composable
fun MapleLoadingState(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.CardContentPadding, vertical = 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InfiniteProgressIndicator(
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            size = 18.dp,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/**
 * 页面或卡片内的错误态：写明失败原因，并给出可执行的动作（默认“重试”）。
 * [message] 直接展示真实错误，不做二次包装。
 */
@Composable
fun MapleErrorState(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.CardContentPadding, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = colors.error,
        )
        if (title != null) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            text = message,
            style = MiuixTheme.textStyles.body2,
            color = colors.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        if (onAction != null) {
            Spacer(Modifier.height(6.dp))
            MapleInlineButton(
                text = actionText ?: stringResource(R.string.maple_action_retry),
                onClick = onAction,
                primary = true,
            )
        }
    }
}

/** 卡片内的行内错误条：用于表单提交失败等需要留在原位的错误。 */
@Composable
fun MapleInlineError(
    message: String?,
    modifier: Modifier = Modifier,
) {
    MapleExpand(visible = !message.isNullOrBlank(), modifier = modifier) {
        Text(
            text = message.orEmpty(),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.error,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MapleDimens.CardContentPadding, vertical = 8.dp),
        )
    }
}
