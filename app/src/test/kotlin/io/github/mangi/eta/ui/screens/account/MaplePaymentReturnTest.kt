package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.core.MapleBrand
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaplePaymentReturnTest {
    @Test
    fun paymentDoneAtAccountOriginReturnsForOrderVerification() {
        assertTrue(isMaplePaymentReturn("${MapleBrand.ACCOUNT_BASE_URL}/app/payment-done"))
        assertTrue(isMaplePaymentReturn("${MapleBrand.ACCOUNT_BASE_URL}/app/payment-done?trade_no=order-1"))
    }

    @Test
    fun sameOriginPaymentAndAccountPagesKeepLoading() {
        listOf("/app/payment", "/wallet", "/dashboard", "/").forEach { path ->
            assertFalse(path, isMaplePaymentReturn("${MapleBrand.ACCOUNT_BASE_URL}$path"))
        }
    }

    @Test
    fun defaultHttpsPortAndCaseInsensitiveHostAreSameOrigin() {
        assertTrue(isMaplePaymentReturn("https://mapleai.dev:443/app/payment-done?trade_no=order-1"))
        assertTrue(isMaplePaymentReturn("HTTPS://MAPLEAI.DEV/app/payment-done"))
    }

    @Test
    fun otherSchemesAndPortsDoNotFinishPayment() {
        listOf(
            "http://mapleai.dev/app/payment-done",
            "http://mapleai.dev:443/app/payment-done",
            "https://mapleai.dev:444/app/payment-done",
            "https://mapleai.dev:80/app/payment-done",
            "weixin://mapleai.dev/app/payment-done",
        ).forEach { target -> assertFalse(target, isMaplePaymentReturn(target)) }
    }

    @Test
    fun otherHostsAndUserInfoDoNotFinishPayment() {
        listOf(
            "https://api.mapleai.dev/app/payment-done",
            "https://mapleai.dev.example/app/payment-done",
            "https://mapleai.dev@other.example/app/payment-done",
            "https://other.example@mapleai.dev/app/payment-done",
            "https://user:password@mapleai.dev/app/payment-done",
            "https://mapleai.dev./app/payment-done",
        ).forEach { target -> assertFalse(target, isMaplePaymentReturn(target)) }
    }

    @Test
    fun pathMustMatchExactlyWithoutDecodingOrNormalization() {
        listOf(
            "/app/payment-done/",
            "/app/payment-done-extra",
            "/app/Payment-done",
            "/app//payment-done",
            "/app/other/../payment-done",
            "/app/%70ayment-done",
            "/app%2Fpayment-done",
            "/wallet?next=/app/payment-done",
        ).forEach { path -> assertFalse(path, isMaplePaymentReturn("${MapleBrand.ACCOUNT_BASE_URL}$path")) }
    }

    @Test
    fun malformedAndRelativeAddressesDoNotFinishPayment() {
        listOf(
            "",
            "/app/payment-done",
            "//mapleai.dev/app/payment-done",
            "https://mapleai.dev/app/payment-done bad",
            "https://mapleai.dev/app/payment-done%",
            "https:///app/payment-done",
        ).forEach { target -> assertFalse(target, isMaplePaymentReturn(target)) }
    }
}
