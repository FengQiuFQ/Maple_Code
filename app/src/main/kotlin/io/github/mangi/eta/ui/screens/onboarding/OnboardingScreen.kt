package io.github.mangi.eta.ui.screens.onboarding

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.ui.app.AppIconSwitch
import io.github.mangi.eta.ui.app.MapleAppIcon
import io.github.mangi.eta.ui.app.MapleAppIcons
import io.github.mangi.eta.ui.app.rememberExecutionNotificationRequest
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.label
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.mapleDialogFadeIn
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.PermissionHealthItemUi
import io.github.mangi.eta.ui.model.PermissionHealthUiState
import io.github.mangi.eta.ui.model.PermissionStatusUi
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.account.MapleAccountSignedOutContent
import io.github.mangi.eta.ui.screens.account.MapleAuthFields
import io.github.mangi.eta.ui.screens.account.MapleAuthStore
import io.github.mangi.eta.ui.screens.account.MapleFeedbackEffect
import io.github.mangi.eta.ui.screens.account.MapleTwoFactorDialog
import io.github.mangi.eta.ui.screens.account.openMapleLink
import io.github.mangi.eta.ui.screens.account.rememberMapleAuthFields
import io.github.mangi.eta.ui.screens.account.rememberMapleAuthStore
import io.github.mangi.eta.ui.screens.account.rememberRetained
import io.github.mangi.eta.ui.screens.permissions.PermissionAttentionIds
import io.github.mangi.eta.ui.screens.permissions.tone
import io.github.mangi.eta.ui.screens.settings.OnboardingAppIconGroup
import io.github.mangi.eta.ui.screens.terminal.DependencyInstallRow
import io.github.mangi.eta.ui.screens.terminal.LinuxEnvironmentConfigurationRows
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
import io.github.mangi.eta.ui.state.isPending
import io.github.mangi.eta.ui.state.rememberDeviceCapabilities
import io.github.mangi.eta.ui.state.titleRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults

/** 引导的四步；顺序即显示顺序。 */
private enum class OnboardingStep(@StringRes val titleRes: Int) {
    Account(R.string.maple_onboarding_step_account),
    Permissions(R.string.maple_onboarding_step_permissions),
    Linux(R.string.maple_onboarding_step_linux),
    Finish(R.string.maple_onboarding_step_finish),
}

/** 每一步标题行（与汇总行）的完整标题；[OnboardingStep.titleRes] 是标签栏里的短名称。 */
@get:StringRes
private val OnboardingStep.headerTitleRes: Int
    get() = when (this) {
        OnboardingStep.Account -> R.string.maple_onboarding_account_title
        OnboardingStep.Permissions -> R.string.maple_onboarding_permissions_title
        OnboardingStep.Linux -> R.string.maple_onboarding_linux_title
        OnboardingStep.Finish -> R.string.maple_onboarding_finish_title
    }

/**
 * 首次使用引导：Maple_AI 登录（或自己添加 API 密钥）、核心权限、Linux 环境、完成。
 *
 * 这里不另画一套界面，也不另存一份状态：
 * - 登录直接用账户页的登录内容与两步验证弹窗，结果就是账户层的状态；
 * - 权限行与权限页同一组数据（[permissionState]）、同一套行组件，点击走同一个处理（[onOpenPermission]）；
 * - Linux 用 Linux 环境页的发行版 / 执行方式行与安装行，安装由应用级的安装 Store 执行，离开页面不中断。
 *
 * 每一步是否完成都按真实状态判断（已接入模型、权限已授予、基础环境已装好），任何一步都可以跳过。
 */
