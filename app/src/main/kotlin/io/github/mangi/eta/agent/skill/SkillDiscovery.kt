package io.github.mangi.eta.agent.skill

import java.util.Locale

/** 仅检索已启用的元信息；不加载正文，不改动用户分组或合并相似技能。 */
internal object SkillDiscovery {
    data class Page(
        val entries: List<SkillIndexEntry>,
        val total: Int,
        val nextOffset: Int?,
        val groupsBySkill: Map<String, SkillGroup>,
    )

    fun search(
        entries: List<SkillIndexEntry>,
        groups: List<SkillGroup>,
        query: String,
        group: String,
        offset: Int,
        limit: Int,
    ): Page {
        val normalized = query.trim().lowercase(Locale.ROOT)
        val terms = normalized.split(Regex("\\s+")).filter(String::isNotBlank)
        val groupsBySkill = buildMap { groups.forEach { group -> group.skillIds.forEach { put(it, group) } } }
        val matches = entries.filter { entry ->
            val membership = groupsBySkill[entry.id]
            val groupMatches = group.isBlank() || membership?.id.equals(group, ignoreCase = true) ||
                membership?.name?.takeIf(String::isNotBlank)?.equals(group, ignoreCase = true) == true
            val metadata = listOf(entry.id, entry.name, entry.description, entry.skillFilePath, entry.rootPath,
                membership?.id.orEmpty(), membership?.name.orEmpty(), entry.metadata.values.joinToString(" "))
                .joinToString(" ").lowercase(Locale.ROOT)
            groupMatches && terms.all { it in metadata }
        }.sortedWith(compareByDescending<SkillIndexEntry> {
            normalized.isNotBlank() && (it.id.lowercase(Locale.ROOT) == normalized || it.name.lowercase(Locale.ROOT) == normalized)
        })
        val page = matches.drop(offset).take(limit)
        val next = offset + page.size
        return Page(page, matches.size, next.takeIf { it < matches.size }, groupsBySkill)
    }
}
