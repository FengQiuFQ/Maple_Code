package io.github.mangi.eta.ui.components.maple

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.update.AppLatestRelease
import io.github.mangi.eta.data.update.AppUpdateSource
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.screenshots.SoftwareRuntimeShaderSupportShadow
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36], qualifiers = "zh-rCN-w375dp-h720dp-xxhdpi", shadows = [SoftwareRuntimeShaderSupportShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class T3UpdateDialogTest {
    @Test fun lightDialogKeepsItsFullWidthActionVisibleWithLongNotes() = verify(dark = false)
    @Test fun darkDialogKeepsItsFullWidthActionVisibleWithLongNotes() = verify(dark = true)
    @Test fun optionalUpdateCanBePostponedWithLongNotes() = verify(dark = false, mandatory = false)

    private fun verify(dark: Boolean, mandatory: Boolean = true) {
        var postponed = false
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply { get().setTheme(R.style.Theme_Eta) }.setup().visible()
        val activity = controller.get()
        val view = ComposeView(activity)
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val recomposer = Recomposer(scope.coroutineContext)
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                AgentAppTheme(
                    appearance = AppearanceSettings(themeMode = if (dark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT, progressiveBlurEnabled = false),
                    provideGlassHost = true,
                ) {
                    CompositionLocalProvider(LocalSquircleEnabled provides false) {
                        T3UpdateDialog(
                            show = true,
                            release = AppLatestRelease("3.0.0", "https://example.invalid/update", notes = "更新条目\n".repeat(100), source = AppUpdateSource.T3, mandatory = mandatory),
                            currentVersion = "2.9.6",
                            onPostpone = { postponed = true },
                        )
                    }
                }
            }
            activity.setContentView(view)
            val decor = activity.window.decorView
            val metrics = activity.resources.displayMetrics
            repeat(75) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                fun force(current: View) {
                    current.forceLayout()
                    if (current is ViewGroup) repeat(current.childCount) { force(current.getChildAt(it)) }
                }
                force(decor)
                decor.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY))
                decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
            }
            val nodes = nodes(decor)
            val actions = nodes.filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Button }
            val action = actions.single { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == activity.getString(R.string.maple_t3_update_now) } }
            val card = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "t3-version-card" }
            assertEquals(if (mandatory) 1 else 2, actions.size)
            if (!mandatory) {
                val later = actions.single { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == activity.getString(R.string.maple_t3_update_later) }
                }
                assertTrue(later.boundsInRoot.bottom <= metrics.heightPixels)
                assertTrue(later.boundsInRoot.height >= metrics.density * 48)
                assertTrue(later.config[SemanticsActions.OnClick].action?.invoke() == true)
                assertTrue(postponed)
            }
            assertTrue("Version card must be laid out", card.boundsInRoot.width > metrics.density * 200)
            assertEquals("Update action spans the dialog", card.boundsInRoot.width, action.boundsInRoot.width, 1f)
            assertTrue("Update action remains reachable", action.boundsInRoot.bottom <= metrics.heightPixels)
            assertTrue("Update action keeps a 48dp touch target", action.boundsInRoot.height >= metrics.density * 48)
            System.getProperty("maple.screenshots.dir")?.let { path ->
                val directory = File(path).apply { mkdirs() }
                val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                try {
                    decor.draw(Canvas(bitmap))
                    val variant = if (!mandatory) "optional" else if (dark) "dark" else "light"
                    File(directory, "t3-update-$variant.png").outputStream().use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { bitmap.recycle() }
            }
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
        }
    }

    private fun nodes(root: View): List<SemanticsNode> = buildList {
        fun visit(view: View) {
            if (view is AbstractComposeView) view.getChildAt(0)?.let { child ->
                val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                val node = owner.javaClass.getMethod("getRootSemanticsNode").invoke(owner) as SemanticsNode
                fun collect(current: SemanticsNode) { add(current); current.children.forEach(::collect) }
                collect(node)
            }
            if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
        }
        visit(root)
    }
}
