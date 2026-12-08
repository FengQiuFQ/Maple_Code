package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.core.MapleBrand
import java.net.URI
import java.net.URISyntaxException

/** 只在账户站点的支付完成页退出网页；订单状态仍由账户接口核对。 */
internal fun isMaplePaymentReturn(target: String): Boolean {
    val uri = try {
        URI(target)
    } catch (_: URISyntaxException) {
        return false
    }
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.rawUserInfo == null &&
        uri.host.equals(accountOrigin.host, ignoreCase = true) &&
        uri.httpsPort() == accountOrigin.httpsPort() &&
        uri.rawPath == "/app/payment-done"
}

private val accountOrigin = URI(MapleBrand.ACCOUNT_BASE_URL)

private fun URI.httpsPort(): Int = if (port == -1) 443 else port
