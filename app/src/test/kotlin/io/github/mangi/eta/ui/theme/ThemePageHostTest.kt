package io.github.mangi.eta.ui.theme

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.data.theme.ThemePageSlot
import io.github.mangi.eta.ui.components.maple.LocalMapleDarkTheme
import io.github.mangi.eta.ui.navigation.AppRoute
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.TextStyles
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.defaultTextStyles
import top.yukonga.miuix.kmp.theme.lightColorScheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class ThemePageHostTest {
    @Test
    fun samePolarityInheritsRootObjectsWithAndWithoutWallpaperOrPalettes() {
        val fixture = Fixture()
        try {
            fixture.mount()
            fixture.pump()
            val original = fixture.editAndScroll()
            assertPageState(original, fixture.page)
            assertRootTheme(fixture)

            fixture.pageDark = false
            fixture.pump()
            assertRootTheme(fixture)
            assertPageState(original, fixture.page)

            fixture.hasPalettes = false
            fixture.pump()
            assertRootTheme(fixture)
            assertPageState(original, fixture.page)

            fixture.hasPalettes = true
            fixture.pageDark = null
            fixture.pump()
            assertRootTheme(fixture)
            assertPageState(original, fixture.page)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun flippedThemeKeepsEditedTextAndScrollWhenMovingIntoAndOutOfTheRootTheme() {
        val fixture = Fixture()
        try {
            fixture.mount()
            fixture.pump()
            val original = fixture.editAndScroll()
            assertPageState(original, fixture.page)

            fixture.pageDark = true
            fixture.pump()
            assertNotSame(fixture.root.colors, fixture.page.theme.colors)
            assertNotSame(fixture.root.textStyles, fixture.page.theme.textStyles)
            assertEquals(darkColorScheme().background, fixture.page.theme.background)
            assertEquals(darkColorScheme().onBackground, fixture.page.theme.contentColor)
            assertEquals(fixture.accent, fixture.page.theme.primary)
            assertEquals(true, fixture.page.theme.dark)
            assertPageState(original, fixture.page)

            fixture.pageDark = false
            fixture.pump()
            assertRootTheme(fixture)
            assertPageState(original, fixture.page)

            fixture.pageDark = true
            fixture.pump()
            assertPageState(original, fixture.page)
            fixture.pageDark = null
            fixture.pump()
            assertRootTheme(fixture)
            assertPageState(original, fixture.page)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun rootModePaletteAndFontUpdatesReachBothPathsWithoutResettingContent() {
        val fixture = Fixture()
        try {
            fixture.pageDark = true
            fixture.mount()
            fixture.pump()
            val original = fixture.editAndScroll()
            assertPageState(original, fixture.page)

            fixture.accent = Color.Magenta
            fixture.fontFamily = FontFamily.Monospace
            fixture.fontSize = 21.sp
            fixture.pump()
            assertEquals(Color.Magenta, fixture.page.theme.primary)
            assertEquals(FontFamily.Monospace, fixture.page.theme.fontFamily)
            assertEquals(21.sp, fixture.page.theme.fontSize)
            assertEquals(darkColorScheme().background, fixture.page.theme.background)
            assertPageState(original, fixture.page)

            fixture.dark = true
            fixture.pump()
            assertRootTheme(fixture)
            assertEquals(true, fixture.page.theme.dark)
            assertEquals(darkColorScheme().background, fixture.page.theme.background)
            assertPageState(original, fixture.page)

            fixture.dark = false
            fixture.pageDark = false
            fixture.accent = Color.Cyan
            fixture.fontFamily = FontFamily.Serif
            fixture.fontSize = 19.sp
            fixture.pump()
            assertRootTheme(fixture)
            assertEquals(false, fixture.page.theme.dark)
            assertEquals(Color.Cyan, fixture.page.theme.primary)
            assertEquals(FontFamily.Serif, fixture.page.theme.fontFamily)
            assertEquals(19.sp, fixture.page.theme.fontSize)
            assertPageState(original, fixture.page)
        } finally {
            fixture.close()
        }
    }

    private fun assertRootTheme(fixture: Fixture) {
        assertSame(fixture.root.colors, fixture.page.theme.colors)
        assertSame(fixture.root.textStyles, fixture.page.theme.textStyles)
        assertEquals(fixture.root.contentColor, fixture.page.theme.contentColor)
        assertEquals(fixture.root.dark, fixture.page.theme.dark)
    }

    private fun assertPageState(original: PageObservation, current: PageObservation) {
        assertSame(original.token, current.token)
        assertSame(original.editor, current.editor)
        assertSame(original.scroll, current.scroll)
        assertEquals("edited draft", current.editor.text.toString())
        assertEquals(TextRange(2, 5), current.editor.selection)
        assertEquals(9, current.scroll.firstVisibleItemIndex)
        assertEquals(7, current.scroll.firstVisibleItemScrollOffset)
    }

    private data class ThemeObservation(
        val colors: Colors,
        val textStyles: TextStyles,
        val primary: Color,
        val background: Color,
        val contentColor: Color,
        val dark: Boolean,
        val fontFamily: FontFamily?,
        val fontSize: TextUnit,
    )

    private data class PageObservation(
        val theme: ThemeObservation,
        val token: Any,
        val editor: TextFieldState,
        val scroll: LazyListState,
    )

    private class Fixture {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frameClock = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        private val recomposer = Recomposer(scope.coroutineContext)
        var dark by mutableStateOf(false)
        var accent by mutableStateOf(Color.Blue)
        var fontFamily by mutableStateOf<FontFamily?>(null)
        var fontSize by mutableStateOf(17.sp)
        var pageDark by mutableStateOf<Boolean?>(null)
        var hasPalettes by mutableStateOf(true)
        lateinit var root: ThemeObservation
        lateinit var page: PageObservation

        fun mount() {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    val colors = if (dark) darkColorScheme(primary = accent) else lightColorScheme(primary = accent)
                    val textStyles = defaultTextStyles(main = TextStyle(fontFamily = fontFamily, fontSize = fontSize))
                    val palettes = if (hasPalettes) {
                        ThemeNeutralPalettes(
                            root = colors,
                            rootDark = dark,
                            other = if (dark) null else colors.withNeutralRolesFrom(darkColorScheme()),
                            textStyles = textStyles,
                        )
                    } else null
                    val wallpaper = pageDark?.let { pageIsDark ->
                        ThemeWallpaperSpec(
                            sources = ThemeWallpaperSources(emptyMap(), homeVideo = null, videoPoster = null),
                            opacity = 0.5f,
                            dim = 0f,
                            blurDp = 0f,
                            effects = null,
                            darkNeutrals = dark,
                            maxDimension = 1080,
                            isDark = dark,
                            pageStats = mapOf(
                                ThemePageSlot.SETTINGS to ThemeLumaStats(if (pageIsDark) 0.2f else 0.8f, 0f, 1f),
                            ),
                        )
                    }
                    MiuixTheme(colors = colors, textStyles = textStyles) {
                        CompositionLocalProvider(
                            LocalContentColor provides colors.onBackground,
                            LocalMapleDarkTheme provides dark,
                            LocalThemeNeutralPalettes provides palettes,
                            LocalThemeWallpaper provides wallpaper,
                        ) {
                            val rootTheme = currentTheme()
                            SideEffect { root = rootTheme }
                            ThemePageHost(AppRoute.Settings) {
                                val token = remember { Any() }
                                val editor = remember { TextFieldState("initial draft") }
                                val scroll = rememberLazyListState()
                                val theme = currentTheme()
                                SideEffect { page = PageObservation(theme, token, editor, scroll) }
                                Column(Modifier.fillMaxSize()) {
                                    BasicTextField(
                                        state = editor,
                                        modifier = Modifier.fillMaxWidth().height(48.dp),
                                        textStyle = theme.textStyles.main.copy(color = theme.contentColor),
                                    )
                                    LazyColumn(state = scroll, modifier = Modifier.weight(1f)) {
                                        // Keep the requested position away from the end at the 2400px viewport.
                                        // Otherwise a remeasure legitimately clamps the offset to the last page.
                                        items(128) { Spacer(Modifier.fillMaxWidth().height(40.dp)) }
                                    }
                                }
                            }
                        }
                    }
                }
            })
        }

        @Composable
        private fun currentTheme(): ThemeObservation {
            val colors = MiuixTheme.colorScheme
            val textStyles = MiuixTheme.textStyles
            return ThemeObservation(
                colors, textStyles, colors.primary, colors.background,
                LocalContentColor.current, LocalMapleDarkTheme.current,
                textStyles.main.fontFamily, textStyles.main.fontSize,
            )
        }

        fun editAndScroll(): PageObservation {
            page.editor.edit {
                replace(0, length, "edited draft")
                selection = TextRange(2, 5)
            }
            page.scroll.requestScrollToItem(9, 7)
            pump()
            return page
        }

        fun pump() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                val rootView = activity.window.decorView
                rootView.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                )
                rootView.layout(0, 0, 1080, 2400)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun close() {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
