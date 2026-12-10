package io.github.mangi.eta.agent.approval

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalPolicyTest {
    private val self = "dev.mapleai.code"

    private fun phone(
        kind: PhoneActionKind,
        pkg: String? = "com.example.notes",
        secret: Boolean = false,
        sensitive: Boolean = false,
        scheduled: Boolean = false,
    ) = ApprovalAction(ApprovalCategory.PHONE, "tool", kind, pkg, secret, sensitive, scheduled)

    private fun eval(action: ApprovalAction, settings: ApprovalSettings = ApprovalSettings(), grants: RoundGrants = RoundGrants()) =
        ApprovalPolicy.evaluate(action, settings, grants, self)

    @Test
    fun observeIsAllowedWithoutAsking() {
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.OBSERVE)))
    }

    @Test
    fun fullAccessAllowsEveryConfirmationSilently() {
        val full = ApprovalSettings(fullAccess = true)
        for (category in listOf(ApprovalCategory.FILE_WRITE, ApprovalCategory.TERMINAL, ApprovalCategory.MCP, ApprovalCategory.ANDROID_SHELL)) {
            assertEquals(ApprovalVerdict.Allow, eval(ApprovalAction(category, "tool"), full))
        }
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP, sensitive = true), full))
        // 用户设成“每一步都确认”的聊天应用也不再问。
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP, pkg = "com.tencent.mm"), full))
    }

    @Test
    fun fullAccessStillHandsBackHardRules() {
        val full = ApprovalSettings(fullAccess = true)
        val secret = eval(phone(PhoneActionKind.INPUT, secret = true), full) as ApprovalVerdict.HandBack
        assertEquals(HandbackReason.SECRETS, secret.reason)
        val bank = eval(phone(PhoneActionKind.TAP, pkg = "com.eg.android.AlipayGphone"), full) as ApprovalVerdict.HandBack
        assertEquals(HandbackReason.DONT_TOUCH_APP, bank.reason)
    }

    @Test
    fun withoutFullAccessShellStillAsks() {
        assertTrue(eval(ApprovalAction(ApprovalCategory.ANDROID_SHELL, "android_shell")) is ApprovalVerdict.Ask)
    }

    @Test
    fun askEachTimeAsksOnNewAppThenAllowsNormalSteps() {
        val grants = RoundGrants()
        val first = eval(phone(PhoneActionKind.TAP), grants = grants) as ApprovalVerdict.Ask
        assertEquals(ApprovalReason.NEW_APP, first.reason)
        grants.apply(first, ApprovalChoice.ALLOW_ONCE)
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP), grants = grants))
        val sensitive = eval(phone(PhoneActionKind.TAP, sensitive = true), grants = grants) as ApprovalVerdict.Ask
        assertEquals(ApprovalReason.SENSITIVE_STEP, sensitive.reason)
    }

    @Test
    fun allowForRoundCoversSensitiveStepsInThatApp() {
        val grants = RoundGrants()
        val first = eval(phone(PhoneActionKind.TAP), grants = grants) as ApprovalVerdict.Ask
        grants.apply(first, ApprovalChoice.ALLOW_ROUND)
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP, sensitive = true), grants = grants))
    }

    @Test
    fun cancelGrantsNothing() {
        val grants = RoundGrants()
        val first = eval(phone(PhoneActionKind.TAP), grants = grants) as ApprovalVerdict.Ask
        grants.apply(first, ApprovalChoice.CANCEL)
        assertTrue(eval(phone(PhoneActionKind.TAP), grants = grants) is ApprovalVerdict.Ask)
    }

    @Test
    fun paymentAppsAreHandedBackByDefault() {
        val verdict = eval(phone(PhoneActionKind.TAP, pkg = "com.eg.android.AlipayGphone"))
        assertEquals(ApprovalVerdict.HandBack(HandbackReason.DONT_TOUCH_APP), verdict)
    }

    @Test
    fun messagingAppsConfirmEveryStepEvenWhenNeverAsk() {
        val settings = ApprovalSettings(mode = ApprovalMode.NEVER_ASK)
        val verdict = eval(phone(PhoneActionKind.TAP, pkg = "com.tencent.mm"), settings) as ApprovalVerdict.Ask
        assertEquals(ApprovalReason.EVERY_STEP_APP, verdict.reason)
    }

    @Test
    fun userRuleOverridesDefault() {
        val settings = ApprovalSettings(mode = ApprovalMode.NEVER_ASK, appRules = mapOf("com.tencent.mm" to AppRule.NORMAL))
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP, pkg = "com.tencent.mm"), settings))
    }

    @Test
    fun hardRulesHandBackUntilLifted() {
        assertEquals(
            ApprovalVerdict.HandBack(HandbackReason.SYSTEM_SETTINGS),
            eval(phone(PhoneActionKind.TAP, pkg = "com.android.settings")),
        )
        assertEquals(ApprovalVerdict.HandBack(HandbackReason.SECRETS), eval(phone(PhoneActionKind.INPUT, secret = true)))
        assertEquals(ApprovalVerdict.HandBack(HandbackReason.MAPLE_CODE), eval(phone(PhoneActionKind.TAP, pkg = self)))
        val lifted = ApprovalSettings(mode = ApprovalMode.NEVER_ASK, lifted = LiftableRestriction.entries.toSet())
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP, pkg = "com.android.settings"), lifted))
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.INPUT, secret = true), lifted))
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP, pkg = self), lifted))
    }

    @Test
    fun alwaysAllowSkipsQuestionsButNotHardRules() {
        val settings = ApprovalSettings(alwaysAllowEnabled = true, alwaysAllow = setOf("com.example.notes", "com.eg.android.AlipayGphone"))
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP), settings))
        assertTrue(eval(phone(PhoneActionKind.TAP, pkg = "com.eg.android.AlipayGphone"), settings) is ApprovalVerdict.HandBack)
    }

    @Test
    fun oncePerTaskModeAsksOnlyOnce() {
        val settings = ApprovalSettings(mode = ApprovalMode.NO_CONFIRM_THIS_TASK)
        val grants = RoundGrants()
        val first = eval(phone(PhoneActionKind.OPEN_APP), settings, grants) as ApprovalVerdict.Ask
        assertEquals(ApprovalReason.FIRST_IN_TASK, first.reason)
        grants.apply(first, ApprovalChoice.ALLOW_ONCE)
        assertEquals(ApprovalVerdict.Allow, eval(phone(PhoneActionKind.TAP, pkg = "com.other"), settings, grants))
    }

    @Test
    fun shellAlwaysAsksEvenWhenNeverAsk() {
        val action = ApprovalAction(ApprovalCategory.ANDROID_SHELL, "android_shell")
        val grants = RoundGrants()
        val verdict = eval(action, ApprovalSettings(mode = ApprovalMode.NEVER_ASK), grants) as ApprovalVerdict.Ask
        grants.apply(verdict, ApprovalChoice.ALLOW_ONCE)
        assertTrue(eval(action, grants = grants) is ApprovalVerdict.Ask)
        grants.apply(verdict, ApprovalChoice.ALLOW_ROUND)
        assertEquals(ApprovalVerdict.Allow, eval(action, grants = grants))
    }

    @Test
    fun categoryTogglesAndScheduledRuns() {
        val terminal = ApprovalAction(ApprovalCategory.TERMINAL, "terminal")
        assertTrue(eval(terminal) is ApprovalVerdict.Ask)
        assertEquals(ApprovalVerdict.Allow, eval(terminal, ApprovalSettings(confirmTerminal = false)))
        assertEquals(ApprovalVerdict.Allow, eval(terminal.copy(scheduled = true)))
    }

    @Test
    fun classifierMapsToolsToCategories() {
        assertEquals(ApprovalCategory.FILE_WRITE, ApprovalClassifier.classify("write_file", JSONObject())?.category)
        assertEquals(ApprovalCategory.TERMINAL, ApprovalClassifier.classify("terminal", JSONObject().put("command", "ls"))?.category)
        assertNull(ApprovalClassifier.classify("terminal", JSONObject().put("action", "open")))
        assertEquals(ApprovalCategory.MCP, ApprovalClassifier.classify("mcp_server_tool_abc", JSONObject())?.category)
        assertEquals(ApprovalCategory.MCP, ApprovalClassifier.classify("rea_search_tools", JSONObject())?.category)
        assertEquals(ApprovalCategory.MCP, ApprovalClassifier.classify("rea_call_tool", JSONObject())?.category)
        assertNull(ApprovalClassifier.classify("rea_unregistered", JSONObject()))
        assertEquals(PhoneActionKind.TAP, ApprovalClassifier.classify("tap_element", JSONObject())?.phoneKind)
        assertNull(ApprovalClassifier.classify("read_file", JSONObject()))
    }

    @Test
    fun sensitiveLabels() {
        assertTrue(ApprovalPolicy.isSensitiveLabel("发送"))
        assertTrue(ApprovalPolicy.isSensitiveLabel("Pay now"))
        assertEquals(false, ApprovalPolicy.isSensitiveLabel("返回"))
    }
}
