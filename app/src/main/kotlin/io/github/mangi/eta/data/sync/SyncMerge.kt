package io.github.mangi.eta.data.sync

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/** 同步条目的种类，与 docs/MAPLE_AI_BACKEND.md §3.8 一致。 */
object SyncKinds {
    const val SETTINGS = "settings"
    const val PROVIDER = "provider"
    const val CHARACTER = "character"
    const val MEMORY = "memory"
    const val CONVERSATION = "conversation"
    const val SCHEDULED_TASK = "scheduled_task"
    val ALL = listOf(SETTINGS, PROVIDER, CHARACTER, MEMORY, CONVERSATION, SCHEDULED_TASK)
}

/** 一条明文记录。[updatedAt] 为毫秒；[deleted] 为 true 时 [payload] 为空（墓碑）。 */
@Serializable
data class SyncRecord(
    val kind: String,
    val id: String,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val payload: String = "",
) {
    val hash: String get() = SyncHash.of(if (deleted) "\u0000deleted" else payload)
}

object SyncHash {
    fun of(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** 合并结果：保留哪一边，以及需要做的动作。 */
sealed interface SyncMergeDecision {
    /** 两边内容相同，什么都不做。 */
    data object InSync : SyncMergeDecision

    /** 本机较新：上传本机版本。 */
    data class PushLocal(val record: SyncRecord) : SyncMergeDecision

    /** 云端较新：写入本机。 */
    data class ApplyRemote(val record: SyncRecord) : SyncMergeDecision
}

/**
 * 冲突处理：按条目整体比较，修改时间较新的一方胜出（删除也是一次修改，以墓碑参与比较）；
 * 时间相同时以云端为准，保证多台设备得出同一结果。
 */
object SyncMerge {
    fun decide(local: SyncRecord?, remote: SyncRecord?): SyncMergeDecision {
        if (local == null && remote == null) return SyncMergeDecision.InSync
        if (remote == null) return SyncMergeDecision.PushLocal(local!!)
        if (local == null) return SyncMergeDecision.ApplyRemote(remote)
        if (local.hash == remote.hash) return SyncMergeDecision.InSync
        return if (local.updatedAt > remote.updatedAt) {
            SyncMergeDecision.PushLocal(local)
        } else {
            SyncMergeDecision.ApplyRemote(remote)
        }
    }
}
