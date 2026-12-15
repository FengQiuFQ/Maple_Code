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
import io.github.mangi.eta.agent.mcp.McpReferenceProjection
import io.github.mangi.eta.ui.components.chat.SlashAction.Chat
import io.github.mangi.eta.ui.model.AgentToolsUiState
import io.github.mangi.eta.data.model.McpServerSetting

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
    val editable = !state.editing
    val chat = !state.image
    if (chat) {
        command("skill", R.string.maple_slash_skill, Icons.Rounded.Extension, SlashAction.Browse(SlashSection.Skill), "skills 技能")
        command("mcp", R.string.maple_slash_mcp, Icons.Rounded.AccountTree, SlashAction.Browse(SlashSection.Mcp), "server 服务器 伺服器")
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
    command("model", R.string.model_picker_title, Icons.Rounded.Hub, Chat.Model, "group 分组 分組",
        !state.running && !state.changingModel)
    if (state.running) command("stop", R.string.chat_stop, Icons.Rounded.StopCircle, Chat.Stop)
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

/** 只列出实际可调用工具；能力缺失与设置入口留在原设置页，不混进引用菜单。 */
internal suspend fun slashTools(context: Context, tools: AgentToolsUiState, roleplay: Boolean): List<SlashItem> {
    val capabilities = AgentToolCapabilities.capture(context)
    val disabled = Prefs.disabledTools()
    val memory = AgentMemoryRepository.isEnabled()
    val schemas = AgentToolCatalog.build(
        terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
        browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
        deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
        deviceSensitiveReadTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
        deviceSensitiveActionTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
        skillGitHubDiscovery = true, skillGitHubInstall = true, memoryTools = memory, memoryWritable = !roleplay,
        capabilities = capabilities, disabledTools = disabled, customLinuxTools = CustomLinuxTools.current(),
    )
    val available = (0 until schemas.length()).mapTo(linkedSetOf()) {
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
    return available.filter { Prefs.isToolEnabledInSet(it, disabled) }.map { id ->
        val icon = when {
            AgentToolRequirements.requiresGuiControl(id) -> Icons.Rounded.TouchApp
            id.startsWith("skills_") -> Icons.Rounded.Extension
            id.startsWith("linux_tool_") || id.startsWith("terminal") -> Icons.Rounded.Terminal
            else -> Icons.Rounded.Build
        }
        SlashItem("tool:$id", cards[id]?.title ?: toolDisplayName(context.resources, id),
            icon, SlashAction.Insert("[tool:$id]"), id, cards[id]?.summary.orEmpty(), SlashSection.Tool)
    }
}

/** 与运行时使用同一个投影，只引用已启用服务器，不连接网络、不启动进程。 */
internal fun slashMcp(servers: List<McpServerSetting>): List<SlashItem> {
    val snapshot = McpRunSnapshot.project(servers.map { it to null })
    return servers.filter { it.enabled && (it.tools.isEmpty() || it.activeTools.isNotEmpty()) }.map { server ->
        SlashItem("mcp:${server.id}", server.name, Icons.Rounded.AccountTree,
            SlashAction.Insert(McpReferenceProjection.reference(server.id)),
            keywords = server.activeTools.joinToString(" ") { "${it.name} ${it.description}" },
            section = SlashSection.Mcp)
    } + snapshot.tools.map { tool ->
        SlashItem("tool:${tool.modelName}", "${tool.server.name} · ${tool.definition.title.ifBlank { tool.definition.name }}",
            Icons.Rounded.AccountTree, SlashAction.Insert("[tool:${tool.modelName}]"),
            tool.definition.name, tool.definition.description, SlashSection.Tool)
    }
}
