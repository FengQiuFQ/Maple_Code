package io.github.mangi.eta.ui.screenshots

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.overlay.AgentOverlayPhase
import io.github.mangi.eta.agent.overlay.AgentOverlayState
import io.github.mangi.eta.agent.overlay.ui.AgentOverlayGlow
import io.github.mangi.eta.agent.overlay.ui.ScreenCornerRadii
import io.github.mangi.eta.agent.phone.GlowPalette
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle
import io.github.mangi.eta.agent.phone.MapleDiveSettings
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.phone.connectMapleDiveAccessibility
import io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase
import io.github.mangi.eta.agent.voice.ui.EtaSpeechState
import io.github.mangi.eta.agent.voice.ui.MapleDiveCaption
import io.github.mangi.eta.agent.voice.ui.MapleDiveComposer
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.components.chat.MapleDiveStartSheet
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.screens.phone.MapleDiveScreen
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowSettings
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Opt-in captures of the single-line input, floating captions, launcher, and settings. */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = EtaApp::class,
    sdk = [36],
    qualifiers = "zh-rCN-w392dp-h850dp-xhdpi",
    shadows = [SoftwareRuntimeShaderSupportShadow::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class MapleDiveScreenshotTest {
    private enum class Panel(val fileName: String) {
        Input("input"), Draft("input-long"), CollapsedEmpty("collapsed-empty"), CollapsedLong("collapsed-long"),
        Markdown("markdown"), CollapsedMic("collapsed-mic"),
        Listening("listening"), Recognizing("recognizing"), Running("running"), Steering("steering"), NoVoice("voice-off"),
        FocusFlag("focus-flag"), CaptionOnly("caption-only"), CaptionInput("caption-input"), LongCaption("caption-long"),
        Clear("caption-clear"), Charcoal("caption-charcoal"), Paused("caption-paused"), GlowOff("caption-no-glow"),
        Start("start"), Settings("settings"),
    }

    private data class Scene(
        val panel: Panel,
        val width: Int,
        val dark: Boolean,
        val scale: Float = 1f,
        val showInput: Boolean = true,
    ) {
        val topInput: Boolean get() = width == 392
        val caption: String? get() = when (panel) {
            Panel.Markdown -> "## 搜索结果\n\n- **北京**：晴\n- *上海*：多云\n- [详情](https://example.test)"
            Panel.LongCaption -> LONG_CAPTION
            Panel.Charcoal -> "MapleDive 🍁\n路线已整理。\n下一站：图书馆。"
            Panel.Clear, Panel.Paused, Panel.GlowOff, Panel.CaptionOnly, Panel.CaptionInput -> CAPTION
            else -> null
        }
        val style: MapleDiveCaptionStyle get() = when (panel) {
            Panel.Clear -> MapleDiveCaptionStyle(
                ink = MapleDiveCaptionStyle.Ink.WHITE, paper = MapleDiveCaptionStyle.Paper.TRANSPARENT,
                outline = MapleDiveCaptionStyle.Outline.BOLD,
            )
            Panel.Charcoal -> MapleDiveCaptionStyle(
                ink = MapleDiveCaptionStyle.Ink.WHITE, paper = MapleDiveCaptionStyle.Paper.CHARCOAL,
                size = MapleDiveCaptionStyle.Size.EXTRA_LARGE,
            )
            Panel.Settings -> if (!showInput) MapleDiveCaptionStyle(
                ink = MapleDiveCaptionStyle.Ink.NAVY, paper = MapleDiveCaptionStyle.Paper.MIST,
                outline = MapleDiveCaptionStyle.Outline.FINE, size = MapleDiveCaptionStyle.Size.LARGE,
            ) else MapleDiveCaptionStyle()
            else -> MapleDiveCaptionStyle()
        }
        val fileName: String get() {
            val mode = if (panel == Panel.Start || panel == Panel.Settings) {
                if (showInput) "-input-on-${if (topInput) "top" else "bottom"}" else "-input-off"
            } else ""
            return "maple-dive-${panel.fileName}$mode-${if (dark) "dark" else "light"}-$width"
        }
    }

    @Test
    fun captureInputCaptionsLauncherAndSettingsAcrossThemesAndCompactWidths() {
        val output = System.getProperty("maple.screenshots.dir")?.takeIf(String::isNotBlank)?.let(::File)
        assumeTrue("set -Pmaple.screenshots.dir=<dir> to render screenshots", output != null)
        val directory = requireNotNull(output).apply { mkdirs() }
        assertTrue("Screenshot output directory is missing", directory.isDirectory)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply {
            get().setTheme(R.style.Theme_Eta)
        }.setup().visible()
        val activity = controller.get()
        val decor = activity.window.decorView
        val looper = shadowOf(Looper.getMainLooper())
        val previousSettings = MapleDiveSettingsStore.current(activity)
        runBlocking {
            val model = Model(id = "dive-model", modelId = "deepseek-v4-pro", displayName = "DeepSeek", reasoning = true)
            val provider = ProviderRepository.addProvider(OpenAiCompatibleProviderSetting(
                id = "dive-fixture", name = "DeepSeek",
                baseUrl = "https://api.deepseek.com", models = listOf(model),
            ))
            SettingsDataStore.setSelection(provider.id, model.id)
        }
        val scenes = Panel.entries.flatMap { panel ->
            val variants = listOf(Scene(panel, 392, false), Scene(panel, 392, true),
                Scene(panel, 320, false, 1.4f), Scene(panel, 320, true, 1.4f))
            if (panel == Panel.Start || panel == Panel.Settings) {
                variants.flatMap { listOf(it, it.copy(showInput = false)) }
            } else variants
        }
        var scene by mutableStateOf(scenes.first())
        var rendered: Scene? = null
        var composerBounds: Rect? = null
        var expanding by mutableStateOf(false)
        var inputActivations = 0
        var keyboardRequested = false
        var micActivations = 0
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContent(parent = recomposer) {
                val current = scene
                key(current) {
                    val configuration = Configuration(LocalConfiguration.current).apply {
                        screenWidthDp = current.width
                        screenHeightDp = 850
                    }
                    CompositionLocalProvider(
                        LocalConfiguration provides configuration,
                        LocalDensity provides Density(2f, current.scale),
                        LocalSquircleEnabled provides false,
                    ) {
                        AgentAppTheme(
                            appearance = AppearanceSettings(
                                themeMode = if (current.dark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT,
                                progressiveBlurEnabled = false,
                            ),
                            provideGlassHost = true,
                        ) {
                            Box(
                                modifier = Modifier.width(current.width.dp).fillMaxHeight()
                                    .background(MiuixTheme.colorScheme.background)
                                    .onGloballyPositioned { rendered = current },
                            ) {
                                if (current.caption != null || current.panel == Panel.Running || current.panel == Panel.Steering) {
                                    AgentOverlayGlow(
                                        state = if (current.panel == Panel.Paused) AgentOverlayState.Initial.copy(
                                            phase = AgentOverlayPhase.PAUSED,
                                        ) else AgentOverlayState.Initial,
                                        corners = ScreenCornerRadii(56f, 56f, 56f, 56f),
                                        edgeBeam = current.panel != Panel.GlowOff,
                                        palette = when (current.panel) {
                                            Panel.Charcoal -> GlowPalette.SUNSET
                                            Panel.Clear -> GlowPalette.OCEAN
                                            Panel.LongCaption -> GlowPalette.LILAC
                                            else -> GlowPalette.AURORA
                                        },
                                        brightness = if (current.panel == Panel.LongCaption) 0.4f else 1f,
                                    )
                                }
                                when (current.panel) {
                                    Panel.Start -> MapleDiveStartSheet(show = true, onStart = {}, onDismiss = {})
                                    Panel.Settings -> MapleDiveScreen(context = LocalContext.current, onBack = {}, onOpenConnection = {})
                                    else -> Box(
                                        modifier = Modifier.fillMaxSize().padding(vertical = MapleDimens.PageTopSpacing),
                                        contentAlignment = Alignment.TopCenter,
                                    ) {
                                        val bottom = current.panel == Panel.CaptionInput && !current.topInput
                                        current.caption?.let { text ->
                                            val extra = if (current.panel == Panel.CaptionInput && !bottom)
                                                MapleDimens.ButtonHeight else 0.dp
                                            Box(Modifier.padding(top = MapleDimens.CardContentPadding + extra)) {
                                                MapleDiveCaption(text, complete = false, appearance = current.style, onExpired = {})
                                            }
                                        }
                                        if (current.caption == null || current.panel == Panel.CaptionInput) {
                                            Box(Modifier.align(if (bottom) Alignment.BottomCenter else Alignment.TopCenter)
                                                .onGloballyPositioned { composerBounds = it.boundsInRoot() }) {
                                                val phase = when (current.panel) {
                                                    Panel.Listening, Panel.CollapsedMic -> EtaSpeechPhase.LISTENING
                                                    Panel.Recognizing -> EtaSpeechPhase.RECOGNIZING
                                                    else -> EtaSpeechPhase.IDLE
                                                }
                                                MapleDiveComposer(
                                                    input = rememberTextFieldState(
                                                        initialText = when (current.panel) {
                                                            Panel.Draft -> LONG_INPUT
                                                            Panel.Steering -> "只填入，不要提交"
                                                            else -> ""
                                                        },
                                                    ),
                                                    expanded = expanding || current.panel !in listOf(Panel.CollapsedEmpty, Panel.CollapsedLong, Panel.CollapsedMic),
                                                    lastInput = if (current.panel == Panel.CollapsedEmpty) "" else LONG_INPUT,
                                                    speech = EtaSpeechState(phase = phase),
                                                    speechLevel = 0.68f,
                                                    running = current.panel == Panel.Running || current.panel == Panel.Steering,
                                                    recognitionEnabled = current.panel != Panel.NoVoice,
                                                    focusInput = current.panel == Panel.FocusFlag || current.panel == Panel.Steering,
                                                    onExpand = { focus -> inputActivations++; keyboardRequested = focus },
                                                    onCollapse = {},
                                                    onSubmit = {},
                                                    onMic = { micActivations++ },
                                                    onStop = {},
                                                    onClose = {},
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            for (next in scenes) {
                val accessibility = if (next.panel == Panel.Start && !next.dark) connectMapleDiveAccessibility() else null
                ShadowSettings.setCanDrawOverlays(next.width == 392)
                MapleDiveSettingsStore.update(activity) {
                    MapleDiveSettings(topInput = next.topInput, showInput = next.showInput,
                        caption = next.style, edgeGlow = next.showInput)
                }
                scene = next
                inputActivations = 0
                keyboardRequested = false
                micActivations = 0
                composerBounds = null
                val width = next.width * 2
                val height = 850 * 2
                fun advanceFrame() {
                    Snapshot.sendApplyNotifications()
                    looper.idle()
                    looper.idleFor(Duration.ofMillis(16))
                    clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    decor.measure(
                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                    )
                    decor.layout(0, 0, width, height)
                }
                repeat(if (next.caption != null) 160 else 40) { frame ->
                    advanceFrame()
                    if (next.width == 392 && frame < 72 && frame % 2 == 0 &&
                        (next.panel == Panel.CaptionOnly && !next.dark || next.panel == Panel.CaptionInput && next.dark)) {
                        val frames = File(directory, "frames").apply { mkdirs() }
                        capture(decor, File(frames, "${next.panel}-$frame.png"), height = 320)
                    }
                }
                assertEquals("Scene did not finish composing", next, rendered)
                if (next.panel == Panel.Settings) {
                    // 档位由后台读取模型后投影，虚拟的帧时钟不会推进数据库线程。
                    val defaultEffort = activity.getString(R.string.maple_chat_effort_name_default)
                    val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
                    while (!requireNotNull(findRoot(decor)).semanticsOwner.unmergedRootSemanticsNode.hasText(defaultEffort) &&
                        System.nanoTime() < deadline) {
                        Thread.sleep(5)
                        advanceFrame()
                    }
                    repeat(30) { advanceFrame() }
                }
                val captionText = if (next.panel == Panel.Markdown) "搜索结果\n• 北京：晴\n• 上海：多云\n• 详情" else next.caption
                if (next.panel == Panel.Markdown) {
                    val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
                    while (!requireNotNull(findRoot(decor)).semanticsOwner.unmergedRootSemanticsNode.hasText(requireNotNull(captionText))
                        && System.nanoTime() < deadline) {
                        Thread.sleep(5)
                        advanceFrame()
                    }
                }
                capture(decor, File(directory, "${next.fileName}.png"))
                val root = requireNotNull(findRoot(decor)).semanticsOwner.unmergedRootSemanticsNode
                captionText?.let { text ->
                    val node = root.textNode(text)
                    val layout = node.layoutResult()
                    assertEquals("Full answer should be visible on $next", layout.size.height.toFloat(), node.boundsInRoot.height, 2f)
                    assertFalse("Caption truncated on $next", layout.hasVisualOverflow)
                    composerBounds?.let { bar ->
                        assertTrue("Caption overlaps input bar on $next",
                            if (next.topInput) bar.bottom <= node.boundsInRoot.top else bar.top >= node.boundsInRoot.bottom)
                    }
                }
                when (next.panel) {
                    Panel.Start, Panel.Settings -> {
                        assertTrue("MapleDive contains a phone control entry: $next",
                            !root.hasText(activity.getString(R.string.maple_phone_ui_title)))
                        root.textNode(activity.getString(R.string.maple_dive_show_input))
                        assertEquals("Position should follow input visibility: $next", next.showInput,
                            root.hasText(activity.getString(R.string.maple_dive_top_input)))
                        if (next.showInput) root.textNode(activity.getString(
                            if (next.topInput) R.string.maple_dive_position_top else R.string.maple_dive_position_bottom,
                        ))
                        if (next.panel == Panel.Start) {
                            assertTrue(!root.hasText(activity.getString(R.string.maple_dive_caption_ink)))
                            assertTrue(!root.hasText(activity.getString(R.string.maple_dive_glow_enabled)))
                            root.textNode(activity.getString(R.string.maple_dive_start))
                            assertEquals(next.dark, root.hasText(activity.getString(R.string.maple_phone_mode_row_a11y)))
                            assertEquals("Permissions should follow system state", next.width != 392,
                                root.hasText(activity.getString(R.string.maple_dive_overlay_permission)))
                        } else {
                            val firstPreview = root.textNode(activity.getString(R.string.maple_dive_caption_preview))
                            val firstGroup = root.textNode(activity.getString(R.string.maple_dive_group_input))
                            root.textNode(activity.getString(R.string.maple_dive_group_reasoning))
                            root.textNode(activity.getString(R.string.maple_dive_reasoning_summary))
                            root.textNode(activity.getString(R.string.maple_chat_effort_name_default))
                            assertTrue("Preview obscured first group on $next",
                                firstPreview.boundsInRoot.bottom < firstGroup.boundsInRoot.top)
                            root.textNode(activity.getString(R.string.maple_dive_caption_ink))
                            root.textNode(activity.getString(R.string.maple_dive_caption_outline))
                            root.textNode(activity.getString(R.string.maple_dive_caption_paper))
                            root.textNode(activity.getString(R.string.maple_dive_caption_size))
                            root.textNode(activity.getString(R.string.maple_dive_caption_reset))
                            root.textNode(activity.getString(R.string.maple_dive_glow_enabled))
                            assertEquals(next.showInput, root.hasText(activity.getString(R.string.maple_dive_glow_palette)))
                            assertEquals(next.showInput, root.hasText(activity.getString(R.string.maple_dive_glow_brightness)))
                            root.textNode(activity.getString(R.string.maple_dive_artseek_enabled))
                            root.textNode(activity.getString(R.string.maple_phone_ui_connection))
                            val scroll = root.nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollBy)?.action }
                            // 按可见窗口分段滚动。大字体下，开关和最底部的连接项不在同一屏。
                            for (step in 1..6) {
                                assertTrue(scroll(0f, height / 4f))
                                repeat(45) { advanceFrame() }
                                val switch = root.textNode(activity.getString(R.string.maple_dive_glow_enabled)).boundsInRoot
                                if (switch.top > firstPreview.boundsInRoot.bottom && switch.bottom < height - 40) break
                            }
                            capture(decor, File(directory, "glow-${next.fileName}.png"))
                            val preview = root.textNode(activity.getString(R.string.maple_dive_caption_preview)).boundsInRoot
                            val toggle = root.textNode(activity.getString(R.string.maple_dive_glow_enabled)).boundsInRoot
                            assertTrue("Preview scrolled away or obscured the switch: $next $preview $toggle",
                                preview.height > 0f && toggle.height > 0f && preview.bottom < toggle.top)
                            repeat(2) {
                                assertTrue(scroll(0f, height.toFloat()))
                                repeat(60) { advanceFrame() }
                            }
                            val connection = root.textNode(activity.getString(R.string.maple_phone_ui_connection)).boundsInRoot
                            assertTrue("Connection settings unreachable: $next $connection",
                                connection.height > 0f && connection.top > preview.bottom)
                            capture(decor, File(directory, "${next.fileName}-scrolled.png"))
                            if (!next.showInput) {
                                val reset = root.textNode(activity.getString(R.string.maple_dive_caption_reset))
                                generateSequence(reset) { it.parent }.first { it.config.contains(SemanticsActions.OnClick) }.click()
                                // 写入发生在 IO 线程，虚拟帧数不是它的完成信号。
                                val deadline = System.nanoTime() + 3_000_000_000L
                                while (MapleDiveSettingsStore.current(activity).caption != MapleDiveCaptionStyle() &&
                                    System.nanoTime() < deadline) {
                                    advanceFrame()
                                    Thread.yield()
                                }
                                val current = MapleDiveSettingsStore.current(activity)
                                assertEquals(MapleDiveCaptionStyle(), current.caption)
                                assertTrue(!current.showInput && !current.edgeGlow)
                            }
                        }
                    }
                    Panel.Markdown, Panel.CaptionOnly, Panel.LongCaption, Panel.Charcoal, Panel.Clear, Panel.Paused, Panel.GlowOff -> {
                        assertTrue("Caption-only mode contains an input bar", composerBounds == null)
                        assertTrue("Caption-only mode exposes an editable field", root.editableNodes().isEmpty())
                    }
                    else -> {
                        val bounds = requireNotNull(composerBounds)
                        val maximumWidth = (next.width - MapleDimens.PageHorizontal.value * 2) * 2
                        assertTrue("Input exceeds the viewport: $next $bounds", bounds.width <= maximumWidth + 1f)
                        assertTrue("Input is no longer one flat row: $next $bounds", bounds.height <= MapleDimens.ButtonHeight.value * 2 + 1f)
                        assertEquals("Input requested focus without a tap", 0, inputActivations)
                        assertTrue("Input took focus without a tap", root.editableNodes().none {
                            it.config.getOrNull(SemanticsProperties.Focused) == true
                        })
                        if (next.panel == Panel.Running) {
                            root.describedNode(activity.getString(R.string.maple_dive_composer_stop))
                            assertTrue("Running input did not collapse", root.editableNodes().isEmpty())
                            assertTrue("Running input contains a close action", !root.hasDescription(activity.getString(R.string.maple_dive_composer_close)))
                            assertEquals(1, root.textNode(LONG_INPUT).layoutResult().lineCount)
                            requireNotNull(root.textNode(LONG_INPUT).parent).click()
                            assertEquals(1, inputActivations)
                            assertTrue(keyboardRequested)
                        } else if (next.panel == Panel.Steering) {
                            val send = root.describedNode(activity.getString(R.string.maple_dive_composer_send))
                            val stop = root.describedNode(activity.getString(R.string.maple_dive_composer_stop))
                            val editor = root.editableNodes().single()
                            assertTrue(editor.boundsInRoot.right <= send.boundsInRoot.left + 1f)
                            assertTrue(send.boundsInRoot.right <= stop.boundsInRoot.left + 1f)
                            assertTrue(!root.hasDescription(activity.getString(R.string.maple_dive_composer_close)))
                        } else {
                            val close = root.describedNode(activity.getString(R.string.maple_dive_composer_close))
                            assertTrue("Close button was clipped: $next", close.boundsInRoot.width >= MapleDimens.CommandRowHeight.value * 2 - 1)
                            when (next.panel) {
                                Panel.CollapsedEmpty -> {
                                    assertTrue("Collapsed brand did not wrap content", bounds.width < maximumWidth)
                                    val label = root.textNode(activity.getString(R.string.maple_dive_title))
                                    assertEquals(close.boundsInRoot.center.y, label.boundsInRoot.center.y, 1f)
                                    val keyboard = root.describedNode(activity.getString(R.string.maple_dive_composer_edit))
                                    val mic = root.describedNode(activity.getString(R.string.maple_dive_composer_speech_start))
                                    assertTrue(label.boundsInRoot.right <= keyboard.boundsInRoot.left)
                                    assertTrue(keyboard.boundsInRoot.right <= mic.boundsInRoot.left)
                                    assertTrue(mic.boundsInRoot.right <= close.boundsInRoot.left)
                                    mic.click()
                                    assertEquals(1, micActivations)
                                    keyboard.click()
                                    assertTrue(keyboardRequested)
                                    val frames = File(directory, "composer").apply { mkdirs() }
                                    var last = bounds
                                    fun transition(open: Boolean, count: Int, phase: String) {
                                        expanding = open
                                        repeat(count) { frame ->
                                            advanceFrame()
                                            findRoot(decor)?.measureAndLayoutForTest()
                                            val bar = requireNotNull(composerBounds)
                                            assertEquals(bounds.center.x, bar.center.x, 1f)
                                            assertEquals(bounds.height, bar.height, 0f)
                                            assertTrue("Unexpected width: $phase/$frame $bar", bar.width in bounds.width..maximumWidth + 1f)
                                            assertTrue("Width jumped: $last -> $bar", kotlin.math.abs(bar.width - last.width) < maximumWidth / 3)
                                            if (count == 40) {
                                                assertTrue("Reversed: $phase/$frame", if (open) bar.width >= last.width else bar.width <= last.width)
                                            }
                                            if (next.width == 392 && next.dark && frame < 24) {
                                                capture(decor, File(frames, "$phase-$frame.png"), height = 140)
                                            }
                                            last = bar
                                        }
                                    }
                                    transition(true, 40, "open")
                                    assertEquals(maximumWidth, last.width, 1f)
                                    transition(false, 40, "close")
                                    assertEquals(bounds.width, last.width, 1f)
                                    transition(true, 6, "tap")
                                    transition(false, 4, "reverse")
                                    transition(true, 38, "reopen")
                                    assertEquals(maximumWidth, last.width, 1f)
                                    expanding = false
                                }
                                Panel.CollapsedMic -> {
                                    root.describedNode(activity.getString(R.string.maple_dive_composer_speech_finish)).click()
                                    assertEquals(1, micActivations)
                                    assertTrue(root.editableNodes().isEmpty())
                                    assertTrue(!root.hasText(LONG_INPUT))
                                }
                                Panel.CollapsedLong -> {
                                    val text = root.textNode(LONG_INPUT)
                                    assertEquals("Collapsed text wrapped", 1, text.layoutResult().lineCount)
                                    assertTrue("Collapsed text overlaps close", text.boundsInRoot.right <= close.boundsInRoot.left + 1f)
                                }
                                Panel.Input, Panel.Draft, Panel.NoVoice, Panel.CaptionInput -> {
                                    root.describedNode(activity.getString(R.string.maple_dive_composer_edit)).click()
                                    assertEquals("Input did not request explicit activation", 1, inputActivations)
                                    if (next.panel == Panel.Draft || next.panel == Panel.NoVoice) {
                                        assertTrue("Voice action replaced a draft or ignored the setting",
                                            !root.hasDescription(activity.getString(R.string.maple_dive_composer_speech_start)))
                                    }
                                }
                                Panel.Listening -> root.describedNode(activity.getString(R.string.maple_dive_composer_speech_finish))
                                Panel.Recognizing -> root.textNode(activity.getString(R.string.maple_dive_composer_speech_recognizing))
                                else -> Unit
                            }
                        }
                    }
                }
                accessibility?.destroy()
            }
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            MapleDiveSettingsStore.update(activity) { previousSettings }
            looper.idle()
        }
    }

    private fun capture(view: View, file: File, height: Int = view.height) {
        val bitmap = Bitmap.createBitmap(view.width, height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bitmap))
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun findRoot(view: View): ViewRootForTest? {
        if (view is ViewRootForTest) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findRoot(view.getChildAt(index))?.let { return it }
        return null
    }

    private fun SemanticsNode.nodes(): Sequence<SemanticsNode> = sequence {
        yield(this@nodes)
        children.forEach { yieldAll(it.nodes()) }
    }

    private fun SemanticsNode.editableNodes(): List<SemanticsNode> = nodes().filter {
        it.config.contains(SemanticsProperties.EditableText)
    }.toList()

    private fun SemanticsNode.hasText(text: String): Boolean = nodes().any {
        it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == text } == true
    }

    private fun SemanticsNode.textNode(text: String): SemanticsNode = requireNotNull(nodes().firstOrNull {
        it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == text } == true
    }) { "Missing text: $text" }

    private fun SemanticsNode.hasDescription(description: String): Boolean = nodes().any {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
    }

    private fun SemanticsNode.describedNode(description: String): SemanticsNode = requireNotNull(nodes().firstOrNull {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
    }) { "Missing content description: $description" }

    private fun SemanticsNode.layoutResult(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        check(config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) == true)
        return results.single()
    }

    private fun SemanticsNode.click() = assertTrue(config[SemanticsActions.OnClick].action?.invoke() == true)

    private companion object {
        const val LONG_INPUT = "请帮我把刚才浏览的内容整理成清单，保留每条事项的来源和接下来需要完成的步骤"
        const val CAPTION = "找到了 🍁 右上角的星标可以收藏这篇文章，下次在收藏夹里看。"
        const val LONG_CAPTION = "路线已整理。\n从南门出发，\n沿河走到拱桥，\n过桥后向左转，\n图书馆就在右手边。"
    }
}
