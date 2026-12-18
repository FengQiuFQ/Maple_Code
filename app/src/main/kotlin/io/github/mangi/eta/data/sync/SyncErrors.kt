package io.github.mangi.eta.data.sync

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.account.MapleServiceErrors
import io.github.mangi.eta.data.share.MapleAppResult

internal object SyncErrors {
    fun failure(result: MapleAppResult.Failure): String =
        translate(result.code) ?: translate(result.message)
            ?: MapleServiceErrors.describe(result.code, result.message, result.status ?: 0)

    fun translate(value: String?): String? = when (value?.trim()?.lowercase()) {
        "sync_invalid_request", "invalid cloud sync parameters" ->
            AppStrings.get(R.string.data_sync_invalid_parameters, "同步参数格式有误，请刷新后重试")
        "sync_forbidden", "cloud sync user does not match this tenant" ->
            AppStrings.get(R.string.data_sync_account_mismatch, "当前账户与同步空间不匹配，请重新登录")
        "sync_not_enabled", "cloud sync is not enabled" ->
            AppStrings.get(R.string.data_sync_setup_required, "云端口令已清除，请重新设置同步口令")
        "sync_item_too_large", "cloud sync ciphertext exceeds 4 mib" ->
            AppStrings.get(R.string.data_sync_payload_too_large, "压缩后的同步条目超过 4 MiB 上限")
        "sync_quota_exceeded", "cloud sync storage quota exceeded" ->
            AppStrings.get(R.string.data_sync_quota_exceeded, "云同步空间已满，请减少同步内容后重试")
        "sync_conflict", "cloud sync revision conflict" ->
            AppStrings.get(R.string.data_sync_conflict, "云端数据已更新，请刷新后重试")
        "sync_cursor_expired", "cloud sync cursor is stale; restart synchronization" ->
            AppStrings.get(R.string.data_sync_cursor_expired, "同步进度已重置，请重新同步")
        "sync_unavailable", "cloud sync operation failed" ->
            AppStrings.get(R.string.data_sync_service_error, "Maple_AI 暂未完成同步，请重试")
        else -> null
    }

    fun signedOut(): String = AppStrings.get(R.string.data_sync_signed_out, "登录 Maple_AI 后可使用云同步")

    fun unavailable(): String = AppStrings.get(R.string.data_sync_unavailable, "Maple_AI 暂未提供云同步")

    fun invalidKeyCheck(): String = AppStrings.get(
        R.string.data_sync_key_check_invalid, "云端口令校验块格式有误，请刷新后重试",
    )

    fun notReady(): String = AppStrings.get(R.string.data_sync_not_ready, "同步状态尚未就绪，请刷新后重试")

    fun keyChanged(): String = AppStrings.get(R.string.data_sync_key_changed, "云端同步口令已更换，请重新输入口令")
}
