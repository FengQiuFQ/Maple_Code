package io.github.mangi.eta.agent.phone

import io.github.mangi.eta.agent.model.AgentSensitiveToolPolicy
import io.github.mangi.eta.agent.model.AgentToolDiscovery
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MapleDivePlanTest {
    @Test
    fun fourStepsUseOnlyApprovedPrimitivesAndFreshAfterIndices() {
        val device = Device(
            screen("o1", node(3, "Search", clickable = true)),
            action(screen("o2", node(0, "Search screen"), editor(9, ""))),
            action(screen("o3", editor(7, "private value"), node(11, desc = "Open result", clickable = true))),
            action(screen("o4", node(1, "Result screen"))),
        )
        val result = execute(device, plan(
            tap("Search", "Search screen"),
            step("type_text", "private value"),
            JSONObject().put("action", "tap_element").put("desc", "Open result").put("expect_text", "Result screen"),
            step("verify_text", "Result screen"),
        ))
        val content = JSONObject(result.content)
        assertTrue(content.getBoolean("ok"))
        assertEquals(4, content.getInt("verified_steps"))
        assertEquals(1, content.getInt("observations"))
        assertEquals("o4", content.getString("observation_id"))
        assertEquals(listOf("observe_screen", "tap_element", "type_text", "tap_element"), device.calls.map { it.name })
        assertEquals(listOf("o1", "o2", "o3"), device.calls.drop(1).map { JSONObject(it.argumentsJson).getString("observation_id") })
        assertEquals(listOf(3, 9, 11), device.calls.drop(1).map { JSONObject(it.argumentsJson).getInt("index") })
        val input = JSONObject(device.calls[2].argumentsJson)
        assertEquals("replace", input.getString("mode"))
        assertFalse(input.getBoolean("submit"))
        assertEquals("private value", input.getString("text"))
        assertTrue(result.sensitive)
        assertFalse(result.content.contains("private value"))
        assertTrue(result.images.isEmpty())
        assertEquals(listOf(false, false, false, true), device.calls.map { it.planFeedback })
        assertTrue(device.calls.all { it.round == 6 })
        assertEquals(device.calls.size, device.calls.map { it.id }.distinct().size)
        assertFalse(content.getJSONArray("steps").getJSONObject(3).getBoolean("dispatched"))
    }

    @Test
    fun schemaIsDirectAndParametersAndResultsAreSensitive() {
        val tool = MapleDivePlan.schema()
        val function = tool.getJSONObject("function")
        assertEquals("phone_plan", function.getString("name"))
        assertTrue(function.getString("description").contains("不提交"))
        val parameters = function.getJSONObject("parameters")
        assertFalse(parameters.getBoolean("additionalProperties"))
        val steps = parameters.getJSONObject("properties").getJSONObject("steps")
        assertEquals(1, steps.getInt("minItems"))
        assertEquals(4, steps.getInt("maxItems"))
        assertEquals("object", steps.getJSONObject("items").getString("type"))
        assertFalse(steps.getJSONObject("items").has("oneOf"))
        val wait = steps.getJSONObject("items").getJSONObject("properties").getJSONObject("wait_ms")
        assertEquals("integer", wait.getString("type"))
        assertEquals(0, wait.getInt("minimum"))
        assertEquals(2_000, wait.getInt("maximum"))
        val tools = JSONArray().put(tool)
        val direct = AgentToolDiscovery(tools).update(tools)
        assertEquals("phone_plan", direct.getJSONObject(0).getJSONObject("function").getString("name"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("phone_plan"))
    }

    @Test
    fun receiptRequiresExplicitOptInAndEveryPostconditionWithoutEchoingFieldContents() {
        val args = JSONObject(plan(step("type_text", "private value"), step("verify_text", "private value")))
            .put("finish_on_success", true).toString()
        fun device(value: String) = Device(screen("o1", editor(1, "old")), action(screen("o2", editor(2, value))))
        val success = device("private value")
        val result = execute(success, args)
        assertTrue(result.sensitive)
        assertFalse(result.verifiedPlanReply.isNullOrBlank())
        assertFalse(result.verifiedPlanReply.orEmpty().contains("private value"))
        assertFalse(result.content.contains("private value"))
        assertEquals(listOf(true, true), success.calls.map { it.planObservation })
        assertTrue(success.calls.none { it.planFeedback })
        assertEquals(null, execute(device("wrong"), args).verifiedPlanReply)
        assertEquals(null, MapleDivePlan.execute(call(args), device("private value"), allowFinish = false) {}.verifiedPlanReply)
        assertEquals(null, execute(device("private value"), plan(step("type_text", "private value"))).verifiedPlanReply)
    }

    @Test
    fun onlyTheLastVerifiedActionFrameReachesTheFollowingRequest() {
        val frame = AgentModelClient.ModelImage(reference = "data:image/jpeg;base64,AA==", mimeType = "image/jpeg",
            bytes = 1, width = 640, height = 1200, source = "screen")
        val device = Device(
            screen("o1", node(1, "Go", clickable = true)),
            action(screen("o2", editor(2, ""), node(3, "Ready"))),
            action(screen("o3", editor(2, "value"))),
        )
        val result = MapleDivePlan.execute(call(plan(tap("Go", "Ready"), step("type_text", "value"))),
            AgentModelClient.ToolExecutor { step ->
                val raw = device.execute(step)
                if (step.planFeedback) raw.copy(images = listOf(frame)) else raw
            }) {}
        assertTrue(result.content, JSONObject(result.content).getBoolean("ok"))
        assertEquals(listOf(frame), result.images)
        assertEquals(listOf(false, false, true), device.calls.map { it.planFeedback })
        assertFalse(result.content.contains("value"))
    }

    @Test
    fun validatesEntirePlanBeforeAnyObservationOrAction() {
        val invalid = listOf(
            JSONObject(plan(step("type_text", "value"))).put("open_app", true).toString(),
            JSONObject(plan(step("verify_text", "Ready"))).put("open_app", "true").toString(),
            JSONObject(plan(step("verify_text", "Ready"))).put("finish_on_success", "true").toString(),
            JSONObject(plan(step("verify_text", "Ready"))).put("finish_on_success", JSONObject.NULL).toString(),
            JSONObject(plan(step("verify_text", "Ready"))).put("show_caption", "false").toString(),
            JSONObject(plan(step("verify_text", "Ready"))).put("reply_on_success", "unverified reply").toString(),
            "{}", "[]", "null", "{", plan(step("verify_text", "Ready")) + " true",
            plan(), plan(*Array(5) { step("verify_text", "Ready") }),
            plan(step("terminal", "id")),
            plan(tap("Go", "Done").put("x", 10)),
            plan(tap("Go", "Done").put("desc", "Go")),
            plan(JSONObject().put("action", "tap_element").put("text", "Go")),
            plan(step("type_text", "value").put("submit", true)),
            plan(step("type_text", "value").put("mode", "append")),
            plan(step("type_text", "value").put("index", 2)),
            plan(step("verify_text", "Ready"), step("type_text", "v").put("script", "x")),
            plan(JSONObject().put("action", "verify_text").put("text", 12)),
            plan(JSONObject().put("action", "verify_text").put("text", JSONObject.NULL)),
            plan(step("verify_text", " ")),
            plan(step("verify_text", "Ready").put("wait_ms", -1)),
            plan(step("verify_text", "Ready").put("wait_ms", 2_001)),
            plan(step("verify_text", "Ready").put("wait_ms", 1.5)),
            plan(step("verify_text", "Ready").put("wait_ms", "100")),
            plan(step("verify_text", "Ready").put("wait_ms", JSONObject.NULL)),
            plan(step("verify_text", "Ready").put("wait_ms", true)),
            plan(step("type_text", "a".repeat(4_001))),
            JSONObject(plan(step("verify_text", "Ready"))).put("package_name", "com.example.app;id").toString(),
            JSONObject(plan(step("verify_text", "Ready"))).put("package_name", JSONObject.NULL).toString(),
            JSONObject(plan(step("verify_text", "Ready"))).put("tool", "tap").toString(),
        )
        for (arguments in invalid) {
            val device = Device()
            val result = execute(device, arguments)
            assertEquals(arguments, "PLAN_INVALID_ARGUMENT", JSONObject(result.content).getString("code"))
            assertTrue(arguments, device.calls.isEmpty())
            assertTrue(result.sensitive)
        }
    }

    @Test
    fun truncatedMissingOrMalformedTreesStopBeforeActions() {
        val invalid = listOf(
            screen("o1", node(1, "Go", clickable = true)).put("ui_tree_truncated", true),
            screen("o1", node(1, "Go", clickable = true)).apply { remove("ui_tree_truncated") },
            screen("o1", node(1, "Go", clickable = true)).put("ui_tree_status", "timeout"),
            screen("o1", node(1, "Go", clickable = true)).put("observation_id", ""),
            screen("o1", node(1, "Go", clickable = true)).put("ui_nodes", JSONArray()),
            screen("o1", node(1, "Go", clickable = true), node(1, "Other")),
            screen("o1", node(1, "Go", clickable = true).put("index", 1.5)),
            screen("o1", node(1, "Go", clickable = true).put("enabled", "true")),
            screen("o1", node(1, "Go", clickable = true).put("text", 42)),
        )
        for (tree in invalid) {
            val device = Device(tree)
            assertFalse(JSONObject(execute(device, plan(tap("Go", "Done"))).content).getBoolean("ok"))
            assertEquals(1, device.calls.size)
        }
    }

    @Test
    fun exactLabelsMustBeUniqueAcrossTextAndDescriptionAndEnabled() {
        val cases = listOf(
            arrayOf(node(1, "Go", clickable = true), node(2, "Go", clickable = true)),
            arrayOf(node(1, "Go", clickable = true), node(2, desc = "Go", clickable = true)),
            arrayOf(node(1, "Go now", clickable = true)),
            arrayOf(node(1, "Go", clickable = true).put("text_truncated", true)),
            arrayOf(node(1, desc = "Go", clickable = true).put("desc_truncated", true)),
            arrayOf(node(1, "Go", clickable = true).put("enabled", false)),
            arrayOf(node(1, "Go", clickable = true).put("password", true)),
            arrayOf(node(1, "Go", clickable = false)),
            arrayOf(node(1, "Go", clickable = true), node(2, "Done")),
        )
        for (nodes in cases) {
            val device = Device(screen("o1", *nodes))
            assertFalse(JSONObject(execute(device, plan(tap("Go", "Done"))).content).getBoolean("ok"))
            assertEquals(1, device.calls.size)
        }
    }

    @Test
    fun inputRequiresOneEnabledNonPasswordEditorAndExactPostValue() {
        for (nodes in listOf(
            arrayOf(node(1, "No field")),
            arrayOf(editor(1, ""), editor(2, "")),
            arrayOf(editor(1, "").put("password", true)),
            arrayOf(editor(1, "").put("enabled", false)),
        )) {
            val device = Device(screen("o1", *nodes))
            assertFalse(JSONObject(execute(device, plan(step("type_text", "new"))).content).getBoolean("ok"))
            assertEquals(1, device.calls.size)
        }
        val device = Device(screen("o1", editor(1, "old")), action(screen("o2", editor(8, "new suffix"))))
        val result = JSONObject(execute(device, plan(step("type_text", "new"), step("verify_text", "new"))).content)
        assertEquals("PLAN_INPUT_NOT_VERIFIED", result.getString("code"))
        assertTrue(result.getJSONArray("steps").getJSONObject(0).getBoolean("dispatched"))
        assertFalse(result.getJSONArray("steps").getJSONObject(0).getBoolean("verified"))
        assertEquals(2, device.calls.size)
    }

    @Test
    fun clearingIsDeterministicAndMatchingInputNeedsNoWrite() {
        val device = Device(screen("o1", editor(1, "old")), action(screen("o2", editor(7, ""))))
        assertTrue(JSONObject(execute(device, plan(step("type_text", ""))).content).getBoolean("ok"))
        assertEquals("", JSONObject(device.calls[1].argumentsJson).getString("text"))
        val matching = Device(screen("o1", editor(1, "current")))
        val result = JSONObject(execute(matching, plan(step("type_text", "current"))).content)
        assertTrue(result.getBoolean("ok"))
        assertTrue(result.getJSONArray("steps").getJSONObject(0).getBoolean("already_matches"))
        assertEquals(1, matching.calls.size)
    }

    @Test
    fun inputCannotVerifyAnotherFieldAfterTheWrite() {
        val device = Device(screen("o1", editor(1, "old")),
            action(screen("o2", editor(7, "new").put("view_id", "another_field"))))
        assertEquals("PLAN_INPUT_NOT_VERIFIED", JSONObject(execute(device, plan(step("type_text", "new"))).content).getString("code"))
    }

    @Test
    fun packageIsBoundAtObservationAndAfterEveryAction() {
        val initialTrees = listOf(
            screen("o1", node(1, "Go", clickable = true)).put("focus", JSONObject().put("package", "other.app")),
            screen("o1", node(1, "Go", clickable = true).put("package", "other.app")),
            screen("o1", node(1, "Go", clickable = true)).put("package", "other.app"),
        )
        for (tree in initialTrees) {
            val device = Device(tree)
            assertEquals("PLAN_APP_CHANGED", JSONObject(execute(device, plan(tap("Go", "Done"))).content).getString("code"))
            assertEquals(1, device.calls.size)
        }
        val device = Device(screen("o1", node(1, "Go", clickable = true)),
            action(screen("o2", node(3, "Done")).put("package_changed", true)))
        val result = JSONObject(execute(device, plan(tap("Go", "Done"), step("verify_text", "Done"))).content)
        assertEquals("PLAN_APP_CHANGED", result.getString("code"))
        assertEquals(2, device.calls.size)
        assertTrue(result.getJSONArray("steps").getJSONObject(0).getBoolean("dispatched"))
        assertEquals(0, result.getInt("verified_steps"))
    }

    @Test
    fun duplicateObservationIdsAndTruncatedAfterAreTerminalWithoutRefresh() {
        for (after in listOf(
            screen("o1", node(2, "Done")),
            screen("o2", node(2, "Done")).put("ui_tree_truncated", true),
        )) {
            val device = Device(screen("o1", node(1, "Go", clickable = true)), action(after))
            val result = JSONObject(execute(device, plan(tap("Go", "Done"), step("verify_text", "Done"))).content)
            assertFalse(result.getBoolean("ok"))
            assertTrue(result.getJSONArray("steps").getJSONObject(0).getBoolean("dispatched"))
            assertFalse(result.getJSONArray("steps").getJSONObject(0).getBoolean("verified"))
            assertEquals(2, device.calls.size)
        }
    }

    @Test
    fun displaySwitchWithinTheSameAppStopsBeforeFollowingSteps() {
        val initial = screen("o1", node(1, "Go", clickable = true)).put("display_id", 1)
        val after = screen("o2", node(2, "Done"))
            .put("focus", JSONObject().put("package", "com.example.app").put("display_id", 2))
        val device = Device(initial, action(after))
        val result = JSONObject(execute(device, plan(tap("Go", "Done"), step("verify_text", "Done"))).content)
        assertEquals("PLAN_DISPLAY_CHANGED", result.getString("code"))
        assertEquals(2, device.calls.size)
    }

    @Test
    fun missingAfterCanUseOneDelegatedObservationButNeverRepeatTheAction() {
        val device = Device(screen("o1", node(1, "Go", clickable = true)), JSONObject().put("ok", true),
            screen("o2", node(2, "Done")))
        val result = JSONObject(execute(device, plan(tap("Go", "Done"))).content)
        assertTrue(result.getBoolean("ok"))
        assertEquals(listOf("observe_screen", "tap_element", "observe_screen"), device.calls.map { it.name })
        assertEquals(2, result.getInt("observations"))
    }

    @Test
    fun approvalDeclineAndUnknownOutcomeStopWithoutRetryOrFurtherObservation() {
        for (code in listOf("USER_DECLINED", "CONFIRMATION_TIMED_OUT", "ACTION_OUTCOME_UNKNOWN", "NO_OBSERVATION", "PLAN_INTERRUPTED")) {
            val device = Device(screen("o1", node(1, "Go", clickable = true)), JSONObject().put("ok", false).put("code", code))
            val result = JSONObject(execute(device, plan(tap("Go", "Done").put("wait_ms", 2_000), step("verify_text", "Done"))).content)
            assertEquals("PLAN_TOOL_STOPPED", result.getString("code"))
            assertEquals(code, result.getString("cause_code"))
            assertEquals(2, device.calls.size)
            val first = result.getJSONArray("steps").getJSONObject(0)
            assertFalse(first.getBoolean("verified"))
            if (code == "ACTION_OUTCOME_UNKNOWN") assertTrue(first.isNull("dispatched")) else assertFalse(first.getBoolean("dispatched"))
            assertEquals("PLAN_ALREADY_EXECUTED", JSONObject(execute(device, plan(tap("Go", "Done"))).content).getString("code"))
            assertEquals(2, device.calls.size)
        }
    }

    @Test
    fun malformedAndExplicitlyUnverifiedActionResultsStop() {
        for (content in listOf("broken", """{"ok":"true"}""", """{"ok":true,"verified":false}""",
            """{"ok":true,"submitted":true}""", """{"ok":true,"after":null}""")) {
            val calls = mutableListOf<String>()
            val delegate = AgentModelClient.ToolExecutor { call ->
                calls += call.name
                AgentModelClient.ToolResult(if (call.name == "observe_screen") screen("o1", node(1, "Go", clickable = true)).toString() else content)
            }
            val result = MapleDivePlan.execute(call(plan(tap("Go", "Done"))), delegate) {}
            assertFalse(JSONObject(result.content).getBoolean("ok"))
            assertEquals(listOf("observe_screen", "tap_element"), calls)
        }
    }

    @Test
    fun cancellationStopsImmediatelyAndClaimPreventsReplayingPartialPlan() {
        var cancelled = false
        val device = Device(screen("o1", node(1, "Go", clickable = true)), action(screen("o2", node(2, "Done"))))
        val delegate = AgentModelClient.ToolExecutor { call ->
            device.execute(call).also { if (call.name == "tap_element") cancelled = true }
        }
        val call = call(plan(tap("Go", "Done"), step("verify_text", "Done")))
        assertThrows(AgentRunCancelledException::class.java) {
            MapleDivePlan.execute(call, delegate) { if (cancelled) throw AgentRunCancelledException() }
        }
        assertEquals(2, device.calls.size)
        assertEquals("PLAN_ALREADY_EXECUTED", JSONObject(MapleDivePlan.execute(call, delegate) {}.content).getString("code"))
        assertEquals(2, device.calls.size)
    }

    @Test
    fun delayedTapUsesFreshTargetThenWaitsForItsOutcomeWithoutReplaying() {
        val device = Device(
            waitingScreen("o1", node(0, "Loading")),
            waitingScreen("o2", node(7, "Go", clickable = true)),
            action(waitingScreen("o3", node(2, "Loading"))),
            waitingScreen("o4", node(9, "Done")),
        )
        val waiter = Waiter()
        val result = JSONObject(execute(device, plan(tap("Go", "Done").put("wait_ms", 1_000)), waiter).content)
        assertTrue(result.toString(), result.getBoolean("ok"))
        assertEquals(listOf("observe_screen", "observe_screen", "tap_element", "observe_screen"), device.calls.map { it.name })
        assertEquals(listOf(500L, 500L), waiter.timeouts)
        val target = JSONObject(device.calls[2].argumentsJson)
        assertEquals(7, target.getInt("index"))
        assertEquals("o2", target.getString("observation_id"))
        assertEquals(3, result.getInt("observations"))
        assertTrue(device.calls.all { it.planObservation })
        assertTrue(waiter.displays.all { it == 0 || it == 2 })
    }

    @Test
    fun uniqueDisabledTargetCanBecomeReadyBeforeOneTap() {
        val device = Device(
            waitingScreen("o1", node(1, "Go", clickable = true).put("enabled", false)),
            waitingScreen("o2", node(8, "Go", clickable = true)),
            action(waitingScreen("o3", node(3, "Done"))),
        )
        val waiter = Waiter(elapsedMs = 12L)
        assertTrue(JSONObject(execute(device, plan(tap("Go", "Done").put("wait_ms", 2_000)), waiter).content).getBoolean("ok"))
        assertEquals(listOf(500L), waiter.timeouts)
        assertEquals(1, device.calls.count { it.name == "tap_element" })
        assertEquals(8, JSONObject(device.calls.last().argumentsJson).getInt("index"))
    }

    @Test
    fun verificationWakesForAnEventAndNeverDispatchesAnAction() {
        val device = Device(waitingScreen("o1", node(1, "Loading")), waitingScreen("o2", node(2, "Ready")))
        val waiter = Waiter(elapsedMs = 8L)
        val result = JSONObject(execute(device, plan(step("verify_text", "Ready").put("wait_ms", 2_000)), waiter).content)
        assertTrue(result.getBoolean("ok"))
        assertEquals(listOf("observe_screen", "observe_screen"), device.calls.map { it.name })
        assertEquals(listOf(500L), waiter.timeouts)
    }

    @Test
    fun delayedEditorAndItsExactInputValueAreVerifiedWithoutAnotherWrite() {
        val device = Device(
            waitingScreen("o1", node(0, "Loading")), waitingScreen("o2", editor(4, "old")),
            action(waitingScreen("o3", editor(8, "old"))), waitingScreen("o4", editor(9, "new")),
        )
        val waiter = Waiter()
        val result = JSONObject(execute(device, plan(step("type_text", "new").put("wait_ms", 1_000)), waiter).content)
        assertTrue(result.getBoolean("ok"))
        assertEquals(1, device.calls.count { it.name == "type_text" })
        assertEquals(4, JSONObject(device.calls[2].argumentsJson).getInt("index"))
        assertEquals(listOf(500L, 500L), waiter.timeouts)
    }

    @Test
    fun readinessAndOutcomeShareOneStepBudget() {
        val device = Device(
            waitingScreen("o1", node(0, "Loading")), waitingScreen("o2", node(4, "Go", clickable = true)),
            action(waitingScreen("o3", node(0, "Loading"))), waitingScreen("o4", node(0, "Loading")),
        )
        val waiter = Waiter()
        val result = JSONObject(execute(device, plan(tap("Go", "Done").put("wait_ms", 600), step("verify_text", "Done")), waiter).content)
        assertEquals("PLAN_EXPECTATION_NOT_VERIFIED", result.getString("code"))
        assertEquals(listOf(500L, 100L), waiter.timeouts)
        assertEquals(1, device.calls.count { it.name == "tap_element" })
        assertEquals(1, result.getJSONArray("steps").length())
        assertTrue(result.getJSONArray("steps").getJSONObject(0).getBoolean("dispatched"))
    }

    @Test
    fun totalWaitingAndEventDrivenObservationCountAreBounded() {
        val delayed = Device(*(0..8).map { index ->
            waitingScreen("o$index", node(1, when (index) { 4 -> "First"; 8 -> "Second"; else -> "Loading" }))
        }.toTypedArray())
        val waiter = Waiter()
        val result = JSONObject(execute(delayed, plan(
            step("verify_text", "First").put("wait_ms", 2_000),
            step("verify_text", "Second").put("wait_ms", 2_000),
            step("verify_text", "Third").put("wait_ms", 2_000),
        ), waiter).content)
        assertEquals("PLAN_WAIT_LIMIT", result.getString("code"))
        assertEquals(4_000L, waiter.timeouts.sum())
        assertEquals(9, delayed.calls.size)
        assertEquals(2, result.getInt("verified_steps"))

        val noisy = Device(*(0 until 13).map { waitingScreen("n$it", node(1, "Loading")) }.toTypedArray())
        val events = Waiter(elapsedMs = 0L)
        val limited = JSONObject(execute(noisy, plan(step("verify_text", "Ready").put("wait_ms", 2_000)), events).content)
        assertEquals("PLAN_WAIT_LIMIT", limited.getString("code"))
        assertEquals(13, noisy.calls.size)
        assertEquals(12, events.timeouts.size)
    }

    @Test
    fun waitingNeverContinuesThroughAmbiguityPasswordsOrMalformedTrees() {
        val trees = listOf(
            waitingScreen("o1", node(1, "Go", clickable = true), node(2, desc = "Go", clickable = true)),
            waitingScreen("o1", node(1, "Go", clickable = true).put("password", true)),
            waitingScreen("o1", node(1, "Go", clickable = true), node(2, "Done")),
            waitingScreen("o1", node(1, "Loading")).put("ui_tree_truncated", true),
            waitingScreen("o1", node(1, "Loading")).put("ui_tree_status", "timeout"),
        )
        trees.forEach { tree ->
            val device = Device(tree)
            val waiter = Waiter()
            assertFalse(JSONObject(execute(device, plan(tap("Go", "Done").put("wait_ms", 2_000)), waiter).content).getBoolean("ok"))
            assertEquals(1, device.calls.size)
            assertTrue(waiter.timeouts.isEmpty())
        }
    }

    @Test
    fun refreshStopsAtPackageDisplayTruncationStalenessAndUnknownResults() {
        val trees = listOf(
            waitingScreen("o2", node(1, "Go", clickable = true)).put("focus", JSONObject().put("package", "other.app")),
            waitingScreen("o2", node(1, "Go", clickable = true)).put("display_id", 3),
            waitingScreen("o2", node(1, "Go", clickable = true)).apply { remove("display_id") },
            waitingScreen("o2", node(1, "Go", clickable = true)).put("ui_tree_truncated", true),
            waitingScreen("o1", node(1, "Go", clickable = true)),
            JSONObject().put("ok", false).put("code", "ACTION_OUTCOME_UNKNOWN"),
        )
        trees.forEach { tree ->
            val device = Device(waitingScreen("o1", node(1, "Loading")), tree)
            val waiter = Waiter()
            assertFalse(JSONObject(execute(device, plan(tap("Go", "Done").put("wait_ms", 2_000)), waiter).content).getBoolean("ok"))
            assertEquals(listOf("observe_screen", "observe_screen"), device.calls.map { it.name })
            assertEquals(1, waiter.timeouts.size)
        }
    }

    @Test
    fun inputIdentityChangesAndAmbiguousVerificationAreTerminalEvenWithWait() {
        listOf(
            waitingScreen("o2", editor(2, "new").put("view_id", "another")),
            waitingScreen("o2", editor(2, "new"), editor(3, "new")),
        ).forEach { after ->
            val device = Device(waitingScreen("o1", editor(1, "old")), action(after))
            val waiter = Waiter()
            assertFalse(JSONObject(execute(device, plan(step("type_text", "new").put("wait_ms", 2_000)), waiter).content).getBoolean("ok"))
            assertEquals(2, device.calls.size)
            assertTrue(waiter.timeouts.isEmpty())
        }
    }

    @Test
    fun steeringStopsBeforeObservationAndAfterACompletedActionWithoutCancellingTheRun() {
        val untouched = Device()
        val interrupted = JSONObject(execute(untouched, plan(step("verify_text", "Ready")), hasPendingSteering = { true }).content)
        assertEquals("PLAN_INTERRUPTED", interrupted.getString("code"))
        assertTrue(untouched.calls.isEmpty())

        var pending = false
        val device = Device(screen("o1", node(1, "Go", clickable = true)), action(screen("o2", node(2, "Done"), editor(3, "old"))))
        val delegate = AgentModelClient.ToolExecutor { tool -> device.execute(tool).also { if (tool.name == "tap_element") pending = true } }
        val args = JSONObject(plan(tap("Go", "Done"), step("type_text", "new"))).put("finish_on_success", true).toString()
        val result = execute(delegate, args, hasPendingSteering = { pending })
        val content = JSONObject(result.content)
        assertEquals("PLAN_INTERRUPTED", content.getString("code"))
        assertEquals(1, content.getInt("verified_steps"))
        assertEquals(2, device.calls.size)
        assertNull(result.verifiedPlanReply)
        assertTrue(pending)
    }

    @Test
    fun steeringAndCancellationDuringWaitPreventAnotherReadOrAction() {
        var pending = false
        val device = Device(waitingScreen("o1", node(1, "Loading")))
        val waiter = Waiter(duringWait = { pending = true })
        val result = execute(device, plan(tap("Go", "Done").put("wait_ms", 2_000)), waiter, { pending })
        assertEquals("PLAN_INTERRUPTED", JSONObject(result.content).getString("code"))
        assertEquals(1, device.calls.size)

        var cancelled = false
        val stopped = Device(waitingScreen("o1", node(1, "Loading")))
        val cancelWait = Waiter(duringWait = { cancelled = true })
        assertThrows(AgentRunCancelledException::class.java) {
            MapleDivePlan.execute(call(plan(step("verify_text", "Ready").put("wait_ms", 2_000))), stopped,
                prepareWait = cancelWait::prepare) { if (cancelled) throw AgentRunCancelledException() }
        }
        assertEquals(1, stopped.calls.size)
    }

    private fun execute(
        device: AgentModelClient.ToolExecutor, arguments: String, waiter: Waiter = Waiter(),
        hasPendingSteering: () -> Boolean = { false },
    ) = MapleDivePlan.execute(call(arguments), device, hasPendingSteering = hasPendingSteering, prepareWait = waiter::prepare) {}
    private fun call(arguments: String) = AgentModelClient.ToolCall("plan-1", MapleDivePlan.NAME, arguments, round = 6)
    private fun plan(vararg steps: JSONObject): String = JSONObject().put("package_name", "com.example.app").put("steps", JSONArray(steps.toList())).toString()
    private fun tap(text: String, expected: String): JSONObject = step("tap_element", text).put("expect_text", expected)
    private fun step(action: String, text: String): JSONObject = JSONObject().put("action", action).put("text", text)
    private fun action(after: JSONObject): JSONObject = JSONObject().put("ok", true).put("after", after)
    private fun screen(id: String, vararg nodes: JSONObject): JSONObject = JSONObject().put("ok", true)
        .put("observation_id", id).put("focus", JSONObject().put("package", "com.example.app"))
        .put("ui_tree_status", "available").put("ui_tree_truncated", false).put("ui_nodes", JSONArray(nodes.toList()))
    private fun waitingScreen(id: String, vararg nodes: JSONObject) = screen(id, *nodes).put("display_id", 2)
    private fun node(index: Int, text: String = "", desc: String = "", clickable: Boolean = false): JSONObject = JSONObject()
        .put("index", index).put("text", text).put("desc", desc).put("clickable", clickable).put("class", "TextView")
    private fun editor(index: Int, text: String): JSONObject = node(index, text).put("editable", true).put("class", "EditText").put("view_id", "query")

    private class Waiter(private val elapsedMs: Long? = null, private val duringWait: () -> Unit = {}) {
        val timeouts = mutableListOf<Long>()
        val displays = mutableListOf<Int>()
        fun prepare(display: Int): MapleDivePlan.UiWait {
            displays += display
            return MapleDivePlan.UiWait { timeout, checkpoint ->
                checkpoint()
                timeouts += timeout
                duringWait()
                checkpoint()
                elapsedMs ?: timeout
            }
        }
    }

    private class Device(vararg results: JSONObject) : AgentModelClient.ToolExecutor {
        val calls = mutableListOf<AgentModelClient.ToolCall>()
        private val results = ArrayDeque(results.toList())
        override fun execute(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
            calls += toolCall
            return AgentModelClient.ToolResult(results.removeFirst().toString())
        }
    }
}
