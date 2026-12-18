package io.github.mangi.eta.data.account

import io.github.mangi.eta.data.model.Model
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapleModelCatalogDefaultTest {
    @Test
    fun newerGptVersionWinsEvenWithASmallerContextAndLaterCatalogOrder() {
        val models = listOf(
            model("gpt-6.1", contextWindow = 1_000_000, sortOrder = 0),
            model("gpt-6.2-sol", contextWindow = 500_000, sortOrder = 1),
            model("gpt-6.3-astra", contextWindow = 128_000, sortOrder = 9),
        )

        assertEquals("gpt-6.3-astra", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun multiDigitVersionComponentsAreComparedNumerically() {
        val models = listOf(model("gpt-6.3-astra"), model("gpt-6.10-sol"))

        assertEquals("gpt-6.10-sol", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun majorVersionTakesPrecedenceOverMinorVersion() {
        val models = listOf(model("gpt-6.100-astra"), model("gpt-7.0-sol"))

        assertEquals("gpt-7.0-sol", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun patchVersionTakesPrecedenceOverTheSameMajorAndMinorVersion() {
        val models = listOf(model("gpt-6.3-astra"), model("gpt-6.3.1-sol"))

        assertEquals("gpt-6.3.1-sol", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun newerVersionsWithoutKnownToolSupportKeepTheOlderToolCapableDefault() {
        for (toolCall in listOf(false, null)) {
            val models = listOf(
                model("gpt-6.2-sol", toolCall = true, contextWindow = 128_000),
                model("gpt-6.3-astra", toolCall = toolCall, contextWindow = 1_000_000),
            )

            assertEquals("gpt-6.2-sol", MapleModelCatalog.pickDefault(models)?.modelId)
        }
    }

    @Test
    fun unknownToolCapabilitiesStillPreferTheNewerGptVersion() {
        val models = listOf(
            model("gpt-6.2-sol", toolCall = null, contextWindow = 1_000_000),
            model("gpt-6.3-astra", toolCall = null, contextWindow = 128_000),
        )

        assertEquals("gpt-6.3-astra", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun aMixedCatalogKeepsItsExistingNonGptDefaultPreference() {
        val models = listOf(
            model("gpt-6.2-sol", contextWindow = 500_000),
            model("gpt-6.3-astra", contextWindow = 128_000),
            model("claude-opus-5-5", contextWindow = 1_000_000),
        )

        assertEquals("claude-opus-5-5", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun openAiAliasesDoNotBlockTheNewestNumericGptVersion() {
        for (modelId in listOf("codex-latest", "o4-mini", "chatgpt-latest", "gpt-latest")) {
            val models = listOf(
                model("gpt-6.2-sol", contextWindow = 500_000),
                model(modelId, contextWindow = 1_000_000),
                model("gpt-6.3-astra", contextWindow = 128_000),
            )

            assertEquals("gpt-6.3-astra", MapleModelCatalog.pickDefault(models)?.modelId)
        }
    }

    @Test
    fun aliasesAndMalformedVersionsKeepTheExistingOrderWithoutNumericGptCandidates() {
        for (modelId in listOf("codex-99", "o4-mini", "chatgpt-99", "gpt-latest", "gpt-6..3-astra", "gpt-999999999999999999999-astra")) {
            val models = listOf(
                model(modelId, contextWindow = 128_000),
                model("gpt-alias", contextWindow = 1_000_000),
            )

            assertEquals("gpt-alias", MapleModelCatalog.pickDefault(models)?.modelId)
        }
    }

    @Test
    fun aBareGptNameKeepsItsExistingUnknownFamilyPreference() {
        val models = listOf(
            model("gpt-6.3-astra", contextWindow = 128_000),
            model("gpt", contextWindow = 1_000_000),
        )

        assertEquals("gpt", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun trailingZeroVersionComponentsKeepTheExistingTieBreakRules() {
        val models = listOf(
            model("gpt-6.3-astra", contextWindow = 500_000),
            model("gpt-6.3.0-sol", contextWindow = 128_000),
        )

        assertEquals("gpt-6.3-astra", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun sameVersionRetainsKnownToolSupportPreference() {
        val models = listOf(
            model("gpt-6.3-astra", toolCall = null, contextWindow = 1_000_000),
            model("gpt-6.3-sol", toolCall = true, contextWindow = 128_000),
        )

        assertEquals("gpt-6.3-sol", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun sameVersionRetainsEffectiveContextWindowPreference() {
        val models = listOf(
            model("gpt-6.3-astra", contextWindow = 1_000_000, contextWindowOverride = 32_000),
            model("gpt-6.3-sol", contextWindow = 128_000),
        )

        assertEquals("gpt-6.3-sol", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun sameVersionAndCapabilitiesRetainCatalogSortOrder() {
        val models = listOf(
            model("gpt-6.3-astra", sortOrder = 5),
            model("gpt-6.3-sol", sortOrder = 2),
        )

        assertEquals("gpt-6.3-sol", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun disabledNewerModelsFallBackToTheNextAvailableVersion() {
        val models = listOf(
            model("gpt-6.1"),
            model("gpt-6.3-astra", isEnabled = false),
            model("gpt-6.2-sol"),
        )

        assertEquals("gpt-6.2-sol", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun reviewOnlyModelsNeverBecomeTheDefault() {
        val review = model(" CoDeX-AuTo-ReViEw ", contextWindow = 2_000_000)

        assertNull(MapleModelCatalog.pickDefault(listOf(review)))
        assertEquals(
            "gpt-6.2-sol",
            MapleModelCatalog.pickDefault(listOf(review, model("gpt-6.2-sol")))?.modelId,
        )
    }

    @Test
    fun catalogsWithoutGptRetainToolContextAndSortPreferences() {
        val models = listOf(
            model("claude-opus-5-5", toolCall = null, contextWindow = 1_000_000),
            model("gemini-4-pro", contextWindow = 128_000, sortOrder = 0),
            model("deepseek-v4", contextWindow = 256_000, sortOrder = 3),
            model("qwen4", contextWindow = 256_000, sortOrder = 1),
        )

        assertEquals("qwen4", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun gptVersionsSupportRoutePrefixesAndCaseInsensitiveNames() {
        val models = listOf(
            model("openai/gpt-6.3-astra"),
            model(" Vendor/GPT-6.10-sol "),
        )

        assertEquals(" Vendor/GPT-6.10-sol ", MapleModelCatalog.pickDefault(models)?.modelId)
    }

    @Test
    fun noAvailableModelsReturnsNull() {
        assertNull(MapleModelCatalog.pickDefault(emptyList()))
        assertNull(MapleModelCatalog.pickDefault(listOf(model("gpt-6.3-astra", isEnabled = false))))
    }

    @Test
    fun chatModelsRemainTheAutomaticDefaultEvenWhenImageModelsSortFirst() {
        val image = model("gpt-image-2.6", contextWindow = 2_000_000, sortOrder = -1)
        val chat = model("gpt-6.3-astra", toolCall = false, contextWindow = 128_000, sortOrder = 5)

        assertEquals(chat, MapleModelCatalog.pickDefault(listOf(image, chat)))
    }

    @Test
    fun imageOnlyGroupsChooseAnAvailableImageWithoutAddingAChatPreset() {
        val disabled = model("gpt-image-2.6", isEnabled = false)
        val available = model("gpt-image-2.5-flare", sortOrder = 1)

        assertEquals(available, MapleModelCatalog.pickDefault(listOf(disabled, available)))
        assertNull(MapleModelCatalog.pickDefault(listOf(disabled)))
    }

    private fun model(
        modelId: String,
        isEnabled: Boolean = true,
        toolCall: Boolean? = true,
        contextWindow: Int? = 128_000,
        contextWindowOverride: Int? = null,
        sortOrder: Int = 0,
    ) = Model(
        id = modelId,
        modelId = modelId,
        displayName = modelId,
        isEnabled = isEnabled,
        toolCall = toolCall,
        contextWindow = contextWindow,
        contextWindowOverride = contextWindowOverride,
        sortOrder = sortOrder,
    )
}
