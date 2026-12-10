package io.github.mangi.eta.ui.theme

import io.github.mangi.eta.data.theme.ThemePageSlot
import io.github.mangi.eta.ui.navigation.AppRoute
import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * 页面路由 → 主题分页壁纸的位置。FinaSU 的五类分页背景按语义落到 Maple_Code 的页面：
 * 对话主页 → HOME；工具、技能、MCP、模型服务商、定时任务等扩展 → TOOLS；权限、系统增强、手机操控 → PERMISSIONS；
 * 终端、Linux 环境、文件、工作区 → TERMINAL；其余页面（设置、账户、角色、主题商店……）→ SETTINGS。
 */
internal fun themePageSlotFor(route: NavKey?): ThemePageSlot = when (route) {
    is AppRoute.Home -> ThemePageSlot.HOME

    is AppRoute.Tools,
    is AppRoute.Skills,
    is AppRoute.McpServers,
    is AppRoute.McpServerDetail,
    is AppRoute.CustomLinuxTools,
    is AppRoute.Subagents,
    is AppRoute.WebToolsSettings,
    is AppRoute.ImageGenSettings,
    is AppRoute.ImageGenGallery,
    is AppRoute.CommunityCatalog,
    is AppRoute.CommunityCatalogProvider,
    is AppRoute.ModelProviders,
    is AppRoute.ModelProviderDetail,
    is AppRoute.ModelProviderNew,
    is AppRoute.ScheduledTasks,
    is AppRoute.ScheduledTaskDetail,
    is AppRoute.ScheduledTaskEditor,
    -> ThemePageSlot.TOOLS

    is AppRoute.Permissions,
    is AppRoute.SystemEnhance,
    is AppRoute.PhoneControl,
    is AppRoute.SystemEntrySettings,
    is AppRoute.BackgroundRunSettings,
    is AppRoute.BlockedPaths,
    -> ThemePageSlot.PERMISSIONS

    is AppRoute.Terminal,
    is AppRoute.LinuxEnvironment,
    is AppRoute.LinuxFiles,
    is AppRoute.SharedFolders,
    is AppRoute.Workspace,
    is AppRoute.InstallLog,
    is AppRoute.LocalChatServer,
    -> ThemePageSlot.TERMINAL

    else -> ThemePageSlot.SETTINGS
}
