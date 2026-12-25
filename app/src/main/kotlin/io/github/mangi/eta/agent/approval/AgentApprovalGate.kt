package io.github.mangi.eta.agent.approval

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.device.privileged.PrivilegedConnections
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginScreenConfirmation
import io.github.mangi.eta.agent.plugin.isPluginToolName
import io.github.mangi.eta.agent.phone.PhoneApps
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.PhoneStepOutcome
import io.github.mangi.eta.agent.phone.PhoneTaskEnd
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.phone.skills.PhoneSkillLearning
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTools
import io.github.mangi.eta.agent.tool.device.AndroidShellTool
import io.github.mangi.eta.agent.tool.device.PhoneObservationRegistry
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.ui.app.MainActivity
import org.json.JSONArray
import org.json.JSONObject

/**
 * 运行时与本地工具之间的确认关口：每次工具调用先按 [ApprovalPolicy] 判断，
 * 需要时显示确认卡或“需要你来操作”卡并等待，再交给原有执行器。android_shell 也在这里执行。
 * 用户取消只作废当前这一步，任务继续；模型收到明确的结果码。
 */
internal class AgentApprovalGate(
    context: Context,
    private val runId: String,
    private val controller: AgentRunController,
    private val scheduled: Boolean,
    private val modelConfig: AgentModelClient.ModelConfig?,
    private val conversationId: String?,
    private val taskPrompt: String,
    private val delegate: AgentModelClient.ToolExecutor,
    private val mapleDive: Boolean = false,
    private val pluginToolLabel: (String) -> String? = { null },
    private val screenConfirm: PluginEntry? = null,
) : AgentModelClient.ToolExecutor {
    private val appContext = context.applicationContext
    private val grants = RoundGrants()

    @Volatile
    private var usedPhoneSkill: String? = null

    override fun execute(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        if (toolCall.name == "release_gui") return delegate.execute(toolCall)
        if (toolCall.name == AndroidShellTool.NAME) return executeShell(toolCall)
        val args = runCatching { JSONObject(toolCall.argumentsJson) }.getOrDefault(JSONObject())
        if (toolCall.name == "skills_read") notePhoneSkill(args)
        val classified = ApprovalClassifier.classify(toolCall.name, args) { name ->
            runCatching { CustomLinuxTools.find(name) != null }.getOrDefault(false)
        } ?: return delegate.execute(toolCall)
        return if (classified.category == ApprovalCategory.PHONE) {
            val target = if (mapleDive && toolCall.name == "type_text" && args.isNull("index") &&
                args.optString("mode", "replace").equals("replace", ignoreCase = true)) {
                PhoneObservationRegistry.diveInputTarget(args.optString("observation_id"))
            } else null
            val bound = if (target == null) toolCall else {
                args.put("observation_id", target.first).put("index", target.second)
                toolCall.copy(argumentsJson = args.toString())
            }
            executePhone(bound, args, classified.phoneKind ?: PhoneActionKind.TAP)
        } else {
            executeGeneral(toolCall, args, classified.category)
        }
    }

    private fun executeGeneral(
        call: AgentModelClient.ToolCall,
        args: JSONObject,
        category: ApprovalCategory,
    ): AgentModelClient.ToolResult {
        val action = ApprovalAction(category = category, toolName = call.name, scheduled = scheduled)
        val verdict = ApprovalPolicy.evaluate(action, ApprovalSettingsStore.current(appContext), grants, appContext.packageName)
        if (verdict is ApprovalVerdict.Ask) {
            val detail = if (isPluginToolName(call.name)) pluginToolLabel(call.name)
                ?: ApprovalClassifier.detailFor(category, call.name, args)
                else ApprovalClassifier.detailFor(category, call.name, args)
            val title = if (isPluginToolName(call.name)) appContext.getString(R.string.maple_plugin_tools_confirm_title)
                else titleFor(verdict.reason, null)
            val choice = ask(verdict, category, title, detail, null, null)
            if (choice == null || choice == ApprovalChoice.CANCEL) return declined(choice == null)
        }
        return delegate.execute(call)
    }

    private fun executeShell(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        screenAccessError()?.let { return it }
        val parsed = AndroidShellTool.parse(call.argumentsJson)
        if (parsed is AndroidShellTool.Parsed.Invalid) return failure(parsed.code, parsed.message)
        val request = (parsed as AndroidShellTool.Parsed.Ok).request
        if (!PhoneControlSettingsStore.current(appContext).androidShellEnabled) {
            return failure("ANDROID_SHELL_OFF", appContext.getString(R.string.maple_dive_shell_off))
        }
        PrivilegedConnections.init(appContext)
        val backend = PrivilegedConnections.activeBackend()
        val identity = backend?.identity()
        if (backend == null || identity == null) {
            return failure("NO_PRIVILEGED_CONNECTION", "没有可用的连接方式（Shizuku 或 Root），本次未执行")
        }
        PhoneTaskMonitor.ensureStarted(runId, controller, mapleDive)
        screenAccessError()?.let { return it }
        val action = ApprovalAction(category = ApprovalCategory.ANDROID_SHELL, toolName = call.name)
        val verdict = ApprovalPolicy.evaluate(action, ApprovalSettingsStore.current(appContext), grants, appContext.packageName)
        if (verdict is ApprovalVerdict.Ask) {
            val identityText = appContext.getString(
                R.string.maple_phone_confirm_identity,
                AndroidShellTool.identityLabel(identity),
                connectionName(identity.kind.wire),
            )
            val choice = ask(
                verdict,
                ApprovalCategory.ANDROID_SHELL,
                appContext.getString(R.string.maple_phone_confirm_title_shell),
                request.command,
                null,
                identityText,
            )
            screenAccessError()?.let { return it }
            if (choice == null || choice == ApprovalChoice.CANCEL) return declined(choice == null)
        }
        screenAccessError()?.let { return it }
        if (!PhoneControlSettingsStore.current(appContext).androidShellEnabled) {
            return failure("ANDROID_SHELL_OFF", appContext.getString(R.string.maple_dive_shell_off))
        }
        val json = AndroidShellTool.execute(backend, identity, request, controller)
        return AgentModelClient.ToolResult(json.toString(), command = request.command)
    }

    private fun executePhone(
        call: AgentModelClient.ToolCall,
        args: JSONObject,
        kind: PhoneActionKind,
    ): AgentModelClient.ToolResult {
        screenAccessError()?.let { return it }
        PhoneTaskMonitor.ensureStarted(runId, controller, mapleDive)
        screenAccessError()?.let { return it }
        usedPhoneSkill?.let { PhoneTaskMonitor.noteSkillUsed(runId, it) }
        val onVirtualDisplay = VirtualDisplayController.snapshots.value.active
        val targetPackage = targetPackage(call.name, args, kind, onVirtualDisplay)
        val node = PhoneObservationRegistry.node(args.optString("observation_id"), args.optIntOrNull("index"))
        val inputNode = node ?: if (kind == PhoneActionKind.INPUT) PhoneObservationRegistry.focusedEditable() else null
        val secretField = kind == PhoneActionKind.INPUT && inputNode != null && (
            inputNode.password || io.github.mangi.eta.agent.phone.privacy.ScreenTextMasker.looksLikeCodeField(
                inputNode.hint,
                inputNode.viewId,
                inputNode.desc,
            )
            )
        val label = node?.let { it.text.ifBlank { it.desc } }.orEmpty()
        val sensitive = ApprovalClassifier.submitsByArguments(call.name, args) ||
            (kind == PhoneActionKind.TAP && ApprovalPolicy.isSensitiveLabel(label))
        val role = node?.className?.substringAfterLast('.').orEmpty()
        val action = ApprovalAction(
            category = ApprovalCategory.PHONE,
            toolName = call.name,
            phoneKind = kind,
            targetPackage = targetPackage,
            secretField = secretField,
            sensitiveStep = sensitive,
            scheduled = scheduled,
        )
        val settings = ApprovalSettingsStore.current(appContext)
        val policy = ApprovalPolicy.evaluate(action, settings, grants, appContext.packageName)
        if (policy is ApprovalVerdict.HandBack) return handBack(policy.reason, kind, targetPackage)
        val confirmation = if (screenConfirm != null && !conversationId.isNullOrBlank() &&
            call.name !in setOf("get_clipboard", "set_clipboard", "wait", "present_to_user")
        ) PluginScreenConfirmation(screenConfirm, conversationId) else null
        // A missing or stale decision can only add a prompt, never grant permission.
        val pluginAsk = confirmation != null && runCatching {
            confirmation.requiresApproval(call.name, sensitive || secretField, args.optString("button"))
        }.getOrDefault(true)
        val verdict = policy as? ApprovalVerdict.Ask ?: if (pluginAsk) {
            ApprovalVerdict.Ask(ApprovalReason.EVERY_STEP_APP, roundKey = "plugin:screen-confirm")
        } else null
        var approved = false
        var success = false
        try {
            if (verdict != null) {
                val appLabel = targetPackage?.let { PhoneApps.label(appContext, it) }
                val detail = phoneDetail(kind, appLabel, label.takeIf { sensitive })
                val choice = ask(verdict, ApprovalCategory.PHONE, titleFor(verdict.reason, appLabel), detail, targetPackage, null)
                screenAccessError()?.let { return it }
                if (mapleDive && controller.hasPendingSteering) return interrupted()
                if (choice == null || choice == ApprovalChoice.CANCEL) {
                    PhoneTaskMonitor.recordStep(
                        appContext, runId, kind, targetPackage,
                        if (choice == null) PhoneStepOutcome.TIMED_OUT else PhoneStepOutcome.DECLINED, role, sensitive,
                    )
                    return declined(choice == null)
                }
                approved = true
            }
            screenAccessError()?.let { return it }
            if (mapleDive && controller.hasPendingSteering) return interrupted()
            val result = delegate.execute(call)
            val ok = runCatching { JSONObject(result.content).optBoolean("ok", true) }.getOrDefault(true)
            success = !result.isError && runCatching { JSONObject(result.content).opt("ok") == true }.getOrDefault(false)
            PhoneTaskMonitor.recordStep(
                appContext, runId, kind, targetPackage,
                if (ok) PhoneStepOutcome.DONE else PhoneStepOutcome.FAILED, role, sensitive,
            )
            return result
        } finally {
            // Losing a receipt must not repeat a phone action or open a confirmation window.
            if (confirmation != null) runCatching { confirmation.finish(approved, success) }
        }
    }

    private fun handBack(reason: HandbackReason, kind: PhoneActionKind, pkg: String?): AgentModelClient.ToolResult {
        val appLabel = pkg?.let { PhoneApps.label(appContext, it) }
        val handoff = PendingHandoff(
            id = ApprovalCenter.newHandoffId(),
            runId = runId,
            reason = reason,
            title = appContext.getString(R.string.maple_phone_handoff_title),
            detail = handbackText(reason, appLabel),
            packageName = pkg,
            createdAtElapsedMs = SystemClock.elapsedRealtime(),
        )
        val notified = !MainActivity.isInForeground && !ApprovalCenter.overlayCanRender() &&
            ApprovalNotifier.postHandoff(appContext, handoff)
        val outcome = try {
            ApprovalCenter.awaitHandoff(handoff) { controller.isCancelled }
        } finally {
            if (notified) ApprovalNotifier.cancel(appContext, handoff.id)
            PhoneTaskMonitor.touch(runId)
        }
        return when (outcome) {
            HandoffOutcome.CONTINUED -> {
                PhoneTaskMonitor.recordStep(appContext, runId, kind, pkg, PhoneStepOutcome.USER_HANDLED)
                failure(
                    "USER_HANDLED",
                    "这一步按规则交给用户，用户已自己完成并点了继续。先重新 observe_screen 确认当前界面，再继续剩下的步骤，不要重复这一步",
                )
            }
            HandoffOutcome.STOPPED -> {
                PhoneTaskMonitor.recordStep(appContext, runId, kind, pkg, PhoneStepOutcome.HANDED_BACK)
                PhoneTaskMonitor.stop(runId, PhoneTaskEnd.USER_STOPPED)
                failure("USER_STOPPED", "用户在“需要你来操作”卡上停止了任务")
            }
            HandoffOutcome.TIMED_OUT -> {
                PhoneTaskMonitor.recordStep(appContext, runId, kind, pkg, PhoneStepOutcome.HANDED_BACK)
                PhoneTaskMonitor.stop(runId, PhoneTaskEnd.HANDBACK_TIMEOUT)
                failure("HANDBACK_TIMEOUT", "用户 3 分钟内没有完成交还的这一步，任务已结束")
            }
            HandoffOutcome.CANCELLED -> failure("CANCELLED", "任务已停止")
        }
    }

    private fun ask(
        verdict: ApprovalVerdict.Ask,
        category: ApprovalCategory,
        title: String,
        detail: String,
        pkg: String?,
        identity: String?,
    ): ApprovalChoice? {
        val now = SystemClock.elapsedRealtime()
        val pending = PendingApproval(
            id = ApprovalCenter.newApprovalId(),
            runId = runId,
            category = category,
            reason = verdict.reason,
            title = title,
            detail = detail,
            packageName = pkg,
            appLabel = pkg?.let { PhoneApps.label(appContext, it) },
            identity = identity,
            createdAtElapsedMs = now,
            deadlineElapsedMs = now + ApprovalCenter.TIMEOUT_MS,
        )
        val notified = !MainActivity.isInForeground && !ApprovalCenter.overlayCanRender() &&
            ApprovalNotifier.postApproval(appContext, pending)
        val divePhone = mapleDive && category == ApprovalCategory.PHONE
        val choice = try {
            ApprovalCenter.ask(pending) { controller.isCancelled || (divePhone && controller.hasPendingSteering) }
        } finally {
            if (notified) ApprovalNotifier.cancel(appContext, pending.id)
            PhoneTaskMonitor.touch(runId)
            if (divePhone) AndroidAgentLogger.debug { "MapleDive approval_ms=${SystemClock.elapsedRealtime() - now}" }
        }
        if (divePhone && controller.hasPendingSteering) return ApprovalChoice.CANCEL
        if (choice != null) grants.apply(verdict, choice)
        return choice
    }

    /** 本轮结束：结算手机任务、技能结果与技能草稿。由运行执行器在 run 结束时调用一次。 */
    fun finish(ok: Boolean, cancelled: Boolean) {
        ApprovalCenter.cancelRun(runId)
        val task = PhoneTaskMonitor.finish(runId, ok, cancelled) ?: return
        runCatching {
            PhoneSkillLearning.onTaskFinished(appContext, task, ok, modelConfig, conversationId, taskPrompt)
        }
    }

    private fun notePhoneSkill(args: JSONObject) {
        val id = args.optString("skillId").trim()
        if (id.startsWith("phone-")) usedPhoneSkill = id
    }

    private fun targetPackage(name: String, args: JSONObject, kind: PhoneActionKind, onVirtualDisplay: Boolean): String? {
        if (kind == PhoneActionKind.OPEN_APP) {
            args.optString("package_name").trim().takeIf(String::isNotBlank)?.let { return it }
            if (name == "open_uri") {
                val uri = args.optString("uri").trim()
                return runCatching {
                    appContext.packageManager.resolveActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(uri)),
                        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                    )?.activityInfo?.packageName
                }.getOrNull()?.takeUnless { it == "android" }
            }
            val appName = args.optString("app_name").trim()
            if (appName.isNotBlank()) return resolveByLabel(appName)
            return null
        }
        if (kind == PhoneActionKind.SYSTEM_PANEL) return "com.android.systemui"
        val displayId = if (onVirtualDisplay) VirtualDisplayController.snapshots.value.displayId else android.view.Display.DEFAULT_DISPLAY
        val live = runCatching { AgentAccessibilityService.current()?.currentPackageName(displayId) }.getOrNull()
        return live?.takeIf(String::isNotBlank) ?: PhoneObservationRegistry.packageName()
    }

    private fun resolveByLabel(appName: String): String? = runCatching {
        val pm = appContext.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
            .firstOrNull { it.loadLabel(pm).toString().equals(appName, ignoreCase = true) }
            ?.activityInfo?.packageName
    }.getOrNull()

    private fun titleFor(reason: ApprovalReason, appLabel: String?): String {
        val app = appLabel ?: appContext.getString(R.string.maple_phone_unknown_app)
        return when (reason) {
            ApprovalReason.NEW_APP -> appContext.getString(R.string.maple_phone_confirm_title_new_app, app)
            ApprovalReason.SENSITIVE_STEP -> appContext.getString(R.string.maple_phone_confirm_title_sensitive, app)
            ApprovalReason.EVERY_STEP_APP -> appContext.getString(R.string.maple_phone_confirm_title_every_step, app)
            ApprovalReason.FIRST_IN_TASK -> appContext.getString(R.string.maple_phone_confirm_title_task)
            ApprovalReason.SHELL_COMMAND -> appContext.getString(R.string.maple_phone_confirm_title_shell)
            ApprovalReason.FILE_CHANGE -> appContext.getString(R.string.maple_phone_confirm_title_file)
            ApprovalReason.TERMINAL_COMMAND -> appContext.getString(R.string.maple_phone_confirm_title_terminal)
            ApprovalReason.MCP_CALL -> appContext.getString(R.string.maple_phone_confirm_title_mcp)
        }
    }

    private fun phoneDetail(kind: PhoneActionKind, appLabel: String?, control: String?): String {
        val app = appLabel ?: appContext.getString(R.string.maple_phone_unknown_app)
        val action = appContext.getString(PhoneTexts.kindLabel(kind))
        return if (control.isNullOrBlank()) {
            appContext.getString(R.string.maple_phone_confirm_detail, action, app)
        } else {
            appContext.getString(R.string.maple_phone_confirm_detail_control, action, control.take(24), app)
        }
    }

    private fun handbackText(reason: HandbackReason, appLabel: String?): String {
        val app = appLabel ?: appContext.getString(R.string.maple_phone_unknown_app)
        return when (reason) {
            HandbackReason.SYSTEM_SETTINGS -> appContext.getString(R.string.maple_phone_handoff_system)
            HandbackReason.SECRETS -> appContext.getString(R.string.maple_phone_handoff_secret)
            HandbackReason.MAPLE_CODE -> appContext.getString(R.string.maple_phone_handoff_self)
            HandbackReason.DONT_TOUCH_APP -> appContext.getString(R.string.maple_phone_handoff_dont_touch, app)
        }
    }

    private fun connectionName(wire: String): String = when (wire) {
        "shizuku" -> appContext.getString(R.string.maple_phone_conn_shizuku)
        else -> appContext.getString(R.string.maple_phone_conn_root)
    }

    private fun interrupted() = failure("PLAN_INTERRUPTED", appContext.getString(R.string.maple_dive_step_interrupted))

    private fun declined(timedOut: Boolean): AgentModelClient.ToolResult = if (timedOut) {
        failure("CONFIRMATION_TIMED_OUT", "用户 30 秒内没有确认，这一步已取消、没有执行；任务没有结束，可以换一种做法或询问用户")
    } else {
        failure("USER_DECLINED", "用户取消了这一步，它没有执行；任务没有结束，不要原样重试，可以换一种做法或询问用户")
    }

    private fun failure(code: String, message: String): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(JSONObject().put("ok", false).put("code", code).put("message", message).toString())

    private fun screenAccessError(): AgentModelClient.ToolResult? = when {
        mapleDive -> if (AgentAccessibilityService.isAvailable()) null
            else failure("ACCESSIBILITY_UNAVAILABLE", appContext.getString(R.string.maple_dive_accessibility_required))
        PhoneControlSettingsStore.current(appContext).enabled -> null
        else -> failure("PHONE_CONTROL_OFF", appContext.getString(R.string.maple_phone_mode_need_switch))
    }

    private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null

    companion object {
        /** 入口独立；Shell 开关、连接身份与逐条确认共用。 */
        fun extendTools(context: Context, tools: JSONArray, mapleDive: Boolean = false): JSONArray {
            val settings = PhoneControlSettingsStore.current(context)
            if (!settings.androidShellEnabled) return tools
            if (mapleDive && !AgentAccessibilityService.isAvailable() || !mapleDive && !settings.enabled) return tools
            PrivilegedConnections.init(context)
            val identity = runCatching { PrivilegedConnections.activeBackend()?.identity() }.getOrNull() ?: return tools
            return tools.put(AndroidShellTool.schema(identity))
        }

        /** 生命周期规则结束这一轮时，给出真实原因作为结果文字；不是这类结束返回 null。 */
        fun stopReasonText(context: Context, runId: String): String? =
            PhoneTaskMonitor.pendingEnd(runId)?.let { context.getString(PhoneTexts.endLabel(it)) }
    }
}
