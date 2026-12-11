package io.github.mangi.eta.agent.lore

import io.github.mangi.eta.data.lore.ContextExtensionsData
import io.github.mangi.eta.data.lore.LoreBook
import io.github.mangi.eta.data.lore.LoreEntry
import io.github.mangi.eta.data.lore.LorePosition
import io.github.mangi.eta.data.lore.LoreRole
import io.github.mangi.eta.data.lore.RegexRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern

class LoreKeyMatcherTest {
    private val matcher = LoreKeyMatcher()

    @Test
    fun plainKeysMatchAsSubstringsWithOptionalCase() {
        assertTrue(matcher.matches("Dragon", "a dragon appears", caseSensitive = false, regex = false))
        assertFalse(matcher.matches("Dragon", "a dragon appears", caseSensitive = true, regex = false))
        assertFalse(matcher.matches("  ", "anything", caseSensitive = false, regex = false))
    }

    @Test
    fun regexKeysAcceptSlashedFlagsAndRejectInvalidPatterns() {
        assertTrue(matcher.matches("/drag(on|ons)\\b/i", "THREE DRAGONS", caseSensitive = true, regex = true))
        assertTrue(matcher.matches("dra+gon", "draaagon", caseSensitive = false, regex = true))
        assertFalse(matcher.matches("([", "([", caseSensitive = false, regex = true))
        assertEquals(listOf("(["), LoreKeyMatcher.invalidRegexKeys(listOf("ok", "(["), caseSensitive = false))
    }

    @Test(timeout = 5_000)
    fun catastrophicRegexStopsAtTheDeadlineInsteadOfHanging() {
        val bounded = LoreKeyMatcher(regexTimeoutNanos = 5_000_000)
        val text = "a".repeat(40) + "b"
        assertFalse(bounded.matches("(a+)+$", text, caseSensitive = true, regex = true))
    }

    @Test
    fun expiredDeadlineThrowsAndTheMatcherTreatsItAsNoMatch() {
        val text = "a".repeat(5_000) + "b"
        val thrown = runCatching { TimedRegex.find(Pattern.compile("b"), text, timeoutNanos = -1) }.exceptionOrNull()
        assertTrue(thrown is RegexTimeout)

        val expired = LoreKeyMatcher(regexTimeoutNanos = -1)
        assertFalse(expired.matches("b", text, caseSensitive = true, regex = true))
        // 超时的表达式在本次请求内不再重试，即便换成更短的文本。
        assertFalse(expired.matches("b", "b", caseSensitive = true, regex = true))
        assertTrue(LoreKeyMatcher().matches("b", text, caseSensitive = true, regex = true))
    }
}

class RegexRuleEngineTest {
    @Test
    fun validateReportsSyntaxErrorsAndMissingGroups() {
        assertTrue(RegexRuleEngine.validate("(a", "", caseSensitive = true) is RegexRuleEngine.Problem.Syntax)
        assertEquals(
            RegexRuleEngine.Problem.MissingGroup(group = 2, available = 1),
            RegexRuleEngine.validate("(a)", "$2", caseSensitive = true),
        )
        assertNull(RegexRuleEngine.validate("(a)", "[$1]", caseSensitive = true))
        assertNull(RegexRuleEngine.validate("", "", caseSensitive = true))
    }

    @Test
    fun rulesApplyOnlyToTheirTargetAndSpeaker() {
        val engine = RegexRuleEngine.compile(
            listOf(
                RegexRule(
                    id = "hide",
                    pattern = "secret",
                    replacement = "[hidden]",
                    affectsUser = false,
                    affectsAssistant = true,
                    applyToPrompt = false,
                    applyToDisplay = true,
                ),
                RegexRule(id = "off", pattern = "the", replacement = "THE", enabled = false, applyToDisplay = true),
            ),
        )

        assertEquals("the [hidden]", engine.apply("the secret", assistant = true, target = RegexRuleEngine.Target.DISPLAY))
        assertEquals("the secret", engine.apply("the secret", assistant = true, target = RegexRuleEngine.Target.PROMPT))
        assertEquals("the secret", engine.apply("the secret", assistant = false, target = RegexRuleEngine.Target.DISPLAY))
        assertFalse(engine.hasRules(RegexRuleEngine.Target.PROMPT, assistant = true))
    }

