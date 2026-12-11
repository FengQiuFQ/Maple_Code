package io.github.mangi.eta.data.t3

import io.github.mangi.eta.data.account.MapleAccountServerFixture
import java.io.IOException
import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class T3ProtocolTest {
    private val fixture = T3RsaFixture()
    private val codec = T3Protocol(fixture.publicKey, "fixture-key")

    @Test fun requestEncryptsValuesOnceAndSignsTheirExactOrder() {
        val encoded = codec.encode(listOf("user" to "maple&=+", "pass" to "测试口令"), 123456L)
        assertEquals(listOf("user", "pass", "t", "s"), encoded.map { it.first })
        assertEquals(listOf("maple&=+", "测试口令", "123456"), encoded.dropLast(1).map { fixture.decryptRequest(it.second) })
        val signed = encoded.dropLast(1).joinToString("&") { "${it.first}=${it.second}" } + "&fixture-key"
        assertEquals(T3Protocol.md5(signed), fixture.decryptRequest(encoded.last().second))
    }

    @Test fun unicodeValuesAndEmptyValuesRoundTripAcrossRsaBlocks() {
        val core = "用户+数据@example.com".repeat(40)
        val encoded = codec.encode(listOf("core" to core, "empty" to ""), 1L)
        assertEquals(core, fixture.decryptRequest(encoded[0].second))
        assertEquals("", fixture.decryptRequest(encoded[1].second))
    }

    @Test fun replyAcceptsSdkStatusPrefixAndZeroTrailer() {
        val text = "公告文本".repeat(90)
        val json = codec.decode(fixture.reply("""{"code":"200","msg":"$text"}"""))
        assertEquals(text, json.getString("msg"))
    }

    @Test fun replyWithoutWrapperAlsoDecodes() {
        assertEquals(200, codec.decode(fixture.reply("""{"code":200}""", prefix = false, trailer = false)).getInt("code"))
    }

    @Test fun plaintextResponseIsRejected() {
        assertThrows(IOException::class.java) { codec.decode("""{"code":200,"statecode":"fake"}""") }
    }

    @Test fun differentRsaKeyAndTruncatedBlocksAreRejected() {
        val foreign = T3RsaFixture()
        assertThrows(IOException::class.java) { codec.decode(foreign.reply("""{"code":200}""")) }
        assertThrows(IOException::class.java) { codec.decode(fixture.reply("""{"code":200}""").dropLast(12)) }
    }

    @Test fun trailingJsonIsRejectedEvenWithValidRsaEnvelope() {
        assertThrows(IOException::class.java) { codec.decode(fixture.reply("""{"code":200}{}""")) }
    }

    @Test fun actualPostUsesSdkFieldsAndDoesNotSendMapleAiCredentials() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/${T3Api.LOGIN}") { seen ->
                assertNull(seen.authorization)
                assertNull(seen.cookie)
                assertEquals("Maple_Code", seen.userAgent)
                val fields = seen.body.split('&').map {
                    URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
                }
                assertEquals(listOf("user", "pass", "imei", "t", "s"), fields.map { it.first })
                assertEquals(listOf("01234567", "fixture-password", "0123456789abcdef0123456789abcdef", "123456"),
                    fields.dropLast(1).map { fixture.decryptRequest(it.second) })
                assertEquals(T3Protocol.md5(fields.dropLast(1).joinToString("&") { "${it.first}=${it.second}" } + "fixture-key".let { "&$it" }),
                    fixture.decryptRequest(fields.last().second))
                MapleAccountServerFixture.Reply(200, fixture.reply("""{"code":200,"msg":"登录成功","statecode":"0123456789abcdef0123456789abcdef"}"""))
            }
            val api = T3Api(appKey = "fixture-key", publicKey = fixture.publicKey, servers = listOf(server.url.toString()), clock = { 123456000L })
            val reply = api.login(T3Account("01234567", "fixture-password", "0123456789abcdef0123456789abcdef"))
            assertTrue(reply.successful)
            assertNotNull(reply.stateCode)
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun transportFailureRotatesToSecondSdkHost() = runBlocking {
        MapleAccountServerFixture().use { bad ->
            MapleAccountServerFixture().use { good ->
                bad.on("POST", "/${T3Api.NOTICE}") { MapleAccountServerFixture.Reply(503, "unavailable") }
                good.on("POST", "/${T3Api.NOTICE}") { MapleAccountServerFixture.Reply(200, fixture.reply("""{"code":"200","msg":"公告"}""")) }
                val api = T3Api("fixture-key", fixture.publicKey, listOf(bad.url.toString(), good.url.toString()))
                assertEquals("公告", api.notice().message)
                assertEquals("公告", api.notice().message)
                assertEquals(1, bad.requests.size)
                assertEquals(2, good.requests.size)
            }
        }
    }
}
