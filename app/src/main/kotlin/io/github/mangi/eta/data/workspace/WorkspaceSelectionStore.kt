package io.github.mangi.eta.data.workspace

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import io.github.mangi.eta.agent.terminal.files.BlockedPaths
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

data class WorkspaceFolder(val path: String, val displayName: String)

data class WorkspaceSelection(
    val current: WorkspaceFolder,
    /** 正在使用 App 私有工作区（终端的默认目录）。 */
    val isDefault: Boolean,
    /** 最近用过的自选文件夹，不含当前这个，最新的在前。 */
    val recent: List<WorkspaceFolder>,
    /** 自选文件夹当前无法访问（被移走、权限被收回）时的原因；此时运行回落到私有工作区。 */
    val unavailable: WorkspaceProblem? = null,
)

/** 选择或使用自选工作区时可能遇到的问题，界面按类型给出对应文案与动作。 */
enum class WorkspaceProblem {
    /** 不是本机存储里的普通文件夹（例如云盘、下载项虚拟目录），拿不到真实路径。 */
    NOT_LOCAL_FOLDER,
    /** 在共享存储里，但还没有授予“所有文件访问权限”。 */
    NEEDS_ALL_FILES_ACCESS,
    /** 文件夹不存在或无法读写。 */
    NOT_ACCESSIBLE,
    /** 命中“AI 禁止访问的路径”。 */
    BLOCKED,
}

class WorkspaceSelectionException(val problem: WorkspaceProblem, val path: String?) : Exception(problem.name)

/**
 * 当前工作区：文件与终端工具在 Android 环境下的默认目录。
 *
 * - 默认是 App 私有工作区；用户可改选本机任意文件夹，选择记录保存在本地并保留最近几个。
 * - 运行开始时读取一次 [activeCustomPath]，同一次运行内不随切换移动；切换从下一次运行生效。
 * - 私有工作区始终是终端 HOME、自定义子代理目录与 Linux `/workspace` 的宿主目录，不随选择改变。
 * - Agent 运行服务与界面同属主进程，直接共享这里的状态。
 */
object WorkspaceSelectionStore {
    private const val PREFS_NAME = "maple_workspace"
    private const val KEY_CURRENT = "current_path"
    private const val KEY_RECENT = "recent_paths"
    private const val MAX_RECENT = 6
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    private val mutableState = MutableStateFlow(
        WorkspaceSelection(current = WorkspaceFolder("", ""), isDefault = true, recent = emptyList()),
    )
    val state: StateFlow<WorkspaceSelection> = mutableState.asStateFlow()

    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var defaultPath: String = ""

    fun init(context: Context) {
        val app = context.applicationContext
        defaultPath = TerminalPrivateStorage.workspace(app.filesDir).absolutePath
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        publish()
    }

    /** 重新检查自选文件夹是否可用（例如从系统设置授予权限后回到应用）。 */
    @Synchronized
    fun refresh() = publish()

    /**
     * 本次运行应使用的自选工作区；未选择、无法访问或命中禁止访问规则时返回 null，
     * 调用方回落到私有工作区。
     */
    fun activeCustomPath(): String? {
        val path = prefs?.getString(KEY_CURRENT, null)?.takeIf { it.isNotBlank() } ?: return null
        return path.takeIf { problemFor(it) == null }
    }

    /** 把 SAF 选择器返回的目录 Uri 换成真实路径；只接受本机存储里的文件夹。 */
    fun pathFromTreeUri(uri: Uri): String {
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) {
            throw WorkspaceSelectionException(WorkspaceProblem.NOT_LOCAL_FOLDER, null)
        }
        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: throw WorkspaceSelectionException(WorkspaceProblem.NOT_LOCAL_FOLDER, null)
        val volume = documentId.substringBefore(':')
        val relative = documentId.substringAfter(':', "").trim('/')
        val root = when {
            volume.equals("primary", ignoreCase = true) -> Environment.getExternalStorageDirectory().absolutePath
            volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> "/storage/$volume"
            else -> throw WorkspaceSelectionException(WorkspaceProblem.NOT_LOCAL_FOLDER, null)
        }
        return if (relative.isEmpty()) root else "$root/$relative"
    }

    /** 选用一个文件夹；有问题时抛出 [WorkspaceSelectionException]，不改动当前选择。 */
    @Synchronized
    fun select(rawPath: String) {
        val path = BlockedPaths.normalize(rawPath)
            ?: throw WorkspaceSelectionException(WorkspaceProblem.NOT_ACCESSIBLE, rawPath)
        if (path == defaultPath) {
            useDefault()
            return
        }
        problemFor(path)?.let { throw WorkspaceSelectionException(it, path) }
        val store = prefs ?: return
        val previous = store.getString(KEY_CURRENT, null)?.takeIf { it.isNotBlank() }
        val recent = buildList {
            previous?.takeIf { it != path }?.let(::add)
            addAll(readRecent(store).filter { it != path && it != previous })
        }.take(MAX_RECENT)
        store.edit().putString(KEY_CURRENT, path).putString(KEY_RECENT, encode(recent)).apply()
        publish()
    }

    /** 回到 App 私有工作区；之前的自选文件夹留在最近列表里。 */
    @Synchronized
    fun useDefault() {
        val store = prefs ?: return
        val previous = store.getString(KEY_CURRENT, null)?.takeIf { it.isNotBlank() }
        val recent = buildList {
            previous?.let(::add)
            addAll(readRecent(store).filter { it != previous })
        }.take(MAX_RECENT)
        store.edit().remove(KEY_CURRENT).putString(KEY_RECENT, encode(recent)).apply()
        publish()
    }

    @Synchronized
    fun forget(path: String) {
        val store = prefs ?: return
        store.edit().putString(KEY_RECENT, encode(readRecent(store).filter { it != path })).apply()
        publish()
    }

    fun problemFor(path: String): WorkspaceProblem? {
        if (BlockedPaths.policy().match(path) != null) return WorkspaceProblem.BLOCKED
        if (BlockedPaths.isSharedStorage(path) && !Environment.isExternalStorageManager()) {
            return WorkspaceProblem.NEEDS_ALL_FILES_ACCESS
        }
        val directory = File(path)
        if (!directory.isDirectory || !directory.canRead() || !directory.canWrite()) return WorkspaceProblem.NOT_ACCESSIBLE
        return null
    }

    @Synchronized
    private fun publish() {
        val store = prefs ?: return
        val currentPath = store.getString(KEY_CURRENT, null)?.takeIf { it.isNotBlank() }
        val recent = readRecent(store).filter { it != currentPath }.map(::folderOf)
        mutableState.value = if (currentPath == null) {
            WorkspaceSelection(current = folderOf(defaultPath), isDefault = true, recent = recent)
        } else {
            WorkspaceSelection(
                current = folderOf(currentPath),
                isDefault = false,
                recent = recent,
                unavailable = problemFor(currentPath),
            )
        }
    }

    private fun folderOf(path: String): WorkspaceFolder =
        WorkspaceFolder(path = path, displayName = path.trimEnd('/').substringAfterLast('/').ifBlank { path })

    private fun readRecent(store: SharedPreferences): List<String> {
        val raw = store.getString(KEY_RECENT, null) ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index -> array.optString(index).takeIf { it.isNotBlank() } }
            .distinct()
            .take(MAX_RECENT)
    }

    private fun encode(paths: List<String>): String = JSONArray().also { array -> paths.forEach { array.put(it) } }.toString()
}
