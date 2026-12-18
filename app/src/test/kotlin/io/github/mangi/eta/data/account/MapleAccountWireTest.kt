package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.ProviderSourceTypes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MapleAccountWireTest {
    @Test
    fun groupDisplayRenameSurvivesStorageWithoutChangingTheRoutingName() {
        val route = "codex - 企业级高稳专线 - 满智商  - 90+缓（禁止破甲，蒸馏）"
        val label = "Codex - 企业级高稳专线 - 满智商  - 92+缓（禁止破甲，蒸馏）"
        val group = MapleAccountWire.groups(
            element("""{"$route":{"label":"$label","ratio":0.32}}"""),
        ).single()
        val stored = MapleStoredSession.StoredGroup.of(group)
        val snapshot = Json.encodeToJsonElement(MapleStoredSession.StoredGroup.serializer(), stored).jsonObject

        assertEquals(route, group.name)
        assertEquals(JsonPrimitive(label), snapshot["label"])
        assertEquals(stored, Json.decodeFromJsonElement(MapleStoredSession.StoredGroup.serializer(), snapshot))
    }

    @Test
    fun missingOrBlankGroupLabelsAndOldSavedGroupsUseTheirRoutingNames() {
        val groups = MapleAccountWire.groups(element("""{"default":{"ratio":1},"vip":{"label":"  ","ratio":2}}"""))
        assertEquals(listOf("default", "vip"), groups.map { it.displayName })
        val old = Json.decodeFromString(MapleStoredSession.StoredGroup.serializer(), """{"name":"default"}""")
        assertEquals("default", old.toModel().displayName)
    }

    @Test
    fun statusReadsLiveServiceConfiguration() {
        val status = MapleAccountWire.status(obj(MapleAccountServerFixture.STATUS))

        assertEquals(MapleBrand.SERVICE_NAME, status.systemName)
        assertEquals(500_000.0, status.quotaPerUnit, 0.0)
        assertTrue(status.displayInCurrency)
        assertEquals("$", status.currencySymbol)
        assertEquals(1.0, status.exchangeRate, 0.0)
        assertTrue(status.registerEnabled)
        assertTrue(status.emailVerificationRequired)
        assertTrue(status.checkInEnabled)
        assertFalse(status.humanVerificationRequired)
        assertFalse(status.turnstileEnabled)
        assertFalse(status.capEnabled)
        assertFalse(status.androidAttestationEnabled)
        assertTrue(status.defaultUseAutoGroup)
        assertFalse(status.passwordLoginEncryptionEnabled)
    }

    @Test
    fun statusFollowsDisplayTypeForCurrencyAndRate() {
        val cny = MapleAccountWire.status(obj("""{"quota_display_type":"CNY","usd_exchange_rate":"7.2"}"""))
        assertEquals("¥", cny.currencySymbol)
        assertEquals(7.2, cny.exchangeRate, 0.0)

        val custom = MapleAccountWire.status(
            obj("""{"quota_display_type":"CUSTOM","custom_currency_symbol":"€","custom_currency_exchange_rate":0.9}"""),
        )
        assertEquals("€", custom.currencySymbol)
        assertEquals(0.9, custom.exchangeRate, 0.0)

        val tokens = MapleAccountWire.status(obj("""{"quota_display_type":"TOKENS","display_in_currency":true}"""))
        assertFalse(tokens.displayInCurrency)

        val legacy = MapleAccountWire.status(obj("""{"display_in_currency":false}"""))
        assertFalse(legacy.displayInCurrency)
    }

    @Test
    fun statusTreatsAnyHumanCheckOrClosedPasswordRegistrationAsRealState() {
        val status = MapleAccountWire.status(
            obj("""{"turnstile_check":false,"cap_check":true,"register_enabled":true,"password_register_enabled":false}"""),
        )

        assertTrue(status.humanVerificationRequired)
        assertFalse(status.turnstileEnabled)
        assertTrue(status.capEnabled)
        assertFalse(status.registerEnabled)
    }

    @Test
    fun statusKeepsBothHumanVerificationProviderFlags() {
        val status = MapleAccountWire.status(obj("""{"turnstile_check":true,"cap_check":true}"""))

        assertTrue(status.humanVerificationRequired)
        assertTrue(status.turnstileEnabled)
        assertTrue(status.capEnabled)
    }

    @Test
    fun androidAttestationIsOptInAndIndependentFromWebProviders() {
        assertFalse(MapleAccountWire.status(obj("{}")).androidAttestationEnabled)
        assertFalse(MapleAccountWire.status(obj("""{"android_attestation_enabled":false}""")).androidAttestationEnabled)
        val status = MapleAccountWire.status(obj("""{"android_attestation_enabled":true}"""))
        assertTrue(status.androidAttestationEnabled)
        assertFalse(status.turnstileEnabled)
        assertFalse(status.capEnabled)
    }

    @Test
    fun loginKeyRequiresEnabledKeyWithId() {
        val key = MapleAccountWire.loginKey(obj("""{"enabled":true,"kid":"k1","public_key":"PEM"}"""))!!
        assertEquals("k1", key.keyId)
        assertEquals("PEM", key.publicKeyPem)
        assertNull(MapleAccountWire.loginKey(obj("""{"enabled":false,"kid":"k1","public_key":"PEM"}""")))
        assertNull(MapleAccountWire.loginKey(obj("""{"enabled":true,"public_key":"PEM"}""")))
    }

    @Test
    fun loginOutcomeReadsSessionAndFlatLegacyUser() {
        val signed = MapleAccountWire.loginOutcome(obj(MapleAccountServerFixture.signed("at-1", "sid-1")))
            as MapleLoginOutcome.Signed
        assertEquals(7L, signed.credentials.userId)
        assertEquals("at-1", signed.credentials.accessToken)
        assertEquals("sid-1", signed.credentials.sessionId)
        assertEquals(4102444800L, signed.credentials.accessExpiresAt)

        val legacy = MapleAccountWire.loginOutcome(obj("""{"id":"12","username":"maple","group":"default"}"""))
            as MapleLoginOutcome.Signed
        assertEquals(12L, legacy.credentials.userId)
        assertEquals("", legacy.credentials.accessToken)
    }

    @Test
    fun refreshOutcomeKeepsOmittedCredentials() {
        val previous = MapleCredentials(7, "at-existing", "sid-existing", 4_102_444_800L)

        val outcome = MapleAccountWire.loginOutcome(obj("{}"), previous) as MapleLoginOutcome.Signed

        assertEquals(previous, outcome.credentials)
    }

    @Test
    fun refreshOutcomeCombinesReturnedAndOmittedCredentials() {
        val previous = MapleCredentials(7, "at-existing", "sid-existing", 4_102_444_800L)
        val tokenOnly = MapleAccountWire.loginOutcome(
            obj("""{"access_token":"at-rotated"}"""),
            previous,
        ) as MapleLoginOutcome.Signed
        val expiryOnly = MapleAccountWire.loginOutcome(
            obj("""{"access_expires_at":4102444900}"""),
            previous,
        ) as MapleLoginOutcome.Signed

        assertEquals(previous.copy(accessToken = "at-rotated"), tokenOnly.credentials)
        assertEquals(previous.copy(accessExpiresAt = 4_102_444_900L), expiryOnly.credentials)
    }

    @Test
    fun refreshOutcomePreservesExplicitEmptyAndNullCredentials() {
        val previous = MapleCredentials(7, "at-existing", "sid-existing", 4_102_444_800L)
        for (response in listOf(
            """{"access_token":"","access_expires_at":0}""",
            """{"access_token":null,"access_expires_at":null}""",
        )) {
            val outcome = MapleAccountWire.loginOutcome(obj(response), previous) as MapleLoginOutcome.Signed

            assertEquals(previous.copy(accessToken = "", accessExpiresAt = 0), outcome.credentials)
        }
    }

    @Test
    fun loginOutcomeDistinguishesTwoFactorFromUnsupportedVerification() {
        val twoFactor = MapleAccountWire.loginOutcome(
            obj("""{"require_verification":true,"methods":[{"method":"passkey","available":true},
                {"method":"2fa","available":true}],"flow_token":"flow-1","expires_at":100}"""),
        ) as MapleLoginOutcome.TwoFactor
        assertEquals("flow-1", twoFactor.challenge.flowToken)
        assertEquals(100L, twoFactor.challenge.expiresAt)
        assertFalse(twoFactor.challenge.legacy)

        val passkeyOnly = MapleAccountWire.loginOutcome(
            obj("""{"require_verification":true,"methods":[{"method":"passkey","available":true}],"flow_token":"f"}"""),
        )
        assertEquals(MapleLoginOutcome.VerificationUnsupported, passkeyOnly)

        val legacy = MapleAccountWire.loginOutcome(obj("""{"require_2fa":true}""")) as MapleLoginOutcome.TwoFactor
        assertTrue(legacy.challenge.legacy)
    }

    @Test
    fun loginOutcomeWithoutAnyUserIdIsRejected() {
        try {
            MapleAccountWire.loginOutcome(obj("""{"access_token":"at"}"""))
            fail("expected MapleApiException")
        } catch (failure: MapleApiException) {
            assertEquals(MapleFailureKind.Server, failure.kind)
            assertEquals(MapleAccountMessages.invalidAccount(), failure.message)
        }
    }

    @Test
    fun userReadsQuotaFields() {
        val user = MapleAccountWire.user(obj(MapleAccountServerFixture.USER))

        assertEquals(7L, user.id)
        assertEquals("maple", user.username)
        assertEquals("Maple", user.displayName)
        assertEquals("m@example.com", user.email)
        assertEquals("default", user.group)
        assertEquals(1_000_000L, user.quota)
        assertEquals(250_000L, user.usedQuota)
        assertEquals(12L, user.requestCount)
    }

    @Test
    fun groupsMarkTextualRatioAsAutomatic() {
        val groups = MapleAccountWire.groups(
            element("""{"default":{"desc":"Default","ratio":1},"vip":{"desc":"VIP","ratio":"0.8"},
                "auto":{"desc":"Auto","ratio":"自动"},"smart":{"ratio":"按可用性"}}"""),
        ).associateBy { it.name }

        assertEquals(1.0, groups.getValue("default").ratio, 0.0)
        assertFalse(groups.getValue("default").automatic)
        assertEquals(0.8, groups.getValue("vip").ratio, 0.0)
        assertFalse(groups.getValue("vip").automatic)
        assertTrue(groups.getValue("auto").automatic)
        assertEquals(1.0, groups.getValue("auto").ratio, 0.0)
        assertTrue(groups.getValue("smart").automatic)
        assertEquals("Default", groups.getValue("default").description)
        assertTrue(MapleAccountWire.groups(element("[]")).isEmpty())
    }

    @Test
    fun groupsOmitHiddenEntriesWithoutChangingVisibleOrderOrRatios() {
        val groups = MapleAccountWire.groups(
            element("""{"default":{"ratio":1},"hidden":{"ratio":2,"hidden":true},
                "hidden-number":{"hidden":1},"vip":{"ratio":"0.8","hidden":false},
                "hidden-text":{"hidden":"true"},"auto":{"ratio":"auto","hidden":"0"}}"""),
        )

        assertEquals(listOf("default", "vip", "auto"), groups.map { it.name })
        assertEquals(0.8, groups[1].ratio, 0.0)
        assertTrue(groups[2].automatic)
        assertTrue(MapleAccountWire.groups(element("""{"only":{"hidden":true}}""")).isEmpty())
    }

    @Test
    fun modelNamesAcceptStringsAndObjectsAndDropDuplicates() {
        val names = MapleAccountWire.modelNames(element("""["gpt-5", {"id":"claude-opus-5-5"}, " GPT-5 ", "", 3]"""))

        assertEquals(listOf("gpt-5", "claude-opus-5-5", "3"), names)
    }

    @Test
    fun tokensReadPagedAndLegacyListsAndOnlyKeepFullKeys() {
        val paged = MapleAccountWire.tokens(
            element("""{"items":[{"id":1,"name":"a","group":"auto","status":1,"expired_time":-1,"key":"abc**xyz"},
                {"id":2,"name":"b","group":"default","status":2,"expired_time":100,"key":"sk-plain"}],"total":2}"""),
        )
        assertEquals(listOf(1L, 2L), paged.map { it.id })
        assertNull(paged[0].plainKey)
        assertEquals("sk-plain", paged[1].plainKey)
        assertTrue(paged[0].isUsable(nowSeconds = 1_000))
        assertFalse(paged[1].isUsable(nowSeconds = 1_000))

        val legacy = MapleAccountWire.tokens(element("""[{"id":3,"name":"c","key":"rawkey"}]"""))
        assertEquals("sk-rawkey", legacy.single().plainKey)
        assertEquals(MapleRemoteToken.STATUS_ENABLED, legacy.single().status)
    }

    @Test
    fun tokenExpiryInThePastIsNotUsable() {
        val token = MapleRemoteToken(1, "a", "auto", MapleRemoteToken.STATUS_ENABLED, expiredTime = 500, plainKey = null)

        assertTrue(token.isUsable(nowSeconds = 499))
        assertFalse(token.isUsable(nowSeconds = 500))
    }

    @Test
    fun revealedKeyAcceptsObjectOrStringAndRejectsMaskedValues() {
        assertEquals("sk-abc", MapleAccountWire.revealedKey(element("""{"key":"abc"}""")))
        assertEquals("sk-abc", MapleAccountWire.revealedKey(element("\"sk-abc\"")))
        for (bad in listOf("""{"key":"ab**cd"}""", """{"key":"ab cd"}""", "null")) {
            try {
                MapleAccountWire.revealedKey(element(bad))
                fail("expected MapleApiException for $bad")
            } catch (failure: MapleApiException) {
                assertEquals(MapleFailureKind.Server, failure.kind)
            }
        }
    }

    @Test
    fun redeemedQuotaAcceptsNumberOrObject() {
        assertEquals(500_000L, MapleAccountWire.redeemedQuota(element("500000")))
        assertEquals(250_000L, MapleAccountWire.redeemedQuota(element("""{"quota":250000}""")))
        assertEquals(0L, MapleAccountWire.redeemedQuota(null))
    }

    @Test
    fun usagePageReadsItemsTypesAndTotal() {
        val page = MapleAccountWire.usagePage(
            element("""{"items":[
                {"id":9,"created_at":1700000000,"type":2,"model_name":"gpt-5","token_name":"t","group":"auto",
                 "prompt_tokens":100,"completion_tokens":20,"quota":1500,"use_time":3,"is_stream":true,"content":"x"},
                {"id":10,"type":1,"quota":500000,"content":"兑换"},
                {"id":11,"type":99}
            ],"total":45,"page":2,"page_size":20}"""),
            page = 2,
            pageSize = 20,
        )

        assertEquals(listOf(MapleUsageType.Consume, MapleUsageType.TopUp, MapleUsageType.Other), page.items.map { it.type })
        val first = page.items.first()
        assertEquals(1_700_000_000L, first.createdAtSeconds)
        assertEquals("gpt-5", first.modelName)
        assertEquals(100L, first.promptTokens)
        assertEquals(20L, first.completionTokens)
        assertEquals(1500L, first.quota)
        assertEquals(3, first.durationSeconds)
        assertTrue(first.stream)
        assertEquals(45, page.total)
        assertTrue(page.hasMore)
    }

    @Test
    fun usagePageTranslatesOnlyErrorRecords() {
        val page = MapleAccountWire.usagePage(
            element("""[{"type":5,"content":"UPSTREAM_TIMEOUT"},{"type":5,"content":"token_deleted"},
                {"type":4,"content":"UPSTREAM_TIMEOUT"},{"type":2,"content":"token_deleted"}]"""),
            page = 1, pageSize = 10,
        )
        assertTrue(page.items[0].content.contains("超时"))
        assertEquals(MapleAccountMessages.bindingError("token_deleted"), page.items[1].content)
        assertEquals("UPSTREAM_TIMEOUT", page.items[2].content)
        assertEquals("token_deleted", page.items[3].content)
    }

    @Test
    fun legacyUsageArrayEstimatesWhetherAnotherPageExists() {
        val full = MapleAccountWire.usagePage(element("""[{"id":1},{"id":2}]"""), page = 1, pageSize = 2)
        assertTrue(full.hasMore)

        val partial = MapleAccountWire.usagePage(element("""[{"id":1}]"""), page = 3, pageSize = 2)
        assertEquals(5, partial.total)
        assertFalse(partial.hasMore)
    }

    @Test
    fun checkInStatusReadsMonthlyStatsInsteadOfHistoricalTotals() {
        val nested = MapleAccountWire.checkInStatus(
            element("""{"enabled":true,"stats":{"checked_in_today":true,"total_checkins":50,"total_quota":2500000,
                "checkin_count":3,"records":[{"quota_awarded":50000},{"quota_awarded":70000},{"quota_awarded":80000}]}}"""),
        )

        assertEquals(MapleCheckInStatus(checkedInToday = true, totalDays = 3, totalQuota = 200_000), nested)
    }

    @Test
    fun checkInStatusDoesNotCarryHistoricalTotalsIntoAnEmptyMonth() {
        val emptyMonth = MapleAccountWire.checkInStatus(
            element("""{"stats":{"checked_in_today":false,"total_checkins":50,"total_quota":2500000,
                "checkin_count":0,"records":[]}}"""),
        )

        assertEquals(MapleCheckInStatus(checkedInToday = false, totalDays = 0, totalQuota = 0), emptyMonth)
    }

    @Test
    fun checkInStatusKeepsLegacyFlatStats() {
        val totals = MapleAccountWire.checkInStatus(
            element("""{"checked_in_today":true,"total_checkins":12,"total_quota":600000}"""),
        )
        assertEquals(MapleCheckInStatus(checkedInToday = true, totalDays = 12, totalQuota = 600_000), totals)

        val flat = MapleAccountWire.checkInStatus(element("""{"checked_in_today":false,"checkin_count":3}"""))
        assertEquals(MapleCheckInStatus(checkedInToday = false, totalDays = 3, totalQuota = 0), flat)
    }

    @Test
    fun checkInRewardReadsAwardedQuota() {
        assertEquals(50_000L, MapleAccountWire.checkInReward(element("""{"quota_awarded":50000}""")))
        assertEquals(20_000L, MapleAccountWire.checkInReward(element("20000")))
    }

    @Test
    fun messageIgnoresBlankText() {
        assertNull(MapleAccountWire.message(obj("""{"success":false,"message":"  "}""")))
        assertEquals("余额不足", MapleAccountWire.message(obj("""{"success":false,"message":"余额不足"}""")))
        assertNull(MapleAccountWire.root("<html></html>"))
        assertFalse(MapleAccountWire.succeeded(obj("""{"message":"x"}""")))
    }

    @Test
    fun quotaFormatFollowsServiceCurrency() {
        assertEquals("$1.00", MapleQuotaFormat.format(500_000))
        assertEquals("$0.0020", MapleQuotaFormat.format(1_000))
        assertEquals("$0.00", MapleQuotaFormat.format(0))
        assertEquals("$1,234.50", MapleQuotaFormat.format(617_250_000))
        val tokens = MapleServiceStatus.Default.copy(displayInCurrency = false)
        assertEquals("1,234,567", MapleQuotaFormat.format(1_234_567, tokens))
        val cny = MapleServiceStatus.Default.copy(currencySymbol = "¥", exchangeRate = 7.0)
        assertEquals("¥7.00", MapleQuotaFormat.format(500_000, cny))
    }

    @Test
    fun defaultGroupPrefersAutoOnlyWhenTheServiceDoesAndTheAccountHasIt() {
        val user = MapleAccountWire.user(obj(MapleAccountServerFixture.USER))
        val groups = MapleAccountWire.groups(element(MapleAccountServerFixture.GROUPS))
        val autoDefault = MapleServiceStatus.Default.copy(defaultUseAutoGroup = true)

        assertEquals("auto", MapleAccountController.chooseGroup(groups, user, autoDefault))
        assertEquals("default", MapleAccountController.chooseGroup(groups, user, MapleServiceStatus.Default))
        assertEquals(
            "default",
            MapleAccountController.chooseGroup(groups.filter { it.name != "auto" }, user, autoDefault),
        )
        assertEquals("vip", MapleAccountController.chooseGroup(listOf(MapleAccountGroup("vip", "", 1.0)), user, autoDefault))
        assertEquals("default", MapleAccountController.chooseGroup(emptyList(), user.copy(group = ""), autoDefault))
    }

    @Test
    fun maskedKeyNeverShowsTheMiddle() {
        assertEquals("sk-abcd****wxyz", MapleAccountController.mask("sk-abcdefghijklmnopqrstuvwxyz"))
        assertEquals("****", MapleAccountController.mask("sk-short"))
    }

    @Test
    fun accountCatalogAndDefaultSelectionExcludeTheReviewOnlyModel() {
        val models = MapleModelCatalog.fromNames(listOf("codex-auto-review", "gpt-6-codex", "codex-auto-review-preview"))
        assertEquals(listOf("gpt-6-codex", "codex-auto-review-preview"),
            MapleModelCatalog.prepare(models).map { it.modelId })
        assertEquals("gpt-6-codex", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun catalogKeepsChatAndImageModelsWithoutInferringMissingCapabilities() {
        val models = MapleModelCatalog.prepare(
            MapleModelCatalog.fromNames(listOf("claude-opus-5-5", "gpt-image-1", "text-embedding-3-large", "house-model", "Claude-Opus-5-5")),
        )

        assertEquals(listOf("claude-opus-5-5", "gpt-image-1", "house-model"), models.map { it.modelId })
        val claude = models.first()
        assertNull(claude.toolCall)
        assertNull(claude.contextWindow)
        assertNull(models[2].toolCall)
        assertEquals("claude-opus-5-5", MapleModelCatalog.pickDefault(models)!!.modelId)
        assertEquals(ProviderSourceTypes.ANTHROPIC, MapleModelCatalog.vendorOf("openrouter/claude-opus-5-5"))
        assertNull(MapleModelCatalog.vendorOf("house-model"))
    }

    @Test
    fun accountModelMetadataDistinguishesMissingCapabilitiesFromFalse() {
        val models = MapleModelCatalog.fromAppData(element("""[
            {"id":"claude-opus-5-5","display_name":"Claude","vendor":"Anthropic","pricing":{"dynamic":true}},
            {"id":"configured","context_window":32000,"vision":false,"tool_call":false,"reasoning":true,"input_modalities":["text"]}
        ]"""))
        val missing = models.first()
        assertEquals("Claude", missing.displayName)
        assertEquals("Anthropic", missing.ownedBy)
        assertNull(missing.contextWindow)
        assertNull(missing.attachment)
        assertNull(missing.toolCall)
        assertNull(missing.reasoning)
        assertTrue(missing.inputModalities.isEmpty())
        assertTrue(missing.outputModalities.isEmpty())
        val configured = models.last()
        assertEquals(32000, configured.contextWindow)
        assertEquals(false, configured.attachment)
        assertEquals(false, configured.toolCall)
        assertEquals(true, configured.reasoning)
        assertEquals(listOf("text"), configured.inputModalities)
    }

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun element(text: String): JsonElement = Json.parseToJsonElement(text)
}