@Composable
internal fun OnboardingScreen(
    permissionState: PermissionHealthUiState,
    onOpenPermission: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onFinish: () -> Unit,
    onBack: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    val step = OnboardingStep.entries[stepIndex.coerceIn(0, OnboardingStep.entries.lastIndex)]
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var confirmSkipAccount by rememberSaveable { mutableStateOf(false) }
    val goTo: (OnboardingStep) -> Unit = { target ->
        if (target != step) {
            stepIndex = target.ordinal
            coroutineScope.launch { listState.animateScrollToItem(0) }
        }
    }

    val account = rememberAccountStep()
    val linux = rememberLinuxStep()

    // 完成步只记下选择，点「开始使用」时提交。
    val context = LocalContext.current
    var switchingIcon by remember { mutableStateOf(false) }
    val currentAppIcon = remember { MapleAppIcons.current(context) }
    var appIconName by rememberSaveable { mutableStateOf(currentAppIcon.name) }
    val appIcon = MapleAppIcon.entries.firstOrNull { it.name == appIconName } ?: currentAppIcon
    var appIconError by remember { mutableStateOf<String?>(null) }
    val finish: () -> Unit = finish@{
        if (switchingIcon) return@finish
        switchingIcon = true
        appIconError = null
        coroutineScope.launch {
            val result = if (appIcon != currentAppIcon) MapleAppIcons.switchTo(context, appIcon) else AppIconSwitch.Applied
            if (result is AppIconSwitch.Failed) {
                switchingIcon = false
                appIconError = result.reason
                haptics.reject()
            } else {
                onFinish()
            }
        }
    }
    val permissionItems = permissionState.items.filter { it.id in PermissionAttentionIds }
    val permissionsDone = permissionItems.isNotEmpty() &&
        permissionItems.all { it.status == PermissionStatusUi.Available }
    val done: (OnboardingStep) -> Boolean = { target ->
        when (target) {
            OnboardingStep.Account -> account.done
            OnboardingStep.Permissions -> permissionsDone
            OnboardingStep.Linux -> linux.done
            OnboardingStep.Finish -> false
        }
    }
    // 四段等分的标签只放短名称：完成状态在每一步的标题行里显示，不再拼在标签后面挤掉文字。
    val tabs = OnboardingStep.entries.map { target -> stringResource(target.titleRes) }
    val contentUnderTopBar by remember(listState) { derivedStateOf { listState.canScrollBackward } }

    ScaffoldPage(
        title = stringResource(R.string.maple_route_onboarding),
        onBack = onBack,
        listState = listState,
        topBarBottomContent = { backdrop ->
            // 步骤指示与服务商详情页的分段标签同一组件：当前步高亮，已完成的步带完成标记，可点按跳转。
            val fallbackBackdrop = rememberLayerBackdrop()
            GlassSegmentedTabRow(
                tabs = tabs,
                selectedIndex = step.ordinal,
                onSelect = { index ->
                    if (index != step.ordinal) haptics.step()
                    goTo(OnboardingStep.entries[index])
                },
                backdrop = backdrop ?: fallbackBackdrop,
                surfaceAlpha = if (backdrop != null && contentUnderTopBar) 1f else 0f,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GlassTopAppBarDefaults.HorizontalPadding)
                    .padding(top = 6.dp, bottom = 12.dp),
            )
        },
        overlay = {
            MapleTwoFactorDialog(
                show = account.authStore.twoFactorVisible && account.state !is MapleAccountState.SignedIn,
                store = account.authStore,
                code = account.fields.twoFactorCode,
            )
            SkipAccountDialog(
                show = confirmSkipAccount,
                onDismiss = { confirmSkipAccount = false },
                onConfirm = {
                    confirmSkipAccount = false
                    goTo(OnboardingStep.Permissions)
                },
            )
        },
    ) {
        item(key = "onboarding_header", contentType = "onboarding_header") {
            MapleCrossfade(
                state = step,
                modifier = mapleAnimateItem(Modifier.fillMaxWidth()),
                contentAlignment = Alignment.TopCenter,
                transform = MapleMotion.StateSwap,
            ) { shown ->
                StepHeader(step = shown, done = done(shown))
            }
        }
        item(key = "onboarding_body", contentType = "onboarding_body") {
            MapleCrossfade(
                state = step,
                modifier = mapleAnimateItem(Modifier.fillMaxWidth()),
                contentAlignment = Alignment.TopCenter,
                transform = MapleMotion.StateSwap,
            ) { shown ->
                when (shown) {
                    OnboardingStep.Account -> AccountStepBody(account = account, onNavigate = onNavigate)
                    OnboardingStep.Permissions -> PermissionsStepBody(
                        items = permissionItems,
                        onOpenPermission = onOpenPermission,
                        onNavigate = onNavigate,
                    )
                    OnboardingStep.Linux -> LinuxStepBody(linux = linux, onNavigate = onNavigate)
                    OnboardingStep.Finish -> FinishStepBody(
                        done = done,
                        onOpenStep = goTo,
                        onFinish = finish,
                        switchingIcon = switchingIcon,
                        appIcon = appIcon,
                        currentAppIcon = currentAppIcon,
                        appIconError = appIconError?.let { stringResource(R.string.maple_app_icon_failed, it) },
                        onSelectAppIcon = { icon ->
                            if (switchingIcon) return@FinishStepBody
                            appIconName = icon.name
                            appIconError = null
                        },
                    )
                }
            }
        }
        if (step != OnboardingStep.Finish) {
            item(key = "onboarding_actions", contentType = "onboarding_actions") {
                val next = OnboardingStep.entries[step.ordinal + 1]
                // 完成了是“下一步”，没完成是“跳过”：两者都只是往后走，不改动任何设置。
                MapleCrossfade(
                    state = done(step),
                    modifier = mapleAnimateItem(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MapleDimens.PageHorizontal)
                            .padding(bottom = MapleDimens.GroupSpacing),
                    ),
                ) { stepDone ->
                    if (stepDone) {
                        MaplePrimaryButton(
                            text = stringResource(R.string.maple_onboarding_next),
                            onClick = { goTo(next) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_onboarding_skip),
                            // 账户这一步跳过后没有可用的模型，先确认；其余步骤直接往后走。
                            onClick = {
                                if (step == OnboardingStep.Account) confirmSkipAccount = true else goTo(next)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepHeader(step: OnboardingStep, done: Boolean) {
    val title = step.headerTitleRes
    val summary = when (step) {
        OnboardingStep.Account -> R.string.maple_onboarding_account_summary
        OnboardingStep.Permissions -> R.string.maple_onboarding_permissions_summary
        OnboardingStep.Linux -> R.string.maple_onboarding_linux_summary
        OnboardingStep.Finish -> R.string.maple_onboarding_finish_summary
    }
    SettingsGroupCard {
        BasicComponent(
            title = stringResource(title),
            summary = stringResource(summary),
            endActions = {
                if (step != OnboardingStep.Finish) StepStatus(done = done)
            },
        )
    }
}

@Composable
private fun StepStatus(done: Boolean) {
    StatusText(
        text = stringResource(if (done) R.string.maple_onboarding_status_done else R.string.maple_onboarding_status_pending),
        tone = if (done) MapleTone.Positive else MapleTone.Neutral,
    )
}

/**
 * 跳过账户这一步前的确认。倒计时结束前“仍要跳过”不可点，避免连点“跳过这一步”时直接越过；
 * 每次打开都重新计时。
 */
@Composable
private fun SkipAccountDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var remaining by remember { mutableIntStateOf(SKIP_ACCOUNT_CONFIRM_SECONDS) }
    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        remaining = SKIP_ACCOUNT_CONFIRM_SECONDS
        while (remaining > 0) {
            delay(1_000L)
            remaining--
        }
    }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        modifier = Modifier.mapleDialogFadeIn(show),
        largeScreen = true,
        title = stringResource(R.string.maple_onboarding_skip_account_title),
        summary = stringResource(R.string.maple_onboarding_skip_account_message),
        onDismissRequest = onDismiss,
        onDismissFinished = { remaining = SKIP_ACCOUNT_CONFIRM_SECONDS },
    ) {
        DialogActions(
            confirmText = if (remaining > 0) {
                stringResource(R.string.maple_onboarding_skip_account_wait, remaining)
            } else {
                stringResource(R.string.maple_onboarding_skip_account_confirm)
            },
            onCancel = onDismiss,
            onConfirm = onConfirm,
            cancelText = stringResource(R.string.maple_onboarding_skip_account_cancel),
            confirmEnabled = remaining == 0,
        )
    }
}

private const val SKIP_ACCOUNT_CONFIRM_SECONDS = 3

/** 登录这一步的全部状态：账户层状态、登录表单与 Store，以及“本机已有可用模型”。 */
private class AccountStepState(
    val state: MapleAccountState,
    val authStore: MapleAuthStore,
    val fields: MapleAuthFields,
    val modelReady: Boolean,
    val linkError: String?,
    val onOpenLink: (String) -> Unit,
) {
    /** 登录并接入了 Maple_AI 模型，或者用户自己配好了可用的服务商。 */
    val done: Boolean
        get() = modelReady || (state as? MapleAccountState.SignedIn)?.connection != null
}

@Composable
private fun rememberAccountStep(): AccountStepState {
    val context = LocalContext.current
    val haptics = rememberMapleHaptics()
    val state by MapleAccountRepository.state.collectAsStateWithLifecycle()
    val authStore = rememberMapleAuthStore()
    val fields = rememberMapleAuthFields()
    var linkError by remember { mutableStateOf<String?>(null) }
    var modelReady by remember { mutableStateOf(false) }
    // 回到前台时重新判断：用户可能刚在服务商页面里自己填好了密钥。
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeCount++
        onPauseOrDispose { }
    }
    LaunchedEffect(state, resumeCount) {
        modelReady = MapleAccountRepository.hasUsableModelSelection()
    }
    val signedIn = state is MapleAccountState.SignedIn
    LaunchedEffect(signedIn) {
        if (signedIn) fields.clearSecrets()
    }
    MapleFeedbackEffect(authStore.feedback)
    return AccountStepState(
        state = state,
        authStore = authStore,
        fields = fields,
        modelReady = modelReady,
        linkError = linkError,
        onOpenLink = { url ->
            val error = openMapleLink(context, url)
            linkError = error
            if (error != null) haptics.reject()
        },
    )
}

@Composable
private fun AccountStepBody(
    account: AccountStepState,
    onNavigate: (AppRoute) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        val signedIn = account.state as? MapleAccountState.SignedIn
        val shownSignedIn = rememberRetained(signedIn)
        // 恢复本机会话期间也直接显示登录与注册，不等待；恢复出会话或登录成功后淡入已登录行。
        MapleCrossfade(
            state = signedIn != null,
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
            transform = MapleMotion.StateSwap,
        ) { showSignedIn ->
            val state = shownSignedIn
            if (!showSignedIn || state == null) {
                // 与账户页同一份登录内容：密码登录、注册、第三方账号与人机验证。
                MapleAccountSignedOutContent(
                    store = account.authStore,
                    fields = account.fields,
                    linkError = account.linkError,
                    onOpenLink = account.onOpenLink,
                    onNavigate = onNavigate,
                )
            } else {
                SettingsGroupCard {
                    val name = state.user.displayName.ifBlank { state.user.username }
                    val connection = state.connection
                    // 摘要写模型接入的真实结果（失败时带原因），行尾是简短状态；点按进入账户页查看与重试。
                    val summary: String
                    val status: String
                    val tone: MapleTone
                    when {
                        // 刚登录、还没选择模型与分组：点按直接打开选择面板。
                        state.awaitingChoice -> {
                            summary = stringResource(R.string.maple_model_access_card_summary)
                            status = stringResource(R.string.maple_model_access_state_awaiting)
                            tone = MapleTone.Accent
                        }
                        connection != null -> {
                            summary = pluralStringResource(
                                R.plurals.maple_account_models_connected,
                                connection.modelCount,
                                connection.modelCount,
                                state.groupDisplayName(connection.group),
                            )
                            status = stringResource(R.string.maple_onboarding_status_done)
                            tone = MapleTone.Positive
                        }
                        state.connectionError != null -> {
                            summary = stringResource(R.string.maple_onboarding_account_failed, state.connectionError.orEmpty())
                            status = stringResource(R.string.maple_state_failed)
                            tone = MapleTone.Danger
                        }
                        else -> {
                            summary = stringResource(R.string.maple_onboarding_account_connecting)
                            status = stringResource(R.string.maple_onboarding_status_connecting)
                            tone = MapleTone.Accent
                        }
                    }
                    MapleArrowPreference(
                        title = stringResource(R.string.maple_onboarding_account_signed_in, name),
                        summary = summary,
                        icon = Icons.Rounded.AccountCircle,
                        endActions = { StatusText(text = status, tone = tone) },
                        onClick = {
                            if (state.awaitingChoice) {
                                io.github.mangi.eta.ui.screens.account.MapleModelAccessPrompt.open()
                            } else {
                                onNavigate(AppRoute.MapleAccount)
                            }
                        },
                    )
                }
            }
        }
        SettingsGroupCard {
            MapleArrowPreference(
                title = stringResource(R.string.maple_onboarding_own_key),
                summary = stringResource(
                    if (account.modelReady) R.string.maple_onboarding_model_ready else R.string.maple_onboarding_own_key_summary,
                ),
                icon = Icons.Rounded.Key,
                onClick = { onNavigate(AppRoute.ModelProviders) },
            )
        }
    }
}

/** 行首图标与权限页一致。 */
private fun permissionIcon(id: String): ImageVector = when (id) {
    "background" -> Icons.Rounded.Bolt
    "overlay" -> Icons.Rounded.Layers
    "accessibility" -> Icons.Rounded.AccessibilityNew
    "notifications" -> Icons.Rounded.Notifications
    else -> Icons.Rounded.Security
}

@Composable
private fun PermissionsStepBody(
    items: List<PermissionHealthItemUi>,
    onOpenPermission: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard {
            // 检查在后台线程完成，结果回来之前给加载态。
            MapleCrossfade(
                state = items.isEmpty(),
                modifier = Modifier.fillMaxWidth(),
                transform = MapleMotion.StateSwap,
            ) { loading ->
                if (loading) {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        items.forEach { item ->
                            MapleArrowPreference(
                                title = item.title,
                                summary = item.summary.takeIf { it.isNotBlank() },
                                icon = permissionIcon(item.id),
                                endActions = { StatusText(text = item.status.label(), tone = item.status.tone()) },
                                onClick = { onOpenPermission(item.id) },
                            )
                        }
                    }
                }
            }
        }
        SettingsGroupCard {
            MapleArrowPreference(
                title = stringResource(R.string.maple_onboarding_permissions_all),
                summary = stringResource(R.string.maple_onboarding_permissions_all_summary),
                icon = Icons.Rounded.Security,
                onClick = { onNavigate(AppRoute.Permissions) },
            )
        }
    }
}

