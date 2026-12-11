package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleQuotaFormat
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleUsageLog
import io.github.mangi.eta.data.account.MapleUsageType
import io.github.mangi.eta.ui.components.ChoiceChip
import io.github.mangi.eta.ui.components.FooterHint
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Refresh

/** 距离列表末尾还剩几项时开始加载下一页，滚动到底前数据已经就位。 */
private const val LOAD_AHEAD = 5

/** 筛选标签的顺序：最常看的消费在前。 */
private val FilterTypes = listOf(
    MapleUsageType.Consume,
    MapleUsageType.TopUp,
    MapleUsageType.Manage,
    MapleUsageType.System,
    MapleUsageType.Error,
)

/** 列表主体之外的整块状态：首屏加载、首屏失败、没有记录。 */
private sealed interface UsageBlock {
    data object Loading : UsageBlock

    data class Failed(val message: String) : UsageBlock

    data class Empty(val filter: MapleUsageType?) : UsageBlock
}

/** 列表末尾的状态行。 */
private sealed interface UsageFooter {
    /** 还有更多且会自动加载：不占位。 */
    data object Idle : UsageFooter

    data object LoadingMore : UsageFooter

    data class Failed(val message: String) : UsageFooter

    /** 筛选中不自动翻页：告诉用户已加载多少，由用户决定是否继续。 */
    data class Partial(val loaded: Int, val total: Int) : UsageFooter

    data class End(val total: Int) : UsageFooter
}

/**
 * 用量明细：逐页读取用量与账务记录，滚动到底自动加载下一页。
 * 首屏有加载态与带重试的错误态；翻页的加载与失败显示在列表末尾，不影响已显示的记录。
 */
