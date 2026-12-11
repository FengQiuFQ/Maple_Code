package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.MapleBrand
import java.net.URI
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 第三方登录的纯逻辑：拼授权页地址、识别回调、判断网页里允许打开的地址、取回调参数。
 * 不碰网络与界面，便于单测；应用内网页与账户层都只通过这里做判断。
 *
 * 流程（服务端 controller/oauth.go）：
 * 1. POST /api/oauth/state {provider, intent:"login"} 取 flow_token，作为授权请求的 state；
 * 2. 网页打开提供方授权页，用户同意后提供方把浏览器带回站点的 /oauth/{provider}?code=&state=；
 * 3. 应用在网页加载回调页之前拦下，把 code 与 state 交给 GET /api/oauth/{provider}，
 *    响应与密码登录相同，会话写进账户层的 Cookie 存储。
 */
internal object MapleOAuthFlow {
    private const val GITHUB = "github"
    private const val CALLBACK_PREFIX = "/oauth/"

    /** 账户回调只属于固定账户站点，不接受公开配置扩展其来源。 */
    private fun redirectOrigin(): HttpUrl = MapleBrand.ACCOUNT_BASE_URL.toHttpUrl()

    fun request(
        provider: MapleOAuthProvider,
        status: MapleServiceStatus,
        state: String,
        expiresAtSeconds: Long,
    ): MapleOAuthRequest {
        val endpoint = provider.authorizationEndpoint.toHttpUrlOrNull()
            ?.takeIf {
                it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null &&
                    (provider.id != GITHUB ||
                        (it.host == "github.com" && it.port == 443 && it.encodedPath == "/login/oauth/authorize"))
            }
            ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.oauthUnavailable(provider.name))
        val origin = redirectOrigin()
        val callbackPath = CALLBACK_PREFIX + provider.id
        // 与网页前端一致：参数用“设置”语义，授权页地址里已有的同名参数被替换。
        val authorize = endpoint.newBuilder().apply {
            setQueryParameter("client_id", provider.clientId)
            if (provider.sendsRedirectUri) {
                setQueryParameter("redirect_uri", origin.newBuilder().encodedPath(callbackPath).build().toString())
            }
            // GitHub 的授权页不使用 response_type，网页前端也不带。
            if (provider.id != GITHUB) setQueryParameter("response_type", "code")
            if (provider.scope.isNotEmpty()) setQueryParameter("scope", provider.scope)
            setQueryParameter("state", state)
        }.build()
        return MapleOAuthRequest(
            providerId = provider.id,
            providerName = provider.name,
            authorizeUrl = authorize.toString(),
            state = state,
            callbackHosts = setOf(origin.host),
            callbackPath = callbackPath,
            allowedHostSuffixes = if (provider.id == "linuxdo" && endpoint.host == "connect.linux.do") {
                setOf("connect.linux.do", "linux.do")
            } else {
                setOf(endpoint.host)
            },
            expiresAtSeconds = expiresAtSeconds,
        )
    }

    /** 网页里一次主框架导航该怎么处理：回调先于白名单判断，回调所在的 Maple_AI 站点不在授权站点之内。 */
    fun classify(request: MapleOAuthRequest, url: String): MapleOAuthNavigation = when {
        isCallback(request, url) -> MapleOAuthNavigation.Callback
        isAllowedNavigation(request, url) -> MapleOAuthNavigation.Allowed
        else -> MapleOAuthNavigation.Blocked
    }

    /** 回调地址和唯一的 state、code 或 error 都必须属于本次授权。 */
    fun isCallback(request: MapleOAuthRequest, url: String): Boolean = try {
        callbackParameters(request, url)
        true
    } catch (failure: MapleApiException) {
        false
    }

    /**
     * 网页只在授权来源的精确主机和端口导航。已知提供方的跨主机登录另行明确列出，
     * 不从公共后缀推导信任其他主机。
     */
    fun isAllowedNavigation(request: MapleOAuthRequest, url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        val endpoint = request.authorizeUrl.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        if (parsed.port != endpoint.port || parsed.host == redirectOrigin().host) return false
        return parsed.host in request.allowedHostSuffixes
    }

    /**
     * 从回调地址取出交给服务端的参数。state 必须与本次请求一致，否则可能是别的登录流程的回调；
     * 提供方给出 error（例如用户拒绝授权）时照样交给服务端，由服务端消耗这次 state 并给出原因。
     */
    fun callbackParameters(request: MapleOAuthRequest, url: String): Map<String, String> {
        if (!runCatching { URI(url).rawUserInfo == null }.getOrDefault(false)) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthNoCode())
        }
        val parsed = url.toHttpUrlOrNull()
            ?: throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthNoCode())
        val origin = redirectOrigin()
        if (parsed.scheme != origin.scheme || parsed.host != origin.host || parsed.port != origin.port ||
            parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.fragment != null ||
            parsed.encodedPath != request.callbackPath
        ) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthNoCode())
        }
        val state = parsed.queryParameterValues("state").singleOrNull()
        if (state != request.state) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthStateMismatch())
        }
        val codes = parsed.queryParameterValues("code")
        val errors = parsed.queryParameterValues("error")
        val descriptions = parsed.queryParameterValues("error_description")
        val code = codes.singleOrNull()?.takeIf { it.isNotBlank() }
        val error = errors.singleOrNull()?.takeIf { it.isNotBlank() }
        if (codes.size > 1 || errors.size > 1 || descriptions.size > 1 ||
            (codes.isNotEmpty() && errors.isNotEmpty()) || (code == null && error == null)
        ) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthNoCode())
        }
        return buildMap {
            put("state", request.state)
            code?.let { put("code", it) }
            error?.let { put("error", it) }
            descriptions.singleOrNull()?.takeIf { it.isNotBlank() }?.let { put("error_description", it) }
        }
    }
}
