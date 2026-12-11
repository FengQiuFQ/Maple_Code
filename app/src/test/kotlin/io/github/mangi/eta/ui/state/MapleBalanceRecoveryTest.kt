package io.github.mangi.eta.ui.state

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleBalanceRecoveryTest {
    @Test
    fun onlyOrdersCreatedAfterThePromptCount() {
        val armedAt = 1_800_000_000_000L
        assertTrue(MapleBalanceRecovery.orderCountsForPrompt(armedAt / 1_000 + 30, armedAt))
        // 服务端时钟略慢于本机：几分钟内的偏差仍算这次充值。
        assertTrue(MapleBalanceRecovery.orderCountsForPrompt(armedAt / 1_000 - 5 * 60, armedAt))
        // 服务端没给创建时间时按新订单算。
        assertTrue(MapleBalanceRecovery.orderCountsForPrompt(0L, armedAt))
        // 一小时前的旧订单不触发换用。
        assertFalse(MapleBalanceRecovery.orderCountsForPrompt(armedAt / 1_000 - 60 * 60, armedAt))
    }

    @Test
    fun topUpRequestOpensTheSheetOnceAndRechargeSettlesThePrompt() = runBlocking {
        val outcome = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { MapleBalanceRecovery.outcome.first() }
        }
        val armedAt = System.currentTimeMillis()
        MapleBalanceRecovery.requestTopUp(conversationId = "c1", switchModel = false, nowMillis = armedAt)
        assertTrue(MapleBalanceRecovery.topUpRequested.value)
        assertTrue(MapleBalanceRecovery.consumeTopUpRequest())
        assertFalse(MapleBalanceRecovery.consumeTopUpRequest())

        MapleBalanceRecovery.onTopUpSucceeded(armedAt / 1_000 + 1)
        assertEquals(MapleBalanceRecovery.Outcome.Recharged, outcome.await())
    }
}
