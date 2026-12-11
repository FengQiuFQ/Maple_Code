package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.data.account.MapleAccountMessages
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleTopUpInfo
import io.github.mangi.eta.data.account.MapleTopUpKind
import io.github.mangi.eta.data.account.MapleTopUpMethod
import io.github.mangi.eta.data.account.MapleTopUpOrder
import io.github.mangi.eta.data.account.MapleTopUpPayment
import io.github.mangi.eta.data.account.MapleTopUpPreset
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
    @Test
    fun refreshedCloudOptionsReplaceTheOldListAndAFailedRefreshBlocksNewOrders() {
        var reads = 0
        var creates = 0
        val first = MapleTopUpInfo(listOf(METHOD), emptyList(), 1, listOf(MapleTopUpPreset(10)), true, "", false)
        var result: MapleResult<MapleTopUpInfo> = MapleResult.Success(first)
        val store = MapleAccountTopUpStore(scope,
            readInfo = { reads++; result },
            createPayment = { _, _ -> creates++; MapleResult.Success(MapleTopUpPayment.OpenUrl("https://checkout.example.test")) },
        )
        store.reload()
        assertEquals(listOf(10L), (store.load as MapleTopUpLoad.Ready).info.presets.map { it.amount })
        result = MapleResult.Success(first.copy(presets = listOf(MapleTopUpPreset(30), MapleTopUpPreset(480))))
        store.reload()
        assertEquals(listOf(30L, 480L), (store.load as MapleTopUpLoad.Ready).info.presets.map { it.amount })
        result = MapleResult.Failure(MapleFailureKind.Network, "Connection closed")
        store.reload()
        store.pay(METHOD, 30) { error("Stale cloud configuration must not create a payment") }
        assertEquals(3, reads)
        assertEquals(0, creates)
        assertEquals("Connection closed", store.reloadError)
    }

    @Test
    fun nativeReceiptRetainsItsOrderAndFurtherClicksDoNotCreateASecondPayment() {
        var creates = 0
        var opens = 0
        val ids = mutableListOf<String>()
        val payment = MapleTopUpPayment.Native(ORDER_ID, "10.00", "CNY", qrCode = "cloud-qr-payload")
        val store = MapleAccountTopUpStore(scope,
            createPayment = { _, _ -> creates++; MapleResult.Success(payment) },
            findOrder = { ids += it; MapleResult.Success(order(MapleTopUpStatus.Pending)) },
        )
        store.pay(METHOD, 10) { opens++ }
        store.pay(METHOD, 30) { opens++ }
        assertEquals(1, creates)
        assertEquals(1, opens)
        assertEquals(listOf(ORDER_ID), ids)
        assertEquals(payment, store.nativePayment)
        assertTrue(store.hasUnresolvedOrder)
        assertEquals(MapleTopUpStatus.Pending, (store.check as MapleTopUpCheck.Latest).order?.status)
    }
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
