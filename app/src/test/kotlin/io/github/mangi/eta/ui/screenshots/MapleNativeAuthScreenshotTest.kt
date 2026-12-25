package io.github.mangi.eta.ui.screenshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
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
import io.github.mangi.eta.data.account.MapleOAuthProvider
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.screens.account.MapleAccountLegalDialog
import io.github.mangi.eta.ui.screens.account.MapleAccountSignedOutContent
import io.github.mangi.eta.ui.screens.account.MapleAuthStore
import io.github.mangi.eta.ui.screens.account.MapleAuthTab
import io.github.mangi.eta.ui.screens.account.MapleStatusLoad
import io.github.mangi.eta.ui.screens.account.rememberMapleAuthFields
import java.io.File
import java.time.Duration
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled

/**
 * 人机验证与 GitHub 已开启时的真实原生表单，不发在线请求、不模拟验证或登录成功。
 *
 * 显式传入 -Pmaple.screenshots.dir=<dir> 时输出四张首屏图、两张使用规定弹窗和两张注册页滚动到底图。
 * 使用与 MapleScreenshotTest 相同的软件绘制回退，设备上的玻璃效果与触控另行验收。
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = EtaApp::class,
    sdk = [36],
    qualifiers = "zh-rCN-w392dp-h850dp-xxhdpi",
    shadows = [SoftwareRuntimeShaderSupportShadow::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class MapleNativeAuthScreenshotTest {

    private data class RenderedForm(
        val tab: MapleAuthTab,
        val dark: Boolean,
        val store: MapleAuthStore,
        val listState: LazyListState,
    )

    @Test
    fun captureNativeFormsWithHumanVerificationInLightAndDark() {
        val outputDir = System.getProperty(OUTPUT_PROPERTY)?.takeIf(String::isNotBlank)?.let(::File)
        assumeTrue("set -P$OUTPUT_PROPERTY=<dir> to render screenshots", outputDir != null)
        val directory = requireNotNull(outputDir).apply { mkdirs() }
        assertTrue("Screenshot output directory is missing", directory.isDirectory)
        assertFalse("Software screenshots must use MIUIX's non-Shader rendering path", isRuntimeShaderSupported())

        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply {
            get().setTheme(R.style.Theme_Eta)
        }.setup().visible()
        val activity = controller.get()
        val looper = shadowOf(Looper.getMainLooper())
        var tab by mutableStateOf(MapleAuthTab.SignIn)
        var dark by mutableStateOf(false)
        var showLegal by mutableStateOf(false)
        var rendered: RenderedForm? = null
        val failures = mutableListOf<String>()

        try {
            activity.setContent {
                key(tab, dark) {
                    val currentTab = tab
                    val currentDark = dark
                    AgentAppTheme(
                        appearance = AppearanceSettings(
                            themeMode = if (currentDark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT,
                            progressiveBlurEnabled = false,
                        ),
                        provideGlassHost = true,
                    ) {
                        CompositionLocalProvider(LocalSquircleEnabled provides false) {
                            NativeForm(currentTab, currentDark) { rendered = it }
                            MapleAccountLegalDialog(show = showLegal, onOpenLink = {}, linkError = null, onAgree = {})
                        }
                    }
                }
            }
            for (target in MapleAuthTab.entries) {
                for (darkMode in listOf(false, true)) {
                    tab = target
                    dark = darkMode
                    val prefix = if (target == MapleAuthTab.SignIn) "12-native-login" else "13-native-register"
                    val theme = if (darkMode) "dark" else "light"
                    val file = File(directory, "$prefix-$theme.png")
                    runCatching {
                        settle(activity, looper)
                        val form = requireNotNull(rendered) { "Native form did not compose" }
                        check(form.tab == target && form.dark == darkMode && form.store.tab == target) {
                            "Expected $target (dark=$darkMode), composed ${form.tab} (dark=${form.dark})"
                        }
                        check((form.store.status as? MapleStatusLoad.Ready)?.status == publicStatus) {
                            "Screenshot must retain the human-verification-enabled public configuration"
                        }
                        check(form.store.humanVerification == null && !form.store.busy) {
                            "Screenshot must show the untouched native form, not a verification or completed action"
                        }
                        capture(activity.window.decorView, file)
                        if (target == MapleAuthTab.Register) {
                            // 实际触摸滚动让 ScaffoldPage 的嵌套滚动同步折叠大标题。
                            scrollToBottom(activity, looper, form.listState)
                            capture(activity.window.decorView, File(directory, "$prefix-$theme-bottom.png"))
                        } else {
                            showLegal = true
                            settle(activity, looper)
                            capture(activity.window.decorView, File(directory, "$prefix-$theme-legal.png"))
                            showLegal = false
                        }
                    }.onFailure { failures += "${file.name}: ${it.stackTraceToString()}" }
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
        File(directory, "native-auth-failures.txt").writeText(failures.joinToString("\n"))
        assertTrue("Native auth screenshot rendering failed:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Composable
    private fun NativeForm(tab: MapleAuthTab, dark: Boolean, onComposed: (RenderedForm) -> Unit) {
        val scope = rememberCoroutineScope()
        val store = remember(tab, scope) {
            MapleAuthStore(
                scope = scope,
                initialTab = tab,
                readStatus = { MapleResult.Success(publicStatus) },
            )
        }
        val fields = rememberMapleAuthFields()
        val listState = rememberLazyListState()
        ScaffoldPage(
            title = stringResource(R.string.maple_route_account),
            onBack = {},
            listState = listState,
        ) {
            item(key = "native_account_content") {
                MapleAccountSignedOutContent(
                    store = store,
                    fields = fields,
                    linkError = null,
                    onOpenLink = { error("Screenshot must not open an external link") },
                    onNavigate = { error("Screenshot must not initiate account navigation") },
                )
            }
        }
        SideEffect { onComposed(RenderedForm(tab, dark, store, listState)) }
    }

    private fun scrollToBottom(activity: ComponentActivity, looper: ShadowLooper, listState: LazyListState) {
        val decor = activity.window.decorView
        repeat(MAX_SCROLL_SWIPES) {
            if (!listState.canScrollForward) return@repeat
            val downTime = SystemClock.uptimeMillis()
            val startY = decor.height * 0.8f
            val endY = decor.height * 0.25f
            fun send(action: Int, y: Float) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, decor.width * 0.5f, y, 0)
                try {
                    decor.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
                Snapshot.sendApplyNotifications()
                looper.idleFor(Duration.ofMillis(16))
                measureAndLayout(activity)
            }
            send(MotionEvent.ACTION_DOWN, startY)
            repeat(SWIPE_FRAMES) { frame ->
                send(MotionEvent.ACTION_MOVE, startY + (endY - startY) * (frame + 1) / SWIPE_FRAMES)
            }
            // 在终点停留后抬手，避免截图时尚处于快速惯性滚动。
            repeat(5) { send(MotionEvent.ACTION_MOVE, endY) }
            send(MotionEvent.ACTION_UP, endY)
            settle(activity, looper)
        }
        check(listState.canScrollBackward && !listState.canScrollForward) {
            "Registration form did not reach its bottom through touch scrolling"
        }
    }

    private fun settle(activity: ComponentActivity, looper: ShadowLooper) {
        repeat(SETTLE_FRAMES) {
            // Robolectric 重建主 Looper 后，全局快照通知协程可能仍绑定前一测试的 Looper。
            Snapshot.sendApplyNotifications()
            looper.idleFor(Duration.ofMillis(16))
            measureAndLayout(activity)
        }
        looper.idle()
        measureAndLayout(activity)
    }

    private fun measureAndLayout(activity: ComponentActivity) {
        val decor = activity.window.decorView
        val metrics = activity.resources.displayMetrics
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    private fun capture(decor: View, file: File) {
        check(decor.width > 0 && decor.height > 0) { "Screenshot viewport was not laid out" }
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        try {
            decor.draw(Canvas(bitmap))
            file.outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "PNG compression failed: ${file.name}" }
            }
            check(file.length() > 0L) { "Screenshot is empty: ${file.name}" }
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val OUTPUT_PROPERTY = "maple.screenshots.dir"
        const val SETTLE_FRAMES = 75
        const val SWIPE_FRAMES = 18
        const val MAX_SCROLL_SWIPES = 6

        val publicStatus = MapleServiceStatus.Default.copy(
            humanVerificationRequired = true,
            turnstileEnabled = true,
            oauthProviders = listOf(
                MapleOAuthProvider(
                    id = "github",
                    name = "GitHub",
                    clientId = "screenshot-public-client-id",
                    authorizationEndpoint = "https://github.com/login/oauth/authorize",
                    scope = "user:email",
                    sendsRedirectUri = false,
                ),
            ),
        )
    }
}
