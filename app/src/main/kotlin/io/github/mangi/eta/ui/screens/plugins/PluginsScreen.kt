package io.github.mangi.eta.ui.screens.plugins

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginJob
import io.github.mangi.eta.agent.plugin.PluginOffer
import io.github.mangi.eta.agent.plugin.PluginPackages
import io.github.mangi.eta.agent.plugin.PluginSemver
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.plugin.PluginActionHost
import io.github.mangi.eta.ui.components.plugin.LocalPluginOpen
import io.github.mangi.eta.ui.components.plugin.PluginBadge
import io.github.mangi.eta.ui.components.plugin.pluginLabel
import io.github.mangi.eta.ui.components.plugin.pluginTargetIcon
import io.github.mangi.eta.ui.components.plugin.pluginPanels
import io.github.mangi.eta.ui.components.plugin.pluginPageBackground
import io.github.mangi.eta.ui.components.maple.settingsGroupItems
import io.github.mangi.eta.ui.components.ChoiceChip
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.layout.WidePageContent
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRowDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 安装任务留在应用级 Store，页面只订阅真实目录、安装状态与日志。 */
@Composable
internal fun PluginsScreen(onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    PluginActionHost { PluginsContent(onBack, onNavigate) }
}

@Composable
private fun PluginsContent(onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    val context = LocalContext.current
    val haptics = rememberMapleHaptics()
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val installedLoading by PluginStore.loading.collectAsStateWithLifecycle()
    val jobs by PluginStore.jobs.collectAsStateWithLifecycle()
    val offers by PluginStore.market.collectAsStateWithLifecycle()
    val loading by PluginStore.marketLoading.collectAsStateWithLifecycle()
    val error by PluginStore.marketError.collectAsStateWithLifecycle()
    val source by PluginStore.marketSource.collectAsStateWithLifecycle()
    var marketVisible by rememberSaveable { mutableStateOf(false) }
    var installedQuery by rememberSaveable { mutableStateOf("") }
    var marketQuery by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var filterSource by rememberSaveable { mutableStateOf(source) }
    var showSources by rememberSaveable { mutableStateOf(false) }
    var showUrlImport by rememberSaveable { mutableStateOf(false) }
    var detailName by rememberSaveable { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    var pendingInstall by remember { mutableStateOf<PluginInstallRequest?>(null) }
    val installedListState = rememberLazyListState()
    val marketListState = rememberLazyListState()
    val activeListState = if (marketVisible) marketListState else installedListState
    val isContentScrolled by remember(activeListState) { derivedStateOf { activeListState.canScrollBackward } }
    val importJob = jobs[PluginStore.IMPORT_JOB]
    val pickerError = stringResource(R.string.maple_plugin_settings_picker_error)
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importError = null
            pendingInstall = PluginInstallRequest(uri = uri)
        }
    }
    val launchImport: () -> Unit = {
        try {
            importError = null
            // npm .tgz 没有统一的文档 MIME；安装器按内容验证归档与 package.json。
            importer.launch(arrayOf("application/gzip", "application/x-gzip", "application/x-compressed-tar", "application/octet-stream", "*/*"))
        } catch (_: ActivityNotFoundException) {
            importError = pickerError
            haptics.reject()
        }
    }
    LaunchedEffect(context.applicationContext) {
        PluginStore.initialize(context.applicationContext)
        PluginStore.refreshMarket()
    }
    LaunchedEffect(source) {
        if (source != filterSource) {
            filterSource = source
            marketQuery = ""
            category = ""
            if (pendingInstall?.offer != null) pendingInstall = null
            marketListState.scrollToItem(0)
        }
    }
    val categories = remember(offers) { offers.map { it.category }.filter { it.isNotBlank() }.distinct().sorted() }
    val matchingOffers = remember(offers, marketQuery, category) {
        val query = marketQuery.trim()
        if (query.isEmpty() && category.isBlank()) offers else offers.filter { offer ->
            (category.isBlank() || offer.category == category) &&
                (query.isEmpty() || offer.name.contains(query, true) || offer.title.contains(query, true) ||
                    offer.description.contains(query, true) || offer.category.contains(query, true))
        }
    }
    val matchingInstalled = remember(installed, installedQuery) {
        installed.filter { entry ->
            listOf(entry.name, entry.title, entry.description).any { it.contains(installedQuery.trim(), ignoreCase = true) }
        }
    }

    val open = LocalPluginOpen.current
    val panels = remember(matchingInstalled) {
        pluginPanels(matchingInstalled, "features").associateBy { "${it.entry.name}:${it.item.optString("id")}" }
    }
    ScaffoldPage(
        title = stringResource(R.string.maple_plugin_settings_title),
        onBack = onBack,
        modifier = Modifier.pluginPageBackground(),
        containerColor = Color.Transparent,
        listState = activeListState,
        actions = {
            if (marketVisible) {
                TopBarActionButton(
                    icon = Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.maple_plugin_settings_refresh),
                    enabled = !loading,
                    onClick = PluginStore::refreshMarket,
                )
            }
        },
        overlay = {
            PluginMarketSourceSheet(showSources) { showSources = false }
            PluginDetailSheet(
                name = detailName,
                onDismiss = { detailName = null },
                onNavigate = { route ->
                    detailName = null
                    onNavigate(route)
                },
            )
            PluginUrlDialog(
                show = showUrlImport,
                title = stringResource(R.string.maple_plugin_archive_url_import),
                label = stringResource(R.string.maple_plugin_archive_url_label),
                confirm = stringResource(R.string.maple_plugin_view_next),
                tag = "plugin_archive_url",
                onDismiss = { showUrlImport = false },
            ) { url ->
                PluginPackages.archiveUrl(url)
                importError = null
                showUrlImport = false
                pendingInstall = PluginInstallRequest(uri = Uri.parse(url))
            }
            PluginInstallDialog(pendingInstall) { pendingInstall = null }
        },
        topBarBottomContent = { backdrop ->
            val fallbackBackdrop = rememberLayerBackdrop()
            WidePageContent(
                modifier = Modifier.height(GlassSegmentedTabRowDefaults.Height + MapleDimens.PageTopSpacing + MapleDimens.GroupSpacing),
            ) { sidePadding ->
                GlassSegmentedTabRow(
                    tabs = listOf(
                        stringResource(R.string.maple_plugin_settings_installed_count, installed.size),
                        stringResource(R.string.maple_plugin_settings_market),
                    ),
                    selectedIndex = if (marketVisible) 1 else 0,
                    onSelect = { index ->
                        if ((index == 1) != marketVisible) haptics.step()
                        marketVisible = index == 1
                    },
                    backdrop = backdrop ?: fallbackBackdrop,
                    surfaceAlpha = if (backdrop != null && isContentScrolled) 1f else 0f,
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = sidePadding + MapleDimens.PageHorizontal)
                        .padding(top = MapleDimens.PageTopSpacing, bottom = MapleDimens.GroupSpacing)
                        .testTag("plugins_sections"),
                )
            }
        },
    ) {
        if (marketVisible) {
            settingsGroup(key = "market_source") {
                PluginMarketSourceRow { showSources = true }
            }
        } else {
            settingsGroup(key = "import") {
                MapleActionRow(
                    text = stringResource(R.string.maple_plugin_settings_import),
                    icon = Icons.Rounded.FolderOpen,
                    enabled = importJob?.running != true,
                    modifier = Modifier.testTag("plugin_import"),
                    onClick = launchImport,
                )
                MapleActionRow(
                    text = stringResource(R.string.maple_plugin_archive_url_import),
                    icon = Icons.Rounded.Link,
                    enabled = importJob?.running != true,
                    modifier = Modifier.testTag("plugin_import_url"),
                    onClick = { showUrlImport = true },
                )
                MapleInlineError(message = importError)
                if (importJob != null && (importJob.running || importJob.error != null)) {
                    PluginJobContent(importJob) { onNavigate(AppRoute.PluginLogs(PluginStore.IMPORT_JOB)) }
                }
            }
        }
        val query = if (marketVisible) marketQuery else installedQuery
        val hasContent = if (marketVisible) offers.isNotEmpty() else installed.isNotEmpty()
        if (hasContent || query.isNotEmpty()) {
            item(key = if (marketVisible) "market_search" else "installed_search") {
                InputField(
                    query = query,
                    onQueryChange = { if (marketVisible) marketQuery = it else installedQuery = it },
                    onSearch = { if (marketVisible) marketQuery = it else installedQuery = it },
                    expanded = false,
                    onExpandedChange = {},
                    label = stringResource(R.string.maple_plugin_settings_search),
                    modifier = mapleAnimateItem().fillMaxWidth()
                        .padding(horizontal = MapleDimens.PageHorizontal)
                        .padding(bottom = MapleDimens.GroupSpacing)
                        .testTag(if (marketVisible) "plugin_market_search" else "plugin_installed_search"),
                )
            }
        }
        if (marketVisible) {
            if (categories.isNotEmpty() || category.isNotBlank()) {
                item(key = "categories") {
                    PluginChipRow(modifier = mapleAnimateItem()) {
                        ChoiceChip(
                            text = stringResource(R.string.maple_plugin_settings_all_categories),
                            selected = category.isBlank(),
                            onClick = { category = "" },
                        )
                        categories.forEach { value ->
                            ChoiceChip(text = pluginCategoryLabel(value), selected = category == value, onClick = { category = value })
                        }
                    }
                }
            }
            item(key = "market_state") {
                Column(modifier = mapleAnimateItem()) {
                    MapleExpand(visible = loading) {
                        MapleLoadingState(text = stringResource(R.string.maple_plugin_settings_market_loading))
                    }
                    MapleExpand(visible = error != null) {
                        Column {
                            MapleErrorState(message = error.orEmpty())
                            MapleSecondaryButton(
                                text = stringResource(R.string.maple_plugin_settings_retry),
                                enabled = !loading,
                                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding).padding(bottom = MapleDimens.GroupSpacing),
                                onClick = PluginStore::refreshMarket,
                            )
                        }
                    }
                }
            }
            if (matchingOffers.isEmpty() && !loading && error == null) {
                item(key = "market_empty") {
                    ListEmptyState(
                        title = stringResource(R.string.maple_plugin_settings_no_matches),
                        modifier = mapleAnimateItem(),
                        icon = Icons.Rounded.Extension,
                    )
                }
            }
            items(count = matchingOffers.size, key = { "offer:${matchingOffers[it].name}" }, contentType = { "plugin" }) { index ->
                val offer = matchingOffers[index]
                val entry = installed.firstOrNull { it.name == offer.name }
                PluginOfferCard(
                    offer = offer,
                    entry = entry,
                    job = jobs[offer.name],
                    modifier = mapleAnimateItem(),
                    onOpen = { detailName = offer.name },
                    onLogs = { onNavigate(AppRoute.PluginLogs(offer.name)) },
                    onInstall = { pendingInstall = PluginInstallRequest(offer = offer) },
                )
            }
        } else {
            if (installedLoading) {
                item(key = "installed_loading") {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading), modifier = mapleAnimateItem())
                }
            }
            if (matchingInstalled.isEmpty() && !installedLoading) {
                item(key = "installed_empty") {
                    ListEmptyState(
                        title = stringResource(if (installedQuery.isBlank()) R.string.maple_plugin_settings_installed_empty else R.string.maple_plugin_settings_no_matches),
                        summary = if (installedQuery.isBlank()) stringResource(R.string.maple_plugin_settings_installed_empty_summary) else null,
                        icon = Icons.Rounded.Extension,
                        modifier = mapleAnimateItem(),
                    )
                }
            }
            if (panels.isNotEmpty()) {
                settingsGroupItems(key = "features", titleRes = R.string.maple_plugin_settings_panels, rowKeys = panels.keys.toList()) { id ->
                    val target = panels.getValue(id)
                    MapleArrowPreference(title = pluginLabel(target.item), summary = target.entry.title,
                        icon = pluginTargetIcon(target) ?: Icons.Rounded.Extension, onClick = { open(target) })
                }
            }
            val installedByName = matchingInstalled.associateBy { it.name }
            if (installedByName.isNotEmpty()) {
                settingsGroupItems(
                    key = "installed",
                    titleRes = R.string.maple_plugin_settings_installed,
                    rowKeys = installedByName.keys.toList(),
                ) { name ->
                    val entry = installedByName.getValue(name)
                    PluginInstalledRow(
                        entry = entry,
                        job = jobs[entry.name],
                        onOpen = { detailName = entry.name },
                    )
                }
            }
            val otherJobs = jobs.values.filter { job ->
                job.name != PluginStore.IMPORT_JOB && installed.none { it.name == job.name } && (job.running || job.error != null)
            }
            if (otherJobs.isNotEmpty()) {
                item(key = "jobs_title") { SmallTitle(stringResource(R.string.maple_plugin_settings_tasks), modifier = mapleAnimateItem()) }
                items(count = otherJobs.size, key = { "job:${otherJobs[it].name}" }) { index ->
                    val job = otherJobs[index]
                    SettingsGroupCard(modifier = mapleAnimateItem()) {
                        BasicComponent(title = offers.firstOrNull { it.name == job.name }?.title ?: job.name)
                        PluginJobContent(job) { onNavigate(AppRoute.PluginLogs(job.name)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginInstalledRow(
    entry: PluginEntry,
    job: PluginJob?,
    onOpen: () -> Unit,
) {
    val summary = when {
        job?.running == true && !job.inlineSave -> job.stage
        job?.error != null -> job.error
        entry.error != null -> entry.error
        else -> entry.description.ifBlank { entry.name }
    }
    BasicComponent(
        modifier = Modifier.testTag("plugin_installed:${entry.name}"),
        insideMargin = PaddingValues(horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.PageTopSpacing),
        startAction = { PluginBadge(entry.name, entry.title, entry.packageIcon) },
        endActions = {
            Switch(
                checked = entry.enabled,
                enabled = job?.running != true,
                onCheckedChange = { PluginStore.setEnabled(entry.name, it) },
            )
        },
        onClick = rememberHapticClick(onOpen),
        onClickLabel = stringResource(R.string.maple_plugin_settings_details),
        role = Role.Button,
    ) {
        Text(
            text = entry.title,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(R.string.maple_plugin_settings_metadata, entry.version, summary),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun PluginOfferCard(
    offer: PluginOffer,
    entry: PluginEntry?,
    job: PluginJob?,
    modifier: Modifier,
    onOpen: () -> Unit,
    onLogs: () -> Unit,
    onInstall: () -> Unit,
) {
    val hasTask = job?.showTask == true
    val category = pluginCategoryLabel(offer.category)
    val metadata = if (category.isBlank()) offer.version else stringResource(R.string.maple_plugin_settings_metadata, offer.version, category)
    SettingsGroupCard(modifier = modifier.testTag("plugin_offer:${offer.name}")) {
        BasicComponent(
            insideMargin = PaddingValues(horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.GroupSpacing),
            onClick = rememberHapticClick(onOpen),
            onClickLabel = stringResource(R.string.maple_plugin_settings_details),
            role = Role.Button,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
                PluginBadge(offer.name, offer.title, entry?.takeIf { it.installedFrom == offer.marketSource }?.packageIcon, offer.icon)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing / 2)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                        Text(
                            text = offer.title.ifBlank { offer.name },
                            modifier = Modifier.weight(1f),
                            style = MiuixTheme.textStyles.body1,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entry != null) {
                            StatusText(text = stringResource(R.string.maple_plugin_settings_installed), tone = MapleTone.Positive)
                        }
                    }
                    Text(
                        text = offer.description.ifBlank { offer.name },
                        style = MiuixTheme.textStyles.footnote1,
                        lineHeight = MiuixTheme.textStyles.footnote1.fontSize * 1.45f,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = metadata,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!offer.compatible) {
            MapleInlineError(message = offer.reason ?: stringResource(R.string.maple_plugin_settings_requirements_unmet))
        }
        MapleCrossfade(state = job?.takeIf { hasTask }, contentKey = { it != null }) { task ->
            if (task != null) PluginJobContent(task, onLogs)
            else if (offer.compatible && entry?.version != offer.version && (entry == null || entry.installedFrom == offer.marketSource)) MapleSecondaryButton(
                text = pluginInstallLabel(offer, entry),
                modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding)
                    .padding(bottom = MapleDimens.CardContentPadding)
                    .testTag("plugin_install:${offer.name}"),
                onClick = onInstall,
            )
        }
    }
}

@Composable
internal fun pluginInstallLabel(offer: PluginOffer, entry: PluginEntry?): String = when {
    entry == null -> stringResource(R.string.maple_plugin_settings_install)
    (PluginSemver.compare(offer.version, entry.version) ?: 0) > 0 -> stringResource(R.string.maple_plugin_settings_update)
    else -> stringResource(R.string.maple_plugin_settings_install_version, offer.version)
}

@Composable
internal fun pluginCategoryLabel(category: String): String = when (category.lowercase()) {
    "productivity", "效率" -> stringResource(R.string.maple_plugin_settings_category_productivity)
    "tools", "tool", "工具" -> stringResource(R.string.maple_plugin_settings_category_tools)
    "models", "model", "模型" -> stringResource(R.string.maple_plugin_settings_category_models)
    "usage", "用量" -> stringResource(R.string.maple_plugin_settings_category_usage)
    "memory", "记忆", "記憶" -> stringResource(R.string.maple_plugin_settings_category_memory)
    "communication", "通信" -> stringResource(R.string.maple_plugin_settings_category_communication)
    "search", "搜索", "搜尋" -> stringResource(R.string.maple_plugin_settings_category_search)
    "media", "媒体", "媒體" -> stringResource(R.string.maple_plugin_settings_category_media)
    "entertainment", "娱乐", "娛樂" -> stringResource(R.string.maple_plugin_settings_category_entertainment)
    "other", "其他" -> stringResource(R.string.maple_plugin_settings_category_other)
    else -> category
}
