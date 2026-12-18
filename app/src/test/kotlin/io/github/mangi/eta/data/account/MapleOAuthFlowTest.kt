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
    fun redirectingProvidersUseOnlyTheFixedAccountSiteForTheCallback() {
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

        assertEquals("https://mapleai.dev/oauth/discord", url.queryParameter("redirect_uri"))
        assertEquals("code", url.queryParameter("response_type"))
        assertEquals("identify+openid", url.queryParameter("scope"))
        assertEquals("s1", url.queryParameter("state"))
        assertEquals(setOf("mapleai.dev"), request.callbackHosts)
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
        assertFalse(MapleOAuthFlow.isCallback(request, "https://mapleai.dev/oauth/linuxdo/?code=c&state=s1"))
        assertFalse(MapleOAuthFlow.isCallback(request, "https://mapleai.dev/oauth/github?code=c&state=s1"))
        assertFalse(MapleOAuthFlow.isCallback(request, "https://evil.example.invalid/oauth/linuxdo?code=c&state=s1"))

        // 已知的两个登录主机可以打开，不将其他子域名自动纳入。
        assertTrue(MapleOAuthFlow.isAllowedNavigation(request, "https://connect.linux.do/oauth2/authorize?x=1"))
        assertTrue(MapleOAuthFlow.isAllowedNavigation(request, "https://linux.do/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "https://other.linux.do/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "http://linux.do/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "https://notlinux.do.example.invalid/"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "intent://scan#Intent;end"))
    }

    @Test
    fun rawServerErrorCodesAreNotShown() {
        assertEquals("分组列表加载失败，请重试", MapleAccountWire.readable("get_group_failed"))
        assertEquals("未找到账户", MapleAccountWire.readable("user.not_found"))
        assertEquals(MapleAccountMessages.requestFailed(), MapleAccountWire.readable("UNRECOGNIZED_SERVER_CODE"))
        assertEquals("用户名或密码错误", MapleAccountWire.readable("用户名或密码错误"))
        assertEquals(MapleAccountMessages.amountBelowMinimum(10), MapleAccountWire.readable("Top-up amount cannot be less than 10"))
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

    @Test
    fun callbackRequiresTheExactHttpsOriginAndPathEvenWhenParsedDirectly() {
        val request = githubRequest()
        val invalid = listOf(
            "http://mapleai.dev/oauth/github?code=c1&state=s1",
            "https://mapleai.dev:444/oauth/github?code=c1&state=s1",
            "https://user@mapleai.dev/oauth/github?code=c1&state=s1",
            "https://user:password@mapleai.dev/oauth/github?code=c1&state=s1",
            "https://console.mapleai.dev/oauth/github?code=c1&state=s1",
            "https://mapleai.dev.evil.invalid/oauth/github?code=c1&state=s1",
            "https://mapleai.dev/oauth/github/?code=c1&state=s1",
            "https://mapleai.dev/oauth/github/extra?code=c1&state=s1",
            "https://mapleai.dev/oauth/%67ithub?code=c1&state=s1",
            "https://mapleai.dev/oauth/github?code=c1&state=s1#ignored",
        )

        invalid.forEach { url ->
            assertFalse(url, MapleOAuthFlow.isCallback(request, url))
            assertEquals(url, MapleOAuthNavigation.Blocked, MapleOAuthFlow.classify(request, url))
            assertThrows(url, MapleApiException::class.java) {
                MapleOAuthFlow.callbackParameters(request, url)
            }
        }
        assertTrue(MapleOAuthFlow.isCallback(request, "https://mapleai.dev:443/oauth/github?code=c1&state=s1"))
    }

    @Test
    fun callbackRejectsRawEmptyUserInfo() {
        val request = githubRequest()
        val url = "https://@mapleai.dev/oauth/github?code=c1&state=s1"

        assertFalse(MapleOAuthFlow.isCallback(request, url))
        assertEquals(MapleOAuthNavigation.Blocked, MapleOAuthFlow.classify(request, url))
        assertThrows(MapleApiException::class.java) {
            MapleOAuthFlow.callbackParameters(request, url)
        }
    }

    @Test
    fun callbackRejectsRawEmptyUserAndPassword() {
        val request = githubRequest()
        val url = "https://:@mapleai.dev/oauth/github?code=c1&state=s1"

        assertFalse(MapleOAuthFlow.isCallback(request, url))
        assertEquals(MapleOAuthNavigation.Blocked, MapleOAuthFlow.classify(request, url))
        assertThrows(MapleApiException::class.java) {
            MapleOAuthFlow.callbackParameters(request, url)
        }
    }

    @Test
    fun callbackRejectsDuplicateAndAmbiguousParameters() {
        val request = githubRequest()
        val invalid = listOf(
            "code=c1&state=s1&state=s1",
            "code=c1&state=s1&%73tate=s1",
            "code=c1&code=c2&state=s1",
            "error=access_denied&error=other&state=s1",
            "code=c1&error=access_denied&state=s1",
            "code=&error=access_denied&state=s1",
            "code=c1&state=s1&error_description=a&error_description=b",
            "code=c1&state=s2",
            "code=&state=s1",
            "error=&state=s1",
        )

        invalid.forEach { query ->
            val url = "https://mapleai.dev/oauth/github?$query"
            assertEquals(query, MapleOAuthNavigation.Blocked, MapleOAuthFlow.classify(request, url))
            assertThrows(query, MapleApiException::class.java) {
                MapleOAuthFlow.callbackParameters(request, url)
            }
        }
    }

    @Test
    fun providerDenialIsAValidSingleCallback() {
        val request = githubRequest()
        val url = "https://mapleai.dev/oauth/github?error=access_denied&error_description=Denied&state=s1"

        assertEquals(MapleOAuthNavigation.Callback, MapleOAuthFlow.classify(request, url))
        assertEquals(
            mapOf("state" to "s1", "error" to "access_denied", "error_description" to "Denied"),
            MapleOAuthFlow.callbackParameters(request, url),
        )
    }

    @Test
    fun githubNavigationStaysOnItsExactHttpsHostAndPort() {
        val request = githubRequest()

        assertTrue(MapleOAuthFlow.isAllowedNavigation(request, "https://github.com/login?return_to=%2Flogin%2Foauth%2Fauthorize"))
        assertTrue(MapleOAuthFlow.isAllowedNavigation(request, "https://github.com/sessions/two-factor"))
        listOf(
            "http://github.com/login",
            "https://github.com:444/login",
            "https://user@github.com/login",
            "https://api.github.com/login",
            "https://other.github.com/login",
            "https://github.com.evil.invalid/login",
            "https://mapleai.dev/oauth/github?code=c1&state=wrong",
        ).forEach { url ->
            assertFalse(url, MapleOAuthFlow.isAllowedNavigation(request, url))
            assertEquals(url, MapleOAuthNavigation.Blocked, MapleOAuthFlow.classify(request, url))
        }
    }

    @Test
    fun githubAuthorizationEndpointCannotBeReplacedByAStatusProvider() {
        listOf(
            "https://evil.invalid/login/oauth/authorize",
            "https://github.com:444/login/oauth/authorize",
            "https://user@github.com/login/oauth/authorize",
            "https://github.com/login/oauth/authorize#fragment",
            "https://github.com/other",
        ).forEach { endpoint ->
            assertThrows(endpoint, MapleApiException::class.java) {
                MapleOAuthFlow.request(
                    MapleOAuthProvider("github", "GitHub", "gh", endpoint, "user:email", false),
                    MapleServiceStatus.Default,
                    state = "s1",
                    expiresAtSeconds = 0,
                )
            }
        }
    }

    @Test
    fun customProviderDoesNotTrustOtherSitesUnderAPublicSuffix() {
        val request = MapleOAuthFlow.request(
            MapleOAuthProvider("oidc", "Company", "oidc1", "https://login.company.co.uk:8443/auth", "openid", true),
            MapleServiceStatus.Default.copy(serverAddress = "https://evil.invalid"),
            state = "s1",
            expiresAtSeconds = 0,
        )

        assertTrue(MapleOAuthFlow.isAllowedNavigation(request, "https://login.company.co.uk:8443/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "https://login.company.co.uk/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "https://evil.co.uk:8443/login"))
        assertFalse(MapleOAuthFlow.isAllowedNavigation(request, "https://other.company.co.uk:8443/login"))
        assertEquals("https://mapleai.dev/oauth/oidc", request.authorizeUrl.toHttpUrl().queryParameter("redirect_uri"))
    }

    private fun githubRequest() = MapleOAuthFlow.request(
        MapleOAuthProvider("github", "GitHub", "gh", "https://github.com/login/oauth/authorize", "user:email", false),
        MapleServiceStatus.Default,
        state = "s1",
        expiresAtSeconds = 0,
    )
}
