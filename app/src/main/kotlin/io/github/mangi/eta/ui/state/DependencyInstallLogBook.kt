package io.github.mangi.eta.ui.state

import androidx.compose.runtime.Immutable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 某个目标日志的当前内容；[loadError] 非空表示日志文件读不出来，界面展示原因并允许重试。 */
@Immutable
internal data class DependencyLogSnapshot(
    val lines: List<DependencyLogLine>,
    val loadError: String? = null,
)

/**
 * 安装日志：每个目标一份，内存里只保留最近 [maxLines] 行，同时追加写入 [directory] 下的 `<目标>.log`。
 *
 * - 安装输出逐行到达（apt 一次能有几千行），[append] 只做内存追加；界面快照与文件写入由 [publish]
 *   批量完成，Store 在安装期间定时调用，避免每行一次 I/O 与一次重组。
 * - 文件超过 [maxFileBytes] 时用内存中的最近内容重写，日志不会无限增长。
 * - 进程重启后首次访问某个目标时从文件恢复，离开页面或重启 App 都还能看到上一次的过程。
 */
internal class DependencyInstallLogBook(
    private val directory: File,
    private val maxLines: Int = MAX_LINES,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry {
        val lines = ArrayDeque<DependencyLogLine>()
        val pendingWrites = mutableListOf<DependencyLogLine>()
        val snapshot = MutableStateFlow<DependencyLogSnapshot?>(null)
        val observable = snapshot.asStateFlow()
        var loaded = false
        var dirty = false
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private var sequence = 0L
    private val _available = MutableStateFlow<Set<String>>(emptySet())

    /** 有日志（内存或文件）的目标标识；界面据此决定是否显示“日志”入口。 */
    val available: StateFlow<Set<String>> = _available.asStateFlow()

    /** 恢复文件中的日志入口；构造不访问磁盘，由 Store 在 IO 线程调用。 */
    fun restoreAvailable() {
        val persisted = scanExisting()
        synchronized(this) {
            // 扫描期间可能已有安装输出，不能用旧文件列表覆盖刚加入的内存日志。
            _available.value = _available.value + persisted
        }
    }

    @Synchronized
    fun append(id: String, text: String) {
        val entry = loadedEntry(id)
        // 失败原因会附带命令输出的最后几行；按行入账，文件里每行都有时间戳，从文件恢复时不丢续行。
        text.lines().forEach { part ->
            val line = DependencyLogLine(++sequence, clock(), part)
            entry.lines.addLast(line)
            entry.pendingWrites += line
        }
        while (entry.lines.size > maxLines) entry.lines.removeFirst()
        entry.dirty = true
        if (id !in _available.value) _available.value = _available.value + id
    }

    @Synchronized
    fun hasLines(id: String): Boolean = loadedEntry(id).lines.isNotEmpty()

    /** 读取或订阅某个目标的日志；首次访问会读文件，调用方放在 IO 线程。 */
    @Synchronized
    fun snapshot(id: String): StateFlow<DependencyLogSnapshot?> {
        val entry = loadedEntry(id)
        if (entry.snapshot.value == null) entry.snapshot.value = DependencyLogSnapshot(entry.lines.toList())
        return entry.observable
    }

    /** 不触发读文件，只拿到可订阅的流；内容未加载时值为 null。 */
    fun observe(id: String): StateFlow<DependencyLogSnapshot?> = entries.computeIfAbsent(id) { Entry() }.observable

    /** 把积攒的行推给界面并追加到文件。 */
    @Synchronized
    fun publish() {
        entries.forEach { (id, entry) ->
            if (!entry.dirty) return@forEach
            entry.dirty = false
            entry.snapshot.value = DependencyLogSnapshot(entry.lines.toList())
            writePending(id, entry)
        }
    }

    /** 重新读取文件（日志页“重试”）；已订阅的流保持不变，只替换内容。 */
    @Synchronized
    fun reload(id: String) {
        val entry = entries.computeIfAbsent(id) { Entry() }
        writePending(id, entry)
        entry.loaded = false
        entry.lines.clear()
        entry.snapshot.value = null
        snapshot(id)
    }

    @Synchronized
    fun text(id: String): String = loadedEntry(id).lines.joinToString("\n") { it.text }

    private fun loadedEntry(id: String): Entry {
        val entry = entries.computeIfAbsent(id) { Entry() }
        if (entry.loaded) return entry
        entry.loaded = true
        val file = logFile(id)
        if (!file.isFile) return entry
        runCatching {
            val restored = file.readLines().takeLast(maxLines).mapNotNull { raw ->
                val separator = raw.indexOf('\t')
                val time = if (separator > 0) raw.substring(0, separator).toLongOrNull() else null
                if (time == null) null else DependencyLogLine(++sequence, time, raw.substring(separator + 1))
            }
            entry.lines.addAll(0, restored)
            while (entry.lines.size > maxLines) entry.lines.removeFirst()
        }.onFailure { failure ->
            entry.snapshot.value = DependencyLogSnapshot(
                lines = entry.lines.toList(),
                loadError = listOfNotNull(failure.javaClass.simpleName, failure.message).joinToString(": "),
            )
        }
        return entry
    }

    private fun writePending(id: String, entry: Entry) {
        if (entry.pendingWrites.isEmpty()) return
        val file = logFile(id)
        runCatching {
            directory.mkdirs()
            file.appendText(entry.pendingWrites.joinToString("") { "${it.timeMillis}\t${it.text}\n" })
            if (file.length() > maxFileBytes) {
                file.writeText(entry.lines.joinToString("") { "${it.timeMillis}\t${it.text}\n" })
            }
        }.onSuccess {
            entry.pendingWrites.clear()
        }.onFailure {
            // 写文件失败（空间满）时内存日志仍完整可看；积压只留最近部分，下次 publish 再试。
            while (entry.pendingWrites.size > maxLines) entry.pendingWrites.removeAt(0)
        }
    }

    private fun scanExisting(): Set<String> =
        directory.listFiles { file -> file.isFile && file.name.endsWith(LOG_SUFFIX) && file.length() > 0L }
            ?.map { it.name.removeSuffix(LOG_SUFFIX) }
            ?.toSet()
            .orEmpty()

    private fun logFile(id: String): File = File(directory, id + LOG_SUFFIX)

    companion object {
        const val MAX_LINES = 3_000
        const val MAX_FILE_BYTES = 768L * 1024L
        private const val LOG_SUFFIX = ".log"
    }
}
