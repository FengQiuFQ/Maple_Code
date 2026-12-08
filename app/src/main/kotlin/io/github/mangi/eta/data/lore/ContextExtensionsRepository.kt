package io.github.mangi.eta.data.lore

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * 世界书、正则规则与快捷消息的唯一存放处：应用私有目录下的一个 JSON 文件，原子写入。
 *
 * 界面通过 [state] 读、通过这里的方法改；运行时在每次 run 开始时用 [snapshotBlocking] 冻结一份。
 * Agent 运行与界面在同一进程，改动对下一次请求立即可见。
 */
object ContextExtensionsRepository {
    private const val DIRECTORY = "context_extensions"
    private const val FILE_NAME = "extensions.json"

    const val MAX_BOOKS = 200
    const val MAX_ENTRIES_PER_BOOK = 5000
    const val MAX_REGEX_RULES = 200
    const val MAX_QUICK_MESSAGES = 100
    const val MAX_ENTRY_CHARS = 50_000

    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()
    private val loadLock = Any()

    @Volatile private var atomicFile: AtomicFile? = null
    @Volatile private var loaded = false

    private val mutableState = MutableStateFlow(ContextExtensionsData())
    val state: StateFlow<ContextExtensionsData> = mutableState.asStateFlow()

    /** 读取失败的原因（文件损坏等）；界面据此显示错误态，原文件保留不覆盖。 */
    private val mutableLoadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = mutableLoadError.asStateFlow()

    fun init(context: Context) {
        if (atomicFile == null) {
            synchronized(loadLock) {
                if (atomicFile == null) {
                    atomicFile = AtomicFile(File(File(context.applicationContext.filesDir, DIRECTORY), FILE_NAME))
                }
            }
        }
        scope.launch { ensureLoaded() }
    }

    /** 运行时在 run 开始时调用：保证已从磁盘读入，再返回当前快照。 */
    fun snapshotBlocking(context: Context): ContextExtensionsData {
        init(context)
        ensureLoaded()
        return mutableState.value
    }

    fun snapshot(): ContextExtensionsData = mutableState.value

    /** 重新从磁盘读取（用于错误态的重试）。 */
    suspend fun reload() = withContext(Dispatchers.IO) {
        synchronized(loadLock) { loaded = false }
        ensureLoaded()
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(loadLock) {
            if (loaded) return
            val file = atomicFile ?: return
            val result = runCatching {
                if (!file.baseFile.exists()) {
                    ContextExtensionsData()
                } else {
                    json.decodeFromString(ContextExtensionsData.serializer(), file.readFully().toString(Charsets.UTF_8))
                }
            }
            result.onSuccess {
                mutableState.value = it
                mutableLoadError.value = null
                loaded = true
            }.onFailure {
                mutableLoadError.value = it.message ?: it.javaClass.simpleName
            }
        }
    }

    /**
     * 原子地改写全部数据：先写盘，写盘成功后才更新 [state]。
     * 读取失败（文件损坏）时拒绝写入，避免用空数据覆盖用户原有的世界书。
     */
    suspend fun update(transform: (ContextExtensionsData) -> ContextExtensionsData): Result<ContextExtensionsData> =
        withContext(Dispatchers.IO) {
            writeLock.withLock {
                runCatching {
                    ensureLoaded()
                    check(loaded) { mutableLoadError.value.orEmpty() }
                    val next = transform(mutableState.value)
                    persist(next)
                    mutableState.value = next
                    next
                }
            }
        }

    suspend fun replaceAll(data: ContextExtensionsData): Result<ContextExtensionsData> = withContext(Dispatchers.IO) {
        writeLock.withLock {
            runCatching {
                persist(data)
                synchronized(loadLock) {
                    mutableState.value = data
                    mutableLoadError.value = null
                    loaded = true
                }
                data
            }
        }
    }

    private fun persist(data: ContextExtensionsData) {
        val file = checkNotNull(atomicFile) { "ContextExtensionsRepository.init was not called" }
        file.baseFile.parentFile?.mkdirs()
        val bytes = json.encodeToString(ContextExtensionsData.serializer(), data).toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }

