package io.github.mangi.eta.ui.navigation

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AppRouteSerializationTest {
    @Test
    fun legacyTerminalAndWorkspaceRoutesRestoreWithoutNavigationParameters() {
        assertEquals(AppRoute.Terminal(), Json.decodeFromString<AppRoute>(
            """{"type":"io.github.mangi.eta.ui.navigation.AppRoute.Terminal"}""",
        ))
        assertEquals(AppRoute.Workspace(), Json.decodeFromString<AppRoute>(
            """{"type":"io.github.mangi.eta.ui.navigation.AppRoute.Workspace"}""",
        ))
    }

    @Test
    fun legacyBrowserRouteRestoresTheManualPage() {
        val restored = Json.decodeFromString<AppRoute>(
            """{"type":"io.github.mangi.eta.ui.navigation.AppRoute.Browser"}""",
        )
        assertEquals(AppRoute.Browser(), restored)
    }

    @Test
    fun allRoutesRoundTripWithMiuixNavJsonConfiguration() {
        val routes = listOf<AppRoute>(
            AppRoute.Home,
            AppRoute.Browser(),
            AppRoute.Browser("conversation-a"),
            AppRoute.Browser("conversation-b"),
            AppRoute.Terminal(),
            AppRoute.Terminal(cwd = "/workspace/repo", initialInput = "git status"),
            AppRoute.Tools,
            AppRoute.WebToolsSettings,
            AppRoute.ImageGenSettings,
            AppRoute.ImageGenGallery,
            AppRoute.Skills,
            AppRoute.SkillLibrary,
            AppRoute.Plugins,
            AppRoute.PluginDetail("@example/plugin"),
            AppRoute.PluginConfig("@example/plugin"),
            AppRoute.PluginLogs(":import"),
            AppRoute.Prompts,
            AppRoute.ScheduledTasks,
            AppRoute.ScheduledTaskDetail("task-1"),
            AppRoute.ScheduledTaskEditor(),
            AppRoute.ScheduledTaskEditor(taskId = "task-1"),
            AppRoute.ScheduledTaskEditor(presetId = "evening_briefing"),
            AppRoute.Subagents,
            AppRoute.ConversationTitleSettings,
            AppRoute.AssistantOverlaySettings,
            AppRoute.Characters,
            AppRoute.CharacterDetail("character"),
            AppRoute.CharacterEditor(),
            AppRoute.CharacterEditor("character"),
            AppRoute.CharacterPersona,
            AppRoute.CharacterMemory("character"),
            AppRoute.Permissions,
            AppRoute.SystemEnhance,
            AppRoute.MapleDive,
            AppRoute.Settings,
            AppRoute.SettingsCategoryPage(SettingsCategory.Conversation),
            AppRoute.SettingsCategoryPage(SettingsCategory.Roleplay),
            AppRoute.SettingsCategoryPage(SettingsCategory.Extensions),
            AppRoute.SettingsCategoryPage(SettingsCategory.Tools),
            AppRoute.SettingsCategoryPage(SettingsCategory.PhoneSystem),
            AppRoute.SettingsCategoryPage(SettingsCategory.Data),
            AppRoute.AppearanceSettings,
            AppRoute.ThemeStore,
            AppRoute.SpeechSettings,
            AppRoute.SpeechRecognition,
            AppRoute.SpeechSynthesis,
            AppRoute.SpeechOss,
            AppRoute.DataBackup,
            AppRoute.Memory,
            AppRoute.ConversationGroups,
            AppRoute.ConversationGroupMemory("grp-0123456789abcdef"),
            AppRoute.LinuxEnvironment,
            AppRoute.SharedFolders,
            AppRoute.Workspace(),
            AppRoute.Workspace(openPath = "reports/result.md"),
            AppRoute.BlockedPaths,
            AppRoute.LinuxFiles("alpine"),
            AppRoute.ModelProviders,
            AppRoute.CommunityCatalog,
            AppRoute.CommunityCatalogProvider("provider"),
            AppRoute.McpServers,
            AppRoute.McpServerDetail("mcp-server"),
            AppRoute.ModelProviderDetail("provider"),
            AppRoute.ModelProviderNew(NewProviderType.OpenAiCompatible),
            AppRoute.ModelProviderNew(NewProviderType.Anthropic),
            AppRoute.ModelProviderNew(NewProviderType.Gemini),
        )
        val json = Json { ignoreUnknownKeys = true }

        val encoded = json.encodeToString(routes)

        assertEquals(routes, json.decodeFromString<List<AppRoute>>(encoded))
    }
}
