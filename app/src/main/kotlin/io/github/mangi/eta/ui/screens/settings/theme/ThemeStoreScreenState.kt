package io.github.mangi.eta.ui.screens.settings.theme

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.mangi.eta.data.theme.InstalledTheme
import io.github.mangi.eta.data.theme.StoreTheme
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.components.PageDataKey
import io.github.mangi.eta.ui.theme.ThemeBitmaps
import io.github.mangi.eta.ui.theme.ThemeFonts
import io.github.mangi.eta.ui.theme.ThemeLuminance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 商店页的界面状态：哪个面板打开、导入与删除的进行状态和失败原因。
 * 目录、下载、已安装、正在使用的主题都直接读 [ThemeStoreService] 的状态流，这里不复制；
 * 动作只转发给服务，结果（成功或失败）原样记录下来供界面展示。
 */
@Stable
internal class ThemeStoreScreenState(
    val service: ThemeStoreService,
    private val scope: CoroutineScope,
) {
    // 详情面板：show 与内容分开，收起动画期间内容不消失。
    var detailVisible by mutableStateOf(false)
        private set
    var detailTarget by mutableStateOf<ThemeDetailTarget?>(null)
        private set

    var applyVisible by mutableStateOf(false)
        private set
    var applyThemeId by mutableStateOf<String?>(null)
        private set

    var sourcesVisible by mutableStateOf(false)
    var addSourceVisible by mutableStateOf(false)

    var importing by mutableStateOf(false)
        private set
    var importError by mutableStateOf<Throwable?>(null)
        private set

    var deleteTarget by mutableStateOf<InstalledTheme?>(null)
        private set
    var deleting by mutableStateOf(false)
        private set
    var deleteError by mutableStateOf<Throwable?>(null)
        private set

    fun refresh() = service.refreshCatalog()

    fun openDetail(target: ThemeDetailTarget) {
        detailTarget = target
        detailVisible = true
    }

    fun closeDetail() {
        detailVisible = false
    }

    fun onDetailDismissed() {
        if (!detailVisible) detailTarget = null
    }

    /** 从详情进入应用面板：先收起详情，两层面板不叠在一起。 */
    fun openApply(theme: InstalledTheme) {
        detailVisible = false
        applyThemeId = theme.id
        applyVisible = true
    }

    fun closeApply() {
        applyVisible = false
    }

    fun onApplyDismissed() {
        if (!applyVisible) applyThemeId = null
    }

    fun openAddSource() {
        sourcesVisible = false
        addSourceVisible = true
    }

    fun download(theme: StoreTheme) = service.download(theme)

    fun cancelDownload(theme: StoreTheme) = service.cancelDownload(theme.key)

    fun retryDownload(theme: StoreTheme) {
        service.dismissDownloadFailure(theme.key)
        service.download(theme)
    }

    fun dismissImportError() {
        importError = null
    }

    /** 导入本地主题包；成功后回调已安装的主题，失败原因记在 [importError]。 */
    fun import(uri: Uri, onImported: (InstalledTheme) -> Unit, onFailed: () -> Unit) {
        if (importing) return
        importing = true
        importError = null
        scope.launch {
            try {
                onImported(service.importPackage(uri))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                importError = failure
                onFailed()
            } finally {
                importing = false
            }
        }
    }

    fun requestDelete(theme: InstalledTheme) {
        deleteError = null
        deleteTarget = theme
    }

    fun cancelDelete() {
        if (!deleting) deleteTarget = null
    }

    fun confirmDelete(onDeleted: () -> Unit, onFailed: () -> Unit) {
        val target = deleteTarget ?: return
        if (deleting) return
        deleting = true
        deleteError = null
        scope.launch {
            try {
                service.deleteInstalled(target.id)
                ThemeBitmaps.evict(target.directory)
                ThemeLuminance.evict(target.directory)
                ThemeFonts.evict(target.directory)
                deleteTarget = null
                // 删掉的正是详情里的主题时一并收起详情。
                if ((detailTarget as? ThemeDetailTarget.Installed)?.theme?.id == target.id) closeDetail()
                onDeleted()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                deleteError = failure
                onFailed()
            } finally {
                deleting = false
            }
        }
    }
}

@Composable
internal fun rememberThemeStoreScreenState(service: ThemeStoreService): ThemeStoreScreenState {
    val scope = rememberCoroutineScope()
    return remember(service, scope) { ThemeStoreScreenState(service, scope) }
}

/** 搜索与分行只整理服务给出的目录，结果携带输入以隔离换来源后的迟到结果。 */
internal class ThemeStoreLists(
    private val themes: List<StoreTheme>,
    private val installed: List<InstalledTheme>,
    private val query: String,
    private val filter: ThemeStoreFilter,
    private val columns: Int,
) {
    val filteredThemes = filterStoreThemes(themes, query, filter)
    val rows = filteredThemes.chunked(columns)
    val filteredInstalled = filterInstalledThemes(installed, query)

    fun matches(
        themes: List<StoreTheme>,
        installed: List<InstalledTheme>,
        query: String,
        filter: ThemeStoreFilter,
        columns: Int,
    ): Boolean = this.themes === themes && this.installed === installed &&
        this.query == query && this.filter == filter && this.columns == columns
}

@Volatile private var cachedThemeStoreLists: ThemeStoreLists? = null

@Composable
internal fun rememberThemeStoreLists(
    themes: List<StoreTheme>,
    installed: List<InstalledTheme>,
    query: String,
    filter: ThemeStoreFilter,
    columns: Int,
): State<ThemeStoreLists?> = produceState(
    initialValue = cachedThemeStoreLists?.takeIf { it.matches(themes, installed, query, filter, columns) },
    PageDataKey(themes),
    PageDataKey(installed),
    query,
    filter,
    columns,
) {
    value = withContext(Dispatchers.Default) {
        cachedThemeStoreLists?.takeIf { it.matches(themes, installed, query, filter, columns) }
            ?: ThemeStoreLists(themes, installed, query, filter, columns)
    }.also { cachedThemeStoreLists = it }
}
