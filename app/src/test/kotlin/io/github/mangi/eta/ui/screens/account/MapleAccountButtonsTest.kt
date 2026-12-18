package io.github.mangi.eta.ui.screens.account

import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleOAuthProvider
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.navigation.AppRoute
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
@Config(application = EtaApp::class, sdk = [36], qualifiers = "w375dp-h1400dp-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class MapleAccountButtonsTest {
    @Test fun signInAndGitHubButtonsHaveTheSameFullWidthAndHeight() = withForm(MapleAuthTab.SignIn) { fixture ->
        fixture.assertUniformButtons(R.string.maple_action_sign_in)
        val texts = fixture.nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }
        assertFalse(texts.contains(fixture.activity.getString(R.string.maple_account_device_start)))
        assertFalse(texts.any { it.contains("其他登录方式") })
    }

    @Test fun registerCodeAndGitHubActionsAreUniformAndEmptyEmailDisablesCode() = withForm(MapleAuthTab.Register) { fixture ->
        fixture.assertUniformButtons(R.string.maple_account_send_code, R.string.maple_account_register_submit)
        assertNotNull(fixture.button(fixture.activity.getString(R.string.maple_account_send_code)).config.getOrNull(SemanticsProperties.Disabled))
    }

    @Test fun gitHubButtonNavigatesToTheExistingInAppOAuthRoute() = withForm(MapleAuthTab.SignIn) { fixture ->
        val github = fixture.button(fixture.githubLabel)
        assertNull(github.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(true, github.config[SemanticsActions.OnClick].action?.invoke())
        assertEquals(listOf(AppRoute.MapleAccountOAuth("github")), fixture.routes)
    }

    @Test fun registrationCodeAcceptsOnlySixAsciiDigitsAndPreservesLeadingZeroes() = withForm(MapleAuthTab.Register) { fixture ->
        fixture.fields.registerCode.setTextAndPlaceCursorAtEnd("001234")
        fixture.settle { fixture.codeNode("001234") != null }
        listOf("12ab34", "１２３４５６", "1234567").forEach { invalid ->
            fixture.codeNode("001234")!!.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(invalid))
            assertEquals("001234", fixture.fields.registerCode.text.toString())
        }
        fixture.codeNode("001234")!!.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(" 000057 "))
        fixture.settle { fixture.fields.registerCode.text.toString() == "000057" }
        assertEquals("000057", fixture.fields.registerCode.text.toString())
    }

    @Test fun registrationShowsLocalLimitsAndEnablesSubmitAfterCorrection() = withForm(MapleAuthTab.Register) { fixture ->
        val submit = fixture.activity.getString(R.string.maple_account_register_submit)
        fun enabled() = !fixture.button(submit).config.contains(SemanticsProperties.Disabled)
        fun shown(id: Int) = fixture.nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == fixture.activity.getString(id) }
        }
        with(fixture.fields) {
            registerEmail.setTextAndPlaceCursorAtEnd("maple@example.invalid")
            registerCode.setTextAndPlaceCursorAtEnd("001234")
            registerUsername.setTextAndPlaceCursorAtEnd("枫".repeat(21))
            registerPassword.setTextAndPlaceCursorAtEnd("1234567")
            registerConfirm.setTextAndPlaceCursorAtEnd("1234567")
            fixture.settle { shown(R.string.maple_register_username_long) }
            assertFalse(enabled())
            registerUsername.setTextAndPlaceCursorAtEnd("枫".repeat(20))
            fixture.settle { shown(R.string.maple_register_password_short) }
            assertFalse(enabled())
            registerPassword.setTextAndPlaceCursorAtEnd("12345678")
            registerConfirm.setTextAndPlaceCursorAtEnd("12345678")
            fixture.settle { enabled() && !shown(R.string.maple_register_password_short) }
        }
        fixture.assertUniformButtons(R.string.maple_account_register_submit)
    }

    @Test fun successfulEmailSendAddsTheSpamFolderHintWithoutChangingButtonAlignment() = withForm(MapleAuthTab.Register) { fixture ->
        val expected = fixture.activity.getString(R.string.maple_account_code_sent, "maple@example.invalid")
        assertFalse(fixture.nodes().any { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == expected } })
        fixture.store.sendCode("maple@example.invalid")
        fixture.settle { fixture.nodes().any { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text -> text.text == expected } } }
        fixture.assertUniformButtons(R.string.maple_account_register_submit)
    }

    private fun withForm(tab: MapleAuthTab, assertions: (Fixture) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val view = ComposeView(activity)
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val recomposer = Recomposer(scope.coroutineContext)
        val fixture = Fixture(activity, frameClock)
        try {
            val store = MapleAuthStore(scope, initialTab = tab, readStatus = { MapleResult.Success(publicStatus) },
                sendCodeRequest = { _, _ -> MapleResult.Success(Unit) })
            fixture.store = store
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                AgentAppTheme(appearance = AppearanceSettings()) {
                    val fields = rememberMapleAuthFields()
                    fixture.fields = fields
                    MapleAccountSignedOutContent(
                        store = store,
                        fields = fields,
                        linkError = null,
                        onOpenLink = { error("Native authentication must not open a website") },
                        onNavigate = fixture.routes::add,
                    )
                }
            }
            activity.setContentView(view)
            // 服务配置返回后，GitHub 按钮先进入语义树，再随展开动画露出完整触控区域。
            fixture.settle { fixture.nodes().any { node ->
                node.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == fixture.githubLabel } &&
                    node.size.height > 0 && node.boundsInRoot.height >= node.size.height - 0.5f
            } }
            assertions(fixture)
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
        }
    }

    private class Fixture(val activity: ComponentActivity, val frameClock: BroadcastFrameClock) {
        lateinit var fields: MapleAuthFields
        lateinit var store: MapleAuthStore
        val routes = mutableListOf<AppRoute>()
        val githubLabel: String get() = activity.getString(R.string.maple_account_oauth_continue, "GitHub")

        fun codeNode(value: String): SemanticsNode? = nodes().singleOrNull {
            it.config.contains(SemanticsActions.SetText) && it.config.getOrNull(SemanticsProperties.EditableText)?.text == value
        }

        fun button(label: String): SemanticsNode = nodes().single { node ->
            node.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
        }

        fun assertUniformButtons(vararg labels: Int) {
            val buttons = labels.map { button(activity.getString(it)) } + button(githubLabel)
            val reference = buttons.first().boundsInRoot
            assertTrue("CTA must span the card content width", reference.width > activity.resources.displayMetrics.widthPixels * 0.8f)
            assertTrue("CTA touch height must be at least 48dp", reference.height >= 48 * activity.resources.displayMetrics.density)
            buttons.forEach { node ->
                assertEquals(reference.left, node.boundsInRoot.left, 0.5f)
                assertEquals(reference.width, node.boundsInRoot.width, 0.5f)
                assertEquals(reference.height, node.boundsInRoot.height, 0.5f)
            }
        }

        fun settle(condition: () -> Boolean) {
            val looper = shadowOf(Looper.getMainLooper())
            val deadline = System.nanoTime() + 5_000_000_000L
            do {
                Snapshot.sendApplyNotifications()
                looper.idleFor(Duration.ofMillis(20))
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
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
            assertTrue("Native form did not compose", condition())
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

    private companion object {
        val publicStatus = MapleServiceStatus.Default.copy(oauthProviders = listOf(
            MapleOAuthProvider("github", "GitHub", "fixture-public-id", "https://github.com/login/oauth/authorize", "user:email", false),
        ))
    }
}
