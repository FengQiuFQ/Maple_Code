package io.github.mangi.eta.data.t3

import io.github.mangi.eta.data.update.AppLatestRelease
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.update.AppUpdateSource
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class T3UpdateTest {
    @Test fun displayVersionDoesNotOverrideComparisonVersion() {
        val result = parseT3Update(reply("""{"code":200,"ver":"Maple Code 新版","version":"3.0.0","upurl":"https://example.com/update","uplog":"修复"}"""), "2.9.6")!!
        assertEquals("Maple Code 新版", result.version)
        assertEquals("3.0.0", result.comparisonVersion)
        assertEquals(AppUpdateSource.T3, result.source)
    }

    @Test fun olderServerVersionDoesNotDowngradeDebugOrReleaseBuild() {
        val remote = reply("""{"code":200,"ver":"2.9.5","version":"2.9.5"}""")
        assertNull(parseT3Update(remote, "2.9.6"))
        assertNull(parseT3Update(remote, "2.9.6-debug+1234"))
    }

    @Test fun documentedUpdateReplyIsRead() {
        // T3 接口文档的示例：code 是字符串，ver 是展示名，version 用于比较。
        val result = parseT3Update(
            reply("""{"code":"200","ver":"v2.0","version":"2.0.0","uplog":"1. 修复了已知 bug","upurl":"https://example.com/download/v2.0.apk"}"""),
            "1.9.0",
        )!!
        assertEquals("v2.0", result.version)
        assertEquals("2.0.0", result.comparisonVersion)
        assertEquals("1. 修复了已知 bug", result.notes)
        assertEquals("https://example.com/download/v2.0.apk", result.url)
    }

    @Test fun liveBackendRepliesArePromptedOrLatest() {
        // 2026-12-11 实测的 T3 应答：后台登记 3.5.5，下载地址填的是占位 "123"。
        val update = reply("""{"code":200,"ver":"3.5.5","version":"3.5.5","uplog":"这是一条更新测试","upurl":"123","safe_code":null}""")
        listOf("3.0.0", "3.0.0-debug+abc1234").forEach { current ->
            val result = parseT3Update(update, current)!!
            assertEquals("3.5.5", result.version)
            assertEquals("3.5.5", result.comparisonVersion)
            assertEquals("这是一条更新测试", result.notes)
            assertEquals(MapleBrand.TELEGRAM_CHANNEL_URL, result.url)
            assertEquals(AppUpdateSource.T3, result.source)
        }
        assertNull(parseT3Update(reply("""{"code":201,"msg":"已是最新版","time":1796986666,"safe_code":null}"""), "3.5.5"))
    }

    @Test fun strongUpdateVariableDecidesWhetherUpdateIsForced() {
        assertTrue(parseT3StrongUpdate(reply("""{"code":200,"msg":"1"}""")))
        assertTrue(parseT3StrongUpdate(reply("""{"code":200,"msg":1}""")))
        assertTrue(parseT3StrongUpdate(reply("""{"code":"200","msg":" 1 "}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":200,"msg":"0"}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":200,"msg":0}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":200,"msg":"2"}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":200,"msg":"否"}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":200,"msg":""}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":200,"msg":"  "}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":200}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":201,"msg":"1"}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":201,"msg":"0"}""")))
        assertFalse(parseT3StrongUpdate(reply("""{"code":201,"msg":"用户名或密码错误"}""")))
        assertFalse(parseT3StrongUpdate(null))
    }

    @Test fun cachedUpdateUsesOnlyTheCurrentStrongUpdateReply() = runBlocking {
        val release = AppLatestRelease("3.1.1", "https://example.com/t3", source = AppUpdateSource.T3)
        val on = reply("""{"code":200,"msg":"1"}""")
        val off = reply("""{"code":200,"msg":"0"}""")
        val forced = release.copy(mandatory = true)
        assertEquals(forced, resolveT3Update(on, null) { release })
        assertEquals(release, resolveT3Update(null, null) { release })
        assertEquals(release, resolveT3Update(off, forced) { throw IOException("offline") })
        assertEquals(release, resolveT3Update(null, forced) { throw IOException("offline") })
        assertEquals(forced, resolveT3Update(on, release) { throw IOException("offline") })
        assertNull(resolveT3Update(on, forced) { null })
    }

    @Test fun serviceLatestResponseIsAcceptedButErrorsAreNotLatest() {
        assertNull(parseT3Update(reply("""{"code":201,"msg":"已是最新版"}"""), "2.9.6"))
        assertNull(parseT3Update(reply("""{"code":201,"msg":"已是最新版本"}"""), "2.9.6"))
        // T3 的通用错误同样用 201，不能当成“已是最新”而跳过 GitHub。
        listOf("签名有误", "接口未开启", "验证数据已失效，请重试").forEach { message ->
            val failure = assertThrows(IOException::class.java) {
                parseT3Update(reply("""{"code":201,"msg":"$message"}"""), "2.9.6")
            }
            assertEquals(message, failure.message)
        }
        assertThrows(IOException::class.java) { parseT3Update(reply("""{"code":500,"msg":"维护"}"""), "2.9.6") }
    }

    @Test fun updateWithoutAnyVersionIsRejected() {
        listOf("""{"code":200}""", """{"code":200,"ver":"最新版"}""").forEach { json ->
            assertThrows(IOException::class.java) { parseT3Update(reply(json), "2.9.6") }
        }
    }

    @Test fun missingOrUnsafeLinkStillPromptsWithTelegramChannel() {
        listOf(
            """{"code":200,"version":"3.0.0"}""",
            """{"code":200,"version":"3.0.0","upurl":""}""",
            """{"code":200,"version":"3.0.0","upurl":"javascript:alert(1)"}""",
            """{"code":200,"version":"3.0.0","upurl":"ftp://example.com/a.apk"}""",
            """{"code":200,"version":"3.0.0","upurl":"https://user:pass@example.com/a.apk"}""",
        ).forEach { json ->
            val result = parseT3Update(reply(json), "2.9.6")!!
            assertEquals(MapleBrand.TELEGRAM_CHANNEL_URL, result.url)
            assertEquals("3.0.0", result.version)
        }
        assertEquals("https://example.com/a.apk", t3DownloadUrl(" example.com/a.apk "))
        listOf("123", "https://123", "localhost/a.apk").forEach { placeholder ->
            assertEquals(MapleBrand.TELEGRAM_CHANNEL_URL, t3DownloadUrl(placeholder))
        }
        assertEquals("http://192.168.1.2/a.apk", t3DownloadUrl("http://192.168.1.2/a.apk"))
    }

    @Test fun versionWrittenWithTextStillPrompts() {
        val labelled = parseT3Update(reply("""{"code":200,"ver":"v3.0.0 正式版","upurl":"https://example.com/a.apk"}"""), "2.9.6")!!
        assertEquals("3.0.0", labelled.comparisonVersion)
        assertEquals("v3.0.0 正式版", labelled.version)
        val textOnlyNumber = parseT3Update(reply("""{"code":200,"ver":"v3.0.0","version":"最新版"}"""), "2.9.6")!!
        assertEquals("3.0.0", textOnlyNumber.comparisonVersion)
    }

    @Test fun buildMetadataAndUppercaseVDoNotCreateAFalseUpdate() {
        assertNull(parseT3Update(reply("""{"code":200,"version":"V2.9.6+abc"}"""), "2.9.6-debug+def"))
    }

    @Test fun t3UpdateSuppressesGithubLookupCompletely() = runBlocking {
        val result = preferredAppUpdate(
            t3 = { AppLatestRelease("3.0.0", "https://example.com/t3", source = AppUpdateSource.T3) },
            github = { error("GitHub must not be queried") },
        )
        assertEquals(AppUpdateSource.T3, result.source)
    }

    @Test fun githubIsFallbackWhenT3HasNoUpdateOrIsTemporarilyOffline() = runBlocking {
        val github = AppLatestRelease("3.1.0", "https://example.com/github")
        assertSame(github, preferredAppUpdate({ null }, { github }))
        assertSame(github, preferredAppUpdate({ throw IOException("offline") }, { github }))
    }

    @Test fun knownT3UpdateWithMissingLinkDoesNotQueryGithub() = runBlocking {
        val result = preferredAppUpdate(
            t3 = { parseT3Update(reply("""{"code":200,"version":"3.0.0"}"""), "2.9.6") },
            github = { error("GitHub must not be queried") },
        )
        assertEquals(AppUpdateSource.T3, result.source)
        assertEquals(MapleBrand.TELEGRAM_CHANNEL_URL, result.url)
    }

    private fun reply(json: String): T3Reply {
        val data = JSONObject(json)
        return T3Reply(data.getInt("code"), data.optString("msg"), data)
    }
}
