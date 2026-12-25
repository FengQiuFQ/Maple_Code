package io.github.mangi.eta.ui.navigation

import kotlinx.serialization.Serializable
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import top.yukonga.miuix.kmp.nav.core.NavKey

@Serializable
sealed interface AppRoute : NavKey {
    @Serializable
    data object Home : AppRoute

    @Serializable
    data class Browser(val sessionKey: String = BrowserSessionRegistry.MANUAL_SESSION_KEY) : AppRoute

    @Serializable
    data class Terminal(val cwd: String? = null, val initialInput: String? = null) : AppRoute

    @Serializable
    data object Tools : AppRoute

    @Serializable
    data object WebToolsSettings : AppRoute

    @Serializable
    data object ImageGenSettings : AppRoute

    @Serializable
    data object ImageGenGallery : AppRoute

    @Serializable
    data object Skills : AppRoute

    /** Skill 库：浏览安装、投稿与审核，从 Skills 页进入。 */
    @Serializable
    data object SkillLibrary : AppRoute

    @Serializable
    data object Plugins : AppRoute

    @Serializable
    data class PluginDetail(val name: String) : AppRoute

    @Serializable
    data class PluginConfig(val name: String) : AppRoute

    @Serializable
    data class PluginLogs(val name: String) : AppRoute

    @Serializable
    data object ScheduledTasks : AppRoute

    @Serializable
    data class ScheduledTaskDetail(val taskId: String) : AppRoute

    @Serializable
    data class ScheduledTaskEditor(
        val taskId: String? = null,
        val presetId: String? = null,
    ) : AppRoute

    @Serializable
    data object Subagents : AppRoute

    @Serializable
    data object ConversationTitleSettings : AppRoute

    @Serializable
    data object AssistantOverlaySettings : AppRoute

    @Serializable
    data object Characters : AppRoute

    @Serializable
    data class CharacterDetail(val characterId: String) : AppRoute

    @Serializable
    data class CharacterEditor(val characterId: String? = null) : AppRoute

    @Serializable
    data object CharacterPersona : AppRoute

    @Serializable
    data class CharacterMemory(val characterId: String) : AppRoute

    @Serializable
    data object Permissions : AppRoute

    @Serializable
    data object SystemEnhance : AppRoute

    @Serializable
    data object Settings : AppRoute

    /** 设置分类页：设置主页按类别收起的一组设置项。 */
    @Serializable
    data class SettingsCategoryPage(val category: SettingsCategory) : AppRoute

    @Serializable
    data object AppearanceSettings : AppRoute

    /** 主题商店：浏览、下载、导入与应用主题包。 */
    @Serializable
    data object ThemeStore : AppRoute

    @Serializable
    data object SpeechSettings : AppRoute

    @Serializable
    data object SpeechRecognition : AppRoute

    @Serializable
    data object SpeechSynthesis : AppRoute

    @Serializable
    data object SpeechOss : AppRoute

    @Serializable
    data object DataBackup : AppRoute

    @Serializable
    data object Memory : AppRoute

    /** 对话分组：新建分组，进入各分组的组内记忆。 */
    @Serializable
    data object ConversationGroups : AppRoute

    /** 某个分组的组内记忆，与全局记忆同一套编辑界面，顶部是分组的重命名与删除。 */
    @Serializable
    data class ConversationGroupMemory(val groupId: String) : AppRoute

    /** 提示词：全局系统提示词、提示词库、我的提示词与投稿。 */
    @Serializable
    data object Prompts : AppRoute

    @Serializable
    data object LinuxEnvironment : AppRoute

    @Serializable
    data object SharedFolders : AppRoute

    @Serializable
    data class Workspace(val openPath: String? = null) : AppRoute

    /** AI 禁止访问的路径：文件工具的路径黑名单编辑页。 */
    @Serializable
    data object BlockedPaths : AppRoute

    /** Linux 文件；[openPath] 非空时进入后直接打开这个文件（例如从工作区跳来查看）。 */
    @Serializable
    data class LinuxFiles(val distribution: String, val openPath: String? = null) : AppRoute

