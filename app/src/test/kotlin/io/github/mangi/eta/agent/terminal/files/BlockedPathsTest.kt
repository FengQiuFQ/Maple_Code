package io.github.mangi.eta.agent.terminal.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedPathsTest {
    @Test
    fun normalizationIsLexicalAndAbsoluteOnly() {
        assertEquals("/sdcard/DCIM/Camera", BlockedPaths.normalize(" /sdcard//DCIM/./Camera/ "))
        assertEquals("/a/c", BlockedPaths.normalize("/a/b/../c"))
        assertEquals("/", BlockedPaths.normalize("/../.."))
        assertEquals("/", BlockedPaths.normalize("/"))
        assertNull(BlockedPaths.normalize("relative/path"))
        assertNull(BlockedPaths.normalize(""))
        assertNull(BlockedPaths.normalize("/a\u0000b"))
        assertNull(BlockedPaths.normalize("/a\nb"))
    }

    @Test
    fun ruleBlocksItselfAndDescendantsButNotSiblingsWithSharedPrefix() {
        val policy = BlockedPathPolicy(listOf("/data/data/com.example"))
        assertEquals("/data/data/com.example", policy.match("/data/data/com.example"))
        assertEquals("/data/data/com.example", policy.match("/data/data/com.example/files/token.json"))
        assertEquals("/data/data/com.example", policy.match("/data/data/com.example/"))
        assertNull(policy.match("/data/data/com.example2/files"))
        assertNull(policy.match("/data/data"))
        assertNull(policy.match("relative/com.example"))
    }

    @Test
    fun dotDotSegmentsCannotEscapeOrSmuggleIntoARule() {
        val policy = BlockedPathPolicy(listOf("/sdcard/DCIM"))
        assertEquals("/sdcard/DCIM", policy.match("/sdcard/Documents/../DCIM/a.jpg"))
        assertEquals("/sdcard/DCIM", policy.match("/sdcard/DCIM/./Camera/../b.jpg"))
        assertNull(policy.match("/sdcard/DCIM/../Documents/a.txt"))
        assertEquals("/sdcard/DCIM", policy.match("/../../sdcard//DCIM"))
    }

    @Test
    fun sharedStorageAliasesAreEquivalentAndCaseInsensitive() {
        val policy = BlockedPathPolicy(listOf("/sdcard/DCIM"))
        listOf(
            "/storage/emulated/0/DCIM/x.jpg",
            "/storage/emulated/0/dcim/x.jpg",
            "/storage/self/primary/DCIM",
            "/data/media/0/DCIM/Camera",
            "/mnt/sdcard/Dcim/a",
        ).forEach { path -> assertEquals(path, "/sdcard/DCIM", policy.match(path)) }
        assertNull(policy.match("/storage/emulated/0/DCIM2"))
        assertNull(policy.match("/storage/emulated/10/DCIM"))
    }

    @Test
    fun nonSharedStorageRulesStayCaseSensitive() {
        val policy = BlockedPathPolicy(listOf("/data/local/tmp/Secret"))
        assertEquals("/data/local/tmp/Secret", policy.match("/data/local/tmp/Secret/key"))
        assertNull(policy.match("/data/local/tmp/secret/key"))
    }

    @Test
    fun rootRuleIsIgnoredAndRejected() {
        assertTrue(BlockedPathPolicy(listOf("/", "/..")).isEmpty)
        assertEquals(BlockedPaths.RuleError.WHOLE_FILESYSTEM, BlockedPaths.validate("/", emptyList()))
        assertEquals(BlockedPaths.RuleError.WHOLE_FILESYSTEM, BlockedPaths.validate("/a/..", emptyList()))
    }

    @Test
    fun validationReportsInvalidDuplicateAndLimit() {
        assertEquals(BlockedPaths.RuleError.INVALID_PATH, BlockedPaths.validate("sdcard/DCIM", emptyList()))
        assertEquals(BlockedPaths.RuleError.INVALID_PATH, BlockedPaths.validate("   ", emptyList()))
        assertEquals(BlockedPaths.RuleError.INVALID_PATH, BlockedPaths.validate("/" + "a".repeat(BlockedPaths.MAX_RULE_CHARS), emptyList()))
        assertEquals(BlockedPaths.RuleError.DUPLICATE, BlockedPaths.validate("/sdcard/dcim/", listOf("/sdcard/DCIM")))
        assertNull(BlockedPaths.validate("/data/local/tmp/secret", listOf("/data/local/tmp/Secret")))
        val full = List(BlockedPaths.MAX_RULES) { "/rule/$it" }
        assertEquals(BlockedPaths.RuleError.TOO_MANY, BlockedPaths.validate("/another", full))
        assertNull(BlockedPaths.validate("/sdcard/Download/../Documents", emptyList()))
    }

    @Test
    fun encodingRoundTripsAndDecodingSkipsBadEntries() {
        val rules = listOf("/sdcard/DCIM", "/data/data/com.example")
        assertEquals(rules, BlockedPaths.decode(BlockedPaths.encode(rules)))
        assertEquals(
            listOf("/sdcard/DCIM", "/data/x"),
            BlockedPaths.decode("""["/sdcard/DCIM/", "relative", "/", "/SDCARD/dcim", "/data/./x", 5]"""),
        )
        assertEquals(emptyList<String>(), BlockedPaths.decode("not json"))
        assertEquals(emptyList<String>(), BlockedPaths.decode(null))
    }
}
