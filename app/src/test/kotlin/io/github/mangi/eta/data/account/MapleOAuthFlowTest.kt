package io.github.mangi.eta.data.account

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第三方登录的提供方解析、授权地址、回调识别与网页导航白名单。 */
class MapleOAuthFlowTest {

    @Test
    fun statusListsOnlyProvidersThatCanCompleteInAWebPage() {
        val status = MapleAccountWire.status(
            Json.parseToJsonElement(
                """{"github_oauth":true,"github_client_id":"gh","discord_oauth":true,"discord_client_id":"",
                "linuxdo_oauth":true,"linuxdo_client_id":"ld","oidc_enabled":true,"oidc_client_id":"oi",
                "oidc_authorization_endpoint":"http://idp.example.invalid/auth","oidc_display_name":"Company",
                "telegram_oauth":true,"wechat_login":true,"server_address":"https://mapleai.dev/",
                "custom_oauth_providers":[
                  {"id":1,"name":"Gitea","slug":"gitea","client_id":"gt","authorization_endpoint":"https://git.example.invalid/login/oauth/authorize","scopes":"read:user"},
                  {"id":2,"name":"Bad","slug":"../x","client_id":"b","authorization_endpoint":"https://bad.example.invalid/a"}]}""",
            ).jsonObject,
        )

        // Discord 缺客户端 ID、OIDC 授权页不是 https、slug 不安全的自定义提供方都不列出；微信与 Telegram 不是授权码流程。
        assertEquals(listOf("github", "linuxdo", "gitea"), status.oauthProviders.map { it.id })
        assertEquals("Gitea", status.oauthProviders.last().name)
        assertEquals("https://mapleai.dev", status.serverAddress)
    }

    @Test
    fun redirectingProvidersUseTheConfiguredSiteForTheCallback() {
        val provider = MapleOAuthProvider(
            id = "discord",
            name = "Discord",
            clientId = "d1",
            authorizationEndpoint = "https://discord.com/oauth2/authorize",
            scope = "identify+openid",
            sendsRedirectUri = true,
        )
        val status = MapleServiceStatus.Default.copy(serverAddress = "https://console.mapleai.dev")

        val request = MapleOAuthFlow.request(provider, status, state = "s1", expiresAtSeconds = 0)
        val url = request.authorizeUrl.toHttpUrl()

        assertEquals("https://console.mapleai.dev/oauth/discord", url.queryParameter("redirect_uri"))
        assertEquals("code", url.queryParameter("response_type"))
        assertEquals("identify+openid", url.queryParameter("scope"))
        assertEquals("s1", url.queryParameter("state"))
        assertEquals(setOf("console.mapleai.dev", "mapleai.dev"), request.callbackHosts)
        assertEquals("/oauth/discord", request.callbackPath)
    }

    @Test
    fun callbackAndNavigationRules() {
        val request = MapleOAuthFlow.request(
            MapleOAuthProvider("linuxdo", "LinuxDO", "ld", "https://connect.linux.do/oauth2/authorize", "", false),
            MapleServiceStatus.Default,
            state = "s1",
            expiresAtSeconds = 0,
        )

        assertTrue(MapleOAuthFlow.isCallback(request, "https://mapleai.dev/oauth/linuxdo?code=c&state=s1"))
        assertTrue(MapleOAuthFlow.isCallback(request, "https://mapleai.dev/oauth/linuxdo/?code=c&state=s1"))
        assertFalse(MapleOAuthFlow.isCallback(request, "https://mapleai.dev/oauth/github?code=c&state=s1"))
        assertFalse(MapleOAuthFlow.isCallback(request, "https://evil.example.invalid/oauth/linuxdo?code=c&state=s1"))

        // 授权页所在站点（含同站其他子域名）可以打开；其他站点与明文 http 一律拦下。
        assertTrue(MapleOAuthFlow.isAllowedNavigation(request, "https://connect.linux.do/oauth2/authorize?x=1"))
        assertTrue(MapleOAuthFlow.isAllowedNavigation(request, "https://linux.do/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "http://linux.do/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "https://notlinux.do.example.invalid/"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "intent://scan#Intent;end"))
    }

    @Test
    fun rawServerErrorCodesAreNotShown() {
        assertEquals(MapleAccountMessages.requestFailed(), MapleAccountWire.readable("get_group_failed"))
        assertEquals(MapleAccountMessages.requestFailed(), MapleAccountWire.readable("user.not_found"))
        assertEquals("用户名或密码错误", MapleAccountWire.readable("用户名或密码错误"))
        assertEquals("Top-up amount cannot be less than 10", MapleAccountWire.readable("Top-up amount cannot be less than 10"))
    }

    @Test
    fun callbackParametersRequireTheSameState() {
        val request = MapleOAuthFlow.request(
            MapleOAuthProvider("github", "GitHub", "gh", "https://github.com/login/oauth/authorize", "user:email", false),
            MapleServiceStatus.Default,
            state = "s1",
            expiresAtSeconds = 0,
        )

        assertEquals(
            mapOf("state" to "s1", "code" to "c1"),
            MapleOAuthFlow.callbackParameters(request, "https://mapleai.dev/oauth/github?code=c1&state=s1"),
        )
        assertThrows(MapleApiException::class.java) {
            MapleOAuthFlow.callbackParameters(request, "https://mapleai.dev/oauth/github?code=c1&state=s2")
        }
        assertThrows(MapleApiException::class.java) {
            MapleOAuthFlow.callbackParameters(request, "https://mapleai.dev/oauth/github?state=s1")
        }
    }
}
