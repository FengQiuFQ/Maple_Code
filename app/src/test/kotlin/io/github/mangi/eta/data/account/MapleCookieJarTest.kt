package io.github.mangi.eta.data.account

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleCookieJarTest {
    private val url = "https://mapleai.dev/api/user/self".toHttpUrl()

    @Test
    fun snapshotRestoresIntoAFreshJar() {
        val jar = MapleCookieJar(clock = { 1_000L })
        jar.saveFromResponse(url, cookies("session=abc; Path=/; HttpOnly"))
        val restored = MapleCookieJar(clock = { 1_000L })
        restored.restore(url, jar.snapshot())

        assertTrue(restored.hasCookies())
        assertEquals(listOf("session"), restored.loadForRequest(url).map { it.name })
    }

    @Test
    fun expiredOrDeletedCookiesAreDropped() {
        var now = 1_000L
        val jar = MapleCookieJar(clock = { now })
        val before = jar.revision
        jar.saveFromResponse(url, cookies("session=abc; Path=/"))
        assertNotEquals(before, jar.revision)

        // 服务端用已过期的同名 Cookie 删除会话。
        jar.saveFromResponse(url, cookies("session=; Path=/; Max-Age=0"))
        assertFalse(jar.hasCookies())

        jar.saveFromResponse(url, cookies("refresh=r; Path=/; Max-Age=10"))
        assertTrue(jar.hasCookies())
        now = System.currentTimeMillis() + 3_600_000L
        assertFalse(jar.hasCookies())
        assertTrue(jar.snapshot().isEmpty())
    }

    @Test
    fun clearRemovesEverything() {
        val jar = MapleCookieJar()
        jar.saveFromResponse(url, cookies("session=abc; Path=/"))
        jar.clear()

        assertFalse(jar.hasCookies())
        assertTrue(jar.loadForRequest(url).isEmpty())
    }

    @Test
    fun responseFromAnEarlierLoginDoesNotReplaceCurrentCookies() {
        val jar = MapleCookieJar()
        jar.saveFromResponse(url, cookies("session=old; Path=/"))
        val previousRequest = jar.forRequest()
        jar.clear()
        jar.saveFromResponse(url, cookies("session=current; Path=/"))

        previousRequest.saveFromResponse(url, cookies("session=late-old; Path=/"))

        assertEquals(listOf("current"), jar.loadForRequest(url).map { it.value })
        assertTrue(previousRequest.loadForRequest(url).isEmpty())
    }

    @Test
    fun clearingAnEmptyJarStillInvalidatesPendingResponses() {
        val jar = MapleCookieJar()
        val pending = jar.forRequest()
        jar.clear()

        pending.saveFromResponse(url, cookies("session=late; Path=/"))

        assertTrue(jar.loadForRequest(url).isEmpty())
    }

    private fun cookies(setCookie: String): List<Cookie> = listOfNotNull(Cookie.parse(url, setCookie))
}
