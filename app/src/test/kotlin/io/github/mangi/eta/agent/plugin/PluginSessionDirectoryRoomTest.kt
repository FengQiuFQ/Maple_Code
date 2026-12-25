package io.github.mangi.eta.agent.plugin

import android.content.Context
import androidx.room.Room
import io.github.mangi.eta.data.db.ConversationDao
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.ConversationMessageEntity
import io.github.mangi.eta.data.db.EtaDatabase
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PluginSessionDirectoryRoomTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun storedIdsUseCreationOrderAndIgnoreTitlesBodiesPinsAndUpdates() = runBlocking(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication() as Context
        // Robolectric already isolates each test. Leave space for SQLite's journal path on Windows.
        val name = "order.db"
        val queries = CopyOnWriteArrayList<String>()
        val database = open(context, name, queries)
        try {
            val dao = database.conversationDao()
            dao.insertConversations(listOf(
                conversation("fixture-z", 30, 900, "A title", true),
                conversation("fixture-old", 10, 9_000, "Newest update", true),
                conversation("fixture-a", 30, 1, "Z title", false),
                conversation("fixture-middle", 20, 100, "Middle", false),
            ))
            dao.insertMessages(listOf(ConversationMessageEntity(
                id = "fixture-message", conversationId = "fixture-old", sortIndex = 0,
                type = "user", content = "synthetic-body-marker".repeat(4_000),
            )))
            val expected = listOf("fixture-a", "fixture-z", "fixture-middle", "fixture-old")
            assertDirectory(dao, queries, 100, 4, expected)
            assertDirectory(dao, queries, 2, 4, expected.take(2))
            assertDirectory(dao, queries, 0, 4, emptyList())

            dao.updateConversationTitle("fixture-a", "Renamed synthetic title", 90_000, true)
            dao.updateConversationTitle("fixture-old", "Another synthetic title", 100_000, false)
            assertTrue(dao.updateMessageContent("fixture-old", "fixture-message", "replacement-body-marker"))
            assertDirectory(dao, queries, 100, 4, expected)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun storedIdsSurviveReopeningAndRefreshAfterDeletion() = runBlocking(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication() as Context
        val name = "reopen.db"
        val queries = CopyOnWriteArrayList<String>()
        var database = open(context, name, queries)
        try {
            database.conversationDao().insertConversations(listOf(
                conversation("fixture-first", 30, 1, "First", false),
                conversation("fixture-second", 20, 500, "Second", true),
                conversation("fixture-third", 10, 900, "Third", false),
            ))
            assertDirectory(database.conversationDao(), queries, 2, 3, listOf("fixture-first", "fixture-second"))
            database.close()
            database = open(context, name, queries)
            database.openHelper.readableDatabase
            val dao = database.conversationDao()
            assertDirectory(dao, queries, 2, 3, listOf("fixture-first", "fixture-second"))
            dao.deleteConversation("fixture-first")
            assertDirectory(dao, queries, 100, 2, listOf("fixture-second", "fixture-third"))
            dao.deleteConversations()
            assertDirectory(dao, queries, 100, 0, emptyList())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun emptyDatabaseReturnsNoIdsAndZeroTotal() = runBlocking(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication() as Context
        val name = "empty.db"
        val queries = CopyOnWriteArrayList<String>()
        val database = open(context, name, queries)
        try {
            database.openHelper.readableDatabase
            assertDirectory(database.conversationDao(), queries, 20, 0, emptyList())
            assertDirectory(database.conversationDao(), queries, 0, 0, emptyList())
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun originalListsReopenedRoomIdsOverStdio() = runBlocking(Dispatchers.IO) {
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val archive = File(root, "work/dsh-go-audit-233/packages/dshgo-session-admin-0.2.1.tgz")
        assumeTrue(archive.isFile)
        val pkg = temp.newFolder("package").canonicalFile
        // Robolectric loads a different commons-compress ABI. Use the common tar accessor for
        // these five pinned fixture files; PluginSessionDirectoryTest exercises the app extractor.
        assertEquals("sha512-zr3OQDyfZfU+TWcXefKngHNlAkLvZ2Oht28+zR45aJOx/O320z5Zw4X4EVTta2qwtZoCDNYdd+JZ3FibUCI6Fg==",
            "sha512-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(archive.readBytes())))
        val files = mutableSetOf("package/lib/plugin.js", "package/cordis.patch.yml", "package/package.json",
            "package/README.md", "package/LICENSE")
        TarArchiveInputStream(GZIPInputStream(archive.inputStream())).use { tar ->
            while (files.isNotEmpty()) {
                @Suppress("DEPRECATION")
                val file = requireNotNull(tar.nextTarEntry)
                check(file.isFile && files.remove(file.name))
                val target = File(pkg, file.name.removePrefix("package/"))
                target.parentFile!!.mkdirs()
                target.writeBytes(tar.readBytes())
            }
        }
        val manifest = JSONObject(File(pkg, "package.json").readText())
        assertTrue(matchesSessionPackage(pkg, manifest))
        val host = File(root, "app/src/main/assets/plugin_host")
        val preload = File(root, "tools/tests/plugin_business.offline.mjs")
        val workspace = temp.newFolder("workspaces-package").canonicalFile
        val context = RuntimeEnvironment.getApplication() as Context
        val name = "wire.db"
        val queries = CopyOnWriteArrayList<String>()
        val initial = open(context, name, queries)
        try {
            initial.conversationDao().insertConversations(listOf(
                conversation("conv-first", 20, 1, "Private title", false),
                conversation("assistant-old", 10, 9_000, "Other title", true),
            ))
        } finally {
            initial.close()
        }
        val launch = ProcessBuilder(
            "node", "--permission", "--allow-fs-read=$host", "--allow-fs-read=$pkg", "--allow-fs-write=$pkg",
            "--allow-fs-read=$workspace", "--allow-fs-write=$workspace", "--allow-fs-read=$preload",
            "--import", preload.toURI().toString(), File(host, "host.mjs").path, pkg.path, workspace.path,
        ).directory(pkg).redirectError(ProcessBuilder.Redirect.INHERIT)
        launch.environment().apply {
            keys.retainAll { it.equals("SystemRoot", true) || it.equals("WINDIR", true) }
            put("HOME", pkg.path)
            put("USERPROFILE", pkg.path)
            put("TMP", pkg.path)
            put("TEMP", pkg.path)
        }
        val process = launch.start()
        try {
            PluginProcessConnection(process.inputStream, process.outputStream).use { channel ->
                channel.start()
                val init = channel.request("init", JSONObject().put("locale", "zh-Hans"), 10_000)
                val entry = PluginEntry("dshgo-session-admin", "0.2.1", "Directory", installedFrom = "",
                    generation = 1, enabled = true, sessionDirectoryEnabled = true, tools = init.getJSONArray("tools").objects())
                val installed = MutableStateFlow(listOf(entry))
                val database = open(context, name, queries)
                try {
                    val dao = database.conversationDao()
                    suspend fun listed(): String {
                        val params = JSONObject("""{"name":"session_list","arguments":{"limit":1}}""")
                        return runPluginSessionDirectory(entry, params, installed, dao::storedConversationIds) {
                            channel.request("tool", params, 10_000)
                        }.getString("text")
                    }
                    assertEquals("共 2 个会话，返回 1 个\n- conv-first", listed())
                    dao.deleteConversation("conv-first")
                    assertEquals("共 1 个会话，返回 1 个\n- assistant-old", listed())
                } finally {
                    database.close()
                }
            }
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            context.deleteDatabase(name)
        }
    }

    private fun open(context: Context, name: String, queries: MutableList<String>): EtaDatabase =
        Room.databaseBuilder(context, EtaDatabase::class.java, name)
            .setQueryCallback({ sql, _ -> queries.add(sql) }, Executor { it.run() })
            .build()

    private suspend fun assertDirectory(
        dao: ConversationDao,
        queries: MutableList<String>,
        limit: Int,
        total: Int,
        ids: List<String>,
    ) {
        queries.clear()
        val directory = dao.storedConversationIds(limit)
        assertEquals(total, directory.total)
        assertEquals(ids, directory.ids)
        val reads = queries.filter { it.trimStart().startsWith("SELECT", ignoreCase = true) }
        assertTrue("Directory query was not observed", reads.isNotEmpty())
        val forbidden = Regex("\\b(title|content|history_json|roleplay_json|revisions_json|conversation_messages|agent_text_chunks)\\b", RegexOption.IGNORE_CASE)
        assertFalse("Directory query read conversation contents: $reads", reads.any { forbidden.containsMatchIn(it) })
        assertFalse("Directory query wrote data: $queries", queries.any {
            it.trimStart().startsWith("INSERT", true) || it.trimStart().startsWith("UPDATE", true) ||
                it.trimStart().startsWith("DELETE", true)
        })
    }

    private fun conversation(id: String, created: Long, updated: Long, title: String, pinned: Boolean) =
        ConversationEntity(
            id = id, title = title, thinkingEnabled = false, createdAt = created, updatedAt = updated,
            historyJson = "[{\"role\":\"user\",\"content\":\"synthetic-history-marker\"}]",
            roleplayJson = "{\"synthetic\":\"roleplay-marker\"}",
            revisionsJson = "{\"synthetic\":\"revision-marker\"}", isPinned = pinned,
        )
}