/** Linux 这一步：所选发行版与执行方式、基础环境与基础工具的真实安装状态。 */
private class LinuxStepState(
    val distribution: LinuxDistribution?,
    val backend: LinuxExecutionBackend?,
    val rootGranted: Boolean,
    val probed: Boolean,
    val states: Map<String, DependencyInstallState>,
    val logsAvailable: Set<String>,
    val selectDistribution: (LinuxDistribution) -> Unit,
    val selectBackend: (LinuxExecutionBackend) -> Unit,
    val startInstall: (DependencyTarget, Boolean) -> Unit,
) {
    fun idOf(target: DependencyTarget) = DependencyTargetId(requireNotNull(distribution), target)

    fun stateOf(target: DependencyTarget): DependencyInstallState =
        states[idOf(target).value] ?: DependencyInstallState.NotInstalled

    val anyPending: Boolean get() = states.values.any { it.isPending }

    val requiresRoot: Boolean get() = backend == LinuxExecutionBackend.CHROOT && !rootGranted

    /** 基础环境与基础工具都已装好。 */
    val done: Boolean
        get() = probed && stateOf(DependencyTarget.BASE_TOOLS) is DependencyInstallState.Installed
}

/**
 * 与 Linux 环境页同一套规则：进入或切换发行版、执行方式时重新探测完成标记；
 * 安装或排队期间锁定切换；前置目标没装时先按依赖顺序排队。只调用安装 Store 的公开接口。
 */
