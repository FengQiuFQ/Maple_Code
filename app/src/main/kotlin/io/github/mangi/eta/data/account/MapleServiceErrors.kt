package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** 只处理展示文案，调用方仍用响应中的原始状态码、业务码和数据决定下一步。 */
internal object MapleServiceErrors {
    private val validation = Regex("""field validation for ['"](\w+)['"] failed on the ['"](\w+)['"] tag""")
    private val machineCode = Regex("[a-zA-Z][a-zA-Z0-9]*(?:[._:-][a-zA-Z0-9]+)+|[A-Z][A-Z0-9]{2,}|[0-9]+")
    private val internalDetail = Regex(
        """(?i)(?:\{\{|<html|<!doctype|field validation for|key: ['"]user\.|bearer\s|\bsk-[a-z0-9_-]{8,}|(?:access_token|refresh_token|password|authorization|api[_-]?key|cookie)\s*[:=]|\bat \S+\([^)]*:\d+\)|sqlstate)""",
    )

    fun translate(code: String?, message: String?): String? {
        val key = code?.trim()?.lowercase()
        val text = message?.trim()?.lowercase()
        // 这些错误码包含不同原因，字段校验和具体政策提示比总类更准确。
        return when (key) {
            "email_address_rejected", "password_policy_rejected", "invalid_parameters", "invalid_request",
            "validation_error", "invalid_input", "payment_request_failed" -> text?.let(::known) ?: known(key)
            else -> key?.let(::known) ?: text?.let(::known)
        }
    }

    fun describe(code: String?, message: String?, status: Int = 0): String =
        translate(code, message) ?: readable(message) ?: when {
            status in 400..599 -> MapleAccountMessages.http(status)
            else -> MapleAccountMessages.requestFailed()
        }

    fun readable(message: String?): String? = message?.trim()?.takeIf {
        it.isNotBlank() && it.length <= 1024 && !it.equals("error", true) && !it.equals("success", true) &&
            !it.startsWith('{') && !it.startsWith('[') && !machineCode.matches(it) && !internalDetail.containsMatchIn(it)
    }

    fun network(error: IOException): String = when (error) {
        is UnknownHostException -> AppStrings.get(R.string.maple_service_dns, "服务器地址解析失败，请检查网络设置")
        is InterruptedIOException -> AppStrings.get(R.string.maple_service_timeout, "请求超时，请检查网络后重试")
        is SSLException -> AppStrings.get(R.string.maple_service_tls, "与服务器建立安全连接失败")
        else -> AppStrings.get(R.string.maple_service_connection, "连接服务器失败，请检查网络后重试")
    }

