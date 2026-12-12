package io.github.mangi.eta.agent.skill

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.room.withTransaction
import io.github.mangi.eta.R
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.SkillGroupEntity
import io.github.mangi.eta.data.db.SkillGroupMembershipEntity
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

enum class BuiltinSkillGroup(val id: String) {
    WORKFLOW("workflow"),
    DOCUMENTS("documents"),
    RESEARCH("research"),
    MOBILE("mobile"),
    SOFTWARE("software"),
    WEB("web"),
    GRAPHICS("graphics"),
    UNGROUPED("ungrouped"),
}

@Immutable
data class SkillGroup(
    val id: String,
    val name: String,
    val skillIds: List<String>,
) {
    fun displayName(context: Context): String = name.ifBlank {
        context.getString(
            when (id) {
                BuiltinSkillGroup.WORKFLOW.id -> R.string.maple_skills_group_workflow
                BuiltinSkillGroup.DOCUMENTS.id -> R.string.maple_skills_group_documents
                BuiltinSkillGroup.RESEARCH.id -> R.string.maple_skills_group_research
                BuiltinSkillGroup.MOBILE.id -> R.string.maple_skills_group_mobile
                BuiltinSkillGroup.SOFTWARE.id -> R.string.maple_skills_group_software
                BuiltinSkillGroup.WEB.id -> R.string.maple_skills_group_web
                BuiltinSkillGroup.GRAPHICS.id -> R.string.maple_skills_group_graphics
                else -> R.string.maple_skills_group_ungrouped
            },
        )
    }
}

@Immutable
data class SkillManagementSnapshot(
    val skills: List<SkillIndexEntry>,
    val groups: List<SkillGroup>,
)

enum class SkillGroupError {
    NAME_REQUIRED,
    NAME_TOO_LONG,
    NAME_DUPLICATE,
    GROUP_NOT_FOUND,
    SKILL_NOT_FOUND,
}

class SkillGroupException(val reason: SkillGroupError) : IllegalArgumentException(reason.name)

/** 分组独立于安装注册表，正文更新、移除和重装均保留用户的归组与排序。 */
internal class SkillGroupStore(context: Context) {
    private val appContext = context.applicationContext
    private val defaultGroups = BuiltinSkillGroup.entries.mapIndexed { index, group ->
        SkillGroupEntity(id = group.id, name = "", sortOrder = index)
    }

    fun snapshot(
        skills: List<SkillIndexEntry>,
        builtinGroups: Map<String, String>,
    ): SkillManagementSnapshot = runBlocking(Dispatchers.IO) {
        // 调用方已持有跨进程 SkillMutationLock；首次真正修改分组时再落库。
        val dao = EtaDatabase.get(appContext).skillDao()
        val stored = dao.groups()
        val groupIds = stored.mapTo(mutableSetOf()) { it.id }
        val missing = defaultGroups.filter { groupIds.add(it.id) }
        val groups = if (missing.isEmpty()) stored else (stored + missing).sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val memberships = if (stored.isEmpty()) emptyMap() else dao.groupMemberships().associate { it.skillId to it.groupId }
        val groupedSkills = skills.groupBy { skill ->
            memberships[skill.id]?.takeIf { it in groupIds }
                ?: builtinGroups[skill.id]?.takeIf { skill.source == BUILTIN_SKILL_SOURCE && it in groupIds }
                ?: BuiltinSkillGroup.UNGROUPED.id
        }
        SkillManagementSnapshot(
            skills = skills,
            groups = groups.map { group ->
                SkillGroup(
                    id = group.id,
                    name = group.name,
                    skillIds = groupedSkills[group.id].orEmpty().map { it.id },
                )
            },
        )
    }

    fun create(name: String): String = runBlocking(Dispatchers.IO) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) throw SkillGroupException(SkillGroupError.NAME_REQUIRED)
        if (trimmedName.length > 80) throw SkillGroupException(SkillGroupError.NAME_TOO_LONG)
        val database = EtaDatabase.get(appContext)
        database.withTransaction {
            val dao = database.skillDao()
            dao.insertMissingGroups(defaultGroups)
            if (dao.groups().any { it.name.equals(trimmedName, ignoreCase = true) }) {
                throw SkillGroupException(SkillGroupError.NAME_DUPLICATE)
            }
            val id = "user-${UUID.randomUUID()}"
            dao.createGroup(id, trimmedName)
            id
        }
    }

    fun moveSkill(skillId: String, groupId: String) = runBlocking(Dispatchers.IO) {
        val database = EtaDatabase.get(appContext)
        database.withTransaction {
            val dao = database.skillDao()
            dao.insertMissingGroups(defaultGroups)
            if (dao.groups().none { it.id == groupId }) throw SkillGroupException(SkillGroupError.GROUP_NOT_FOUND)
            dao.setGroupMembership(SkillGroupMembershipEntity(skillId = skillId, groupId = groupId))
        }
    }

    fun moveGroup(groupId: String, offset: Int) = runBlocking(Dispatchers.IO) {
        val database = EtaDatabase.get(appContext)
        database.withTransaction {
            val dao = database.skillDao()
            dao.insertMissingGroups(defaultGroups)
            if (!dao.moveGroup(groupId, offset)) throw SkillGroupException(SkillGroupError.GROUP_NOT_FOUND)
        }
    }
}
