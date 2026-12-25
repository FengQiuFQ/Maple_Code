package io.github.mangi.eta.ui.components.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginImageDataTest {
    @Test
    fun albumAssetsAndWorkbenchEmbeddedAvatarUseSupportedSources() {
        assertEquals(PluginImageSourceKind.Asset, pluginImageSourceKind("asset:stickers/sea.png"))
        assertEquals(PluginImageSourceKind.Data, pluginImageSourceKind("data:image/png;base64,iVBORw0KGgo="))
    }

    @Test
    fun externalAddressesAndPathsOutsidePluginAssetsAreNotImageSources() {
        listOf("https://example.com/a.png", "file:///data/local/a.png", "content://images/a", "asset:../a.png", "asset:a/../b.png", "asset:a.svg", "asset:/a.png", "asset:folder\\a.png").forEach { source ->
            assertEquals(source, PluginImageSourceKind.Invalid, pluginImageSourceKind(source))
        }
        assertEquals(PluginImageSourceKind.Invalid, pluginImageSourceKind("data:image/png;base64," + "a".repeat(65536)))
    }

    @Test
    fun aspectRatiosFollowImageAndGalleryBounds() {
        assertEquals(4f, pluginImageAspect(4, false)!!, 0f)
        assertEquals(0.5f, pluginImageAspect(0.5, true)!!, 0f)
        assertNull(pluginImageAspect(4, true))
        assertNull(pluginImageAspect(Double.NaN, false))
        assertNull(pluginImageAspect("1.0", false))
    }
}
