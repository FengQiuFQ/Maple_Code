package io.github.mangi.eta.agent.skill

import org.junit.Assert.*
import org.junit.Test

class SkillDiscoveryTest {
    private val entries = listOf(skill("android-analysis", "Android APK 分析"), skill("other-android", "Android 文档"), skill("notes", "记录"))
    private val groups = listOf(SkillGroup("mobile", "手机", listOf("android-analysis", "other-android")), SkillGroup("work", "工作流", listOf("notes")))

    @Test
    fun exactNamesRankFirstAndMultipleTermsMatchMetadataWithoutLoadingBodies() {
        assertEquals(listOf("android-analysis"), search("Android APK").entries.map { it.id })
        assertEquals("other-android", search("other-android").entries.first().id)
        assertEquals(3, search("").total)
    }

    @Test
    fun groupsAndPaginationKeepEverySkillReachable() {
        val first = search("", "手机", limit = 1)
        assertEquals(2, first.total)
        assertEquals(1, first.nextOffset)
        val second = search("", "mobile", offset = first.nextOffset!!, limit = 1)
        assertEquals("other-android", second.entries.single().id)
        assertNull(second.nextOffset)
        assertTrue(search("", "missing").entries.isEmpty())
        assertEquals("mobile", first.groupsBySkill.getValue(first.entries.single().id).id)
    }

    private fun search(query: String, group: String = "", offset: Int = 0, limit: Int = 50) =
        SkillDiscovery.search(entries, groups, query, group, offset, limit)

    private fun skill(id: String, description: String) = SkillIndexEntry(
        id = id, name = id, description = description, rootPath = "/skills/$id", skillFilePath = "/skills/$id/SKILL.md",
        hasScripts = false, hasReferences = true, hasAssets = false, hasEvals = false,
    )
}
