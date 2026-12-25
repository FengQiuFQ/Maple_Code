package io.github.mangi.eta.data.t3

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.update.AppLatestRelease
import io.github.mangi.eta.data.update.AppUpdateChecker
import io.github.mangi.eta.data.update.AppUpdateSource
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 解析 T3「检查更新」应答（请求参数 ver = 当前版本号），与 T3 接口文档和 Maple 检测的处理一致：
 * - code 200：后台版本与当前版本不一致，有新版本。ver 是最新版本的展示名（如 v2.0），
 *   version 是用于比较的版本号（如 2.0.0），缺一个时用另一个补；uplog 是更新公告，upurl 是下载地址。
 * - code 201 且提示“已是最新版”：当前已是最新。T3 的其他错误（签名有误、接口未开启……）同样用 201，
 *   按失败处理并带出原因，由调用方改查 GitHub。
 * 版本号可能带 v 前缀、构建后缀或文字（如“v2.9.7 正式版”），比较时只取其中的数字版本号；
 * 比当前版本旧或相同（例如内测号高于后台登记的版本）时不提示。
 * 下载地址没配或不是网页地址时不拦下更新提示，改为打开官方 Telegram 频道（与 Maple 检测一致）。
 */
internal fun parseT3Update(reply: T3Reply, currentVersion: String): AppLatestRelease? {
    if (reply.code == 201 && T3_LATEST_PHRASES.any(reply.message::contains)) return null
    if (!reply.successful) throw IOException(reply.message.ifBlank { invalidT3Response() })
    val label = reply.json.optString("ver").trim()
    val number = reply.json.optString("version").trim()
    val comparison = t3VersionIn(number) ?: t3VersionIn(label) ?: throw IOException(invalidT3Response())
    if (!AppUpdateChecker.isNewer(comparison, currentVersion)) return null
    return AppLatestRelease(
        version = label.ifBlank { number },
        comparisonVersion = comparison,
        url = t3DownloadUrl(reply.json.optString("upurl")),
        notes = reply.json.optString("uplog").trim(),
        source = AppUpdateSource.T3,
    )
}

/**
 * 下载地址：能作为网页打开时使用（后台漏写协议时补 https://）；没配、不是 http(s) 地址、带账号密码，
 * 或主机不像真实域名 / IP（例如后台占位写的 "123"）时改为官方 Telegram 频道，用户仍能拿到新版本。
 */
internal fun t3DownloadUrl(raw: String): String {
    val text = raw.trim()
    if (text.isEmpty()) return MapleBrand.TELEGRAM_CHANNEL_URL
    val candidate = if ("://" in text) text else "https://$text"
    val parsed = candidate.toHttpUrlOrNull()
    val usable = parsed != null &&
        parsed.username.isEmpty() && parsed.password.isEmpty() &&
        ('.' in parsed.host || ':' in parsed.host)
    return if (usable) candidate else MapleBrand.TELEGRAM_CHANNEL_URL
}

/** 仅当本次成功读到 StrongUpdate = 1 时强制；未配置或读取失败时允许稍后更新。 */
internal fun parseT3StrongUpdate(reply: T3Reply?): Boolean =
    reply?.successful == true && reply.message.trim() == "1"

/** 版本查询失败时仅复用版本信息，不继承缓存中的强制状态。 */
internal suspend fun resolveT3Update(
    strongUpdate: T3Reply?,
    cached: AppLatestRelease?,
    checkVersion: suspend () -> AppLatestRelease?,
): AppLatestRelease? {
    val release = try {
        checkVersion()
    } catch (failure: IOException) {
        cached ?: throw failure
    }
    return release?.copy(mandatory = parseT3StrongUpdate(strongUpdate))
}

/** T3 后台在客户端版本与后台一致时返回的提示（文档为“已是最新版”），兼容几种常见写法。 */
private val T3_LATEST_PHRASES = listOf("已是最新", "已经是最新", "无更新", "无需更新", "没有新版本")

/** 版本文字里的数字版本号（去掉 v 前缀、构建类型后缀与构建元数据）；没有数字时为 null。 */
private val T3_VERSION = Regex("""\d+(?:\.\d+)*""")

private fun t3VersionIn(text: String): String? = T3_VERSION.find(text)?.value

private fun invalidT3Response(): String =
    AppStrings.get(R.string.maple_t3_invalid_response, "验证服务返回的数据格式错误")

/** Resolve sources sequentially so a GitHub result never flashes before an available T3 update. */
internal suspend fun preferredAppUpdate(
    t3: suspend () -> AppLatestRelease?,
    github: suspend () -> AppLatestRelease,
): AppLatestRelease = try {
    t3()
} catch (_: IOException) {
    null
} ?: github()
