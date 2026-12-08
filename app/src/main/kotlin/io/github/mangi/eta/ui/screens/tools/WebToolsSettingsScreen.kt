package io.github.mangi.eta.ui.screens.tools

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.WebHttpMethod
import io.github.mangi.eta.data.model.WebToolBackend
import io.github.mangi.eta.ui.components.FooterHint
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SettingsTextField
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.StatusSuccess
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.rememberUnsavedChangesBack
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun WebToolsSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { WebToolsSettingsStore(context, scope) }
    val settings = store.settings
    val usesDeepSeek = settings.searchBackend == WebToolBackend.DEEPSEEK ||
        settings.fetchBackend == WebToolBackend.DEEPSEEK
    val usesRemote = settings.searchBackend != WebToolBackend.BUILTIN ||
        settings.fetchBackend != WebToolBackend.BUILTIN
    val searchBackendLabels = WebToolBackend.entries.map { it.searchLabel() }
    val fetchBackendLabels = WebToolBackend.entries.map { it.fetchLabel() }
    val guardedBack = rememberUnsavedChangesBack(
        dirty = store.dirty,
        onBack = onBack,
        onSave = { onSaved -> store.save(onSaved) },
        saving = store.saving,
    )

    ScaffoldPage(
        title = stringResource(R.string.web_tools_settings_title),
        onBack = guardedBack,
        modifier = Modifier.imePadding(),
    ) {
        if (!store.loaded) {
            item(key = "loading") {
                Box(modifier = mapleAnimateItem()) { WebToolsLoadingState(store.message) }
            }
            return@ScaffoldPage
        }
        item(key = "service") {
            Column(modifier = mapleAnimateItem()) {
                SmallTitle(stringResource(R.string.web_tools_group_service))
                SettingsGroupCard {
                    val backdrop = currentGlassOverlayBackdrop()
                    GlassDropdownPreference(
                        title = stringResource(R.string.web_tools_search_service),
                        items = searchBackendLabels,
                        selectedIndex = settings.searchBackend.ordinal,
                        backdrop = backdrop,
                        onSelectedIndexChange = { index ->
                            WebToolBackend.entries.getOrNull(index)?.let {
                                store.edit(settings.copy(searchBackend = it))
                            }
                        },
                    )
                    GlassDropdownPreference(
                        title = stringResource(R.string.web_tools_fetch_service),
                        items = fetchBackendLabels,
                        selectedIndex = settings.fetchBackend.ordinal,
                        backdrop = backdrop,
                        onSelectedIndexChange = { index ->
                            WebToolBackend.entries.getOrNull(index)?.let {
                                store.edit(settings.copy(fetchBackend = it))
                            }
                        },
                    )
                }
                if (usesRemote) {
                    WebToolsNote(stringResource(R.string.web_tools_overview_remote_note))
                }
            }
        }
        if (usesDeepSeek) {
            item(key = "deepseek") {
                Box(modifier = mapleAnimateItem()) { DeepSeekWebSection(store) }
            }
        }
        if (settings.searchBackend == WebToolBackend.CUSTOM) {
            item(key = "custom_search") {
                Box(modifier = mapleAnimateItem()) { CustomSearchSection(store) }
            }
        }
        if (settings.fetchBackend == WebToolBackend.CUSTOM) {
            item(key = "custom_fetch") {
                Box(modifier = mapleAnimateItem()) { CustomFetchSection(store) }
            }
        }
        item(key = "browser_session") {
            Box(modifier = mapleAnimateItem()) { BrowserSessionResetSection() }
        }
        item(key = "save") {
            Box(modifier = mapleAnimateItem()) { WebToolsSaveBlock(store) }
        }
    }
}

@Composable
private fun DeepSeekWebSection(store: WebToolsSettingsStore) {
    val settings = store.settings
    val credentials = store.credentials
    var advanced by rememberSaveable { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (advanced) 180f else 0f,
        animationSpec = MapleMotion.standard(),
        label = "web_tools_chevron",
    )
    val linked = store.hasProviderDeepSeekKey && credentials.deepSeekApiKey.isBlank()

    Column {
        WebSectionGroup(title = stringResource(R.string.web_tools_backend_deepseek)) {
            WebToolsFieldColumn {
                SettingsTextField(
                    label = if (store.hasProviderDeepSeekKey) {
                        stringResource(R.string.web_tools_api_key_optional)
                    } else {
                        "API Key"
                    },
                    value = credentials.deepSeekApiKey,
                    secret = true,
                    onChange = { store.editCredentials(credentials.copy(deepSeekApiKey = it.trim())) },
                )
            }
            ExpandableHeaderRow(
                title = stringResource(R.string.speech_advanced),
                expanded = advanced,
                chevronRotation = chevronRotation,
                onClick = { advanced = !advanced },
            )
            MapleExpand(visible = advanced) {
                WebToolsFieldColumn {
                    SettingsTextField(
                        label = "Base URL",
                        value = settings.deepSeek.baseUrl,
                        onChange = {
                            store.edit(settings.copy(deepSeek = settings.deepSeek.copy(baseUrl = it.trim())))
                        },
                    )
                }
            }
        }
        WebToolsNote(
            stringResource(
                if (linked) R.string.web_tools_deepseek_linked_note
                else R.string.web_tools_deepseek_note,
            ),
        )
    }
}

