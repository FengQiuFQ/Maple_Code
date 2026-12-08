package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private data class InstalledApp(val packageName: String, val label: String)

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
    val approval by ApprovalSettingsStore.settings.collectAsStateWithLifecycle()
    val apps by produceState<List<InstalledApp>?>(null) { value = withContext(Dispatchers.IO) { launcherApps(context) } }
    var picker by remember { mutableStateOf<PickerMode?>(null) }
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
        // 显示所有规则不是“正常”的已安装应用：默认名单里的与用户改过的。
        val ruled = installed.filter { ApprovalPolicy.effectiveRule(it.packageName, approval) != AppRule.NORMAL || it.packageName in approval.appRules }
        settingsGroup(key = "rules_list", titleRes = R.string.maple_phone_ui_group_rules) {
            if (ruled.isEmpty()) {
                ListEmptyState(title = stringResource(R.string.maple_phone_ui_rules_empty))
            }
            ruled.forEach { app ->
                GlassDropdownPreference(
                    title = app.label,
                    summary = app.packageName,
                    items = ruleLabels,
                    selectedIndex = ApprovalPolicy.effectiveRule(app.packageName, approval).ordinal,
                    onSelectedIndexChange = { index -> ApprovalSettingsStore.setAppRule(context, app.packageName, AppRule.entries[index]) },
                    backdrop = backdrop,
                )
            }
            BasicComponent(
                title = stringResource(R.string.maple_phone_ui_rules_add),
                startAction = { SettingsIcon(Icons.Rounded.Add) },
                onClick = { picker = PickerMode.RULE },
            )
        }
        settingsGroup(key = "always_allow", titleRes = R.string.maple_phone_ui_group_always_allow) {
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_always_allow),
                summary = stringResource(R.string.maple_phone_ui_always_allow_summary),
                checked = approval.alwaysAllowEnabled,
                onCheckedChange = { ApprovalSettingsStore.setAlwaysAllowEnabled(context, it) },
            )
            MapleExpand(visible = approval.alwaysAllowEnabled) {
                Column {
                    approval.alwaysAllow.sorted().forEach { pkg ->
                        BasicComponent(
                            title = PhoneApps.label(context, pkg),
                            summary = pkg,
                            endActions = {
                                MapleInlineButton(
                                    text = stringResource(R.string.maple_phone_ui_remove),
                                    onClick = { ApprovalSettingsStore.removeAlwaysAllow(context, pkg) },
                                )
                            },
                        )
                    }
                    BasicComponent(
                        title = stringResource(R.string.maple_phone_ui_always_allow_add),
                        startAction = { SettingsIcon(Icons.Rounded.Add) },
                        onClick = { picker = PickerMode.ALLOW },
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
    ) { _ ->
        LazyColumn(modifier = Modifier.heightIn(max = 520.dp)) {
            items(apps.orEmpty(), key = { it.packageName }) { app ->
                if (picker == PickerMode.ALLOW) {
                    BasicComponent(
                        title = app.label,
                        summary = app.packageName,
                        onClick = {
                            ApprovalSettingsStore.addAlwaysAllow(context, app.packageName)
                            picker = null
                        },
                    )
                } else {
                    GlassDropdownPreference(
                        title = app.label,
                        summary = app.packageName,
                        items = ruleLabels,
                        selectedIndex = ApprovalPolicy.effectiveRule(app.packageName, approval).ordinal,
                        onSelectedIndexChange = { index -> ApprovalSettingsStore.setAppRule(context, app.packageName, AppRule.entries[index]) },
                        backdrop = backdrop,
                    )
                }
            }
        }
    }
}

private enum class PickerMode { RULE, ALLOW }

// ───────────────────────── 连接方式 ─────────────────────────

@Composable
internal fun PhoneConnectionPage(context: Context, onBack: () -> Unit) {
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
        AccessibilityAutoRestore.sync(context)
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
                    when (state.shizuku) {
                        ShizukuStatus.NOT_INSTALLED -> MapleInlineButton(
                            text = stringResource(R.string.maple_phone_ui_shizuku_get),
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
                        ShizukuStatus.NOT_RUNNING -> MapleInlineButton(
                            text = stringResource(R.string.maple_phone_ui_shizuku_open),
                            primary = true,
                            onClick = {
                                val intent = context.packageManager.getLaunchIntentForPackage(ShizukuPrivilegedBackend.SHIZUKU_PACKAGE)
                                if (intent != null) context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                else PrivilegedConnections.reportError("Shizuku")
                            },
                        )
                        ShizukuStatus.PERMISSION_NEEDED, ShizukuStatus.PERMISSION_DENIED -> MapleInlineButton(
                            text = stringResource(R.string.maple_phone_ui_shizuku_grant),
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
                        ShizukuStatus.READY -> StatusText(text = stringResource(R.string.maple_phone_ui_connected), tone = tone)
                    }
                },
            )
            MapleInlineButton(text = stringResource(R.string.maple_phone_ui_refresh), onClick = { refresh() })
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
                onCheckedChange = { on -> PhoneControlSettingsStore.update(context) { it.copy(androidShellEnabled = on) } },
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
                        PhoneControlSettingsStore.update(context) { it.copy(autoRestoreAccessibility = false) }
                        AccessibilityAutoRestore.sync(context)
                    } else {
                        restoreBusy = true
                        scope.launch {
                            val error = if (AccessibilityAutoRestore.hasPermission(context)) null
                            else withContext(Dispatchers.IO) { AccessibilityAutoRestore.grant(context) }
                            if (error == null) PhoneControlSettingsStore.update(context) { it.copy(autoRestoreAccessibility = true) }
                            else PrivilegedConnections.reportError(error)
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
