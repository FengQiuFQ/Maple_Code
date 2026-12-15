package io.github.mangi.eta.core

import java.util.Locale
import java.util.TimeZone

/** 依赖、社区文件与主题共用地区判断，不需要网络请求或定位权限。 */
internal object DownloadSources {
    const val NPM = "https://registry.npmmirror.com"
    const val PYPI = "https://pypi.tuna.tsinghua.edu.cn/simple"

    val githubPrefixes = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.net/",
        "https://gh.llkk.cc/",
    )

    private val mainlandTimeZones = setOf(
        "Asia/Shanghai", "Asia/Chongqing", "Asia/Harbin", "Asia/Urumqi", "Asia/Kashgar", "PRC",
    )

    fun isMainlandRegion(
        timeZone: String = runCatching { TimeZone.getDefault().id }.getOrDefault(""),
        country: String = runCatching { Locale.getDefault().country }.getOrDefault(""),
    ): Boolean = mainlandTimeZones.any { it.equals(timeZone, ignoreCase = true) } || country.equals("CN", ignoreCase = true)

    /** 仅供公开的 GitHub Raw 文件和源码 ZIP 使用，限制连续失败时的等待时间。 */
    fun publicFiles(direct: String, github: String = direct, mainland: Boolean = isMainlandRegion()): List<String> {
        val mirrors = githubPrefixes.take(2).map { it + github }
        return if (mainland) listOf(mirrors.last(), direct, mirrors.first()) else listOf(direct) + mirrors
    }
}
