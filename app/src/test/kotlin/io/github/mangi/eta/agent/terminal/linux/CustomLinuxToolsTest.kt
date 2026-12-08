package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTools.Problem
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTools.Rendered
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomLinuxToolsTest {
    private val search = CustomLinuxTool(
        id = "t1",
        name = "search_code",
        description = "Search the project for a pattern",
        commandTemplate = "grep -rn {{pattern}} {{ path }}",
        parameters = listOf(
            CustomLinuxToolParameter("pattern", "Regular expression"),
            CustomLinuxToolParameter("path", "Directory", required = false),
        ),
        timeoutSeconds = 30,
    )

    private fun problems(tool: CustomLinuxTool, others: List<CustomLinuxTool> = listOf(tool)) =
        CustomLinuxTools.validate(tool, others).map { it.problem }

    private fun command(tool: CustomLinuxTool, arguments: JSONObject): String =
        (CustomLinuxTools.render(tool, arguments) as Rendered.Command).command

    @Test
    fun everyValueIsShellQuotedBeforeSubstitution() {
        val rendered = command(search, JSONObject().put("pattern", "a'b; rm -rf /").put("path", "\$(id) `whoami`"))
        assertEquals("grep -rn 'a'\\''b; rm -rf /' '\$(id) `whoami`'", rendered)
    }

    @Test
    fun optionalParameterLeftOutIsRemovedButEmptyStringStaysQuoted() {
        assertEquals("grep -rn 'x' ", command(search, JSONObject().put("pattern", "x")))
        assertEquals("grep -rn 'x' ", command(search, JSONObject().put("pattern", "x").put("path", JSONObject.NULL)))
        assertEquals("grep -rn 'x' ''", command(search, JSONObject().put("pattern", "x").put("path", "")))
    }

    @Test
    fun numbersAndBooleansAreAcceptedAsText() {
        val tool = search.copy(commandTemplate = "head -n {{pattern}} {{path}}")
        assertEquals("head -n '20' 'true'", command(tool, JSONObject().put("pattern", 20).put("path", true)))
    }

    @Test
    fun invalidArgumentsAreRejectedWithoutRunning() {
        assertTrue(CustomLinuxTools.render(search, JSONObject()) is Rendered.Invalid)
        assertTrue(CustomLinuxTools.render(search, JSONObject().put("pattern", "x").put("extra", "y")) is Rendered.Invalid)
        assertTrue(CustomLinuxTools.render(search, JSONObject().put("pattern", JSONArray().put("x"))) is Rendered.Invalid)
        assertTrue(CustomLinuxTools.render(search, JSONObject().put("pattern", "a\u0000b")) is Rendered.Invalid)
        val tooLong = "x".repeat(CustomLinuxTools.MAX_ARGUMENT_LENGTH + 1)
        assertTrue(CustomLinuxTools.render(search, JSONObject().put("pattern", tooLong)) is Rendered.Invalid)
    }

    @Test
    fun placeholdersAreListedInOrderWithoutDuplicates() {
        assertEquals(listOf("a", "b"), CustomLinuxTools.placeholders("echo {{a}} {{ b }} {{a}}"))
        assertTrue(CustomLinuxTools.placeholders("echo {a} {{}} {{a-b}}").isEmpty())
    }

    @Test
    fun aWellFormedToolHasNoIssues() {
        assertTrue(problems(search).isEmpty())
    }

    @Test
    fun namesMustBeLowercaseIdentifiersAndUnique() {
        assertEquals(listOf(Problem.NAME_INVALID), problems(search.copy(name = "Search-Code")))
        assertEquals(listOf(Problem.NAME_INVALID), problems(search.copy(name = "1search")))
        assertEquals(
            listOf(Problem.NAME_INVALID),
            problems(search.copy(name = "a".repeat(CustomLinuxTools.MAX_NAME_LENGTH + 1))),
        )
        val other = search.copy(id = "t2")
        assertEquals(listOf(Problem.NAME_DUPLICATE), problems(search, listOf(search, other)))
    }

    @Test
    fun descriptionCommandAndTimeoutAreChecked() {
        assertEquals(listOf(Problem.DESCRIPTION_MISSING), problems(search.copy(description = " ")))
        assertEquals(
            listOf(Problem.DESCRIPTION_TOO_LONG),
            problems(search.copy(description = "d".repeat(CustomLinuxTools.MAX_DESCRIPTION_LENGTH + 1))),
        )
        assertTrue(Problem.TEMPLATE_MISSING in problems(search.copy(commandTemplate = "")))
        assertEquals(listOf(Problem.TIMEOUT_OUT_OF_RANGE), problems(search.copy(timeoutSeconds = 0)))
        assertEquals(
            listOf(Problem.TIMEOUT_OUT_OF_RANGE),
            problems(search.copy(timeoutSeconds = CustomLinuxTools.MAX_TIMEOUT_SECONDS + 1)),
        )
    }

    @Test
    fun parametersAndPlaceholdersMustMatch() {
        val unused = search.copy(commandTemplate = "grep -rn {{pattern}} .")
        assertEquals(listOf(CustomLinuxTools.ValidationIssue(Problem.PARAMETER_UNUSED, "path")), CustomLinuxTools.validate(unused, listOf(unused)))

        val undeclared = search.copy(commandTemplate = "grep {{pattern}} {{path}} {{flags}}")
        assertEquals(
            listOf(CustomLinuxTools.ValidationIssue(Problem.PLACEHOLDER_UNDECLARED, "flags")),
            CustomLinuxTools.validate(undeclared, listOf(undeclared)),
        )

        val duplicate = search.copy(parameters = search.parameters + CustomLinuxToolParameter("pattern"))
        assertTrue(Problem.PARAMETER_DUPLICATE in problems(duplicate))

        val badName = search.copy(
            commandTemplate = "grep {{pattern}} {{path}} {{Bad}}",
            parameters = search.parameters + CustomLinuxToolParameter("Bad"),
        )
        assertTrue(Problem.PARAMETER_NAME_INVALID in problems(badName))
    }

    @Test
    fun toolCountIsLimitedForNewTools() {
        val existing = (1..CustomLinuxTools.MAX_TOOLS).map { search.copy(id = "e$it", name = "tool_$it") }
        val fresh = search.copy(id = "new", name = "fresh_tool")
        assertEquals(listOf(Problem.TOO_MANY_TOOLS), problems(fresh, existing))
        // 编辑已有的工具不受数量限制。
        assertTrue(problems(existing.first(), existing).isEmpty())
    }

    @Test
    fun schemaExposesStringParametersAndOnlyRequiredOnes() {
        val function = CustomLinuxTools.schema(search).getJSONObject("function")
        assertEquals("linux_tool_search_code", function.getString("name"))
        assertTrue(function.getString("description").startsWith("Search the project for a pattern"))
        val parameters = function.getJSONObject("parameters")
        assertEquals("object", parameters.getString("type"))
        assertFalse(parameters.getBoolean("additionalProperties"))
        assertEquals("string", parameters.getJSONObject("properties").getJSONObject("path").getString("type"))
        assertEquals(listOf("pattern"), (0 until parameters.getJSONArray("required").length()).map { parameters.getJSONArray("required").getString(it) })
    }

    @Test
    fun onlyEnabledValidAndSwitchedOnToolsReachTheModel() {
        val disabled = search.copy(id = "t2", name = "disabled_tool", enabled = false)
        val invalid = search.copy(id = "t3", name = "invalid_tool", description = "")
        val switchedOff = search.copy(id = "t4", name = "switched_off")
        val tools = listOf(search, disabled, invalid, switchedOff)
        val destination = JSONArray()

        CustomLinuxTools.appendModelTools(destination, tools) { name -> name != switchedOff.modelName }

        assertEquals(1, destination.length())
        assertEquals(search.modelName, destination.getJSONObject(0).getJSONObject("function").getString("name"))
    }

    @Test
    fun terminalArgumentsPinTheLinuxEnvironmentAndTimeout() {
        val arguments = CustomLinuxTools.terminalArguments(search, "ls")
        assertEquals("ls", arguments.getString("command"))
        assertEquals("linux", arguments.getString("environment"))
        assertEquals(30_000, arguments.getInt("timeout_ms"))
        assertEquals(
            CustomLinuxTools.MAX_TIMEOUT_SECONDS * 1_000,
            CustomLinuxTools.terminalArguments(search.copy(timeoutSeconds = 9_999), "ls").getInt("timeout_ms"),
        )
    }

    @Test
    fun storageRoundTripsAndSkipsBrokenEntries() {
        val disabled = search.copy(id = "t2", name = "second", enabled = false, timeoutSeconds = 5)
        assertEquals(listOf(search, disabled), CustomLinuxTools.decode(CustomLinuxTools.encode(listOf(search, disabled))))

        val mixed = JSONArray()
            .put(JSONObject().put("name", "no_id"))
            .put(JSONObject().put("id", "x"))
            .put(JSONObject().put("id", "a").put("name", "kept").put("command", "true"))
            .put(JSONObject().put("id", "a").put("name", "duplicate_id"))
            .put("not an object")
        assertEquals(listOf("kept"), CustomLinuxTools.decode(mixed.toString()).map { it.name })
        assertTrue(CustomLinuxTools.decode("{broken").isEmpty())
        assertTrue(CustomLinuxTools.decode("").isEmpty())
    }
}
