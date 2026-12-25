package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.ui.components.chat.HomeSuggestion
import io.github.mangi.eta.ui.components.chat.SlashAction
import io.github.mangi.eta.ui.components.chat.SlashInput
import io.github.mangi.eta.ui.components.chat.SlashItem
import io.github.mangi.eta.ui.components.chat.homeStartColumns
import io.github.mangi.eta.ui.components.chat.homeStartSuggestions
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginChatProjectionTest {
    private val first = "run-11111111-1111-1111-1111-111111111111"
    private val second = "run-22222222-2222-2222-2222-222222222222"

    @Test
    fun stripUsesStaticTextUntilDataArrivesAndDynamicEmptyTextHidesIt() {
        val strip = JSONObject().put("text", "  Balance\n  ¥4.2  ").put("icon", "wallet")
        assertEquals(PluginChatStripLine("Balance ¥4.2", "wallet", ""), pluginChatStripLine(strip, null))
        assertEquals("", pluginChatStripLine(strip, JSONObject().put("text", "")).text)
        assertEquals("", pluginChatStripLine(strip, JSONObject()).text)
        assertEquals(PluginChatStripLine("Today ¥1", "coin", "good"),
            pluginChatStripLine(strip, JSONObject().put("text", "Today ¥1").put("icon", "coin").put("tone", "good")))
    }

    @Test
    fun stripTruncatesUnicodeCodePointsWithoutBreakingSurrogatePairs() {
        val strip = JSONObject().put("text", "🍁".repeat(25))
        val text = pluginChatStripLine(strip, null).text
        assertEquals("🍁".repeat(23) + "…", text)
        assertEquals(24, text.codePointCount(0, text.length))
        assertEquals("🍁".repeat(24), pluginChatStripLine(JSONObject().put("text", "🍁".repeat(24)), null).text)
    }

    @Test
    fun stripWithAReadyPanelIsClickableWithoutAnExplicitTapHandler() {
        val entry = PluginEntry("example", "1", "Example", enabled = true, generation = 1,
            native = JSONObject("""{"contributes":{"panels":[{"id":"usage","ready":true}]}}"""))
        val strip = PluginTarget(entry, "composer.strip", JSONObject().put("id", "balance").put("panel", "usage"))
        assertTrue(pluginChatStripTappable(strip))
        assertFalse(pluginChatStripTappable(strip.copy(item = JSONObject().put("panel", "missing"))))
        assertTrue(pluginChatStripTappable(strip.copy(item = JSONObject().put("tappable", true))))
    }

    @Test
    fun stripAndTurnNotesRecognizeTheNativeToneVocabulary() {
        assertEquals(MapleTone.Positive, pluginChatTone("good"))
        assertEquals(MapleTone.Warning, pluginChatTone("warn"))
        assertEquals(MapleTone.Danger, pluginChatTone("bad"))
        assertEquals(MapleTone.Info, pluginChatTone("info"))
        assertEquals(MapleTone.Neutral, pluginChatTone("muted"))
    }

    @Test
    fun compactNativeSurfacesCanResolvePluginIconNamesAndDetectUnknownIcons() {
        listOf("coin", "money", "wallet", "pet", "qr", "phone", "computer", "server", "retry", "color", "badge")
            .forEach { assertNotNull(it, pluginNativeIcon(it)) }
        assertNull(pluginNativeIcon("unrecognized-icon"))
        assertEquals(pluginViewIcon("plugin"), pluginViewIcon("unrecognized-icon"))
    }

    @Test
    fun panelPlacementNeverSubstitutesGlobalScopeForAConversation() {
        val installed = listOf(PluginEntry("example", "1", "Example", enabled = true, generation = 1,
            native = JSONObject("""{"contributes":{"panels":[
                {"id":"default","ready":true},
                {"id":"both","ready":true,"placement":["chat.panel","features"]},
                {"id":"detail","ready":true,"placement":["plugin"]},
                {"id":"missing","ready":false,"placement":["chat.panel"]}
            ]}}""")))
        assertTrue(pluginPanels(installed, "session.tab").isEmpty())
        assertTrue(pluginPanels(installed, "chat.panel").isEmpty())
        assertEquals("default", pluginPanels(installed, "session.tab", "s").single().item.getString("id"))
        assertEquals("s", pluginPanels(installed, "chat.panel", "s").single().sessionId)
        assertEquals("", pluginPanels(installed, "features", "s").single().sessionId)
        assertEquals("detail", pluginPanels(installed, "plugin").single().item.getString("id"))
    }

    @Test
    fun homeStartersKeepDefaultsFirstAndFillOnlyTheRemainingSixSlots() {
        val prompt = "Original prompt\n" + "Keep the complete request. ".repeat(40)
        val defaults = (1..4).map { HomeSuggestion("Default $it", pluginViewIcon("chat"), prompt) }
        val items = org.json.JSONArray().apply {
            (1..4).forEach { index ->
                put(JSONObject().put("id", "starter-$index").put("ready", true)
                    .put("title", "Plugin $index").put("subtitle", "Native subtitle $index")
                    .put("icon", "wallet").put("panel", "native-panel-$index"))
            }
        }
        val entry = PluginEntry("real-starters", "1", "Starters", enabled = true, generation = 1,
            native = JSONObject().put("contributes", JSONObject().put("emptyState.starters", items)))
        val merged = homeStartSuggestions(defaults, listOf(entry), "session", showDefaults = true)
        assertEquals(6, merged.size)
        assertEquals(defaults, merged.take(4))
        assertSame(defaults.first(), merged.first())
        assertEquals(prompt, merged.first().prompt)
        assertEquals(listOf("Plugin 1", "Plugin 2"), merged.drop(4).map { it.title })
        assertEquals("Native subtitle 1", merged[4].subtitle)
        assertEquals(pluginNativeIcon("wallet"), merged[4].icon)
        val target = requireNotNull(merged[4].pluginTarget)
        assertSame(items.getJSONObject(0), target.item)
        assertEquals("native-panel-1", target.item.getString("panel"))
        assertEquals("session", target.sessionId)
        assertEquals("emptyState.starters", target.surface)
    }

    @Test
    fun modelSetupStillHasRealPluginStartersWithoutReplacingAppDefaults() {
        val defaults = listOf(HomeSuggestion("App action", pluginViewIcon("chat"), "App prompt"))
        val entry = PluginEntry("setup-starter", "1", "Setup plugin", enabled = true, generation = 1,
            native = JSONObject("""{"contributes":{"emptyState.starters":[
                {"id":"setup","ready":true,"title":"Plugin setup","subtitle":"Configure this plugin","icon":"settings"}
            ]}}"""))
        val setup = homeStartSuggestions(defaults, listOf(entry), "", showDefaults = false)
        assertEquals("Plugin setup", setup.single().title)
        assertEquals("Configure this plugin", setup.single().subtitle)
        assertEquals("setup", setup.single().pluginTarget?.item?.getString("id"))
        assertEquals("App action", homeStartSuggestions(defaults, listOf(entry), "", showDefaults = true).first().title)
        assertEquals("App prompt", defaults.single().prompt)
    }

    @Test
    fun homeOnlyShowsReadyEnabledPluginStartersForTheCurrentBackend() {
        val entry = PluginEntry("filtered-starters", "1", "Filtered", enabled = true, generation = 1,
            native = JSONObject("""{"contributes":{"emptyState.starters":[
                {"id":"ready","ready":true,"title":"Ready"},
                {"id":"waiting","ready":false,"title":"Waiting"},
                {"id":"other-backend","ready":true,"title":"Other","backends":["other"]}
            ]}}"""))
        assertEquals("ready", homeStartSuggestions(emptyList(), listOf(entry), "", false)
            .single().pluginTarget?.item?.getString("id"))
        listOf(entry.copy(enabled = false), entry.copy(error = "offline"),
            entry.copy(disabledSurfaces = setOf("emptyState.starters"))).forEach { hidden ->
            assertTrue(homeStartSuggestions(emptyList(), listOf(hidden), "", false).isEmpty())
        }
    }

    @Test
    fun homeGridFallsBackToOneColumnOnNarrowScreensOrLargeFonts() {
        val breakpoint = MapleDimens.HomeActionTwoColumnMinWidth
        assertEquals(2, homeStartColumns(breakpoint, 1f))
        assertEquals(1, homeStartColumns(breakpoint - 1.dp, 1f))
        assertEquals(1, homeStartColumns(breakpoint * 2, 1.3f))
    }

    @Test
    fun overviewCardsRequireASelectedSessionAndKeepItsScope() {
        val entry = PluginEntry("overview", "1", "Overview", enabled = true, generation = 1,
            native = JSONObject("""{"contributes":{"overview.cards":[
                {"id":"waiting","ready":false},
                {"id":"summary","ready":true,"title":"Summary"}
            ]}}"""))
        assertTrue(pluginChatOverviewTargets(listOf(entry), "").isEmpty())
        val card = pluginChatOverviewTargets(listOf(entry), "selected-session").single()
        assertEquals("overview.cards", card.surface)
        assertEquals("summary", card.item.getString("id"))
        assertEquals("selected-session", card.sessionId)
        assertSame(entry, card.entry)
    }

    @Test
    fun supplementsAndToolAnswersShareOneRealRunAndOneFootnoteAnchor() {
        val messages = listOf(
            UserMessageUi("user-$first", "Question"),
            AgentMessageUi("assistant-$first-1", "Intermediate"),
            UserMessageUi("user-$first-question-call", "Answer"),
            UserMessageUi("user-$first-supplement-0", "Detail"),
            AgentMessageUi("assistant-$first-2", "Result"),
            UserMessageUi("user-$second", "Next question"),
            AgentMessageUi("assistant-$second-1", "Next result"),
        )
        val turns = pluginChatTurnMap(messages, hasEarlierMessages = false)
        val turn = turns.getValue("user-$first")
        assertEquals(first, turn.id)
        assertEquals(1, turn.ordinal)
        assertEquals("assistant-$first-2", turn.anchorMessageId)
        assertEquals(turn, turns["user-$first-question-call"])
        assertEquals(turn, turns["user-$first-supplement-0"])
        assertEquals(2, turns.getValue("assistant-$second-1").ordinal)
    }

    @Test
    fun regeneratedTurnUsesActualReplyRunAndStreamingHasNoFootnoteAnchor() {
        val messages = listOf(
            UserMessageUi("user-$first", "Edited"),
            AgentMessageUi("assistant-$second-1", "New reply", isStreaming = true),
        )
        val turn = pluginChatTurnMap(messages, false).getValue("user-$first")
        assertEquals(second, turn.id)
        assertEquals("user-$first", turn.userMessageId)
        assertNull(turn.anchorMessageId)
    }

    @Test
    fun partialHistoryKeepsStableScopesWithoutInventingAnAbsoluteTurnNumber() {
        val orphan = AgentMessageUi("assistant-$first-1", "Earlier reply")
        val user = UserMessageUi("user-$second", "Loaded question")
        val turns = pluginChatTurnMap(listOf(orphan, user), hasEarlierMessages = true)
        assertFalse(turns.containsKey(orphan.id))
        assertEquals(second, turns.getValue(user.id).id)
        assertNull(turns.getValue(user.id).ordinal)
    }

    @Test
    fun typedPluginCommandKeepsItsExactTailButNeverInterceptsAnAmbiguousOrEmbeddedName() {
        val field = TextFieldState("/study  add apple\n苹果  ")
        val target = PluginTarget(PluginEntry("study", "1", "Study"), "commands",
            JSONObject().put("name", "study"), sessionId = "chat")
        val item = SlashItem("study", "Study", requireNotNull(pluginNativeIcon("book")), SlashAction.Plugin(target))
        val input = SlashInput(field).apply { pluginItems = listOf(item) }
        assertEquals("  add apple\n苹果  ", requireNotNull(input.pluginSubmission()).extra.getString("args"))
        input.pluginItems = listOf(item, item)
        assertNull(input.pluginSubmission())
        input.pluginItems = listOf(item)
        for (text in listOf("/study-more", "message /study test", "/new", "/skill:study")) {
            field.setTextAndPlaceCursorAtEnd(text)
            assertNull(input.pluginSubmission())
        }
    }

    @Test
    fun selectedCommandSendsOnlyItsArgumentsAndPreservesMultilineText() {
        val field = TextFieldState("/lookup topic\nsecond line")
        val target = PluginTarget(PluginEntry("example", "1", "Example"), "composer.commands",
            JSONObject().put("id", "lookup").put("name", "lookup"), sessionId = "chat")
        val input = SlashInput(field).apply { pluginCommand = "lookup" to target }
        val request = requireNotNull(input.pluginSubmission())
        assertEquals("topic\nsecond line", request.extra.getString("args"))
        assertEquals("topic\nsecond line", request.extra.getJSONObject("value").getString("args"))
        field.setTextAndPlaceCursorAtEnd("unrelated draft /lookup private text")
        assertNull(input.pluginSubmission())
        assertEquals("unrelated draft /lookup private text", field.text.toString())
    }
}
