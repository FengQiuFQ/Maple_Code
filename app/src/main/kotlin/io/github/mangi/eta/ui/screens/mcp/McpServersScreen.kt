package io.github.mangi.eta.ui.screens.mcp

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.mcp.McpConnectionStatus
import io.github.mangi.eta.agent.mcp.BuiltinReaMcp
import io.github.mangi.eta.agent.mcp.McpConnectionStatusStore
import io.github.mangi.eta.agent.mcp.McpServerManager
import io.github.mangi.eta.agent.mcp.McpStdioConfigs
import io.github.mangi.eta.agent.mcp.McpStdioProcessPool
import io.github.mangi.eta.agent.mcp.validateMcpEndpoint
import io.github.mangi.eta.data.model.McpAuthorizationType
import io.github.mangi.eta.data.model.McpDiscoveryTruncation
import io.github.mangi.eta.data.model.McpProtocolMode
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import io.github.mangi.eta.data.model.McpTransport
import io.github.mangi.eta.data.repository.McpServerRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SecureTextField
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.glassOverlayTextFieldColors
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.markdown.StaticMarkdown
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.tools.GroupBatchTogglePill
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.icon.glass.Refresh
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun McpServersScreen(
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val serversFlow = remember { McpServerRepository.serversFlow() }
    val loadedServers by serversFlow.collectAsStateWithLifecycle(initialValue = null)
    val servers = loadedServers.orEmpty()
    var showAdd by remember { mutableStateOf(false) }
    val nameState = remember { TextFieldState() }
    val urlState = remember { TextFieldState() }
    val tokenState = remember { TextFieldState() }
    val commandState = remember { TextFieldState() }
    val argsState = remember { TextFieldState() }
    val envState = remember { TextFieldState() }
    val directoryState = remember { TextFieldState() }
    var transportIndex by remember { mutableStateOf(0) }
    val stdioSelected = transportIndex == 1
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val haptics = rememberMapleHaptics()
    val connectionStatuses by McpConnectionStatusStore.statuses.collectAsStateWithLifecycle()

    val totalTools = servers.sumOf { it.tools.size }
    val totalEnabledTools = servers.sumOf { server ->
        server.tools.count { it.name in server.enabledToolNames }
    }
    val allServersToolsEnabled = totalTools > 0 && totalEnabledTools == totalTools
    val onToggleAllServersTools: () -> Unit = {
        val target = !allServersToolsEnabled
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    McpServerRepository.setAllServersToolsEnabled(target)
                }
            }.onFailure { failure ->
                Toast.makeText(
                    context,
                    failure.message ?: resources.getString(R.string.settings_write_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val onConfirmAdd: () -> Unit = {
        val normalizedName = nameState.text.toString().trim()
        val normalizedUrl = urlState.text.toString().trim()
        val token = if (stdioSelected) "" else tokenState.text.toString()
        val stdioDraft = if (stdioSelected) {
            readStdioDraft(
                resources = resources,
                command = commandState.text.toString(),
                args = argsState.text.toString(),
                env = envState.text.toString(),
                directory = directoryState.text.toString(),
            )
        } else {
            null
        }
        error = when {
            normalizedName.isBlank() -> resources.getString(R.string.mcp_name_required)
            stdioDraft is StdioDraft.Invalid -> stdioDraft.message
            stdioSelected -> null
            else -> runCatching { validateMcpEndpoint(normalizedUrl) }
                .exceptionOrNull()?.message
        }
        if (error != null) haptics.reject()
        if (error == null) {
            scope.launch {
                working = true
                // 先定下 id：连接状态与 stdio 进程从发现阶段起就挂在这个服务器上。
                val draft = McpServerSetting(
                    id = UUID.randomUUID().toString(),
                    name = normalizedName,
                    url = if (stdioSelected) "" else normalizedUrl,
                    protocolMode = McpProtocolMode.AUTO,
                    authorizationType = if (token.isBlank()) {
                        McpAuthorizationType.NONE
                    } else {
                        McpAuthorizationType.BEARER
                    },
                    transport = when (transportIndex) { 1 -> McpTransport.STDIO; 2 -> McpTransport.SSE; else -> McpTransport.HTTP },
                    stdio = (stdioDraft as? StdioDraft.Valid)?.config,
                )
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val discovered = McpServerManager.discover(draft, token)
                        McpServerRepository.add(discovered, token)
                    }.onFailure {
                        // 没有保存的草稿不留进程与状态。
                        McpStdioProcessPool.forget(draft.id)
                    }
                }
                working = false
                result.onSuccess {
                    haptics.confirm()
                    showAdd = false
                    nameState.clearText()
                    urlState.clearText()
                    tokenState.clearText()
                    commandState.clearText()
                    argsState.clearText()
                    envState.clearText()
                    directoryState.clearText()
                    error = null
                    val messageRes = if (it.toolsTruncationReason != null) {
                        R.string.mcp_server_added_truncated
                    } else {
                        R.string.mcp_server_added
                    }
                    Toast.makeText(
                        context,
                        resources.getString(messageRes, it.tools.size),
                        Toast.LENGTH_SHORT,
                    ).show()
                }.onFailure {
                    haptics.reject()
                    error = mcpFailureMessage(it, resources.getString(R.string.mcp_connection_failed))
                }
            }
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.route_mcp_servers),
        onBack = onBack,
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Glass.Add,
                contentDescription = stringResource(R.string.mcp_add_server),
                onClick = { showAdd = true },
            )
        },
        overlay = {
            GlassDialog(
                show = showAdd,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.mcp_add_server),
                onDismissRequest = { if (!working) showAdd = false },
            ) {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        TabRowWithContour(
                            tabs = listOf(
                                stringResource(R.string.maple_mcp_transport_http),
                                stringResource(R.string.maple_mcp_transport_stdio),
                                stringResource(R.string.maple_mcp_transport_sse),
                            ),
                            selectedTabIndex = transportIndex,
                            onTabSelected = { index ->
                                if (!working && index != transportIndex) {
                                    haptics.step()
                                    transportIndex = index
                                    error = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassTextField(
                            state = nameState,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            label = stringResource(R.string.mcp_server_name),
                            enabled = !working,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        MapleExpand(visible = !stdioSelected) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                GlassTextField(
                                    state = urlState,
                                    lineLimits = TextFieldLineLimits.SingleLine,
                                    label = stringResource(R.string.mcp_server_url),
                                    enabled = !working,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                SecureTextField(
                                    state = tokenState,
                                    label = stringResource(R.string.mcp_bearer_optional),
                                    colors = glassOverlayTextFieldColors(),
                                    enabled = !working,
                                    visible = false,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        MapleExpand(visible = stdioSelected) {
                            McpStdioFields(
                                commandState = commandState,
                                argsState = argsState,
                                envState = envState,
                                directoryState = directoryState,
                                enabled = !working,
                            )
                        }
                        MapleInlineError(message = error)
                    }
                    DialogActions(
                        modifier = Modifier.padding(top = 16.dp),
                        confirmText = if (working) {
                            stringResource(R.string.mcp_connecting)
                        } else {
                            stringResource(R.string.mcp_add_server)
                        },
                        confirmEnabled = !working,
                        onCancel = { showAdd = false },
                        onConfirm = onConfirmAdd,
                    )
                }
            }
        },
    ) {
        if (loadedServers != null) {
            settingsGroup(key = "local-mcp-host") {
                ArrowPreference(
                    title = stringResource(R.string.mcp_host_title),
                    summary = stringResource(R.string.mcp_host_entry_summary),
                    onClick = { onNavigate(AppRoute.McpServerHost) },
                )
            }
            settingsGroup(key = "builtin-rea", titleRes = R.string.maple_rea_group) {
                BuiltinReaSetupRow(
                    onNavigate = onNavigate,
                    server = servers.firstOrNull { it.id == BuiltinReaMcp.SERVER_ID },
                )
            }
        }
        item(key = "servers") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    SmallTitle(stringResource(R.string.mcp_configured_servers, servers.size))
                }
                if (totalTools > 0) {
                    GroupBatchTogglePill(
                        allEnabled = allServersToolsEnabled,
                        onToggleAll = onToggleAllServersTools,
                    )
                }
            }
            SettingsGroupCard {
                if (loadedServers == null) {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                } else if (servers.isEmpty()) {
                    ListEmptyState(
                        title = stringResource(R.string.mcp_empty_title),
                        summary = stringResource(R.string.mcp_empty_summary),
                        icon = Icons.Rounded.Hub,
                        action = {
                            TextButton(
                                text = stringResource(R.string.mcp_add_server),
                                onClick = {
                                    haptics.click()
                                    showAdd = true
                                },
                            )
                        },
                    )
                } else {
                    servers.forEach { server ->
                        val summaryRes = if (server.toolsTruncationReason != null) {
                            R.string.mcp_server_row_summary_truncated
                        } else {
                            R.string.mcp_server_row_summary
                        }
                        val status = connectionStatuses[server.id]
                        val toolsSummary = stringResource(summaryRes, server.activeTools.size, server.tools.size)
                        ArrowPreference(
                            title = server.name,
                            summary = if (BuiltinReaMcp.isVirtual(server)) {
                                stringResource(R.string.maple_rea_builtin_summary) + " · " + toolsSummary
                            } else if (server.transport == McpTransport.SSE) {
                                stringResource(R.string.maple_mcp_transport_sse) + " · " + toolsSummary
                            } else if (server.isStdio) {
                                stringResource(R.string.maple_mcp_transport_stdio) + " · " + toolsSummary
                            } else {
                                toolsSummary
                            },
                            endActions = {
                                if (status != null && status != McpConnectionStatus.Idle) {
                                    StatusText(text = status.label(), tone = status.tone)
                                }
                            },
                            onClick = {
                                haptics.click()
                                onNavigate(AppRoute.McpServerDetail(server.id))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun McpServerDetailScreen(
    serverId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val serversFlow = remember { McpServerRepository.serversFlow() }
    val loadedServers by serversFlow.collectAsStateWithLifecycle(initialValue = null)
    val servers = loadedServers.orEmpty()
    val server = servers.firstOrNull { it.id == serverId }
    var working by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showToken by remember { mutableStateOf(false) }
    val tokenState = remember { TextFieldState() }
    var showLaunch by remember { mutableStateOf(false) }
    var launchError by remember { mutableStateOf<String?>(null) }
    val commandState = remember { TextFieldState() }
    val argsState = remember { TextFieldState() }
    val envState = remember { TextFieldState() }
    val directoryState = remember { TextFieldState() }
    val haptics = rememberMapleHaptics()

    var optimisticServerEnabled by remember(server?.id, server?.enabled) {
        mutableStateOf(server?.enabled ?: true)
    }
    var optimisticEnabledTools by remember(server?.id, server?.enabledToolNames) {
        mutableStateOf(server?.enabledToolNames.orEmpty())
    }

    val onToggleServerEnabled: (Boolean) -> Unit = { enabled ->
        val current = server
        if (current != null) {
            val previous = optimisticServerEnabled
            optimisticServerEnabled = enabled
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        McpServerRepository.update(current.copy(enabled = enabled))
                        // 停用的 stdio 服务器不再占着进程。
                        if (!enabled && current.isStdio) McpStdioProcessPool.stop(current.id)
                    }
                }.onFailure { failure ->
                    optimisticServerEnabled = previous
                    Toast.makeText(
                        context,
                        failure.message ?: resources.getString(R.string.settings_write_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    val onToggleTool: (McpToolDefinition, Boolean) -> Unit = { tool, enabled ->
        val previous = optimisticEnabledTools
        optimisticEnabledTools = previous.toMutableSet().apply {
            if (enabled) add(tool.name) else remove(tool.name)
        }
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    McpServerRepository.setToolEnabled(serverId, tool.name, enabled)
                }
            }.onFailure { failure ->
                optimisticEnabledTools = previous
                Toast.makeText(
                    context,
                    failure.message ?: resources.getString(R.string.settings_write_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val onToggleAllTools: (Boolean) -> Unit = { enabled ->
        val current = server
        if (current != null) {
            val previous = optimisticEnabledTools
            optimisticEnabledTools = if (enabled) {
                current.tools.mapTo(linkedSetOf()) { it.name }
            } else {
                emptySet()
            }
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        McpServerRepository.setAllToolsEnabled(serverId, enabled)
                    }
                }.onFailure { failure ->
                    optimisticEnabledTools = previous
                    Toast.makeText(
                        context,
                        failure.message ?: resources.getString(R.string.settings_write_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    val onRefresh: () -> Unit = {
        scope.launch {
            working = true
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (server?.let(BuiltinReaMcp::isVirtual) == true) {
                        McpServerRepository.refreshBuiltinCatalog()
                    } else {
                        McpServerManager.refresh(serverId)
                    }
                }
            }
            working = false
            if (result.isSuccess) haptics.confirm() else haptics.reject()
            Toast.makeText(
                context,
                result.fold(
                    onSuccess = {
                        val messageRes = if (it.toolsTruncationReason != null) {
                            R.string.mcp_refreshed_truncated
                        } else {
                            R.string.mcp_refreshed
                        }
                        resources.getString(messageRes, it.tools.size)
                    },
                    onFailure = { mcpFailureMessage(it, resources.getString(R.string.mcp_refresh_failed)) },
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val openLaunchSettings: () -> Unit = {
        server?.stdio?.let { config ->
            commandState.setTextAndPlaceCursorAtEnd(config.command)
            argsState.setTextAndPlaceCursorAtEnd(McpStdioConfigs.formatArgs(config.args))
            envState.setTextAndPlaceCursorAtEnd(McpStdioConfigs.formatEnv(config.env))
            directoryState.setTextAndPlaceCursorAtEnd(config.workingDirectory)
        }
        launchError = null
        showLaunch = true
    }

    val saveLaunchSettings: () -> Unit = {
        server?.let { current ->
            when (
                val draft = readStdioDraft(
                    resources = resources,
                    command = commandState.text.toString(),
                    args = argsState.text.toString(),
                    env = envState.text.toString(),
                    directory = directoryState.text.toString(),
                )
            ) {
                is StdioDraft.Invalid -> {
                    haptics.reject()
                    launchError = draft.message
                }
                is StdioDraft.Valid -> {
                    showLaunch = false
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching {
                                // 启动配置变了：旧进程停掉，下次刷新按新配置启动并重新发现工具。
                                McpServerRepository.update(
                                    current.copy(stdio = draft.config, lastProtocolVersion = null, toolsExpireAt = null),
                                )
                                McpStdioProcessPool.stop(current.id)
                            }
                        }
                        if (saved.isSuccess) {
                            onRefresh()
                        } else {
                            haptics.reject()
                            Toast.makeText(
                                context,
                                saved.exceptionOrNull()?.message ?: resources.getString(R.string.settings_write_failed),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            }
        }
    }

    val saveToken: () -> Unit = {
        server?.let { current ->
            val token = tokenState.text.toString()
            scope.launch(Dispatchers.IO) {
                McpServerRepository.update(
                    current.copy(
                        authorizationType = if (token.isBlank()) {
                            McpAuthorizationType.NONE
                        } else {
                            McpAuthorizationType.BEARER
                        },
                    ),
                    bearerToken = token,
                )
            }
            tokenState.clearText()
            showToken = false
        }
    }

    ScaffoldPage(
        title = server?.name ?: stringResource(R.string.route_mcp_server_detail),
        onBack = onBack,
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Glass.Refresh,
                contentDescription = stringResource(R.string.mcp_refresh_tools),
                enabled = server != null && !working,
                onClick = onRefresh,
            )
        },
        overlay = {
            val overlayBackdrop = currentGlassOverlayBackdrop()
            GlassDialog(
                show = showToken,
                backdrop = overlayBackdrop,
                title = stringResource(R.string.mcp_update_token),
                summary = stringResource(R.string.mcp_update_token_summary),
                onDismissRequest = { showToken = false },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SecureTextField(
                        state = tokenState,
                        label = stringResource(R.string.mcp_bearer_token),
                        colors = glassOverlayTextFieldColors(),
                        visible = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DialogActions(
                        confirmText = stringResource(R.string.action_save),
                        onCancel = { showToken = false },
                        onConfirm = saveToken,
                    )
                }
            }

            GlassDialog(
                show = showLaunch,
                backdrop = overlayBackdrop,
                title = stringResource(R.string.maple_mcp_stdio_launch_settings),
                onDismissRequest = { showLaunch = false },
            ) {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        McpStdioFields(
                            commandState = commandState,
                            argsState = argsState,
                            envState = envState,
                            directoryState = directoryState,
                            enabled = true,
                        )
                        MapleInlineError(message = launchError)
                    }
                    DialogActions(
                        modifier = Modifier.padding(top = 16.dp),
                        confirmText = stringResource(R.string.action_save),
                        onCancel = { showLaunch = false },
                        onConfirm = saveLaunchSettings,
                    )
                }
            }

            GlassDialog(
                show = showDelete,
                backdrop = overlayBackdrop,
                title = stringResource(R.string.mcp_delete_server),
                summary = stringResource(R.string.mcp_delete_confirm, server?.name.orEmpty()),
                onDismissRequest = { showDelete = false },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.ui_delete_3755f5),
                    destructive = true,
                    onCancel = { showDelete = false },
                    onConfirm = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                McpServerRepository.delete(serverId)
                                McpStdioProcessPool.forget(serverId)
                            }
                            onBack()
                        }
                    },
                )
            }
        },
    ) {
        if (server == null) {
            item(key = "missing") {
                if (loadedServers == null) {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                } else {
                    ListEmptyState(title = stringResource(R.string.mcp_server_missing))
                }
            }
            return@ScaffoldPage
        }
        settingsGroup(key = "server", titleRes = R.string.mcp_server_settings) {
            SwitchPreference(
                title = stringResource(R.string.mcp_enable_server),
                summary = if (BuiltinReaMcp.isVirtual(server)) {
                    stringResource(R.string.maple_rea_builtin_summary)
                } else if (server.isStdio) {
                    server.stdio?.let(McpStdioConfigs::describeForLog).orEmpty()
                } else {
                    server.url
                },
                checked = optimisticServerEnabled,
                onCheckedChange = onToggleServerEnabled,
            )
            if (server.isStdio && !BuiltinReaMcp.isVirtual(server)) {
                ArrowPreference(
                    title = stringResource(R.string.maple_mcp_stdio_launch_settings),
                    summary = stringResource(R.string.maple_mcp_stdio_launch_settings_summary),
                    onClick = {
                        haptics.click()
                        openLaunchSettings()
                    },
                )
            } else if (!server.isStdio) {
                ArrowPreference(
                    title = stringResource(R.string.mcp_update_token),
                    summary = stringResource(
                        if (server.authorizationType == McpAuthorizationType.BEARER) {
                            R.string.mcp_token_configured
                        } else {
                            R.string.mcp_no_authentication
                        },
                    ),
                    onClick = {
                        haptics.click()
                        showToken = true
                    },
                )
            }
            if (!BuiltinReaMcp.isVirtual(server)) {
                McpConnectionRow(server = server, onRestarted = onRefresh)
            }
        }

        val enabledCount = server.tools.count { it.name in optimisticEnabledTools }
        val allEnabled = server.tools.isNotEmpty() && enabledCount == server.tools.size
        item(key = "tools-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    SmallTitle(
                        stringResource(
                            R.string.ui_misc_mcp_tools_enabled_header,
                            stringResource(R.string.mcp_tools_count, server.tools.size),
                            enabledCount,
                        ),
                    )
                }
                if (server.tools.isNotEmpty()) {
                    GroupBatchTogglePill(
                        allEnabled = allEnabled,
                        onToggleAll = { onToggleAllTools(!allEnabled) },
                    )
                }
            }
        }

        server.toolsTruncationReason?.let { reason ->
            item(key = "tools-truncated") {
                SettingsGroupCard(modifier = mapleAnimateItem()) {
                    BasicComponent(
                        title = stringResource(R.string.mcp_tools_truncated_title, server.tools.size),
                        titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
                        summary = stringResource(reason.summaryRes()),
                    )
                }
            }
        }

        if (server.tools.isEmpty()) {
            item(key = "tools-empty") {
                SettingsGroupCard(modifier = mapleAnimateItem()) {
                    ListEmptyState(
                        title = stringResource(R.string.mcp_no_tools),
                        summary = stringResource(R.string.mcp_refresh_tools_hint),
                        icon = Icons.Rounded.Refresh,
                    )
                }
            }
        } else {
            itemsIndexed(
                items = server.tools,
                key = { _, tool -> "mcp-tool-${tool.name}" },
            ) { index, tool ->
                PreferenceGroupItem(
                    isFirst = index == 0,
                    isLast = index == server.tools.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    McpToolSwitchRow(
                        tool = tool,
                        checked = tool.name in optimisticEnabledTools,
                        onCheckedChange = { enabled -> onToggleTool(tool, enabled) },
                    )
                }
            }
        }

        item(key = "delete") {
            SettingsGroupCard(modifier = mapleAnimateItem(Modifier.padding(top = 4.dp))) {
                BasicComponent(
                    title = stringResource(R.string.mcp_delete_server),
                    titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
                    summary = stringResource(R.string.mcp_delete_server_summary),
                    onClick = {
                        haptics.click()
                        showDelete = true
                    },
                )
            }
        }
    }
}

/**
 * MCP 单个工具行：
 * - 顶行左侧展示工具名称，右侧固定放置开关（展开长说明时开关仍保持在顶行右侧，绝不被长文挤到底部）；
 * - 说明默认折叠为 1～2 行紧凑摘要，长说明提供「展开 / 收起」并按 Markdown 排版展示全文。
 */
@Composable
private fun McpToolSwitchRow(
    tool: McpToolDefinition,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayTitle = tool.title.ifBlank { tool.name }
    val showRawName = tool.title.isNotBlank() && tool.title != tool.name
    val fallbackSummary = if (tool.readOnlyHint == true) {
        stringResource(R.string.mcp_read_only_tool)
    } else {
        stringResource(R.string.mcp_may_modify_data)
    }
    val rawDescription = tool.description.trim()
    val collapsedPreview = remember(rawDescription, fallbackSummary) {
        if (rawDescription.isBlank()) fallbackSummary else collapseDescriptionPreview(rawDescription)
    }
    val isinherentlyMultiLine = remember(rawDescription) {
        rawDescription.count { it == '\n' } >= 2 || rawDescription.length > 90
    }
    var hasVisualOverflow by remember(collapsedPreview) { mutableStateOf(false) }
    var expanded by rememberSaveable(tool.name) { mutableStateOf(false) }
    val canExpand = rawDescription.isNotBlank() && (isinherentlyMultiLine || hasVisualOverflow || expanded)

    val headerInteraction = remember { MutableInteractionSource() }
    val haptics = rememberMapleHaptics()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .mapleAnimateContentSize()
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = checked,
                    interactionSource = headerInteraction,
                    indication = null,
                    enabled = true,
                    role = Role.Switch,
                    // 点整行切换时不经过 Switch 自身的点击，触感在这里补上，与直接拨动开关一致。
                    onValueChange = { enabled ->
                        haptics.toggle(enabled)
                        onCheckedChange(enabled)
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayTitle,
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showRawName) {
                    Text(
                        text = tool.name,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        }

        Spacer(Modifier.height(4.dp))

        if (!expanded) {
            Text(
                text = collapsedPreview,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { result ->
                    if (result.hasVisualOverflow != hasVisualOverflow) {
                        hasVisualOverflow = result.hasVisualOverflow
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (canExpand) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                haptics.click()
                                expanded = true
                            }
                        } else {
                            Modifier
                        },
                    ),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                StaticMarkdown(
                    content = rawDescription,
                    tone = MarkdownTone.Thinking,
                )
            }
        }

        if (canExpand) {
            Row(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) {
                        haptics.click()
                        expanded = !expanded
                    }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(
                        if (expanded) R.string.ui_misc_collapse_description else R.string.ui_misc_expand_description,
                    ),
                    style = MiuixTheme.textStyles.footnote1.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = MiuixTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * 将可能带大量换行、标题井号与列表前缀的 MCP 工具原始说明收敛为紧凑的折叠态预览文本。
 */
internal fun collapseDescriptionPreview(raw: String): String =
    raw.lineSequence()
        .map { line ->
            line.trim()
                .removePrefix("### ")
                .removePrefix("## ")
                .removePrefix("# ")
                .removePrefix("- ")
                .removePrefix("* ")
                .trim()
        }
        .filter { it.isNotEmpty() }
        .joinToString(" · ")

private fun McpDiscoveryTruncation.summaryRes(): Int = when (this) {
    McpDiscoveryTruncation.TOOL_LIMIT -> R.string.mcp_tools_truncated_tool_limit
    McpDiscoveryTruncation.PAGE_LIMIT -> R.string.mcp_tools_truncated_page_limit
    McpDiscoveryTruncation.SIZE_LIMIT -> R.string.mcp_tools_truncated_size_limit
    McpDiscoveryTruncation.CURSOR_LOOP -> R.string.mcp_tools_truncated_cursor_loop
}
