package io.github.mangi.eta.data.theme

import android.net.Uri
import io.github.mangi.eta.data.model.AppearanceColorSpec
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceThemeMode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/*
 * 主题商店的共享模型与服务接口。数据层（data/theme）实现 [ThemeStoreService]，
 * 运行时渲染（ui/theme）只读 [ThemeRuntime]，商店界面（ui/screens/settings/theme）只调用接口。
 *
 * 主题包来自两种格式：
 * - FinaSU / FolkPatch 的 `.fpt`（AES-CBC 加密的 ZIP，theme.json + 平铺资源）。
 * - SukiSU Nova 的 `.sukisu`（`SKTH` 头 + AES-GCM 加密的 ZIP，格式 1–6）。
 * 两者在安装时统一换算成 [ThemeManifest]，渲染与界面不再关心原始格式。
 */

/** 主题包的原始格式。 */
@Serializable
enum class ThemePackageFormat { FINASU, SUKISU }

/**
 * 主题包可以单独带背景的页面位置。FinaSU 的分页背景按语义落到 Maple_Code 对应页面：
 * background_home → [HOME]（对话主页），background_system_module → [TOOLS]（工具、技能、MCP 等扩展），
 * background_superuser → [PERMISSIONS]（权限、系统增强、手机操控），background_kernel → [TERMINAL]
 * （终端、Linux 环境、文件），background_settings → [SETTINGS]（设置及其余页面）。
 */
@Serializable
enum class ThemePageSlot { HOME, TOOLS, PERMISSIONS, TERMINAL, SETTINGS }

/** 用户应用主题时可以单独勾选的部分。 */
@Serializable
enum class ThemePart {
    /** 强调色、取色风格、Monet、纯黑与语义色覆盖。 */
    COLORS,

    /** 深色 / 浅色 / 跟随系统。 */
    DARK_MODE,

    /** 主壁纸（静态图，或视频的首帧）及其透明度、暗化、模糊。 */
    WALLPAPER,

    /** 按页面区分的壁纸。 */
    PAGE_WALLPAPERS,

    /** 动态（视频）壁纸，只在对话主页播放。 */
    VIDEO,

    /** 界面字体。 */
    FONT,

    /** 主题自带的背景音乐，应用在前台时播放。 */
    MUSIC,
}

/**
 * 主题自带的背景音乐（FinaSU 的 musicFilename / isAutoPlayEnabled / isLoopingEnabled / musicVolume）。
 * [file] 指向安装目录 `assets/` 下的文件；[autoplay] 是用户没动过开关时的默认状态。
 */
@Serializable
data class ThemeMusicSpec(
    val file: String,
    val volume: Float = DEFAULT_VOLUME,
    val loop: Boolean = true,
    val autoplay: Boolean = true,
) {
    companion object {
        /** 主题没写音量时的默认值：垫在界面下面，不盖过提示音与朗读。 */
        const val DEFAULT_VOLUME = 0.6f
    }
}

/**
 * 包里有、但 Maple_Code 没有对应位置的内容，安装时保留原文件、不应用，详情页列出来。
 * [MUSIC] 只在音乐文件无法播放时出现；能播放的音乐记在 [ThemeManifest.music]。
 */
@Serializable
enum class ThemeExtra { NAV_ICONS, MUSIC, SOUND_EFFECTS, HOME_LAYOUT, CARD_ARTWORK, TITLE_IMAGE, LANGUAGE, APP_ICON }