@Composable
internal fun MapleAccountUsageScreen(
    onBack: () -> Unit,
) {
    val store = rememberMapleAccountUsageStore()
    val accountState by MapleAccountRepository.state.collectAsStateWithLifecycle()
    val status = (accountState as? MapleAccountState.SignedIn)?.status ?: MapleServiceStatus.Default
    val listState = rememberLazyListState()

    MapleFeedbackEffect(store.feedback)
    LaunchedEffect(store) { store.start() }
    LaunchedEffect(store, listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            store.canAutoLoad && lastVisible >= info.totalItemsCount - LOAD_AHEAD
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { store.loadMore() }
    }

    val load = store.load
    val visible = store.visibleItems
    val block: UsageBlock? = when (load) {
        MapleUsageLoad.Loading -> UsageBlock.Loading
        is MapleUsageLoad.Failed -> UsageBlock.Failed(load.message)
        MapleUsageLoad.Loaded -> if (visible.isEmpty()) UsageBlock.Empty(store.filter) else null
    }
    val footer: UsageFooter = when {
        store.loadingMore -> UsageFooter.LoadingMore
        store.loadMoreError != null -> UsageFooter.Failed(store.loadMoreError.orEmpty())
        store.hasMore && store.filter != null -> UsageFooter.Partial(store.items.size, store.total)
        store.hasMore -> UsageFooter.Idle
        else -> UsageFooter.End(store.total)
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_route_account_usage),
        onBack = onBack,
        listState = listState,
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Glass.Refresh,
                contentDescription = stringResource(R.string.maple_action_refresh),
                onClick = { store.reload() },
                enabled = !store.reloading,
            )
        },
    ) {
        // 筛选行始终是列表第一项，只在读取完成后展开。若读取完成时才插入，Lazy 列表会按 key 保住原先的第一项，
        // 新插入的筛选行被挤到顶栏下面，与大标题重叠。
        item(key = "usage_filters", contentType = "usage_filters") {
            MapleExpand(visible = load == MapleUsageLoad.Loaded) {
                UsageFilterRow(
                    selected = store.filter,
                    onSelect = store::selectFilter,
                )
            }
        }
        item(key = "usage_reload_error", contentType = "usage_reload_error") {
            MapleInlineError(
                message = store.reloadError?.let { stringResource(R.string.maple_account_usage_reload_failed, it) },
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
        }
        if (block != null) {
            item(key = "usage_block", contentType = "usage_block") {
                Box(modifier = mapleAnimateItem(Modifier.fillMaxWidth())) {
                    MapleCrossfade(
                        state = block,
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                        transform = MapleMotion.StateSwap,
                    ) { shown ->
                        UsageBlockContent(block = shown, onRetry = { store.reload() })
                    }
                }
            }
        }
        if (load == MapleUsageLoad.Loaded) {
            itemsIndexed(
                items = visible,
                key = { _, log -> "usage_${log.id}" },
                contentType = { _, _ -> "usage_row" },
            ) { index, log ->
                PreferenceGroupItem(
                    isFirst = index == 0,
                    isLast = index == visible.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    UsageRow(log = log, status = status)
                }
            }
            item(key = "usage_footer", contentType = "usage_footer") {
                MapleCrossfade(
                    state = footer,
                    modifier = mapleAnimateItem(Modifier.fillMaxWidth()),
                    contentAlignment = Alignment.TopCenter,
                ) { shown ->
                    UsageFooterContent(
                        footer = shown,
                        hasItems = store.items.isNotEmpty(),
                        onLoadMore = { store.loadMore(fromUser = true) },
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageFilterRow(
    selected: MapleUsageType?,
    onSelect: (MapleUsageType?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChoiceChip(
            text = stringResource(R.string.maple_account_usage_filter_all),
            selected = selected == null,
            onClick = { onSelect(null) },
        )
        FilterTypes.forEach { type ->
            ChoiceChip(
                text = usageTypeLabel(type),
                selected = selected == type,
                onClick = { onSelect(type) },
            )
        }
    }
}

@Composable
private fun UsageBlockContent(
    block: UsageBlock,
    onRetry: () -> Unit,
) {
    when (block) {
        UsageBlock.Loading -> SettingsGroupCard {
            MapleLoadingState(text = stringResource(R.string.maple_account_usage_loading))
        }
        is UsageBlock.Failed -> SettingsGroupCard {
            MapleErrorState(
                message = block.message,
                title = stringResource(R.string.maple_account_usage_failed),
                onAction = onRetry,
            )
        }
        is UsageBlock.Empty -> {
            val filter = block.filter
            ListEmptyState(
                title = if (filter == null) {
                    stringResource(R.string.maple_account_usage_empty)
                } else {
                    stringResource(R.string.maple_account_usage_empty_filtered, usageTypeLabel(filter))
                },
                summary = if (filter == null) stringResource(R.string.maple_account_usage_empty_summary) else null,
                icon = Icons.Rounded.Insights,
            )
        }
    }
}

/**
 * 一条记录：标题是模型名（无模型的充值、管理等记录用类型名），
 * 摘要是时间、输入 / 输出 token、耗时，非消费记录附上服务端备注；行尾是额度变化。
 */
@Composable
private fun UsageRow(
    log: MapleUsageLog,
    status: MapleServiceStatus,
) {
    val context = LocalContext.current
    val typeLabel = usageTypeLabel(log.type)
    val time = formatDateTime(context, log.createdAtSeconds * MILLIS_PER_SECOND)
    val tokens = if (log.promptTokens > 0 || log.completionTokens > 0) {
        stringResource(
            R.string.maple_account_usage_tokens,
            formatCount(log.promptTokens),
            formatCount(log.completionTokens),
        )
    } else {
        null
    }
    val duration = if (log.durationSeconds > 0) {
        stringResource(R.string.maple_account_usage_duration, log.durationSeconds)
    } else {
        null
    }
    val note = log.content.takeIf { log.type != MapleUsageType.Consume && it.isNotBlank() }
        ?.let { content -> usageNoteText(content) }
    val summary = listOfNotNull(time, tokens, duration, note).joinToString(SUMMARY_SEPARATOR)
    val amount = MapleQuotaFormat.format(log.quota, status)
    val (amountText, tone) = when {
        log.type == MapleUsageType.Error -> typeLabel to MapleTone.Danger
        log.quota == 0L -> null to MapleTone.Neutral
        log.type == MapleUsageType.TopUp ->
            stringResource(R.string.maple_account_usage_credit, amount) to MapleTone.Positive
        else -> amount to MapleTone.Neutral
    }
    BasicComponent(
        title = log.modelName.ifBlank { typeLabel },
        summary = summary,
        endActions = { amountText?.let { StatusText(text = it, tone = tone) } },
    )
}

@Composable
private fun UsageFooterContent(
    footer: UsageFooter,
    hasItems: Boolean,
    onLoadMore: () -> Unit,
) {
    when (footer) {
        UsageFooter.Idle -> Unit
        UsageFooter.LoadingMore -> MapleLoadingState(text = stringResource(R.string.maple_account_usage_loading_more))
        is UsageFooter.Failed -> SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.maple_account_usage_more_failed),
                summary = footer.message,
                endActions = {
                    MapleInlineButton(
                        text = stringResource(R.string.maple_action_retry),
                        onClick = onLoadMore,
                        primary = true,
                    )
                },
            )
        }
        is UsageFooter.Partial -> SettingsGroupCard {
            BasicComponent(
                title = stringResource(
                    R.string.maple_account_usage_partial,
                    formatCount(footer.loaded.toLong()),
                    formatCount(footer.total.toLong()),
                ),
                endActions = {
                    MapleInlineButton(
                        text = stringResource(R.string.maple_account_usage_load_more),
                        onClick = onLoadMore,
                        primary = true,
                    )
                },
            )
        }
        is UsageFooter.End -> if (hasItems) {
            FooterHint(
                text = pluralStringResource(
                    R.plurals.maple_account_usage_all_loaded,
                    footer.total,
                    formatCount(footer.total.toLong()),
                ),
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
        }
    }
}

/**
 * 服务端备注换成本地文案：认得的句式（目前是每日签到）按当前语言显示，金额照搬备注里的数值；
 * 其余备注原样显示。
 */
@Composable
private fun usageNoteText(content: String): String {
    val checkIn = checkInNoteAmount(content) ?: return content
    return stringResource(R.string.maple_account_usage_note_check_in, checkIn)
}

/** “Daily check-in, received ＄0.000002”一类的签到备注：返回其中的金额，全角货币符号换成半角，符号后的空格去掉。 */
internal fun checkInNoteAmount(content: String): String? {
    val raw = CheckInNotePattern.matchEntire(content.trim())?.groupValues?.get(1) ?: return null
    val amount = raw.trim()
        .replace('＄', '$')
        .replace('￥', '¥')
        .replace(SpaceAfterCurrency, "")
    return amount.takeIf { it.isNotEmpty() }
}

private val CheckInNotePattern = Regex("""(?i)daily\s+check-?\s?in\s*[,，]?\s*received\s*(.+)""")
private val SpaceAfterCurrency = Regex("(?<=[\\\$¥€£])\\s+")

private const val MILLIS_PER_SECOND = 1_000L
private const val SUMMARY_SEPARATOR = " · "