    @Test
    fun matchPlaceholderAndPreviewUseTheWholeMatch() {
        assertEquals("<cat> and <cat>", RegexRuleEngine.preview("cat", "<{{match}}>", caseSensitive = true, sample = "cat and cat"))
        assertEquals("b-a", RegexRuleEngine.preview("(a)-(b)", "$2-$1", caseSensitive = true, sample = "a-b"))
    }
}

class ContextExtensionsRunContextTest {
    @Test
    fun captureReturnsNullWhenNothingIsEnabled() {
        assertNull(ContextExtensionsRunContext.capture(ContextExtensionsData(), contextWindow = 100_000))
        val disabled = ContextExtensionsData(books = listOf(book(entries = listOf(entry("e", constant = true))).copy(enabled = false)))
        assertNull(ContextExtensionsRunContext.capture(disabled, contextWindow = 100_000))
    }

    @Test
    fun insertsConstantAndKeywordEntriesAtTheirPositions() {
        val data = ContextExtensionsData(
            books = listOf(
                book(
                    entries = listOf(
                        entry("constant", content = "World rules", constant = true),
                        entry("start", content = "Opening note", keys = listOf("hello"), position = LorePosition.SYSTEM_START),
                        entry(
                            "dragon",
                            content = "Dragons breathe fire",
                            keys = listOf("dragon"),
                            position = LorePosition.AT_DEPTH,
                            depth = 1,
                            role = LoreRole.USER,
                        ),
                    ),
                ),
            ),
        )
        val source = messages(
            "system" to "You are helpful",
            "user" to "hello, is there a dragon?",
            "assistant" to "Maybe",
            "user" to "tell me more",
        )

        val projected = requireNotNull(ContextExtensionsRunContext.capture(data, 100_000)).project(source)

        assertEquals(
            listOf(
                "system" to "Opening note",
                "system" to "You are helpful",
                "system" to "World rules",
                "user" to "hello, is there a dragon?",
                "assistant" to "Maybe",
                "user" to "Dragons breathe fire",
                "user" to "tell me more",
            ),
            projected.pairs(),
        )
        // 投影只作用于请求，原消息数组不变。
        assertEquals(4, source.length())
    }

    @Test
    fun scanDepthAndSecondaryKeysLimitMatches() {
        val entries = listOf(
            entry("old", content = "Old match", keys = listOf("castle"), order = 1),
            entry(
                "selective",
                content = "Needs both",
                keys = listOf("knight"),
                secondaryKeys = listOf("sword"),
                selective = true,
                order = 2,
            ),
        )
        fun project(scanDepth: Int, lastMessage: String) = requireNotNull(
            ContextExtensionsRunContext.capture(
                ContextExtensionsData(books = listOf(book(entries = entries, scanDepth = scanDepth))),
                100_000,
            ),
        ).project(messages("user" to "a castle far away", "assistant" to "ok", "user" to lastMessage))

        // 只看最后一条：城堡在更早的消息里，骑士缺少次要关键词，都不插入。
        assertEquals(3, project(scanDepth = 1, lastMessage = "the knight waits").length())
        // 扫描三条后城堡命中；次要关键词出现后骑士也命中。
        assertEquals(
            "system" to "Old match\n\nNeeds both",
            project(scanDepth = 3, lastMessage = "the knight draws a sword").pairs().first(),
        )
    }

    @Test
    fun perEntryScanDepthOverridesTheBook() {
        val data = ContextExtensionsData(
            books = listOf(
                book(
                    scanDepth = 1,
                    entries = listOf(entry("old", content = "Old match", keys = listOf("castle")).copy(scanDepth = 3)),
                ),
            ),
        )
        val source = messages("user" to "a castle far away", "assistant" to "ok", "user" to "next")

        val projected = requireNotNull(ContextExtensionsRunContext.capture(data, 100_000)).project(source)

        assertEquals("system" to "Old match", projected.pairs().first())
    }

