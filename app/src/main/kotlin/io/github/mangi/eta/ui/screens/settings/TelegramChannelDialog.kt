package io.github.mangi.eta.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.mapleDialogFadeIn
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 官方 Telegram 频道：居中弹窗，Maple Code 图标做头像，下面是频道名与 @用户名。
 * “加入频道”先在 Telegram 客户端里打开频道；没装客户端时改用浏览器打开 t.me 链接；
 * 两者都打不开时把系统给的原因写在弹窗里，弹窗不关。
 */
@Composable
internal fun TelegramChannelDialog(
    show: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var error by remember { mutableStateOf<String?>(null) }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        modifier = Modifier.mapleDialogFadeIn(show),
        largeScreen = true,
        onDismissRequest = onDismiss,
        onDismissFinished = { error = null },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MapleAppIconAvatar(modifier = Modifier.size(ChannelAvatarSize))
            Spacer(modifier = Modifier.height(MapleDimens.GroupSpacing))
            Text(
                text = stringResource(R.string.maple_settings_telegram_title, stringResource(R.string.maple_brand_app_name)),
                style = MiuixTheme.textStyles.title4,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "@${MapleBrand.TELEGRAM_CHANNEL}",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.maple_settings_telegram_summary),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
            )
            MapleInlineError(message = error)
            DialogActions(
                confirmText = stringResource(R.string.maple_settings_telegram_join),
                cancelText = stringResource(R.string.maple_action_close),
                onCancel = onDismiss,
                onConfirm = {
                    openTelegramChannel(context)
                        .onSuccess {
                            error = null
                            onDismiss()
                        }
                        .onFailure { failure ->
                            error = resources.getString(
                                R.string.maple_settings_open_failed,
                                failure.message ?: failure.javaClass.simpleName,
                            )
                        }
                },
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
            )
        }
    }
}

/** 先交给 Telegram 客户端（tg://），没有能处理它的应用时打开 t.me 网页。 */
private fun openTelegramChannel(context: Context): Result<Unit> {
    fun open(uri: String) = context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    return runCatching { open(MapleBrand.TELEGRAM_CHANNEL_APP_URI) }
        .recoverCatching { failure ->
            if (failure !is ActivityNotFoundException) throw failure
            open(MapleBrand.TELEGRAM_CHANNEL_URL)
        }
}

/**
 * Maple Code 的启动图标画成圆形头像：底色层 + 图片层，与启动器一样只露出 108dp 画布中间的 72dp，
 * 所以图片层按 108 / 72 放大后再裁成圆形。位图来自 tools/render_app_icons.py，换图标时这里自动跟着变。
 */
@Composable
private fun MapleAppIconAvatar(modifier: Modifier = Modifier) {
    Box(modifier = modifier.clip(CircleShape)) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_background),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
        Image(
            painter = painterResource(R.mipmap.ic_launcher_picture),
            contentDescription = stringResource(R.string.maple_brand_app_name),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = LAUNCHER_VISIBLE_SCALE
                    scaleY = LAUNCHER_VISIBLE_SCALE
                },
        )
    }
}

/** 头像直径：行首图标的三倍。 */
private val ChannelAvatarSize = MapleDimens.IconSize * 3

/** 自适应图标画布 108dp，启动器露出中间 72dp。 */
private const val LAUNCHER_VISIBLE_SCALE = 108f / 72f
