package io.github.mangi.eta.ui.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** 桌面图标选项与清单里的 activity-alias 必须一一对应：顺序、目标、默认启用状态和图标资源。 */
class MapleAppIconManifestTest {
    @Test
    fun `每个图标选项都指向独立入口且默认只启用初始图标`() {
        val aliases = launcherAliases()

        assertEquals(MapleAppIcon.entries.map { it.componentClass }, aliases.map { it.name })
        aliases.forEach { alias ->
            assertEquals("${alias.name} 的目标", LAUNCHER_ACTIVITY, alias.target)
            assertTrue("${alias.name} 缺少桌面入口", alias.launcher)
        }
        assertEquals(listOf(MapleAppIcon.Initial.componentClass), aliases.filter { it.enabled }.map { it.name })
    }

    @Test
    fun `默认图标沿用此前的启动入口名`() {
        assertEquals("io.github.mangi.eta.ui.MainActivity", MapleAppIcon.Initial.componentClass)
    }

    @Test
    fun `每个图标入口引用的自适应图标都存在`() {
        launcherAliases().forEach { alias ->
            listOf(alias.icon, alias.roundIcon).forEach { reference ->
                val name = reference.removePrefix("@mipmap/")
                val xml = resource("mipmap-anydpi-v26/$name.xml")
                assertTrue("${alias.name}: $reference", xml.isFile)
                val icon = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(xml)
                val layer = icon.getElementsByTagName("monochrome").item(0) as Element
                val mask = layer.getAttributeNS(ANDROID, "drawable").removePrefix("@mipmap/")
                assertTrue("${alias.name}: $mask", resource("mipmap-xxxhdpi/$mask.webp").isFile)
            }
        }
    }

    private data class Alias(
        val name: String,
        val target: String,
        val enabled: Boolean,
        val icon: String,
        val roundIcon: String,
        val launcher: Boolean,
    )

    private fun launcherAliases(): List<Alias> {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(source("AndroidManifest.xml"))
        val nodes = document.getElementsByTagName("activity-alias")
        return (0 until nodes.length).map { index ->
            val element = nodes.item(index) as Element
            val categories = element.getElementsByTagName("category")
            Alias(
                name = qualified(element.getAttributeNS(ANDROID, "name")),
                target = qualified(element.getAttributeNS(ANDROID, "targetActivity")),
                enabled = element.getAttributeNS(ANDROID, "enabled") != "false",
                icon = element.getAttributeNS(ANDROID, "icon"),
                roundIcon = element.getAttributeNS(ANDROID, "roundIcon"),
                launcher = (0 until categories.length).any { position ->
                    (categories.item(position) as Element).getAttributeNS(ANDROID, "name") == LAUNCHER
                },
            )
        }
    }

    private fun qualified(name: String): String = if (name.startsWith(".")) "$NAMESPACE$name" else name

    private fun source(path: String): File =
        sequenceOf(File("src/main", path), File("app/src/main", path)).first(File::isFile)

    private fun resource(path: String): File =
        sequenceOf(File("src/main/res", path), File("app/src/main/res", path)).firstOrNull(File::exists)
            ?: File("src/main/res", path)

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val NAMESPACE = "io.github.mangi.eta"
        const val LAUNCHER_ACTIVITY = "io.github.mangi.eta.ui.app.LauncherActivity"
        const val LAUNCHER = "android.intent.category.LAUNCHER"
    }
}
