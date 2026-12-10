package io.github.mangi.eta.data.theme

import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * 规范化后的收尾：丢掉解不开的图片 / 视频，给无扩展名的资源补扩展名，提取视频首帧，
 * 取主色，生成预览，算出可应用的部分。只通过 [ThemeMediaProbe] 接触媒体解码，便于测试。
 */
internal object ThemeManifestFinisher {
    const val VIDEO_POSTER = "video_poster.jpg"
    const val PREVIEW_THUMBNAIL = "preview.jpg"
    private const val PREVIEW_MAX_DIMENSION = 720

    fun finish(
        draft: ThemeManifest,
        assets: File,
        installRoot: File,
        probe: ThemeMediaProbe,
        storePreview: File? = null,
    ): ThemeManifest {
        val variants = listOfNotNull(draft.shared, draft.light, draft.dark)

        // 1. 校验引用的媒体，解不开的从清单里去掉（文件保留在包里）。
        val imageNames = variants.flatMap { listOfNotNull(it.wallpaper) + it.pages.values }.toSet()
        val videoNames = variants.mapNotNull { it.video }.toSet()
        val goodImages = imageNames.filter { name ->
            val file = File(assets, name)
            file.isFile && runCatching { probe.isDecodableImage(file) }.getOrDefault(false)
        }.toSet()
        val goodVideos = videoNames.filter { name ->
            val file = File(assets, name)
            file.isFile && runCatching { probe.isDecodableVideo(file) }.getOrDefault(false)
        }.toSet()
        val font = draft.font?.takeIf { File(assets, it).let { file -> file.isFile && file.length() > 0 } }

        // 2. 无扩展名的资源（SukiSU 包）按内容补扩展名。
        val renames = linkedMapOf<String, String>()
        (goodImages + goodVideos).forEach { name ->
            if ('.' in name) return@forEach
            val extension = ThemeMediaSniffer.extension(File(assets, name)) ?: return@forEach
            val renamed = "$name.$extension"
            if (File(assets, renamed).exists()) return@forEach
            if (File(assets, name).renameTo(File(assets, renamed))) renames[name] = renamed
        }
        fun image(name: String?): String? = name?.takeIf { it in goodImages }?.let { renames[it] ?: it }
        fun video(name: String?): String? = name?.takeIf { it in goodVideos }?.let { renames[it] ?: it }

        // 3. 视频首帧。
        val posters = linkedMapOf<String, String>()
        goodVideos.forEachIndexed { index, original ->
            val name = if (index == 0) VIDEO_POSTER else "video_poster_$index.jpg"
            val target = File(assets, name)
            val ok = runCatching { probe.extractVideoFrame(File(assets, renames[original] ?: original), target) }
                .getOrDefault(false)
            if (ok && target.isFile) posters[original] = name
        }

        fun clean(variant: ThemeVariant?): ThemeVariant? = variant?.let { v ->
            val keptVideo = video(v.video)
            v.copy(
                wallpaper = image(v.wallpaper),
                pages = v.pages.mapNotNull { (slot, name) -> image(name)?.let { slot to it } }.toMap(),
                video = keptVideo,
                videoPoster = v.video?.takeIf { keptVideo != null }?.let { posters[it] } ?: v.videoPoster?.takeIf {
                    File(assets, it).isFile
                },
            )
        }

        var manifest = draft.copy(
            shared = clean(draft.shared)!!,
            light = clean(draft.light),
            dark = clean(draft.dark),
            font = font,
        )

        // 4. 主色：主页图 → 主壁纸 → 视频首帧。
        val resolved = manifest.resolve(dark = false)
        val seedSource = resolved.pages[ThemePageSlot.HOME] ?: resolved.wallpaper ?: resolved.videoPoster
            ?: manifest.resolve(dark = true).let { it.pages[ThemePageSlot.HOME] ?: it.wallpaper ?: it.videoPoster }
        val seed = seedSource?.let { runCatching { probe.dominantColor(File(assets, it)) }.getOrNull() }

        // 5. 预览：商店预览图优先，否则缩略第一张壁纸。
        val preview = storePreview?.takeIf { it.isFile && it.length() > 0 }?.let { source ->
            val extension = ThemeMediaSniffer.extension(source)?.takeIf { it in setOf("jpg", "png", "webp", "gif", "avif") }
                ?: "img"
            val target = File(installRoot, "preview.$extension")
            runCatching { source.copyTo(target, overwrite = true) }.getOrNull()?.name
        } ?: run {
            val candidate = resolved.wallpaper ?: resolved.pages[ThemePageSlot.HOME] ?: resolved.pages.values.firstOrNull()
                ?: resolved.videoPoster
                ?: manifest.resolve(dark = true).let { it.wallpaper ?: it.pages.values.firstOrNull() ?: it.videoPoster }
            candidate?.let { name ->
                val target = File(installRoot, PREVIEW_THUMBNAIL)
                val ok = runCatching { probe.writeThumbnail(File(assets, name), target, PREVIEW_MAX_DIMENSION) }
                    .getOrDefault(false)
                PREVIEW_THUMBNAIL.takeIf { ok && target.isFile }
            }
        }

        manifest = manifest.copy(seedColor = seed, preview = preview)
        return manifest.copy(parts = partsOf(manifest))
    }

