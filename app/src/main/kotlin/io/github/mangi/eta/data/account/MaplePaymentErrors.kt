package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings

/** 兼容当前支付错误码、旧版翻译键和已填入金额的服务端原文。 */
internal object MaplePaymentErrors {
    fun translate(value: String): String? = when (value) {
        "failed to get the user group", "获取用户分组失败" ->
            AppStrings.get(R.string.maple_service_group_failed, "分组列表加载失败，请重试")
        "user does not exist", "用户不存在" -> AppStrings.get(R.string.maple_service_user_missing, "未找到账户")
        "参数错误" -> AppStrings.get(R.string.maple_service_parameters, "请求参数有误")
        "payment_request_failed", "payment request failed", "payment.start_failed", "failed to start payment", "拉起支付失败" ->
            MapleAccountMessages.paymentRequestFailed()
        "payment_creation_unresolved" -> MapleAccountMessages.paymentCreationUnresolved()
        "payment_view_unavailable" -> MapleAccountMessages.paymentViewUnavailable()
        "payment_amount_limit", "this payment method has an amount limit. adjust the amount or choose another method.",
        "this payment method is not available for the selected amount" ->
            AppStrings.get(R.string.maple_payment_error_amount_limit, "该支付方式不支持当前金额，请调整金额或更换支付方式")
        "payment.amount_too_low", "payment amount is too low", "plan amount is too low", "充值金额过低", "套餐金额过低" ->
            AppStrings.get(R.string.maple_payment_error_amount_low, "支付金额过低，请增加充值数量")
        "invalid payment amount", "invalid top-up amount", "充值数量无效" ->
            AppStrings.get(R.string.maple_payment_error_amount_invalid, "充值金额无效，请重新选择")
        "custom top-up amounts are disabled. select a preset." ->
            AppStrings.get(R.string.maple_payment_error_presets_only, "自定义充值金额已停用，请选择预设金额")
        "payment.method_not_exists", "payment method does not exist", "unsupported payment method", "unsupported payment channel",
        "waffo payment is not enabled", "支付方式不存在", "不支持的支付方式", "不支持的支付渠道", "waffo 支付未启用" ->
            AppStrings.get(R.string.maple_payment_error_method_unavailable, "该支付方式暂不可用，请选择其他方式")
        "native qr payment is unavailable for this method" ->
            AppStrings.get(R.string.maple_payment_error_qr_unavailable, "该支付方式不支持扫码付款，请选择其他方式")
        "payment.not_configured", "payment information has not been configured by administrator", "当前管理员未配置支付信息",
        "payment.stripe_not_configured", "stripe is not configured", "stripe is not configured or key is invalid",
        "payment.webhook_not_configured", "webhook is not configured", "webhook 未配置", "stripe 未配置或密钥无效",
        "payment configuration error", "支付配置错误",
        "waffo pancake configuration is incomplete" ->
            AppStrings.get(R.string.maple_payment_error_configuration, "该支付方式配置有误或不完整，请选择其他方式")
        "payment.callback_error", "callback url configuration error", "回调地址配置错误",
        "payment success redirect url is not in the trusted domain list",
        "payment cancel redirect url is not in the trusted domain list",
        "支付成功重定向url不在可信任域名列表中", "支付取消重定向url不在可信任域名列表中" ->
            AppStrings.get(R.string.maple_payment_error_redirect, "支付返回地址配置有误，请选择其他支付方式")
        "payment.create_failed", "failed to create order", "创建订单失败" ->
            AppStrings.get(R.string.maple_payment_error_order_failed, "创建充值订单失败")
        "topup.not_provided", "payment order number not provided", "order number not provided", "未提供支付单号", "未提供订单号" ->
            AppStrings.get(R.string.maple_payment_error_order_number, "缺少充值订单号")
        "topup.order_not_exists", "top-up order does not exist", "order not found", "topup not found", "充值订单不存在" ->
            AppStrings.get(R.string.maple_payment_error_order_not_found, "未找到这笔充值订单")
        "topup.order_status", "top-up order status error", "topup status invalid", "充值订单状态错误" ->
            AppStrings.get(R.string.maple_payment_error_order_status, "充值订单状态异常，请刷新订单记录")
        "failed to search top-up records", "搜索充值记录失败" ->
            AppStrings.get(R.string.maple_account_orders_failed, "无法读取充值订单")
        "please select a product", "请选择产品" ->
            AppStrings.get(R.string.maple_payment_error_product_required, "请选择充值套餐")
        "product configuration error", "product does not exist", "产品配置错误", "产品不存在",
        "payment.price_id_not_configured", "payment.creem_not_configured", "stripepriceid is not configured for this plan",
        "creemproductid is not configured for this plan", "该套餐未配置 stripepriceid", "该套餐未配置 creemproductid" ->
            AppStrings.get(R.string.maple_payment_error_product_unavailable, "该充值套餐暂不可用，请选择其他套餐")

        "topup.invalid_quota", "invalid top-up quota", "无效的充值额度" ->
            AppStrings.get(R.string.maple_payment_error_quota_invalid, "充值额度无效")
        "top-up quota must be greater than 0", "充值额度必须大于 0" ->
            AppStrings.get(R.string.maple_payment_error_quota_positive, "充值额度必须大于 0")
        "top-up quota exceeds the range the system can represent", "充值额度超出系统可表示范围" ->
            AppStrings.get(R.string.maple_payment_error_quota_too_large, "充值额度超出上限，请减少充值数量")
        "top-up quota limit exceeded", "wallet quota limit exceeded" ->
            AppStrings.get(R.string.maple_payment_error_wallet_limit, "充值后余额将超出上限，请减少充值数量")
        "user.topup_processing", "top-up is processing, please try again later", "充值处理中，请稍后重试" ->
            AppStrings.get(R.string.maple_payment_error_processing, "充值正在处理中，请稍后重试")
        "topup.failed", "top-up failed, please try again later", "充值失败，请稍后重试" ->
            AppStrings.get(R.string.maple_payment_error_topup_failed, "充值失败，请稍后重试")
        "payment.compliance_required",
        "payment, redemption, subscription, and invitation reward features are disabled. the administrator must confirm compliance terms before enabling them.",
        "支付、兑换码、订阅计划和邀请返利功能已禁用。管理员需先确认合规声明后方可启用。" ->
            AppStrings.get(R.string.maple_payment_error_disabled, "支付和兑换功能尚未启用，等待管理员确认服务条款")

        "redemption.not_provided", "redemption code not provided", "未提供兑换码" -> MapleAccountMessages.redeemCodeBlank()
        "redemption.invalid", "invalid redemption code", "无效的兑换码" ->
            AppStrings.get(R.string.maple_payment_error_redeem_invalid, "兑换码无效")
        "redemption.expired", "this redemption code has expired", "redemption code expired", "该兑换码已过期" ->
            AppStrings.get(R.string.maple_payment_error_redeem_expired, "兑换码已过期")
        "redemption.used", "this redemption code has been used", "redemption code already used", "该兑换码已被使用" ->
            AppStrings.get(R.string.maple_payment_error_redeem_used, "兑换码已被使用")
        "redeem.failed", "redemption.failed", "redemption failed, please try again later", "兑换失败，请稍后重试" ->
            AppStrings.get(R.string.maple_payment_error_redeem_failed, "兑换失败，请稍后重试")

        "checkin.disabled", "check-in feature is not enabled", "签到功能未启用" ->
            AppStrings.get(R.string.maple_payment_error_checkin_disabled, "签到功能未启用")
        "checkin.already_today", "already checked in today", "今日已签到" ->
            AppStrings.get(R.string.maple_account_checked_in, "今日已签到")
        "checkin.failed", "check-in failed, please try again later", "签到失败，请稍后重试" ->
            AppStrings.get(R.string.maple_payment_error_checkin_failed, "签到失败，请稍后重试")
        "checkin.quota_failed", "check-in failed: quota update error", "签到失败：更新额度出错" ->
            AppStrings.get(R.string.maple_payment_error_checkin_quota, "签到失败，奖励额度未能到账")
        else -> amountMessage(value)
    }

