package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand

/** 仅翻译已知的错误码和固定原文；轮询中的等待、降速由各自的授权流程处理。 */
internal object MapleIdentityErrors {
    fun translate(value: String): String? = when (val key = value.trim().lowercase()) {
        "human_check_required", "please complete the human verification",
        "turnstile token is empty", "cap token is empty", "turnstile token 为空", "cap token 为空",
        "turnstile_token_empty", "cap_token_empty", "turnstile_required", "cap_required" ->
            AppStrings.get(R.string.maple_account_native_check_required, "请完成验证后重试本次操作。")
        "human_check_failed", "human verification failed, please try again",
        "turnstile verification failed, please refresh and try again!", "cap verification failed, please refresh and try again!",
        "turnstile verification failed, please refresh and try again", "cap verification failed, please refresh and try again",
        "turnstile verification failed", "cap verification failed", "turnstile 校验失败，请刷新重试！",
        "turnstile_verification_failed", "cap_verification_failed", "turnstile_failed", "cap_failed" ->
            AppStrings.get(R.string.maple_account_native_check_failed, "验证未完成，点击重试重新验证。")
        "human_check_unavailable", "turnstile_unavailable", "cap_unavailable", "verification is temporarily unavailable",
        "human verification is temporarily unavailable, please try again later" ->
            AppStrings.get(R.string.maple_account_native_check_unavailable, "验证服务暂未响应，请稍后重试。")
        "attestation_failed" -> AppStrings.get(R.string.maple_identity_device_check_failed, "设备验证未通过，请重新验证")
        "attestation_unavailable" -> AppStrings.get(R.string.maple_identity_device_check_unavailable, "设备验证服务暂不可用，请稍后重试")
        "attestation_rate_limited" -> AppStrings.get(R.string.maple_identity_device_check_limit, "设备验证过于频繁，请稍后重试")

        "app_device_invalid", "device authorization is invalid or has expired.", "device authorization is invalid or has expired" ->
            AppStrings.get(R.string.maple_identity_device_invalid, "设备授权无效或已过期，请重新发起浏览器登录")
        "app_device_access_denied" -> AppStrings.get(R.string.maple_account_device_denied, "本次浏览器登录已被拒绝，可重新发起登录")
        "app_device_expired_token" -> AppStrings.get(R.string.maple_account_device_expired, "本次登录已过期，请重新发起浏览器登录")
        "app_token_proof_access_denied" -> AppStrings.get(R.string.maple_account_proof_denied, "本次浏览器验证已被拒绝，可重新发起验证")
        "app_token_proof_expired_token" -> AppStrings.get(R.string.maple_account_proof_expired, "本次验证已过期，请重新发起浏览器验证")
        "app_token_proof_cancelled" -> AppStrings.get(R.string.maple_account_proof_cancelled, "本次浏览器验证已取消，可重新发起验证")

        "this device's api key is disabled, expired, exhausted or deleted" ->
            AppStrings.get(R.string.maple_identity_key_inactive, "此设备的密钥已停用、过期、额度用尽或已删除，请在控制台查看密钥状态")
        "api key changed; refresh before continuing" -> MapleAccountMessages.bindingError("token_credential_changed")
        "maximum number of api keys reached" -> MapleAccountMessages.bindingError("token_limit_reached")
        "token.exhausted", "token_exhausted" -> MapleAccountMessages.bindingError("insufficient_quota")
        "token.expired", "this token has expired" -> MapleAccountMessages.bindingError("token_expired")
        "token_create_verification_invalid", "api key verification mode must be auto, on or off" ->
            AppStrings.get(R.string.maple_identity_key_mode, "密钥验证设置无效，请在控制台检查验证方式")
        "token_create_verification_conflict", "api key verification preferences changed; reload and try again" ->
            AppStrings.get(R.string.maple_identity_key_changed, "密钥验证设置已变化，请重新同步")
        "token_create_verification_unavailable", "this account has no available api key verification factor" -> AppStrings.get(
            R.string.maple_account_token_verification_unavailable,
            "该账户当前没有可用的验证方式。请在 %1\$s 账户安全设置中配置后重试。",
            MapleBrand.SERVICE_NAME,
        )
        "sign in again to manage api key verification" -> MapleAccountMessages.sessionExpired()

        "security_proof_required", "auth_verification_required", "additional verification required",
        "additional verification is required for this api key operation" ->
            AppStrings.get(R.string.maple_identity_proof_required, "请先验证身份，再继续本次操作")
        "security_proof_invalid", "security verification is no longer valid. please verify again." ->
            AppStrings.get(R.string.maple_identity_proof_invalid, "身份验证已失效，请重新验证")
        "security_proof_expired", "security verification has expired. please verify again.", "auth_flow_invalid", "verification flow expired" ->
            AppStrings.get(R.string.maple_identity_proof_expired, "身份验证已过期，请重新验证")
        "security_proof_consumed", "this verification has already been used. please verify again." ->
            AppStrings.get(R.string.maple_identity_proof_consumed, "本次验证结果已使用，请重新验证")
        "security_proof_scope_mismatch", "verification does not match this action.",
        "security_proof_context_mismatch", "verification does not match this action's details. please verify again." ->
            AppStrings.get(R.string.maple_identity_proof_mismatch, "验证结果与本次操作不符，请重新验证")
        "security_proof_method_mismatch", "this verification method is not allowed for this action." ->
            AppStrings.get(R.string.maple_identity_method_mismatch, "本次操作不支持该验证方式，请选择其他方式")
        "security_context_invalid", "the action details are invalid." ->
            AppStrings.get(R.string.maple_identity_context_invalid, "本次操作的验证信息无效，请重新发起操作")
        "security_action_forbidden", "you do not have permission to perform this action." ->
            AppStrings.get(R.string.maple_service_forbidden, "当前账户没有此操作权限")
        "security_method_unavailable", "this verification method is currently unavailable." ->
            AppStrings.get(R.string.maple_identity_method_unavailable, "该验证方式暂不可用，请选择其他方式或稍后重试")
        "the current sign-in method does not support security verification" ->
            AppStrings.get(R.string.maple_identity_login_method, "当前登录方式不支持身份验证，请使用其他方式登录")
        "security_verification_flow_required", "this verification method requires its dedicated verification flow." ->
            AppStrings.get(R.string.maple_identity_flow_required, "请通过该验证方式的专用入口完成验证")
        "security_verification_failed", "verification failed. please try again.", "passkey.verify_failed",
        "passkey verification failed, please try again or contact administrator" ->
            AppStrings.get(R.string.maple_identity_verification_failed, "身份验证未通过，请重试")
        "security_verification_locked", "two-factor authentication is temporarily locked." ->
            AppStrings.get(R.string.maple_identity_two_factor_locked, "两步验证已暂时锁定，请稍后重试")
        "twofa_code_invalid", "the authenticator code is incorrect." ->
            AppStrings.get(R.string.maple_identity_two_factor_invalid, "身份验证器中的验证码不正确，请重新输入")
        "twofa.code_invalid", "verification code or backup code is incorrect" ->
            AppStrings.get(R.string.maple_identity_two_factor_backup, "验证码或备用码不正确，请重新输入")
        "twofa_setup_invalid", "the two-factor setup has expired or changed. start setup again." ->
            AppStrings.get(R.string.maple_identity_two_factor_setup, "两步验证设置已过期或变更，请重新设置")
        "twofa_already_enabled", "two-factor authentication is already enabled.", "twofa.already_exists", "user already has 2fa configured" ->
            AppStrings.get(R.string.maple_identity_two_factor_enabled, "该账户已开启两步验证")
        "twofa_not_enabled", "two-factor authentication is not enabled.", "twofa.not_enabled", "user has not enabled 2fa" ->
            AppStrings.get(R.string.maple_identity_two_factor_disabled, "该账户尚未开启两步验证")

        "passkey_not_found", "no passkey is registered." ->
            AppStrings.get(R.string.maple_identity_passkey_missing, "该账户尚未设置通行密钥")
        "passkey authentication is disabled." -> AppStrings.get(R.string.maple_identity_passkey_disabled, "通行密钥验证已停用，请选择其他验证方式")
        "passkey_rp_id_invalid", "passkey.rp_id_invalid", "invalid passkey domain. enter a domain without a scheme, port, path or wildcard." ->
            AppStrings.get(R.string.maple_identity_passkey_domain_invalid, "通行密钥的域名无效，请选择其他验证方式")
        "passkey_rp_id_unavailable", "passkey.rp_id_unavailable",
        "this passkey domain is not available on this website. use its original website or another verification method." ->
            AppStrings.get(R.string.maple_identity_passkey_domain, "此站点不支持该通行密钥，请在原站点验证或选择其他方式")
        "invalid passkey verification request", "invalid passkey login state", "passkey.login_abnormal", "passkey login status is abnormal" ->
            AppStrings.get(R.string.maple_identity_passkey_invalid, "通行密钥验证请求无效，请重新验证")
        "passkey.create_failed", "unable to create passkey credential", "unable to create the passkey credential" ->
            AppStrings.get(R.string.maple_identity_passkey_create, "通行密钥创建失败，请重试")

        "oauth_account_mismatch", "the oauth account does not match the account linked to your profile." ->
            AppStrings.get(R.string.maple_identity_oauth_mismatch, "此次登录的第三方账号与已绑定的账号不一致，请切换账号后重试")
        "account_already_bound", "this external account is already bound.", "oauth.already_bound",
        "oauth.account_used", "this account has been bound to another user" ->
            AppStrings.get(R.string.maple_identity_oauth_bound, "该第三方账号已绑定")
        "oauth.user_banned", "this user account is disabled." -> AppStrings.get(R.string.maple_service_user_disabled, "该账户已停用")
        "oauth.user_deleted", "user has been deleted" -> AppStrings.get(R.string.maple_identity_oauth_deleted, "该账户已删除")
        "oauth.state_invalid", "state parameter is empty or mismatched" -> MapleAccountMessages.oauthStateMismatch()
        "oauth.invalid_code", "invalid authorization code" -> AppStrings.get(R.string.maple_identity_oauth_invalid_code, "授权码无效，请重新登录")
        "oauth.unknown_provider", "unknown oauth provider", "custom_oauth.not_found", "custom oauth provider not found" ->
            AppStrings.get(R.string.maple_identity_oauth_unknown, "找不到该第三方登录方式，请选择其他方式")
        "access_denied", "the user has denied your application access." ->
            AppStrings.get(R.string.maple_identity_oauth_denied, "第三方登录授权已被拒绝，请重新授权或选择其他方式")
        "github login and registration has not been enabled by administrator" -> MapleAccountMessages.oauthUnavailable("GitHub")
        else -> MapleAccountMessages.bindingError(key) ?: oauthMessage(key)
    }

