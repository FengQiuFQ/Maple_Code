package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.AppRule
import io.github.mangi.eta.agent.approval.ApprovalPolicy
import io.github.mangi.eta.agent.approval.ApprovalSettingsStore
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.privileged.PrivilegedConnections
import io.github.mangi.eta.agent.device.privileged.PrivilegedKind
import io.github.mangi.eta.agent.device.privileged.ShizukuPrivilegedBackend
import io.github.mangi.eta.agent.device.privileged.ShizukuStatus
import io.github.mangi.eta.agent.phone.AccessibilityAutoRestore
import io.github.mangi.eta.agent.phone.PhoneApps
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.tool.device.AndroidShellTool
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private data class InstalledApp(val packageName: String, val label: String)

@Volatile
private var cachedLauncherApps: List<InstalledApp>? = null

private fun launcherApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
        .sortedBy { it.label.lowercase() }
}

// ───────────────────────── 应用规则与始终允许 ─────────────────────────

@Composable
internal fun PhoneAppRulesPage(context: Context, onBack: () -> Unit) {
    val writer = rememberPhoneSettingsWriter(context)
    val approval by ApprovalSettingsStore.settings.collectAsStateWithLifecycle()
    val apps by produceState(cachedLauncherApps, context.applicationContext) {
        val current = withContext(Dispatchers.IO) { launcherApps(context) }
        cachedLauncherApps = current
        value = current
    }
    val allowedApps by produceState<List<InstalledApp>>(emptyList(), context, approval.alwaysAllow, apps) {
        value = withContext(Dispatchers.IO) {
            val labels = apps.orEmpty().associate { it.packageName to it.label }
            approval.alwaysAllow.sorted().map { pkg ->
                InstalledApp(pkg, labels[pkg] ?: PhoneApps.label(context, pkg))
            }
        }
    }
    var picker by remember { mutableStateOf<PickerMode?>(null) }
    var pageQuery by rememberSaveable { mutableStateOf("") }
    var pickerQuery by remember { mutableStateOf("") }
    val ruleLabels = listOf(
        stringResource(R.string.maple_phone_ui_rule_dont_touch),
        stringResource(R.string.maple_phone_ui_rule_every_step),
        stringResource(R.string.maple_phone_ui_rule_normal),
    )
    val backdrop = currentGlassOverlayBackdrop()

    ScaffoldPage(title = stringResource(R.string.maple_phone_ui_app_rules), onBack = onBack) {
        val installed = apps
        if (installed == null) {
            item(key = "rules_loading") { MapleLoadingState(text = stringResource(R.string.maple_phone_ui_apps_loading)) }
            return@ScaffoldPage
        }
        item(key = "rules_search") {
            AppSearchField(
                query = pageQuery,
                onQueryChange = { pageQuery = it },
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal).padding(bottom = 4.dp),
            )
        }
        // 显示所有规则不是“正常”的已安装应用：默认名单里的与用户改过的；搜索同时匹配名称与包名。
        val ruled = installed
            .filter { ApprovalPolicy.effectiveRule(it.packageName, approval) != AppRule.NORMAL || it.packageName in approval.appRules }
            .filter { it.matches(pageQuery) }
        settingsGroup(key = "rules_list", titleRes = R.string.maple_phone_ui_group_rules) {
            if (ruled.isEmpty()) {
                ListEmptyState(
                    title = stringResource(
                        if (pageQuery.isBlank()) R.string.maple_phone_ui_rules_empty else R.string.data_app_picker_no_match,
                    ),
                )
            }
            ruled.forEach { app ->
                GlassDropdownPreference(
                    title = app.label,
                    summary = app.packageName,
                    items = ruleLabels,
                    selectedIndex = ApprovalPolicy.effectiveRule(app.packageName, approval).ordinal,
                    onSelectedIndexChange = { index -> writer.submit({ ApprovalSettingsStore.setAppRule(context, app.packageName, AppRule.entries[index]) }) },
                    backdrop = backdrop,
                )
            }
            BasicComponent(
                title = stringResource(R.string.maple_phone_ui_rules_add),
                startAction = { SettingsIcon(Icons.Rounded.Add) },
                onClick = {
                    pickerQuery = pageQuery
                    picker = PickerMode.RULE
                },
            )
        }
        settingsGroup(key = "always_allow", titleRes = R.string.maple_phone_ui_group_always_allow) {
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_always_allow),
                summary = stringResource(R.string.maple_phone_ui_always_allow_summary),
                checked = approval.alwaysAllowEnabled,
                onCheckedChange = { on -> writer.submit({ ApprovalSettingsStore.setAlwaysAllowEnabled(context, on) }) },
            )
            MapleExpand(visible = approval.alwaysAllowEnabled) {
                Column {
                    allowedApps.filter { it.matches(pageQuery) }
                        .forEach { app ->
                            BasicComponent(
                                title = app.label,
                                summary = app.packageName,
                                endActions = {
                                    MapleInlineButton(
                                        text = stringResource(R.string.maple_phone_ui_remove),
                                        onClick = { writer.submit({ ApprovalSettingsStore.removeAlwaysAllow(context, app.packageName) }) },
                                    )
                                },
                            )
                        }
                    BasicComponent(
                        title = stringResource(R.string.maple_phone_ui_always_allow_add),
                        startAction = { SettingsIcon(Icons.Rounded.Add) },
                        onClick = {
                            pickerQuery = pageQuery
                            picker = PickerMode.ALLOW
                        },
                    )
                }
            }
        }
    }

    GlassBottomSheet(
        show = picker != null,
        backdrop = backdrop,
        title = stringResource(
            if (picker == PickerMode.ALLOW) R.string.maple_phone_ui_always_allow_add else R.string.maple_phone_ui_rules_add,
        ),
        onDismissRequest = { picker = null },
        onDismissFinished = { pickerQuery = "" },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { innerPadding ->
        // 面板标题浮在内容之上；内容必须让出 innerPadding，否则第一行会被标题压住。
        val filtered = remember(apps, pickerQuery) { apps.orEmpty().filter { it.matches(pickerQuery) } }
        Column(modifier = Modifier.fillMaxWidth().padding(top = innerPadding.calculateTopPadding())) {
            AppSearchField(
                query = pickerQuery,
                onQueryChange = { pickerQuery = it },
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal, vertical = 8.dp),
            )
            if (filtered.isEmpty()) {
                ListEmptyState(title = stringResource(R.string.data_app_picker_no_match))
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                contentPadding = PaddingValues(bottom = innerPadding.calculateBottomPadding() + 16.dp),
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    if (picker == PickerMode.ALLOW) {
                        BasicComponent(
                            modifier = mapleAnimateItem(),
                            title = app.label,
                            summary = app.packageName,
                            onClick = {
                                writer.submit({ ApprovalSettingsStore.addAlwaysAllow(context, app.packageName) })
                                picker = null
                            },
                        )
                    } else {
                        GlassDropdownPreference(
                            modifier = mapleAnimateItem(),
                            title = app.label,
                            summary = app.packageName,
                            items = ruleLabels,
                            selectedIndex = ApprovalPolicy.effectiveRule(app.packageName, approval).ordinal,
                            onSelectedIndexChange = { index -> writer.submit({ ApprovalSettingsStore.setAppRule(context, app.packageName, AppRule.entries[index]) }) },
                            backdrop = backdrop,
                        )
                    }
                }
            }
        }
    }
}

