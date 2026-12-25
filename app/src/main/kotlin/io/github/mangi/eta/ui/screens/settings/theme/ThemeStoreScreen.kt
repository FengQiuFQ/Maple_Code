package io.github.mangi.eta.ui.screens.settings.theme

import io.github.mangi.eta.ui.components.MapleIcons
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.data.theme.InstalledTheme
import io.github.mangi.eta.data.theme.StoreTheme
import io.github.mangi.eta.data.theme.ThemeCatalogDialect
import io.github.mangi.eta.data.theme.ThemeDownloadState
import io.github.mangi.eta.data.theme.ThemeStore
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.components.ChoiceChip
import io.github.mangi.eta.ui.theme.LocalPluginTheme
import io.github.mangi.eta.ui.theme.pluginThemeChoices
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.layout.rememberIsWideScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialog

/** 应用级主题服务；离开页面不中断下载。 */
@Composable
internal fun rememberThemeStoreService(): ThemeStoreService? {
    val context = LocalContext.current.applicationContext
    val service by produceState(initialValue = ThemeStore.cached(), context) {
        value = withContext(Dispatchers.IO) { ThemeStore.get(context) }
    }
    return service
}

/**
 * 主题商店：选择来源，浏览在线目录（搜索、筛选、预览网格）或已下载的主题；
 * 详情里下载、应用、删除；顶栏导入本地 .fpt / .sukisu 主题包、刷新目录。
 */
@Composable
internal fun ThemeStoreScreen(onBack: () -> Unit) {
    val service = rememberThemeStoreService()
    if (service == null) {
        ScaffoldPage(title = stringResource(R.string.theme_store_title), onBack = onBack) {
            item(key = "service_loading") { MapleLoadingState(text = stringResource(R.string.maple_state_loading)) }
        }
    } else {
        ThemeStoreContent(service, onBack)
    }
}

