package io.github.mangi.eta.ui.screens.plugins

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.ui.draw.rotate
import io.github.mangi.eta.ui.components.maple.MapleMotion
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginJob
import io.github.mangi.eta.agent.plugin.PluginOffer
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.plugin.LocalPluginOpen
import io.github.mangi.eta.ui.components.plugin.PluginBadge
import io.github.mangi.eta.ui.components.plugin.pluginLabel
import io.github.mangi.eta.ui.components.plugin.pluginTargetIcon
import io.github.mangi.eta.ui.components.plugin.pluginPanels
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.account.rememberRetained
import io.github.mangi.eta.ui.screens.settings.theme.rememberThemeSheetMaxHeight
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The list and existing detail routes share one live, application-store-backed panel. */
@Composable
internal fun PluginDetailSheet(name: String?, onDismiss: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    val shownName = rememberRetained(name)
    val context = LocalContext.current
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val installedLoading by PluginStore.loading.collectAsStateWithLifecycle()
    val offers by PluginStore.market.collectAsStateWithLifecycle()
    val jobs by PluginStore.jobs.collectAsStateWithLifecycle()
    val marketLoading by PluginStore.marketLoading.collectAsStateWithLifecycle()
    val marketError by PluginStore.marketError.collectAsStateWithLifecycle()
    val entry = installed.firstOrNull { it.name == shownName }
    val offer = offers.firstOrNull { it.name == shownName && (entry == null || entry.installedFrom == it.marketSource) }
    val job = shownName?.let(jobs::get)
    val hasTask = job?.showTask == true
    val title = entry?.title ?: offer?.title ?: shownName.orEmpty()
    val description = entry?.description?.ifBlank { null } ?: offer?.description.orEmpty()
    val panels = pluginPanels(listOfNotNull(entry), "plugin")
    val open = LocalPluginOpen.current
    val uriHandler = LocalUriHandler.current
    val maxHeight = rememberThemeSheetMaxHeight()
    var linkError by remember(shownName) { mutableStateOf<String?>(null) }
    var removing by remember(shownName) { mutableStateOf(false) }
    var pendingInstall by remember(shownName) { mutableStateOf<PluginInstallRequest?>(null) }
    LaunchedEffect(context.applicationContext, shownName) {
        if (shownName != null) {
            PluginStore.initialize(context.applicationContext)
            if (PluginStore.market.value.isEmpty()) PluginStore.refreshMarket()
        }
    }

    GlassBottomSheet(
        show = name != null,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.maple_plugin_settings_details),
        onDismissRequest = onDismiss,
        insideMargin = DpSize.Zero,
    ) { contentPadding ->
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight)
                .padding(top = contentPadding.calculateTopPadding())
                .navigationBarsPadding()
                .testTag("plugin_detail_sheet"),
        ) {
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            ) {
                if (entry == null && offer == null) {
                    when {
                        installedLoading || marketLoading -> MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                        marketError != null -> SettingsGroupCard {
                            MapleErrorState(message = marketError.orEmpty())
                            MapleSecondaryButton(
                                text = stringResource(R.string.maple_plugin_settings_retry),
                                modifier = Modifier.padding(MapleDimens.CardContentPadding),
                                onClick = PluginStore::refreshMarket,
                            )
                        }
                        else -> ListEmptyState(title = stringResource(R.string.maple_plugin_settings_missing))
                    }
                } else {
                    PluginDetailOverview(shownName, title, description, entry, offer, job)
                    if (offer != null && offer.version != entry?.version && !hasTask) {
                        SettingsGroupCard {
                            if (!offer.compatible) {
                                MapleInlineError(message = offer.reason ?: stringResource(R.string.maple_plugin_settings_requirements_unmet))
                            } else {
                                MaplePrimaryButton(
                                    text = pluginInstallLabel(offer, entry),
                                    modifier = Modifier.padding(MapleDimens.CardContentPadding),
                                    onClick = { pendingInstall = PluginInstallRequest(offer = offer) },
                                )
                            }
                        }
                    }
                    MapleExpand(visible = hasTask) {
                        if (job != null) SettingsGroupCard { PluginJobContent(job) }
                    }
                    if (panels.isNotEmpty()) {
                        SettingsGroupCard {
                            panels.forEach { target ->
                                MapleArrowPreference(
                                    title = pluginLabel(target.item),
                                    icon = pluginTargetIcon(target) ?: Icons.Rounded.Dashboard,
                                    onClick = {
                                        onDismiss()
                                        open(target)
                                    },
                                )
                            }
                        }
                    }
                    if (entry != null || job != null || !offer?.homepage.isNullOrBlank()) {
                        SettingsGroupCard {
                            if (entry != null) {
                                if (hasPluginConfigFields(entry.schema, entry.config)) {
                                    MapleArrowPreference(
                                        title = stringResource(R.string.maple_plugin_settings_config),
                                        icon = Icons.Rounded.Settings,
                                        enabled = job?.running != true,
                                        onClick = { onNavigate(AppRoute.PluginConfig(entry.name)) },
                                    )
                                }
                                MapleActionRow(
                                    text = stringResource(R.string.maple_plugin_settings_restart),
                                    icon = Icons.Rounded.Refresh,
                                    enabled = entry.enabled && job?.running != true,
                                    onClick = { PluginStore.restart(entry.name) },
                                )
                            }
                            if (entry != null || job != null) {
                                MapleArrowPreference(
                                    title = stringResource(R.string.maple_plugin_settings_logs),
                                    icon = Icons.AutoMirrored.Rounded.Article,
                                    onClick = { shownName?.let { onNavigate(AppRoute.PluginLogs(it)) } },
                                )
                            }
                            if (!offer?.homepage.isNullOrBlank()) {
                                MapleArrowPreference(
                                    title = stringResource(R.string.maple_plugin_settings_homepage),
                                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                    onClick = {
                                        runCatching { uriHandler.openUri(offer.homepage) }
                                            .onFailure { linkError = it.message ?: it.javaClass.simpleName }
                                    },
                                )
                                MapleInlineError(message = linkError)
                            }
                        }
                    }
                    if (entry != null) PluginDetailFeatures(entry)
                }
            }
            if (entry != null) {
                Button(
                    onClick = rememberHapticClick { removing = true },
                    enabled = job?.running != true,
                    cornerRadius = MapleDimens.GroupSpacing,
                    minHeight = MapleDimens.CommandRowHeight,
                    colors = ButtonDefaults.buttonColors(
                        color = MiuixTheme.colorScheme.surfaceContainer,
                        contentColor = MiuixTheme.colorScheme.error,
                    ),
                    modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding)
                        .padding(top = MapleDimens.PageTopSpacing, bottom = MapleDimens.CardContentPadding)
                        .fillMaxWidth()
                        .squircleBorder(MapleDimens.PageTopSpacing / 8, MiuixTheme.colorScheme.error.copy(alpha = 0.24f), MapleDimens.GroupSpacing)
                        .testTag("plugin_uninstall"),
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(MapleDimens.ButtonIconSize))
                    Spacer(Modifier.width(MapleDimens.IconEndPadding))
                    Text(stringResource(R.string.maple_plugin_settings_remove), style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
    PluginInstallDialog(pendingInstall) { pendingInstall = null }
    GlassDialog(
        show = removing,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_plugin_settings_remove_title, title),
        summary = stringResource(R.string.maple_plugin_settings_remove_summary),
        onDismissRequest = { removing = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_plugin_settings_remove),
            destructive = true,
            onCancel = { removing = false },
            onConfirm = {
                removing = false
                shownName?.let(PluginStore::remove)
                onDismiss()
            },
        )
    }
}

