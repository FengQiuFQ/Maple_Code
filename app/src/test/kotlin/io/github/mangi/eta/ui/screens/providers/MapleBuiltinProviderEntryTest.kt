package io.github.mangi.eta.ui.screens.providers

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleAccountUser
import io.github.mangi.eta.data.account.MapleInferenceVerification
import io.github.mangi.eta.data.account.MapleModelConnection
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.navigation.AppRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class MapleBuiltinProviderEntryTest {
    @Test
    fun signedOutEntryShowsNativeAccountActionAndNavigatesToAccount() {
        withEntry(MapleAccountState.SignedOut) { activity, routes ->
            val texts = semanticTexts(activity)
            val brand = activity.getString(R.string.maple_brand_service_name)
            assertTrue(texts.contains(brand))
            assertTrue(texts.contains(activity.getString(R.string.maple_provider_builtin_signed_out)))
            assertTrue(texts.contains(activity.getString(R.string.maple_provider_builtin_sign_in)))

            val rows = collectSemanticsNodes(activity.window.decorView, merged = true).filter { node ->
                node.config.contains(SemanticsActions.OnClick) &&
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == brand } == true
            }
            assertEquals(1, rows.size)
            assertEquals(true, rows.single().config[SemanticsActions.OnClick].action?.invoke())
            assertEquals(listOf(AppRoute.MapleAccount), routes)
        }
    }

    @Test
    fun connectedEntryShowsActualModelCountAndGroup() {
        val state = signedInState().copy(
            connection = MapleModelConnection(
                providerId = "maple-test-provider",
                group = "test-group",
                tokenName = "test-device",
                maskedKey = "sk-***test",
                modelCount = 7,
                syncedAtMillis = 1L,
            ),
        )

        withEntry(state) { activity, _ ->
            val texts = semanticTexts(activity)
            assertTrue(texts.contains(activity.getString(R.string.maple_brand_service_name)))
            assertTrue(
                texts.contains(
                    activity.resources.getQuantityString(
                        R.plurals.maple_account_models_connected,
                        7,
                        7,
                        "test-group",
                    ),
                ),
            )
            assertTrue(texts.contains(activity.getString(R.string.maple_account_models_state_connected)))
            assertFalse(texts.contains(activity.getString(R.string.maple_provider_builtin_signed_out)))
            assertFalse(texts.contains(activity.getString(R.string.maple_provider_builtin_sign_in)))
        }
    }

    @Test
    fun pendingVerificationEntryShowsVerificationActionInsteadOfSignIn() {
        val state = signedInState().copy(
            inferenceVerification = MapleInferenceVerification(methods = listOf("email")),
        )

        withEntry(state) { activity, _ ->
            val texts = semanticTexts(activity)
            assertTrue(texts.contains(activity.getString(R.string.maple_provider_builtin_verification)))
            assertTrue(texts.contains(activity.getString(R.string.maple_provider_builtin_verify)))
            assertFalse(texts.contains(activity.getString(R.string.maple_provider_builtin_signed_out)))
            assertFalse(texts.contains(activity.getString(R.string.maple_provider_builtin_sign_in)))
        }
    }

    private fun signedInState() = MapleAccountState.SignedIn(
        user = MapleAccountUser(
            id = 1L,
            username = "test-user",
            displayName = "Test User",
            email = "test@example.com",
            group = "test-group",
            quota = 100L,
            usedQuota = 0L,
            requestCount = 0L,
        ),
        status = MapleServiceStatus.Default,
        groups = emptyList(),
        selectedGroup = "test-group",
        connection = null,
        connectionError = null,
        refreshing = false,
        refreshError = null,
    )

    private fun withEntry(
        state: MapleAccountState,
        assertions: (ComponentActivity, MutableList<AppRoute>) -> Unit,
    ) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val routes = mutableListOf<AppRoute>()
        val view = ComposeView(activity)
        try {
            view.setContent {
                AgentAppTheme(appearance = AppearanceSettings()) {
                    MapleBuiltinProviderEntry(state = state, onNavigate = { routes += it })
                }
            }
            activity.setContentView(view)
            val looper = shadowOf(Looper.getMainLooper())
            looper.idle()
            val decor = activity.window.decorView
            decor.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
            )
            decor.layout(0, 0, 1080, 2400)
            looper.idle()
            assertions(activity, routes)
        } finally {
            view.disposeComposition()
            controller.pause().stop().destroy()
        }
    }

    private fun semanticTexts(activity: ComponentActivity): List<String> =
        collectSemanticsNodes(activity.window.decorView).flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        }

    private fun collectSemanticsNodes(root: View, merged: Boolean = false): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()
        fun visitView(view: View) {
            if (view is AbstractComposeView) {
                val child = view.getChildAt(0)
                if (child != null) {
                    val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                    val rootMethod = if (merged) "getRootSemanticsNode" else "getUnmergedRootSemanticsNode"
                    val rootNode = owner.javaClass.getMethod(rootMethod).invoke(owner) as SemanticsNode
                    fun collect(node: SemanticsNode) {
                        result += node
                        node.children.forEach(::collect)
                    }
                    collect(rootNode)
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) visitView(view.getChildAt(index))
            }
        }
        visitView(root)
        return result
    }
}
