package io.github.mangi.eta.ui.components.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionnaire
import io.github.mangi.eta.agent.question.UserQuestionOption
import io.github.mangi.eta.agent.question.UserQuestionSnapshot
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserQuestionDraftUi
import io.github.mangi.eta.ui.screenshots.SoftwareRuntimeShaderSupportShadow
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36], qualifiers = "zh-rCN-w392dp-h850dp-xxhdpi", shadows = [SoftwareRuntimeShaderSupportShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class UserQuestionCardTest {
    @Test fun lightCardKeepsNavigationSeparateFromConfirmation() = verify(dark = false)
    @Test fun darkCardKeepsNavigationSeparateFromConfirmation() = verify(dark = true)

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h850dp-xxhdpi")
    fun narrowCardShowsTheWholeLongQuestionAtTheMinimumSize() = verify(dark = false, longTitle = true)

    @Test fun largeSystemTextRemainsReadableAndWrapsInsteadOfTruncating() = verify(dark = true, longTitle = true, fontScale = 1.5f)

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h850dp-xxhdpi")
    fun eightQuestionTabsShareTheWholeNarrowRow() = verify(dark = false, longTitle = true, pageCount = 8)

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h850dp-xxhdpi")
    fun englishHintStaysOnOneLineWithDoubleSystemText() = verify(dark = false, longTitle = true, fontScale = 2f)

    private fun verify(dark: Boolean, longTitle: Boolean = false, fontScale: Float = 1f, pageCount: Int = 2) {
        val title = if (longTitle) "在兼顾离线访问、跨设备同步、数据导出以及后续维护成本的情况下，你希望第一版采用哪种实现方式，并优先支持哪些设备和使用场景？" else "你希望采用哪种技术路线？"
        val questions = listOf(
            UserQuestion("platform", title, listOf(
                UserQuestionOption("web", "网页应用 / PWA", "RUNTIME_ANSWER_WEB", "手机和电脑均可使用", recommended = true),
                UserQuestionOption("native", "原生应用", "RUNTIME_ANSWER_NATIVE", "优先集成 Android 系统能力"),
            )),
            UserQuestion("features", "第一版需要哪些功能？", listOf(
                UserQuestionOption("search", "内容检索", "RUNTIME_ANSWER_SEARCH"),
                UserQuestionOption("export", "数据导出", "RUNTIME_ANSWER_EXPORT"),
                UserQuestionOption("sync", "跨设备同步", "RUNTIME_ANSWER_SYNC"),
            ), multiSelect = true),
        )
        val request = UserQuestionnaire(questions + (3..pageCount).map { questions.first().copy(id = "question-$it") })
        val message = ToolActivityMessageUi("question-card", UserQuestion.TOOL_NAME, ToolActivityStatusUi.Running, "", UserQuestionSnapshot(request).encode())
        var draft by mutableStateOf(UserQuestionDraftUi())
        var confirmations = 0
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
                AgentAppTheme(appearance = AppearanceSettings(themeMode = if (dark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT, progressiveBlurEnabled = false)) {
                    CompositionLocalProvider(
                        LocalSquircleEnabled provides false,
                        LocalDensity provides Density(LocalDensity.current.density, fontScale),
                        LocalUserQuestionActions provides UserQuestionActions(
                            drafts = mapOf(message.id to draft), interactive = true,
                            onToggle = { _, questionId, optionId -> draft = draft.toggleOption(request, questionId, optionId) },
                            onCustomFocus = { _, questionId -> draft = draft.focusCustomAnswer(request, questionId) },
                            onCustomText = { _, questionId, text -> draft = draft.withCustomText(request, questionId, text) },
                            onNavigate = { _, questionId -> draft = draft.navigate(request, questionId) },
                            onConfirm = { _, _, _ -> confirmations++; draft = draft.copy(submitting = true) },
                        ),
                    ) {
                        Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background).verticalScroll(rememberScrollState())) {
                            UserQuestionCard(message)
                        }
                    }
                }
            }
            activity.setContentView(view)
            val decor = activity.window.decorView
            val metrics = activity.resources.displayMetrics
            fun settle() {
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
            }
            fun withText(text: String) = nodes(decor).single { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { value -> value.text == text } }
            fun click(text: String) {
                assertTrue(withText(text).config[SemanticsActions.OnClick].action!!.invoke())
                settle()
            }
            fun capture(stage: String) {
                val texts = nodes(decor).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
                assertFalse("The question card has no message preview action", texts.any { "查看发送内容" in it || "收起发送内容" in it })
                assertFalse("Preset runtime messages are not displayed as a preview", texts.any { "RUNTIME_ANSWER_" in it })
                val output = System.getProperty("maple.screenshots.dir")?.let(::File) ?: return
                output.mkdirs()
                val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                try {
                    decor.draw(Canvas(bitmap))
                    File(output, "question-${if (dark) "dark" else "light"}-${if (longTitle) "long" else "short"}-${fontScale}-${pageCount}pages-$stage.png").outputStream().use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { bitmap.recycle() }
            }
            settle()
            capture("single")
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(withText(title).config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
            val layout = layouts.single()
            // Compose 的语义结果保留原始样式；用实际字形尺寸验证 AutoSize 的最终字号。
            val reference = TextMeasurer(layout.layoutInput.fontFamilyResolver, layout.layoutInput.density, layout.layoutInput.layoutDirection).measure(
                text = title, style = layout.layoutInput.style.copy(fontSize = if (longTitle) 17.sp else 20.sp),
                constraints = layout.layoutInput.constraints,
            )
            assertEquals(reference.lineCount, layout.lineCount)
            assertEquals(reference.getBoundingBox(0).width, layout.getBoundingBox(0).width, 0.01f)
            assertEquals(reference.multiParagraph.height, layout.multiParagraph.height, 1f)
            assertEquals(fontScale, layout.layoutInput.density.fontScale, 0.01f)
            assertFalse("The full question must be visible", layout.hasVisualOverflow)
            assertEquals(title.length, layout.getLineEnd(layout.lineCount - 1))
            assertTrue("The title uses the full option width", withText(title).boundsInRoot.width >= withText("网页应用 / PWA").boundsInRoot.width - 1f)
            assertTrue("Long questions wrap past two lines at the readable minimum", !longTitle || layout.lineCount > 2)
            assertTrue(draft.answers.isEmpty())
            assertTrue(withText("网页应用 / PWA").boundsInRoot.height >= metrics.density * 48)
            assertTrue(withText("网页应用 / PWA").boundsInRoot.top >= withText(title).boundsInRoot.bottom)
            val hint = activity.getString(R.string.maple_question_custom_answer)
            val hintLayouts = mutableListOf<TextLayoutResult>()
            assertTrue(withText(hint).config[SemanticsActions.GetTextLayoutResult].action!!.invoke(hintLayouts))
            val hintLayout = hintLayouts.single()
            assertEquals("The complete hint is on one line", 1, hintLayout.lineCount)
            assertEquals(hint.length, hintLayout.getLineEnd(0))
            assertFalse("The hint fits without clipping", hintLayout.hasVisualOverflow)
            val tabs = (1..pageCount).map { index ->
                nodes(decor).single { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains(
                    activity.getString(R.string.maple_question_position, index, pageCount),
                ) }
            }
            tabs.forEach { tab ->
                assertEquals("Tabs divide the row equally", tabs.first().boundsInRoot.width, tab.boundsInRoot.width, 1f)
                assertEquals(tabs.first().boundsInRoot.top, tab.boundsInRoot.top, 1f)
                assertTrue(tab.boundsInRoot.height >= metrics.density * 48)
            }
            assertEquals("First tab starts at the full title edge", withText(title).boundsInRoot.left, tabs.first().boundsInRoot.left, 1f)
            assertEquals("Last tab ends at the full title edge", withText(title).boundsInRoot.right, tabs.last().boundsInRoot.right, 1f)
            fun focusInput() {
                val field = nodes(decor).single { it.config.contains(SemanticsActions.SetText) }
                assertTrue(field.config[SemanticsActions.RequestFocus].action!!.invoke())
                settle()
            }
            click("网页应用 / PWA")
            focusInput()
            assertTrue(draft.forQuestion("platform").selectedOptionIds.isEmpty())
            val input = nodes(decor).single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(input.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Manual details")))
            settle()
            val inputLayouts = mutableListOf<TextLayoutResult>()
            assertTrue(nodes(decor).single { it.config.contains(SemanticsActions.SetText) }.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(inputLayouts))
            assertTrue("Actual answers keep the normal theme text size", inputLayouts.single().layoutInput.style.fontSize.value >= 16f)
            assertEquals("Manual details", draft.forQuestion("platform").customText)
            if (pageCount > 2) return
            click("网页应用 / PWA")
            click(activity.getString(R.string.maple_question_next))
            assertEquals("features", draft.activeQuestionId)
            assertEquals(listOf("web"), draft.forQuestion("platform").selectedOptionIds)
            assertEquals(0, confirmations)
            click("内容检索")
            click("数据导出")
            assertEquals(listOf("search", "export"), draft.forQuestion("features").selectedOptionIds)
            focusInput()
            assertTrue(draft.forQuestion("features").selectedOptionIds.isEmpty())
            assertEquals(listOf("web"), draft.forQuestion("platform").selectedOptionIds)
            assertEquals("Manual details", draft.forQuestion("platform").customText)
            assertTrue(withText(activity.getString(R.string.maple_question_confirm_send)).config.contains(SemanticsProperties.Disabled))
            click("内容检索")
            click("数据导出")
            capture("multiple")
            val next = withText(activity.getString(R.string.maple_question_next))
            val confirm = withText(activity.getString(R.string.maple_question_confirm_send))
            assertTrue("The last next button stays disabled", next.config.contains(SemanticsProperties.Disabled))
            assertFalse("Complete answers enable the separate confirmation", confirm.config.contains(SemanticsProperties.Disabled))
            assertTrue("Navigation and confirmation have separate hit regions", confirm.boundsInRoot.top >= next.boundsInRoot.bottom)
            assertTrue("Confirmation keeps a large touch target", confirm.boundsInRoot.height >= metrics.density * 48)
            assertEquals(0, confirmations)
            click(activity.getString(R.string.maple_question_previous))
            assertEquals(listOf("web"), draft.forQuestion("platform").selectedOptionIds)
            click(activity.getString(R.string.maple_question_next))
            assertEquals(listOf("search", "export"), draft.forQuestion("features").selectedOptionIds)
            click(activity.getString(R.string.maple_question_confirm_send))
            assertEquals(1, confirmations)
            assertTrue(draft.submitting)
            val submittingButton = nodes(decor).single {
                it.config.getOrNull(SemanticsProperties.Role) == Role.Button && it.boundsInRoot.top >= next.boundsInRoot.bottom
            }
            assertTrue(submittingButton.config.contains(SemanticsProperties.Disabled))
            withText(activity.getString(R.string.maple_question_sending))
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
