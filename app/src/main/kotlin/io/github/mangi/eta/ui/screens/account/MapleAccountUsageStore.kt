package io.github.mangi.eta.ui.screens.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleUsageLog
import io.github.mangi.eta.data.account.MapleUsageType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 用量明细首屏的读取结果；之后的分页加载有自己的进行中与失败状态，不影响已显示的记录。 */
internal sealed interface MapleUsageLoad {
    data object Loading : MapleUsageLoad

    data class Failed(val message: String) : MapleUsageLoad

    data object Loaded : MapleUsageLoad
}

/**
 * 用量明细的分页状态。
 *
 * - 首屏、刷新与加载下一页共用一个任务，同一时间只有一个请求在途；刷新会取代进行中的翻页。
 * - 记录按 id 去重：翻页期间服务端插入新记录导致的整页偏移不会产生重复行。
 * - 刷新失败时保留已加载的记录，失败原因单独显示。
 * - 类型筛选在本机已加载的记录上进行（服务端分页接口不带类型参数），
 *   筛选时不自动翻页，由用户决定是否继续加载更早的记录。
 */
@Stable
internal class MapleAccountUsageStore(private val scope: CoroutineScope) {
    private val events = MutableSharedFlow<MapleFeedback>(extraBufferCapacity = FEEDBACK_BUFFER)
    val feedback: SharedFlow<MapleFeedback> = events.asSharedFlow()

    var load by mutableStateOf<MapleUsageLoad>(MapleUsageLoad.Loading)
        private set
    var items by mutableStateOf<List<MapleUsageLog>>(emptyList())
        private set
    var total by mutableIntStateOf(0)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var reloading by mutableStateOf(false)
        private set
    var reloadError by mutableStateOf<String?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreError by mutableStateOf<String?>(null)
        private set
    var filter by mutableStateOf<MapleUsageType?>(null)
        private set

    val visibleItems: List<MapleUsageLog> by derivedStateOf {
        val type = filter
        if (type == null) items else items.filter { it.type == type }
    }

    /** 列表滚到底部时是否自动加载下一页：无筛选、还有更多、当前没有请求且上一页没失败。 */
    val canAutoLoad: Boolean
        get() = filter == null && load == MapleUsageLoad.Loaded && hasMore &&
            !loadingMore && !reloading && loadMoreError == null

    private var nextPage = FIRST_PAGE
    private var job: Job? = null
    private var started = false

    /** 进入页面时读取第一页；旋转或回到页面不会重复读取。 */
    fun start() {
        if (started) return
        started = true
        reload(fromUser = false)
    }

    /** 从第一页重新读取；[fromUser] 为真时失败给出拒绝触感。 */
    fun reload(fromUser: Boolean = true) {
        if (reloading) return
        job?.cancel()
        loadingMore = false
        reloading = true
        reloadError = null
        if (items.isEmpty()) load = MapleUsageLoad.Loading
        job = scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) {
                    MapleAccountRepository.usageLogs(page = FIRST_PAGE, pageSize = PAGE_SIZE)
                }) {
                    is MapleResult.Success -> {
                        val page = result.value
                        items = withContext(Dispatchers.Default) { page.items.distinctBy { it.id } }
                        total = page.total
                        hasMore = page.hasMore && page.items.isNotEmpty()
                        nextPage = page.page + 1
                        loadMoreError = null
                        load = MapleUsageLoad.Loaded
                    }
                    is MapleResult.Failure -> {
                        if (items.isEmpty()) {
                            load = MapleUsageLoad.Failed(result.message)
                        } else {
                            reloadError = result.message
                        }
                        if (fromUser) emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                reloading = false
            }
        }
    }

    /** 加载下一页；[fromUser] 为真表示用户点了重试或“加载更多”。 */
    fun loadMore(fromUser: Boolean = false) {
        if (load != MapleUsageLoad.Loaded || !hasMore || loadingMore || reloading) return
        loadingMore = true
        loadMoreError = null
        val page = nextPage
        job = scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) {
                    MapleAccountRepository.usageLogs(page = page, pageSize = PAGE_SIZE)
                }) {
                    is MapleResult.Success -> {
                        val value = result.value
                        val previous = items
                        items = withContext(Dispatchers.Default) {
                            val known = previous.mapTo(HashSet()) { it.id }
                            previous + value.items.filter { known.add(it.id) }
                        }
                        total = value.total
                        hasMore = value.hasMore && value.items.isNotEmpty()
                        nextPage = value.page + 1
                    }
                    is MapleResult.Failure -> {
                        loadMoreError = result.message
                        if (fromUser) emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                loadingMore = false
            }
        }
    }

    fun selectFilter(type: MapleUsageType?) {
        filter = type
    }

    private fun emit(event: MapleFeedback) {
        events.tryEmit(event)
    }

    private companion object {
        const val FEEDBACK_BUFFER = 4
        const val FIRST_PAGE = 1
        const val PAGE_SIZE = 20
    }
}

@Composable
internal fun rememberMapleAccountUsageStore(): MapleAccountUsageStore {
    val scope = rememberCoroutineScope()
    return remember(scope) { MapleAccountUsageStore(scope) }
}
