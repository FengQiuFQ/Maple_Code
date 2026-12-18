package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.ui.components.MapleIcons
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.PhoneScreenMode
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 附加到消息里的一个已安装应用。 */
internal data class AttachedApp(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
)

/**
 * 应用附件写在请求尾部的块里，模型直接读到名称、包名与版本；界面解析回来显示成卡片。
 * “+”菜单里选了“手机操控”时，尾部再接一段 `<phone_control>` 说明，要求本轮在手机屏幕上实际操作；
 * 界面解析回来显示成“手机操控”标记，不显示说明原文。
 *
 * ```
 * <attached_app>
 * name: 微信
 * package: com.tencent.mm
 * version: 8.0.50 (2580)
 * </attached_app>
 *
 * <phone_control>
 * ……
 * </phone_control>
 * ```
 */
internal object AppContextPromptCodec {
    private const val OPEN = "<attached_app>"
    private const val CLOSE = "</attached_app>"
    private const val PHONE_OPEN = "<phone_control>"
    private const val PHONE_CLOSE = "</phone_control>"

    /** 模型读到的手机操控说明；界面不显示这段原文。 */
    private const val PHONE_INSTRUCTION =
        "用户在输入栏选择了“手机操控”：这一轮请在手机屏幕上实际操作来完成任务。" +
            "先调用 observe_screen 观察当前屏幕，再用 launch_app、tap_element、input_text、scroll 等屏幕工具逐步完成；" +
            "屏幕工具返回未开启无障碍或手机操控已关闭时，如实告诉用户需要在哪里开启，不要改用其他方式假装完成。"

    data class Parsed(
        val request: String,
        val apps: List<AttachedApp>,
        val phoneControl: Boolean = false,
        val screenMode: PhoneScreenMode = PhoneScreenMode.AUTO,
    )

    fun appendForSubmission(context: Context, request: String, apps: List<AttachedApp>, phoneControl: Boolean, screenMode: PhoneScreenMode = PhoneScreenMode.AUTO): String =
        append(request, apps, phoneControl && PhoneControlSettingsStore.current(context).enabled, screenMode)

    fun append(request: String, apps: List<AttachedApp>, phoneControl: Boolean = false, screenMode: PhoneScreenMode = PhoneScreenMode.AUTO): String {
        if (apps.isEmpty() && !phoneControl) return request
        return buildString {
            append(request.trimEnd())
            apps.forEach { app ->
                if (isNotEmpty()) append("\n\n")
                append(OPEN).append('\n')
                append("name: ").append(app.label.oneLine()).append('\n')
                append("package: ").append(app.packageName.oneLine()).append('\n')
                append("version: ").append(app.versionName.oneLine().ifBlank { "-" })
                append(" (").append(app.versionCode).append(")\n")
                append(CLOSE)
            }
            if (phoneControl) {
                if (isNotEmpty()) append("\n\n")
                append(PHONE_OPEN).append('\n')
                append("screen: ").append(screenMode.wire).append('\n')
                if (screenMode == PhoneScreenMode.VIRTUAL) {
                    append("Use the background virtual screen for this turn. First search_apps or launch_app(display=virtual), then observe_screen. ")
                    append("Do not switch to the phone screen on failure. Use present_to_user only for an explicit handoff.\n")
                } else if (screenMode == PhoneScreenMode.MAIN) {
                    append("Use the physical phone screen for this turn; launch_app(display=main).\n")
                }
                if (screenMode != PhoneScreenMode.VIRTUAL) append(PHONE_INSTRUCTION)
                append('\n').append(PHONE_CLOSE)
            }
        }
    }

    fun parse(text: String): Parsed {
        var remaining = text
        val apps = ArrayList<AttachedApp>()
        var phoneControl = false
        while (true) {
            val trimmed = remaining.trimEnd()
            if (trimmed.endsWith(PHONE_CLOSE)) {
                val phoneStart = trimmed.lastIndexOf(PHONE_OPEN)
                if (phoneStart < 0) break
                phoneControl = true
                remaining = trimmed.substring(0, phoneStart).trimEnd()
                continue
            }
            if (!trimmed.endsWith(CLOSE)) break
            val start = trimmed.lastIndexOf(OPEN)
            if (start < 0) break
            val body = trimmed.substring(start + OPEN.length, trimmed.length - CLOSE.length)
            val fields = body.lineSequence().mapNotNull { line ->
                val separator = line.indexOf(": ")
                if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 2)
            }.toMap()
            val packageName = fields["package"].orEmpty()
            if (packageName.isBlank()) break
            val version = fields["version"].orEmpty()
            val code = Regex("\\((\\d+)\\)\\s*$").find(version)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            apps += AttachedApp(
                label = fields["name"].orEmpty().ifBlank { packageName },
                packageName = packageName,
                versionName = version.replace(Regex("\\s*\\(\\d+\\)\\s*$"), "").takeUnless { it == "-" }.orEmpty(),
                versionCode = code,
            )
            remaining = trimmed.substring(0, start).trimEnd()
        }
        return Parsed(remaining, apps.asReversed().toList(), phoneControl, PhoneScreenMode.fromPrompt(text) ?: PhoneScreenMode.AUTO)
    }

    private fun String.oneLine(): String = replace('\n', ' ').replace('\r', ' ').trim()
}

