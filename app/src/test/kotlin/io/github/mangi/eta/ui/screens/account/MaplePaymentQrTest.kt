package io.github.mangi.eta.ui.screens.account

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Test

class MaplePaymentQrTest {
    @Test
    fun paymentQrRoundTripsTheExactCloudPayloadWithItsQuietZone() {
        listOf("https://qr.alipay.com/fixture123", "weixin://wxpay/bizpayurl?pr=fixture", "T-native-payment-address").forEach { payload ->
            val matrix = maplePaymentQrMatrix(payload)
            val pixels = IntArray(matrix.width * matrix.height) { index ->
                if (matrix[index % matrix.width, index / matrix.width]) 0xff000000.toInt() else 0xffffffff.toInt()
            }
            val source = RGBLuminanceSource(matrix.width, matrix.height, pixels)
            assertEquals(payload, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
            assertEquals(0xffffffff.toInt(), pixels.first())
            assertEquals(0xffffffff.toInt(), pixels.last())
        }
    }
}