    @Test
    fun recursiveScanLetsMatchedEntriesTriggerOthers() {
        val entries = listOf(
            entry("first", content = "The queen rules the north", keys = listOf("kingdom")),
            entry("second", content = "Queen lore", keys = listOf("queen")),
        )
        val source = messages("user" to "tell me about the kingdom")

        val flat = requireNotNull(ContextExtensionsRunContext.capture(ContextExtensionsData(books = listOf(book(entries = entries))), 100_000))
        val recursive = requireNotNull(
            ContextExtensionsRunContext.capture(ContextExtensionsData(books = listOf(book(entries = entries).copy(recursive = true))), 100_000),
        )

        assertEquals("The queen rules the north", flat.project(source).pairs().first().second)
        assertEquals("The queen rules the north\n\nQueen lore", recursive.project(source).pairs().first().second)
    }

    @Test
    fun budgetKeepsConstantThenHigherPriorityEntries() {
        val data = ContextExtensionsData(
            books = listOf(
                book(
                    tokenBudget = 4,
                    entries = listOf(
                        entry("low", content = "aaaaaaaaa", constant = true, priority = 0, order = 1),
                        entry("high", content = "bbbbbbbbb", constant = true, priority = 5, order = 2),
                    ),
                ),
            ),
        )

        val projected = requireNotNull(ContextExtensionsRunContext.capture(data, 100_000)).project(messages("user" to "hi"))

        assertEquals(listOf("system" to "bbbbbbbbb", "user" to "hi"), projected.pairs())

        // 常驻条目先于关键词条目占用额度，即使关键词条目优先级更高。
        val mixed = ContextExtensionsData(
            books = listOf(
                book(
                    tokenBudget = 7,
                    entries = listOf(
                        entry("keyword", content = "ccccccccc", keys = listOf("hi"), priority = 10, order = 0),
                        entry("low", content = "aaaaaaaaa", constant = true, priority = 0, order = 1),
                        entry("high", content = "bbbbbbbbb", constant = true, priority = 5, order = 2),
                    ),
                ),
            ),
        )
        val mixedProjected = requireNotNull(ContextExtensionsRunContext.capture(mixed, 100_000)).project(messages("user" to "hi"))

        assertEquals("system" to "aaaaaaaaa\n\nbbbbbbbbb", mixedProjected.pairs().first())
    }

    @Test
    fun promptRulesRewriteOnlyTheMessagesTheyTouch() {
        val data = ContextExtensionsData(
            regexRules = listOf(RegexRule(id = "r", pattern = "foo", replacement = "bar", affectsUser = true, affectsAssistant = false)),
        )
        val source = messages("system" to "foo stays", "user" to "foo here", "assistant" to "foo too")

        val projected = requireNotNull(ContextExtensionsRunContext.capture(data, null)).project(source)

        assertEquals(
            listOf("system" to "foo stays", "user" to "bar here", "assistant" to "foo too"),
            projected.pairs(),
        )
        assertSame(source.getJSONObject(2), projected.getJSONObject(2))
        assertEquals("foo here", source.getJSONObject(1).getString("content"))
    }

    private fun book(entries: List<LoreEntry>, scanDepth: Int = 4, tokenBudget: Int = 0) =
        LoreBook(id = "book", name = "Book", scanDepth = scanDepth, tokenBudget = tokenBudget, entries = entries)

    private fun entry(
        id: String,
        content: String = "content $id",
        keys: List<String> = emptyList(),
        secondaryKeys: List<String> = emptyList(),
        selective: Boolean = false,
        constant: Boolean = false,
        position: LorePosition = LorePosition.SYSTEM_END,
        depth: Int = LoreEntry.DEFAULT_DEPTH,
        role: LoreRole = LoreRole.SYSTEM,
        priority: Int = 0,
        order: Int = LoreEntry.DEFAULT_ORDER,
    ) = LoreEntry(
        id = id,
        keys = keys,
        secondaryKeys = secondaryKeys,
        selective = selective,
        content = content,
        constant = constant,
        position = position,
        depth = depth,
        role = role,
        priority = priority,
        order = order,
    )

    private fun messages(vararg items: Pair<String, String>): JSONArray = JSONArray().apply {
        items.forEach { (role, content) -> put(JSONObject().put("role", role).put("content", content)) }
    }

    private fun JSONArray.pairs(): List<Pair<String, String>> =
        (0 until length()).map { getJSONObject(it).let { message -> message.getString("role") to message.getString("content") } }
}

