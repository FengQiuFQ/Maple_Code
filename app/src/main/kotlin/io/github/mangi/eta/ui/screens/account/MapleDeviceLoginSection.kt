package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleDeviceLoginState
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 现有登录卡片内的浏览器登录入口，轮询由账户层持有，页面重建不重复申请。 */
@Composable
internal fun MapleDeviceLoginSection(
    enabled: Boolean,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val state by MapleAccountRepository.deviceLoginState.collectAsStateWithLifecycle()
    val currentOpen by rememberUpdatedState(onOpenLink)
    LaunchedEffect(state) {
        if (state is MapleDeviceLoginState.AwaitingApproval) {
            MapleAccountRepository.takeDeviceLoginBrowserUrl()?.let(currentOpen)
        }
    }
    val start: () -> Unit = { MapleAccountRepository.startDeviceLogin() }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        MapleCrossfade(state = state, modifier = Modifier.fillMaxWidth()) { current ->
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                when (current) {
                    MapleDeviceLoginState.Idle, is MapleDeviceLoginState.Failed -> {
                        if (primary) {
                            MaplePrimaryButton(
                                text = stringResource(R.string.maple_account_device_start),
                                onClick = start,
                                enabled = enabled,
                            )
                        } else {
                            MapleSecondaryButton(
                                text = stringResource(R.string.maple_account_device_start),
                                onClick = start,
                                enabled = enabled,
                            )
                        }
                        MapleInlineError(message = (current as? MapleDeviceLoginState.Failed)?.message)
                    }
                    MapleDeviceLoginState.Starting -> {
                        MapleLoadingState(text = stringResource(R.string.maple_account_device_starting))
                        MapleInlineButton(
                            text = stringResource(R.string.action_cancel),
                            onClick = MapleAccountRepository::cancelDeviceLogin,
                        )
                    }
                    is MapleDeviceLoginState.AwaitingApproval -> {
                        SelectionContainer {
                            Text(
                                text = stringResource(R.string.maple_account_device_code, current.userCode),
                                style = MiuixTheme.textStyles.title3,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        MapleLoadingState(text = stringResource(R.string.maple_account_device_waiting))
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_account_device_reopen),
                            onClick = { onOpenLink(current.verificationUrl) },
                        )
                        MapleInlineButton(
                            text = stringResource(R.string.action_cancel),
                            onClick = MapleAccountRepository::cancelDeviceLogin,
                            modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
                        )
                    }
                }
            }
        }
        MapleInlineError(message = linkError)
    }
}
