package io.github.mangi.eta.data.account

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MaplePaymentReceiptTest {
    private val credentials = MapleCredentials(7, "access", "session", 0)
    private val method = MapleTopUpMethod("alipay", "Alipay", MapleTopUpKind.Epay, 1)

    @Test
    fun nativeCloudReceiptReturnsItsExactQrAndCheckoutWithoutOpeningAWalletPage() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/pay", """{"order_id":"T1","kind":"topup","amount":"10.25","currency":"CNY",
                "payment_method":"alipay","status":"pending","action":"redirect","ticket":"order-only-ticket",
                "checkout_url":"https://mapleai.dev/app/payment/checkout?ticket=opaque","qr_code":"https://qr.alipay.com/fixture"}""")
            val payment = server.api().createTopUpPayment(credentials, method, 10) as MapleTopUpPayment.Native
            assertEquals("T1", payment.orderId)
            assertEquals("https://qr.alipay.com/fixture", payment.qrCode)
            assertEquals("https://mapleai.dev/app/payment/checkout?ticket=opaque", payment.paymentUrl)
            assertEquals("10.25", payment.amount)
            assertEquals("CNY", payment.currency)
            assertFalse(payment.toString().contains("ticket"))
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun nativeQrOnlyAndTransferReceiptsDoNotNeedAWebsiteLink() {
        val qr = parse("""{"order_id":"Q1","amount":"20.00","currency":"CNY","qr_code":"weixin://wxpay/bizpayurl?pr=fixture"}""")
        assertNull(qr.paymentUrl)
        assertEquals("weixin://wxpay/bizpayurl?pr=fixture", qr.qrCode)
        val usdt = parse("""{"order_id":"U1","amount":"10.00","currency":"CNY",
            "usdt":{"amount":"1.400001","network":"TRC20","address":"T-fixture","expires_at":2000000000}}""")
        assertEquals("1.400001", usdt.transfer?.amount)
        assertEquals("TRC20", usdt.transfer?.network)
        assertEquals("T-fixture", usdt.transfer?.address)
    }

    @Test
    fun missingOrMalformedPaymentInstructionsRetainTheOrderForReconciliation() {
        listOf("", "\"checkout_url\":\"javascript:alert(1)\",", "\"checkout_url\":\"https://user:secret@example.test/pay\",").forEach { fields ->
            try {
                parse("""{${fields}"order_id":"T-existing","amount":"10","currency":"CNY","ticket":"ticket"}""")
                fail("Malformed payment instructions must not become a wallet page")
            } catch (failure: MapleApiException) {
                assertEquals("T-existing", failure.paymentOrderId)
            }
        }
    }

    @Test
    fun presetsAndCustomBoundsComeOnlyFromTheCloud() {
        val info = MapleAccountWire.topUpInfo(requireNotNull(MapleAccountWire.root("""{
            "enable_online_topup":true,"pay_methods":[{"type":"alipay","name":"Alipay"}],"min_topup":1,
            "amount_options":[10,30,480],"custom_amount_max":10}""")), null)
        assertEquals(listOf(10L, 30L, 480L), info.presets.map { it.amount })
        assertTrue(info.allowsAmount(method, 1))
        assertTrue(info.allowsAmount(method, 10))
        assertTrue(info.allowsAmount(method, 480))
        assertFalse(info.allowsAmount(method, 11))
        assertFalse(info.allowsAmount(method, 500))
        assertFalse(info.allowsAmount(method, 0))
        assertTrue(MapleAccountWire.topUpInfo(requireNotNull(MapleAccountWire.root("""{"amount_options":[]}""")), null).presets.isEmpty())
    }

    private fun parse(data: String): MapleTopUpPayment.Native = MapleAccountWire.epayPayment(
        requireNotNull(MapleAccountWire.root("""{"success":true,"data":$data}""")),
    ) as MapleTopUpPayment.Native
}
