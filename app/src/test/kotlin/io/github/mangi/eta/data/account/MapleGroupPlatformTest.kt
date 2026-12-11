package io.github.mangi.eta.data.account

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapleGroupPlatformTest {
    @Test
    fun explicitPlatformSurvivesWireAndStoredSessionRoundTrip() {
        val group = MapleAccountWire.groups(Json.parseToJsonElement(
            """{"AWS":{"label":"AWS channel","platform":"other","desc":"Mixed models","ratio":0.2}}""",
        )).single()
        val stored = MapleStoredSession.StoredGroup.of(group)
        val encoded = Json.encodeToJsonElement(MapleStoredSession.StoredGroup.serializer(), stored).jsonObject
        assertEquals(JsonPrimitive("other"), encoded["platform"])
        assertEquals(group, Json.decodeFromJsonElement(MapleStoredSession.StoredGroup.serializer(), encoded).toModel())
        assertEquals("AWS", group.name)
        assertEquals("AWS channel", group.displayName)
        assertEquals(0.2, group.ratio, 0.0)
    }

    @Test
    fun oldSavedGroupWithoutPlatformStillLoads() {
        val old = Json.decodeFromString(MapleStoredSession.StoredGroup.serializer(), """{"name":"AWS","ratio":0.2}""")
        assertEquals(MapleAccountGroup("AWS", "", 0.2), old.toModel())
        val encoded = Json.encodeToJsonElement(MapleStoredSession.StoredGroup.serializer(), old).jsonObject
        assertNull(encoded["platform"])
    }
}