/** SukiSU Nova 外观覆盖里的语义色（ARGB）；只替换给出的项。 */
@Serializable
data class ThemeColorTokens(
    val accent: Int? = null,
    val onAccent: Int? = null,
    val textPrimary: Int? = null,
    val textSecondary: Int? = null,
    val textDisabled: Int? = null,
    val surface: Int? = null,
    val card: Int? = null,
    val outline: Int? = null,
    val error: Int? = null,
) {
    val isEmpty: Boolean
        get() = listOf(accent, onAccent, textPrimary, textSecondary, textDisabled, surface, card, outline, error)
            .all { it == null }

    /** [other] 中给出的项覆盖本对象。 */
    fun overlay(other: ThemeColorTokens?): ThemeColorTokens = if (other == null) this else ThemeColorTokens(
        accent = other.accent ?: accent,
        onAccent = other.onAccent ?: onAccent,
        textPrimary = other.textPrimary ?: textPrimary,
        textSecondary = other.textSecondary ?: textSecondary,
        textDisabled = other.textDisabled ?: textDisabled,
        surface = other.surface ?: surface,
        card = other.card ?: card,
        outline = other.outline ?: outline,
        error = other.error ?: error,
    )
}

/**
 * 壁纸的图像效果（SukiSU Nova 外观覆盖 image.background）。
 * [brightness] 为 -100..100 的加性偏移，[contrast] 与 [saturation] 为百分比（100 = 原图）。
 */
@Serializable
data class ThemeImageEffects(
    val brightness: Float = 0f,
    val contrast: Float = 100f,
    val saturation: Float = 100f,
) {
    val isIdentity: Boolean get() = brightness == 0f && contrast == 100f && saturation == 100f
}

/**
 * 一套完整外观。普通主题只有 [ThemeManifest.shared]；SukiSU 自适应主题另有 light / dark 两半，
 * 由 [ThemeManifest.resolve] 按当前明暗叠加到 shared 上。所有文件名都指向安装目录 `assets/` 下的文件。
 * 字段为 null 表示“主题包没有指定”，渲染时回落到上一层或应用默认值。
 */
@Serializable
data class ThemeVariant(
    val themeMode: AppearanceThemeMode? = null,
    val monet: Boolean? = null,
    /** 取色种子（ARGB）；null 且 [monet] 为 true 时跟随系统取色。 */
    val keyColor: Int? = null,
    val paletteStyle: AppearancePaletteStyle? = null,
    val colorSpec: AppearanceColorSpec? = null,
    val pureBlack: Boolean? = null,
    val colorTokens: ThemeColorTokens? = null,
    /** 主壁纸图片。 */
    val wallpaper: String? = null,
    /** 动态壁纸视频（mp4 / webm / mkv）。 */
    val video: String? = null,
    /** 视频首帧，安装时提取；用于非主页页面、玻璃取样与预览。 */
    val videoPoster: String? = null,
    val pages: Map<ThemePageSlot, String> = emptyMap(),
    /** 卡片等界面表面的不透明度 0..1。 */
    val surfaceOpacity: Float? = null,
    /** 壁纸遮罩 -1..1：正值叠黑色压暗，负值叠白色提亮，0 为原图。 */
    val dim: Float? = null,
    /** 壁纸模糊半径，单位 dp，0..40。 */
    val blurDp: Float? = null,
    val imageEffects: ThemeImageEffects? = null,
) {
    /** [other] 中非空的项覆盖本对象；pages 按键合并，tokens 逐项合并。 */
    fun overlay(other: ThemeVariant?): ThemeVariant = if (other == null) this else ThemeVariant(
        themeMode = other.themeMode ?: themeMode,
        monet = other.monet ?: monet,
        keyColor = other.keyColor ?: keyColor,
        paletteStyle = other.paletteStyle ?: paletteStyle,
        colorSpec = other.colorSpec ?: colorSpec,
        pureBlack = other.pureBlack ?: pureBlack,
        colorTokens = when {
            colorTokens == null -> other.colorTokens
            else -> colorTokens.overlay(other.colorTokens)
        },
        wallpaper = other.wallpaper ?: wallpaper,
        video = other.video ?: video,
        videoPoster = other.videoPoster ?: videoPoster,
        pages = pages + other.pages,
        surfaceOpacity = other.surfaceOpacity ?: surfaceOpacity,
        dim = other.dim ?: dim,
        blurDp = other.blurDp ?: blurDp,
        imageEffects = other.imageEffects ?: imageEffects,
    )
}