@Composable
private fun CustomSearchSection(store: WebToolsSettingsStore) {
    val settings = store.settings
    val config = settings.customSearch
    val credentials = store.credentials
    var advanced by rememberSaveable { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (advanced) 180f else 0f,
        animationSpec = MapleMotion.standard(),
        label = "web_tools_chevron",
    )

    Column {
        WebSectionGroup(title = stringResource(R.string.web_tools_group_custom_search)) {
            GlassDropdownPreference(
                title = stringResource(R.string.web_tools_http_method),
                items = WebHttpMethod.entries.map { it.name },
                selectedIndex = config.method.ordinal,
                backdrop = currentGlassOverlayBackdrop(),
                onSelectedIndexChange = { index ->
                    WebHttpMethod.entries.getOrNull(index)?.let {
                        store.edit(settings.copy(customSearch = config.copy(method = it)))
                    }
                },
            )
            WebToolsFieldColumn {
                SettingsTextField(
                    label = stringResource(R.string.web_tools_endpoint_url),
                    value = config.url,
                    onChange = { store.edit(settings.copy(customSearch = config.copy(url = it.trim()))) },
                )
                SettingsTextField(
                    label = stringResource(R.string.web_tools_api_key_optional),
                    value = credentials.customSearchApiKey,
                    secret = true,
                    onChange = { store.editCredentials(credentials.copy(customSearchApiKey = it.trim())) },
                )
            }
            ExpandableHeaderRow(
                title = stringResource(R.string.web_tools_mapping_and_template),
                expanded = advanced,
                chevronRotation = chevronRotation,
                onClick = { advanced = !advanced },
            )
            MapleExpand(visible = advanced) {
                WebToolsFieldColumn {
                    if (config.method == WebHttpMethod.POST) {
                        SettingsTextField(
                            label = stringResource(R.string.web_tools_body_template),
                            value = config.bodyTemplate,
                            singleLine = false,
                            onChange = {
                                store.edit(settings.copy(customSearch = config.copy(bodyTemplate = it)))
                            },
                        )
                    }
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_results_path),
                        value = config.resultsPath,
                        onChange = {
                            store.edit(settings.copy(customSearch = config.copy(resultsPath = it.trim())))
                        },
                    )
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_title_field),
                        value = config.titleField,
                        onChange = {
                            store.edit(settings.copy(customSearch = config.copy(titleField = it.trim())))
                        },
                    )
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_url_field),
                        value = config.urlField,
                        onChange = {
                            store.edit(settings.copy(customSearch = config.copy(urlField = it.trim())))
                        },
                    )
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_snippet_field),
                        value = config.snippetField,
                        onChange = {
                            store.edit(settings.copy(customSearch = config.copy(snippetField = it.trim())))
                        },
                    )
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_custom_headers),
                        value = config.headersText,
                        singleLine = false,
                        onChange = {
                            store.edit(settings.copy(customSearch = config.copy(headersText = it)))
                        },
                    )
                }
            }
        }
        WebToolsNote(stringResource(R.string.web_tools_custom_search_note))
    }
}

