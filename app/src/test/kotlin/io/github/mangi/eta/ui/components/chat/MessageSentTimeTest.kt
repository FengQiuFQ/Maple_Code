package io.github.mangi.eta.ui.components.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.screenshots.SoftwareRuntimeShaderSupportShadow
import java.io.File
import java.time.Duration
import java.time.ZoneId
import java.util.Locale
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
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [33, 36], qualifiers = "zh-rCN-w320dp-h850dp-xxhdpi",
    shadows = [SoftwareRuntimeShaderSupportShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class MessageSentTimeTest {
    @Test fun lightBubbleShowsOnlyTheSmallTimestampAndTogglesItOff() = verify(false)
    @Test fun darkBubbleShowsOnlyTheSmallTimestampAndTogglesItOff() = verify(true)

    private fun verify(dark: Boolean) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply {
            get().setTheme(R.style.Theme_Eta)
        }.setup().visible()
        val activity = controller.get()
        val view = ComposeView(activity)
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        var message by mutableStateOf(UserMessageUi("sent", "再次复核 确认没有问题", sentAtMillis = 1_798_000_123_456L))
        var expansionRequests = 0
        var actionsEnabled by mutableStateOf(false)
        val selection = ChatSelectionState()
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            activity.setContentView(view)
            view.setContent {
                AgentAppTheme(appearance = AppearanceSettings(
                    themeMode = if (dark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT,
                    progressiveBlurEnabled = false,
                )) {
                    CompositionLocalProvider(LocalSquircleEnabled provides false,
                        LocalChatSelection provides selection,
                        LocalOnChatItemExpand provides { expansionRequests++ }) {
                        ChatSelectableRow(message, Modifier.background(MiuixTheme.colorScheme.background)) {
                            ChatMessageItem(message, {}, {}, {}, false, messageActionsEnabled = actionsEnabled)
                        }
                    }
                }
            }
            fun nodes(): List<SemanticsNode> {
                val ownerView = view.getChildAt(0)
                val owner = ownerView.javaClass.getMethod("getSemanticsOwner").invoke(ownerView)
                val root = owner.javaClass.getMethod("getRootSemanticsNode").invoke(owner) as SemanticsNode
                return buildList {
                    fun collect(node: SemanticsNode) { add(node); node.children.forEach(::collect) }
                    collect(root)
                }
            }
            fun pump() {
                repeat(75) {
                    Snapshot.sendApplyNotifications()
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                    clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    fun force(current: View) {
                        current.forceLayout()
                        if (current is ViewGroup) repeat(current.childCount) { force(current.getChildAt(it)) }
                    }
                    force(view)
                    view.measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(1800, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, 960, 1800)
                }
            }
            fun textNodes() = nodes().filter { it.config.contains(SemanticsProperties.Text) }
            fun texts() = textNodes().flatMap { it.config[SemanticsProperties.Text].map { text -> text.text } }.distinct()
            fun capture(stage: String) {
                val output = System.getProperty("maple.screenshots.dir")?.let(::File) ?: return
                output.mkdirs()
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    File(output, "bubble-${android.os.Build.VERSION.SDK_INT}-${if (dark) "dark" else "light"}-$stage.png")
                        .outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally { bitmap.recycle() }
            }
            fun clickTime(labelRes: Int) {
                val action = nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label == activity.getString(labelRes) }
                assertEquals(true, action.config[SemanticsActions.OnClick].action!!.invoke())
                pump()
            }
            fun touchBubble(holdMillis: Long = 0L) {
                val bubble = nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label in listOf(
                    activity.getString(R.string.maple_chat_message_time_show),
                    activity.getString(R.string.maple_chat_message_time_hide),
                ) }
                val point = bubble.boundsInRoot.center
                val downAt = SystemClock.uptimeMillis()
                fun dispatch(action: Int) {
                    val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
                    try { view.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                dispatch(MotionEvent.ACTION_DOWN)
                if (holdMillis > 0L) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(holdMillis))
                dispatch(MotionEvent.ACTION_UP)
                pump()
            }
            val label = MessageTimeLabels.label(message.sentAtMillis, System.currentTimeMillis(), Locale.CHINA,
                ZoneId.systemDefault(), "HH:mm", "EEEE HH:mm", "yyyy-MM-dd HH:mm")
            pump()
            assertEquals(listOf(message.content), texts())

            controller.windowFocusChanged(true)
            touchBubble()

            assertEquals(setOf(message.content, label), texts().toSet())
            assertEquals(1, expansionRequests)
            val bubble = nodes().single {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == activity.getString(R.string.maple_chat_message_time_hide)
            }
            val time = textNodes().single { it.config[SemanticsProperties.Text].any { text -> text.text == label } }
            assertTrue("Timestamp ${time.boundsInRoot} belongs below bubble ${bubble.boundsInRoot}",
                time.boundsInRoot.top >= bubble.boundsInRoot.bottom)
            assertTrue("Timestamp follows the trailing edge", time.boundsInRoot.right <= bubble.boundsInRoot.right)
            assertFalse(time.config.contains(SemanticsActions.OnClick))

            clickTime(R.string.maple_chat_message_time_hide)
            assertEquals(listOf(message.content), texts())
            assertEquals(1, expansionRequests)

            // 正常聊天打开长按菜单支持后，连续两次真实轻触正文仍应展开、收起。
            actionsEnabled = true
            message = message.copy(id = "today", sentAtMillis = System.currentTimeMillis())
            val today = MessageTimeLabels.label(message.sentAtMillis, message.sentAtMillis, Locale.CHINA,
                ZoneId.systemDefault(), "HH:mm", "EEEE HH:mm", "yyyy-MM-dd HH:mm")
            pump()
            capture("before")
            touchBubble()
            assertEquals(setOf(message.content, today), texts().toSet())
            assertEquals(2, expansionRequests)
            capture("shown")
            touchBubble()
            assertEquals(listOf(message.content), texts())
            capture("hidden")
            touchBubble(holdMillis = 800L)
            assertFalse("Long press must not also reveal send time", today in texts())
            assertEquals(2, expansionRequests)

            // Unrecorded history does not gain a fabricated current time or a time click action.
            message = message.copy(id = "legacy", sentAtMillis = 0L)
            pump()
            assertEquals(listOf(message.content), texts())
            assertTrue(nodes().none {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == activity.getString(R.string.maple_chat_message_time_show)
            })
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
        }
    }
}
