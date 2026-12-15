package io.github.mangi.eta.data.library

import io.github.mangi.eta.core.DownloadSources
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class LibraryDownloadTest {
    @Test
    fun mainlandPrefersAccelerationButKeepsDirectRouteAndInternationalStartsAtOrigin() {
        val direct = "https://raw.githubusercontent.com/example/repo/main/index.json"
        val domestic = DownloadSources.publicFiles(direct, mainland = true)
        assertTrue(domestic.first().endsWith(direct) && domestic.first() != direct)
        assertEquals(direct, domestic[1])
        val international = DownloadSources.publicFiles(direct, mainland = false)
        assertEquals(direct, international.first())
        assertEquals(international.toSet(), domestic.toSet())
    }

    @Test
    fun publicFallbackChecksEachFileBeforeAdvancingProgressAndNeverForwardsLogin() = runBlocking {
        val requests = mutableListOf<Request>()
        val content = "example skill".toByteArray()
        val index = """{"schema":1,"kind":"skills","commit":"fixed"}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val official = request.url.host == "api.github.com"
            val body = when {
                official -> "rate limited".toByteArray()
                request.url.host == "raw.githubusercontent.com" -> "<html>offline</html>".toByteArray()
                request.url.encodedPath.endsWith("/index.json") -> index.toByteArray()
                else -> content
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                .code(if (official) 403 else 200).body(body.toResponseBody()).build()
        }.build()
        val remote = LibraryRemote(GitHubHttp(client))
        val catalog = remote.fetchIndex(LibraryKind.Skills, "test-token")
        val item = LibraryItem("test/a", "test", "a", "Sample", path = "skills/test/a",
            files = listOf(LibraryFile("a file.md", content.size.toLong(), sha256Hex(content))))
        val progress = mutableListOf<Pair<Int, Int>>()
        val files = remote.downloadSkill(catalog, item, "test-token") { done, total -> progress += done to total }
        assertArrayEquals(content, files.single().bytes)
        assertEquals(listOf(0 to 1, 1 to 1), progress)
        assertEquals("Bearer test-token", requests.first().header("Authorization"))
        assertTrue(requests.last().url.encodedPath.endsWith("/Maple_Skills/fixed/skills/test/a/a%20file.md"))
        requests.filterNot { it.url.host == "api.github.com" }.forEach { assertNull(it.header("Authorization")) }
    }
}
