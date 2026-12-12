package io.github.mangi.eta.data.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaplePaymentErrorsTest {
    @Test
    fun paymentCodesKeepPendingOrdersDistinctFromAmountLimits() {
        assertEquals(MapleAccountMessages.paymentRequestFailed(), translate("payment_request_failed"))
        assertEquals(MapleAccountMessages.paymentCreationUnresolved(), translate("payment_creation_unresolved"))
        assertEquals(MapleAccountMessages.paymentViewUnavailable(), translate("payment_view_unavailable"))
        val limit = "该支付方式不支持当前金额，请调整金额或更换支付方式"
        assertEquals(limit, translate("payment_amount_limit"))
        assertEquals(limit, translate("This payment method has an amount limit. Adjust the amount or choose another method."))
        assertEquals(limit, translate("This payment method is not available for the selected amount"))
    }

    @Test
    fun topUpLimitsKeepTheNumbersInTheRenderedMessage() {
        assertEquals(MapleAccountMessages.amountBelowMinimum(10), translate("Top-up amount cannot be less than 10"))
        assertEquals(MapleAccountMessages.amountBelowMinimum(10), translate("充值数量不能小于 10"))
        assertEquals("充值数量最多为 10000", translate("Top-up amount cannot exceed 10000"))
        assertEquals("自定义充值金额须在 2 至 50 之间", translate("Custom top-up amount must be between 2 and 50"))
        assertEquals("充值金额超过 5 时请选择预设金额", translate("Select a preset for top-ups above 5"))
        assertEquals("充值后余额将超出上限，请减少充值数量", translate("Top-up quota limit exceeded"))
    }

    @Test
    fun redemptionFailureDoesNotGuessTheCodeStatus() {
        assertEquals("兑换失败，请稍后重试", translate("redeem.failed"))
        assertEquals("兑换失败，请稍后重试", translate("Redemption failed, please try again later"))
        assertEquals(MapleAccountMessages.redeemCodeBlank(), translate("redemption.not_provided"))
        assertEquals("兑换码无效", translate("redemption.invalid"))
        assertEquals("兑换码已过期", translate("redemption.expired"))
        assertEquals("兑换码已被使用", translate("This redemption code has been used"))
    }

    @Test
    fun legacyPaymentAndCheckInMessagesUseTheSameTranslationsAsTheirKeys() {
        assertEquals("创建充值订单失败", translate("payment.create_failed"))
        assertEquals("创建充值订单失败", translate("Failed to create order"))
        assertEquals("该支付方式配置有误或不完整，请选择其他方式", translate("Stripe is not configured"))
        assertEquals("签到功能未启用", translate("checkin.disabled"))
        assertEquals("今日已签到", translate("Already checked in today"))
        assertEquals("签到失败，请稍后重试", translate("checkin.failed"))
        assertEquals("签到失败，奖励额度未能到账", translate("Check-in failed: quota update error"))
    }

    @Test
    fun otherMessagesAndMalformedLimitsAreLeftToTheCaller() {
        assertNull(translate("payment_future_error"))
        assertNull(translate("Check-in successful"))
        assertNull(translate("Top-up amount cannot exceed 10.50"))
        assertNull(translate("Custom top-up amount must be between 1 and 20 plus tax"))
        assertNull(translate("Top-up amount cannot exceed 9223372036854775808"))
    }

    private fun translate(value: String) = MaplePaymentErrors.translate(value.trim().lowercase())
}