class LoreBookCodecTest {
    @Test
    fun utf8ImportAcceptsLeadingBomWithoutChangingEntryContent() {
        val source = """{"name":"World","entries":{"0":{"key":["dragon"],"content":"first\uFEFFsecond"}}}"""
        for (prefix in listOf("", "\uFEFF")) {
            val book = LoreBookCodec.decode((prefix + source).toByteArray(Charsets.UTF_8), "fallback")
            assertEquals("World", book.name)
            assertEquals(listOf("dragon"), book.entries.single().keys)
            assertEquals("first\uFEFFsecond", book.entries.single().content)
        }
    }

    @Test
    fun decodesWorldInfoObjectEntries() {
        val json = """
            {
              "name": "Atlas",
              "entries": {
                "1": {"uid": 1, "key": ["sea"], "content": "The sea is cold", "position": 4, "depth": 2, "role": 1, "order": 5},
                "0": {"uid": 0, "key": ["/isl(e|and)/i"], "keysecondary": [], "content": "Island lore", "constant": true, "disable": true}
              }
            }
        """.trimIndent()

        val book = LoreBookCodec.decode(json.toByteArray(), fallbackName = "fallback")

        assertEquals("Atlas", book.name)
        assertEquals(listOf("Island lore", "The sea is cold"), book.entries.map { it.content })
        val island = book.entries[0]
        assertTrue(island.constant)
        assertFalse(island.enabled)
        assertTrue(island.useRegex)
        val sea = book.entries[1]
        assertEquals(LorePosition.AT_DEPTH, sea.position)
        assertEquals(2, sea.depth)
        assertEquals(LoreRole.USER, sea.role)
        assertEquals(5, sea.order)
    }

    @Test
    fun decodesCardCharacterBookArrays() {
        val json = """
            {"spec": "chara_card_v2", "data": {"name": "Mira", "character_book": {
              "entries": [
                {"keys": ["tower"], "secondary_keys": ["night"], "selective": true, "content": "Tower lore",
                 "enabled": true, "insertion_order": 7, "position": "before_char"}
              ]
            }}}
        """.trimIndent()

        val book = LoreBookCodec.decode(json.toByteArray(), fallbackName = "fallback")

        assertEquals("Mira", book.name)
        val entry = book.entries.single()
        assertEquals(listOf("tower"), entry.keys)
        assertEquals(listOf("night"), entry.secondaryKeys)
        assertTrue(entry.selective)
        assertEquals(LorePosition.SYSTEM_START, entry.position)
        assertEquals(7, entry.order)
    }

    @Test
    fun rejectsInputWithoutABook() {
        fun problemOf(text: String) = runCatching { LoreBookCodec.decode(text.toByteArray(), "x") }
            .exceptionOrNull()
            .let { (it as LoreBookCodec.ImportException).problem }

        assertEquals(LoreBookCodec.Problem.NOT_JSON, problemOf("not json"))
        assertEquals(LoreBookCodec.Problem.NO_BOOK, problemOf("""{"name": "card"}"""))
        assertEquals(LoreBookCodec.Problem.NO_ENTRIES, problemOf("""{"entries": {}}"""))
        assertEquals(LoreBookCodec.Problem.EMPTY, runCatching { LoreBookCodec.decode(ByteArray(0), "x") }
            .exceptionOrNull().let { (it as LoreBookCodec.ImportException).problem })
    }

    @Test
    fun encodeRoundTripsEntries() {
        val original = LoreBook(
            id = "b",
            name = "Round",
            scanDepth = 6,
            tokenBudget = 2_000,
            recursive = true,
            entries = listOf(
                LoreEntry(
                    id = "e",
                    name = "Gate",
                    keys = listOf("gate"),
                    secondaryKeys = listOf("key"),
                    selective = true,
                    content = "The gate is locked",
                    position = LorePosition.AT_DEPTH,
                    depth = 3,
                    role = LoreRole.ASSISTANT,
                    priority = 9,
                    order = 12,
                ),
            ),
        )

        val decoded = LoreBookCodec.decode(LoreBookCodec.encode(original).toByteArray(), "fallback")

        assertEquals("Round", decoded.name)
        assertEquals(6, decoded.scanDepth)
        assertEquals(2_000, decoded.tokenBudget)
        assertTrue(decoded.recursive)
        val entry = decoded.entries.single()
        assertEquals(original.entries.single().copy(id = entry.id), entry)
    }
}