@Composable
private fun ThemeStoreContent(service: ThemeStoreService, onBack: () -> Unit) {
    val state = rememberThemeStoreScreenState(service)
    val haptics = rememberMapleHaptics()

    val sources by service.sources.collectAsStateWithLifecycle()
    val selectedId by service.selectedSourceId.collectAsStateWithLifecycle()
    val catalog by service.catalog.collectAsStateWithLifecycle()
    val downloads by service.downloads.collectAsStateWithLifecycle()
    val installed by service.installed.collectAsStateWithLifecycle()
    val active by service.active.collectAsStateWithLifecycle()
    val plugins by PluginStore.installed.collectAsStateWithLifecycle()

    var section by rememberSaveable { mutableStateOf(ThemeStoreSection.ONLINE) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable(selectedId) { mutableStateOf(ThemeStoreFilter.ALL) }

    val source = sources.firstOrNull { it.id == selectedId }
    val dialect = source?.dialect ?: ThemeCatalogDialect.FINASU
    val columns = themeGridColumns(dialect, rememberIsWideScreen())
    val view = themeCatalogView(catalog, selectedId)
    val catalogThemes = (view as? ThemeCatalogView.Content)?.themes.orEmpty()
    val preparedLists by rememberThemeStoreLists(catalogThemes, installed, query, filter, columns)
    val lists = preparedLists?.takeIf { it.matches(catalogThemes, installed, query, filter, columns) }
    val filteredThemes = lists?.filteredThemes.orEmpty()
    val rows = lists?.rows.orEmpty()
    val filteredInstalled = lists?.filteredInstalled.orEmpty()
    val pluginThemes = remember(plugins) { pluginThemeChoices(plugins) }
    val filteredPluginThemes = remember(pluginThemes, query) {
        pluginThemes.filter { query.isBlank() || listOf(it.label, it.owner, it.description).any { text -> text.contains(query, ignoreCase = true) } }
    }
    val activeId = active?.manifest?.id?.takeIf { LocalPluginTheme.current == null }
    val catalogBusy = view is ThemeCatalogView.Loading || (view as? ThemeCatalogView.Content)?.refreshing == true

    // 进入页面时拉取一次目录；之后切换来源时，只有新来源还没有结果或上次失败才再拉取。
    var refreshedSource by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectedId) {
        if (refreshedSource == null || shouldRefreshCatalog(service.catalog.value, selectedId)) {
            service.refreshCatalog()
        }
        refreshedSource = selectedId
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            state.import(
                uri = uri,
                onImported = { theme ->
                    haptics.confirm()
                    section = ThemeStoreSection.DOWNLOADED
                    state.openDetail(ThemeDetailTarget.Installed(theme))
                },
                onFailed = { haptics.reject() },
            )
        }
    }
    val launchImport: () -> Unit = {
        state.dismissImportError()
        try {
            // .fpt / .sukisu 没有登记的 MIME 类型，只能放开全部文件，由服务端按内容识别。
            importer.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            haptics.reject()
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.theme_store_title),
        onBack = onBack,
        actions = {
            TopBarActionButton(
                icon = MapleIcons.Import,
                contentDescription = stringResource(R.string.theme_action_import),
                enabled = !state.importing,
                onClick = launchImport,
            )
            Spacer(Modifier.width(MapleDimens.IconEndPadding))
            TopBarActionButton(
                icon = MapleIcons.Refresh,
                contentDescription = stringResource(R.string.theme_action_refresh),
                enabled = !catalogBusy,
                onClick = state::refresh,
            )
        },
    ) {
        item(key = "source", contentType = "settings_group") {
            SettingsGroupCard(modifier = mapleAnimateItem()) {
                MapleArrowPreference(
                    title = stringResource(R.string.theme_source_row),
                    summary = source?.name,
                    icon = Icons.Rounded.Storefront,
                    onClick = { state.sourcesVisible = true },
                )
            }
        }
        item(key = "sections") {
            ChipRow(modifier = mapleAnimateItem()) {
                ThemeStoreSection.entries.forEach { entry ->
                    ChoiceChip(
                        text = stringResource(
                            when (entry) {
                                ThemeStoreSection.ONLINE -> R.string.theme_section_online
                                ThemeStoreSection.DOWNLOADED -> R.string.theme_section_downloaded
                            },
                        ),
                        selected = section == entry,
                        onClick = { section = entry },
                    )
                }
            }
        }
        item(key = "search") {
            InputField(
                query = query,
                onQueryChange = { query = it },
                onSearch = { query = it },
                expanded = false,
                onExpandedChange = {},
                label = stringResource(R.string.theme_search_hint),
                modifier = mapleAnimateItem()
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal)
                    .padding(bottom = MapleDimens.GroupSpacing),
            )
        }
        item(key = "import_status") {
            Column(modifier = mapleAnimateItem().padding(horizontal = MapleDimens.PageHorizontal)) {
                MapleExpand(visible = state.importing) {
                    MapleLoadingState(text = stringResource(R.string.theme_importing))
                }
                MapleInlineError(
                    message = state.importError?.let { stringResource(R.string.theme_import_failed, themeFailureText(it)) },
                )
            }
        }

        when (section) {
            ThemeStoreSection.ONLINE -> {
                item(key = "filters") {
                    ChipRow(modifier = mapleAnimateItem()) {
                        themeFiltersFor(dialect).forEach { option ->
                            ChoiceChip(
                                text = stringResource(option.labelRes()),
                                selected = filter == option,
                                onClick = { filter = option },
                            )
                        }
                    }
                }
                when (view) {
                    ThemeCatalogView.Loading -> item(key = "catalog_loading") {
                        MapleLoadingState(
                            text = stringResource(R.string.theme_catalog_loading),
                            modifier = mapleAnimateItem(),
                        )
                    }
                    is ThemeCatalogView.Failed -> item(key = "catalog_failed") {
                        SettingsGroupCard(modifier = mapleAnimateItem()) {
                            MapleErrorState(
                                title = stringResource(R.string.theme_catalog_failed_title),
                                message = themeFailureText(view.failure),
                                onAction = state::refresh,
                            )
                        }
                    }
                    is ThemeCatalogView.Content -> {
                        if (view.stale) {
                            item(key = "catalog_stale") {
                                MapleInlineError(
                                    message = stringResource(
                                        R.string.theme_catalog_cached,
                                        view.staleFailure?.let { themeFailureText(it) }
                                            ?: stringResource(R.string.theme_failure_unknown),
                                    ),
                                    modifier = mapleAnimateItem().padding(horizontal = MapleDimens.PageHorizontal),
                                )
                            }
                        }
                        if (view.refreshing) {
                            item(key = "catalog_refreshing") {
                                MapleLoadingState(
                                    text = stringResource(R.string.theme_catalog_refreshing),
                                    modifier = mapleAnimateItem(),
                                )
                            }
                        }
                        if (lists == null) {
                            item(key = "catalog_preparing") {
                                MapleLoadingState(text = stringResource(R.string.theme_catalog_loading), modifier = mapleAnimateItem())
                            }
                        } else if (filteredThemes.isEmpty()) {
                            item(key = "catalog_empty") {
                                val emptyCatalog = catalogThemes.isEmpty()
                                ListEmptyState(
                                    title = stringResource(
                                        if (emptyCatalog) R.string.theme_catalog_empty else R.string.theme_no_match,
                                    ),
                                    summary = if (emptyCatalog) null else stringResource(R.string.theme_no_match_summary),
                                    icon = if (emptyCatalog) Icons.Rounded.CloudOff else Icons.Rounded.SearchOff,
                                    modifier = mapleAnimateItem(),
                                )
                            }
                        } else {
                            item(key = "catalog_count") {
                                SmallTitle(
                                    text = pluralStringResource(
                                        R.plurals.theme_catalog_count,
                                        filteredThemes.size,
                                        filteredThemes.size,
                                    ),
                                    modifier = mapleAnimateItem(),
                                )
                            }
                            items(
                                items = rows,
                                key = { row -> "row:${row.first().key}" },
                                contentType = { "theme_row_$columns" },
                            ) { row ->
                                ThemeCardRow(items = row, columns = columns, modifier = mapleAnimateItem()) { theme, cellModifier ->
                                    StoreThemeCell(
                                        theme = theme,
                                        service = service,
                                        download = downloads[theme.key],
                                        installed = installed,
                                        activeId = activeId,
                                        portrait = dialect == ThemeCatalogDialect.FINASU,
                                        onClick = { state.openDetail(ThemeDetailTarget.Store(theme)) },
                                        modifier = cellModifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            ThemeStoreSection.DOWNLOADED -> {
                if (filteredPluginThemes.isNotEmpty()) {
                    item(key = "plugin_themes_title") {
                        SmallTitle(text = stringResource(R.string.maple_plugin_themes_title), modifier = mapleAnimateItem())
                    }
                    item(key = "plugin_themes", contentType = "settings_group") {
                        SettingsGroupCard(modifier = mapleAnimateItem()) { PluginThemeRows(filteredPluginThemes) }
                    }
                }
                when {
                lists == null -> item(key = "installed_preparing") {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading), modifier = mapleAnimateItem())
                }
                installed.isEmpty() && pluginThemes.isEmpty() -> item(key = "installed_empty") {
                    ListEmptyState(
                        title = stringResource(R.string.theme_installed_empty),
                        summary = stringResource(R.string.theme_installed_empty_summary),
                        icon = Icons.Rounded.Palette,
                        modifier = mapleAnimateItem(),
                        action = {
                            MapleInlineButton(
                                text = stringResource(R.string.theme_action_import),
                                onClick = launchImport,
                                enabled = !state.importing,
                                primary = true,
                            )
                        },
                    )
                }
                filteredInstalled.isEmpty() && filteredPluginThemes.isEmpty() -> item(key = "installed_no_match") {
                    ListEmptyState(
                        title = stringResource(R.string.theme_no_match),
                        summary = stringResource(R.string.theme_no_match_summary),
                        icon = Icons.Rounded.SearchOff,
                        modifier = mapleAnimateItem(),
                    )
                }
                filteredInstalled.isEmpty() -> Unit
                else -> {
                    item(key = "installed_count") {
                        SmallTitle(
                            text = pluralStringResource(
                                R.plurals.theme_installed_count,
                                filteredInstalled.size,
                                filteredInstalled.size,
                            ),
                            modifier = mapleAnimateItem(),
                        )
                    }
                    itemsIndexed(
                        items = filteredInstalled,
                        key = { _, theme -> "installed:${theme.id}" },
                        contentType = { _, _ -> "installed_theme" },
                    ) { index, theme ->
                        PreferenceGroupItem(
                            isFirst = index == 0,
                            isLast = index == filteredInstalled.lastIndex,
                            modifier = mapleAnimateItem(),
                        ) {
                            InstalledThemeRow(
                                theme = theme,
                                inUse = theme.id == activeId,
                                onOpen = { state.openDetail(ThemeDetailTarget.Installed(theme)) },
                                onApply = { state.openApply(theme) },
                                onDelete = { state.requestDelete(theme) },
                            )
                        }
                    }
                }
            }
            }
        }
    }

    // —— 面板与弹窗 ——

    val target = state.detailTarget
    val detailStore = (target as? ThemeDetailTarget.Store)?.let { store ->
        catalogThemes.firstOrNull { it.key == store.theme.key } ?: store.theme
    }
    val detailInstalled: InstalledTheme? = when (target) {
        is ThemeDetailTarget.Store -> detailStore?.let { theme -> remember(installed, theme.key) { service.installedFor(theme) } }
        is ThemeDetailTarget.Installed -> installed.firstOrNull { it.id == target.theme.id } ?: target.theme
        null -> null
    }
    val detailStatus = when (target) {
        is ThemeDetailTarget.Store -> detailStore?.let { storeThemeStatus(downloads[it.key], detailInstalled, activeId) }
        is ThemeDetailTarget.Installed -> detailInstalled?.let { storeThemeStatus(null, it, activeId) }
        null -> null
    }
    ThemeDetailSheet(
        show = state.detailVisible,
        storeTheme = detailStore,
        installed = detailInstalled,
        status = detailStatus,
        dialect = if (target is ThemeDetailTarget.Store) dialect else null,
        service = service,
        actions = remember(state) {
            ThemeDetailActions(
                onDownload = state::download,
                onCancelDownload = state::cancelDownload,
                onRetryDownload = state::retryDownload,
                onApply = state::openApply,
                onDelete = state::requestDelete,
            )
        },
        onDismiss = state::closeDetail,
        onDismissFinished = state::onDetailDismissed,
    )

    ThemeApplySheet(
        show = state.applyVisible,
        theme = rememberRetained(installed.firstOrNull { it.id == state.applyThemeId }),
        active = active,
        service = service,
        onDismiss = state::closeApply,
        onDismissFinished = state::onApplyDismissed,
    )

    ThemeSourceSheet(
        show = state.sourcesVisible,
        sources = sources,
        selectedId = selectedId,
        service = service,
        onDismiss = { state.sourcesVisible = false },
        onAddSource = state::openAddSource,
    )

    AddThemeSourceDialog(
        show = state.addSourceVisible,
        service = service,
        onDismiss = { state.addSourceVisible = false },
    )

    DeleteThemeDialog(
        state = state,
        activeId = activeId,
        onDeleted = { haptics.confirm() },
        onFailed = { haptics.reject() },
    )
}

/** 一张商店卡：从服务读安装与下载状态、预览图，交给 [StoreThemeCard] 绘制。 */
@Composable
private fun StoreThemeCell(
    theme: StoreTheme,
    service: ThemeStoreService,
    download: ThemeDownloadState?,
    installed: List<InstalledTheme>,
    activeId: String?,
    portrait: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val installedTheme = remember(installed, theme.key) { service.installedFor(theme) }
    StoreThemeCard(
        theme = theme,
        status = storeThemeStatus(download, installedTheme, activeId),
        previewFile = rememberStorePreviewFile(service, theme.previewUrl),
        portrait = portrait,
        onClick = onClick,
        modifier = modifier,
    )
}

/** 横向可滚动的胶囊行，左右与分组卡片对齐。 */
@Composable
private fun ChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        content()
    }
}

private fun ThemeStoreFilter.labelRes(): Int = when (this) {
    ThemeStoreFilter.ALL -> R.string.theme_filter_all
    ThemeStoreFilter.PHONE -> R.string.theme_filter_phone
    ThemeStoreFilter.TABLET -> R.string.theme_filter_tablet
    ThemeStoreFilter.ADAPTIVE -> R.string.theme_filter_adaptive
    ThemeStoreFilter.DYNAMIC -> R.string.theme_filter_dynamic
}

/** 删除已安装主题前的确认；正在使用时说明会一并停用、颜色保留。 */
@Composable
private fun DeleteThemeDialog(
    state: ThemeStoreScreenState,
    activeId: String?,
    onDeleted: () -> Unit,
    onFailed: () -> Unit,
) {
    val target = rememberRetained(state.deleteTarget)
    GlassDialog(
        show = state.deleteTarget != null,
        onDismissRequest = state::cancelDelete,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.theme_delete_title),
        summary = target?.let {
            stringResource(
                if (it.id == activeId) R.string.theme_delete_summary_active else R.string.theme_delete_summary,
                it.manifest.name,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            MapleInlineError(
                message = state.deleteError?.let { stringResource(R.string.theme_delete_failed, themeFailureText(it)) },
            )
            DialogActions(
                confirmText = stringResource(R.string.theme_action_delete),
                destructive = true,
                cancelEnabled = !state.deleting,
                confirmEnabled = !state.deleting,
                onCancel = state::cancelDelete,
                onConfirm = { state.confirmDelete(onDeleted = onDeleted, onFailed = onFailed) },
            )
        }
    }
}
