package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.data.account.MapleAccountMessages
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleTopUpKind
import io.github.mangi.eta.data.account.MapleTopUpMethod
import io.github.mangi.eta.data.account.MapleTopUpOrder
import io.github.mangi.eta.data.account.MapleTopUpPayment
import io.github.mangi.eta.data.account.MapleTopUpStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleAccountTopUpStoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun unresolvedOrderIsCheckedByIdentityAndFurtherPayClicksDoNotCreateAnotherOrder() {
        var creates = 0
        var opens = 0
        val queries = mutableListOf<String>()
        val store = MapleAccountTopUpStore(
            scope,
            createPayment = { _, _ -> creates++; unresolved() },
            findOrder = { id -> queries += id; MapleResult.Success(order(MapleTopUpStatus.Pending)) },
        )

        store.pay(METHOD, 5) { opens++ }
        store.pay(METHOD, 10) { opens++ }

        assertEquals(1, creates)
        assertEquals(0, opens)
        assertEquals(listOf(ORDER_ID, ORDER_ID), queries)
        assertTrue(store.hasUnresolvedOrder)
        assertEquals(MapleAccountMessages.paymentCreationUnresolved(), store.payError)
        assertEquals(MapleTopUpStatus.Pending, (store.check as MapleTopUpCheck.Latest).order?.status)
        assertFalse(store.busy)
    }

    @Test
    fun missingOrderDoesNotBecomeSuccessOrAllowASecondPurchase() {
        var creates = 0
        val store = MapleAccountTopUpStore(
            scope,
            createPayment = { _, _ -> creates++; unresolved() },
            findOrder = { MapleResult.Success(null) },
        )

        store.pay(METHOD, 5) { error("A failed creation must not open a payment page") }
        store.dismissCheck()
        store.pay(METHOD, 5) { error("The unresolved order must not be replaced") }

        assertEquals(1, creates)
        assertTrue(store.hasUnresolvedOrder)
        assertEquals(MapleAccountMessages.paymentOrderMissing(), (store.check as MapleTopUpCheck.Failed).message)
    }

    @Test
    fun failedOrderQueryKeepsItsIdentityForTheNextCheck() {
        val queries = mutableListOf<String>()
        val store = MapleAccountTopUpStore(
            scope,
            createPayment = { _, _ -> unresolved() },
            findOrder = { id -> queries += id; MapleResult.Failure(MapleFailureKind.Network, "offline") },
        )

        store.pay(METHOD, 5) { error("No payment page is ready") }
        store.checkResult(fromUser = true)

        assertEquals(listOf(ORDER_ID, ORDER_ID), queries)
        assertTrue(store.hasUnresolvedOrder)
        assertEquals(MapleTopUpCheck.Failed("offline"), store.check)
    }

    @Test
    fun onlyAnAuthenticatedTerminalOrderReleasesThePendingPurchase() {
        var status = MapleTopUpStatus.Pending
        val store = MapleAccountTopUpStore(
            scope,
            createPayment = { _, _ -> unresolved() },
            findOrder = { MapleResult.Success(order(status)) },
        )

        store.pay(METHOD, 5) { error("No payment page is ready") }
        assertTrue(store.hasUnresolvedOrder)
        status = MapleTopUpStatus.Success
        store.checkResult()

        assertFalse(store.hasUnresolvedOrder)
        assertNull(store.payError)
        assertEquals(MapleTopUpStatus.Success, (store.check as MapleTopUpCheck.Latest).order?.status)
    }

    @Test
    fun resetClearsTheOldAccountAndLatePaymentCannotOverwriteANewPayment() = runBlocking {
        val oldResponse = CompletableDeferred<MapleResult<MapleTopUpPayment>>()
        val newResponse = CompletableDeferred<MapleResult<MapleTopUpPayment>>()
        var creates = 0
        var opens = 0
        val store = MapleAccountTopUpStore(
            scope,
            createPayment = { _, _ ->
                if (++creates == 1) withContext(NonCancellable) { oldResponse.await() } else newResponse.await()
            },
            findOrder = { error("The old order must not reach the new account") },
        )

        store.pay(METHOD, 5) { opens++ }
        store.reset()
        store.pay(METHOD, 10) { opens++ }
        oldResponse.complete(unresolved())

        assertTrue(store.paying)
        assertFalse(store.hasUnresolvedOrder)
        assertNull(store.payError)
        assertNull(store.check)
        newResponse.complete(MapleResult.Success(MapleTopUpPayment.OpenUrl("https://checkout.example.invalid/new")))
        assertFalse(store.paying)
        assertEquals(1, opens)
    }

    private fun unresolved() = MapleResult.Failure(
        MapleFailureKind.Rejected,
        MapleAccountMessages.paymentCreationUnresolved(),
        paymentOrderId = ORDER_ID,
    )

    private fun order(status: MapleTopUpStatus) = MapleTopUpOrder(
        id = 7,
        tradeNo = ORDER_ID,
        amount = 5,
        money = 36.5,
        paymentMethod = "alipay",
        createdAtSeconds = 1_796_688_000,
        completedAtSeconds = 0,
        status = status,
        rawStatus = status.name.lowercase(),
    )

    private companion object {
        const val ORDER_ID = "T-original"
        val METHOD = MapleTopUpMethod("alipay", "Alipay", MapleTopUpKind.Epay, minAmount = 1)
    }
}