/** 安装后的主题描述，保存在安装目录的 `manifest.json`。 */
@Serializable
data class ThemeManifest(
    val schema: Int = SCHEMA,
    /** 安装标识：商店主题为来源 + 主题 id + 版本的摘要，本地导入为文件内容摘要。 */
    val id: String,
    val format: ThemePackageFormat,
    /** 原始包的格式版本（SukiSU 1–6；FinaSU 记 1）。 */
    val formatVersion: Int = 1,
    val name: String,
    val author: String = "",
    val version: String = "",
    val description: String = "",
    /** 来自商店时的来源 id 与 [StoreTheme.key]；本地导入为 null。 */
    val sourceId: String? = null,
    val storeKey: String? = null,
    val shared: ThemeVariant = ThemeVariant(),
    val light: ThemeVariant? = null,
    val dark: ThemeVariant? = null,
    /** 字体文件（ttf / otf）。 */
    val font: String? = null,
    /** 背景音乐；没有或无法播放时为 null。 */
    val music: ThemeMusicSpec? = null,
    /** 主题要求用壁纸主色作强调色（FinaSU wallpaper_use_color）。 */
    val wallpaperSeed: Boolean = false,
    /** 安装时从主页 / 主壁纸提取的主色（ARGB），供 [wallpaperSeed] 与预览使用。 */
    val seedColor: Int? = null,
    /** 预览图文件（商店预览缓存或包内壁纸缩略图）。 */
    val preview: String? = null,
    /** 主题包能提供的部分；应用面板只列出这些。 */
    val parts: Set<ThemePart> = emptySet(),
    val extras: Set<ThemeExtra> = emptySet(),
    val installedAt: Long = 0L,
    /** 商店条目跨版本不变的 id，旧安装仍可按 storeKey 精确匹配。 */
    val storeEntryId: String? = null,
) {
    val isAdaptive: Boolean get() = light != null || dark != null

    /** 当前明暗下的完整外观。 */
    fun resolve(dark: Boolean): ThemeVariant = shared.overlay(if (dark) this.dark else light)

    companion object {
        const val SCHEMA = 1
    }
}

/** 用户在“当前主题”里对壁纸效果的调整；null 表示沿用主题包的值。 */
@Serializable
data class ThemeAdjustments(
    val surfaceOpacity: Float? = null,
    val dim: Float? = null,
    val blurDp: Float? = null,
    /** 关闭后视频壁纸只显示首帧。 */
    val videoEnabled: Boolean = true,
    /** 背景音乐开关；null 表示沿用主题的自动播放设置。 */
    val musicEnabled: Boolean? = null,
    /** 背景音乐音量 0..1；null 表示沿用主题的音量。 */
    val musicVolume: Float? = null,
)

/** 正在使用的主题：安装目录 + 用户勾选的部分 + 调整。渲染层只读它。 */
data class ThemeRuntime(
    val manifest: ThemeManifest,
    val directory: File,
    val parts: Set<ThemePart>,
    val adjustments: ThemeAdjustments,
) {
    /** 安装目录 `assets/` 下的文件；名字为空、越界或文件不存在时返回 null。 */
    fun file(name: String?): File? = path(name)?.takeIf { it.isFile }

    /** 安装目录 `assets/` 下的路径，不检查文件是否存在（可在主线程调用）；名字为空或越界时返回 null。 */
    fun path(name: String?): File? {
        if (name.isNullOrBlank() || name == "." || name == ".." || '/' in name || '\\' in name) return null
        return File(directory, "assets/$name")
    }

    fun has(part: ThemePart): Boolean = part in parts
}

/** 目录格式：决定怎么解析目录与是否需要设备令牌。 */
@Serializable
enum class ThemeCatalogDialect {
    /** FinaSU：JSON 数组，每项带 download_url / preview_url。 */
    FINASU,

    /** SukiSU Nova：`catalog.json`（schema 1），资源为站点相对路径，请求需设备令牌。 */
    SUKISU,
}

