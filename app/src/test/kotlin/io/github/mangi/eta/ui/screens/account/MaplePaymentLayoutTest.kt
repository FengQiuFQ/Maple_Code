package io.github.mangi.eta.ui.screens.account

import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleTopUpInfo
import io.github.mangi.eta.data.account.MapleTopUpKind
import io.github.mangi.eta.data.account.MapleTopUpMethod
import io.github.mangi.eta.data.account.MapleTopUpPayment
import io.github.mangi.eta.data.account.MapleTopUpPreset
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.ui.app.AgentAppTheme
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36], qualifiers = "w375dp-h640dp-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class MaplePaymentLayoutTest {
    @Test fun nativePaymentAndOrderCheckDoNotOverlapOnSmallPhone() = withSheet(native = true) { it.assertReceiptLayout() }

    @Test
    @Config(qualifiers = "w640dp-h375dp-land-xxhdpi")
    fun nativePaymentRemainsScrollableInLandscape() = withSheet(native = true) { it.assertReceiptLayout() }

    @Test
    @Config(qualifiers = "w375dp-h640dp-night-xxhdpi")
    fun nativePaymentKeepsFullWidthActionsInDarkModeWithLargeText() = withSheet(native = true, largeText = true) { it.assertReceiptLayout() }

    @Test fun amountAndMethodRemainOrderedAndPaymentIsReachable() = withSheet(native = false) { fixture ->
        val amount = fixture.text(R.string.maple_account_topup_amount_title)
        val method = fixture.text(R.string.maple_account_topup_method_title)
        val pay = fixture.button(R.string.maple_account_topup_pay)
        assertTrue(method.positionInRoot.y >= amount.positionInRoot.y + amount.size.height)
        assertTrue(pay.positionInRoot.y >= method.positionInRoot.y + method.size.height)
        fixture.scrollToBottom()
        fixture.assertVisibleFullWidth(fixture.button(R.string.maple_account_topup_pay))
    }

    private fun withSheet(native: Boolean, largeText: Boolean = false, assertions: (Fixture) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val view = ComposeView(activity)
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        val fixture = Fixture(activity, clock)
        val method = MapleTopUpMethod("alipay", "Alipay", MapleTopUpKind.Epay, 1)
        val store = MapleAccountTopUpStore(scope,
            readInfo = { MapleResult.Success(MapleTopUpInfo(listOf(method), emptyList(), 1,
                listOf(MapleTopUpPreset(10), MapleTopUpPreset(30)), true, "", false)) },
            quoteRequest = { _, _ -> MapleResult.Success("10.00") },
            createPayment = { _, _ -> MapleResult.Success(MapleTopUpPayment.Native("T-layout", "10.00", "CNY",
                paymentUrl = "https://checkout.example.test/order")) },
        )
        try {
            store.reload()
            if (native) store.pay(method, 10) { }
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                AgentAppTheme(appearance = AppearanceSettings(themeMode = AppearanceThemeMode.SYSTEM)) {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, if (largeText) 1.5f else density.fontScale)) {
                        TopUpSheetContent(store, MapleServiceStatus.Default, TextFieldState("10"), PaddingValues(),
                            (activity.resources.configuration.screenHeightDp * 0.82f).dp, {}, {})
                    }
                }
            }
            activity.setContentView(view)
            fixture.settle { fixture.nodes().any { it.config.getOrNull(SemanticsProperties.Role) == Role.Button } }
            assertions(fixture)
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
        }
    }

    private class Fixture(val activity: ComponentActivity, val clock: BroadcastFrameClock) {
        fun assertReceiptLayout() {
            val open = button(R.string.maple_account_payment_open_cashier)
            val checkHeading = text(R.string.maple_account_topup_waiting)
            assertTrue("Order check must be below payment instructions, not overlaid on them",
                checkHeading.positionInRoot.y >= open.positionInRoot.y + open.size.height)
            scrollToBottom()
            val done = button(R.string.maple_account_topup_done)
            val check = button(R.string.maple_account_topup_check_again)
            assertTrue("Payment actions must be vertically stacked", check.positionInRoot.y >= done.positionInRoot.y + done.size.height)
            assertEquals(done.size.width, check.size.width)
            assertVisibleFullWidth(check)
        }

        fun text(id: Int): SemanticsNode = nodes().single { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == activity.getString(id) }
        }

        fun button(id: Int): SemanticsNode = nodes().single { node ->
            node.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == activity.getString(id) }
        }

        fun scrollToBottom() {
            val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }
            scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, 10000f)
            settle { true }
        }

        fun assertVisibleFullWidth(node: SemanticsNode) {
            val metrics = activity.resources.displayMetrics
            assertTrue("Action must span the card", node.size.width > metrics.widthPixels * 0.8f)
            assertTrue("Action must remain visible after scrolling", node.boundsInRoot.height > 0)
            assertTrue(node.boundsInRoot.bottom <= metrics.heightPixels)
            assertTrue("Action must retain its full touch height", node.boundsInRoot.height >= 48 * metrics.density)
        }

        fun settle(condition: () -> Boolean) {
            val looper = shadowOf(Looper.getMainLooper())
            val deadline = System.nanoTime() + 5_000_000_000L
            do {
                Snapshot.sendApplyNotifications()
                looper.idleFor(Duration.ofMillis(20))
                clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                val decor = activity.window.decorView
                fun force(view: View) {
                    view.forceLayout()
                    if (view is ViewGroup) repeat(view.childCount) { force(view.getChildAt(it)) }
                }
                force(decor)
                val metrics = activity.resources.displayMetrics
                decor.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY))
                decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
                looper.idle()
                if (condition()) return
                Thread.sleep(5)
            } while (System.nanoTime() < deadline)
            assertTrue("Payment sheet did not compose", condition())
        }

        fun nodes(): List<SemanticsNode> = buildList {
            fun visit(view: View) {
                if (view is AbstractComposeView) view.getChildAt(0)?.let { child ->
                    val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                    val root = owner.javaClass.getMethod("getRootSemanticsNode").invoke(owner) as SemanticsNode
                    fun collect(node: SemanticsNode) { add(node); node.children.forEach(::collect) }
                    collect(root)
                }
                if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
            }
            visit(activity.window.decorView)
        }
    }
}
