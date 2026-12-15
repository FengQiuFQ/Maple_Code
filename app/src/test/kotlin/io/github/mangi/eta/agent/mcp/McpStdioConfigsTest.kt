package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.data.model.McpStdioConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpStdioConfigsTest {
    private val typical = McpStdioConfig(
        command = "npx",
        args = listOf("-y", "@modelcontextprotocol/server-filesystem", "/workspace"),
        env = mapOf("API_KEY" to "secret-value"),
        workingDirectory = "/workspace/project",
    )

    private fun problems(config: McpStdioConfig) = McpStdioConfigs.validate(config).map { it.problem }

    @Test
    fun typicalConfigIsValid() {
        assertTrue(McpStdioConfigs.validate(typical).isEmpty())
        assertTrue(McpStdioConfigs.validate(McpStdioConfig(command = "uvx")).isEmpty())
    }

    @Test
    fun commandMustBePresentSingleLineAndNotAnOption() {
        assertEquals(listOf(McpStdioConfigs.Problem.COMMAND_MISSING), problems(McpStdioConfig(command = "  ")))
        assertEquals(listOf(McpStdioConfigs.Problem.COMMAND_INVALID), problems(McpStdioConfig(command = "-rf")))
        assertEquals(listOf(McpStdioConfigs.Problem.COMMAND_INVALID), problems(McpStdioConfig(command = "npx\nrm")))
        assertEquals(
            listOf(McpStdioConfigs.Problem.COMMAND_INVALID),
            problems(McpStdioConfig(command = "a".repeat(McpStdioConfigs.MAX_COMMAND_LENGTH + 1))),
        )
    }

    @Test
    fun argumentsAndEnvironmentAreBounded() {
        val tooManyArgs = McpStdioConfig(command = "npx", args = List(McpStdioConfigs.MAX_ARGS + 1) { "a$it" })
        assertEquals(listOf(McpStdioConfigs.Problem.TOO_MANY_ARGS), problems(tooManyArgs))

        val nulArg = McpStdioConfig(command = "npx", args = listOf("ok", "bad\u0000arg"))
        assertEquals(listOf(McpStdioConfigs.Problem.ARG_INVALID), problems(nulArg))

        val badKey = McpStdioConfigs.validate(McpStdioConfig(command = "npx", env = mapOf("1KEY" to "v")))
        assertEquals(McpStdioConfigs.Problem.ENV_KEY_INVALID, badKey.single().problem)
        assertEquals("1KEY", badKey.single().subject)

        val tooManyEnv = McpStdioConfig(command = "npx", env = (0..McpStdioConfigs.MAX_ENV).associate { "K$it" to "v" })
        assertEquals(listOf(McpStdioConfigs.Problem.TOO_MANY_ENV), problems(tooManyEnv))
    }

    @Test
    fun workingDirectoryMustBeAbsoluteWhenGiven() {
        assertEquals(
            listOf(McpStdioConfigs.Problem.WORKING_DIRECTORY_INVALID),
            problems(McpStdioConfig(command = "npx", workingDirectory = "project")),
        )
        assertTrue(problems(McpStdioConfig(command = "npx", workingDirectory = "")).isEmpty())
        assertTrue(problems(McpStdioConfig(command = "npx", workingDirectory = "/root")).isEmpty())
    }

    @Test
    fun argumentsAreOnePerLineWithSpacesKept() {
        assertEquals(listOf("a b", "--flag", " padded "), McpStdioConfigs.parseArgs("a b\n\n--flag\r\n padded \n"))
        val args = listOf("x", "y z")
        assertEquals(args, McpStdioConfigs.parseArgs(McpStdioConfigs.formatArgs(args)))
    }

    @Test
    fun environmentLinesParseAndReportInvalidLines() {
        val (values, invalid) = McpStdioConfigs.parseEnv("A=1\nB =two\nnot a pair\n=x\nC==3\n\n")
        assertEquals(mapOf("A" to "1", "B" to "two", "C" to "=3"), values)
        assertEquals(listOf("not a pair", "=x"), invalid)

        val env = linkedMapOf("TOKEN" to "a=b c", "EMPTY" to "")
        assertEquals(env to emptyList<String>(), McpStdioConfigs.parseEnv(McpStdioConfigs.formatEnv(env)))
    }

    @Test
    fun launchScriptQuotesEveryValueAndDefaultsToTheWorkspace() {
        val config = McpStdioConfig(
            command = "npx",
            args = listOf("-y", "pkg name", "it's"),
            env = linkedMapOf("TOKEN" to "a b", "PATHS" to "\$(id)"),
        )
        assertEquals(
            "cd '/workspace' || exit 126\n" +
                "exec env 'TOKEN=a b' 'PATHS=\$(id)' 'npx' '-y' 'pkg name' 'it'\\''s'",
            McpStdioConfigs.launchScript(config, mainland = false),
        )
        assertTrue(McpStdioConfigs.launchScript(typical).startsWith("cd '/workspace/project' || exit 126\n"))
    }

    @Test
    fun mainlandPackageManagersGetProcessLocalMirrorsWithoutReplacingOverrides() {
        fun launch(config: McpStdioConfig) = McpStdioConfigs.launchScript(config, mainland = true)
        assertTrue(launch(typical).contains("'npm_config_registry=https://registry.npmmirror.com'"))
        val uvx = McpStdioConfig(command = "/usr/local/bin/uvx", args = listOf("demo"))
        assertTrue(launch(uvx).contains("'UV_DEFAULT_INDEX=https://pypi.tuna.tsinghua.edu.cn/simple'"))
        for (config in listOf(
            typical.copy(env = mapOf("NPM_CONFIG_REGISTRY" to "https://example.org/")),
            typical.copy(args = listOf("--registry=https://example.org/", "demo")),
            uvx.copy(env = mapOf("UV_INDEX_URL" to "https://example.org/simple")),
            uvx.copy(args = listOf("--default-index", "https://example.org/simple", "demo")),
            uvx.copy(command = "python"),
        )) {
            assertEquals(McpStdioConfigs.launchScript(config, mainland = false), launch(config))
        }
    }

    @Test
    fun logDescriptionNamesEnvironmentKeysButNotValues() {
        val description = McpStdioConfigs.describeForLog(typical)
        assertTrue(description.startsWith("npx '-y'"))
        assertTrue(description.contains("API_KEY"))
        assertFalse(description.contains("secret-value"))
    }

    @Test
    fun fingerprintChangesWithAnySettingOrDistribution() {
        val base = McpStdioConfigs.fingerprint(typical, "alpine")
        val reordered = typical.copy(env = linkedMapOf("B" to "2", "A" to "1"))
        val ordered = typical.copy(env = linkedMapOf("A" to "1", "B" to "2"))
        assertEquals(McpStdioConfigs.fingerprint(reordered, "alpine"), McpStdioConfigs.fingerprint(ordered, "alpine"))
        assertNotEquals(base, McpStdioConfigs.fingerprint(typical, "debian"))
        assertNotEquals(base, McpStdioConfigs.fingerprint(typical.copy(env = mapOf("API_KEY" to "other")), "alpine"))
        assertNotEquals(base, McpStdioConfigs.fingerprint(typical.copy(args = typical.args + "--debug"), "alpine"))
        assertNotEquals(base, McpStdioConfigs.fingerprint(typical.copy(workingDirectory = "/root"), "alpine"))
    }
}