    private fun known(value: String): String? {
        if (value.isEmpty()) return null
        if ("field validation for" in value) {
            val errors = validation.findAll(value).mapNotNull { match ->
                val (field, tag) = match.destructured
                when (field) {
                    "username" -> when (tag) {
                        "max" -> MapleRegistrationIssue.UsernameLong.message()
                        "required", "min" -> MapleRegistrationIssue.UsernameRequired.message()
                        else -> null
                    }
                    "password" -> when (tag) {
                        "min", "required" -> MapleRegistrationIssue.PasswordShort.message()
                        "max" -> MapleRegistrationIssue.PasswordLong.message()
                        else -> null
                    }
                    "email" -> invalidEmail()
                    "verificationcode" -> invalidCode()
                    else -> null
                }
            }.distinct().joinToString("\n")
            return errors.ifEmpty { invalidInput() }
        }
        return when (value) {
            "invalid parameters", "invalid_parameters", "invalid_request", "invalid request", "bad request" ->
                AppStrings.get(R.string.maple_service_parameters, "请求参数有误")
            "invalid input", "invalid input {{error}}", "invalid_input", "validation_error" -> invalidInput()
            "username already exists or has been deleted", "username already exists", "username_taken", "username_exists" ->
                AppStrings.get(R.string.maple_register_username_taken, "该用户名已被使用或曾被删除，请换一个用户名")
            "username_required", "please enter your username" -> MapleRegistrationIssue.UsernameRequired.message()
            "username_too_long" -> MapleRegistrationIssue.UsernameLong.message()
            "password_too_short" -> MapleRegistrationIssue.PasswordShort.message()
            "password_too_long" -> MapleRegistrationIssue.PasswordLong.message()
            "password_policy_rejected", "password must contain between 8 and 128 characters." ->
                AppStrings.get(R.string.maple_register_password_length, "请输入 8–128 个字符的密码")
            "long passwords are unavailable until the password storage upgrade is complete." ->
                AppStrings.get(R.string.maple_register_password_legacy, "服务器升级完成后才能使用长密码")
            "new password must be different from current password" -> AppStrings.get(R.string.maple_service_password_same, "新密码需与当前密码不同")
            "current_password_invalid", "current password is incorrect." -> AppStrings.get(R.string.maple_service_current_password, "当前密码错误")
            "new user registration has been disabled by administrator", "registration_disabled" ->
                AppStrings.get(R.string.maple_account_register_disabled, "Maple_AI 已关闭注册。")
            "password registration has been disabled by administrator, please use third-party account verification" ->
                AppStrings.get(R.string.maple_register_password_disabled, "密码注册已关闭，请使用已关联的账号登录")
            "user registration failed or user id retrieval failed" -> AppStrings.get(R.string.maple_register_incomplete, "注册结果尚未确认，请先尝试登录")
            "failed to generate default token", "failed to create default token" ->
                AppStrings.get(R.string.maple_register_default_key, "账户已创建，默认密钥创建失败，请登录后同步模型")
            "password login has been disabled by administrator", "password_login_disabled" ->
                AppStrings.get(R.string.maple_account_sign_in_disabled, "Maple_AI 已关闭密码登录，请在 Maple_AI 网站登录。")
            "auth_invalid_credentials", "invalid_credentials", "username or password is incorrect" ->
                AppStrings.get(R.string.maple_service_invalid_credentials, "用户名或密码错误")
            "username or password is incorrect, or user has been banned" ->
                AppStrings.get(R.string.maple_service_credentials, "用户名或密码错误，或账户已停用")
            "email verification is enabled, please enter email address and verification code" ->
                AppStrings.get(R.string.maple_service_email_required, "请输入邮箱和验证码")
            "email_already_taken", "email address is already in use", "this email address is already in use." ->
                AppStrings.get(R.string.maple_service_email_taken, "该邮箱已被使用")
            "email_address_rejected", "invalid_email", "please enter a valid email address", "invalid email address" -> invalidEmail()
            "this email address is not allowed by the administrator's email policy." ->
                AppStrings.get(R.string.maple_service_email_restricted, "暂不支持该邮箱，请换一个邮箱地址")
            "email_binding_delivery_failed", "verification email could not be sent. start email verification again.", "failed to send email" ->
                AppStrings.get(R.string.maple_service_email_delivery, "验证邮件发送失败，请重新获取验证码")
            "email_binding_resend_wait", "please wait before requesting another verification code." ->
                AppStrings.get(R.string.maple_service_email_wait, "请稍后再获取验证码")
            "email_binding_locked", "too many incorrect codes. start email verification again." ->
                AppStrings.get(R.string.maple_service_email_locked, "验证码错误次数过多，请重新获取")
            "email_binding_code_invalid", "email verification code is incorrect.", "verification code is incorrect or has expired",
            "incorrect verification code", "invalid_verification_code" -> invalidCode()
            "auth_token_expired", "auth_session_revoked", "auth_session_required", "auth_unauthorized", "auth_user_invalid",
            "auth_session_not_found", "auth_session_id_required", "login session is invalid", "login session is revoked", "refresh token is invalid",
            "unauthorized, not logged in and no access token provided", "unauthorized, invalid access token", "unauthorized, invalid user info",
            "a dashboard login session is required", "unauthorized" -> MapleAccountMessages.sessionExpired()
            "auth_session_mismatch", "account_security_state_changed", "login session does not match the expected session" ->
                AppStrings.get(R.string.maple_service_session_changed, "登录状态已变化，请重新登录")
            "auth_refresh_race" -> AppStrings.get(R.string.maple_service_session_busy, "正在刷新登录状态，请稍后重试")
            "auth_session_limit" -> AppStrings.get(R.string.maple_service_session_limit, "登录会话数量已达上限，请在其他设备上退出后重试")
            "auth_session_issuance_limit", "rate_limited", "rate_limit_exceeded", "too_many_requests", "too many requests" -> MapleAccountMessages.rateLimited()
            "auth_internal_error", "database error, please contact the administrator" ->
                AppStrings.get(R.string.maple_service_auth_error, "账户服务暂时不可用，请稍后重试")
            "user.not_found", "user_not_found", "user not found" -> AppStrings.get(R.string.maple_service_user_missing, "未找到账户")
            "auth_user_disabled", "user has been banned" -> AppStrings.get(R.string.maple_service_user_disabled, "该账户已停用")
            "auth_insufficient_privilege", "unauthorized, insufficient privileges", "forbidden" -> AppStrings.get(R.string.maple_service_forbidden, "当前账户没有此操作权限")
            "auth_origin_forbidden" -> AppStrings.get(R.string.maple_service_source_denied, "服务器拒绝了本次请求的来源")
            "get_group_failed", "get_groups_failed", "failed to get user group" -> AppStrings.get(R.string.maple_service_group_failed, "分组列表加载失败，请重试")
            "invalid_group", "group_not_found", "group_unavailable", "group_forbidden" ->
                AppStrings.get(R.string.maple_service_group_unavailable, "当前分组不可用，请重新选择分组")
            "get_models_failed", "failed to get models" -> AppStrings.get(R.string.maple_service_models_failed, "模型列表加载失败，请重试")
            "internal server error", "service unavailable", "bad gateway", "internal_error", "service_unavailable" ->
                AppStrings.get(R.string.maple_service_unavailable, "服务暂时不可用，请稍后重试")
            "request timeout", "gateway timeout", "context deadline exceeded" -> AppStrings.get(R.string.maple_service_timeout, "请求超时，请检查网络后重试")
            else -> MapleIdentityErrors.translate(value) ?: MaplePaymentErrors.translate(value)
        }
    }

    private fun invalidInput() = AppStrings.get(R.string.maple_service_input, "请检查填写的内容后重试")
    private fun invalidEmail() = AppStrings.get(R.string.maple_service_email_invalid, "请输入有效的邮箱地址，最多 50 个字符")
    private fun invalidCode() = AppStrings.get(R.string.maple_service_code_invalid, "验证码有误或已过期")
}
