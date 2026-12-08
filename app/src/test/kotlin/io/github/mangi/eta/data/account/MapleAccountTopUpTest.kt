package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.GROUPS
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.USER
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.signed
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.success
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Reply
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderSetting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 在线充值、订单与第三方登录：请求路径、请求体与响应外壳都按服务端源码的约定。 */
class MapleAccountTopUpTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MapleAccountServerFixture()
    private val state = MutableStateFlow<MapleAccountState>(MapleAccountState.Restoring)
    private val store = MemorySessionStore()
    private val controller = MapleAccountController(
        state = state,
        api = server.api(),
        sessions = store,
        provider = NoopProviderLink,
        scope = scope,
        logger = SilentLogger,
        deviceName = { "Pixel 9" },
        clock = { NOW_MILLIS },
    )

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test
    fun topUpInfoListsOnlyEnabledPaymentKindsWithTheirMinimums() = runBlocking {
        signIn()
        server.ok("GET", "/api/user/topup/info", TOP_UP_INFO)

        val info = (controller.topUpInfo() as MapleResult.Success).value

        assertTrue(info.onlineAvailable)
        assertEquals(listOf("alipay", "wxpay", "stripe", "waffo#0", "waffo#1"), info.methods.map { it.key })
        val alipay = info.methods.first { it.type == "alipay" }
        assertEquals(MapleTopUpKind.Epay, alipay.kind)
        // 方式自己的最低额（字符串 "5"）大于全局最低额 2 时取前者。
        assertEquals(5L, alipay.minAmount)
        assertEquals(2L, info.methods.first { it.type == "wxpay" }.minAmount)
        assertEquals(3L, info.methods.first { it.type == "stripe" }.minAmount)
        val waffo = info.methods.filter { it.kind == MapleTopUpKind.Waffo }
        assertEquals(listOf("Card", "Wallet"), waffo.map { it.name })
        assertEquals(listOf(0, 1), waffo.map { it.waffoIndex })
        assertEquals(listOf(10L, 50L), info.presets.map { it.amount })
        assertEquals(0.95, info.presets.first { it.amount == 50L }.discount, 0.0)
        assertEquals(1.0, info.presets.first { it.amount == 10L }.discount, 0.0)
        assertEquals(listOf("prod_1"), info.products.map { it.productId })
        assertEquals(2L, info.minAmount)
        assertFalse(info.amountInTokens)
    }

    @Test
    fun onlineTopUpIsUnavailableWhenNoPaymentIsEnabled() = runBlocking {
        signIn()
        server.ok(
            "GET",
            "/api/user/topup/info",
            """{"enable_online_topup":false,"enable_stripe_topup":false,"enable_creem_topup":false,
            "enable_waffo_topup":false,"enable_waffo_pancake_topup":false,"enable_redemption":true,
            "pay_methods":[{"name":"Alipay","type":"alipay"}],"min_topup":1,"amount_options":[],"discount":{}}""",
        )

        val info = (controller.topUpInfo() as MapleResult.Success).value

        assertFalse(info.onlineAvailable)
        assertTrue(info.redemptionEnabled)
        // 没有预设时按最低额的倍数生成，与网页一致。
        assertEquals(listOf(1L, 5L, 10L, 30L, 50L, 100L, 300L, 500L), info.presets.map { it.amount })
    }

    @Test
    fun quoteUsesThePaymentKindEndpointAndKeepsTheServerAmount() = runBlocking {
        signIn()
        server.on("POST", "/api/user/amount") { Reply(200, """{"message":"success","data":"36.50"}""") }
        server.on("POST", "/api/user/stripe/amount") { Reply(200, """{"message":"success","data":"5.00"}""") }

        val epay = controller.topUpQuote(EPAY, 5)
        val stripe = controller.topUpQuote(STRIPE, 5)

        assertEquals(MapleResult.Success("36.50"), epay)
        assertEquals(MapleResult.Success("5.00"), stripe)
        val body = Json.parseToJsonElement(server.seen("POST", "/api/user/amount").single().body).jsonObject
        assertEquals(5L, body["amount"]!!.jsonPrimitive.long)
        assertEquals("Bearer at-1", server.seen("POST", "/api/user/amount").single().authorization)
    }

    @Test
    fun paymentErrorsCarryTheServerReason() = runBlocking {
        signIn()
        server.on("POST", "/api/user/amount") {
            Reply(
                200,
                """{"message":"error","data":"Top-up amount cannot be less than 10","message_key":"Top-up amount cannot be less than {{min}}"}""",
            )
        }
        server.on("POST", "/api/user/stripe/pay") { Reply(200, """{"success":false,"message":"Stripe is not configured"}""") }

        val quote = controller.topUpQuote(EPAY, 5)
        val pay = controller.createTopUpPayment(STRIPE, 5)

        assertEquals(MapleResult.Failure(MapleFailureKind.Rejected, "Top-up amount cannot be less than 10"), quote)
        assertEquals(MapleResult.Failure(MapleFailureKind.Rejected, "Stripe is not configured"), pay)
    }

    @Test
    fun unresolvedPaymentPreservesTheCreatedOrderWithoutRepeatingThePost() = runBlocking {
        signIn()
        server.on("POST", "/api/user/pay") {
            Reply(
                200,
                """{"success":false,"code":"payment_creation_unresolved","message":"Failed to start payment",
                "order":{"order_id":"T-original","kind":"topup","amount":"36.50","currency":"CNY",
                "payment_method":"alipay","status":"pending","ticket":"view-ticket"}}""",
            )
        }

        val result = controller.createTopUpPayment(EPAY, 5) as MapleResult.Failure

        assertEquals(MapleFailureKind.Rejected, result.kind)
        assertEquals(MapleAccountMessages.paymentCreationUnresolved(), result.message)
        assertEquals("T-original", result.paymentOrderId)
        assertEquals(1, server.seen("POST", "/api/user/pay").size)
    }

    @Test
    fun unavailablePaymentViewKeepsTheOrderAndDoesNotBecomeSuccessFromItsMessage() = runBlocking {
        signIn()
        server.on("POST", "/api/user/pay") {
            Reply(
                200,
                """{"success":false,"code":"payment_view_unavailable","message":"success",
                "order":{"order_id":"T-view","kind":"topup","status":"pending"}}""",
            )
        }

        val result = controller.createTopUpPayment(EPAY, 5) as MapleResult.Failure

        assertEquals("T-view", result.paymentOrderId)
        assertEquals(MapleAccountMessages.paymentViewUnavailable(), result.message)
        assertEquals(1, server.seen("POST", "/api/user/pay").size)
    }

    @Test
    fun paymentFailureWithoutATopUpOrderDoesNotInventAnOrderIdentity() = runBlocking {
        signIn()
        server.on("POST", "/api/user/pay") {
            Reply(
                200,
                """{"success":false,"code":"payment_request_failed","message":"Failed to start payment",
                "order":{"order_id":"subscription-order","kind":"subscription","status":"pending"}}""",
            )
        }

        val result = controller.createTopUpPayment(EPAY, 5) as MapleResult.Failure

        assertNull(result.paymentOrderId)
        assertEquals(MapleAccountMessages.paymentRequestFailed(), result.message)
    }

    @Test
    fun createdOrderIsQueriedByItsExactTradeNumberInsteadOfTheLatestOrder() = runBlocking {
        signIn()
        server.ok(
            "GET", "/api/user/topup/self",
            """{"page":1,"page_size":100,"total":2,"items":[
            {"id":9,"trade_no":"T-original-newer","status":"success"},
            {"id":8,"trade_no":"T-original","status":"pending"}]}""",
        )

        val order = (controller.topUpOrder("T-original") as MapleResult.Success).value

        assertEquals("T-original", order?.tradeNo)
        assertEquals(MapleTopUpStatus.Pending, order?.status)
        val request = server.seen("GET", "/api/user/topup/self").single()
        assertEquals(mapOf("p" to "1", "page_size" to "100", "keyword" to "T-original"), request.query)
        assertEquals("Bearer at-1", request.authorization)
    }

    @Test
    fun unrelatedOrderNeverResolvesTheCreatedOrder() = runBlocking {
        signIn()
        server.ok("GET", "/api/user/topup/self", """{"items":[{"id":9,"trade_no":"other","status":"success"}]}""")

        assertEquals(MapleResult.Success<MapleTopUpOrder?>(null), controller.topUpOrder("T-original"))
    }

    @Test
    fun amountsBelowTheMethodMinimumAreRejectedWithoutARequest() = runBlocking {
        signIn()

        val result = controller.createTopUpPayment(EPAY, 1)

        assertTrue(result is MapleResult.Failure)
        assertEquals(MapleFailureKind.Rejected, (result as MapleResult.Failure).kind)
        assertTrue(server.seen("POST", "/api/user/pay").isEmpty())
    }

    @Test
    fun epayPaymentReturnsTheGatewayFormToPost() = runBlocking {
        signIn()
        server.on("POST", "/api/user/pay") {
            Reply(
                200,
                """{"message":"success","data":{"pid":"1001","type":"alipay","money":"36.50","sign":"abc"},
                "url":"https://pay.example.invalid/submit.php"}""",
            )
        }

        val payment = (controller.createTopUpPayment(EPAY, 5) as MapleResult.Success).value

        assertEquals(
            MapleTopUpPayment.SubmitForm(
                url = "https://pay.example.invalid/submit.php",
                fields = mapOf("pid" to "1001", "type" to "alipay", "money" to "36.50", "sign" to "abc"),
            ),
            payment,
        )
        val body = Json.parseToJsonElement(server.seen("POST", "/api/user/pay").single().body).jsonObject
        assertEquals("alipay", body["payment_method"]!!.jsonPrimitive.content)
        assertEquals(5L, body["amount"]!!.jsonPrimitive.long)
    }

    @Test
    fun linkPaymentsReturnTheirPaymentPage() = runBlocking {
        signIn()
        server.on("POST", "/api/user/stripe/pay") {
            Reply(200, """{"message":"success","data":{"pay_link":"https://checkout.example.invalid/s"}}""")
        }
        server.on("POST", "/api/user/waffo/pay") {
            Reply(200, """{"message":"success","data":{"payment_url":"https://checkout.example.invalid/w","order_id":"o1"}}""")
        }
        server.on("POST", "/api/user/creem/pay") {
            Reply(200, """{"message":"success","data":{"checkout_url":"https://checkout.example.invalid/c","order_id":"o2"}}""")
        }

        val stripe = controller.createTopUpPayment(STRIPE, 5)
        val waffo = controller.createTopUpPayment(WAFFO, 5)
        val creem = controller.buyTopUpProduct(MapleTopUpProduct("prod_1", "Pack", 9.9, "USD", 5_000_000))

        assertEquals(MapleResult.Success(MapleTopUpPayment.OpenUrl("https://checkout.example.invalid/s")), stripe)
        assertEquals(MapleResult.Success(MapleTopUpPayment.OpenUrl("https://checkout.example.invalid/w")), waffo)
        assertEquals(MapleResult.Success(MapleTopUpPayment.OpenUrl("https://checkout.example.invalid/c")), creem)
        val stripeBody = Json.parseToJsonElement(server.seen("POST", "/api/user/stripe/pay").single().body).jsonObject
        assertEquals("stripe", stripeBody["payment_method"]!!.jsonPrimitive.content)
        val waffoBody = Json.parseToJsonElement(server.seen("POST", "/api/user/waffo/pay").single().body).jsonObject
        assertEquals(1, waffoBody["pay_method_index"]!!.jsonPrimitive.int)
        val creemBody = Json.parseToJsonElement(server.seen("POST", "/api/user/creem/pay").single().body).jsonObject
        assertEquals("prod_1", creemBody["product_id"]!!.jsonPrimitive.content)
        assertEquals("creem", creemBody["payment_method"]!!.jsonPrimitive.content)
    }

    @Test
    fun ordersMapServerStatuses() = runBlocking {
        signIn()
        server.ok(
            "GET",
            "/api/user/topup/self",
            """{"page":1,"page_size":20,"total":4,"items":[
            {"id":4,"amount":10,"money":73.0,"trade_no":"T4","payment_method":"alipay","create_time":1765000000,"complete_time":0,"status":"pending"},
            {"id":3,"amount":5,"money":36.5,"trade_no":"T3","payment_method":"wxpay","create_time":1764990000,"complete_time":1764990100,"status":"success"},
            {"id":2,"amount":5,"money":36.5,"trade_no":"T2","payment_method":"stripe","create_time":1764980000,"complete_time":0,"status":"expired"},
            {"id":1,"amount":5,"money":36.5,"trade_no":"T1","payment_method":"stripe","create_time":1764970000,"complete_time":0,"status":"refunding"}]}""",
        )

        val page = (controller.topUpOrders(1, 20) as MapleResult.Success).value

        assertEquals(
            listOf(MapleTopUpStatus.Pending, MapleTopUpStatus.Success, MapleTopUpStatus.Expired, MapleTopUpStatus.Unknown),
            page.items.map { it.status },
        )
        assertEquals("refunding", page.items.last().rawStatus)
        assertEquals(4, page.total)
        assertFalse(page.hasMore)
        val seen = server.seen("GET", "/api/user/topup/self").single()
        assertEquals(mapOf("p" to "1", "page_size" to "20"), seen.query)
    }

    @Test
    fun oauthSignInStoresTheSessionLikeAPasswordSignIn() = runBlocking {
        server.ok("GET", "/api/status", OAUTH_STATUS)
        server.ok("POST", "/api/oauth/state", """{"flow_token":"flow-1","expires_at":4102444800}""")
        server.on("GET", "/api/oauth/github") {
            Reply(200, """{"success":true,"message":"","data":${signed("at-1")}}""", listOf("Set-Cookie" to "session=s1; Path=/"))
        }
        accountRoutes()
        controller.start().join()

        val request = (controller.startOAuthSignIn("github") as MapleResult.Success).value
        val authorize = request.authorizeUrl.toHttpUrl()
        assertEquals("github.com", authorize.host)
        assertEquals("Iv1.client", authorize.queryParameter("client_id"))
        assertEquals("flow-1", authorize.queryParameter("state"))
        assertEquals("user:email", authorize.queryParameter("scope"))
        assertNull(authorize.queryParameter("redirect_uri"))
        val stateBody = Json.parseToJsonElement(server.seen("POST", "/api/oauth/state").single().body).jsonObject
        assertEquals("github", stateBody["provider"]!!.jsonPrimitive.content)
        assertEquals("login", stateBody["intent"]!!.jsonPrimitive.content)

        val result = controller.completeOAuthSignIn(request, "https://mapleai.dev/oauth/github?code=c-1&state=flow-1")

        assertEquals(MapleSignInResult.Success, result)
        assertEquals(mapOf("code" to "c-1", "state" to "flow-1"), server.seen("GET", "/api/oauth/github").single().query)
        val signedIn = state.value as MapleAccountState.SignedIn
        assertEquals("maple", signedIn.user.username)
        val saved = store.stored!!
        assertEquals("at-1", saved.accessToken)
        assertTrue(saved.cookies.any { it.startsWith("session=s1") })
    }

    @Test
    fun oauthCallbackWithAnotherStateIsRejectedWithoutReachingTheServer() = runBlocking {
        server.ok("GET", "/api/status", OAUTH_STATUS)
        server.ok("POST", "/api/oauth/state", """{"flow_token":"flow-1","expires_at":4102444800}""")
        controller.start().join()
        val request = (controller.startOAuthSignIn("github") as MapleResult.Success).value

        val result = controller.completeOAuthSignIn(request, "https://mapleai.dev/oauth/github?code=c-1&state=other")

        assertTrue(result is MapleSignInResult.Failure)
        assertTrue(server.seen("GET", "/api/oauth/github").isEmpty())
        assertEquals(MapleAccountState.SignedOut, state.value)
    }

    @Test
    fun oauthDenialIsForwardedAndTheServerReasonIsShown() = runBlocking {
        server.ok("GET", "/api/status", OAUTH_STATUS)
        server.ok("POST", "/api/oauth/state", """{"flow_token":"flow-1","expires_at":4102444800}""")
        server.on("GET", "/api/oauth/github") { Reply(200, """{"success":false,"message":"The user has denied access"}""") }
        controller.start().join()
        val request = (controller.startOAuthSignIn("github") as MapleResult.Success).value

        val result = controller.completeOAuthSignIn(
            request,
            "https://mapleai.dev/oauth/github?error=access_denied&error_description=denied&state=flow-1",
        )

        assertEquals(MapleSignInResult.Failure(MapleFailureKind.Rejected, "The user has denied access"), result)
        assertEquals(
            mapOf("state" to "flow-1", "error" to "access_denied", "error_description" to "denied"),
            server.seen("GET", "/api/oauth/github").single().query,
        )
    }

    @Test
    fun disabledOAuthProviderCannotBeStarted() = runBlocking {
        server.ok("GET", "/api/status", OAUTH_STATUS)
        controller.start().join()

        val result = controller.startOAuthSignIn("discord")

        assertTrue(result is MapleResult.Failure)
        assertTrue(server.seen("POST", "/api/oauth/state").isEmpty())
    }

    private suspend fun signIn() {
        accountRoutes()
        server.ok("GET", "/api/status", MapleAccountServerFixture.STATUS)
        server.ok("POST", "/api/user/login", signed("at-1"))
        controller.start().join()
        assertEquals(MapleSignInResult.Success, controller.signIn("maple", "secret"))
        controller.connectJob?.join()
    }

    private fun accountRoutes() {
        server.ok("GET", "/api/user/self", USER)
        server.ok("GET", "/api/user/self/groups", GROUPS)
    }

    private class MemorySessionStore : MapleSessionStore {
        @Volatile
        var stored: MapleStoredSession? = null

        override fun read(): MapleStoredSession? = stored

        override fun write(session: MapleStoredSession) {
            stored = session
        }

        override fun clear() {
            stored = null
        }
    }

    /** 推理接入不在这组测试的范围内：服务商写入一律成功，模型目录为空，接入以“没有模型”结束。 */
    private object NoopProviderLink : MapleProviderLink {
        override suspend fun ensureRegistered() = Unit

        override suspend fun hasUsableSelection(): Boolean = true

        override suspend fun writeKey(apiKey: String): ProviderSetting = OpenAiCompatibleProviderSetting(
            id = MapleBrand.PROVIDER_ID,
            name = MapleBrand.SERVICE_NAME,
            baseUrl = MapleBrand.OPENAI_BASE_URL,
            apiKey = apiKey,
            isBuiltIn = true,
        )

        override suspend fun fetchCatalog(provider: ProviderSetting): Result<List<Model>> = Result.success(emptyList())

        override suspend fun applyModels(provider: ProviderSetting, models: List<Model>): Int = models.size

        override suspend fun selectDefaultModel() = Unit

        override suspend fun clear() = Unit
    }

    private object SilentLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit

        override fun info(message: String) = Unit

        override fun warn(message: String) = Unit

        override fun error(message: String, throwable: Throwable?) = Unit
    }

    private companion object {
        const val NOW_MILLIS = 1_765_000_000_000L

        val EPAY = MapleTopUpMethod("alipay", "Alipay", MapleTopUpKind.Epay, minAmount = 2)
        val STRIPE = MapleTopUpMethod("stripe", "Stripe", MapleTopUpKind.Stripe, minAmount = 1)
        val WAFFO = MapleTopUpMethod("waffo", "Wallet", MapleTopUpKind.Waffo, minAmount = 1, waffoIndex = 1)

        const val TOP_UP_INFO = """{"enable_online_topup":true,"enable_stripe_topup":true,"enable_creem_topup":true,
            "enable_waffo_topup":true,"enable_waffo_pancake_topup":false,"enable_redemption":true,
            "payment_compliance_confirmed":true,
            "pay_methods":[{"name":"Alipay","type":"alipay","color":"#1677FF","min_topup":"5"},
              {"name":"WeChat Pay","type":"wxpay","color":"#07C160"},
              {"name":"Stripe","type":"stripe","color":"#635BFF","min_topup":"3"},
              {"name":"Waffo Pancake","type":"waffo_pancake","min_topup":"1"},
              {"name":"Waffo (Global Payment)","type":"waffo","min_topup":"1"}],
            "waffo_pay_methods":[{"name":"Card","payMethodType":"CARD"},{"name":"Wallet","payMethodType":"EWALLET"}],
            "creem_products":"[{\"productId\":\"prod_1\",\"name\":\"Pack\",\"price\":9.9,\"currency\":\"USD\",\"quota\":5000000}]",
            "min_topup":2,"stripe_min_topup":3,"waffo_min_topup":1,"waffo_pancake_min_topup":1,
            "amount_options":[10,50],"discount":{"50":0.95},"topup_link":""}"""

        const val OAUTH_STATUS = """{"quota_per_unit":500000,"quota_display_type":"USD","turnstile_check":false,
            "github_oauth":true,"github_client_id":"Iv1.client","discord_oauth":false,"discord_client_id":"d1",
            "server_address":"https://mapleai.dev"}"""
    }
}
