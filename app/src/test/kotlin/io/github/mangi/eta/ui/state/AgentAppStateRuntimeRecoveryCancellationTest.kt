package io.github.mangi.eta.ui.state

import android.content.Context
import android.content.ServiceConnection
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeConnection
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.ProviderRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class AgentAppStateRuntimeRecoveryCancellationTest {
    @Test
    fun cancellingStateInterruptsUnansweredRecoveryQueryWithoutStartingTheNextQuery() {
        assertCancellationDuringQuery(1)
    }

    @Test
    fun cancellingStateInterruptsUnansweredActiveQueryWithoutStartingTheTerminalQuery() {
        assertCancellationDuringQuery(2)
    }

    @Test
    fun cancellingStateInterruptsUnansweredTerminalQuery() {
        assertCancellationDuringQuery(3)
    }

    private fun assertCancellationDuringQuery(queryOrdinal: Int) {
        val context: Context = RuntimeEnvironment.getApplication()
        configureUnboundRuntimeForStateTest(context)
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        Prefs.initLocal(context)
        SettingsDataStore.init(context)
        ProviderRepository.init(context)
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main.immediate)
        val requests = mutableListOf<Int>()
        val pending = mutableListOf<Message>()
        val expectedRequests = listOf(
            AgentRuntimeWire.MSG_DRAIN_RESULTS,
            AgentRuntimeWire.MSG_QUERY_ACTIVE_RUNS,
            AgentRuntimeWire.MSG_DRAIN_RESULTS,
        ).take(queryOrdinal)
        var replyForCleanup = false
        val service = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                requests += msg.what
                if (replyForCleanup || requests.size < queryOrdinal) {
                    reply(msg)
                } else {
                    pending += Message.obtain(msg)
                }
            }
        })
        val connection = ReflectionHelpers.getField<ServiceConnection>(
            AgentRuntimeConnection, "serviceConnection",
        )
        connection.onServiceConnected(
            requireNotNull(AgentRuntimeWire.serviceIntent().component), service.binder,
        )

        try {
            AgentAppState(
                context,
                scope,
                initialConversations = AgentConversationStore.Snapshot(
                    selectedConversationId = null,
                    conversationsById = emptyMap(),
                    titles = emptyMap(),
                    updatedAt = emptyMap(),
                ),
            )
            awaitCondition(10) { pending.isNotEmpty() }
            assertEquals(expectedRequests, requests)

            scope.cancel()

            // The service remains connected but never answers this real Messenger query.
            awaitCondition(2) { job.isCompleted }
            assertEquals(expectedRequests, requests)
        } finally {
            scope.cancel()
            // A red regression must still release the original blocking query before the next test.
            replyForCleanup = true
            pending.forEach(::reply)
            try {
                awaitCondition(10) { job.isCompleted }
            } finally {
                configureUnboundRuntimeForStateTest(context)
                EtaDatabase.closeForTests()
            }
        }
    }

    private fun reply(request: Message) {
        val response = when (request.what) {
            AgentRuntimeWire.MSG_DRAIN_RESULTS -> Message.obtain(
                null, AgentRuntimeWire.MSG_DRAIN_RESULTS_RESPONSE,
            ).apply { data = AgentRuntimeWire.completedRunsToBundle(emptyList()) }
            AgentRuntimeWire.MSG_QUERY_ACTIVE_RUNS -> Message.obtain(
                null, AgentRuntimeWire.MSG_QUERY_ACTIVE_RUNS_RESPONSE,
            ).apply { data = AgentRuntimeWire.activeRunsToBundle(emptyList()) }
            else -> error("Unexpected recovery request: ${request.what}")
        }
        request.replyTo.send(response)
    }

    private fun awaitCondition(seconds: Long, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (!condition() && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(1)
        }
        assertTrue("Condition did not complete within $seconds seconds", condition())
    }
}
