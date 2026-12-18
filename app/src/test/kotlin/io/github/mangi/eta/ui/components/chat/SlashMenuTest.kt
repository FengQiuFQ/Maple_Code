package io.github.mangi.eta.ui.components.chat

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.lore.QuickMessage
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.app.LocalNavAccessibleRoute
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screenshots.SoftwareRuntimeShaderSupportShadow
import io.github.mangi.eta.ui.state.buildToolsState
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36], qualifiers = "zh-rCN-w392dp-h850dp-xhdpi",
    shadows = [SoftwareRuntimeShaderSupportShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class SlashMenuTest {
    private fun findMenuItem(title: String): Pair<ViewRootForTest, SemanticsNode>? {
        fun root(view: View): ViewRootForTest? {
            if (view is ViewRootForTest) return view
            if (view is ViewGroup) repeat(view.childCount) { root(view.getChildAt(it))?.let { found -> return found } }
            return null
        }
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == title } == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        return WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { window ->
            val owner = root(window) ?: return@firstNotNullOfOrNull null
            owner.measureAndLayoutForTest()
            find(owner.semanticsOwner.unmergedRootSemanticsNode)?.takeUnless { it.boundsInRoot.isEmpty }?.let { owner to it }
        }
    }

    private fun tapMenuItem(item: Pair<ViewRootForTest, SemanticsNode>) {
        val (owner, node) = item
        val center = node.boundsInRoot.center
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, center.x, center.y, 0)
            try { owner.view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    @Test
    fun realToolIndexIncludesFineGrainedToolsAndDoesNotArmPhoneControl() {
        val context = RuntimeEnvironment.getApplication()
        val state = buildToolsState(context)
        val rows = runBlocking(Dispatchers.IO) { slashTools(context, state, roleplay = false) }
        val keys = rows.map { it.key }
        assertEquals(keys.distinct(), keys)
        assertTrue(rows.all { it.action is SlashAction.Insert })
        assertFalse("Unavailable tools must not open settings", keys.contains("tool:tap"))
        assertEquals(SlashAction.Insert("[tool:read_file]"), rows.single { it.key == "tool:read_file" }.action)
    }

    @Test
    fun popupFollowsTheCursorAndDispatchesExistingCommandsWithoutSendingDraft() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply {
            get().setTheme(R.style.Theme_Eta)
        }.setup().visible()
        val activity = controller.get()
        val server = runBlocking(Dispatchers.IO) {
            io.github.mangi.eta.data.repository.McpServerRepository.add(
                io.github.mangi.eta.data.model.McpServerSetting(
                    id = "fixture-menu-mcp", name = "Fixture MCP", url = "https://example.invalid/mcp",
                    tools = listOf(io.github.mangi.eta.data.model.McpToolDefinition("lookup", inputSchemaJson = """{"type":"object"}""")),
                    enabledToolNames = setOf("lookup"),
                ), "",
            )
        }
        val field = TextFieldState("draft /compact")
        val skill = runBlocking(Dispatchers.IO) {
            io.github.mangi.eta.agent.skill.SkillRuntime.createIndexService(activity).contextForRun()
                .installedSkills.first { it.installed && it.enabled }
        }
        val input = SlashInput(field)
        val actions = mutableListOf<SlashAction>()
        val host = SlashHost(buildToolsState(activity), false, false, false, false, mutableStateOf(false),
            {}, { _, _ -> })
        val state = SlashAvailability(editing = false, running = false, compact = true, status = true,
            reasoning = true, hasConversation = true, roleplay = false, image = false, changingModel = false, branching = false)
        val decor = activity.window.decorView
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        fun settle() {
            repeat(32) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                val metrics = activity.resources.displayMetrics
                decor.measure(
                    View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY),
                )
                decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
            }
        }
        // The catalogs load on Dispatchers.IO, independently of Robolectric's frame clock.
        fun awaitMenuItem(title: String): Pair<ViewRootForTest, SemanticsNode> {
            val start = System.nanoTime()
            do {
                settle()
                findMenuItem(title)?.let { return it }
            } while (System.nanoTime() - start < Duration.ofSeconds(5).toNanos())
            error("Missing visible menu item: $title for ${input.token}")
        }
        fun press(key: Int = KeyEvent.KEYCODE_ENTER) {
            val event = androidx.compose.ui.input.key.KeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            val handler = requireNotNull(input.onKey) { "No popup for ${input.token}, dismissed=${input.dismissed}" }
            assertTrue("Unhandled ${input.token}, dismissed=${input.dismissed}", handler(event))
            settle()
        }
        try {
            val view = ComposeView(activity)
            view.setParentCompositionContext(recomposer)
            view.setContent {
                AgentAppTheme(AppearanceSettings()) {
                    CompositionLocalProvider(
                        LocalNavAccessibleRoute provides AppRoute.Home,
                        LocalSquircleEnabled provides false,
                        LocalConversationReferenceTitles provides mapOf("conv-123" to "design"),
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            Column {
                                SlashMenu(input, host, true, state, "conv-456",
                                    listOf(QuickMessage("one", "Hello", "hello world")), actions::add)
                                Spacer(Modifier.height(100.dp))
                            }
                        }
                    }
                }
            }
            activity.setContentView(view)
            settle()
            press()
            assertEquals("draft ", field.text.toString())
            assertEquals(listOf(SlashAction.Chat.Compact), actions)
            field.setTextAndPlaceCursorAtEnd("/mcp")
            settle()
            press()
            assertEquals("/mcp:", field.text.toString())
            assertEquals("Opening MCP must stay in the composer", listOf(SlashAction.Chat.Compact), actions)
            field.setTextAndPlaceCursorAtEnd("/mcp:Fixture")
            tapMenuItem(awaitMenuItem("Fixture MCP"))
            settle()
            assertEquals("[mcp:fixture-menu-mcp] ", field.text.toString())
            assertEquals(listOf(SlashAction.Chat.Compact), actions)
            field.setTextAndPlaceCursorAtEnd("/skill")
            settle()
            press()
            assertEquals("/skill:", field.text.toString())
            field.setTextAndPlaceCursorAtEnd("/skill:${skill.id}")
            tapMenuItem(awaitMenuItem(skill.name.ifBlank { skill.id }))
            settle()
            assertEquals("[skill:${skill.id}] ", field.text.toString())
            assertEquals(listOf(SlashAction.Chat.Compact), actions)
            field.setTextAndPlaceCursorAtEnd("/phone")
            tapMenuItem(awaitMenuItem(activity.getString(R.string.maple_phone_ui_title)))
            settle()
            assertEquals(SlashAction.Chat.Phone, actions.last())
            field.setTextAndPlaceCursorAtEnd("/ref")
            settle()
            press()
            assertEquals("/ref:", field.text.toString())
            press()
            assertEquals("conv-123 ", field.text.toString())
            field.setTextAndPlaceCursorAtEnd("draft /quick:hello")
            settle()
            press(KeyEvent.KEYCODE_TAB)
            assertEquals("draft hello world", field.text.toString())
            val readFileTitle = host.tools.groups.asSequence().flatMap { it.tools }
                .firstOrNull { it.id == "read_file" }?.title
                ?: io.github.mangi.eta.agent.overlay.toolDisplayName(activity.resources, "read_file")
            field.setTextAndPlaceCursorAtEnd("/tool:read_file")
            awaitMenuItem(readFileTitle)
            press()
            assertEquals("[tool:read_file] ", field.text.toString())
            field.setTextAndPlaceCursorAtEnd("/model")
            settle()
            press(KeyEvent.KEYCODE_ESCAPE)
            assertEquals("/model", field.text.toString())
            assertEquals(2, actions.size)
        } finally {
            runBlocking(Dispatchers.IO) { io.github.mangi.eta.data.repository.McpServerRepository.delete(server.id) }
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }
}
