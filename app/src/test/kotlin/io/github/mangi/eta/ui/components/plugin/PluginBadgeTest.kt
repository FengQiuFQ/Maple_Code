package io.github.mangi.eta.ui.components.plugin

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import io.github.mangi.eta.agent.plugin.PLUGIN_ICON_LIMIT
import io.github.mangi.eta.agent.plugin.pluginPackageIcon
import io.github.mangi.eta.agent.plugin.readPluginMarketIcon
import io.github.mangi.eta.agent.plugin.readPluginPackageIcon
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PluginBadgeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun localImagesStayInThePackageAndSurviveRestore() {
        val root = temp.newFolder("pkg")
        val icon = root.resolve("img/logo.png").apply { parentFile!!.mkdir(); writeBytes(byteArrayOf(1)) }
        val json = JSONObject().put("icon", "./img/logo.png").put("dshGo", JSONObject().put("icon", "wallet"))
        root.resolve("package.json").writeText(json.toString())
        assertEquals(icon.canonicalFile, pluginPackageIcon(root, json))
        assertEquals(icon.canonicalFile, pluginPackageIcon(root))
        val outside = temp.newFile("outside.png").apply { writeBytes(byteArrayOf(2)) }
        for (path in listOf("../outside.png", "/img/logo.png", outside.absolutePath, ".\\img\\logo.png", "https://example.org/a.png", "wallet")) {
            assertNull(pluginPackageIcon(root, json.put("icon", path)))
        }
        icon.writeBytes(ByteArray(PLUGIN_ICON_LIMIT + 1))
        assertNull(pluginPackageIcon(root))
        if (runCatching { Files.createSymbolicLink(root.resolve("link.png").toPath(), outside.toPath()) }.isSuccess) {
            assertNull(pluginPackageIcon(root, json.put("icon", "link.png")))
        }
    }

    @Test
    fun nativeSvgAndRasterDecodeWithoutLoadingExternalContent() = runBlocking {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"><rect width="16" height="16" fill="red"/></svg>"""
        val bitmap = requireNotNull(decodePluginBadge(svg.toByteArray()))
        assertEquals(Color.RED, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
        for (extra in listOf("<script/>", "<image href='https://example.org/a'/>", "<use href='#a'/>", "<rect fill='url(https://example.org)'/>")) {
            assertNull(decodePluginBadge(svg.replace("</svg>", extra + "</svg>").toByteArray()))
        }
        assertNull(decodePluginBadge(("<!DOCTYPE svg>" + svg).toByteArray()))
        assertNull(decodePluginBadge(ByteArray(PLUGIN_ICON_LIMIT + 1)))
        val bytes = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        val data = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray())
        assertEquals(Color.RED, requireNotNull(decodePluginBadge(readPluginMarketIcon(data))).getPixel(2, 2))
    }

    @Test
    fun renderOptionalExtractedMarketAvatars() {
        val dir = System.getProperty("maple.screenshots.dir")?.let(::File) ?: return
        val packages = dir.resolve("badges").listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
        if (packages.isEmpty()) return
        val sheet = Bitmap.createBitmap(9 * 96, ((packages.size + 8) / 9) * 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.LTGRAY)
        val failures = mutableListOf<String>()
        packages.forEachIndexed { i, root ->
            val file = requireNotNull(pluginPackageIcon(root)) { root.name }
            val icon = runCatching { decodePluginBadge(readPluginPackageIcon(file)) }.getOrNull()
            if (icon == null || (0 until icon.width).none { x -> (0 until icon.height).any { y -> Color.alpha(icon.getPixel(x, y)) > 0 } }) {
                failures.add(root.name)
            } else {
                val x = i % 9 * 96 + 8
                val y = i / 9 * 96 + 8
                canvas.drawBitmap(icon, null, Rect(x, y, x + 80, y + 80), null)
            }
            icon?.recycle()
        }
        dir.resolve("plugin-badges.png").outputStream().use { check(sheet.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        sheet.recycle()
        assertTrue("Blank or undecodable badges: $failures", failures.isEmpty())
    }
}
