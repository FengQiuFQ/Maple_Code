package io.github.mangi.eta.data.share

import io.github.mangi.eta.core.MapleBrand
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleShareLinkClientTest {
    @Test
    fun publishingUsesANonEmptyTitleAndTheServerMessageEnvelope() {
        val body = MapleShareLinkClient.publishBody(
            SharedChatDocument(messages = listOf(SharedChatMessage("user", "Hello"))),
            MapleShareExpiry.WEEK,
        )
        val root = Json.parseToJsonElement(body).jsonObject

        assertTrue(root["title"]!!.jsonPrimitive.content.isNotBlank())
        assertEquals("maple_chat_v1", root["format"]!!.jsonPrimitive.content)
        assertEquals("604800", root["expires_in"]!!.jsonPrimitive.content)
        assertEquals(setOf("title", "format", "messages", "expires_in"), root.keys)
    }

    @Test
    fun shareTitlesAreBoundedByUnicodeCharacters() {
        val title = "🌲".repeat(201)
        val body = MapleShareLinkClient.publishBody(SharedChatDocument(title = title), MapleShareExpiry.DAY)
        val parsed = Json.parseToJsonElement(body).jsonObject["title"]!!.jsonPrimitive.content

        assertEquals(200, parsed.codePointCount(0, parsed.length))
        assertTrue(parsed.endsWith("🌲"))
    }

    @Test
    fun relativeShareUrlsResolveAgainstTheFixedAccountSite() {
        val data = Json.parseToJsonElement("""{"id":"share-1","url":"/s/share-1"}""")
        val link = MapleShareLinkClient.decodeLink(data)

        assertEquals(MapleBrand.ACCOUNT_BASE_URL.trimEnd('/') + "/s/share-1", link.url)
    }
}