internal data class InstalledAppEntry(
    val app: AttachedApp,
    val isSystem: Boolean,
)

internal object InstalledAppLoader {
    /** 读取全部已安装应用（应用已声明 QUERY_ALL_PACKAGES）；用户安装的排在前面。 */
    suspend fun load(context: Context): List<InstalledAppEntry> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            .mapNotNull { info ->
                val appInfo = info.applicationInfo ?: return@mapNotNull null
                InstalledAppEntry(
                    app = AttachedApp(
                        label = pm.getApplicationLabel(appInfo).toString(),
                        packageName = info.packageName,
                        versionName = info.versionName.orEmpty(),
                        versionCode = info.longVersionCode,
                    ),
                    isSystem = appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                        appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0,
                )
            }
            .sortedWith(compareBy<InstalledAppEntry> { it.isSystem }.thenBy { it.app.label.lowercase() })
    }
}

@Composable
internal fun InstalledAppIcon(packageName: String, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val sizePx = with(density) { size.roundToPx() }.coerceAtLeast(1)
    val bitmap by produceState<ImageBitmap?>(initialValue = null, packageName, sizePx) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(packageName).toBitmap(sizePx, sizePx).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size / 4))
            .squircleBackground(MiuixTheme.colorScheme.surfaceContainerHigh, size / 4),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(bitmap = loaded, contentDescription = null, modifier = Modifier.size(size))
        } else {
            Icon(
                imageVector = MapleIcons.GridView,
                contentDescription = null,
                modifier = Modifier.size(size * 0.6f),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

private sealed interface AppListState {
    data object Loading : AppListState
    data class Loaded(val apps: List<InstalledAppEntry>) : AppListState
    data class Failed(val reason: String) : AppListState
}

/** 选择一个已安装应用作为消息附件。 */
@Composable
internal fun AppPickerSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onPick: (AttachedApp) -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberMapleHaptics()
    var query by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val listState by produceState<AppListState>(AppListState.Loading, show, attempt) {
        if (!show) return@produceState
        value = AppListState.Loading
        value = try {
            AppListState.Loaded(InstalledAppLoader.load(context))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppListState.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(R.string.data_app_picker_title),
        onDismissRequest = onDismiss,
        onDismissFinished = { query = "" },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = innerPadding.calculateTopPadding(), bottom = 16.dp),
        ) {
            InputField(
                query = query,
                onQueryChange = { query = it },
                onSearch = {},
                expanded = false,
                onExpandedChange = {},
                label = stringResource(R.string.data_app_picker_search),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal, vertical = 8.dp),
            )
            when (val current = listState) {
                AppListState.Loading -> MapleLoadingState(text = stringResource(R.string.data_app_picker_loading))
                is AppListState.Failed -> MapleErrorState(
                    message = current.reason,
                    title = stringResource(R.string.data_app_picker_failed),
                    actionText = stringResource(R.string.maple_action_retry),
                    onAction = { attempt += 1 },
                )
                is AppListState.Loaded -> {
                    val needle = query.trim()
                    val filtered = remember(current.apps, needle) {
                        if (needle.isEmpty()) current.apps else current.apps.filter {
                            it.app.label.contains(needle, ignoreCase = true) ||
                                it.app.packageName.contains(needle, ignoreCase = true)
                        }
                    }
                    if (filtered.isEmpty()) {
                        ListEmptyState(
                            title = stringResource(
                                if (current.apps.isEmpty()) R.string.data_app_picker_empty else R.string.data_app_picker_no_match,
                            ),
                        )
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                            items(filtered, key = { it.app.packageName }) { entry ->
                                BasicComponent(
                                    modifier = mapleAnimateItem(),
                                    title = entry.app.label,
                                    summary = listOf(
                                        entry.app.packageName,
                                        entry.app.versionName.ifBlank { entry.app.versionCode.toString() },
                                    ).joinToString(" · "),
                                    startAction = { InstalledAppIcon(entry.app.packageName, MapleDimens.IconSize + 12.dp) },
                                    onClick = {
                                        haptics.click()
                                        onPick(entry.app)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppChip(app: AttachedApp, onRemove: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .widthIn(max = 240.dp)
            .squircleBackground(MiuixTheme.colorScheme.surfaceContainerHigh, 12.dp)
            .padding(start = 8.dp, end = if (onRemove != null) 2.dp else 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        InstalledAppIcon(app.packageName, 24.dp)
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = app.label,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOf(app.packageName, app.versionName).filter(String::isNotBlank).joinToString(" · "),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove, minWidth = 28.dp, minHeight = 28.dp) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.data_app_remove, app.label),
                    modifier = Modifier.size(16.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

/** 输入框上方待发送的应用。 */
@Composable
internal fun PendingAppStrip(
    apps: List<AttachedApp>,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(apps, key = { it.packageName }) { app ->
            AppChip(
                app = app,
                onRemove = {
                    haptics.click()
                    onRemove(app.packageName)
                },
                modifier = mapleAnimateItem(),
            )
        }
    }
}

/** 已发送消息里的应用卡片。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AttachedAppFlow(apps: List<AttachedApp>, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        apps.forEach { app -> AppChip(app = app, onRemove = null) }
    }
}