    fun newId(): String = UUID.randomUUID().toString()

    // ───────────── 世界书 ─────────────

    suspend fun upsertBook(book: LoreBook) = update { data ->
        val stamped = book.copy(updatedAt = System.currentTimeMillis())
        val exists = data.books.any { it.id == book.id }
        check(exists || data.books.size < MAX_BOOKS) { "max_books" }
        data.copy(books = if (exists) data.books.map { if (it.id == book.id) stamped else it } else data.books + stamped)
    }

    suspend fun addBooks(books: List<LoreBook>) = update { data ->
        check(data.books.size + books.size <= MAX_BOOKS) { "max_books" }
        val now = System.currentTimeMillis()
        data.copy(books = data.books + books.map { it.copy(updatedAt = now) })
    }

    suspend fun deleteBook(bookId: String) = update { data ->
        data.copy(books = data.books.filterNot { it.id == bookId })
    }

    suspend fun setBookEnabled(bookId: String, enabled: Boolean) = updateBook(bookId) { it.copy(enabled = enabled) }

    suspend fun upsertEntry(bookId: String, entry: LoreEntry) = updateBook(bookId) { book ->
        val exists = book.entries.any { it.id == entry.id }
        check(exists || book.entries.size < MAX_ENTRIES_PER_BOOK) { "max_entries" }
        book.copy(entries = if (exists) book.entries.map { if (it.id == entry.id) entry else it } else book.entries + entry)
    }

    suspend fun deleteEntry(bookId: String, entryId: String) = updateBook(bookId) { book ->
        book.copy(entries = book.entries.filterNot { it.id == entryId })
    }

    suspend fun setEntryEnabled(bookId: String, entryId: String, enabled: Boolean) = updateBook(bookId) { book ->
        book.copy(entries = book.entries.map { if (it.id == entryId) it.copy(enabled = enabled) else it })
    }

    private suspend fun updateBook(bookId: String, transform: (LoreBook) -> LoreBook) = update { data ->
        check(data.books.any { it.id == bookId }) { "missing_book" }
        val now = System.currentTimeMillis()
        data.copy(books = data.books.map { if (it.id == bookId) transform(it).copy(updatedAt = now) else it })
    }

    // ───────────── 正则规则 ─────────────

    suspend fun upsertRegexRule(rule: RegexRule) = update { data ->
        val exists = data.regexRules.any { it.id == rule.id }
        check(exists || data.regexRules.size < MAX_REGEX_RULES) { "max_rules" }
        data.copy(regexRules = if (exists) data.regexRules.map { if (it.id == rule.id) rule else it } else data.regexRules + rule)
    }

    suspend fun deleteRegexRule(ruleId: String) = update { data ->
        data.copy(regexRules = data.regexRules.filterNot { it.id == ruleId })
    }

    suspend fun setRegexRuleEnabled(ruleId: String, enabled: Boolean) = update { data ->
        data.copy(regexRules = data.regexRules.map { if (it.id == ruleId) it.copy(enabled = enabled) else it })
    }

    // ───────────── 快捷消息 ─────────────

    suspend fun upsertQuickMessage(message: QuickMessage) = update { data ->
        val exists = data.quickMessages.any { it.id == message.id }
        check(exists || data.quickMessages.size < MAX_QUICK_MESSAGES) { "max_quick_messages" }
        data.copy(
            quickMessages = if (exists) data.quickMessages.map { if (it.id == message.id) message else it }
            else data.quickMessages + message,
        )
    }

    suspend fun deleteQuickMessage(messageId: String) = update { data ->
        data.copy(quickMessages = data.quickMessages.filterNot { it.id == messageId })
    }

    suspend fun moveQuickMessage(messageId: String, offset: Int) = update { data ->
        val list = data.quickMessages.toMutableList()
        val from = list.indexOfFirst { it.id == messageId }
        if (from < 0) return@update data
        val to = (from + offset).coerceIn(0, list.lastIndex)
        if (to == from) return@update data
        list.add(to, list.removeAt(from))
        data.copy(quickMessages = list)
    }
}