/** 一个主题来源。内置两个：FinaSU（默认）与 SukiSU Nova；用户可另加 HTTPS 自定义来源。 */
@Serializable
data class ThemeSource(
    val id: String,
    val name: String,
    val dialect: ThemeCatalogDialect,
    /** 目录地址；多个时按顺序失败转移。 */
    val urls: List<String>,
    val builtIn: Boolean,
    /** 项目主页，详情里给出链接。 */
    val homepage: String? = null,
) {
    companion object {
        const val FINASU_ID = "finasu"
        const val SUKISU_NOVA_ID = "sukisu_nova"
    }
}

@Serializable
enum class ThemeDeviceType { PHONE, TABLET }

/** 商店里的一个主题条目（已规范化，URL 都是绝对 HTTPS 地址）。 */
@Serializable
data class StoreTheme(
    /** 安装版本标识：来源 id + 主题 id + 版本 + 校验值的摘要；下载状态、已安装判断都按它。 */
    val key: String,
    val sourceId: String,
    val id: String,
    val name: String,
    val author: String,
    val version: String,
    val description: String,
    val deviceType: ThemeDeviceType = ThemeDeviceType.PHONE,
    val tags: List<String> = emptyList(),
    val adaptive: Boolean = false,
    /** 带动态（视频）壁纸。 */
    val dynamic: Boolean = false,
    val previewUrl: String? = null,
    val screenshotUrls: List<String> = emptyList(),
    /** 下载地址，首个为主地址，其余为镜像。 */
    val downloadUrls: List<String> = emptyList(),
    val sha256: String? = null,
    val sizeBytes: Long? = null,
    val downloads: Long? = null,
    val updatedAt: String? = null,
    val license: String? = null,
    val changelog: String? = null,
    val formatVersion: Int? = null,
    /** FinaSU 的来源标注：official / github / third_party。 */
    val origin: String? = null,
)

/** 当前来源的目录状态。 */
sealed interface ThemeCatalogState {
    val sourceId: String

    data class Loading(override val sourceId: String, val cached: List<StoreTheme> = emptyList()) : ThemeCatalogState

    data class Loaded(
        override val sourceId: String,
        val themes: List<StoreTheme>,
        val fetchedAt: Long,
        /** 网络失败、显示的是上次缓存时为 true，[failure] 给出原因。 */
        val fromCache: Boolean = false,
        val failure: ThemeStoreException? = null,
    ) : ThemeCatalogState

    data class Failed(override val sourceId: String, val failure: ThemeStoreException) : ThemeCatalogState
}

/** 一个下载任务的状态（按 [StoreTheme.key]）；完成后从表里移除并出现在已安装列表。 */
sealed interface ThemeDownloadState {
    data object Queued : ThemeDownloadState

    data class Downloading(val doneBytes: Long, val totalBytes: Long) : ThemeDownloadState {
        val fraction: Float? get() = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
    }

    data object Verifying : ThemeDownloadState

    data object Installing : ThemeDownloadState

    data class Failed(val failure: ThemeStoreException) : ThemeDownloadState
}

/** 已安装的主题。 */
data class InstalledTheme(
    val manifest: ThemeManifest,
    val directory: File,
    val sizeBytes: Long,
    val previewFile: File?,
) {
    val id: String get() = manifest.id
}

/** 失败原因分类；界面按它给出本地文案，再附上 [ThemeStoreException.detail] 里的真实原因。 */
enum class ThemeFailureReason {
    /** 连不上服务器（DNS、拒绝连接、TLS 等）。 */
    NETWORK,
    TIMEOUT,

    /** 服务器返回非成功状态码，detail 为 "HTTP 503" 之类。 */
    HTTP,

    /** SukiSU 设备令牌被拒绝或吊销。 */
    ACCESS_DENIED,

    /** 来源处于维护状态。 */
    MAINTENANCE,

    /** 目录不是可识别的格式。 */
    CATALOG_INVALID,

    /** 主题包格式版本不受支持。 */
    UNSUPPORTED_FORMAT,

