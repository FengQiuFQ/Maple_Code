package io.github.mangi.eta.ui.components.chat

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.goal.AgentTaskToolCatalog
import io.github.mangi.eta.agent.mcp.McpRunSnapshot
import io.github.mangi.eta.agent.model.catalog.AgentConversationToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentToolCatalog
import io.github.mangi.eta.agent.overlay.toolDisplayName
import io.github.mangi.eta.agent.scheduler.ScheduledTaskToolCatalog
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillReferenceProjection
import io.github.mangi.eta.agent.subagent.AgentSubagentToolCatalog
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTools
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.ImageGenSettingsRepository
import io.github.mangi.eta.data.repository.McpServerRepository
import io.github.mangi.eta.ui.app.titleForRoute
import io.github.mangi.eta.ui.components.chat.SlashAction.Chat
import io.github.mangi.eta.ui.model.AgentToolsUiState
import io.github.mangi.eta.ui.navigation.AppRoute

internal data class SlashAvailability(
    val editing: Boolean,
    val running: Boolean,
    val compact: Boolean,
    val status: Boolean,
    val reasoning: Boolean,
    val hasConversation: Boolean,
    val roleplay: Boolean,
    val image: Boolean,
    val changingModel: Boolean,
    val branching: Boolean,
)

@Composable
internal fun slashCommands(state: SlashAvailability): List<SlashItem> {
    val rows = mutableListOf<SlashItem>()
    @Composable
    fun command(key: String, label: Int, icon: ImageVector, action: SlashAction,
                aliases: String = "", enabled: Boolean = true, detail: String = "/$key") {
        rows += SlashItem(key, stringResource(label), icon, action, detail, aliases, enabled = enabled)
    }
    @Composable
    fun page(key: String, route: AppRoute, icon: ImageVector, aliases: String = "") {
        rows += SlashItem(key, titleForRoute(route), icon, SlashAction.Page(route), keywords = aliases)
    }
    val editable = !state.editing
    val chat = !state.image
    command("model", R.string.model_picker_title, Icons.Rounded.Hub, Chat.Model, "group 分组 分組",
        !state.running && !state.changingModel)
    if (chat) {
        command("skill", R.string.maple_slash_skill, Icons.Rounded.Extension, SlashAction.Browse(SlashSection.Skill), "技能")
        command("tool", R.string.maple_slash_tools, Icons.Rounded.Build, SlashAction.Browse(SlashSection.Tool))
        command("ref", R.string.maple_slash_reference, Icons.Rounded.AlternateEmail,
            SlashAction.Browse(SlashSection.Reference), "mention context conversation")
        if (editable) {
            command("phone", R.string.maple_phone_ui_title, Icons.Rounded.TouchApp, Chat.Phone, "screen 手机控制")
            command("goal", R.string.goal_sheet_title, Icons.Rounded.Flag, Chat.Goal, "tasks")
            command("reasoning", R.string.maple_chat_effort_sheet_title, Icons.Rounded.Psychology,
                Chat.Reasoning, "think effort ultra 推理", !state.running && state.reasoning)
            command("access", R.string.maple_access_title, Icons.Rounded.AdminPanelSettings, Chat.Access, "approvals")
        }
        command("compact", R.string.context_compact_action, Icons.Rounded.Compress, Chat.Compact, "summarize",
            state.compact, if (!state.status) stringResource(R.string.maple_slash_ready) else "/compact")
        if (state.status) command("status", R.string.maple_slash_status, Icons.Rounded.DataUsage, Chat.Status, "tokens")
    }
    if (state.running) command("stop", R.string.chat_stop, Icons.Rounded.StopCircle, Chat.Stop)
    page("mcp", AppRoute.McpServers, Icons.Rounded.AccountTree)
    page("usage", AppRoute.MapleAccountUsage, Icons.Rounded.Insights, "billing 账单 計費")
    if (editable) {
        command("new", R.string.action_new_conversation, Icons.Rounded.AddComment, Chat.New, "clear")
        if (state.hasConversation) {
            command("fork", R.string.maple_chat_branch_conversation, Icons.AutoMirrored.Rounded.CallSplit,
                Chat.Branch, "branch", !state.running && !state.branching)
            command("id", R.string.maple_chat_copy_conversation_id, Icons.Rounded.ContentCopy, Chat.CopyId, "copy")
        }
        command("photo", R.string.attachment_image, Icons.Rounded.AddPhotoAlternate, SlashAction.Attach.Photo, "attach image")
        if (chat) {
            command("file", R.string.attachment_file, Icons.Rounded.AttachFile, SlashAction.Attach.File)
            command("folder", R.string.attachment_folder, Icons.Rounded.Folder, SlashAction.Attach.Folder)
            command("path", R.string.attachment_enter_path, Icons.Rounded.Edit, SlashAction.Attach.Path)
            command("app", R.string.data_app_attach, Icons.Rounded.Apps, SlashAction.Attach.App)
        }
    }
    command("quick", R.string.maple_slash_quick, Icons.Rounded.Quickreply, SlashAction.Browse(SlashSection.Quick))
    command("browser", R.string.tool_ui_agent_browser_a66bd5, Icons.Rounded.Language, Chat.Browser)
    page("terminal", AppRoute.Terminal, Icons.Rounded.Terminal, "shell")
    page("workspace", AppRoute.Workspace, Icons.Rounded.FolderOpen)
    page("memory", AppRoute.Memory, Icons.Rounded.Book)
    page("prompt", AppRoute.Prompts, Icons.Rounded.Description)
    page("agents", AppRoute.Subagents, Icons.Rounded.JoinLeft, "subagent")
    page("schedule", AppRoute.ScheduledTasks, Icons.Rounded.Schedule)
    page("images", AppRoute.ImageGenSettings, Icons.Rounded.Image, "draw 生图 绘图 繪圖")
    page("gallery", AppRoute.ImageGenGallery, Icons.Rounded.PhotoLibrary)
    page("web", AppRoute.WebToolsSettings, Icons.Rounded.TravelExplore, "search")
    page("skills", AppRoute.Skills, Icons.Rounded.Widgets)
    page("library", AppRoute.SkillLibrary, Icons.Rounded.CollectionsBookmark)
    page("tools", AppRoute.Tools, Icons.Rounded.Dashboard)
    command("phone-settings", R.string.maple_slash_phone_settings, Icons.Rounded.PhoneAndroid, SlashAction.Page(AppRoute.PhoneControl()))
    page("permissions", AppRoute.Permissions, Icons.Rounded.Security)
    page("linux", AppRoute.LinuxEnvironment, Icons.Rounded.Computer)
    page("custom", AppRoute.CustomLinuxTools, Icons.Rounded.Handyman)
    page("shared", AppRoute.SharedFolders, Icons.Rounded.FolderShared)
    page("system", AppRoute.SystemEnhance, Icons.Rounded.SettingsSuggest)
    page("groups", AppRoute.ConversationGroups, Icons.Rounded.Folder)
    page("share", AppRoute.ConversationShare, Icons.Rounded.Share)
    page("quick-settings", AppRoute.QuickMessages, Icons.Rounded.Sms)
    page("characters", AppRoute.Characters, Icons.Rounded.People)
    page("lore", AppRoute.LoreBooks, Icons.Rounded.AutoStories)
    page("regex", AppRoute.RegexRules, Icons.Rounded.FindReplace)
    page("voice", AppRoute.SpeechSettings, Icons.Rounded.Mic)
    page("providers", AppRoute.ModelProviders, Icons.Rounded.Cloud)
    page("account", AppRoute.MapleAccount, Icons.Rounded.Person, "login")
    page("sync", AppRoute.CloudSync, Icons.Rounded.CloudSync)
    page("backup", AppRoute.DataBackup, Icons.Rounded.Backup)
    page("server", AppRoute.LocalChatServer, Icons.Rounded.Dns)
    page("appearance", AppRoute.AppearanceSettings, Icons.Rounded.Palette)
    page("themes", AppRoute.ThemeStore, Icons.Rounded.Wallpaper)
    page("settings", AppRoute.Settings, Icons.Rounded.Settings)
    page("about", AppRoute.About, Icons.Rounded.Info, "update")
    return rows
}

