package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.ui.navigation.AppRoute
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginPageRouteTest {
    @Test
    fun terminalParametersReachTheExistingTerminalRouteWithoutAddingAnExecutionFlag() {
        assertEquals(AppRoute.Terminal(), pluginPageRoute("terminal", JSONObject()))
        assertEquals(
            AppRoute.Terminal(cwd = "/workspace/my repo", initialInput = "git status --short"),
            pluginPageRoute("terminal", JSONObject().put("cwd", "/workspace/my repo")
                .put("initialInput", "git status --short")),
        )
        assertEquals(AppRoute.Terminal(initialInput = "  pwd  "),
            pluginPageRoute("terminal", JSONObject().put("initialInput", "  pwd  ")))
        assertNull(pluginPageRoute("terminal", JSONObject().put("initialInput", "pwd").put("execute", true)))
    }

    @Test
    fun terminalInputRejectsNewlinesControlSequencesAndValuesOutsideTheProtocolLimits() {
        listOf("pwd\nwhoami", "pwd\r", "pwd\u001b[31m", "pwd\u0003", "pwd\u0004",
            "pwd\u0085", "pwd\u2028whoami", "pwd\u2029whoami", "", "x".repeat(501)).forEach { input ->
            assertNull(input, pluginPageRoute("terminal", JSONObject().put("initialInput", input)))
        }
        assertNull(pluginPageRoute("terminal", JSONObject().put("initialInput", JSONObject.NULL)))
        assertNull(pluginPageRoute("terminal", JSONObject().put("initialInput", true)))
        listOf("", "x".repeat(513), "repo\nnext", "repo\u007f").forEach { cwd ->
            assertNull(cwd, pluginPageRoute("terminal", JSONObject().put("cwd", cwd)))
        }
        assertNull(pluginPageRoute("terminal", JSONObject().put("cwd", 1)))
        assertEquals(AppRoute.Terminal(initialInput = "😀".repeat(500)),
            pluginPageRoute("terminal", JSONObject().put("initialInput", "😀".repeat(500))))
        assertNull(pluginPageRoute("terminal", JSONObject().put("cwd", "中".repeat(512))
            .put("initialInput", "文".repeat(500))))
    }

    @Test
    fun fileAndArtifactPathsReachTheExistingWorkspaceRoute() {
        listOf("files", "artifacts").forEach { page ->
            assertEquals(AppRoute.Workspace(), pluginPageRoute(page, JSONObject()))
            assertEquals(AppRoute.Workspace("reports/结果.md"), pluginPageRoute(page,
                JSONObject().put("path", "reports/结果.md").put("sessionId", "session-a")))
            listOf("/workspace/file", "../file", "reports/../file", "reports/./file", "a//b",
                "a\\b", "reports/", "", "a\u0000b", "x".repeat(513)).forEach { path ->
                assertNull(path, pluginPageRoute(page, JSONObject().put("path", path)))
            }
            assertNull(pluginPageRoute(page, JSONObject().put("path", 1)))
            assertNull(pluginPageRoute(page, JSONObject().put("path", "report.md").put("sessionId", "")))
            assertNull(pluginPageRoute(page, JSONObject().put("path", "report.md").put("unknown", true)))
        }
    }

    @Test
    fun existingSettingsAndSessionFileEntrypointsKeepTheirDestinations() {
        assertEquals(AppRoute.Workspace(), pluginPageRoute("session-detail", JSONObject().put("tab", "files")))
        assertEquals(AppRoute.Plugins, pluginPageRoute("settings", JSONObject().put("section", "plugins")))
        assertEquals(AppRoute.ModelProviders, pluginPageRoute("models", JSONObject()))
        assertNull(pluginPageRoute("unknown", JSONObject()))
    }
}
