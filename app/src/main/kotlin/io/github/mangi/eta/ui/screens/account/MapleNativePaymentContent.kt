package io.github.mangi.eta.ui.screens.account

import android.content.ClipData
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleTopUpPayment
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 只展示本次云端订单的付款信息；跳出页面与扫码均不当作已到账。 */
@Composable
internal fun MapleNativePaymentContent(
    payment: MapleTopUpPayment.Native,
    store: MapleAccountTopUpStore,
    status: MapleServiceStatus,
    onPayment: (MapleTopUpPayment) -> Unit,
    onDismiss: () -> Unit,
    onAbandonOrder: () -> Unit = {},
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var confirmAbandon by remember { mutableStateOf(false) }
    SettingsGroupCard {
        BasicComponent(
            title = stringResource(R.string.maple_account_payment_amount, payment.amount, payment.currency),
            summary = stringResource(R.string.maple_account_payment_order_id, payment.orderId),
        )
        val qrContent = payment.qrCode ?: payment.transfer?.address
        if (qrContent != null) PaymentQrImage(qrContent)
        payment.transfer?.let { transfer ->
            SelectionContainer {
                Column(Modifier.fillMaxWidth().padding(MapleDimens.CardContentPadding)) {
                    Text(
                        stringResource(R.string.maple_account_payment_transfer_amount, transfer.amount, transfer.network),
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Text(transfer.address, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            MapleSecondaryButton(
                text = stringResource(R.string.maple_account_payment_copy_address),
                onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", transfer.address))) } },
                modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding).fillMaxWidth(),
            )
        }
        MapleInlineError(message = store.payError)
        if (payment.paymentUrl != null) {
            MaplePrimaryButton(
                text = stringResource(R.string.maple_account_payment_open_cashier),
                onClick = { onPayment(payment) },
                modifier = Modifier.padding(MapleDimens.CardContentPadding).fillMaxWidth(),
            )
        }
    }
    MaplePaymentCheckCard(
        check = store.check,
        status = status,
        onCheck = { store.checkResult(fromUser = true) },
        onDone = onDismiss,
    )
    // 未决订单也要能退出付款页：放弃这笔订单后回到金额与方式选择；已结束的订单直接继续充值。
    MapleCrossfade(state = store.hasUnresolvedOrder, modifier = Modifier.fillMaxWidth()) { unresolved ->
        MapleSecondaryButton(
            text = stringResource(if (unresolved) R.string.maple_account_payment_abandon else R.string.maple_account_payment_new),
            onClick = { if (unresolved) confirmAbandon = true else store.newPayment() },
            enabled = !store.busy,
            modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal).fillMaxWidth(),
        )
    }
    GlassDialog(
        show = confirmAbandon,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_account_payment_abandon_title),
        summary = stringResource(R.string.maple_account_payment_abandon_summary, payment.orderId),
        onDismissRequest = { confirmAbandon = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_account_payment_abandon),
            onCancel = { confirmAbandon = false },
            onConfirm = {
                confirmAbandon = false
                store.abandonOrder()
                onAbandonOrder()
            },
            cancelText = stringResource(R.string.maple_account_payment_abandon_keep),
            destructive = true,
        )
    }
}

/** 编码的是云端返回的扫码内容，不把钱包网页或收银台地址伪装成付款码。 */
internal fun maplePaymentQrMatrix(content: String): BitMatrix {
    require(content.isNotBlank() && content.length <= 2048)
    return QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 512, 512,
        mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 4))
}

@Composable
private fun PaymentQrImage(content: String) {
    val rendered by produceState<Result<ImageBitmap>?>(null, content) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val matrix = maplePaymentQrMatrix(content)
                // 扫码位图始终使用高对比度黑白及完整留白，不随界面主题反色。
                val pixels = IntArray(matrix.width * matrix.height) { index ->
                    if (matrix[index % matrix.width, index / matrix.width]) 0xff000000.toInt() else 0xffffffff.toInt()
                }
                Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(MapleDimens.CardContentPadding), horizontalAlignment = Alignment.CenterHorizontally) {
        MapleCrossfade(state = rendered) { result ->
            when {
                result == null -> MapleLoadingState(text = stringResource(R.string.maple_account_payment_qr_loading))
                result.isFailure -> MapleInlineError(message = stringResource(R.string.maple_account_payment_qr_failed))
                else -> Image(
                    bitmap = result.getOrThrow(),
                    contentDescription = stringResource(R.string.maple_account_payment_qr),
                    modifier = Modifier.widthIn(max = MapleDimens.ButtonHeight * 5).fillMaxWidth().aspectRatio(1f),
                )
            }
        }
        Text(
            text = stringResource(R.string.maple_account_payment_scan),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
        )
    }
}
