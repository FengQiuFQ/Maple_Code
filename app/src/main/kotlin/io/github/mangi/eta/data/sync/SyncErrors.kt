package io.github.mangi.eta.data.sync

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.share.MapleAppResult

internal object SyncErrors {
    fun failure(result: MapleAppResult.Failure): String = when (result.code) {
        "sync_invalid_request" -> AppStrings.get(R.string.data_sync_invalid_parameters, "同步参数格式有误，请刷新后重试")
        "sync_forbidden" -> AppStrings.get(R.string.data_sync_account_mismatch, "当前账户与同步空间不匹配，请重新登录")
        "sync_not_enabled" -> AppStrings.get(R.string.data_sync_setup_required, "云端口令已清除，请重新设置同步口令")
        "sync_item_too_large" -> AppStrings.get(R.string.data_sync_payload_too_large, "压缩后的同步条目超过 4 MiB 上限")
        "sync_quota_exceeded" -> AppStrings.get(R.string.data_sync_quota_exceeded, "云同步空间已满，请减少同步内容后重试")
        "sync_conflict" -> AppStrings.get(R.string.data_sync_conflict, "云端数据已更新，请刷新后重试")
        "sync_cursor_expired" -> AppStrings.get(R.string.data_sync_cursor_expired, "同步进度已重置，请重新同步")
        "sync_unavailable" -> AppStrings.get(R.string.data_sync_service_error, "Maple_AI 暂未完成同步，请重试")
        else -> result.message
    }

    fun invalidKeyCheck(): String = AppStrings.get(
        R.string.data_sync_key_check_invalid, "云端口令校验块格式有误，请刷新后重试",
    )

    fun notReady(): String = AppStrings.get(R.string.data_sync_not_ready, "同步状态尚未就绪，请刷新后重试")

    fun keyChanged(): String = AppStrings.get(R.string.data_sync_key_changed, "云端同步口令已更换，请重新输入口令")
}
