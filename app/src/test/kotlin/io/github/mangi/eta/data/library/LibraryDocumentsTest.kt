package io.github.mangi.eta.data.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LibraryDocumentsTest {
    private val sample = """
        ---
        name: 代码审查
        scenario: coding
        description: 按严重程度列出问题并给出修改建议
        tags: review, 代码
        ---

        你是一名代码审查者。

        先列出会导致错误的问题。
    """.trimIndent()

    @Test
    fun promptParsesHeaderAndNormalizedBody() {
        val draft = PromptDocument.parse("\uFEFF" + sample.replace("\n", "\r\n"))
        assertEquals("代码审查", draft.name)
        assertEquals(LibraryScenario.Coding, draft.scenario)
        assertEquals("按严重程度列出问题并给出修改建议", draft.description)
        assertEquals(listOf("review", "代码"), draft.tags)
        assertEquals(DEFAULT_LIBRARY_LANGUAGE, draft.language)
        assertEquals("你是一名代码审查者。\n\n先列出会导致错误的问题。", draft.body)
    }

    @Test
    fun promptRenderRoundTripsAndKeepsBodyHash() {
        val draft = PromptDocument.parse(sample)
        val rendered = PromptDocument.render(draft)
        assertTrue(rendered.startsWith("---\nname: 代码审查\nscenario: coding\n"))
        assertTrue(rendered.endsWith("先列出会导致错误的问题。\n"))
        assertEquals(draft, PromptDocument.parse(rendered))
        // 索引里的 sha256 按正文（结束分隔线之后、去掉首尾空白）的 UTF-8 字节计算，和 library.py 一致。
        assertEquals(PromptDocument.sha256(draft.body), PromptDocument.sha256(PromptDocument.bodyOf(rendered)))
        assertEquals(64, PromptDocument.sha256(draft.body).length)
    }

    @Test
    fun promptRenderWritesLanguageOnlyWhenNotDefault() {
        val draft = PromptDocument.parse(sample)
        assertTrue("language:" !in PromptDocument.render(draft))
        val english = PromptDocument.render(draft.copy(language = "en"))
        assertTrue("language: en\n" in english)
        assertEquals("en", PromptDocument.parse(english).language)
    }

    @Test
    fun promptValidationReportsFirstProblem() {
        val draft = PromptDocument.parse(sample)
        assertNull(PromptDocument.validate(draft))
        assertNotNull(PromptDocument.validate(draft.copy(name = "  ")))
        assertNotNull(PromptDocument.validate(draft.copy(name = "名".repeat(PromptDocument.NAME_MAX + 1))))
        assertNotNull(PromptDocument.validate(draft.copy(description = "")))
        assertNotNull(PromptDocument.validate(draft.copy(body = " \n\t")))
        assertNotNull(PromptDocument.validate(draft.copy(body = "a".repeat(PromptDocument.BODY_MAX + 1))))
        assertNotNull(PromptDocument.validate(draft.copy(tags = List(PromptDocument.TAGS_MAX + 1) { "t$it" })))
        assertNotNull(PromptDocument.validate(draft.copy(tags = listOf("x".repeat(PromptDocument.TAG_MAX + 1)))))
        assertNotNull(PromptDocument.validate(draft.copy(language = "Chinese")))
        assertNotNull(PromptDocument.validate(draft.copy(body = "a\u0007b")))
    }

    @Test
    fun promptParseRejectsBrokenHeaders() {
        assertFormatError("name: x\n---\nbody")
        assertFormatError("---\nname: x\nscenario: coding\ndescription: d\nbody")
        assertFormatError("---\nname: x\nscenario: nowhere\ndescription: d\n---\nbody")
        assertFormatError("---\nname: x\nauthor: me\nscenario: coding\ndescription: d\n---\nbody")
        assertFormatError("---\nname: x\nname: y\nscenario: coding\ndescription: d\n---\nbody")
    }

    @Test
    fun splitTagsAcceptsChineseSeparators() {
        assertEquals(listOf("a", "b", "c", "d"), splitTags(" a, b，c、d ,, "))
    }

    private val skillMd = """
        ---
        name: logcat-triage
        description: >
          Read a logcat dump and point at the
          first exception that matters.
        metadata:
          owner: maple
          title: 旧标题
        ---

        # Logcat triage

        Steps.
    """.trimIndent()

    @Test
    fun skillHeaderReadsFoldedScalarsAndMetadata() {
        val header = SkillDocument.parseHeader(skillMd)
        assertEquals("logcat-triage", header.name)
        assertEquals("Read a logcat dump and point at the first exception that matters.", header.description)
        assertEquals("旧标题", header.title)
        assertNull(header.scenario)
        assertEquals(emptyList<String>(), header.tags)
    }

    @Test
    fun skillLibraryMetadataReplacesOwnKeysAndKeepsOthers() {
        val rewritten = SkillDocument.withLibraryMetadata(
            skillMd,
            SkillDocument.LibraryMetadata(title = "Logcat 排查", scenario = LibraryScenario.Coding, tags = listOf("android", "日志")),
        )
        val header = SkillDocument.parseHeader(rewritten)
        assertEquals("Logcat 排查", header.title)
        assertEquals("coding", header.scenario)
        assertEquals(listOf("android", "日志"), header.tags)
        assertTrue("  owner: maple" in rewritten)
        assertTrue("旧标题" !in rewritten)
        assertTrue(rewritten.endsWith("# Logcat triage\n\nSteps."))
        // 再写一次结果不变，重新提交不会累积重复的 metadata。
        assertEquals(
            rewritten,
            SkillDocument.withLibraryMetadata(
                rewritten,
                SkillDocument.LibraryMetadata(title = "Logcat 排查", scenario = LibraryScenario.Coding, tags = listOf("android", "日志")),
            ),
        )
    }

    @Test
    fun skillPackageValidation() {
        val md = SkillDocument.withLibraryMetadata(
            skillMd,
            SkillDocument.LibraryMetadata(title = "Logcat 排查", scenario = LibraryScenario.Coding, tags = emptyList()),
        ).toByteArray()
        val ok = listOf(
            SkillDocument.UploadFile("SKILL.md", md),
            SkillDocument.UploadFile("references/exceptions.md", "x".toByteArray()),
        )
        assertNull(SkillDocument.validatePackage("logcat-triage", ok))
        // 目录名与 name 不一致
        assertNotNull(SkillDocument.validatePackage("other-name", ok))
        // 缺少 SKILL.md
        assertNotNull(SkillDocument.validatePackage("logcat-triage", ok.drop(1)))
        // 以点开头或含非法字符的路径
        assertNotNull(SkillDocument.validatePackage("logcat-triage", ok + SkillDocument.UploadFile(".hidden", byteArrayOf(1))))
        assertNotNull(SkillDocument.validatePackage("logcat-triage", ok + SkillDocument.UploadFile("a b.txt", byteArrayOf(1))))
        // 单个文件过大
        val big = ByteArray((SkillDocument.FILE_BYTES_MAX + 1).toInt())
        assertNotNull(SkillDocument.validatePackage("logcat-triage", ok + SkillDocument.UploadFile("big.bin", big)))
        // 缺少场景（库要求 metadata 里有 scenario）
        assertNotNull(SkillDocument.validatePackage("logcat-triage", listOf(SkillDocument.UploadFile("SKILL.md", skillMd.toByteArray()))))
    }

    @Test
    fun skillNamesFollowTheSpec() {
        assertTrue(SkillDocument.isValidName("logcat-triage"))
        assertTrue(SkillDocument.isValidName("a1"))
        assertTrue(!SkillDocument.isValidName("Logcat"))
        assertTrue(!SkillDocument.isValidName("double--hyphen"))
        assertTrue(!SkillDocument.isValidName("-leading"))
        assertTrue(!SkillDocument.isValidName("a".repeat(SkillDocument.NAME_MAX + 1)))
    }

    @Test
    fun reviewReasonsAreReadFromTheBotComment() {
        val body = """
            <!-- maple-library-review -->
            **自动审核未通过**

            - 名称不能超过 40 个字
            - `tags` 最多 5 个

            修改后推送到同一个分支即可重新审核。
        """.trimIndent()
        assertEquals(listOf("名称不能超过 40 个字", "tags 最多 5 个"), LibraryRemote.reasonsFrom(body))
        assertEquals(emptyList<String>(), LibraryRemote.reasonsFrom("<!-- maple-library-review -->\n**通过**"))
    }

    @Test
    fun suggestedSlugsAreValid() {
        assertEquals("code-review", CommunityLibraryStore.suggestSlug("Code Review"))
        assertEquals("android-dev-14", CommunityLibraryStore.suggestSlug("Android Dev 14!"))
        val fallback = CommunityLibraryStore.suggestSlug("代码审查")
        assertTrue(fallback, Regex("^[a-z0-9][a-z0-9-]{1,47}$").matches(fallback))
    }

    private fun assertFormatError(text: String) {
        try {
            PromptDocument.parse(text)
            fail("expected LibraryFormatException for: $text")
        } catch (_: LibraryFormatException) {
        }
    }
}
