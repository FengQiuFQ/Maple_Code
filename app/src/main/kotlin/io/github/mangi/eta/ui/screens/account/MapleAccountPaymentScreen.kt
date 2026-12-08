package io.github.mangi.eta.ui.screens.account

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.ui.components.PageScaffold
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.layout.horizontalCutoutPadding
import java.net.URLEncoder
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Refresh

/**
 * 易支付类网关的支付页：把下单得到的表单 POST 到网关，在应用内完成付款。
 *
 * - 网关跳转到支付宝、微信等应用（alipays://、weixin://、intent://）时交给系统打开；
 * - 付款完成后网关把页面带回 Maple_AI 站点，此时关闭支付页，回到充值页核对订单与余额；
 * - 证书错误一律中止并给出原因，加载失败可重试（重新提交同一笔订单的表单）。
 */
@Composable
internal fun MapleAccountPaymentScreen(
    url: String,
    fields: Map<String, String>,
    onBack: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(0) }
    var finished by remember { mutableStateOf(false) }
    // 付款完成后网关回跳的站点：Maple_AI 账户站点，以及服务端配置的站点地址（读到后补上）。
    var returnHosts by remember { mutableStateOf(setOfNotNull(Uri.parse(MapleBrand.ACCOUNT_BASE_URL).host)) }
    LaunchedEffect(Unit) {
        val status = MapleAccountRepository.serviceStatus(forceRefresh = false)
        val host = (status as? MapleResult.Success)?.value?.serverAddress
            ?.let { Uri.parse(it).host }
            ?.takeIf { it.isNotBlank() }
        if (host != null) returnHosts = returnHosts + host
    }
    val hosts by rememberUpdatedState(returnHosts)
    val back by rememberUpdatedState(onBack)
    LaunchedEffect(finished) {
        if (finished) back()
    }

    val currentHaptics by rememberUpdatedState(haptics)
    val showError: (String) -> Unit = remember {
        { message ->
            error = message
            currentHaptics.reject()
        }
    }
    val callbacks = remember {
        MapleWebCallbacks(
            onNavigate = { view, target ->
                decidePayment(view, target, hosts, onFinished = { finished = true }, onError = showError)
            },
            onError = showError,
            onProgress = { progress = it },
        )
    }
    val retry: () -> Unit = {
        error = null
        progress = 0
        attempt++
    }

    PageScaffold(
        title = stringResource(R.string.maple_route_account_payment),
        onBack = onBack,
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Glass.Refresh,
                contentDescription = stringResource(R.string.maple_action_refresh),
                onClick = retry,
            )
        },
    ) { paddingValues, scrollBehavior, sidePadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .horizontalCutoutPadding()
                .padding(top = paddingValues.calculateTopPadding())
                .padding(horizontal = sidePadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            MapleCrossfade(
                state = error,
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
                transform = MapleMotion.StateSwap,
            ) { shown ->
                if (shown != null) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = MapleDimens.GroupSpacing)) {
                        SettingsGroupCard {
                            MapleErrorState(
                                message = shown,
                                title = stringResource(R.string.maple_account_payment_failed),
                                onAction = retry,
                            )
                        }
                    }
                } else {
                    // 每次重试换一个 WebView，从提交表单重新开始。
                    key(attempt) {
                        MapleAccountWebView(
                            callbacks = callbacks,
                            progress = progress,
                            onCreated = { view -> view.postUrl(url, formBody(fields)) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 支付页里一次主框架导航的处理：回到 Maple_AI 站点即付款流程结束；
 * 网页地址照常加载；其他协议（支付应用）交给系统，打不开时给出原因。返回 true 表示拦下。
 */
private fun decidePayment(
    view: WebView,
    target: String,
    returnHosts: Set<String>,
    onFinished: () -> Unit,
    onError: (String) -> Unit,
): Boolean {
    val uri = Uri.parse(target)
    return when (uri.scheme?.lowercase()) {
        "https", "http" -> {
            if (uri.host in returnHosts) {
                onFinished()
                true
            } else {
                false
            }
        }
        // 网页里的脚本与本地文件地址一律不执行、不打开。
        "javascript", "file", "content", "data", "about", null -> true
        else -> {
            launchExternal(view.context, target, uri)?.let { fallback ->
                if (fallback.isNotEmpty()) view.loadUrl(fallback) else onError(
                    view.context.getString(R.string.maple_account_payment_no_app, uri.scheme.orEmpty()),
                )
            }
            true
        }
    }
}

/**
 * 交给系统打开支付应用。成功返回 null；打不开时返回网页给出的备用地址（intent 里的 browser_fallback_url），
 * 没有备用地址时返回空字符串。只发 BROWSABLE 的隐式跳转，不允许网页指定组件。
 */
private fun launchExternal(context: Context, target: String, uri: Uri): String? {
    val intent = try {
        if (uri.scheme.equals("intent", ignoreCase = true)) {
            Intent.parseUri(target, Intent.URI_INTENT_SCHEME)
        } else {
            Intent(Intent.ACTION_VIEW, uri)
        }
    } catch (_: java.net.URISyntaxException) {
        return ""
    }
    val fallback = intent.getStringExtra(EXTRA_FALLBACK_URL)
        ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        .orEmpty()
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    intent.component = null
    intent.selector = null
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        fallback
    } catch (_: SecurityException) {
        fallback
    }
}

/** 表单按 application/x-www-form-urlencoded 编码，与网页提交表单一致。 */
private fun formBody(fields: Map<String, String>): ByteArray =
    fields.entries.joinToString("&") { (name, value) ->
        URLEncoder.encode(name, Charsets.UTF_8) + "=" + URLEncoder.encode(value, Charsets.UTF_8)
    }.toByteArray(Charsets.UTF_8)

private const val EXTRA_FALLBACK_URL = "browser_fallback_url"
