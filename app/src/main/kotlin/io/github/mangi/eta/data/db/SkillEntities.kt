package io.github.mangi.eta.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "skill_registry")
internal data class SkillRegistryEntity(
    @PrimaryKey @ColumnInfo(name = "skill_id") val skillId: String,
    val enabled: Boolean,
    val source: String,
    @ColumnInfo(name = "install_state") val installState: String,
)

@Entity(tableName = "skill_groups")
internal data class SkillGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
)

@Entity(
    tableName = "skill_group_memberships",
    foreignKeys = [
        ForeignKey(
            entity = SkillGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["group_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["group_id"])],
)
internal data class SkillGroupMembershipEntity(
    @PrimaryKey @ColumnInfo(name = "skill_id") val skillId: String,
    @ColumnInfo(name = "group_id") val groupId: String,
)
