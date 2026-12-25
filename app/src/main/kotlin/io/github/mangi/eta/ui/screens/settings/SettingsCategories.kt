package io.github.mangi.eta.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.TheaterComedy
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.navigation.SettingsCategory

/** 分类页里的一组设置项；[titleRes] 为空时这组不显示标题。 */
internal class SettingsRowGroup(
    val key: String,
    @StringRes val titleRes: Int?,
    val rows: List<String>,
)

/** 设置主页直接展示的一组：账户、模型服务商、默认模型与思考，进入设置后最常改的几项。 */
internal val SettingsHomeRows = listOf(
    "account",
    "providers",
    "default_model",
    "thinking",
)

/** “关于”留在设置主页最后一行，版本号一眼可见。 */
internal const val SETTINGS_ABOUT_ROW = "about"

/** 设置主页“Agent 能力”组里的分类入口；角色扮演单独一项，不再收在对话与上下文里。 */
internal val SettingsAgentCategories = listOf(
    SettingsCategory.Conversation,
    SettingsCategory.Roleplay,
    SettingsCategory.Extensions,
    SettingsCategory.Tools,
    SettingsCategory.PhoneSystem,
)

/** 设置主页“应用设置”组里直接展示的设置项：外观（主题）与语言各占一行，不再收进分类。 */
internal val SettingsAppRows = listOf(
    "appearance",
    "language",
)

/** 设置主页“应用设置”组里的分类入口，排在 [SettingsAppRows] 之后，组末再接“关于”。 */
internal val SettingsAppCategories = listOf(
    SettingsCategory.Data,
)

private val ConversationGroups = listOf(
    SettingsRowGroup(
        key = "context",
        titleRes = R.string.maple_settings_sub_context,
        rows = listOf("system_prompt", "memory", "conversation_groups", "auto_compaction", "conversation_title", "quick_messages"),
    ),
)

private val RoleplayGroups = listOf(
    SettingsRowGroup(
        key = "roleplay",
        titleRes = null,
        rows = listOf("characters", "lore_books", "regex_rules"),
    ),
)

private val ExtensionGroups = listOf(
    SettingsRowGroup(
        key = "extensions",
        titleRes = R.string.maple_settings_sub_extensions,
        rows = listOf("skills", "mcp", "plugins"),
    ),
    SettingsRowGroup(
        key = "automation",
        titleRes = R.string.maple_settings_sub_automation,
        rows = listOf("subagents", "scheduled_tasks"),
    ),
)

private val ToolGroups = listOf(
    SettingsRowGroup(
        key = "tools",
        titleRes = R.string.maple_settings_sub_tools,
        rows = listOf("tools", "browser_tools", "web_tools", "image_generation", "speech", "blocked_paths"),
    ),
    SettingsRowGroup(
        key = "runtime",
        titleRes = R.string.maple_settings_sub_runtime,
        rows = listOf("terminal", "linux_environment", "local_server"),
    ),
)

private val PhoneSystemGroups = listOf(
    SettingsRowGroup(
        key = "phone",
        titleRes = R.string.maple_settings_sub_phone,
        rows = listOf("phone", "maple_dive", "virtual_display"),
    ),
    SettingsRowGroup(
        key = "system",
        titleRes = R.string.maple_settings_sub_system,
        rows = listOf("system_entry", "permissions", "background_run"),
    ),
)

private val DataGroups = listOf(
    SettingsRowGroup(
        key = "data",
        titleRes = null,
        rows = listOf("data_backup", "cloud_sync", "conversation_share"),
    ),
)

internal val SettingsCategory.groups: List<SettingsRowGroup>
    get() = when (this) {
        SettingsCategory.Conversation -> ConversationGroups
        SettingsCategory.Roleplay -> RoleplayGroups
        SettingsCategory.Extensions -> ExtensionGroups
        SettingsCategory.Tools -> ToolGroups
        SettingsCategory.PhoneSystem -> PhoneSystemGroups
        SettingsCategory.Data -> DataGroups
    }

@get:StringRes
internal val SettingsCategory.titleRes: Int
    get() = when (this) {
        SettingsCategory.Conversation -> R.string.maple_settings_cat_conversation
        SettingsCategory.Roleplay -> R.string.maple_settings_sub_roleplay
        SettingsCategory.Extensions -> R.string.maple_settings_cat_extensions
        SettingsCategory.Tools -> R.string.maple_settings_group_tools_runtime
        SettingsCategory.PhoneSystem -> R.string.maple_settings_cat_phone_system
        SettingsCategory.Data -> R.string.maple_settings_cat_data
    }

@get:StringRes
internal val SettingsCategory.summaryRes: Int
    get() = when (this) {
        SettingsCategory.Conversation -> R.string.maple_settings_cat_conversation_summary
        SettingsCategory.Roleplay -> R.string.maple_settings_cat_roleplay_summary
        SettingsCategory.Extensions -> R.string.maple_settings_cat_extensions_summary
        SettingsCategory.Tools -> R.string.maple_settings_cat_tools_summary
        SettingsCategory.PhoneSystem -> R.string.maple_settings_cat_phone_system_summary
        SettingsCategory.Data -> R.string.maple_settings_cat_data_summary
    }

internal val SettingsCategory.icon: ImageVector
    get() = when (this) {
        SettingsCategory.Conversation -> Icons.Rounded.ChatBubble
        SettingsCategory.Roleplay -> Icons.Rounded.TheaterComedy
        SettingsCategory.Extensions -> Icons.Rounded.Extension
        SettingsCategory.Tools -> Icons.Rounded.Build
        SettingsCategory.PhoneSystem -> Icons.Rounded.Smartphone
        SettingsCategory.Data -> Icons.Rounded.CloudSync
    }
