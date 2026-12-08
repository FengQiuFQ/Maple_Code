package io.github.mangi.eta.ui.screens.permissions

import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.model.PermissionHealthUiState
import io.github.mangi.eta.ui.model.PermissionStatusUi

/**
 * 影响 Agent 正常运行的核心权限项，与主界面的权限提醒点同一口径；
 * 设置主页“权限”一行的待处理数只统计这些项。
 */
internal val PermissionAttentionIds: Set<String> = setOf(
    "background",
    "overlay",
    "accessibility",
    "notifications",
)

/** 核心权限中缺失或需要处理的项数；检查结果尚未返回时为 null。 */
internal fun PermissionHealthUiState.attentionCountOrNull(): Int? {
    if (items.isEmpty()) return null
    return items.count { item ->
        item.id in PermissionAttentionIds &&
            (item.status == PermissionStatusUi.Missing || item.status == PermissionStatusUi.Warning)
    }
}

/** 权限状态在行尾的语义色：缺失为危险色，需处理为警示色，其余保持中性。 */
internal fun PermissionStatusUi.tone(): MapleTone = when (this) {
    PermissionStatusUi.Available -> MapleTone.Neutral
    PermissionStatusUi.Warning -> MapleTone.Warning
    PermissionStatusUi.Missing -> MapleTone.Danger
    PermissionStatusUi.Disabled -> MapleTone.Neutral
}
