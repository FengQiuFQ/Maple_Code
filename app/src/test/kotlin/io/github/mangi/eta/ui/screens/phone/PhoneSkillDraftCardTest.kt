package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.phone.skills.PhoneSkillDraft
import io.github.mangi.eta.agent.phone.skills.PhoneSkillDrafts
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.ui.app.AgentAppTheme
import java.io.File
import java.nio.file.Files
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class PhoneSkillDraftCardTest {
    @Test
    fun showsOnlyCurrentConversationDraftAndOpensExistingSkillsPage() = withCard { fixture ->
        assertTrue(fixture.texts().contains("Current conversation skill"))
        assertFalse(fixture.texts().contains("Other conversation skill"))
        fixture.click(R.string.maple_phone_ui_skill_edit)
        assertEquals(1, fixture.openedSkills)
    }

    @Test
    fun discardPersistsOnlyCurrentDraftRemoval() = withCard { fixture ->
        fixture.click(R.string.maple_phone_ui_draft_discard)
        fixture.await { PhoneSkillDrafts.forConversation("current").isEmpty() }
        assertEquals(listOf("other-draft"), PhoneSkillDrafts.drafts.value.map { it.id })
        val stored = File(fixture.files, "phone_skills/drafts.json").readText()
        assertTrue(stored.contains("other-draft"))
        assertFalse(stored.contains("current-draft"))
    }

    @Test
    fun keepFailureShowsActualReasonAndLeavesDraftAvailable() = withCard { fixture ->
        // Invalid Markdown is rejected before installation using the actual format validator.
        fixture.click(R.string.maple_phone_ui_draft_keep)
        fixture.await { fixture.texts().contains(fixture.activity.getString(R.string.maple_phone_ui_skill_problem_frontmatter)) }
        assertEquals(listOf("current-draft"), PhoneSkillDrafts.forConversation("current").map { it.id })
        assertTrue(fixture.texts().contains("Current conversation skill"))
    }

    @Test
    fun discardWriteFailureShowsReasonWithoutPublishingFalseRemoval() = withCard { fixture ->
        // A directory is never a writable draft file, on either Windows or Linux.
        draftFile.set(PhoneSkillDrafts, fixture.files)
        fixture.click(R.string.maple_phone_ui_draft_discard)
        fixture.await { fixture.texts().any { it.contains(fixture.files.absolutePath) } }
        assertEquals(listOf("current-draft"), PhoneSkillDrafts.forConversation("current").map { it.id })
        assertTrue(fixture.texts().contains("Current conversation skill"))
    }

    @Test
    fun managementPageDiscardWriteFailureShowsReasonAndRetainsDraft() = withCard(managementPage = true) { fixture ->
        draftFile.set(PhoneSkillDrafts, fixture.files)
        fixture.click(R.string.maple_phone_ui_draft_discard)
        fixture.await { fixture.texts().any { it.contains(fixture.files.absolutePath) } }
        assertEquals(listOf("current-draft"), PhoneSkillDrafts.forConversation("current").map { it.id })
        assertTrue(fixture.texts().contains("Current conversation skill"))
    }

    private fun withCard(managementPage: Boolean = false, assertions: (Fixture) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val files = Files.createTempDirectory("maple-phone-drafts-").toFile()
        val originalFile = draftFile.get(PhoneSkillDrafts)
        val originalDrafts = draftState.value
        val context = object : ContextWrapper(activity) {
            override fun getFilesDir(): File = files
            override fun getApplicationContext(): Context = this
        }
        val view = ComposeView(activity)
        val frameClock = BroadcastFrameClock()
        val recomposeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val recomposer = Recomposer(recomposeScope.coroutineContext)
        try {
            draftFile.set(PhoneSkillDrafts, null)
            draftState.value = emptyList()
            val now = System.currentTimeMillis()
            PhoneSkillDrafts.add(context, PhoneSkillDraft("current-draft", now, "current", "invalid", "Current conversation skill", "phone-current"))
            if (!managementPage) {
                PhoneSkillDrafts.add(context, PhoneSkillDraft("other-draft", now, "other", "invalid", "Other conversation skill", "phone-other"))
            }
            val fixture = Fixture(activity, files, frameClock)
            recomposeScope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                AgentAppTheme(appearance = AppearanceSettings()) {
                    if (managementPage) PhoneSkillsPage(context, onBack = {})
                    else PhoneSkillDraftCard("current", context) { fixture.openedSkills++ }
                }
            }
            activity.setContentView(view)
            fixture.await { fixture.texts().contains("Current conversation skill") }
            assertions(fixture)
        } finally {
            view.disposeComposition()
            recomposer.cancel()
            recomposeScope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
            draftFile.set(PhoneSkillDrafts, originalFile)
            draftState.value = originalDrafts
            files.deleteRecursively()
        }
    }

    private class Fixture(
        val activity: ComponentActivity,
        val files: File,
        val frameClock: BroadcastFrameClock,
    ) {
        var openedSkills = 0

        fun texts(): List<String> = nodes(activity.window.decorView, merged = false).flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        }

        fun click(label: Int) {
            val text = activity.getString(label)
            val button = nodes(activity.window.decorView, merged = true).single { node ->
                node.config.contains(SemanticsActions.OnClick) &&
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
            }
            assertEquals(true, button.config[SemanticsActions.OnClick].action?.invoke())
        }

        fun await(condition: () -> Boolean) {
            val looper = shadowOf(Looper.getMainLooper())
            val deadline = System.nanoTime() + 3_000_000_000L
            do {
                Snapshot.sendApplyNotifications()
                looper.idleFor(Duration.ofMillis(20))
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                val decor = activity.window.decorView
                forceLayoutTree(decor)
                decor.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                )
                decor.layout(0, 0, 1080, 2400)
                looper.idle()
                if (condition()) return
                Thread.sleep(5)
            } while (System.nanoTime() < deadline)
            assertTrue("Phone skill card state did not arrive", condition())
        }

        companion object {
            private fun forceLayoutTree(view: View) {
                view.forceLayout()
                if (view is ViewGroup) repeat(view.childCount) { forceLayoutTree(view.getChildAt(it)) }
            }

            fun nodes(root: View, merged: Boolean): List<SemanticsNode> = buildList {
                fun visit(view: View) {
                    if (view is AbstractComposeView) {
                        view.getChildAt(0)?.let { child ->
                            val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                            val method = if (merged) "getRootSemanticsNode" else "getUnmergedRootSemanticsNode"
                            val node = owner.javaClass.getMethod(method).invoke(owner) as SemanticsNode
                            fun collect(item: SemanticsNode) {
                                add(item)
                                item.children.forEach(::collect)
                            }
                            collect(node)
                        }
                    }
                    if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
                }
                visit(root)
            }
        }
    }

    companion object {
        private val draftFile = PhoneSkillDrafts::class.java.getDeclaredField("file").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        private val draftState = PhoneSkillDrafts::class.java.getDeclaredField("mutable").apply {
            isAccessible = true
        }.get(PhoneSkillDrafts) as MutableStateFlow<List<PhoneSkillDraft>>
    }
}
