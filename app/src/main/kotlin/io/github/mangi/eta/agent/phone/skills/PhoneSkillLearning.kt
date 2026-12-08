package io.github.mangi.eta.agent.phone.skills

import android.content.Context
import io.github.mangi.eta.agent.approval.PhoneActionKind
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.PhoneStep
import io.github.mangi.eta.agent.phone.PhoneStepOutcome
import io.github.mangi.eta.agent.phone.PhoneTaskEnd
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.phone.PhoneTaskState
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.core.AndroidAgentLogger
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 手机技能的学习与管理：任务结束时结算技能使用结果、为成功的任务起草技能；
 * 保留、导入、启停与删除都落到已有的技能系统里（skills 目录 + 技能索引），不另建存储。
 */
internal object PhoneSkillLearning {
    const val MIN_ACCEPTED_ACTIONS = 3
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "maple-phone-skill").apply { isDaemon = true } }

    /** 正在起草的会话；对话里的草稿卡据此显示“正在整理”。 */
    private val mutableDrafting = MutableStateFlow<Set<String>>(emptySet())
    val drafting: StateFlow<Set<String>> = mutableDrafting.asStateFlow()

    /** 最近一次起草失败的原因（按会话）。 */
    private val mutableDraftErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val draftErrors: StateFlow<Map<String, String>> = mutableDraftErrors.asStateFlow()

    fun onTaskFinished(
        context: Context,
        task: PhoneTaskState,
        ok: Boolean,
        config: AgentModelClient.ModelConfig?,
        conversationId: String?,
        taskPrompt: String,
    ) {
        val app = context.applicationContext
        val end = task.ended ?: return
        task.usedSkillId?.let { skillId ->
            recordUse(app, skillId, evaluate(end, ok, task))
            return
        }
        val eligible = ok && end == PhoneTaskEnd.FINISHED && !task.declined && !task.handedBack &&
            task.acceptedCount >= MIN_ACCEPTED_ACTIONS
        if (!eligible || config == null || !PhoneControlSettingsStore.current(app).learningEnabled) return
        val steps = PhoneTaskMonitor.log.value
            .filter { it.runId == task.runId && it.outcome == PhoneStepOutcome.DONE && it.kind != PhoneActionKind.OBSERVE }
            .reversed()
        if (steps.count { it.kind.mutates } < MIN_ACCEPTED_ACTIONS) return
        val key = conversationId ?: task.runId
        mutableDrafting.value = mutableDrafting.value + key
        worker.execute {
            val result = runCatching { draft(config, steps, taskPrompt) }
            mutableDrafting.value = mutableDrafting.value - key
            result.onSuccess { skill ->
                PhoneSkillDrafts.add(
                    app,
                    PhoneSkillDraft(
                        id = UUID.randomUUID().toString(),
                        createdAtEpochMs = System.currentTimeMillis(),
                        conversationId = conversationId,
                        markdown = PhoneSkillFormat.render(skill),
                        title = skill.title,
                        name = skill.name,
                    ),
                )
                mutableDraftErrors.value = mutableDraftErrors.value - key
            }.onFailure { failure ->
                AndroidAgentLogger.warn("Phone skill draft failed: ${failure.javaClass.simpleName}")
                mutableDraftErrors.value = mutableDraftErrors.value + (key to (failure.message ?: failure.javaClass.simpleName))
            }
        }
    }

    fun evaluate(end: PhoneTaskEnd, ok: Boolean, task: PhoneTaskState): PhoneSkillUse = when {
        task.declined || task.handedBack -> PhoneSkillUse.NOT_EVALUABLE
        end == PhoneTaskEnd.USER_STOPPED || end == PhoneTaskEnd.SCREEN_OFF || end == PhoneTaskEnd.LOCKED ||
            end == PhoneTaskEnd.HANDBACK_TIMEOUT -> PhoneSkillUse.NOT_EVALUABLE
        ok && end == PhoneTaskEnd.FINISHED -> PhoneSkillUse.SUCCESS
        else -> PhoneSkillUse.FAILURE
    }

    private fun recordUse(context: Context, skillId: String, use: PhoneSkillUse) {
        val before = PhoneSkillLedger.get(context, skillId)
        val after = PhoneSkillLedger.update(context, skillId) { PhoneSkillLifecycle.record(it, use) } ?: return
        if (before.stage != PhoneSkillStage.AUTO_DISABLED && after.stage == PhoneSkillStage.AUTO_DISABLED) {
            runCatching { SkillRuntime.createIndexService(context).setSkillEnabled(skillId, false) }
        }
    }

    /** 抽象动作列表：只有动作种类、应用包名与控件类型；没有屏幕文字、图片或坐标。 */
    fun abstractActions(steps: List<PhoneStep>): String = steps.mapIndexed { index, step ->
        buildString {
            append(index + 1).append(". ").append(step.kind.wire)
            step.packageName?.let { append(" app=").append(it) }
            if (step.role.isNotBlank()) append(" control=").append(step.role)
            if (step.sensitive) append(" (submits)")
        }
    }.joinToString("\n")

    private fun draft(config: AgentModelClient.ModelConfig, steps: List<PhoneStep>, taskPrompt: String): PhoneSkill {
        val packages = steps.mapNotNull { it.packageName }.filter { it.isNotBlank() }.distinct()
        val maskedPrompt = PhoneSkillFormat.maskNumbers(taskPrompt.take(600))
        val user = "Task request (numbers masked):\n$maskedPrompt\n\nAccepted actions in order:\n${abstractActions(steps)}"
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", DRAFT_SYSTEM_PROMPT))
            .put(AgentConversationCodec.userTextMessage(user))
        val response = ProviderClientFactory.getClient(config).complete(
            ProviderRequest(config = config, messages = messages, tools = JSONArray(), purpose = ProviderRequestPurpose.TRANSCRIPT_REFINE),
            AgentRunController(),
        ) { }
        check(response.stopReason == AssistantStopReason.END_TURN) { "model stopped: ${response.stopReason}" }
        val raw = response.assistantMessage.optString("content")
        val jsonText = raw.substring(raw.indexOf('{').coerceAtLeast(0), (raw.lastIndexOf('}') + 1).coerceAtLeast(0))
        val json = JSONObject(jsonText)
        fun text(key: String) = PhoneSkillFormat.maskNumbers(json.optString(key).trim())
        val stepList = json.optJSONArray("steps")?.let { array ->
            (0 until array.length()).map { PhoneSkillFormat.maskNumbers(array.optString(it).trim()) }.filter(String::isNotBlank)
        }.orEmpty()
        val name = json.optString("name").trim().lowercase().let { candidate ->
            val prefixed = if (candidate.startsWith("phone-")) candidate else "phone-$candidate"
            if (PhoneSkillFormat.isValidName(prefixed)) prefixed else PhoneSkillFormat.slug(candidate)
        }
        val skill = PhoneSkill(
            name = name,
            title = text("title"),
            description = text("description"),
            trigger = text("trigger"),
            packages = packages,
            entry = text("entry"),
            steps = stepList,
            pitfalls = text("pitfalls"),
            doneWhen = text("done_when"),
            handBackWhen = text("hand_back_when"),
        )
        // 走一遍与导入相同的校验，保证草稿能被保留。
        val parsed = PhoneSkillFormat.parse(PhoneSkillFormat.render(skill))
        check(parsed is PhoneSkillFormat.Parsed.Ok) { "draft incomplete: ${(parsed as PhoneSkillFormat.Parsed.Invalid).problem}" }
        return parsed.skill
    }

    private val DRAFT_SYSTEM_PROMPT = """
        You turn a finished phone task into a reusable phone skill for an Android agent.
        You only see the task request (numbers masked) and an abstract list of accepted actions:
        action kind, app package and control type. There is no screen text, image or coordinate.
        Return one JSON object and nothing else, with these string fields:
        name (lowercase kebab-case English, 2-5 words, no prefix), title, description, trigger,
        entry, pitfalls, done_when, hand_back_when, and steps (array of strings, one action each).
        Rules: write in the language of the task request; generalise the task so it works next time;
        replace any person name, contact, amount, number, address, message text or other input with a
        placeholder such as {{recipient}}, {{amount}} or {{message}}; never invent screen text;
        hand_back_when must name the moments the user has to act (sign-in, payment, verification code).
    """.trimIndent()

    // ---- 管理：落在已有技能系统里 ----

    enum class InstallError { EXISTS, NOT_PHONE_SKILL, WRITE_FAILED }

    class InstallException(val error: InstallError, cause: Throwable? = null) : Exception(error.name, cause)

    fun isPhoneSkill(entry: SkillIndexEntry): Boolean =
        entry.metadata["type"] == PhoneSkillFormat.TYPE || entry.id.startsWith("phone-")

    fun listInstalled(context: Context, refresh: Boolean = false): List<SkillIndexEntry> =
        SkillRuntime.createIndexService(context).listSkillsForManagement(forceRefresh = refresh)
            .filter { it.installed && isPhoneSkill(it) }

    fun readMarkdown(entry: SkillIndexEntry): String = File(entry.skillFilePath).readText()

    /** 写入 skills/<name>/SKILL.md 并登记为用户技能；[overwrite] 只允许覆盖已有的手机技能。 */
    fun install(context: Context, skill: PhoneSkill, overwrite: Boolean) {
        val index = SkillRuntime.createIndexService(context)
        val root = SkillRuntime.skillsRoot(context)
        index.withMutationLock {
            val existing = index.listSkillsForManagement().firstOrNull { it.id == skill.name && it.installed }
            if (existing != null) {
                if (!overwrite) throw InstallException(InstallError.EXISTS)
                if (!isPhoneSkill(existing)) throw InstallException(InstallError.NOT_PHONE_SKILL)
            }
            val dir = File(root, skill.name)
            runCatching {
                dir.mkdirs()
                val target = File(dir, "SKILL.md")
                val temp = File(dir, "SKILL.md.tmp")
                temp.writeText(PhoneSkillFormat.render(skill))
                check(temp.renameTo(target) || run { target.delete(); temp.renameTo(target) })
            }.onFailure { throw InstallException(InstallError.WRITE_FAILED, it) }
            index.registerInstalledUserSkills(listOf(skill.name))
        }
        PhoneSkillLedger.update(context, skill.name) { PhoneSkillRecord() }
    }

    fun keepDraft(context: Context, draft: PhoneSkillDraft, overwrite: Boolean = false) {
        val parsed = PhoneSkillFormat.parse(draft.markdown)
        check(parsed is PhoneSkillFormat.Parsed.Ok)
        install(context, parsed.skill, overwrite)
        PhoneSkillDrafts.remove(context, draft.id)
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        SkillRuntime.createIndexService(context).setSkillEnabled(id, enabled)
        if (enabled) PhoneSkillLedger.update(context, id) { PhoneSkillLifecycle.reEnabled(it) }
    }

    fun delete(context: Context, id: String): Boolean {
        val deleted = SkillRuntime.createIndexService(context).deleteSkill(id)
        if (deleted) PhoneSkillLedger.update(context, id) { null }
        return deleted
    }
}
