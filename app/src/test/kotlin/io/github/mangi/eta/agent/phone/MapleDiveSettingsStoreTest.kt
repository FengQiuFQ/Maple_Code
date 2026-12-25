package io.github.mangi.eta.agent.phone

import android.app.Application
import android.content.Context
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.model.ReasoningEffort
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MapleDiveSettingsStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        assertTrue(context.getSharedPreferences("maple_dive", Context.MODE_PRIVATE).edit().clear().commit())
        resetStore()
    }

    @After
    fun tearDown() = resetStore()

    @Test
    fun freshSettingsShowInputAtTheTopWithArtseekOff() {
        val settings = MapleDiveSettingsStore.current(context)

        assertTrue(settings.topInput)
        assertTrue(settings.showInput)
        assertFalse(settings.artseekEnabled)
        assertEquals(ReasoningEffort.DEFAULT, settings.reasoningEffort)
        assertEquals(MapleDiveCaptionStyle.Ink.BLACK, settings.caption.ink)
        assertEquals(MapleDiveCaptionStyle.Paper.WHITE, settings.caption.paper)
        assertEquals(MapleDiveCaptionStyle.Outline.SOFT, settings.caption.outline)
        assertEquals(100, settings.caption.size.percent)
        assertTrue(settings.edgeGlow)
        assertEquals(GlowPalette.AURORA, settings.glowPalette)
        assertEquals(70, settings.glowBrightness.percent)
        assertEquals(settings, MapleDiveSettingsStore.settings.value)
    }

    @Test
    fun taskReasoningSurvivesReloadWithoutChangingNormalReasoningPreferences() {
        val normal = context.getSharedPreferences("eta_agent_preferences", Context.MODE_PRIVATE)
        assertTrue(normal.edit().putString(Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT, "low").commit())
        MapleDiveSettingsStore.update(context) { it.copy(reasoningEffort = ReasoningEffort.XHIGH, showInput = false) }

        resetStore()

        assertEquals(ReasoningEffort.XHIGH, MapleDiveSettingsStore.current(context).reasoningEffort)
        assertFalse(MapleDiveSettingsStore.current(context).showInput)
        assertEquals("low", normal.getString(Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT, null))
        assertEquals(ReasoningEffort.LOW, Prefs.defaultReasoningEffort(normal))
        assertEquals("xhigh", context.getSharedPreferences("maple_dive", Context.MODE_PRIVATE).getString("reasoning_effort", null))
    }

    @Test
    fun savedOffAndProviderDefaultRemainExplicitTaskChoices() {
        for (effort in listOf(ReasoningEffort.OFF, ReasoningEffort.HIGH, ReasoningEffort.DEFAULT)) {
            MapleDiveSettingsStore.update(context) { it.copy(reasoningEffort = effort) }
            resetStore()
            assertEquals(effort, MapleDiveSettingsStore.current(context).reasoningEffort)
        }
    }

    @Test
    fun missingOrInvalidTaskReasoningFallsBackToDefault() {
        val preferences = context.getSharedPreferences("maple_dive", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().putString("reasoning_effort", "unknown").commit())
        assertEquals(ReasoningEffort.DEFAULT, MapleDiveSettingsStore.current(context).reasoningEffort)
        resetStore()
        assertTrue(preferences.edit().putInt("reasoning_effort", 100).commit())
        assertEquals(ReasoningEffort.DEFAULT, MapleDiveSettingsStore.current(context).reasoningEffort)
    }

    @Test
    fun captionAndGlowSurviveReloadAndResetIndependentlyOfInput() {
        val caption = MapleDiveCaptionStyle(
            ink = MapleDiveCaptionStyle.Ink.PLUM,
            paper = MapleDiveCaptionStyle.Paper.TRANSPARENT,
            outline = MapleDiveCaptionStyle.Outline.BOLD,
            size = MapleDiveCaptionStyle.Size.EXTRA_LARGE,
        )
        MapleDiveSettingsStore.update(context) { it.copy(caption = caption, showInput = false) }
        MapleDiveSettingsStore.update(context) { it.copy(glowPalette = GlowPalette.SUNSET, glowBrightness = GlowBrightness.DIM) }
        MapleDiveSettingsStore.update(context) { it.copy(edgeGlow = false) }
        resetStore()
        val expected = MapleDiveSettings(
            showInput = false, caption = caption, edgeGlow = false,
            glowPalette = GlowPalette.SUNSET, glowBrightness = GlowBrightness.DIM,
        )
        assertEquals(expected, MapleDiveSettingsStore.current(context))
        MapleDiveSettingsStore.update(context) { it.copy(caption = MapleDiveCaptionStyle(), edgeGlow = true) }
        resetStore()
        assertEquals(expected.copy(caption = MapleDiveCaptionStyle(), edgeGlow = true), MapleDiveSettingsStore.current(context))
    }

    @Test
    fun invalidAppearanceValuesFallBackWithoutDiscardingValidSettings() {
        assertTrue(
            context.getSharedPreferences("maple_dive", Context.MODE_PRIVATE).edit()
                .putString("caption_ink", "UNKNOWN").putString("caption_paper", "MIST")
                .putInt("caption_size", -100).putString("caption_outline", "UNKNOWN")
                .putInt("glow_palette", 20).putString("glow_brightness", "UNKNOWN")
                .putBoolean("artseek_enabled", true).commit(),
        )
        assertEquals(
            MapleDiveSettings(artseekEnabled = true, caption = MapleDiveCaptionStyle(paper = MapleDiveCaptionStyle.Paper.MIST)),
            MapleDiveSettingsStore.current(context),
        )
    }

    @Test
    fun opaquePaperKeepsContrastingTextWhicheverColorWasSelectedLast() {
        for (ink in MapleDiveCaptionStyle.Ink.entries) for (paper in MapleDiveCaptionStyle.Paper.entries) {
            val base = MapleDiveCaptionStyle()
            val inkLast = base.withPaper(paper).withInk(ink)
            val paperLast = base.withInk(ink).withPaper(paper)
            assertEquals(ink, inkLast.ink)
            assertEquals(paper, paperLast.paper)
            for (style in listOf(inkLast, paperLast)) {
                if (paper == MapleDiveCaptionStyle.Paper.TRANSPARENT) {
                    assertEquals(paper, style.paper)
                    assertEquals(ink, style.ink)
                } else {
                    assertEquals(style.ink == MapleDiveCaptionStyle.Ink.WHITE, style.paper == MapleDiveCaptionStyle.Paper.CHARCOAL)
                }
            }
        }
    }

    @Test
    fun currentLoadsPersistedPreferences() {
        assertTrue(
            context.getSharedPreferences("maple_dive", Context.MODE_PRIVATE).edit()
                .putBoolean("top_input", false)
                .putBoolean("show_input", false)
                .putBoolean("artseek_enabled", true)
                .commit(),
        )

        assertEquals(
            MapleDiveSettings(topInput = false, showInput = false, artseekEnabled = true),
            MapleDiveSettingsStore.current(context),
        )
    }

    @Test
    fun separatePreferenceUpdatesRetainOtherChoicesAfterReload() {
        MapleDiveSettingsStore.update(context) { it.copy(topInput = false) }
        MapleDiveSettingsStore.update(context) { it.copy(artseekEnabled = true) }
        MapleDiveSettingsStore.update(context) { it.copy(showInput = false) }
        val expected = MapleDiveSettings(topInput = false, showInput = false, artseekEnabled = true)
        assertEquals(expected, MapleDiveSettingsStore.settings.value)

        resetStore()

        assertEquals(expected, MapleDiveSettingsStore.current(context))
    }

    @Test
    fun hidingAndShowingInputRetainsItsPreferredPosition() {
        MapleDiveSettingsStore.update(context) { it.copy(topInput = false) }
        MapleDiveSettingsStore.update(context) { it.copy(showInput = false) }
        resetStore()
        assertEquals(
            MapleDiveSettings(topInput = false, showInput = false),
            MapleDiveSettingsStore.current(context),
        )

        MapleDiveSettingsStore.update(context) { it.copy(showInput = true) }
        resetStore()

        assertEquals(
            MapleDiveSettings(topInput = false, showInput = true),
            MapleDiveSettingsStore.current(context),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun resetStore() {
        MapleDiveSettingsStore::class.java.getDeclaredField("preferences").apply {
            isAccessible = true
        }.set(MapleDiveSettingsStore, null)
        val state = MapleDiveSettingsStore::class.java.getDeclaredField("state").apply {
            isAccessible = true
        }.get(MapleDiveSettingsStore) as MutableStateFlow<MapleDiveSettings>
        state.value = MapleDiveSettings()
    }
}