    /** 主题包解密、解压或 theme.json 解析失败。 */
    PACKAGE_INVALID,
    CHECKSUM_MISMATCH,
    TOO_LARGE,

    /** 写入本地存储失败（空间不足等）。 */
    STORAGE,

    /** 自定义来源地址不是 HTTPS、带凭据或无法解析。 */
    SOURCE_URL_INVALID,

    /** 自定义来源重名或与已有来源地址重复。 */
    SOURCE_DUPLICATE,

    /** 本地主题不存在（已被删除）。 */
    NOT_FOUND,
    UNKNOWN,
}

class ThemeStoreException(
    val reason: ThemeFailureReason,
    /** 服务端或系统给出的原因原文（HTTP 状态、异常消息），界面原样附在本地文案后。 */
    val detail: String? = null,
    cause: Throwable? = null,
) : IOException(detail ?: reason.name, cause)

/**
 * 主题商店的应用级服务（单例，离开页面不中断下载）。所有挂起函数在 IO 线程执行，失败抛
 * [ThemeStoreException]（取消照常抛 CancellationException）。
 */
interface ThemeStoreService {
    /** 全部来源：内置在前（FinaSU、SukiSU Nova），自定义在后。 */
    val sources: StateFlow<List<ThemeSource>>

    /** 当前浏览的来源 id，默认 [ThemeSource.FINASU_ID]。 */
    val selectedSourceId: StateFlow<String>

    val catalog: StateFlow<ThemeCatalogState>

    val downloads: StateFlow<Map<String, ThemeDownloadState>>

    val installed: StateFlow<List<InstalledTheme>>

    /** 正在使用的主题；未使用主题时为 null。 */
    val active: StateFlow<ThemeRuntime?>

    /** 等待初始化，按精确索引补齐旧商店主题的固定 ID；缺少映射时保留旧快照，不切换主题。 */
    suspend fun activeForSync(): ThemeRuntime?

    suspend fun selectSource(id: String)

    /**
     * 添加自定义来源：校验 HTTPS 地址，拉取一次目录识别格式（FinaSU 数组或 SukiSU catalog），
     * 成功后保存并返回。[name] 为空时用地址主机名。
     */
    suspend fun addCustomSource(name: String, url: String): ThemeSource

    suspend fun removeCustomSource(id: String)

    /** 拉取当前来源目录；先发出缓存（如有），再发出网络结果。 */
    fun refreshCatalog()

    /** 预览图本地文件（磁盘缓存，失败返回 null，不抛异常）。 */
    suspend fun previewFile(url: String): File?

    fun download(theme: StoreTheme)

    fun cancelDownload(key: String)

    /** 清除失败状态，以便界面回到“下载”按钮。 */
    fun dismissDownloadFailure(key: String)

    /** 该商店条目对应的已安装主题（同一 key）；未安装为 null。 */
    fun installedFor(theme: StoreTheme): InstalledTheme?

    /** 按本机已配置的来源与固定条目 ID 查找；storeKey 仅用于兼容旧同步记录。 */
    suspend fun ensureInstalled(sourceId: String, storeKey: String, entryId: String?): InstalledTheme

    /** 从文件导入 `.fpt` / `.sukisu`，安装后返回（不自动应用）。 */
    suspend fun importPackage(uri: Uri): InstalledTheme

    /**
     * 应用已安装的主题：[parts] 为用户勾选的部分（不在 manifest.parts 中的忽略）。
     * 颜色与明暗写入外观设置（AppearanceSettingsRepository），壁纸 / 字体由 [active] 交给渲染层。
     */
    suspend fun apply(themeId: String, parts: Set<ThemePart>)

    /** 停用当前主题：去掉壁纸与字体；[restoreColors] 为 true 时把颜色恢复为应用主题前的设置。 */
    suspend fun clearActive(restoreColors: Boolean)

    suspend fun updateAdjustments(transform: (ThemeAdjustments) -> ThemeAdjustments)

    /** 删除已安装主题；正在使用时先停用（保留当前颜色）。 */
    suspend fun deleteInstalled(themeId: String)
}
