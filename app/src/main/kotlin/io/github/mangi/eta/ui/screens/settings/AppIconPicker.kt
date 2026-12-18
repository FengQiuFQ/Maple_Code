package io.github.mangi.eta.ui.screens.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.app.AppIconSwitch
import io.github.mangi.eta.ui.app.MapleAppIcon
import io.github.mangi.eta.ui.app.MapleAppIcons
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 应用图标选择：按可用宽度排成网格（手机上一行四个），所有选项一屏可见，不横向滚动，
 * 也就不会和页面的侧滑返回抢手势。选中项外圈描主色；标签单行居中，放不下时省略。
 */
@Composable
internal fun AppIconPicker(
    selected: MapleAppIcon,
    onSelect: (MapleAppIcon) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.GroupSpacing),
    ) {
        val icons = MapleAppIcon.entries
        val maxColumns = (maxWidth / AppIconCellMinWidth).toInt().coerceIn(AppIconMinColumns, icons.size)
        // 优先取能整除的列数（八个图标：手机 4 列两行，宽屏 8 列一行），末行不留孤零零的一个。
        val columns = (maxColumns downTo AppIconMinColumns).firstOrNull { icons.size % it == 0 } ?: maxColumns
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(AppIconRowSpacing),
        ) {
            icons.chunked(columns).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    row.forEach { icon ->
                        AppIconCell(
                            icon = icon,
                            selected = icon == selected,
                            onClick = { onSelect(icon) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // 末行不满时用空格位补齐，图标仍与上一行对齐。
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun AppIconCell(
    icon: MapleAppIcon,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val ringColor by animateColorAsState(
        targetValue = if (selected) MiuixTheme.colorScheme.primary else Color.Transparent,
        animationSpec = MapleMotion.standard(),
        label = "AppIconRing",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        animationSpec = MapleMotion.standard(),
        label = "AppIconLabel",
    )
    Column(
        modifier = modifier.selectable(
            selected = selected,
            interactionSource = interactionSource,
            indication = null,
            role = Role.RadioButton,
            onClick = {
                if (!selected) {
                    haptics.step()
                    onClick()
                }
            },
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(AppIconRingSize)
                .maplePressScale(interactionSource, pressedScale = AppIconPressedScale)
                .squircleBorder(width = AppIconRingWidth, color = ringColor, cornerRadius = AppIconRingCorner),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(icon.previewRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(AppIconSize)
                    .squircleClip(AppIconCorner)
                    // 白底和深底图标在同色卡片上也看得出边界。
                    .squircleBorder(
                        width = AppIconOutlineWidth,
                        color = MiuixTheme.colorScheme.outline.copy(alpha = 0.4f),
                        cornerRadius = AppIconCorner,
                    ),
            )
        }
        Spacer(modifier = Modifier.height(AppIconLabelSpacing))
        Text(
            text = stringResource(icon.labelRes),
            style = MiuixTheme.textStyles.footnote1,
            color = labelColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AppIconLabelInset),
        )
    }
}

/**
 * 外观设置的应用图标分组：先点选，再确认更换。
 */
@Composable
internal fun AppIconSettingsContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var switching by remember { mutableStateOf(false) }
    val haptics = rememberMapleHaptics()
    var current by remember { mutableStateOf(MapleAppIcons.current(context)) }
    var pickedName by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val picked = MapleAppIcon.entries.firstOrNull { it.name == pickedName } ?: current

    AppIconPicker(
        selected = picked,
        onSelect = { icon ->
            if (switching) return@AppIconPicker
            pickedName = icon.name
            error = null
        },
    )
    MapleExpand(visible = picked != current) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MapleDimens.CardContentPadding)
                .padding(bottom = MapleDimens.CardContentPadding),
        ) {
            MaplePrimaryButton(
                text = stringResource(R.string.maple_app_icon_apply, stringResource(picked.labelRes)),
                loading = switching,
                onClick = {
                    if (switching || picked == current) return@MaplePrimaryButton
                    switching = true
                    error = null
                    scope.launch {
                        when (val result = MapleAppIcons.switchTo(context, picked)) {
                            AppIconSwitch.Applied -> {
                                current = picked
                                pickedName = null
                                haptics.confirm()
                            }
                            is AppIconSwitch.Failed -> {
                                error = result.reason
                                haptics.reject()
                            }
                        }
                        switching = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    MapleInlineError(message = error?.let { stringResource(R.string.maple_app_icon_failed, it) })
}

/**
 * 新手引导完成步的应用图标分组：这里只记下选择，点「开始使用」时再更换（见 OnboardingScreen）。
 */
@Composable
internal fun OnboardingAppIconGroup(
    selected: MapleAppIcon,
    current: MapleAppIcon,
    error: String?,
    onSelect: (MapleAppIcon) -> Unit,
) {
    SmallTitle(text = stringResource(R.string.maple_app_icon_title))
    SettingsGroupCard {
        AppIconPicker(selected = selected, onSelect = onSelect)
        MapleExpand(visible = selected != current) {
            Text(
                text = stringResource(
                    R.string.maple_app_icon_onboarding_pending,
                    stringResource(selected.labelRes),
                    stringResource(R.string.maple_onboarding_start),
                ),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.CardContentPadding)
                    .padding(bottom = MapleDimens.CardContentPadding),
            )
        }
        MapleInlineError(message = error)
    }
}

/** 图标 56dp，与桌面图标同为连续曲率圆角；选中环在图标外留 2dp 空隙。 */
private val AppIconSize = 56.dp
private val AppIconCorner = 15.dp
private val AppIconOutlineWidth = 0.5.dp
private val AppIconRingWidth = 2.dp
private val AppIconRingGap = 2.dp
private val AppIconRingSize = AppIconSize + (AppIconRingWidth + AppIconRingGap) * 2
private val AppIconRingCorner = AppIconCorner + AppIconRingWidth + AppIconRingGap
private val AppIconLabelSpacing = 6.dp
private val AppIconLabelInset = 2.dp
private val AppIconRowSpacing = 14.dp

/** 每格至少 76dp：手机上排四列，标签（最长如“提示字元”“Original”）不会被挤省略。 */
private val AppIconCellMinWidth = 76.dp
private const val AppIconMinColumns = 3
private const val AppIconPressedScale = 0.94f