    @Serializable
    data object ModelProviders : AppRoute

    @Serializable
    data object CommunityCatalog : AppRoute

    @Serializable
    data class CommunityCatalogProvider(val catalogId: String) : AppRoute

    @Serializable
    data object McpServers : AppRoute
    @Serializable
    data object McpServerHost : AppRoute
    @Serializable
    data object McpServerCalls : AppRoute

    @Serializable
    data class McpServerDetail(val serverId: String) : AppRoute

    @Serializable
    data class ModelProviderDetail(val providerId: String) : AppRoute

    @Serializable
    data class ModelProviderNew(val providerType: NewProviderType) : AppRoute

    /** Maple_AI 账户：未登录时是登录 / 注册，登录后是账户概览。 */
    @Serializable
    data object MapleAccount : AppRoute

    /** Maple_AI 用量与账务明细。 */
    @Serializable
    data object MapleAccountUsage : AppRoute

    /** Maple_AI 充值订单及支付状态。 */
    @Serializable
    data object MapleAccountOrders : AppRoute

    /** 需要提交表单的支付网关：在应用内把 [fields] POST 到 [url]。 */
    @Serializable
    data class MapleAccountPayment(val url: String, val fields: Map<String, String>) : AppRoute

    /** 第三方账号登录 Maple_AI；[providerId] 是服务端状态里的提供方标识。 */
    @Serializable
    data class MapleAccountOAuth(val providerId: String) : AppRoute

    /** 首次使用引导：登录 Maple_AI、核心权限、Linux 环境。 */
    @Serializable
    data object Onboarding : AppRoute

    /** 系统入口：系统助手、悬浮窗、电源键、一圈即搜。 */
    @Serializable
    data object SystemEntrySettings : AppRoute

    /** 后台运行：电池优化、前台通知、屏幕常亮。 */
    @Serializable
    data object BackgroundRunSettings : AppRoute

    /** 手机操控：总开关、确认规则、悬浮条、连接方式、手机技能、操作记录与自检；[page] 为空是主页。 */
    @Serializable
    data class PhoneControl(val page: String = "") : AppRoute

    /** 屏上会话：输入位置、提交回显与运行时观察。 */
    @Serializable
    data object MapleDive : AppRoute

    @Serializable
    data object About : AppRoute

    @Serializable
    data object OpenSourceLicenses : AppRoute

    /** 依赖安装日志；[targetId] 是安装目标的稳定标识。 */
    @Serializable
    data class InstallLog(val targetId: String) : AppRoute

    /** 自定义 Linux 工具：模型可调用的命令模板。 */
    @Serializable
    data object CustomLinuxTools : AppRoute

    /** 会话分享：导入会话文件、管理已发布的分享链接。 */
    @Serializable
    data object ConversationShare : AppRoute

    /** 本机 OpenAI 兼容对话服务。 */
    @Serializable
    data object LocalChatServer : AppRoute

    /** Maple_AI 云同步。 */
    @Serializable
    data object CloudSync : AppRoute

    /** 独立世界书列表。 */
    @Serializable
    data object LoreBooks : AppRoute

    /** 一本世界书的设置与条目。 */
    @Serializable
    data class LoreBookDetail(val bookId: String) : AppRoute

    /** 世界书条目编辑；[entryId] 为空表示新建。 */
    @Serializable
    data class LoreEntryEditor(val bookId: String, val entryId: String? = null) : AppRoute

    /** 正则替换规则。 */
    @Serializable
    data object RegexRules : AppRoute

    /** 输入框上方的快捷消息。 */
    @Serializable
    data object QuickMessages : AppRoute
}

@Serializable
enum class NewProviderType { OpenAiCompatible, Anthropic, Gemini }

/** 设置主页的分类入口；每类在分类页里再按小组排列，原有设置项都还在。 */
@Serializable
enum class SettingsCategory { Conversation, Roleplay, Extensions, Tools, PhoneSystem, Data }
