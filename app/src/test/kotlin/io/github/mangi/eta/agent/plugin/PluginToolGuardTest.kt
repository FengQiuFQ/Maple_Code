package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginToolGuardTest {
    private val guard = PluginEntry("@maple/guard", "1.0.0", "Guard", enabled = true, generation = 7,
        registeredToolGuards = 2, fileGuardEnabled = true)

    @Test
    fun fileToolsSendOnlyTheirMappedNameCountAndResolvedPath() {
        mapOf("read_file" to "read", "list_directory" to "read", "stat_file" to "read",
            "write_file" to "write", "edit_file" to "edit").forEach { (name, mappedName) ->
            Fixture(listOf(guard)).use { fixture ->
                val arguments = privateArguments()
                val call = call(name, arguments.toString())
                assertSame(fixture.output, fixture.routing.execute(call))
                val request = fixture.requests.single()
                assertEquals("tools.guard", request.op)
                assertEquals(guard.generation, request.entry.generation)
                assertEquals(setOf("name", "expectedGuardCount", "arguments"), request.params.keys().asSequence().toSet())
                assertEquals(mappedName, request.params.getString("name"))
                assertEquals(2, request.params.getInt("expectedGuardCount"))
                assertJson(JSONObject().put("path", "/ws/src/Main.kt"), request.params.getJSONObject("arguments"))
                assertJson(arguments, fixture.targetArguments.single())
                assertSame(call, fixture.delegated.single())
            }
        }
    }

    @Test
    fun searchGuardsReceivePathAndPatternsWithoutTheQueryOrOtherArguments() {
        listOf("glob_files" to JSONObject().put("path", "/ws/src/Main.kt").put("pattern", "**/*.kt"),
            "grep_files" to JSONObject().put("path", "/ws/src/Main.kt").put("glob", "*.kt"),
            "grep_files" to JSONObject().put("path", "/ws/src/Main.kt")).forEachIndexed { index, (name, expected) ->
            Fixture(listOf(guard)).use { fixture ->
                val arguments = privateArguments().put("pattern", "**/*.kt")
                if (index == 1) arguments.put("glob", "*.kt")
                fixture.routing.execute(call(name, arguments.toString()))
                val request = fixture.requests.single()
                assertEquals("tools.guard", request.op)
                assertEquals(setOf("name", "expectedGuardCount", "arguments"), request.params.keys().asSequence().toSet())
                assertEquals(if (name == "glob_files") "glob" else "grep", request.params.getString("name"))
                assertJson(expected, request.params.getJSONObject("arguments"))
                assertEquals(1, fixture.delegated.size)
            }
        }
    }

    @Test
    fun imageGuardsUseTheImageSourceWithoutResolvingWorkspacePaths() {
        listOf("/pictures/photo.png" to JSONObject().put("path", "/pictures/photo.png"),
            "file:///pictures/photo.png" to JSONObject().put("path", "/pictures/photo.png"),
            "content://media/images/42" to JSONObject()).forEach { (source, expected) ->
            Fixture(listOf(guard), fileTarget = { error("read_image must not resolve a workspace path") }).use { fixture ->
                fixture.routing.execute(call("read_image", privateArguments().put("path", source).toString()))
                val request = fixture.requests.single()
                assertEquals("tools.guard", request.op)
                assertEquals(setOf("name", "expectedGuardCount", "arguments"), request.params.keys().asSequence().toSet())
                assertEquals("read_image", request.params.getString("name"))
                assertJson(expected, request.params.getJSONObject("arguments"))
                assertTrue(fixture.targetArguments.isEmpty())
                assertEquals(1, fixture.delegated.size)
            }
        }
    }

    @Test
    fun runDoesNotAdoptGuardsThatWereNotGrantedAtCapture() {
        val ungranted = guard.copy(name = "ungranted", fileGuardEnabled = false)
        val disabled = guard.copy(name = "disabled", enabled = false)
        Fixture(listOf(guard, ungranted, disabled)).use { fixture ->
            fixture.current = listOf(guard, ungranted.copy(fileGuardEnabled = true), disabled.copy(enabled = true),
                guard.copy(name = "newly-installed"))
            fixture.routing.execute(call())
            assertEquals(listOf(guard.name), fixture.requests.map { it.entry.name })
            assertEquals(1, fixture.delegated.size)
        }
    }

    @Test
    fun staleGuardsNeverReceiveRequestsOrDelegate() {
        staleEntries().forEach { current ->
            Fixture(listOf(guard)).use { fixture ->
                fixture.current = current
                assertBlocked(fixture, fixture.routing.execute(call()))
                assertTrue(fixture.requests.isEmpty())
            }
        }
    }

    @Test
    fun guardRevocationOrRestartDuringTheCheckPreventsDelegation() {
        staleEntries().forEach { current ->
            lateinit var fixture: Fixture
            fixture = Fixture(listOf(guard), response = { _, _, _ ->
                fixture.current = current
                allow()
            })
            fixture.use {
                assertBlocked(fixture, fixture.routing.execute(call()))
                assertEquals(1, fixture.requests.size)
            }
        }
    }

    @Test
    fun guardsRunInCaptureOrderAndStopAtTheFirstDenial() {
        val second = guard.copy(name = "second")
        val third = guard.copy(name = "third")
        Fixture(listOf(guard, second, third), response = { entry, _, _ ->
            if (entry.name == second.name) JSONObject().put("denied", true).put("reason", "project policy blocks this path")
                .put("info", JSONObject().put("rule", "private-files")) else allow()
        }).use { fixture ->
            assertBlocked(fixture, fixture.routing.execute(call()), "project policy blocks this path")
            assertEquals(listOf(guard.name, second.name), fixture.requests.map { it.entry.name })
        }
    }

    @Test
    fun allGuardsMustAllowBeforeTheOriginalCallAndResultPassThrough() {
        val second = guard.copy(name = "second")
        Fixture(listOf(guard, second)).use { fixture ->
            fixture.current = fixture.current.reversed()
            val call = call("write_file", privateArguments().toString())
            assertSame(fixture.output, fixture.routing.execute(call))
            assertEquals(listOf(guard.name, second.name), fixture.requests.map { it.entry.name })
            assertSame(call, fixture.delegated.single())
            assertEquals(1, fixture.targetArguments.size)
        }
    }

    @Test
    fun malformedGuardResponsesNeverDelegate() {
        listOf("{}", """{"denied":"false"}""", """{"denied":null}""", """{"denied":true}""",
            """{"denied":true,"reason":""}""", """{"denied":true,"reason":7}""",
            """{"denied":true,"reason":"blocked","info":"invalid"}""").forEach { response ->
            Fixture(listOf(guard), response = { _, _, _ -> JSONObject(response) }).use { fixture ->
                assertBlocked(fixture, fixture.routing.execute(call()))
                assertEquals(1, fixture.requests.size)
            }
        }
    }

    @Test
    fun guardExceptionsAreReportedWithoutDelegationOrRetry() {
        Fixture(listOf(guard), response = { _, _, _ -> throw IllegalStateException("guard process exited") }).use { fixture ->
            assertBlocked(fixture, fixture.routing.execute(call()), "guard process exited")
            assertEquals(1, fixture.requests.size)
        }
    }

    @Test
    fun guardCancellationPropagates() {
        Fixture(listOf(guard), response = { _, _, _ -> throw CancellationException("guard request cancelled") }).use { fixture ->
            assertThrows(CancellationException::class.java) { fixture.routing.execute(call()) }
            assertTrue(fixture.delegated.isEmpty())
            assertEquals(1, fixture.requests.size)
        }
    }

    @Test
    fun closedExecutorsNeverDelegateFileCalls() {
        Fixture(listOf(guard)).use { fixture ->
            fixture.routing.close()
            assertBlocked(fixture, fixture.routing.execute(call()))
            assertTrue(fixture.requests.isEmpty())
        }
    }

    @Test
    fun closingAnActiveGuardCancelsBeforeDelegating() {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        val fixture = Fixture(listOf(guard), response = { _, _, _ ->
            started.countDown()
            try { awaitCancellation() } finally { cancelled.countDown() }
        })
        try {
            val pending = worker.submit<AgentModelClient.ToolResult> { fixture.routing.execute(call()) }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            fixture.routing.close()
            assertTrue(cancelled.await(3, TimeUnit.SECONDS))
            assertTrue(assertThrows(ExecutionException::class.java) { pending.get(3, TimeUnit.SECONDS) }.cause is CancellationException)
            assertTrue(fixture.delegated.isEmpty())
            assertBlocked(fixture, fixture.routing.execute(call()))
            assertEquals(1, fixture.requests.size)
        } finally {
            fixture.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun malformedFileArgumentsNeverReachTheGuardOrDelegate() {
        listOf("[]", "null", "not-json").forEach { arguments ->
            Fixture(listOf(guard)).use { fixture ->
                assertBlocked(fixture, fixture.routing.execute(call(arguments = arguments)))
                assertTrue(fixture.requests.isEmpty())
                assertTrue(fixture.targetArguments.isEmpty())
            }
        }
    }

    @Test
    fun targetResolutionFailurePreventsGuardRequestsAndDelegation() {
        Fixture(listOf(guard), fileTarget = { throw IOException("workspace target is unavailable") }).use { fixture ->
            assertBlocked(fixture, fixture.routing.execute(call()), "workspace target is unavailable")
            assertTrue(fixture.requests.isEmpty())
        }
    }

    @Test
    fun filesWithoutGrantedGuardsKeepTheirExistingRoute() {
        Fixture(listOf(guard.copy(fileGuardEnabled = false), guard.copy(name = "disabled", enabled = false))).use { fixture ->
            val call = call()
            assertSame(fixture.output, fixture.routing.execute(call))
            assertSame(call, fixture.delegated.single())
            assertTrue(fixture.requests.isEmpty())
            assertTrue(fixture.targetArguments.isEmpty())
        }
    }

    @Test
    fun nonFileCallsBypassFileGuardsAndArgumentParsing() {
        Fixture(listOf(guard)).use { fixture ->
            val call = call("terminal", "not-json")
            assertSame(fixture.output, fixture.routing.execute(call))
            assertSame(call, fixture.delegated.single())
            assertTrue(fixture.requests.isEmpty())
            assertTrue(fixture.targetArguments.isEmpty())
        }
    }

    @Test
    fun pluginCallsKeepTheirExistingRouteEvenWithAFileToolLocalName() {
        val plugin = guard.copy(tools = listOf(JSONObject("""{"type":"function","function":{"name":"read_file","parameters":{"type":"object"}}}""")))
        Fixture(listOf(plugin), response = { _, _, _ -> JSONObject().put("text", "plugin output") }).use { fixture ->
            val name = PluginToolRunSnapshot.capture(listOf(plugin)).tools.single().modelName
            assertEquals("plugin output", fixture.routing.execute(call(name)).content)
            val request = fixture.requests.single()
            assertEquals("tool", request.op)
            assertEquals("read_file", request.params.getString("name"))
            assertTrue(fixture.delegated.isEmpty())
            assertTrue(fixture.targetArguments.isEmpty())
        }
    }

    private fun staleEntries(): List<List<PluginEntry>> = listOf(emptyList(), listOf(guard.copy(enabled = false)),
        listOf(guard.copy(fileGuardEnabled = false)), listOf(guard.copy(generation = 8)),
        listOf(guard.copy(error = "exited")), listOf(guard.copy(registeredToolGuards = 0)),
        listOf(guard.copy(registeredToolGuards = 3)), listOf(guard, guard))

    private fun call(name: String = "read_file", arguments: String = """{"path":"src/Main.kt"}""") =
        AgentModelClient.ToolCall("original-call-id", name, arguments, 4, planObservation = true)

    private fun privateArguments() = JSONObject().put("path", "src/Main.kt").put("cwd", "/private/workspace")
        .put("content", "private file body").put("old_text", "private old body").put("new_text", "private new body")
        .put("query", "private search").put("sessionId", "private-session").put("callId", "private-call")

    private fun assertBlocked(fixture: Fixture, result: AgentModelClient.ToolResult, reason: String? = null) {
        assertTrue(result.content, result.isError)
        assertTrue(result.sensitive)
        assertTrue(fixture.delegated.isEmpty())
        val body = JSONObject(result.content)
        assertTrue(result.content, body.optString("reason").ifBlank { body.optString("message") }.isNotBlank())
        if (reason != null) assertTrue(result.content, result.content.contains(reason))
    }

    private fun assertJson(expected: JSONObject, actual: JSONObject) {
        assertEquals(expected.keys().asSequence().toSet(), actual.keys().asSequence().toSet())
        expected.keys().forEach { assertEquals(it, expected.get(it), actual.get(it)) }
    }

    private fun allow() = JSONObject().put("denied", false)

    private data class Request(val entry: PluginEntry, val op: String, val params: JSONObject)

    private class Fixture(
        entries: List<PluginEntry>,
        response: suspend (PluginEntry, String, JSONObject) -> JSONObject = { _, _, _ -> JSONObject().put("denied", false) },
        fileTarget: (JSONObject) -> String = { "/ws/" + it.optString("path") },
    ) : AutoCloseable {
        var current = entries
        val requests = mutableListOf<Request>()
        val delegated = mutableListOf<AgentModelClient.ToolCall>()
        val targetArguments = mutableListOf<JSONObject>()
        val output = AgentModelClient.ToolResult("original delegate output")
        private val plugin = PluginToolExecutor(PluginToolRunSnapshot.capture(entries), "private-session", { current }) { entry, op, params ->
            requests += Request(entry, op, params)
            response(entry, op, params)
        }
        val routing = PluginRoutingToolExecutor(AgentModelClient.ToolExecutor { call ->
            delegated += call
            output
        }, plugin) { args ->
            targetArguments += args
            fileTarget(args)
        }

        override fun close() = routing.close()
    }
}
