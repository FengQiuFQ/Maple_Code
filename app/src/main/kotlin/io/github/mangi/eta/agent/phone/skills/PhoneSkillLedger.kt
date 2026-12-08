package io.github.mangi.eta.agent.phone.skills

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 手机技能的阶段：新技能先试用，成功一次转正；最近 5 次可评估使用里失败 3 次自动停用。 */
internal enum class PhoneSkillStage(val wire: String) {
    TRIAL("trial"), REGULAR("regular"), AUTO_DISABLED("auto_disabled");

    companion object {
        fun fromWire(value: String?): PhoneSkillStage = entries.firstOrNull { it.wire == value } ?: TRIAL
    }
}

internal data class PhoneSkillRecord(
    val stage: PhoneSkillStage = PhoneSkillStage.TRIAL,
    /** 最近的可评估结果，true 为成功，最多 5 个，新的在后。 */
    val recent: List<Boolean> = emptyList(),
    val successCount: Int = 0,
    val failureCount: Int = 0,
)

/** 一次使用的结果。用户停止、拒绝确认或接手操作的轮次不可评估，不计入。 */
internal enum class PhoneSkillUse { SUCCESS, FAILURE, NOT_EVALUABLE }

internal object PhoneSkillLifecycle {
    const val WINDOW = 5
    const val FAILURE_LIMIT = 3

    fun record(current: PhoneSkillRecord, use: PhoneSkillUse): PhoneSkillRecord {
        if (use == PhoneSkillUse.NOT_EVALUABLE) return current
        val success = use == PhoneSkillUse.SUCCESS
        val recent = (current.recent + success).takeLast(WINDOW)
        val stage = when {
            recent.count { !it } >= FAILURE_LIMIT -> PhoneSkillStage.AUTO_DISABLED
            success && current.stage == PhoneSkillStage.TRIAL -> PhoneSkillStage.REGULAR
            else -> current.stage
        }
        return current.copy(
            stage = stage,
            recent = recent,
            successCount = current.successCount + if (success) 1 else 0,
            failureCount = current.failureCount + if (success) 0 else 1,
        )
    }

    /** 用户手动重新启用：清空失败窗口，回到试用。 */
    fun reEnabled(current: PhoneSkillRecord): PhoneSkillRecord =
        current.copy(stage = PhoneSkillStage.TRIAL, recent = emptyList())
}

/** 技能阶段的持久化；技能本体仍在技能系统里，这里只是旁边的一份记录。 */
internal object PhoneSkillLedger {
    private val mutable = MutableStateFlow<Map<String, PhoneSkillRecord>>(emptyMap())
    val records: StateFlow<Map<String, PhoneSkillRecord>> = mutable.asStateFlow()

    @Volatile
    private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        val target = File(File(context.filesDir, "phone_skills").apply { mkdirs() }, "ledger.json")
        file = target
        mutable.value = runCatching { decode(target.readText()) }.getOrDefault(emptyMap())
    }

    fun get(context: Context, id: String): PhoneSkillRecord {
        init(context)
        return mutable.value[id] ?: PhoneSkillRecord()
    }

    @Synchronized
    fun update(context: Context, id: String, transform: (PhoneSkillRecord) -> PhoneSkillRecord?): PhoneSkillRecord? {
        init(context)
        val next = mutable.value.toMutableMap()
        val updated = transform(next[id] ?: PhoneSkillRecord())
        if (updated == null) next.remove(id) else next[id] = updated
        mutable.value = next
        runCatching { file?.writeText(encode(next)) }
        return updated
    }

    fun encode(records: Map<String, PhoneSkillRecord>): String = JSONObject().also { root ->
        records.forEach { (id, record) ->
            root.put(
                id,
                JSONObject()
                    .put("stage", record.stage.wire)
                    .put("recent", JSONArray(record.recent))
                    .put("ok", record.successCount)
                    .put("fail", record.failureCount),
            )
        }
    }.toString()

    fun decode(text: String): Map<String, PhoneSkillRecord> {
        val root = JSONObject(text)
        return root.keys().asSequence().associateWith { id ->
            val item = root.getJSONObject(id)
            val recent = item.optJSONArray("recent")
            PhoneSkillRecord(
                stage = PhoneSkillStage.fromWire(item.optString("stage")),
                recent = (0 until (recent?.length() ?: 0)).map { recent!!.optBoolean(it) },
                successCount = item.optInt("ok"),
                failureCount = item.optInt("fail"),
            )
        }
    }
}

/** 一份等待用户处理的技能草稿。 */
internal data class PhoneSkillDraft(
    val id: String,
    val createdAtEpochMs: Long,
    val conversationId: String?,
    val markdown: String,
    val title: String,
    val name: String,
)

/** 草稿列表：最多 20 份，超过 30 天自动删除。 */
internal object PhoneSkillDrafts {
    const val MAX_DRAFTS = 20
    const val EXPIRY_MS = 30L * 24 * 60 * 60 * 1000

    private val mutable = MutableStateFlow<List<PhoneSkillDraft>>(emptyList())
    val drafts: StateFlow<List<PhoneSkillDraft>> = mutable.asStateFlow()

    @Volatile
    private var file: File? = null

    @Synchronized
    fun init(context: Context) {
        if (file == null) {
            file = File(File(context.filesDir, "phone_skills").apply { mkdirs() }, "drafts.json")
            mutable.value = runCatching { decode(file!!.readText()) }.getOrDefault(emptyList())
        }
        prune(System.currentTimeMillis())
    }

    @Synchronized
    fun add(context: Context, draft: PhoneSkillDraft) {
        init(context)
        save(keepNewest(listOf(draft) + mutable.value, System.currentTimeMillis()))
    }

    @Synchronized
    fun replace(context: Context, id: String, markdown: String, title: String, name: String) {
        init(context)
        save(mutable.value.map { if (it.id == id) it.copy(markdown = markdown, title = title, name = name) else it })
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        init(context)
        save(mutable.value.filterNot { it.id == id })
    }

    fun forConversation(conversationId: String): List<PhoneSkillDraft> =
        mutable.value.filter { it.conversationId == conversationId }

    @Synchronized
    private fun prune(now: Long) {
        val kept = keepNewest(mutable.value, now)
        if (kept.size != mutable.value.size) save(kept)
    }

    /** 去掉过期草稿后，按创建时间保留最新的 20 份。 */
    fun keepNewest(drafts: List<PhoneSkillDraft>, now: Long): List<PhoneSkillDraft> =
        drafts.filter { now - it.createdAtEpochMs < EXPIRY_MS }
            .sortedByDescending { it.createdAtEpochMs }
            .take(MAX_DRAFTS)

    private fun save(list: List<PhoneSkillDraft>) {
        mutable.value = list
        runCatching { file?.writeText(encode(list)) }
    }

    private fun encode(list: List<PhoneSkillDraft>): String = JSONArray().also { array ->
        list.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("created", it.createdAtEpochMs)
                    .put("conversation", it.conversationId ?: JSONObject.NULL)
                    .put("markdown", it.markdown)
                    .put("title", it.title)
                    .put("name", it.name),
            )
        }
    }.toString()

    private fun decode(text: String): List<PhoneSkillDraft> {
        val array = JSONArray(text)
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            PhoneSkillDraft(
                id = item.getString("id"),
                createdAtEpochMs = item.getLong("created"),
                conversationId = item.optString("conversation").takeIf { !item.isNull("conversation") && it.isNotBlank() },
                markdown = item.getString("markdown"),
                title = item.optString("title"),
                name = item.optString("name"),
            )
        }
    }
}