internal fun slashSkills(skills: SkillContext): List<SlashItem> {
    val groups = buildMap { skills.groups.forEach { group -> group.skillIds.forEach { put(it, group.name) } } }
    return skills.installedSkills.filter { it.installed && it.enabled }.distinctBy { it.id }.map { skill ->
        val group = groups[skill.id].orEmpty()
        SlashItem(
            "skill:${skill.id}", skill.name.ifBlank { skill.id }, Icons.Rounded.Extension,
            SlashAction.Insert(SkillReferenceProjection.reference(skill.id)),
            listOf(group, skill.id.takeUnless { it == skill.name }.orEmpty(), skill.description)
                .filter(String::isNotBlank).joinToString(" · ").ifBlank { skill.id },
            skill.metadata.values.joinToString(" "), SlashSection.Skill,
        )
    }
}

/** 目录只提供引用，不直接执行。关闭的工具去原设置页，实际执行仍由当轮工具目录与确认规则决定。 */
internal suspend fun slashTools(context: Context, tools: AgentToolsUiState, roleplay: Boolean): List<SlashItem> {
    val capabilities = AgentToolCapabilities.capture(context)
    val disabled = Prefs.disabledTools()
    val custom = CustomLinuxTools.current()
    val memory = AgentMemoryRepository.isEnabled()
    val schemas = AgentToolCatalog.build(
        terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
        browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
        deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
        deviceSensitiveReadTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
        deviceSensitiveActionTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
        skillGitHubDiscovery = true, skillGitHubInstall = true, memoryTools = memory, memoryWritable = !roleplay,
        capabilities = capabilities, disabledTools = disabled, customLinuxTools = custom,
    )
    val available = (0 until schemas.length()).mapTo(mutableSetOf()) {
        schemas.getJSONObject(it).getJSONObject("function").getString("name")
    }
    available += AgentTaskToolCatalog.UPDATE_PLAN
    if (!roleplay) available += listOf(AgentTaskToolCatalog.CREATE_GOAL, AgentTaskToolCatalog.GET_GOAL, AgentTaskToolCatalog.UPDATE_GOAL)
    if (roleplay && memory) available += listOf("character_memory_get", "character_memory_write")
    available += AgentConversationToolCatalog.READ_HISTORY
    available += ScheduledTaskToolCatalog.TOOL_MANAGE
    if (Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED)) available += AgentSubagentToolCatalog.TOOL_NAME
    if (ImageGenSettingsRepository.settings().enabled) available += "generate_image"
    val cards = tools.groups.flatMap { it.tools }.associateBy { it.id }
    val rows = mutableListOf<SlashItem>()
    fun add(name: String, title: String, summary: String, icon: ImageVector, route: AppRoute? = null) {
        val action = if (route == null) SlashAction.Insert("[tool:$name]") else SlashAction.Page(route)
        val detail = if (route == null) name else context.getString(R.string.maple_slash_configure, context.getString(when (route) {
            AppRoute.SystemEnhance -> R.string.route_system_enhancements
            AppRoute.Permissions -> R.string.route_permissions
            AppRoute.ImageGenSettings -> R.string.image_gen_settings_title
            AppRoute.Memory -> R.string.route_memory
            is AppRoute.PhoneControl -> R.string.maple_slash_phone_settings
            else -> R.string.settings_tools_list
        }))
        rows += SlashItem("tool:$name", title, icon, action, detail, summary, SlashSection.Tool)
    }
    for (id in AgentToolRequirements.toolNames + available) {
        val title = cards[id]?.title ?: toolDisplayName(context.resources, id)
        val code = capabilities.unavailableCode(id)
        val route = when {
            !Prefs.isToolEnabledInSet(id, disabled) -> AppRoute.Tools
            id in available -> null
            code == "PHONE_CONTROL_OFF" -> AppRoute.PhoneControl()
            code == "ROOT_REQUIRED" || code == "LSPOSED_REQUIRED" || code == "DEVICE_UNSUPPORTED" -> AppRoute.SystemEnhance
            code != null -> AppRoute.Permissions
            id == "generate_image" -> AppRoute.ImageGenSettings
            id.contains("memory") -> AppRoute.Memory
            else -> AppRoute.Tools
        }
        val icon = when {
            AgentToolRequirements.requiresGuiControl(id) -> Icons.Rounded.TouchApp
            id.startsWith("skills_") -> Icons.Rounded.Extension
            id.startsWith("linux_tool_") -> Icons.Rounded.Terminal
            else -> Icons.Rounded.Build
        }
        add(id, title, cards[id]?.summary.orEmpty(), icon, route)
    }
    add("android_shell", context.getString(R.string.maple_phone_ui_android_shell),
        context.getString(R.string.maple_phone_ui_android_shell_summary), Icons.Rounded.Terminal, AppRoute.PhoneControl())
    val servers = McpServerRepository.cachedEnabledServers()
    McpRunSnapshot.project(servers.map { it to null }).tools.forEach { tool ->
        add(tool.modelName, "${tool.server.name} · ${tool.definition.name}", tool.definition.description, Icons.Rounded.AccountTree)
    }
    return rows.distinctBy { it.key }
}