private fun InstalledApp.matches(query: String): Boolean {
    val needle = query.trim()
    return needle.isEmpty() || label.contains(needle, ignoreCase = true) || packageName.contains(needle, ignoreCase = true)
}

/** 与应用附件选择器同一个 MIUIX 搜索框：名称、包名都能搜。 */
@Composable
private fun AppSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    InputField(
        query = query,
        onQueryChange = onQueryChange,
        onSearch = {},
        expanded = false,
        onExpandedChange = {},
        label = stringResource(R.string.data_app_picker_search),
        modifier = modifier.fillMaxWidth(),
    )
}

private enum class PickerMode { RULE, ALLOW }

// ───────────────────────── 连接方式 ─────────────────────────

@Composable
internal fun PhoneConnectionPage(context: Context, onBack: () -> Unit) {
    val writer = rememberPhoneSettingsWriter(context)
    val state by PrivilegedConnections.state.collectAsStateWithLifecycle()
    val settings by PhoneControlSettingsStore.settings.collectAsStateWithLifecycle()
    val restore by AccessibilityAutoRestore.state.collectAsStateWithLifecycle()
    val root by RootAccess.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val backdrop = currentGlassOverlayBackdrop()
    var restoreBusy by remember { mutableStateOf(false) }

    fun refresh() = scope.launch {
        withContext(Dispatchers.IO) {
            PrivilegedConnections.init(context)
            PrivilegedConnections.refresh()
        }
    }
    LaunchedEffect(Unit) {
        refresh()
    }
    // 配置先后台初始化；观察器仍由主线程持有，在进入动画结束后恢复监听。
    LifecycleResumeEffect(context) {
        val sync = scope.launch {
            withContext(Dispatchers.IO) { PhoneControlSettingsStore.init(context) }
            AccessibilityAutoRestore.sync(context)
        }
        onPauseOrDispose { sync.cancel() }
    }

    ScaffoldPage(title = stringResource(R.string.maple_phone_ui_connection), onBack = onBack) {
        item(key = "connection_note") { PhoneSectionNote(stringResource(R.string.maple_phone_ui_connection_intro)) }
        settingsGroup(key = "connection_shizuku", titleRes = R.string.maple_phone_conn_shizuku) {
            val (summary, tone) = when (state.shizuku) {
                ShizukuStatus.NOT_INSTALLED -> stringResource(R.string.maple_phone_ui_shizuku_not_installed) to MapleTone.Neutral
                ShizukuStatus.NOT_RUNNING -> stringResource(R.string.maple_phone_ui_shizuku_not_running) to MapleTone.Warning
                ShizukuStatus.PERMISSION_NEEDED -> stringResource(R.string.maple_phone_ui_shizuku_permission) to MapleTone.Warning
                ShizukuStatus.PERMISSION_DENIED -> stringResource(R.string.maple_phone_ui_shizuku_denied) to MapleTone.Danger
                ShizukuStatus.READY -> stringResource(R.string.maple_phone_ui_shizuku_ready) to MapleTone.Positive
            }
            BasicComponent(
                title = stringResource(R.string.maple_phone_ui_shizuku_status),
                summary = summary,
                startAction = { SettingsIcon(Icons.Rounded.Usb) },
                endActions = {
                    StatusText(
                        text = stringResource(
                            when (state.shizuku) {
                                ShizukuStatus.READY -> R.string.maple_phone_ui_connected
                                else -> R.string.maple_phone_ui_not_connected
                            },
                        ),
                        tone = tone,
                    )
                },
            )
            // 下一步动作单独成行（获取 / 打开 / 授权），与 Root 页同样的排版；已连接时只留“重新检查”。
            when (state.shizuku) {
                ShizukuStatus.NOT_INSTALLED -> MapleActionRow(
                    text = stringResource(R.string.maple_phone_ui_shizuku_get),
                    icon = Icons.Rounded.Download,
                    primary = true,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${ShizukuPrivilegedBackend.SHIZUKU_PACKAGE}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { PrivilegedConnections.reportError(it.message) }
                    },
                )
                ShizukuStatus.NOT_RUNNING -> MapleActionRow(
                    text = stringResource(R.string.maple_phone_ui_shizuku_open),
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    primary = true,
                    onClick = {
                        val intent = context.packageManager.getLaunchIntentForPackage(ShizukuPrivilegedBackend.SHIZUKU_PACKAGE)
                        if (intent != null) context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        else PrivilegedConnections.reportError("Shizuku")
                    },
                )
                ShizukuStatus.PERMISSION_NEEDED, ShizukuStatus.PERMISSION_DENIED -> MapleActionRow(
                    text = stringResource(R.string.maple_phone_ui_shizuku_grant),
                    icon = Icons.Rounded.Key,
                    primary = true,
                    onClick = {
                        PrivilegedConnections.shizuku(context).requestPermission { granted ->
                            PrivilegedConnections.reportError(
                                if (granted) null else context.getString(R.string.maple_phone_ui_shizuku_denied),
                            )
                            refresh()
                        }
                    },
                )
                ShizukuStatus.READY -> Unit
            }
            // 重新检查是一行动作，与其他设置行同样的图标与点按区，不再贴着卡片边缘悬空。
            MapleActionRow(
                text = stringResource(R.string.maple_phone_ui_refresh),
                icon = Icons.Rounded.Refresh,
                onClick = { refresh() },
            )
        }
        settingsGroup(key = "connection_root", titleRes = R.string.maple_phone_conn_root) {
            BasicComponent(
                title = stringResource(R.string.maple_phone_conn_root),
                summary = stringResource(
                    if (root.isGranted) R.string.maple_phone_ui_root_granted else R.string.maple_phone_ui_root_missing,
                ),
                startAction = { SettingsIcon(Icons.Rounded.AdminPanelSettings) },
                endActions = {
                    StatusText(
                        text = stringResource(if (root.isGranted) R.string.maple_phone_ui_connected else R.string.maple_phone_ui_not_connected),
                        tone = if (root.isGranted) MapleTone.Positive else MapleTone.Neutral,
                    )
                },
            )
        }
        settingsGroup(key = "connection_use", titleRes = R.string.maple_phone_ui_group_connection_use) {
            val kinds = listOf(null, PrivilegedKind.SHIZUKU, PrivilegedKind.ROOT)
            GlassDropdownPreference(
                title = stringResource(R.string.maple_phone_ui_connection_prefer),
                items = listOf(
                    stringResource(R.string.maple_phone_ui_connection_auto),
                    stringResource(R.string.maple_phone_conn_shizuku),
                    stringResource(R.string.maple_phone_conn_root),
                ),
                selectedIndex = kinds.indexOf(state.selected).coerceAtLeast(0),
                onSelectedIndexChange = { index -> scope.launch(Dispatchers.IO) { PrivilegedConnections.select(context, kinds[index]) } },
                backdrop = backdrop,
            )
            BasicComponent(
                title = stringResource(R.string.maple_phone_ui_connection_identity),
                summary = state.active?.let { AndroidShellTool.identityLabel(it) }
                    ?: stringResource(R.string.maple_phone_ui_connection_none),
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_android_shell),
                summary = stringResource(R.string.maple_phone_ui_android_shell_summary),
                checked = settings.androidShellEnabled,
                onCheckedChange = { on -> writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(androidShellEnabled = on) } }) },
                startAction = { SettingsIcon(Icons.Rounded.Terminal) },
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_auto_restore),
                summary = stringResource(
                    if (restore.granted) R.string.maple_phone_ui_auto_restore_summary else R.string.maple_phone_ui_auto_restore_needs_grant,
                ),
                checked = settings.autoRestoreAccessibility,
                enabled = !restoreBusy && (restore.granted || state.active != null),
                onCheckedChange = { on ->
                    if (!on) {
                        writer.submit(
                            write = { PhoneControlSettingsStore.update(context) { it.copy(autoRestoreAccessibility = false) } },
                            afterWrite = { AccessibilityAutoRestore.sync(context) },
                        )
                    } else {
                        restoreBusy = true
                        scope.launch {
                            val error = withContext(Dispatchers.IO) {
                                val result = if (AccessibilityAutoRestore.hasPermission(context)) null
                                else AccessibilityAutoRestore.grant(context)
                                if (result == null) PhoneControlSettingsStore.update(context) { it.copy(autoRestoreAccessibility = true) }
                                result
                            }
                            if (error != null) PrivilegedConnections.reportError(error)
                            AccessibilityAutoRestore.sync(context)
                            restoreBusy = false
                        }
                    }
                },
            )
        }
        item(key = "connection_error") {
            val error = state.lastError ?: restore.lastError
            MapleExpand(visible = !error.isNullOrBlank()) {
                MapleInlineError(message = error.orEmpty())
            }
        }
    }
}