    fun partsOf(manifest: ThemeManifest): Set<ThemePart> {
        val variants = listOfNotNull(manifest.shared, manifest.light, manifest.dark)
        val parts = linkedSetOf(ThemePart.COLORS, ThemePart.DARK_MODE)
        if (variants.any { it.wallpaper != null || it.videoPoster != null }) parts += ThemePart.WALLPAPER
        if (variants.any { it.pages.isNotEmpty() }) parts += ThemePart.PAGE_WALLPAPERS
        if (variants.any { it.video != null }) parts += ThemePart.VIDEO
        if (manifest.font != null) parts += ThemePart.FONT
        return parts
    }
}

/** 安装请求：商店主题带来源与元数据，本地导入只有内容摘要与文件名。 */
internal data class ThemeInstallRequest(
    val id: String,
    val sourceId: String? = null,
    val storeKey: String? = null,
    val name: String? = null,
    val author: String? = null,
    val version: String? = null,
    val description: String? = null,
    /** 主题包与 [name] 都没有名称时使用（本地导入的文件名）。 */
    val fallbackName: String? = null,
    val storePreview: File? = null,
)

/**
 * 安装：解到 `themes/staging/<uuid>`，规范化并写好 manifest.json 后整体改名为
 * `themes/installed/<id>`。中途失败只留下暂存目录，下次启动时清理。
 */
internal class ThemeInstaller(
    private val root: File,
    private val probe: ThemeMediaProbe,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val installedRoot: File get() = File(root, "installed")
    private val stagingRoot: File get() = File(root, "staging")
    private val trashRoot: File get() = File(root, "trash")

    fun install(packageFile: File, request: ThemeInstallRequest, isActive: () -> Boolean = { true }): InstalledTheme {
        require(isSafeId(request.id)) { "Invalid theme id" }
        ThemeFiles.ensureDirectory(stagingRoot)
        val staging = File(stagingRoot, UUID.randomUUID().toString())
        val assets = File(staging, ASSETS)
        try {
            val extracted = try {
                ThemeContainer.extract(packageFile, assets, isActive)
            } catch (error: Throwable) {
                throw error.toPackageFailure()
            }
            if (!isActive()) throw CancellationException("Theme install cancelled")
            val draft = ThemeNormalizer.normalize(extracted.format, extracted.config, extracted.files.keys)
            val finished = ThemeManifestFinisher.finish(draft, assets, staging, probe, request.storePreview)
            val manifest = finished.copy(
                id = request.id,
                name = request.name?.takeIf { it.isNotBlank() }
                    ?: finished.name.ifBlank { request.fallbackName?.takeIf { it.isNotBlank() } ?: request.id },
                author = request.author?.takeIf { it.isNotBlank() } ?: finished.author,
                version = request.version?.takeIf { it.isNotBlank() } ?: finished.version,
                description = request.description?.takeIf { it.isNotBlank() } ?: finished.description,
                sourceId = request.sourceId,
                storeKey = request.storeKey,
                installedAt = clock(),
            )
            storageStep {
                ThemeFiles.writeTextAtomically(File(staging, ORIGINAL_CONFIG), extracted.config)
                ThemeFiles.writeTextAtomically(File(staging, MANIFEST), ThemeJson.encodeToString(ThemeManifest.serializer(), manifest))
            }
            if (!isActive()) throw CancellationException("Theme install cancelled")
            val target = File(installedRoot, request.id)
            storageStep {
                ThemeFiles.ensureDirectory(installedRoot)
                if (target.exists()) ThemeFiles.deleteRecursively(target, trashRoot)
                if (!staging.renameTo(target)) throw java.io.IOException("Cannot move theme into place")
            }
            return InstalledTheme(
                manifest = manifest,
                directory = target,
                sizeBytes = ThemeFiles.directorySize(target),
                previewFile = previewFile(target, manifest),
            )
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    fun load(directory: File): InstalledTheme? {
        val text = ThemeFiles.readTextOrNull(File(directory, MANIFEST), 4L * 1024 * 1024) ?: return null
        val manifest = runCatching { ThemeJson.decodeFromString(ThemeManifest.serializer(), text) }.getOrNull()
            ?: return null
        if (manifest.id != directory.name) return null
        return InstalledTheme(
            manifest = manifest,
            directory = directory,
            sizeBytes = ThemeFiles.directorySize(directory),
            previewFile = previewFile(directory, manifest),
        )
    }

    fun loadAll(): List<InstalledTheme> =
        installedRoot.listFiles()?.filter { it.isDirectory }?.mapNotNull(::load)
            ?.sortedByDescending { it.manifest.installedAt }
            .orEmpty()

    fun directory(id: String): File? = if (isSafeId(id)) File(installedRoot, id).takeIf { it.isDirectory } else null

    fun delete(id: String) {
        val directory = directory(id) ?: return
        storageStep { ThemeFiles.deleteRecursively(directory, trashRoot) }
    }

    /** 清理上次进程留下的暂存与回收目录。 */
    fun cleanLeftovers() {
        stagingRoot.listFiles()?.forEach { it.deleteRecursively() }
        trashRoot.listFiles()?.forEach { it.deleteRecursively() }
    }

    companion object {
        const val ASSETS = "assets"
        const val MANIFEST = "manifest.json"
        const val ORIGINAL_CONFIG = "theme.json"

        fun isSafeId(id: String): Boolean = id.isNotEmpty() && id.length <= 80 && id.all {
            it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_'
        }

        fun previewFile(directory: File, manifest: ThemeManifest): File? {
            val name = manifest.preview ?: return null
            if (!ThemeContainer.isSafeEntryName(name)) return null
            return File(directory, name).takeIf { it.isFile }
        }
    }
}