    private val minimum = Regex("(?:top-up amount cannot be less than|充值数量不能小于) ([0-9]+)")
    private val maximum = Regex("(?:top-up amount cannot exceed|充值数量不能大于) ([0-9]+)")
    private val customRange = Regex("custom top-up amount must be between ([0-9]+) and ([0-9]+)")
    private val customMaximum = Regex("select a preset for top-ups above ([0-9]+)")

    private fun amountMessage(value: String): String? {
        minimum.matchEntire(value)?.groupValues?.get(1)?.toLongOrNull()?.let {
            return MapleAccountMessages.amountBelowMinimum(it)
        }
        maximum.matchEntire(value)?.groupValues?.get(1)?.toLongOrNull()?.let {
            return AppStrings.get(R.string.maple_payment_error_amount_max, "充值数量最多为 %1\$d", it)
        }
        customRange.matchEntire(value)?.destructured?.let { (min, max) ->
            return AppStrings.get(
                R.string.maple_payment_error_amount_range, "自定义充值金额须在 %1\$d 至 %2\$d 之间",
                min.toLongOrNull() ?: return null, max.toLongOrNull() ?: return null,
            )
        }
        customMaximum.matchEntire(value)?.groupValues?.get(1)?.toLongOrNull()?.let {
            return AppStrings.get(R.string.maple_payment_error_preset_above, "充值金额超过 %1\$d 时请选择预设金额", it)
        }
        return null
    }
}