@Composable
internal fun PluginDetailOverview(
    shownName: String?,
    title: String,
    description: String,
    entry: PluginEntry?,
    offer: PluginOffer?,
    job: PluginJob?,
) {
    var descriptionExpanded by remember(shownName) { mutableStateOf(false) }
    var descriptionOverflow by remember(shownName, description) { mutableStateOf(false) }
    SettingsGroupCard {
        BasicComponent(startAction = { PluginBadge(shownName.orEmpty(), title, entry?.packageIcon, offer?.icon, MapleDimens.ButtonHeight) }) {
            Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            Text(
                text = shownName.orEmpty(),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (description.isNotBlank()) {
            Text(
                text = description,
                style = MiuixTheme.textStyles.footnote1,
                lineHeight = MiuixTheme.textStyles.footnote1.fontSize * 1.45f,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!descriptionExpanded) descriptionOverflow = it.hasVisualOverflow },
                modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding)
                    .padding(bottom = MapleDimens.PageTopSpacing)
                    .mapleAnimateContentSize(),
            )
            if (descriptionOverflow) {
                MapleInlineButton(
                    text = stringResource(if (descriptionExpanded) R.string.maple_plugin_settings_description_collapse else R.string.maple_plugin_settings_description_expand),
                    modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding)
                        .padding(bottom = MapleDimens.PageTopSpacing),
                    onClick = { descriptionExpanded = !descriptionExpanded },
                )
            }
        }
        if (entry != null) {
            SwitchPreference(
                title = stringResource(R.string.maple_plugin_settings_enabled),
                startAction = { SettingsIcon(Icons.Rounded.PowerSettingsNew) },
                checked = entry.enabled,
                enabled = job?.running != true,
                onCheckedChange = { PluginStore.setEnabled(entry.name, it) },
            )
        }
        PluginDetailValue(R.string.maple_plugin_settings_version, entry?.version ?: offer?.version.orEmpty())
        if (entry != null) {
            PluginDetailValue(R.string.maple_plugin_settings_source,
                entry.installedFrom?.let { pluginMarketSourceLabel(it) } ?: stringResource(R.string.maple_plugin_local_archive))
            BasicComponent(
                title = stringResource(R.string.maple_plugin_settings_state),
                endActions = { PluginStatus(entry) },
            )
            MapleInlineError(message = entry.error?.takeIf { it != job?.error })
        }
        if (!offer?.category.isNullOrBlank()) {
            PluginDetailValue(R.string.maple_plugin_settings_category, pluginCategoryLabel(offer.category))
        }
        val selection by WorkspaceSelectionStore.state.collectAsStateWithLifecycle()
        if (entry?.supportsProject == true) {
            val folder = selection.current
            val label = if (selection.isDefault) stringResource(R.string.maple_home_workspace_default) else folder.displayName
            val checked = entry.projectPath == folder.path
            SwitchPreference(
                title = stringResource(if (entry.supportsTranscriptPreview) R.string.maple_plugin_transcript_access
                    else R.string.maple_plugin_project_access, label),
                summary = stringResource(when {
                    selection.unavailable != null -> R.string.maple_plugin_project_unavailable
                    entry.supportsTranscriptPreview -> R.string.maple_plugin_transcript_scope
                    else -> R.string.maple_plugin_project_scope
                }),
                checked = checked,
                enabled = job?.running != true && (checked || selection.unavailable == null && folder.path.isNotEmpty()),
                onCheckedChange = { PluginStore.setProjectAccess(entry, folder.path, it) },
            )
        }
        if (entry != null && entry.registeredSwitches().isNotEmpty()) {
            Spacer(Modifier.height(MapleDimens.PageTopSpacing))
            entry.registeredSwitches().forEach { surface ->
                SwitchPreference(
                    title = stringResource(if (surface == "modelText" && entry.supportsDraftRewrite)
                        R.string.maple_plugin_rewrite_title else pluginSurfaceTitle(surface)),
                    summary = when (surface) {
                        "systemPrompt" -> stringResource(R.string.maple_plugin_prompt_scope, entry.registeredPrompts)
                        "skills" -> stringResource(R.string.maple_plugin_skills_scope, entry.registeredSkills)
                        "fileGuard" -> stringResource(R.string.maple_plugin_file_guard_scope, entry.registeredToolGuards)
                        "modelText" -> stringResource(if (entry.supportsDraftRewrite)
                            R.string.maple_plugin_rewrite_scope else R.string.maple_plugin_model_text_scope)
                        "sessionDirectory" -> stringResource(R.string.maple_plugin_session_directory_scope)
                        "pluginCatalog" -> stringResource(R.string.maple_plugin_catalog_scope)
                        "transcriptImport" -> stringResource(R.string.maple_plugin_transcript_import_scope)
                        else -> null
                    },
                    startAction = { SettingsIcon(pluginSurfaceIcon(surface)) },
                    checked = entry.isSurfaceEnabled(surface),
                    enabled = job?.running != true && (surface != "transcriptImport" || entry.transcriptImportEnabled ||
                        selection.unavailable == null && entry.projectPath == selection.current.path),
                    modifier = Modifier.testTag("plugin_surface:$surface"),
                    onCheckedChange = { PluginStore.setSurfaceEnabled(entry, surface, it) },
                )
            }
        }
    }
}

