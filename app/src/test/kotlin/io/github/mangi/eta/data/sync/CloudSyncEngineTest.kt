package io.github.mangi.eta.data.sync

import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.share.MapleAppResult
import java.nio.file.Files
import java.util.Base64
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CloudSyncEngineTest {
    private val key = SyncCrypto.SyncKey(ByteArray(32) { 7 })
    private val identity = MapleSessionIdentity(7, 1)

    @Test
    fun syncNowIncludesConversationsAndSettings() {
        assertTrue(CloudSyncRepository.syncedKinds.containsAll(listOf(SyncKinds.CONVERSATION, SyncKinds.SETTINGS)))
    }

    @Test
    fun elevenUnchangedRecordsAreNotElevenDownloads() = runBlocking {
        val records = (1..11).map { SyncRecord("memory", "test-$it", 50, payload = "same-$it") }
        val fixture = Fixture(FakeSource(records.associate { it.id to it.payload }.toMutableMap()))
        fixture.api.reply = {
            success(syncWireJson.encodeToJsonElement(SyncItemPage.serializer(), SyncItemPage(records.map { item(it) })))
        }

        assertEquals(0, fixture.run().pulled)
        assertEquals(0, fixture.run().pulled)
        assertEquals(11, fixture.store.value.items.size)
    }

    @Test
    fun firstSyncRestoresRemoteInsteadOfUploadingAnEmptyLocalMemory() = runBlocking {
        val fixture = Fixture(FakeSource(mutableMapOf("global" to "")))
        val remote = record("cloud memory", 100)
        fixture.api.reply = { request ->
            assertEquals("GET", request.method)
            success(page(remote))
        }

        val summary = fixture.run()

        assertEquals("cloud memory", fixture.source.items["global"])
        assertEquals(CloudSyncSummary(0, 1, 0), summary)
        assertEquals(remote.hash, fixture.store.value.items["memory/global"]?.hash)
    }

    @Test
    fun a409ThatAcceptsRemoteRecordsTheAcceptedBaseline() = runBlocking {
        val fixture = Fixture(FakeSource(mutableMapOf("global" to "local change")))
        fixture.store.value = baseline(record("old", 50))
        val remote = record("other device", NOW + 1)
        fixture.api.reply = { request ->
            if (request.method == "GET") success(emptyPage()) else MapleAppResult.Failure(
                409, "conflict", syncWireJson.encodeToJsonElement(RemoteSyncItem.serializer(), item(remote, 2)),
            )
        }

        val first = fixture.run()
        val writes = fixture.api.requests.count { it.method == "PUT" }
        fixture.api.reply = { success(emptyPage()) }
        fixture.run()

        assertEquals("other device", fixture.source.items["global"])
        assertEquals(remote.hash, fixture.store.value.items["memory/global"]?.hash)
        assertEquals(remote.updatedAt, fixture.store.value.items["memory/global"]?.updatedAt)
        assertEquals(writes, fixture.api.requests.count { it.method == "PUT" })
        assertEquals(CloudSyncSummary(0, 1, 1), first)
    }

    @Test
    fun applyingARemoteTombstoneDoesNotUploadItAgainOnTheNextSync() = runBlocking {
        val fixture = Fixture(FakeSource(mutableMapOf("global" to "memory")))
        fixture.store.value = baseline(record("memory", 50))
        val tombstone = item(record("", 200, deleted = true), rev = 2)
        fixture.api.reply = { success(syncWireJson.encodeToJsonElement(SyncItemPage.serializer(), SyncItemPage(listOf(tombstone)))) }

        fixture.run()
        fixture.api.reply = { success(emptyPage()) }
        fixture.run()

        assertFalse(fixture.source.items.containsKey("global"))
        assertEquals(0, fixture.api.requests.count { it.method == "PUT" })
    }

    @Test
    fun aNormalizedRemotePayloadIsNotMistakenForANewLocalEdit() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.source.normalize = { "$it (local fields)" }
        fixture.api.reply = { success(page(record("remote", 100))) }

        fixture.run()
        fixture.api.reply = { success(emptyPage()) }
        fixture.run()

        assertEquals("remote (local fields)", fixture.source.items["global"])
        assertEquals(SyncHash.of("remote (local fields)"), fixture.store.value.items["memory/global"]?.hash)
        assertEquals(0, fixture.api.requests.count { it.method == "PUT" })
    }

    @Test
    fun themeIdentityMigrationDoesNotOverwriteANewerRemoteAppearance() = runBlocking {
        val previous = SyncRecord(SyncKinds.SETTINGS, "appearance", 50, payload = themePayload(null))
        val remote = previous.copy(updatedAt = 100, payload = themePayload("other-theme"))
        val source = FakeSource(mutableMapOf(previous.id to themePayload("leaf")), SyncKinds.SETTINGS)
        val fixture = Fixture(source)
        fixture.store.value = SyncLocalState(items = mapOf("settings/appearance" to SyncedSyncItem(1, previous.hash, 50)))
        fixture.api.reply = { request ->
            assertEquals("GET", request.method)
            success(syncWireJson.encodeToJsonElement(SyncItemPage.serializer(), SyncItemPage(listOf(item(remote, rev = 2)))))
        }

        assertEquals(1, fixture.run().pulled)

        assertEquals(remote.payload, source.items[previous.id])
        assertEquals(100L, fixture.store.value.items.getValue("settings/appearance").updatedAt)
        assertEquals(0, fixture.api.requests.count { it.method == "PUT" })
    }

    @Test
    fun themeIdentityMigrationUploadsWithoutChangingTheEditTime() = runBlocking {
        val previous = SyncRecord(SyncKinds.SETTINGS, "appearance", 50, payload = themePayload(null))
        val migrated = themePayload("leaf")
        val fixture = Fixture(FakeSource(mutableMapOf(previous.id to migrated), SyncKinds.SETTINGS))
        fixture.store.value = SyncLocalState(items = mapOf("settings/appearance" to SyncedSyncItem(1, previous.hash, 50)))
        fixture.api.reply = { request ->
            if (request.method == "GET") success(emptyPage()) else {
                val body = syncWireJson.parseToJsonElement(request.body!!).jsonObject
                val uploaded = SyncRecordCodec.decode(key, RemoteSyncItem(
                    SyncKinds.SETTINGS, "appearance", blob = body.getValue("blob").jsonPrimitive.content,
                ))
                assertEquals(migrated, uploaded.payload)
                assertEquals(50L, uploaded.updatedAt)
                success(buildJsonObject { put("rev", 2) })
            }
        }

        assertEquals(1, fixture.run().pushed)
        assertEquals(50L, fixture.store.value.items.getValue("settings/appearance").updatedAt)
    }

    @Test
    fun themeIdentityMigrationRequiresEveryOtherFieldToMatchTheBaseline() {
        val previous = SyncHash.of(themePayload(null))
        val migrated = themePayload("leaf")
        assertTrue(isThemeIdentityMigration(migrated, previous))
        assertFalse(isThemeIdentityMigration(themePayload("leaf", color = "new color"), previous))
        assertFalse(isThemeIdentityMigration(migrated.replace("old-key", "new-key"), previous))
        assertFalse(isThemeIdentityMigration(migrated.replace("finasu", "another-source"), previous))
        assertFalse(isThemeIdentityMigration(migrated.replace("\"wallpaper\"", "\"colors\""), previous))
        assertFalse(isThemeIdentityMigration(migrated.replace("\"blur\":0", "\"blur\":5"), previous))
        val withoutId = JsonObject(syncWireJson.parseToJsonElement(themePayload(null)).jsonObject.let { root ->
            root + ("theme" to JsonObject(root.getValue("theme").jsonObject - "entryId"))
        }).toString()
        assertTrue(isThemeIdentityMigration(migrated, SyncHash.of(withoutId)))
    }

    @Test
    fun failedThemeRestoreKeepsTheSettingsCursorAndBaselineUntilRetrySucceeds() = runBlocking {
        val previous = SyncRecord(SyncKinds.SETTINGS, "appearance", 50, payload = "old theme")
        val remote = previous.copy(updatedAt = 100, payload = "restored theme")
        val source = FakeSource(mutableMapOf(previous.id to previous.payload), SyncKinds.SETTINGS)
        val fixture = Fixture(source)
        val original = SyncLocalState(
            items = mapOf("settings/appearance" to SyncedSyncItem(1, previous.hash, previous.updatedAt)),
            cursors = mapOf(SyncKinds.SETTINGS to "old cursor"),
        )
        fixture.store.value = original
        var failRestore = true
        var attempts = 0
        source.beforeApply = {
            attempts++
            check(!failRestore) { "Theme restore failed" }
        }
        fixture.api.reply = { request ->
            assertEquals("GET", request.method)
            success(syncWireJson.encodeToJsonElement(
                SyncItemPage.serializer(), SyncItemPage(listOf(item(remote, rev = 2)), "restored cursor"),
            ))
        }

        expectFailure<IllegalStateException> { fixture.run() }

        assertEquals(original, fixture.store.value)
        assertEquals(0, fixture.store.saves)
        assertEquals(previous.payload, source.items[previous.id])

        failRestore = false
        assertEquals(1, fixture.run().pulled)
        assertEquals(remote.payload, source.items[previous.id])
        assertEquals("restored cursor", fixture.store.value.cursors[SyncKinds.SETTINGS])
        assertEquals(2L, fixture.store.value.items.getValue("settings/appearance").rev)
        assertEquals(remote.hash, fixture.store.value.items.getValue("settings/appearance").hash)
        assertTrue(fixture.api.requests.take(2).all { "since=old+cursor" in it.path })

        assertEquals(0, fixture.run().pulled)
        assertEquals(2, attempts)
        assertTrue("since=restored+cursor" in fixture.api.requests.last().path)
        assertEquals(0, fixture.api.requests.count { it.method == "PUT" })
    }

    @Test
    fun expiredCursorRestartsTheReadWithoutDiscardingTheLocalBaseline() = runBlocking {
        val fixture = Fixture(FakeSource(mutableMapOf("global" to "local change")))
        fixture.store.value = baseline(record("old", 50)).copy(cursors = mapOf("memory" to "old cursor"))
        fixture.api.reply = { request ->
            when {
                "since=" in request.path -> MapleAppResult.Failure(409, "expired", code = "sync_cursor_expired")
                request.method == "GET" -> success(page(record("old", 50), cursor = "fresh"))
                else -> success(buildJsonObject { put("rev", 2) })
            }
        }

        fixture.run()

        assertTrue(fixture.api.requests[0].path.contains("since=old+cursor"))
        assertFalse(fixture.api.requests[0].path.contains("cursor="))
        assertFalse(fixture.api.requests[1].path.contains("since="))
        assertEquals("local change", fixture.source.items["global"])
        assertEquals("fresh", fixture.store.value.cursors["memory"])
        assertEquals(1, fixture.api.requests.count { it.method == "PUT" })
    }

    @Test
    fun anExpiredCursorIsRetriedOnlyOnce() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.store.value = SyncLocalState(cursors = mapOf("memory" to "old"))
        fixture.api.reply = { MapleAppResult.Failure(409, "expired", code = "sync_cursor_expired") }

        expectFailure<IllegalStateException> { fixture.run() }

        assertEquals(2, fixture.api.requests.size)
        assertFalse(fixture.store.value.cursors.containsKey("memory"))
    }

    @Test
    fun deletedItemsUseAnEmptyBlobString() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.store.value = baseline(record("removed", 50))
        fixture.api.reply = { request ->
            if (request.method == "GET") success(emptyPage()) else success(buildJsonObject { put("rev", 2) })
        }

        fixture.run()

        val body = syncWireJson.parseToJsonElement(fixture.api.requests.single { it.method == "PUT" }.body!!).jsonObject
        assertEquals(JsonPrimitive(""), body["blob"])
        assertEquals(JsonPrimitive(true), body["deleted"])
    }

    @Test
    fun aCiphertextUnderFourMiBIsAcceptedEvenWhenBase64IsLonger() {
        val original = record(Base64.getEncoder().encodeToString(Random(7).nextBytes(3_200_000)), 50)

        val blob = SyncRecordCodec.encode(key, original)

        assertTrue(blob.length > SyncRecordCodec.MAX_BLOB_BYTES)
        assertEquals(original, SyncRecordCodec.decode(key, item(original, blob = blob)))
    }

    @Test
    fun aCiphertextOverFourMiBIsRejected() = runBlocking {
        expectFailure<IllegalStateException> {
            SyncRecordCodec.encode(key, record(Base64.getEncoder().encodeToString(Random(7).nextBytes(4_500_000)), 50))
        }
    }

    @Test
    fun compressibleRecordsBeyondTheCiphertextLimitRoundTrip() {
        val original = record("模型设置与记忆\n".repeat(300_000), 50)
        val blob = SyncRecordCodec.encode(key, original)
        assertTrue(blob.length < 100_000)
        assertEquals(original, SyncRecordCodec.decode(key, item(original, blob = blob)))
    }

    @Test
    fun oldUncompressedCiphertextStillRestoresTheExactRecord() {
        val legacyJson = """{"updatedAt":50,"deleted":false,"payload":"legacy memory"}"""
        val oldBlob = SyncCrypto.encrypt(key, legacyJson.toByteArray(), "memory/global")
        assertEquals(record("legacy memory", 50), SyncRecordCodec.decode(key, item(record("ignored", 50), blob = oldBlob)))
    }

    @Test
    fun subsequentPagesSendTheReturnedSinceCursor() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.api.reply = { request ->
            if ("since=" in request.path) {
                assertTrue(request.path.contains("since=next+page"))
                success(emptyPage())
            } else {
                success(buildJsonObject {
                    put("items", kotlinx.serialization.json.JsonArray(emptyList()))
                    put("cursor", "next page")
                    put("has_more", true)
                })
            }
        }
        fixture.run()
        assertEquals(2, fixture.api.requests.size)
    }

    @Test
    fun fullCloudQuotaStopsANewItemBeforeUpload() = runBlocking {
        val fixture = Fixture(FakeSource(mutableMapOf("global" to "new memory")), SyncQuota(SyncServerState(true, 100L * 1024 * 1024, SYNC_STORAGE_LIMIT_BYTES)))
        fixture.api.reply = { success(emptyPage()) }
        expectFailure<IllegalStateException> { fixture.run() }
        assertEquals(0, fixture.api.requests.count { it.method == "PUT" })
    }

    @Test
    fun compressedCiphertextRatherThanPlaintextConsumesQuota() = runBlocking {
        val content = "repeatable memory\n".repeat(300_000)
        val quota = SyncQuota(SyncServerState(true, SYNC_STORAGE_LIMIT_BYTES, SYNC_STORAGE_LIMIT_BYTES - 32 * 1024))
        val fixture = Fixture(FakeSource(mutableMapOf("global" to content)), quota)
        fixture.api.reply = { request ->
            if (request.method == "GET") success(emptyPage()) else success(buildJsonObject { put("rev", 1) })
        }
        fixture.run()
        assertEquals(1, fixture.api.requests.count { it.method == "PUT" })
        assertTrue(quota.usedBytes <= SYNC_STORAGE_LIMIT_BYTES)
        assertTrue(fixture.store.value.items.getValue("memory/global").size in 1L..(32L * 1024))
    }

    @Test
    fun oldBaselinesRefreshItemSizesBeforeEnforcingQuota() = runBlocking {
        val old = record("old cloud memory", 50)
        val fixture = Fixture(FakeSource(mutableMapOf("global" to "new memory")), SyncQuota(SyncServerState(true, SYNC_STORAGE_LIMIT_BYTES)))
        fixture.store.value = baseline(old).copy(cursors = mapOf("memory" to "old cursor"))
        fixture.api.reply = { request ->
            if (request.method == "GET") {
                assertFalse(request.path.contains("since="))
                success(page(old))
            } else success(buildJsonObject { put("rev", 2) })
        }
        fixture.run()
        assertTrue(fixture.store.value.items.getValue("memory/global").size > 0)
        assertEquals(1, fixture.api.requests.count { it.method == "PUT" })
    }

    @Test
    fun changingAccountWhileARequestIsInFlightPreventsLocalWrites() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.api.reply = {
            fixture.currentIdentity = MapleSessionIdentity(8, 2)
            success(page(record("other account", 100)))
        }

        expectFailure<CancellationException> { fixture.run() }

        assertTrue(fixture.source.items.isEmpty())
        assertEquals(0, fixture.store.saves)
    }

    @Test
    fun signingInAgainToTheSameAccountAlsoInvalidatesTheOperation() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.api.reply = {
            fixture.currentIdentity = identity.copy(generation = 2)
            success(page(record("previous session", 100)))
        }

        expectFailure<CancellationException> { fixture.run() }

        assertTrue(fixture.source.items.isEmpty())
        assertEquals(0, fixture.store.saves)
    }

    @Test
    fun sessionIsCheckedAfterReadingLocalDataAndBeforeApplyingRemote() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.source.beforeSnapshot = { fixture.currentIdentity = null }
        fixture.api.reply = { success(page(record("remote", 100))) }

        expectFailure<CancellationException> { fixture.run() }

        assertTrue(fixture.source.items.isEmpty())
        assertEquals(0, fixture.store.saves)
    }

    @Test
    fun aPageThatDoesNotAdvanceItsCursorFailsInsteadOfLooping() = runBlocking {
        val fixture = Fixture(FakeSource())
        fixture.store.value = SyncLocalState(cursors = mapOf("memory" to "stuck"))
        fixture.api.reply = { success(emptyPage().let { JsonObject(it + ("has_more" to JsonPrimitive(true)) + ("cursor" to JsonPrimitive("stuck"))) }) }

        expectFailure<IllegalStateException> { fixture.run() }

        assertEquals(1, fixture.api.requests.size)
    }

    @Test
    fun syncBaselinesAreStoredInSeparateAccountFiles() {
        val directory = Files.createTempDirectory("maple-sync-test").toFile()
        try {
            val store = FileSyncStateStore(directory)
            val accountA = baseline(record("a", 10))
            val accountB = baseline(record("b", 20))
            store.save(7, accountA)
            store.save(8, accountB)

            assertEquals(accountA, store.load(7))
            assertEquals(accountB, store.load(8))
            assertEquals(SyncLocalState(), store.load(9))
            assertFalse(directory.resolve("cloud_sync_state.json").exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    private inner class Fixture(val source: FakeSource, quota: SyncQuota? = null) {
        var currentIdentity: MapleSessionIdentity? = identity
        val api = FakeApi()
        val store = MemoryStore()
        private val engine = CloudSyncEngine(listOf(source), api, store, { currentIdentity }, { NOW }, quota = quota)
        suspend fun run() = engine.run(identity, key)
    }

    private class FakeSource(
        val items: MutableMap<String, String> = mutableMapOf(),
        override val kind: String = "memory",
    ) : SnapshotSyncSource {
        var beforeSnapshot: () -> Unit = {}
        var beforeApply: () -> Unit = {}
        var normalize: (String) -> String = { it }
        override fun isMetadataOnlyChange(id: String, payload: String, previousHash: String): Boolean =
            kind == SyncKinds.SETTINGS && id == "appearance" && isThemeIdentityMigration(payload, previousHash)
        override suspend fun snapshot(): Map<String, String> {
            beforeSnapshot()
            return items.toMap()
        }
        override suspend fun apply(id: String, payload: String) {
            beforeApply()
            items[id] = normalize(payload)
        }
        override suspend fun delete(id: String) { items.remove(id) }
    }

    private class MemoryStore : SyncStateStore {
        var value = SyncLocalState()
        var saves = 0
        override fun load(accountId: Long) = value
        override fun save(accountId: Long, state: SyncLocalState) { value = state; saves++ }
    }

    private data class Request(val method: String, val path: String, val body: String?)
    private class FakeApi : SyncApi {
        val requests = mutableListOf<Request>()
        var reply: (Request) -> MapleAppResult<JsonElement?> = { error("unexpected request: $it") }
        override suspend fun request(method: String, path: String, jsonBody: String?): MapleAppResult<JsonElement?> =
            Request(method, path, jsonBody).let { requests += it; reply(it) }
    }

    private fun record(payload: String, at: Long, deleted: Boolean = false) = SyncRecord("memory", "global", at, deleted, payload)
    private fun themePayload(entryId: String?, color: String = "original") = buildJsonObject {
        put("appearance", buildJsonObject { put("color", color) })
        put("theme", buildJsonObject {
            put("sourceId", "finasu")
            put("storeKey", "old-key")
            put("entryId", entryId?.let(::JsonPrimitive) ?: JsonNull)
            put("parts", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("wallpaper"))))
            put("adjustments", buildJsonObject { put("blur", 0) })
        })
        put("localOnly", false)
    }.toString()
    private fun item(record: SyncRecord, rev: Long = 1, blob: String = if (record.deleted) "" else SyncRecordCodec.encode(key, record)) =
        RemoteSyncItem(record.kind, record.id, rev, record.deleted, record.updatedAt / 1000, blob = blob)
    private fun page(record: SyncRecord, cursor: String = "next"): JsonElement =
        syncWireJson.encodeToJsonElement(SyncItemPage.serializer(), SyncItemPage(listOf(item(record)), cursor))
    private fun emptyPage(): JsonObject = buildJsonObject { put("items", kotlinx.serialization.json.JsonArray(emptyList())) }
    private fun baseline(record: SyncRecord) = SyncLocalState(items = mapOf("memory/global" to SyncedSyncItem(1, record.hash, record.updatedAt)))
    private fun success(data: JsonElement): MapleAppResult<JsonElement?> = MapleAppResult.Success(data)

    private suspend inline fun <reified T : Throwable> expectFailure(block: () -> Unit) {
        try {
            block()
            fail("expected ${T::class.java.simpleName}")
        } catch (failure: Throwable) {
            if (failure !is T) throw failure
        }
    }

    private companion object { const val NOW = 1_700_000_000_000L }
}
