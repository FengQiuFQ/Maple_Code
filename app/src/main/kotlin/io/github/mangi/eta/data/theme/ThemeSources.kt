package io.github.mangi.eta.data.theme

import java.util.Locale
import java.util.TimeZone
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 内置来源与自定义来源地址的规则。 */
internal object ThemeSources {
    const val FINASU_CATALOG = "https://folk.mysqil.com/api/themes"
    const val FINASU_HOMEPAGE = "https://github.com/LyraVoid/FinaSU"
    const val SUKISU_HOMEPAGE = "https://github.com/SukiSU-Nova/SukiSU-Nova"
    const val SUKISU_CATALOG_FILE = "catalog.json"

    const val SUKISU_INTERNATIONAL = "https://themes.oddnexus.top/"

    /** 中国大陆镜像，按失败转移顺序；最后一个使用私有根证书，只作最后备用。 */
    val SUKISU_MAINLAND = listOf(
        "https://themes.neko.shirkneko.top:8443/",
        "https://themes.zako.shirkneko.top:20005/",
        "https://themes.shirkneko.top:41112/",
    )

    private val mainlandTimeZones = setOf(
        "Asia/Shanghai",
        "Asia/Chongqing",
        "Asia/Harbin",
        "Asia/Urumqi",
        "Asia/Kashgar",
        "PRC",
    )

    /** 镜像站点根，按地区排序：大陆且未走 VPN 时大陆镜像在前，否则国际镜像在前。 */
    fun sukisuMirrorBases(mainland: Boolean): List<String> =
        if (mainland) SUKISU_MAINLAND + SUKISU_INTERNATIONAL else listOf(SUKISU_INTERNATIONAL) + SUKISU_MAINLAND

    fun isMainlandRegion(
        timeZone: String = runCatching { TimeZone.getDefault().id }.getOrDefault(""),
        country: String = runCatching { Locale.getDefault().country }.getOrDefault(""),
    ): Boolean = mainlandTimeZones.any { it.equals(timeZone, ignoreCase = true) } || country.equals("CN", ignoreCase = true)

    fun builtIns(mainland: Boolean): List<ThemeSource> = listOf(
        ThemeSource(
            id = ThemeSource.FINASU_ID,
            name = "FinaSU",
            dialect = ThemeCatalogDialect.FINASU,
            urls = listOf(FINASU_CATALOG),
            builtIn = true,
            homepage = FINASU_HOMEPAGE,
        ),
        ThemeSource(
            id = ThemeSource.SUKISU_NOVA_ID,
            name = "SukiSU Nova",
            dialect = ThemeCatalogDialect.SUKISU,
            urls = sukisuMirrorBases(mainland).map { it + SUKISU_CATALOG_FILE },
            builtIn = true,
            homepage = SUKISU_HOMEPAGE,
        ),
    )

    /** 校验自定义目录地址：HTTPS、无用户信息、无片段；返回规范化后的地址。 */
    fun validateCustomUrl(raw: String): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull()
            ?: throw ThemeStoreException(ThemeFailureReason.SOURCE_URL_INVALID, raw.trim().take(200))
        if (!url.isHttps) throw ThemeStoreException(ThemeFailureReason.SOURCE_URL_INVALID, "HTTPS required")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw ThemeStoreException(ThemeFailureReason.SOURCE_URL_INVALID, "URL contains credentials")
        }
        if (url.fragment != null) throw ThemeStoreException(ThemeFailureReason.SOURCE_URL_INVALID, "URL contains a fragment")
        return url
    }

    /** SukiSU 方言目录所在“站点根”：目录文件所在的目录，设备令牌按它申请。 */
    fun sukisuBaseFor(catalogUrl: HttpUrl): String = (catalogUrl.resolve("./") ?: catalogUrl).toString()

    fun customId(url: String): String = "custom-" + ThemeHash.short(url)
}

/** `filesDir/themes/sources.json`：当前来源与自定义来源。 */
@Serializable
internal data class ThemeSourcesFile(
    val selected: String = ThemeSource.FINASU_ID,
    val custom: List<CustomThemeSource> = emptyList(),
)

/** 自定义来源；[deviceAccess] 为 true 时该站点要求 SukiSU 设备令牌（添加时收到 401 才会置位）。 */
@Serializable
internal data class CustomThemeSource(
    val source: ThemeSource,
    val deviceAccess: Boolean = false,
)
