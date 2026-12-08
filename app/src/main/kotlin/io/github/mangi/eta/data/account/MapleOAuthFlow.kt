package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.MapleBrand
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

    /**
     * 回调页所在的站点。提供方后台登记的回调地址就是服务端配置的站点地址（server_address），
     * 网页前端用自身的 origin 拼 redirect_uri；应用取 server_address 的 origin，没有配置时用 Maple_AI 账户站点。
     */
    fun redirectOrigin(status: MapleServiceStatus): HttpUrl {
        val configured = status.serverAddress.toHttpUrlOrNull()
        val base = configured ?: MapleBrand.ACCOUNT_BASE_URL.toHttpUrl()
        return requireNotNull(base.resolve("/"))
    }

    fun request(
        provider: MapleOAuthProvider,
        status: MapleServiceStatus,
        state: String,
        expiresAtSeconds: Long,
    ): MapleOAuthRequest {
        val endpoint = provider.authorizationEndpoint.toHttpUrlOrNull()
            ?.takeIf { it.isHttps }
            ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.oauthUnavailable(provider.name))
        val origin = redirectOrigin(status)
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
            callbackHosts = setOf(origin.host, MapleBrand.ACCOUNT_BASE_URL.toHttpUrl().host),
            callbackPath = callbackPath,
            allowedHostSuffixes = setOf(siteOf(endpoint.host)),
            expiresAtSeconds = expiresAtSeconds,
        )
    }

    /** 网页里一次主框架导航该怎么处理：回调先于白名单判断，回调所在的 Maple_AI 站点不在授权站点之内。 */
    fun classify(request: MapleOAuthRequest, url: String): MapleOAuthNavigation = when {
        isCallback(request, url) -> MapleOAuthNavigation.Callback
        isAllowedNavigation(request, url) -> MapleOAuthNavigation.Allowed
        else -> MapleOAuthNavigation.Blocked
    }

    /** 是否为本次登录的回调地址：Maple_AI 站点上的 /oauth/{provider}。 */
    fun isCallback(request: MapleOAuthRequest, url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.host in request.callbackHosts && parsed.encodedPath.trimEnd('/') == request.callbackPath
    }

    /**
     * 网页里允许打开的地址：https，且属于授权页所在的站点（含子域名，例如授权页跳到同站的登录页）。
     * 其余地址一律拦下并告诉用户被拦的是哪个站点。
     */
    fun isAllowedNavigation(request: MapleOAuthRequest, url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host
        return request.allowedHostSuffixes.any { site -> host == site || host.endsWith(".$site") }
    }

    /**
     * 从回调地址取出交给服务端的参数。state 必须与本次请求一致，否则可能是别的登录流程的回调；
     * 提供方给出 error（例如用户拒绝授权）时照样交给服务端，由服务端消耗这次 state 并给出原因。
     */
    fun callbackParameters(request: MapleOAuthRequest, url: String): Map<String, String> {
        val parsed = url.toHttpUrlOrNull()
            ?: throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthNoCode())
        val state = parsed.queryParameter("state")
        if (state != request.state) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthStateMismatch())
        }
        val code = parsed.queryParameter("code")?.takeIf { it.isNotBlank() }
        val error = parsed.queryParameter("error")?.takeIf { it.isNotBlank() }
        if (code == null && error == null) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthNoCode())
        }
        return buildMap {
            put("state", request.state)
            code?.let { put("code", it) }
            error?.let { put("error", it) }
            parsed.queryParameter("error_description")?.takeIf { it.isNotBlank() }?.let { put("error_description", it) }
        }
    }

    /** 主机名所在的站点：取最后两段（connect.linux.do → linux.do）；不足两段时就是它自己。 */
    private fun siteOf(host: String): String {
        val labels = host.split('.')
        return if (labels.size <= 2) host else labels.takeLast(2).joinToString(".")
    }
}