@Composable
private fun rememberLinuxStep(): LinuxStepState {
    val appContext = LocalContext.current.applicationContext
    val store = remember(appContext) { DependencyInstallStore.get(appContext) }
    val capabilities = rememberDeviceCapabilities()
    val requestExecutionNotifications = rememberExecutionNotificationRequest()
    val coroutineScope = rememberCoroutineScope()
    val selectionFlow = remember(appContext) {
        LinuxEnvironmentSettingsRepository.selectedFlow(appContext).flowOn(Dispatchers.IO)
    }
    val distribution by selectionFlow.collectAsStateWithLifecycle(
        initialValue = LinuxEnvironmentSettingsRepository.cachedSelectionForUi(),
    )
    val backendFlow = remember(appContext, distribution, capabilities.root.isGranted) {
        val selected = distribution
        val flow: Flow<LinuxExecutionBackend?> = if (selected == null) flowOf(null) else {
            LinuxEnvironmentSettingsRepository.backendFlow(appContext, selected).flowOn(Dispatchers.IO)
        }
        flow
    }
    val backend by backendFlow.collectAsStateWithLifecycle(
        initialValue = distribution?.let(LinuxEnvironmentSettingsRepository::cachedBackendForUi),
    )
    val states by store.states.collectAsStateWithLifecycle()
    val logsAvailable by store.logsAvailable.collectAsStateWithLifecycle()
    var probed by remember(distribution, backend) { mutableStateOf(false) }
    LaunchedEffect(store, distribution, backend) {
        val selected = distribution
        if (selected != null && backend != null) {
            store.refreshNow(listOf(DependencyTarget.BASE, DependencyTarget.BASE_TOOLS).map { DependencyTargetId(selected, it) })
            probed = true
        }
    }
    val rootGranted = capabilities.root.isGranted
    val anyPending = states.values.any { it.isPending }
    return LinuxStepState(
        distribution = distribution,
        backend = backend,
        rootGranted = rootGranted,
        probed = probed,
        states = states,
        logsAvailable = logsAvailable,
        selectDistribution = { selected ->
            if (!anyPending && selected != distribution) {
                coroutineScope.launch { LinuxEnvironmentSettingsRepository.select(selected) }
            }
        },
        selectBackend = { selected ->
            val selectedDistribution = distribution
            if (selectedDistribution != null && !anyPending && selected != backend &&
                (selected == LinuxExecutionBackend.PROOT || rootGranted)) {
                coroutineScope.launch { LinuxEnvironmentSettingsRepository.selectBackend(selectedDistribution, selected) }
            }
        },
        startInstall = { target, retry ->
            val selected = distribution
            val requiresRoot = backend == LinuxExecutionBackend.CHROOT && !rootGranted
            if (selected != null && backend != null && !requiresRoot) {
                // 通知权限只能在界面里申请；前台执行资格由安装 Store 在开始安装时取得。
                if (backend == LinuxExecutionBackend.PROOT) requestExecutionNotifications()
                generateSequence(target.requires) { it.requires }.toList().asReversed().forEach { requirement ->
                    val id = DependencyTargetId(selected, requirement)
                    val current = states[id.value] ?: DependencyInstallState.NotInstalled
                    if (current !is DependencyInstallState.Installed && !current.isPending) store.install(id)
                }
                val id = DependencyTargetId(selected, target)
                if (retry) store.retry(id) else store.install(id)
            }
        },
    )
}

