package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 接入引导所处的阶段，全部由账户仓库的真实状态推出。 */
private sealed interface ModelSetupPhase {
    data object SignedOut : ModelSetupPhase
    data object AwaitingChoice : ModelSetupPhase
    data object Connecting : ModelSetupPhase
    data class ConnectionFailed(val reason: String) : ModelSetupPhase
    data object NoModelEnabled : ModelSetupPhase
    data object ConfigureOrSignIn : ModelSetupPhase
}

/** 正在读取本机会话时没有可说的结论，返回 null，卡片只保留标题与添加服务商入口。 */
private fun MapleAccountState.setupPhase(): ModelSetupPhase? = when (this) {
    MapleAccountState.Restoring -> null
    MapleAccountState.SignedOut -> ModelSetupPhase.SignedOut
    is MapleAccountState.SignedIn -> {
        val failure = connectionError?.takeIf { it.isNotBlank() }
        when {
            awaitingChoice -> ModelSetupPhase.AwaitingChoice
            failure != null -> ModelSetupPhase.ConnectionFailed(failure)
            connection == null && refreshing -> ModelSetupPhase.Connecting
            else -> ModelSetupPhase.NoModelEnabled
        }
    }
}

/**
 * 首页“还没有可用模型”的接入引导。只读取账户状态，不发起任何账户请求；
 * 登录、重试接入都在账户页完成，这里只负责把人带过去。
 */
@Composable
internal fun AgentModelSetupCard(
    onOpenMapleAccount: () -> Unit,
    onOpenModelProviders: () -> Unit,
    modifier: Modifier = Modifier,
    providerNeedsKey: Boolean = false,
) {
    val account by MapleAccountRepository.state.collectAsStateWithLifecycle()
    // 已添加的服务商只差 API Key、又没登录 Maple_AI 时：先去配置模型，或者登录 Maple_AI。
    // 不点名具体服务商（内置的服务商人人都有），按钮进入模型服务商列表，由用户自己选。
    val phase = if (providerNeedsKey && account !is MapleAccountState.SignedIn) {
        ModelSetupPhase.ConfigureOrSignIn
    } else {
        account.setupPhase()
    }
    val service = stringResource(R.string.maple_brand_service_name)

    Card(
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(MapleDimens.CardContentPadding),
    ) {
        Text(
            text = stringResource(R.string.maple_chat_setup_title),
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        // 阶段之间（登录 → 接入中 → 失败/完成）同位交叉淡入，高度随内容弹簧过渡。
        MapleCrossfade(state = phase) { current ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (current) {
                    ModelSetupPhase.ConfigureOrSignIn -> {
                        SetupBody(stringResource(R.string.maple_chat_setup_configure_body, service))
                        MaplePrimaryButton(
                            text = stringResource(R.string.maple_chat_setup_configure),
                            onClick = onOpenModelProviders,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_chat_setup_sign_in, service),
                            onClick = onOpenMapleAccount,
                        )
                    }
                    ModelSetupPhase.SignedOut -> {
                        SetupBody(stringResource(R.string.maple_chat_setup_signed_out, service))
                        MaplePrimaryButton(
                            text = stringResource(R.string.maple_chat_setup_sign_in, service),
                            onClick = onOpenMapleAccount,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_chat_setup_add_provider),
                            onClick = onOpenModelProviders,
                        )
                    }
                    ModelSetupPhase.AwaitingChoice -> {
                        SetupBody(stringResource(R.string.maple_model_access_home_body, service))
                        MaplePrimaryButton(
                            text = stringResource(R.string.maple_model_access_open),
                            onClick = io.github.mangi.eta.ui.screens.account.MapleModelAccessPrompt::open,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_chat_setup_add_provider),
                            onClick = onOpenModelProviders,
                        )
                    }
                    ModelSetupPhase.Connecting -> {
                        MapleLoadingState(text = stringResource(R.string.maple_chat_setup_connecting, service))
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_chat_setup_add_provider),
                            onClick = onOpenModelProviders,
                        )
                    }
                    is ModelSetupPhase.ConnectionFailed -> {
                        SetupBody(
                            text = stringResource(R.string.maple_chat_setup_connection_failed, service, current.reason),
                            tone = MapleTone.Danger,
                        )
                        MaplePrimaryButton(
                            text = stringResource(R.string.maple_chat_setup_open_account, service),
                            onClick = onOpenMapleAccount,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_chat_setup_add_provider),
                            onClick = onOpenModelProviders,
                        )
                    }
                    ModelSetupPhase.NoModelEnabled -> {
                        SetupBody(stringResource(R.string.maple_chat_setup_signed_in_no_models, service))
                        MaplePrimaryButton(
                            text = stringResource(R.string.route_model_providers),
                            onClick = onOpenModelProviders,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_chat_setup_open_account, service),
                            onClick = onOpenMapleAccount,
                        )
                    }
                    null -> {
                        MapleSecondaryButton(
                            text = stringResource(R.string.maple_chat_setup_add_provider),
                            onClick = onOpenModelProviders,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupBody(
    text: String,
    tone: MapleTone = MapleTone.Neutral,
) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = if (tone == MapleTone.Neutral) {
            MiuixTheme.colorScheme.onSurfaceVariantSummary
        } else {
            tone.color()
        },
    )
}
