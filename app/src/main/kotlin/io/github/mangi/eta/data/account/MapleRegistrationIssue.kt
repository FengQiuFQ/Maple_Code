package io.github.mangi.eta.data.account

import androidx.annotation.StringRes
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings

/** 注册字段和服务端校验失败共用同一套提示。登录仍接受旧密码。 */
internal enum class MapleRegistrationIssue(@StringRes val resId: Int, private val fallback: String) {
    UsernameRequired(R.string.maple_register_username_required, "请输入用户名"),
    UsernameLong(R.string.maple_register_username_long, "用户名最多 20 个字符"),
    PasswordShort(R.string.maple_register_password_short, "密码至少需要 8 个字符"),
    PasswordLong(R.string.maple_register_password_long, "密码最多 128 个字符");

    fun message(): String = AppStrings.get(resId, fallback)

    companion object {
        // 与服务端的 Unicode 码点计数一致。只有用户名去首尾空白，密码按原文提交。
        fun check(username: CharSequence, password: CharSequence): MapleRegistrationIssue? {
            val name = username.trim()
            if (name.isEmpty()) return UsernameRequired
            if (Character.codePointCount(name, 0, name.length) > 20) return UsernameLong
            val length = Character.codePointCount(password, 0, password.length)
            return when {
                length < 8 -> PasswordShort
                length > 128 -> PasswordLong
                else -> null
            }
        }
    }
}