@Composable
private fun CustomFetchSection(store: WebToolsSettingsStore) {
    val settings = store.settings
    val config = settings.customFetch
    val credentials = store.credentials
    var advanced by rememberSaveable { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (advanced) 180f else 0f,
        animationSpec = MapleMotion.standard(),
        label = "web_tools_chevron",
    )

    Column {
        WebSectionGroup(title = stringResource(R.string.web_tools_group_custom_fetch)) {
            GlassDropdownPreference(
                title = stringResource(R.string.web_tools_http_method),
                items = WebHttpMethod.entries.map { it.name },
                selectedIndex = config.method.ordinal,
                backdrop = currentGlassOverlayBackdrop(),
                onSelectedIndexChange = { index ->
                    WebHttpMethod.entries.getOrNull(index)?.let {
                        store.edit(settings.copy(customFetch = config.copy(method = it)))
                    }
                },
            )
            WebToolsFieldColumn {
                SettingsTextField(
                    label = stringResource(R.string.web_tools_endpoint_url),
                    value = config.url,
                    onChange = { store.edit(settings.copy(customFetch = config.copy(url = it.trim()))) },
                )
                SettingsTextField(
                    label = stringResource(R.string.web_tools_api_key_optional),
                    value = credentials.customFetchApiKey,
                    secret = true,
                    onChange = { store.editCredentials(credentials.copy(customFetchApiKey = it.trim())) },
                )
            }
            ExpandableHeaderRow(
                title = stringResource(R.string.web_tools_mapping_and_template),
                expanded = advanced,
                chevronRotation = chevronRotation,
                onClick = { advanced = !advanced },
            )
            MapleExpand(visible = advanced) {
                WebToolsFieldColumn {
                    if (config.method == WebHttpMethod.POST) {
                        SettingsTextField(
                            label = stringResource(R.string.web_tools_body_template),
                            value = config.bodyTemplate,
                            singleLine = false,
                            onChange = {
                                store.edit(settings.copy(customFetch = config.copy(bodyTemplate = it)))
                            },
                        )
                    }
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_content_field),
                        value = config.contentField,
                        onChange = {
                            store.edit(settings.copy(customFetch = config.copy(contentField = it.trim())))
                        },
                    )
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_title_field),
                        value = config.titleField,
                        onChange = {
                            store.edit(settings.copy(customFetch = config.copy(titleField = it.trim())))
                        },
                    )
                    SettingsTextField(
                        label = stringResource(R.string.web_tools_custom_headers),
                        value = config.headersText,
                        singleLine = false,
                        onChange = {
                            store.edit(settings.copy(customFetch = config.copy(headersText = it)))
                        },
                    )
                }
            }
        }
        WebToolsNote(stringResource(R.string.web_tools_custom_fetch_note))
    }
}

@Composable
private fun WebSectionGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    SmallTitle(title)
    SettingsGroupCard(content = content)
}

@Composable
private fun ExpandableHeaderRow(
    title: String,
    expanded: Boolean,
    chevronRotation: Float,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        endActions = {
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.speech_collapse else R.string.speech_expand,
                ),
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                modifier = Modifier.rotate(chevronRotation),
            )
        },
        onClick = rememberHapticClick(onClick),
    )
}

@Composable
private fun WebToolBackend.searchLabel(): String = when (this) {
    WebToolBackend.BUILTIN -> "DuckDuckGo"
    WebToolBackend.DEEPSEEK -> stringResource(R.string.web_tools_backend_deepseek)
    WebToolBackend.CUSTOM -> stringResource(R.string.web_tools_backend_custom)
}

@Composable
private fun WebToolBackend.fetchLabel(): String = stringResource(
    when (this) {
        WebToolBackend.BUILTIN -> R.string.web_tools_backend_builtin
        WebToolBackend.DEEPSEEK -> R.string.web_tools_backend_deepseek
        WebToolBackend.CUSTOM -> R.string.web_tools_backend_custom
    },
)

@Composable
private fun WebToolsNote(text: String, modifier: Modifier = Modifier) {
    FooterHint(text = text, modifier = modifier)
}

@Composable
private fun WebToolsLoadingState(failure: String?) {
    // 读取只在进入页面时发起一次，失败后没有可重试的入口，因此错误态不带动作按钮。
    MapleCrossfade(state = failure, transform = MapleMotion.StateSwap) { message ->
        if (message != null) {
            MapleErrorState(message = message)
        } else {
            MapleLoadingState(text = stringResource(R.string.maple_state_loading))
        }
    }
}

@Composable
private fun WebToolsFieldColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun WebToolsSaveBlock(store: WebToolsSettingsStore) {
    val haptics = rememberMapleHaptics()
    // 保存结束（saving 由真变假）时按结果给出确认或拒绝触感；消息与成败标记在此之前已写好。
    var wasSaving by remember { mutableStateOf(false) }
    LaunchedEffect(store.saving) {
        if (wasSaving && !store.saving) {
            if (store.messageIsError) haptics.reject() else haptics.confirm()
        }
        wasSaving = store.saving
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MaplePrimaryButton(
            text = stringResource(R.string.speech_save),
            enabled = store.loaded,
            loading = store.saving,
            modifier = Modifier.fillMaxWidth(),
            onClick = store::save,
        )
        MapleCrossfade(
            state = store.message to store.messageIsError,
            contentAlignment = Alignment.Center,
        ) { (message, isError) ->
            if (message != null) {
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (isError) StatusError else StatusSuccess,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}
