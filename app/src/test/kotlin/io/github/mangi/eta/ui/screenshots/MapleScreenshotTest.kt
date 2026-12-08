package io.github.mangi.eta.ui.screenshots

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.ui.app.AgentAppRoot
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.app.RuntimeServiceTestHost
import io.github.mangi.eta.ui.preview.FakeAgentUiStates
import io.github.mangi.eta.ui.screens.account.MapleAccountScreen
import io.github.mangi.eta.ui.screens.providers.ModelProviderListScreen
import io.github.mangi.eta.ui.screens.settings.AboutScreen
import io.github.mangi.eta.ui.screens.settings.AppearanceSettingsScreen
import io.github.mangi.eta.ui.screens.settings.BackgroundRunSettingsScreen
import io.github.mangi.eta.ui.screens.settings.OpenSourceLicensesScreen
import io.github.mangi.eta.ui.screens.settings.SettingsScreen
import io.github.mangi.eta.ui.screens.settings.SystemEntrySettingsScreen
import io.github.mangi.eta.ui.screens.terminal.InstallLogScreen
import io.github.mangi.eta.ui.screens.terminal.LinuxEnvironmentScreen
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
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
import org.robolectric.util.ReflectionHelpers
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled

/**
 * 主要界面的明暗截图。没有真机和模拟器时用 Robolectric 原生图形渲染出位图，供评审和 PR 说明使用。
 *
 * 默认跳过；需要出图时运行：
 * `./gradlew :app:testDebugUnitTest --tests "*MapleScreenshotTest*" -Pmaple.screenshots.dir=<输出目录>`
 *
 * 渲染走软件画布：测试专用 shadow 将 MIUIX 的 Shader 能力标记为不可用，使用其软件回退。
 * 截图用于检查真实页面的布局、文字与明暗主题；硬件毛玻璃、阴影与 squircle 曲线仍需在设备上验收。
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
class MapleScreenshotTest {

    private enum class Surface(val fileName: String) {
        Home("01-home"),
        Settings("02-settings"),
        Account("03-account"),
        Providers("04-providers"),
        LinuxEnvironment("05-linux-environment"),
        InstallLog("06-install-log"),
        SystemEntry("07-system-entry"),
        BackgroundRun("08-background-run"),
        Appearance("09-appearance"),
        About("10-about"),
        Licenses("11-licenses"),
    }

    @Test
    fun captureMainSurfacesInLightAndDark() {
        val outputDir = System.getProperty(OUTPUT_PROPERTY)?.takeIf { it.isNotBlank() }?.let(::File)
        assumeTrue("set -P$OUTPUT_PROPERTY=<dir> to render screenshots", outputDir != null)
        val directory = requireNotNull(outputDir).apply { mkdirs() }
        assertFalse("Software screenshots must use MIUIX's non-Shader rendering path", isRuntimeShaderSupported())

        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply {
            get().setTheme(R.style.Theme_Eta)
        }.setup().visible()
        val activity = controller.get()
        val runtimeService = RuntimeServiceTestHost(activity.application)
        val looper = shadowOf(Looper.getMainLooper())
        val appInfo = activity.application.applicationInfo
        val previousLocaleConfig = ReflectionHelpers.getField<Int>(appInfo, "localeConfigRes")
        val onboardingPreferences = activity.getSharedPreferences("maple_onboarding", Context.MODE_PRIVATE)
        val hadOfferedPreference = onboardingPreferences.contains("offered")
        val previousOffered = onboardingPreferences.getBoolean("offered", false)

        var surface by mutableStateOf(Surface.Home)
        var dark by mutableStateOf(false)
        var renderedVariant: Pair<Surface, Boolean>? = null
        val failures = mutableListOf<String>()

        try {
            // 首页截图固定在主页，测试后恢复首次引导标记。
            onboardingPreferences.edit().putBoolean("offered", true).apply()
            // Robolectric 的 ApplicationInfo 未载入 Manifest 引用的语言资源。
            ReflectionHelpers.setField(appInfo, "localeConfigRes", R.xml.locales_config)
            activity.setContent {
                key(surface, dark) {
                    val currentSurface = surface
                    val currentDark = dark
                    AgentAppTheme(
                        appearance = AppearanceSettings(
                            themeMode = if (currentDark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT,
                            progressiveBlurEnabled = false,
                        ),
                    ) {
                        // SDK 36 支持 RuntimeShader API，但 Canvas(Bitmap) 仍是软件画布。
                        CompositionLocalProvider(LocalSquircleEnabled provides false) {
                            SurfaceContent(currentSurface, activity)
                            SideEffect { renderedVariant = currentSurface to currentDark }
                        }
                    }
                }
            }
            for (target in Surface.entries) {
                for (darkMode in listOf(false, true)) {
                    surface = target
                    dark = darkMode
                    val file = File(directory, "${target.fileName}-${if (darkMode) "dark" else "light"}.png")
                    runCatching {
                        if (target == Surface.InstallLog) {
                            val log = DependencyInstallStore.get(activity).log(installLogTarget)
                            val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
                            while (log.value == null && System.nanoTime() < deadline) {
                                looper.idle()
                                Thread.sleep(5)
                            }
                            check(log.value != null) { "Install log state did not finish loading" }
                        }
                        settle(activity, looper)
                        check(renderedVariant == (target to darkMode)) {
                            "Expected ${target.name} (dark=$darkMode), composed $renderedVariant"
                        }
                        capture(activity.window.decorView, file)
                    }.onFailure { failures += "${file.name}: ${it.stackTraceToString()}" }
                }
            }
        } finally {
            controller.pause().stop().destroy()
            runtimeService.close()
            ReflectionHelpers.setField(appInfo, "localeConfigRes", previousLocaleConfig)
            onboardingPreferences.edit().apply {
                if (hadOfferedPreference) putBoolean("offered", previousOffered) else remove("offered")
            }.apply()
        }
        File(directory, "failures.txt").writeText(failures.joinToString("\n"))
        assertTrue(
            "Screenshot rendering failed:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Composable
    private fun SurfaceContent(surface: Surface, activity: ComponentActivity) {
        when (surface) {
            Surface.Home -> AgentAppRoot()
            Surface.Settings -> SettingsScreen(context = activity, onNavigate = {}, onBack = {})
            Surface.Account -> MapleAccountScreen(onNavigate = {}, onBack = {})
            Surface.Providers -> ModelProviderListScreen(onNavigate = {}, onBack = {})
            Surface.LinuxEnvironment -> LinuxEnvironmentScreen(context = activity, onNavigate = {}, onBack = {})
            Surface.InstallLog -> InstallLogScreen(
                targetId = installLogTarget.value,
                onBack = {},
            )
            Surface.SystemEntry -> SystemEntrySettingsScreen(context = activity, onNavigate = {}, onBack = {})
            Surface.BackgroundRun -> BackgroundRunSettingsScreen(
                context = activity,
                permissionState = backgroundRunPermissionState,
                onOpenPermission = {},
                onNavigate = {},
                onBack = {},
            )
            Surface.Appearance -> AppearanceSettingsScreen(onBack = {})
            Surface.About -> AboutScreen(context = activity, onNavigate = {}, onBack = {})
            Surface.Licenses -> OpenSourceLicensesScreen(onBack = {})
        }
    }

    /** 推进约 1.2 秒的帧，让进入动画、异步加载与弹簧都落定。 */
    private fun settle(activity: ComponentActivity, looper: org.robolectric.shadows.ShadowLooper) {
        repeat(SETTLE_FRAMES) {
            // 显式发出状态通知，避免跨 Robolectric 测试类依赖全局通知协程的旧 Looper。
            Snapshot.sendApplyNotifications()
            looper.idleFor(Duration.ofMillis(16))
            measureAndLayout(activity.window.decorView, activity)
        }
        looper.idle()
        measureAndLayout(activity.window.decorView, activity)
    }

    private fun measureAndLayout(decor: View, activity: ComponentActivity) {
        val metrics = activity.resources.displayMetrics
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    private fun capture(decor: View, file: File) {
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        try {
            decor.draw(Canvas(bitmap))
            file.outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                    "PNG compression failed: ${file.name}"
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val OUTPUT_PROPERTY = "maple.screenshots.dir"
        const val SETTLE_FRAMES = 75

        val installLogTarget = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.BASE)

        val backgroundRunPermissionState = FakeAgentUiStates.permissionHealth.let { state ->
            val notification = state.items.single { it.id == "notification" }
            state.copy(
                items = state.items + notification.copy(id = "notifications") +
                    notification.copy(id = "notification_history"),
            )
        }
    }
}
