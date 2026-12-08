package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.model.AnthropicProviderSetting
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.provider.BuiltinProviders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderConfigTransferTest {
    private val local = OpenAiCompatibleProviderSetting(
        id = "local-1",
        name = "My Service",
        baseUrl = "https://api.example.com/v1/",
        apiKey = "sk-local",
        models = listOf(Model(id = "m1", modelId = "gpt-a", displayName = "A")),
    )

    @Test
    fun exportDropsKeysUnlessIncludedAndNeverExportsMaple() {
        val maple = OpenAiCompatibleProviderSetting(id = BuiltinProviders.MAPLE_AI_ID, name = "x", baseUrl = "https://x", apiKey = "sk-maple")
        val withoutKeys = ProviderConfigTransfer.export(listOf(local, maple), { listOf("sk-backup") }, includeKeys = false)
        assertFalse(withoutKeys.contains("sk-local"))
        assertFalse(withoutKeys.contains("sk-backup"))
        assertFalse(withoutKeys.contains("sk-maple"))
        val parsed = ProviderConfigTransfer.parse(withoutKeys).getOrThrow()
        assertEquals(1, parsed.providers.size)
        assertEquals("", parsed.providers.single().provider.apiKey)

        val withKeys = ProviderConfigTransfer.export(listOf(local, maple), { listOf("sk-backup") }, includeKeys = true)
        val parsedWithKeys = ProviderConfigTransfer.parse(withKeys).getOrThrow()
        assertEquals("sk-local", parsedWithKeys.providers.single().provider.apiKey)
        assertEquals(listOf("sk-backup"), parsedWithKeys.providers.single().backupKeys)
        assertFalse(withKeys.contains("sk-maple"))
    }

    @Test
    fun parseRejectsOtherFormats() {
        assertTrue(ProviderConfigTransfer.parse("""{"format":"other","providers":[]}""").isFailure)
        assertTrue(ProviderConfigTransfer.parse("not json").isFailure)
    }

    @Test
    fun planDetectsAddMergeAndDuplicates() {
        val sameNoChange = local.copy(id = "remote-1", baseUrl = "https://API.example.com/v1", apiKey = "")
        val sameWithNewModel = local.copy(
            id = "remote-2",
            models = local.models + Model(id = "m9", modelId = "gpt-b", displayName = "B"),
        )
        val different = AnthropicProviderSetting(id = "remote-3", name = "Other", baseUrl = "https://other.example.com")
        val file = ProviderTransferFile(
            providers = listOf(
                ProviderTransferEntry(sameNoChange),
                ProviderTransferEntry(different),
            ),
        )
        val plan = ProviderConfigTransfer.plan(listOf(local), file)
        assertEquals(ProviderImportAction.SkipDuplicate("local-1"), plan[0].action)
        assertEquals(ProviderImportAction.Add, plan[1].action)

        val mergePlan = ProviderConfigTransfer.plan(listOf(local), ProviderTransferFile(providers = listOf(ProviderTransferEntry(sameWithNewModel))))
        assertEquals(ProviderImportAction.Merge("local-1", newModels = 1, fillsApiKey = false, newBackupKeys = 0), mergePlan.single().action)

        val keyless = local.copy(apiKey = "")
        val keyPlan = ProviderConfigTransfer.plan(
            listOf(keyless),
            ProviderTransferFile(providers = listOf(ProviderTransferEntry(local.copy(id = "r"), backupKeys = listOf("sk-2")))),
        )
        assertEquals(ProviderImportAction.Merge("local-1", newModels = 0, fillsApiKey = true, newBackupKeys = 1), keyPlan.single().action)
    }

    @Test
    fun mapleEntriesAreSkipped() {
        val maple = OpenAiCompatibleProviderSetting(id = BuiltinProviders.MAPLE_AI_ID, name = "x", baseUrl = "https://x")
        val plan = ProviderConfigTransfer.plan(emptyList(), ProviderTransferFile(providers = listOf(ProviderTransferEntry(maple))))
        assertEquals(ProviderImportAction.SkipManaged, plan.single().action)
    }

    @Test
    fun matchingNameAndAddressDoNotMergeIntoManagedMaple() {
        val managed = local.copy(id = BuiltinProviders.MAPLE_AI_ID, apiKey = "")
        val imported = local.copy(id = "imported")
        val plan = ProviderConfigTransfer.plan(
            listOf(managed),
            ProviderTransferFile(providers = listOf(ProviderTransferEntry(imported))),
        )

        assertEquals(ProviderImportAction.Add, plan.single().action)
    }

    @Test
    fun identityKeepsPathCaseWhileIgnoringSchemeAndHostCase() {
        assertTrue(ProviderConfigTransfer.sameIdentity(local, local.copy(baseUrl = "HTTPS://API.EXAMPLE.COM/v1")))
        assertFalse(ProviderConfigTransfer.sameIdentity(local, local.copy(baseUrl = "https://api.example.com/V1")))
    }
}
