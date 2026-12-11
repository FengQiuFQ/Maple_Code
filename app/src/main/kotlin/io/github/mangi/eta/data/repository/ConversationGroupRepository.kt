package io.github.mangi.eta.data.repository

import android.content.Context
import android.util.AtomicFile
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class ConversationGroup(
    val id: String,
    val name: String,
    val createdAt: Long,
)

/** 分组、会话归属与侧栏当前筛选；[assignments] 是会话 ID → 分组 ID。 */
@Serializable
internal data class ConversationGroupsState(
    val groups: List<ConversationGroup> = emptyList(),
    val assignments: Map<String, String> = emptyMap(),
    val filter: String? = null,
) {
    fun group(id: String?): ConversationGroup? = id?.let { target -> groups.firstOrNull { it.id == target } }

    fun groupOf(conversationId: String): ConversationGroup? = group(assignments[conversationId])

    fun conversationCount(groupId: String): Int = assignments.values.count { it == groupId }
}

/** 数据备份里的分组：分组与归属，以及每个分组的组内 MEMORY.md 正文（分组 ID → 正文）。 */
@Serializable
internal data class ConversationGroupsBackup(
    val state: ConversationGroupsState = ConversationGroupsState(),
    val memories: Map<String, String> = emptyMap(),
)

/** 分组名称不能用的原因；界面据此显示本地文案。 */
internal enum class ConversationGroupNameProblem { Blank, TooLong, Duplicate }

/** 记忆页读写的来源：全局 MEMORY.md 或某个分组的 MEMORY.md。 */
internal interface AgentMemorySource {
    fun snapshot(): AgentMemorySnapshot
    fun replaceAll(content: String): AgentMemorySnapshot

    object Global : AgentMemorySource {
        override fun snapshot(): AgentMemorySnapshot = AgentMemoryRepository.snapshot()
        override fun replaceAll(content: String): AgentMemorySnapshot = AgentMemoryRepository.replaceAll(content)
    }
}

/**
 * 对话分组：分组列表与会话归属保存在应用私有目录的 JSON 文件里，每个分组另有一份组内 MEMORY.md
 * （conversation_groups/<分组 ID>/memory/MEMORY.md），由分组内所有对话共享。
 *
 * 运行时与界面在同一进程，读写都经过这里；状态立即更新，文件按顺序在后台线程写入。
 */