@Composable
private fun LinuxStepBody(
    linux: LinuxStepState,
    onNavigate: (AppRoute) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard {
            val configuration = linux.distribution?.let { distribution -> linux.backend?.let { distribution to it } }
            MapleCrossfade(state = configuration, modifier = Modifier.fillMaxWidth()) { configured ->
                if (configured != null) {
                    // 交叉淡入的内容放在 Box 里：发行版与执行方式两行必须自己包一层 Column，否则会叠在同一位置。
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LinuxEnvironmentConfigurationRows(
                            distribution = configured.first,
                            backend = configured.second,
                            rootGranted = linux.rootGranted,
                            enabled = !linux.anyPending,
                            onDistributionSelected = linux.selectDistribution,
                            onBackendSelected = linux.selectBackend,
                        )
                    }
                } else {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                }
            }
        }
        SettingsGroupCard {
            MapleCrossfade(
                state = linux.probed,
                modifier = Modifier.fillMaxWidth(),
                transform = MapleMotion.StateSwap,
            ) { probed ->
                if (!probed) {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (linux.requiresRoot) {
                            BasicComponent(
                                title = stringResource(R.string.capability_linux_root_lost),
                                endActions = {
                                    MapleInlineButton(
                                        text = stringResource(R.string.capability_enhancements),
                                        onClick = { onNavigate(AppRoute.SystemEnhance) },
                                        primary = true,
                                    )
                                },
                            )
                        }
                        val baseReady = linux.stateOf(DependencyTarget.BASE) is DependencyInstallState.Installed
                        LinuxInstallRow(
                            linux = linux,
                            target = DependencyTarget.BASE,
                            description = stringResource(R.string.maple_dependencies_target_base_summary),
                            enabled = !linux.requiresRoot,
                            onNavigate = onNavigate,
                        )
                        LinuxInstallRow(
                            linux = linux,
                            target = DependencyTarget.BASE_TOOLS,
                            description = stringResource(R.string.maple_dependencies_target_base_tools_summary),
                            enabled = !linux.requiresRoot && baseReady,
                            onNavigate = onNavigate,
                        )
                    }
                }
            }
        }
        SettingsGroupCard {
            MapleArrowPreference(
                title = stringResource(R.string.route_linux_environment),
                summary = stringResource(R.string.maple_onboarding_linux_more_summary),
                icon = Icons.Rounded.Terminal,
                onClick = { onNavigate(AppRoute.LinuxEnvironment) },
            )
        }
    }
}

