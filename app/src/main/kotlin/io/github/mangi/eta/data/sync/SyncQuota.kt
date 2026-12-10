package io.github.mangi.eta.data.sync

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings

internal const val SYNC_STORAGE_LIMIT_BYTES = 8L * 1024 * 1024

internal val SyncServerState.effectiveQuotaBytes: Long
    get() = minOf(quotaBytes.coerceAtLeast(0), SYNC_STORAGE_LIMIT_BYTES)

/** 一次同步的密文字节预算；服务端事务仍负责核对其他设备的并发写入。 */
internal class SyncQuota(state: SyncServerState) {
    private val limit = state.effectiveQuotaBytes
    private var used = state.usedBytes.coerceAtLeast(0)
    val usedBytes: Long get() = used

    fun checkChange(previousSize: Long, nextSize: Long) {
        val nextUsed = (used - previousSize.coerceAtLeast(0)).coerceAtLeast(0) + nextSize
        // 历史数据超过新配额时允许等量替换或缩减，不删除用户数据。
        check(nextUsed <= limit || nextUsed <= used) {
            AppStrings.get(R.string.data_sync_quota_exceeded, "云同步空间已满，请减少同步内容后重试")
        }
    }

    fun applyChange(previousSize: Long, nextSize: Long) {
        used = (used - previousSize.coerceAtLeast(0)).coerceAtLeast(0) + nextSize
    }
}
