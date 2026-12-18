package io.github.mangi.eta.ui.screenshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountGroup
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleAccountUser
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.screens.imagegen.ImageGenMapleSection
import io.github.mangi.eta.ui.screens.imagegen.ImageGenMapleStore
import java.io.File
import java.time.Duration
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled

/** Opt-in layout capture of the real image-connection controls, without online requests. */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = EtaApp::class,
    sdk = [36],
    qualifiers = "zh-rCN-w392dp-h850dp-xxhdpi",
    shadows = [SoftwareRuntimeShaderSupportShadow::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class MapleImageGenScreenshotTest {
    @Test
    fun captureImageConnectionInLightAndDark() {
        val output = System.getProperty("maple.screenshots.dir")?.takeIf(String::isNotBlank)?.let(::File)
        assumeTrue("set -Pmaple.screenshots.dir=<dir> to render screenshots", output != null)
        val directory = requireNotNull(output).apply { mkdirs() }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply {
            get().setTheme(R.style.Theme_Eta)
        }.setup().visible()
        val activity = controller.get()
        val looper = shadowOf(Looper.getMainLooper())
        val models = listOf("gpt-image-2.6-flare", "gpt-image-2.5-flare").map { Model(it, it, it) }
        val groups = listOf(MapleAccountGroup("image-fixture", "", 1.0, label = "Free 生图 超分"))
        val account = MapleAccountState.SignedIn(
            user = MapleAccountUser(7, "fixture", "Maple", "fixture@example.invalid", "chat", 0, 0, 0),
            status = MapleServiceStatus.Default,
            groups = groups,
            selectedGroup = "chat",
            connection = null,
            connectionError = null,
            refreshing = false,
            refreshError = null,
        )
        var dark by mutableStateOf(false)
        var rendered: Boolean? = null
        var store: ImageGenMapleStore? = null
        try {
            activity.setContent {
                key(dark) {
                    val currentDark = dark
                    val scope = rememberCoroutineScope()
                    val state = remember {
                        ImageGenMapleStore(
                            scope,
                            readModels = { MapleResult.Success(models) },
                            onConnected = { error("Screenshot must not connect an account") },
                        ).also { it.prepare(MapleSessionIdentity(7, 1), groups, "image-fixture", models.first().modelId) }
                    }
                    AgentAppTheme(
                        appearance = AppearanceSettings(
                            themeMode = if (currentDark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT,
                            progressiveBlurEnabled = false,
                        ),
                    ) {
                        CompositionLocalProvider(LocalSquircleEnabled provides false) {
                            ScaffoldPage(title = stringResource(R.string.image_gen_settings_title), onBack = {}) {
                                item { ImageGenMapleSection(account, state, onOpenAccount = {}) }
                            }
                            SideEffect { rendered = currentDark; store = state }
                        }
                    }
                }
            }
            for (darkMode in listOf(false, true)) {
                dark = darkMode
                repeat(80) {
                    Snapshot.sendApplyNotifications()
                    looper.idleFor(Duration.ofMillis(16))
                    val metrics = activity.resources.displayMetrics
                    activity.window.decorView.apply {
                        measure(
                            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
                        )
                        layout(0, 0, metrics.widthPixels, metrics.heightPixels)
                    }
                }
                assertTrue("Image controls did not finish loading", rendered == darkMode && store?.canConnect == true)
                val decor = activity.window.decorView
                val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                try {
                    decor.draw(Canvas(bitmap))
                    File(directory, "imagegen-maple-${if (darkMode) "dark" else "light"}.png").outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
