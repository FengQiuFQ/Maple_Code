package io.github.mangi.eta.data.theme

import androidx.compose.ui.graphics.toArgb
import java.io.File
import javax.imageio.ImageIO
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * 真实主题包的批量检查，平时跳过。设置环境变量后运行：
 * - `MAPLE_THEME_AUDIT_IN`：放主题包（.fpt / .sukisu，可分子目录）的目录。
 * - `MAPLE_THEME_AUDIT_OUT`：输出目录；每个包按应用内的真实流程安装到 `themes/installed/<id>`，
 *   结果逐行写入 `results.jsonl`，MIUIX 默认配色写入 `colors.json`。
 * - `MAPLE_THEME_AUDIT_CATALOGS`（可选）：放 `fina.json` / `suki.json` 原始目录的目录，结果写入 `catalogs.json`。
 * 图片能否解码、亮度与对比度由 `work/theme-store/scripts/audit_harmony.py` 接着检查。
 */
class ThemePackageAuditTest {

    @Test
    fun installEveryPackage() {
        val input = System.getenv("MAPLE_THEME_AUDIT_IN")?.let(::File)
        val output = System.getenv("MAPLE_THEME_AUDIT_OUT")?.let(::File)
        assumeTrue(input != null && input.isDirectory && output != null)
        input!!
        output!!
        output.mkdirs()
        writeColors(File(output, "colors.json"))
        System.getenv("MAPLE_THEME_AUDIT_CATALOGS")?.let(::File)?.takeIf { it.isDirectory }?.let { catalogs ->
            File(output, "catalogs.json").writeText(auditCatalogs(catalogs).toString())
        }

        val installer = ThemeInstaller(File(output, "themes"), AuditThemeMedia)
        val packages = input.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in setOf("fpt", "sukisu") }
            .sortedBy { it.path }
            .toList()
        File(output, "results.jsonl").bufferedWriter().use { writer ->
            packages.forEach { file ->
                val relative = file.relativeTo(input).path.replace('\\', '/')
                val id = relative.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(70)
                val line = try {
                    val theme = installer.install(file, ThemeInstallRequest(id = id, fallbackName = file.nameWithoutExtension))
                    buildJsonObject {
                        put("file", relative)
                        put("bytes", file.length())
                        put("ok", true)
                        put("id", id)
                        put("directory", theme.directory.absolutePath)
                        put("format", theme.manifest.format.name)
                        put("formatVersion", theme.manifest.formatVersion)
                        put("name", theme.manifest.name)
                        put("parts", buildJsonArray { theme.manifest.parts.forEach { add(JsonPrimitive(it.name)) } })
                        put("extras", buildJsonArray { theme.manifest.extras.forEach { add(JsonPrimitive(it.name)) } })
                    }
                } catch (error: Throwable) {
                    val store = error as? ThemeStoreException
                    buildJsonObject {
                        put("file", relative)
                        put("bytes", file.length())
                        put("ok", false)
                        put("id", id)
                        put("reason", store?.reason?.name ?: error.javaClass.simpleName)
                        put("detail", (store?.detail ?: error.message).orEmpty().take(400))
                    }
                }
                writer.write(line.toString())
                writer.newLine()
            }
        }
    }

    private fun writeColors(target: File) {
        fun Colors.dump() = buildJsonObject {
            put("background", background.toArgb())
            put("surface", surface.toArgb())
            put("surfaceContainer", surfaceContainer.toArgb())
            put("surfaceContainerHigh", surfaceContainerHigh.toArgb())
            put("surfaceContainerHighest", surfaceContainerHighest.toArgb())
            put("onBackground", onBackground.toArgb())
            put("onBackgroundVariant", onBackgroundVariant.toArgb())
            put("onSurface", onSurface.toArgb())
            put("onSurfaceContainer", onSurfaceContainer.toArgb())
            put("onSurfaceVariantSummary", onSurfaceVariantSummary.toArgb())
            put("primary", primary.toArgb())
            put("onPrimary", onPrimary.toArgb())
            put("dividerLine", dividerLine.toArgb())
        }
        target.writeText(
            buildJsonObject {
                put("light", lightColorScheme().dump())
                put("dark", darkColorScheme().dump())
            }.toString(),
        )
    }

    private fun auditCatalogs(directory: File): JsonObject = buildJsonObject {
        listOf(
            Triple("fina.json", ThemeCatalogDialect.FINASU, "https://folk.mysqil.com/api/themes"),
            Triple("suki.json", ThemeCatalogDialect.SUKISU, "https://themes.oddnexus.top/api/catalog"),
        ).forEach { (name, dialect, url) ->
            val file = File(directory, name)
            if (!file.isFile) return@forEach
            val text = file.readText()
            val raw = ThemeJson.parseToJsonElement(text)
            val rawItems: JsonArray = when (dialect) {
                ThemeCatalogDialect.FINASU -> raw.jsonArray
                ThemeCatalogDialect.SUKISU -> raw.jsonObject["themes"]!!.jsonArray
            }
            val rawIds = rawItems.map { it.jsonObject["id"]?.jsonPrimitive?.content.orEmpty() }
            put(
                name,
                try {
                    val parsed = ThemeCatalogParser.parse(text, ThemeCatalogParser.detectDialect(text), "audit", url)
                    val parsedIds = parsed.map { it.id }.toSet()
                    buildJsonObject {
                        put("raw", rawItems.size)
                        put("parsed", parsed.size)
                        put("withSha256", parsed.count { it.sha256 != null })
                        put("withPreview", parsed.count { it.previewUrl != null })
                        put("dropped", buildJsonArray { rawIds.filterNot { it in parsedIds }.forEach { add(JsonPrimitive(it)) } })
                    }
                } catch (error: Throwable) {
                    buildJsonObject { put("error", error.toString()) }
                },
            )
        }
    }
}

/**
 * JVM 上的媒体探测：PNG / JPEG / GIF / BMP 用 ImageIO 真解码；WebP、AVIF、HEIF 与视频只按文件头判断，
 * 交给检查脚本用 Pillow / OpenCV 再解一次。不提取视频首帧、不生成缩略图。
 */
private object AuditThemeMedia : ThemeMediaProbe {
    private val imageIo = setOf("png", "jpg", "gif", "bmp")
    private val sniffedImages = setOf("webp", "avif", "heic", "heif")
    private val videos = setOf("mp4", "webm", "mkv", "3gp")

    override fun isDecodableImage(file: File): Boolean = when (ThemeMediaSniffer.extension(file)) {
        in imageIo -> runCatching { ImageIO.read(file) != null }.getOrDefault(false)
        in sniffedImages -> true
        else -> false
    }

    override fun isDecodableVideo(file: File): Boolean = ThemeMediaSniffer.extension(file) in videos

    override fun extractVideoFrame(video: File, target: File): Boolean = false

    override fun dominantColor(image: File): Int? = null

    override fun writeThumbnail(image: File, target: File, maxDimension: Int): Boolean = false
}