internal object ConversationGroupRepository {
    private const val FILE_NAME = "conversation_groups.json"
    private const val DIRECTORY_NAME = "conversation_groups"
    const val MAX_NAME_CHARS = 40
    private val ID_PATTERN = Regex("grp-[a-z0-9]{8,32}")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "maple-conversation-groups").apply { isDaemon = true }
    }
    private val memoryStores = HashMap<String, AgentMemoryStore>()

    @Volatile
    private var rootDir: File? = null

    @Volatile
    private var loaded = false

    private val mutableState = MutableStateFlow(ConversationGroupsState())
    val state: StateFlow<ConversationGroupsState> = mutableState

    /** Application.onCreate 调用；文件在后台读取，读完后 [state] 更新。 */
    fun init(context: Context) {
        if (rootDir != null) return
        rootDir = context.applicationContext.filesDir
        writer.execute { ensureLoaded() }
    }

    fun current(): ConversationGroupsState {
        ensureLoaded()
        return mutableState.value
    }

    fun groupOf(conversationId: String): ConversationGroup? = current().groupOf(conversationId)

    fun nameProblem(name: String, exceptId: String? = null): ConversationGroupNameProblem? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> ConversationGroupNameProblem.Blank
            trimmed.length > MAX_NAME_CHARS -> ConversationGroupNameProblem.TooLong
            current().groups.any { it.id != exceptId && it.name.equals(trimmed, ignoreCase = true) } ->
                ConversationGroupNameProblem.Duplicate
            else -> null
        }
    }

    /** 新建分组；名称不可用时返回 null（原因见 [nameProblem]）。 */
    fun create(name: String): ConversationGroup? = update { state ->
        if (nameProblem(name) != null) return@update state to null
        val group = ConversationGroup(
            id = "grp-" + UUID.randomUUID().toString().replace("-", "").take(16),
            name = name.trim(),
            createdAt = System.currentTimeMillis(),
        )
        state.copy(groups = state.groups + group) to group
    }

    fun rename(groupId: String, name: String): Boolean = update { state ->
        if (state.group(groupId) == null || nameProblem(name, exceptId = groupId) != null) return@update state to false
        state.copy(groups = state.groups.map { if (it.id == groupId) it.copy(name = name.trim()) else it }) to true
    }

    /** 删除分组：组内对话回到“未分组”，组内记忆文件一并删除；对话本身不受影响。 */
    fun delete(groupId: String): Boolean {
        val removed = update { state ->
            if (state.group(groupId) == null) return@update state to false
            state.copy(
                groups = state.groups.filterNot { it.id == groupId },
                assignments = state.assignments.filterValues { it != groupId },
                filter = state.filter?.takeIf { it != groupId },
            ) to true
        }
        if (removed && ID_PATTERN.matches(groupId)) {
            synchronized(lock) { memoryStores.remove(groupId) }
            val directory = groupDirectory(groupId)
            writer.execute {
                if (directory != null && directory.exists() && !directory.deleteRecursively()) {
                    AndroidAgentLogger.warnThrottled("conversation_group_memory_delete_failed") {
                        "Conversation group memory directory was not fully deleted"
                    }
                }
            }
        }
        return removed
    }

    /** 把会话移到分组；[groupId] 为 null 时移出分组。 */
    fun assign(conversationId: String, groupId: String?) {
        update { state ->
            val next = when {
                groupId == null -> state.assignments - conversationId
                state.group(groupId) == null -> return@update state to Unit
                else -> state.assignments + (conversationId to groupId)
            }
            state.copy(assignments = next) to Unit
        }
    }

    /** 分支对话沿用源对话的分组。 */
    fun copyAssignment(fromConversationId: String, toConversationId: String) {
        update { state ->
            val groupId = state.assignments[fromConversationId] ?: return@update state to Unit
            state.copy(assignments = state.assignments + (toConversationId to groupId)) to Unit
        }
    }

    /** 侧栏正在看某个分组时新建的对话，首条消息发出后归入该分组。 */
    fun assignNewConversation(conversationId: String) {
        update { state ->
            val groupId = state.filter?.takeIf { state.group(it) != null } ?: return@update state to Unit
            state.copy(assignments = state.assignments + (conversationId to groupId)) to Unit
        }
    }

    fun forgetConversation(conversationId: String) {
        update { state ->
            if (conversationId !in state.assignments) return@update state to Unit
            state.copy(assignments = state.assignments - conversationId) to Unit
        }
    }

    /** 侧栏筛选：null 表示显示全部对话。 */
    fun setFilter(groupId: String?) {
        update { state ->
            val next = groupId?.takeIf { state.group(it) != null }
            if (next == state.filter) return@update state to Unit
            state.copy(filter = next) to Unit
        }
    }

    /** 分组的组内记忆文件；同一分组始终复用同一个存储实例，写入互斥。 */
    fun memoryStore(groupId: String): AgentMemoryStore {
        require(ID_PATTERN.matches(groupId)) { "Invalid conversation group id" }
        val directory = checkNotNull(groupDirectory(groupId)) {
            "ConversationGroupRepository.init(context) must be called in Application.onCreate()"
        }
        return synchronized(lock) { memoryStores.getOrPut(groupId) { AgentMemoryStore(directory) } }
    }

    fun memorySource(groupId: String): AgentMemorySource = object : AgentMemorySource {
        override fun snapshot(): AgentMemorySnapshot = memoryStore(groupId).snapshot()
        override fun replaceAll(content: String): AgentMemorySnapshot = memoryStore(groupId).replaceAll(content)
    }

    /** 导出备份：当前分组状态与各分组的组内记忆正文。 */
    fun backupSnapshot(): ConversationGroupsBackup {
        val state = current()
        val memories = if (rootDir == null) emptyMap() else state.groups.associate { group ->
            group.id to memoryStore(group.id).snapshot().content
        }
        return ConversationGroupsBackup(state = state.copy(filter = null), memories = memories)
    }

    /**
     * 从备份恢复：先写入各分组的组内记忆（失败时抛出，状态不变），再整体替换分组与归属，
     * 最后删除备份里没有的分组目录。在 IO 线程调用。
     */
    fun restore(backup: ConversationGroupsBackup) {
        ensureLoaded()
        val next = backup.state.sanitized()
        val removed = synchronized(lock) {
            next.groups.forEach { group -> memoryStore(group.id).replaceAll(backup.memories[group.id].orEmpty()) }
            val keep = next.groups.mapTo(HashSet()) { it.id }
            val dropped = mutableState.value.groups.map { it.id }.filterNot { it in keep }
            dropped.forEach { memoryStores.remove(it) }
            mutableState.value = next
            persist(next)
            dropped
        }
        removed.forEach { id -> groupDirectory(id)?.takeIf { it.exists() }?.deleteRecursively() }
    }

    private fun groupDirectory(groupId: String): File? =
        rootDir?.let { File(File(it, DIRECTORY_NAME), groupId) }

    private fun <T> update(transform: (ConversationGroupsState) -> Pair<ConversationGroupsState, T>): T {
        ensureLoaded()
        return synchronized(lock) {
            val current = mutableState.value
            val (updated, value) = transform(current)
            if (updated != current) {
                mutableState.value = updated
                persist(updated)
            }
            value
        }
    }

    private fun persist(state: ConversationGroupsState) {
        val file = rootDir?.let { File(it, FILE_NAME) } ?: return
        val encoded = json.encodeToString(ConversationGroupsState.serializer(), state)
        writer.execute {
            val atomic = AtomicFile(file)
            val output = try {
                atomic.startWrite()
            } catch (failure: Exception) {
                AndroidAgentLogger.warnThrottled("conversation_groups_write_failed") {
                    "Conversation groups write failed: type=${failure.safeLogType()}"
                }
                return@execute
            }
            try {
                output.write(encoded.toByteArray(Charsets.UTF_8))
                atomic.finishWrite(output)
            } catch (failure: Exception) {
                atomic.failWrite(output)
                AndroidAgentLogger.warnThrottled("conversation_groups_write_failed") {
                    "Conversation groups write failed: type=${failure.safeLogType()}"
                }
            }
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val file = rootDir?.let { File(it, FILE_NAME) } ?: return
            val restored = runCatching {
                if (!file.exists() && !File(file.path + ".bak").exists()) {
                    ConversationGroupsState()
                } else {
                    val text = AtomicFile(file).openRead().use { it.readBytes() }.toString(Charsets.UTF_8)
                    json.decodeFromString(ConversationGroupsState.serializer(), text).sanitized()
                }
            }.getOrElse { failure ->
                AndroidAgentLogger.warnThrottled("conversation_groups_read_failed") {
                    "Conversation groups read failed: type=${failure.safeLogType()}"
                }
                ConversationGroupsState()
            }
            mutableState.value = restored
            loaded = true
        }
    }

    /** 丢弃格式不对的分组 ID 和指向不存在分组的归属，避免组内记忆路径越界。 */
    private fun ConversationGroupsState.sanitized(): ConversationGroupsState {
        val validGroups = groups.filter { ID_PATTERN.matches(it.id) && it.name.isNotBlank() }.distinctBy { it.id }
        val ids = validGroups.mapTo(HashSet()) { it.id }
        return ConversationGroupsState(
            groups = validGroups,
            assignments = assignments.filterValues { it in ids },
            filter = filter?.takeIf { it in ids },
        )
    }
}