@Composable
private fun LinuxInstallRow(
    linux: LinuxStepState,
    target: DependencyTarget,
    description: String,
    enabled: Boolean,
    onNavigate: (AppRoute) -> Unit,
) {
    val id = linux.idOf(target)
    DependencyInstallRow(
        title = stringResource(target.titleRes),
        description = description,
        state = linux.stateOf(target),
        hasLog = id.value in linux.logsAvailable,
        enabled = enabled,
        onInstall = { linux.startInstall(target, false) },
        onRetry = { linux.startInstall(target, true) },
        onOpenLog = { onNavigate(AppRoute.InstallLog(id.value)) },
    )
}

@Composable
private fun FinishStepBody(
    done: (OnboardingStep) -> Boolean,
    onOpenStep: (OnboardingStep) -> Unit,
    onFinish: () -> Unit,
    switchingIcon: Boolean,
    appIcon: MapleAppIcon,
    currentAppIcon: MapleAppIcon,
    appIconError: String?,
    onSelectAppIcon: (MapleAppIcon) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard {
            listOf(OnboardingStep.Account, OnboardingStep.Permissions, OnboardingStep.Linux).forEach { target ->
                val stepDone = done(target)
                MapleArrowPreference(
                    // 汇总行宽度充足，用每一步的完整标题（标签栏只放得下短名称）。
                    title = stringResource(target.headerTitleRes),
                    endActions = {
                        StatusText(
                            text = stringResource(
                                if (stepDone) R.string.maple_onboarding_status_done else R.string.maple_onboarding_status_skipped,
                            ),
                            tone = if (stepDone) MapleTone.Positive else MapleTone.Neutral,
                        )
                    },
                    onClick = { onOpenStep(target) },
                )
            }
        }
        OnboardingAppIconGroup(
            selected = appIcon,
            current = currentAppIcon,
            error = appIconError,
            onSelect = onSelectAppIcon,
        )
        MaplePrimaryButton(
            text = stringResource(R.string.maple_onboarding_start),
            loading = switchingIcon,
            onClick = onFinish,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MapleDimens.PageHorizontal)
                .padding(bottom = MapleDimens.GroupSpacing),
        )
    }
}
