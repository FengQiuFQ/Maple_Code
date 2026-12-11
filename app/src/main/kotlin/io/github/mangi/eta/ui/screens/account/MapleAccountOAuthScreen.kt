package io.github.mangi.eta.ui.screens.account

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleOAuthNavigation
import io.github.mangi.eta.ui.components.PageScaffold
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.layout.horizontalCutoutPadding

/** 页面整体显示哪一块；授权网页只在 Authorizing 时存在。 */
private enum class OAuthView { Loading, Web, Completing, Failed }

/**
 * 第三方登录（应用内网页）：取 state → 打开提供方授权页 → 拦下回到 Maple_AI 站点的回调 →
 * 交给账户层换会话。会话的保存方式与密码登录完全相同；需要两步验证时弹出同一个验证弹窗。
 *
 * 网页只允许停留在明确列出的授权主机，跳到其他站点即中止并说明被拦的站点；
 * 证书错误、加载失败、HTTP 错误都以真实原因展示，重试会重新取一次 state。
 */
@Composable
internal fun MapleAccountOAuthScreen(
    providerId: String,
    onBack: () -> Unit,
) {
    val store = rememberMapleAuthStore()
    val twoFactorCode = remember { TextFieldState() }
    val accountState by MapleAccountRepository.state.collectAsStateWithLifecycle()
    var progress by remember { mutableIntStateOf(0) }
    val back by rememberUpdatedState(onBack)

    MapleFeedbackEffect(store.feedback)
    LaunchedEffect(store, providerId) { store.startOAuth(providerId) }
    DisposableEffect(store, providerId) {
        onDispose { store.cancelOAuth() }
    }
    // 登录完成（含两步验证之后）回到账户页，账户页随状态显示已登录。
    LaunchedEffect(store.oauth, accountState) {
        if (store.oauth == MapleOAuthPhase.Done && accountState is MapleAccountState.SignedIn) back()
    }

    val phase = store.oauth
    val request = (phase as? MapleOAuthPhase.Authorizing)?.request
    val view = when (phase) {
        MapleOAuthPhase.Starting -> OAuthView.Loading
        is MapleOAuthPhase.Authorizing -> OAuthView.Web
        MapleOAuthPhase.Completing, MapleOAuthPhase.Done -> OAuthView.Completing
        is MapleOAuthPhase.Failed, MapleOAuthPhase.Cancelled -> OAuthView.Failed
    }
    val resources by rememberUpdatedState(LocalResources.current)
    val currentRequest by rememberUpdatedState(request)
    val callbacks = remember(store) {
        MapleWebCallbacks(
            onNavigate = { _, target ->
                val active = currentRequest
                if (active == null) {
                    true
                } else {
                    when (MapleAccountRepository.oauthNavigation(active, target)) {
                        MapleOAuthNavigation.Callback -> {
                            store.completeOAuth(target)
                            true
                        }
                        MapleOAuthNavigation.Allowed -> false
                        MapleOAuthNavigation.Blocked -> {
                            val host = Uri.parse(target).host?.takeIf { it.isNotBlank() } ?: target.substringBefore(':')
                            store.failOAuth(resources.getString(R.string.maple_account_oauth_blocked, host))
                            true
                        }
                    }
                }
            },
            onError = { message -> store.failOAuth(message) },
            onProgress = { progress = it },
        )
    }

    // 授权失败或重试时标题保持提供方名，不在两种标题之间来回跳。
    val providerName = rememberRetained(request?.providerName)
    PageScaffold(
        title = providerName?.let { stringResource(R.string.maple_account_oauth_page_title, it) }
            ?: stringResource(R.string.maple_route_account_oauth),
        onBack = onBack,
        overlay = {
            MapleHumanVerificationDialog(store, onCancel = store::cancelOAuth)
            MapleTwoFactorDialog(
                show = store.twoFactorVisible,
                store = store,
                code = twoFactorCode,
                cancelledMessage = stringResource(R.string.maple_account_oauth_two_factor_cancelled),
            )
        },
    ) { paddingValues, scrollBehavior, sidePadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .horizontalCutoutPadding()
                .padding(
                    top = paddingValues.calculateTopPadding(),
                    bottom = paddingValues.calculateBottomPadding(),
                )
                .consumeWindowInsets(paddingValues)
                .padding(horizontal = sidePadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            MapleCrossfade(
                state = view,
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
                transform = MapleMotion.StateSwap,
            ) { shown ->
                when (shown) {
                    OAuthView.Web -> request?.let { active ->
                        MapleAccountWebView(
                            callbacks = callbacks,
                            progress = progress,
                            onCreated = { web -> web.loadUrl(active.authorizeUrl) },
                        )
                    }
                    OAuthView.Loading -> StateCard {
                        MapleLoadingState(text = stringResource(R.string.maple_account_oauth_starting))
                    }
                    OAuthView.Completing -> StateCard {
                        MapleLoadingState(text = stringResource(R.string.maple_account_oauth_completing))
                    }
                    OAuthView.Failed -> StateCard {
                        MapleErrorState(
                            message = if (phase == MapleOAuthPhase.Cancelled) {
                                stringResource(R.string.maple_account_native_oauth_cancelled)
                            } else {
                                (phase as? MapleOAuthPhase.Failed)?.message.orEmpty()
                            },
                            title = stringResource(R.string.maple_account_oauth_failed),
                            onAction = {
                                progress = 0
                                store.startOAuth(providerId)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StateCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MapleDimens.GroupSpacing),
    ) {
        SettingsGroupCard { content() }
    }
}