    // 服务端可能同时发模板 message_key 和填入提供方名称的 message。
    private val provider = Regex("""\b(github|discord|linux do|oidc)\b|\{\{\.provider\}\}""")

    private fun oauthMessage(key: String): String? = when (provider.replace(key, "{{provider}}")) {
        "oauth.not_enabled", "{{provider}} login and registration has not been enabled by administrator" ->
            AppStrings.get(R.string.maple_identity_oauth_disabled, "该第三方登录方式尚未启用，请选择其他方式")
        "oauth.token_failed", "failed to get token from {{provider}}, please check settings" ->
            AppStrings.get(R.string.maple_identity_oauth_token, "未能获取第三方登录凭证，请重新授权")
        "oauth.user_info_empty", "oauth.get_user_error", "{{provider}} returned empty user info, please check settings", "failed to get user information" ->
            AppStrings.get(R.string.maple_identity_oauth_profile, "未能获取第三方账号信息，请重新登录")
        "oauth.connect_failed", "unable to connect to {{provider}} server, please try again later" ->
            AppStrings.get(R.string.maple_identity_oauth_connection, "暂时连不上第三方登录服务，请稍后重试")
        "this {{provider}} account has already been bound" -> AppStrings.get(R.string.maple_identity_oauth_bound, "该第三方账号已绑定")
        "oauth.not_auto_linked",
        "this {{provider}} account cannot be linked to an existing account automatically, please sign in or register another way and then link {{provider}} in account settings" ->
            AppStrings.get(R.string.maple_identity_oauth_link, "该第三方账号未能自动绑定，请用其他方式登录或注册后，在账户设置中绑定")
        else -> null
    }
}
