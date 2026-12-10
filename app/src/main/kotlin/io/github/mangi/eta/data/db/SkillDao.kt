package io.github.mangi.eta.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
internal interface SkillDao {
    @Query("SELECT * FROM skill_registry ORDER BY skill_id ASC")
    suspend fun registryEntries(): List<SkillRegistryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRegistryEntry(entry: SkillRegistryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRegistryEntries(entries: List<SkillRegistryEntity>)

    @Query("SELECT * FROM skill_groups ORDER BY sort_order ASC, id ASC")
    suspend fun groups(): List<SkillGroupEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingGroups(groups: List<SkillGroupEntity>)

    @Insert
    suspend fun insertGroup(group: SkillGroupEntity)

    @Query("UPDATE skill_groups SET sort_order = :sortOrder WHERE id = :groupId")
    suspend fun updateGroupSortOrder(groupId: String, sortOrder: Int)

    @Query("SELECT * FROM skill_group_memberships ORDER BY skill_id ASC")
    suspend fun groupMemberships(): List<SkillGroupMembershipEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setGroupMembership(membership: SkillGroupMembershipEntity)

    @Transaction
    suspend fun createGroup(id: String, name: String) {
        val nextOrder = groups().maxOfOrNull { it.sortOrder }?.plus(1) ?: 0
        insertGroup(SkillGroupEntity(id = id, name = name, sortOrder = nextOrder))
    }

    @Transaction
    suspend fun moveGroup(groupId: String, offset: Int): Boolean {
        val ordered = groups().toMutableList()
        val currentIndex = ordered.indexOfFirst { it.id == groupId }
        if (currentIndex < 0) return false
        val targetIndex = (currentIndex.toLong() + offset).coerceIn(0, ordered.lastIndex.toLong()).toInt()
        if (targetIndex == currentIndex) return true
        val group = ordered.removeAt(currentIndex)
        ordered.add(targetIndex, group)
        ordered.forEachIndexed { index, entry ->
            if (entry.sortOrder != index) updateGroupSortOrder(entry.id, index)
        }
        return true
    }

    @Query("DELETE FROM skill_registry")
    suspend fun deleteRegistryEntries()

    @Query("DELETE FROM skill_registry WHERE skill_id = :skillId")
    suspend fun deleteRegistryEntry(skillId: String)

    @Transaction
    suspend fun replaceRegistry(entries: List<SkillRegistryEntity>) {
        deleteRegistryEntries()
        if (entries.isNotEmpty()) {
            insertRegistryEntries(entries)
        }
    }
}
