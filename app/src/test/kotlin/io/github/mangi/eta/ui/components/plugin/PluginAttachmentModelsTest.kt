package io.github.mangi.eta.ui.components.plugin

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PluginAttachmentModelsTest {
    private val source = "stage:${"a".repeat(32)}"
    private fun effect(src: String = source) = JSONObject().put("type", "attach").put("src", src).put("name", "report.txt")
    private fun chunk(data: ByteArray = byteArrayOf(1, 2, 3), offset: Long = 0, bytes: Long = 3, eof: Boolean = true) =
        JSONObject().put("data", Base64.getEncoder().encodeToString(data)).put("offset", offset).put("bytes", bytes)
            .put("eof", eof).put("mediaType", "text/plain")

    @Test
    fun effectAcceptsOnlyBundledImagesAndOpaqueStagedTokens() {
        assertEquals(source, pluginAttachmentSpec(effect()).src)
        assertEquals(source, pluginEffectList(effect()).single().getString("src"))
        assertEquals("asset:images/icon.PNG", pluginAttachmentSpec(effect("asset:images/icon.PNG")).src)
        listOf("/data/private", "file:///data/private", "content://provider/file", "https://host/file.png", "stage:old",
            "asset:/image.png", "asset:../image.png", "asset:images//image.png", "asset:images/./image.png",
            "asset:C:/image.png", "asset:images\\image.png", "asset:report.pdf", "asset:image.png?path=../x").forEach { src ->
            invalid("invalid-effect") { pluginAttachmentSpec(effect(src)) }
        }
    }

    @Test
    fun effectRejectsPathsInNamesAndInvalidOrOversizedMetadata() {
        listOf("../report", "dir/report.txt", "dir\\report.txt", "\u0000report", ".", "..", " ", "x".repeat(129)).forEach { name ->
            invalid("invalid-effect") { pluginAttachmentSpec(effect().put("name", name)) }
        }
        invalid("invalid-effect") { pluginAttachmentSpec(effect().put("mediaType", "text/plain; charset=utf-8")) }
        listOf(0, -1, 1.5, "3", PluginAttachmentMaxBytes + 1).forEach { bytes ->
            invalid("invalid-effect") { pluginAttachmentSpec(effect().put("bytes", bytes)) }
        }
        invalid("invalid-effect") { pluginAttachmentSpec(effect("asset:icon.png").put("bytes", 1024 * 1024 + 1)) }
        assertEquals(PluginAttachmentMaxBytes, pluginAttachmentSpec(effect().put("bytes", PluginAttachmentMaxBytes)).bytes)
    }

    @Test
    fun chunksKeepExactOffsetsAndTotalUntilTheFinalBytes() {
        val spec = pluginAttachmentSpec(effect().put("bytes", 6))
        val first = pluginAttachmentChunk(chunk(bytes = 6, eof = false), spec, 0, null)
        assertFalse(first.eof)
        assertEquals(6L, first.bytes)
        assertArrayEquals(byteArrayOf(1, 2, 3), first.data)
        val last = pluginAttachmentChunk(chunk(offset = 3, bytes = 6), spec, 3, first.bytes)
        assertTrue(last.eof)
        assertEquals("text/plain", last.mediaType)
    }

    @Test
    fun chunksRejectReplaysChangingTotalsPrematureEndsAndEmptyProgress() {
        val spec = pluginAttachmentSpec(effect())
        listOf(chunk(offset = 1), chunk(bytes = 2), chunk(eof = false), chunk(bytes = 6),
            chunk(data = byteArrayOf(), eof = false), chunk().put("offset", "0"),
            chunk().put("bytes", 3.0), chunk().put("eof", "true"), chunk().put("mediaType", "image/*"),
            chunk().put("mediaType", 4)).forEach { reply ->
            invalid("attachment-data") { pluginAttachmentChunk(reply, spec, 0, null) }
        }
        invalid("attachment-data") { pluginAttachmentChunk(chunk(), spec, 0, 4) }
        invalid("attachment-data") { pluginAttachmentChunk(chunk(bytes = PluginAttachmentMaxBytes + 1), spec, 0, null) }
    }

    @Test
    fun chunksRequireBoundedCanonicalBase64AndDeclaredSizes() {
        val spec = pluginAttachmentSpec(effect())
        listOf("A QID", "AQI", "AQID\n", "@@==", "AB==", "A".repeat(PluginAttachmentChunkBytes * 2)).forEach { encoded ->
            invalid("attachment-data") { pluginAttachmentChunk(chunk().put("data", encoded), spec, 0, null) }
        }
        invalid("attachment-data") {
            pluginAttachmentChunk(chunk(), pluginAttachmentSpec(effect().put("bytes", 4)), 0, null)
        }
        val full = ByteArray(PluginAttachmentChunkBytes) { 7 }
        assertEquals(full.size, pluginAttachmentChunk(chunk(full, bytes = full.size.toLong()), spec, 0, null).data.size)
    }

    private fun invalid(code: String, block: () -> Unit) {
        try {
            block()
            fail("Expected $code")
        } catch (failure: PluginEffectFailure) {
            assertEquals(code, failure.code)
        }
    }
}