@Composable
internal fun PluginDetailFeatures(entry: PluginEntry) {
    if (entry.issues.isNotEmpty()) {
        val details = entry.issues.map { issue ->
            when {
                issue == "Unsupported injected services: webServer" ||
                    issue == "Web client contributions require the original web host" ->
                    stringResource(R.string.maple_plugin_web_only)
                issue.startsWith("Unsupported injected services: ") || issue.startsWith("Unsupported plugin services: ") ->
                    stringResource(R.string.maple_plugin_missing_services, issue.substringAfter(": "))
                else -> issue
            }
        }.distinct()
        SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.maple_plugin_settings_issues),
                summary = details.joinToString("\n"),
                startAction = { SettingsIcon(Icons.Rounded.Info) },
            )
        }
    }
    if (entry.tools.isNotEmpty()) {
        var expanded by remember(entry.name) { mutableStateOf(false) }
        SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.maple_plugin_settings_tools),
                endActions = {
                    Text(stringResource(R.string.maple_plugin_tools_count, entry.tools.size),
                        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Spacer(Modifier.width(MapleDimens.IconEndPadding))
                    Icon(Icons.Rounded.ExpandMore, null, Modifier.size(MapleDimens.ButtonIconSize).rotate(
                        animateFloatAsState(if (expanded) 180f else 0f, MapleMotion.spatial(), label = "pluginTools").value))
                },
                onClick = rememberHapticClick { expanded = !expanded },
            )
            MapleExpand(visible = expanded) {
                Column {
                    entry.tools.forEach { tool ->
                        val function = tool.optJSONObject("function") ?: tool
                        BasicComponent(title = function.optString("name"), summary = function.optString("description").ifBlank { null })
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDetailValue(@StringRes titleRes: Int, value: String) {
    BasicComponent(
        title = stringResource(titleRes),
        endActions = {
            Text(
                text = value,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

private fun hasPluginConfigFields(schema: JSONObject, config: JSONObject): Boolean {
    val properties = schema.optJSONObject("properties")
    val keys = properties?.keys()?.asSequence() ?: config.keys().asSequence()
    return keys.any { key ->
        val spec = properties?.optJSONObject(key)
        spec == null || spec.optJSONObject("properties") == null || hasPluginConfigFields(spec, config.optJSONObject(key) ?: JSONObject())
    }
}

@StringRes
private fun pluginSurfaceTitle(surface: String): Int = when (surface) {
    "composer.actions" -> R.string.maple_plugin_settings_surface_composer_actions
    "message.actions" -> R.string.maple_plugin_settings_surface_message_actions
    "composer.strip" -> R.string.maple_plugin_settings_surface_composer_strip
    "composer.banner" -> R.string.maple_plugin_settings_surface_composer_banner
    "panels" -> R.string.maple_plugin_settings_surface_panels
    "composer.tools" -> R.string.maple_plugin_settings_surface_composer_tools
    "session.actions" -> R.string.maple_plugin_settings_surface_session_actions
    "turn.note" -> R.string.maple_plugin_settings_surface_turn_note
    "settings.items" -> R.string.maple_plugin_settings_surface_settings_items
    "chat.header.actions" -> R.string.maple_plugin_settings_surface_chat_header_actions
    "emptyState.starters" -> R.string.maple_plugin_settings_surface_empty_state_starters
    "quickPanel.entries" -> R.string.maple_plugin_settings_surface_quick_panel_entries
    "drawer.shortcuts" -> R.string.maple_plugin_settings_surface_drawer_shortcuts
    "drawer.sessionBadge" -> R.string.maple_plugin_settings_surface_drawer_session_badge
    "overview.cards" -> R.string.maple_plugin_settings_surface_overview_cards
    "files.actions" -> R.string.maple_plugin_settings_surface_files_actions
    "diff.actions" -> R.string.maple_plugin_settings_surface_diff_actions
    "artifacts.actions" -> R.string.maple_plugin_settings_surface_artifacts_actions
    "terminal.toolbar" -> R.string.maple_plugin_settings_surface_terminal_toolbar
    "composer.commands" -> R.string.maple_plugin_settings_surface_composer_commands
    "composer.mentions" -> R.string.maple_plugin_settings_surface_composer_mentions
    "message.fences" -> R.string.maple_plugin_settings_surface_message_fences
    "composer.docks" -> R.string.maple_plugin_settings_surface_composer_docks
    "themes" -> R.string.maple_plugin_settings_surface_themes
    "systemPrompt" -> R.string.maple_plugin_prompt_title
    "skills" -> R.string.maple_plugin_skills_title
    "fileGuard" -> R.string.maple_plugin_file_guard_title
    "modelText" -> R.string.maple_plugin_model_text_title
    "sessionDirectory" -> R.string.maple_plugin_session_directory_title
    "pluginCatalog" -> R.string.maple_plugin_catalog_title
    "transcriptImport" -> R.string.maple_plugin_transcript_import_title
    "canvases" -> R.string.maple_plugin_settings_surface_canvases
    else -> R.string.maple_plugin_settings_surface_other
}

private fun pluginSurfaceIcon(surface: String): ImageVector = when (surface) {
    "message.actions" -> Icons.Rounded.ChatBubbleOutline
    "composer.strip", "composer.banner" -> Icons.Rounded.Info
    "panels", "overview.cards", "canvases" -> Icons.Rounded.Dashboard
    "composer.tools", "quickPanel.entries" -> Icons.Rounded.Add
    "session.actions", "chat.header.actions" -> Icons.Rounded.MoreHoriz
    "turn.note", "systemPrompt", "skills", "modelText" -> Icons.AutoMirrored.Rounded.Article
    "settings.items", "themes" -> Icons.Rounded.Settings
    "fileGuard", "sessionDirectory", "pluginCatalog", "transcriptImport" -> Icons.Rounded.Shield
    else -> Icons.Rounded.Extension
}
