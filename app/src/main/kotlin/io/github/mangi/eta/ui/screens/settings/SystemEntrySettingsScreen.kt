package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.SwipeUp
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.AssistantRoleHelper
import io.github.mangi.eta.config.PowerAssistantTarget
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference

private var cachedPowerAssistantTarget: Pair<SharedPreferences?, PowerAssistantTarget>? = null

/**
 * 系统入口：系统助手、助手悬浮窗、长按电源键、自动设为默认助手与一圈即搜。
 *
 * 电源键、默认助手与一圈即搜由 Hook 消费，经 RemotePreferences 提交到框架：从未连上过框架时
 * 这些行不出现；曾经连上但当前未就绪时保留历史值并禁止修改。
 */
@Composable
internal fun SystemEntrySettingsScreen(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val writes = remember { Mutex() }
    val enhancementHistory = remember(context.applicationContext) { EnhancementSettingsHistory(context) }
    val framework = rememberFrameworkPreferences(enhancementHistory)
    val prefs = framework.prefs
    val showFrameworkRows = prefs != null || framework.hasConnectedFramework

    var powerAssistantTarget by remember(prefs) {
        mutableStateOf(cachedPowerAssistantTarget?.takeIf { it.first === prefs }?.second)
    }
    val targetUpdates = remember(prefs) { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(prefs, enhancementHistory) {
        for (ignored in targetUpdates) {
            writes.withLock {
                val target = withContext(Dispatchers.IO) {
                    prefs?.let(Prefs::powerAssistantTarget) ?: enhancementHistory.powerTarget()
                }
                powerAssistantTarget = target
                cachedPowerAssistantTarget = prefs to target
            }
        }
    }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Prefs.Keys.POWER_KEY_ASSISTANT_TARGET || key == Prefs.Keys.POWER_KEY_TAKEOVER) {
                targetUpdates.trySend(Unit)
            }
        }
        prefs?.registerOnSharedPreferenceChangeListener(listener)
        targetUpdates.trySend(Unit)
        onDispose {
            prefs?.unregisterOnSharedPreferenceChangeListener(listener)
            targetUpdates.close()
        }
    }
    val openAssistantSettings: () -> Unit = {
        if (!AssistantRoleHelper.openSystemSettings(context)) {
            Toast.makeText(context, context.getString(R.string.settings_open_assistant_failed), Toast.LENGTH_SHORT).show()
        }
    }
    val powerAssistantTargets = PowerAssistantTarget.entries
    val powerAssistantItems = powerAssistantTargets.map { target -> target.displayName() }
    val onPowerTargetSelect: (Int) -> Unit = { index ->
        val target = powerAssistantTargets.getOrNull(index)
        val targetPrefs = prefs
        if (target != null && targetPrefs != null) {
            scope.launch {
                writes.withLock {
                    val committed = withContext(Dispatchers.IO) {
                        putStringSync(
                            prefs = targetPrefs,
                            key = Prefs.Keys.POWER_KEY_ASSISTANT_TARGET,
                            value = target.persistedValue,
                        ).also { saved ->
                            if (saved) enhancementHistory.recordCommittedTarget(target)
                        }
                    }
                    if (committed) {
                        powerAssistantTarget = target
                        cachedPowerAssistantTarget = targetPrefs to target
                    } else {
                        showSettingsWriteFailed(context)
                    }
                }
            }
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_route_system_entry),
        onBack = onBack,
    ) {
        settingsGroup(
            key = "system_entry_assistant",
            titleRes = R.string.ui_system_assistant_takes_over_f46043,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.ui_eta_system_assistant_003e9b),
                icon = Icons.Rounded.SupportAgent,
                onClick = openAssistantSettings,
            )
            MapleArrowPreference(
                title = stringResource(R.string.assistant_overlay_settings_title),
                icon = Icons.Rounded.ChatBubble,
                onClick = { onNavigate(AppRoute.AssistantOverlaySettings) },
            )
            MapleExpand(visible = showFrameworkRows) {
                Column {
                    // GlassDropdownPreference 自带展开与选中触感。
                    GlassDropdownPreference(
                        title = stringResource(R.string.ui_long_press_the_power_button_1958d0),
                        items = powerAssistantItems,
                        selectedIndex = powerAssistantTargets.indexOf(powerAssistantTarget ?: PowerAssistantTarget.OEM),
                        backdrop = currentGlassOverlayBackdrop(),
                        onSelectedIndexChange = onPowerTargetSelect,
                        startAction = {
                            SettingsIcon(
                                icon = Icons.Rounded.PowerSettingsNew,
                                enabled = prefs != null && powerAssistantTarget != null,
                            )
                        },
                        enabled = prefs != null && powerAssistantTarget != null,
                    )
                    SwitchPref(
                        context = context,
                        prefs = prefs,
                        title = stringResource(R.string.ui_automatically_set_default_assistant_f86963),
                        key = Prefs.Keys.ASSISTANT_AUTO_CONFIG,
                        icon = Icons.Rounded.Settings,
                        history = enhancementHistory,
                        writeScope = scope,
                        writeMutex = writes,
                    )
                }
            }
        }

        if (showFrameworkRows) {
            settingsGroup(
                key = "system_entry_circle_to_search",
                titleRes = R.string.ui_search_in_one_turn_179584,
            ) {
                SwitchPref(
                    context = context,
                    prefs = prefs,
                    title = stringResource(R.string.ui_long_press_on_the_gesture_bar_triggers_a_circle_to_s_b80117),
                    key = Prefs.Keys.GESTURE_BAR_CIRCLE_TO_SEARCH,
                    icon = Icons.Rounded.SwipeUp,
                    history = enhancementHistory,
                    writeScope = scope,
                    writeMutex = writes,
                )
                SwitchPref(
                    context = context,
                    prefs = prefs,
                    title = stringResource(R.string.ui_long_press_with_two_fingers_to_trigger_a_circle_sear_ab597a),
                    key = Prefs.Keys.DOUBLE_FINGER_CIRCLE_TO_SEARCH,
                    icon = Icons.Rounded.TouchApp,
                    history = enhancementHistory,
                    writeScope = scope,
                    writeMutex = writes,
                )
            }
        }
    }
}

@Composable
private fun PowerAssistantTarget.displayName(): String =
    when (this) {
        PowerAssistantTarget.OEM -> stringResource(R.string.power_assistant_system_default)
        PowerAssistantTarget.GEMINI -> stringResource(R.string.maple_settings_power_target_gemini)
        PowerAssistantTarget.ETA -> stringResource(R.string.maple_brand_app_name)
    }
