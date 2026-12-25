package io.github.mangi.eta.agent.plugin

import java.io.IOException
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginMarketProvenanceTest {
    @Test
    fun customPackageSourceSurvivesPersistenceAndCrossSourceReplacementIsRejected() {
        val source = "https://custom.example/market/"
        val record = PluginRecord(PluginEntry("@test/plugin", "1.2.3", "Test"), UUID.randomUUID().toString(),
            true, false, JSONObject().put("token", "private"), marketSource = source)
        val restored = PluginRecord.decode(JSONObject(record.encode().toString()))
        assertEquals(source, restored.marketSource)
        restored.requireMarketSource(offer(source))
        assertThrows(IOException::class.java) { restored.requireMarketSource(offer("")) }
        assertThrows(IOException::class.java) { restored.requireMarketSource(offer("https://another.example/")) }
        assertEquals("private", restored.settings.getString("token"))
    }

    @Test
    fun legacyDefaultMarketAndLocalRecordsKeepTheirExistingMeaning() {
        val record = PluginRecord(PluginEntry("@test/plugin", "1.2.3", "Test"), UUID.randomUUID().toString(),
            true, false, JSONObject())
        val legacy = PluginRecord.decode(record.encode().apply { remove("marketSource") })
        assertEquals("", legacy.marketSource)
        legacy.requireMarketSource(offer(""))
        assertThrows(IOException::class.java) { legacy.requireMarketSource(offer("https://custom.example/")) }
        val local = PluginRecord.decode(record.copy(local = true).encode().apply { remove("marketSource") })
        assertEquals("", local.marketSource)
        local.requireMarketSource(null)
    }

    @Test
    fun mirrorsSharePackageProvenanceButDistinctCommunityCatalogsNeverSharePrivateSettings() {
        val record = PluginRecord(PluginEntry("@test/plugin", "1.2.3", "Test"), UUID.randomUUID().toString(),
            true, false, JSONObject(), marketSource = PluginMarketCatalog.bases.first())
        record.requireMarketSource(offer(""))
        record.requireMarketSource(offer(PluginMarketCatalog.bases.last()))
        assertEquals("", PluginRecord.decode(record.encode()).marketSource)
        val pro = PluginMarketCatalog.communitySources[0]
        val find = PluginMarketCatalog.communitySources[1]
        val community = record.copy(marketSource = pro.indexes.last())
        community.requireMarketSource(offer(pro.source))
        assertThrows(IOException::class.java) { community.requireMarketSource(offer(find.source)) }
        assertThrows(IOException::class.java) { community.requireMarketSource(offer("")) }
    }

    private fun offer(source: String) = PluginOffer("@test/plugin", "1.2.3", "Test", "", "", "", "", marketSource = source)
}
