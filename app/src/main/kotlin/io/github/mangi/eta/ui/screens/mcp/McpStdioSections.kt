package io.github.mangi.eta.ui.screens.mcp

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.mcp.McpConnectionStatus
import io.github.mangi.eta.agent.mcp.McpConnectionStatusStore
import io.github.mangi.eta.agent.mcp.McpStdioConfigs
import io.github.mangi.eta.agent.mcp.McpStdioException
import io.github.mangi.eta.agent.mcp.McpStdioProcessPool
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpStdioConfig
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** stdio 启动配置的四个输入框；添加与编辑共用同一组字段。 */
@Composable
internal fun McpStdioFields(
    commandState: TextFieldState,
    argsState: TextFieldState,
    envState: TextFieldState,
    directoryState: TextFieldState,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        GlassTextField(
            state = commandState,
            lineLimits = TextFieldLineLimits.SingleLine,
            label = stringResource(R.string.maple_mcp_stdio_command),
            enabled = enabled,
            textStyle = MiuixTheme.textStyles.main.copy(fontFamily = EtaMonospace),
            modifier = Modifier.fillMaxWidth(),
        )
        GlassTextField(
            state = argsState,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2),
            label = stringResource(R.string.maple_mcp_stdio_args),
            useLabelAsPlaceholder = true,
            enabled = enabled,
            textStyle = MiuixTheme.textStyles.main.copy(fontFamily = EtaMonospace),
            modifier = Modifier.fillMaxWidth(),
        )
        GlassTextField(
            state = envState,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2),
            label = stringResource(R.string.maple_mcp_stdio_env),
            useLabelAsPlaceholder = true,
            enabled = enabled,
            textStyle = MiuixTheme.textStyles.main.copy(fontFamily = EtaMonospace),
            modifier = Modifier.fillMaxWidth(),
        )
        GlassTextField(
            state = directoryState,
            lineLimits = TextFieldLineLimits.SingleLine,
            label = stringResource(R.string.maple_mcp_stdio_directory),
            enabled = enabled,
            textStyle = MiuixTheme.textStyles.main.copy(fontFamily = EtaMonospace),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.maple_mcp_stdio_fields_hint),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/** 从输入框读出启动配置；有问题时返回本地化的原因。 */
internal sealed interface StdioDraft {
    data class Valid(val config: McpStdioConfig) : StdioDraft
    data class Invalid(val message: String) : StdioDraft
}

internal fun readStdioDraft(
    resources: android.content.res.Resources,
    command: String,
    args: String,
    env: String,
    directory: String,
): StdioDraft {
    val (environment, invalidLines) = McpStdioConfigs.parseEnv(env)
    if (invalidLines.isNotEmpty()) {
        return StdioDraft.Invalid(resources.getString(R.string.maple_mcp_stdio_issue_env_line, invalidLines.first().take(40)))
    }
    val config = McpStdioConfig(
        command = command.trim(),
        args = McpStdioConfigs.parseArgs(args),
        env = environment,
        workingDirectory = directory.trim(),
    )
    val issue = McpStdioConfigs.validate(config).firstOrNull() ?: return StdioDraft.Valid(config)
    val message = when (issue.problem) {
        McpStdioConfigs.Problem.COMMAND_MISSING -> resources.getString(R.string.maple_mcp_stdio_issue_command_missing)
        McpStdioConfigs.Problem.COMMAND_INVALID -> resources.getString(R.string.maple_mcp_stdio_issue_command_invalid)
        McpStdioConfigs.Problem.TOO_MANY_ARGS ->
            resources.getString(R.string.maple_mcp_stdio_issue_too_many_args, McpStdioConfigs.MAX_ARGS)
        McpStdioConfigs.Problem.ARG_INVALID -> resources.getString(R.string.maple_mcp_stdio_issue_arg_invalid)
        McpStdioConfigs.Problem.ENV_LINE_INVALID, McpStdioConfigs.Problem.ENV_KEY_INVALID ->
            resources.getString(R.string.maple_mcp_stdio_issue_env_line, issue.subject.orEmpty())
        McpStdioConfigs.Problem.TOO_MANY_ENV ->
            resources.getString(R.string.maple_mcp_stdio_issue_too_many_env, McpStdioConfigs.MAX_ENV)
        McpStdioConfigs.Problem.WORKING_DIRECTORY_INVALID -> resources.getString(R.string.maple_mcp_stdio_issue_directory)
    }
    return StdioDraft.Invalid(message)
}

/** 失败原因；stdio 进程的最后几行 stderr 接在后面。 */
internal fun mcpFailureMessage(failure: Throwable, fallback: String): String {
    val base = failure.message?.takeIf { it.isNotBlank() } ?: fallback
    val tail = (failure as? McpStdioException)?.stderrTail.orEmpty()
    return if (tail.isEmpty()) base else base + "\n" + tail.joinToString("\n")
}

@Composable
internal fun McpConnectionStatus.label(): String = when (this) {
    McpConnectionStatus.Idle -> stringResource(R.string.maple_mcp_status_idle)
    McpConnectionStatus.Connecting -> stringResource(R.string.maple_mcp_status_connecting)
    is McpConnectionStatus.Retrying -> stringResource(R.string.maple_mcp_status_retrying, attempt, maxAttempts)
    is McpConnectionStatus.Connected -> stringResource(R.string.maple_mcp_status_connected)
    is McpConnectionStatus.Stopped -> stringResource(R.string.maple_mcp_status_stopped)
    is McpConnectionStatus.Failed -> stringResource(R.string.maple_state_failed)
}

internal val McpConnectionStatus.tone: MapleTone
    get() = when (this) {
        McpConnectionStatus.Idle, is McpConnectionStatus.Stopped -> MapleTone.Neutral
        McpConnectionStatus.Connecting -> MapleTone.Accent
        is McpConnectionStatus.Retrying -> MapleTone.Warning
        is McpConnectionStatus.Connected -> MapleTone.Positive
        is McpConnectionStatus.Failed -> MapleTone.Danger
    }

/**
 * 服务器分组里的“连接”行：行尾是真实状态，下方写原因或进度；stdio 服务器另有停止／重启与日志。
 * 日志沿用安装日志的做法：等宽文本、可复制，内容来自进程的标准错误输出。
 */
@Composable
internal fun McpConnectionRow(
    server: McpServerSetting,
    onRestarted: () -> Unit,
) {
    val statuses by McpConnectionStatusStore.statuses.collectAsStateWithLifecycle()
    val status = statuses[server.id] ?: McpConnectionStatus.Idle
    val haptics = rememberMapleHaptics()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var showLog by remember(server.id) { mutableStateOf(false) }
    var working by remember(server.id) { mutableStateOf(false) }
    var actionError by remember(server.id) { mutableStateOf<String?>(null) }
    val revisions by McpStdioProcessPool.logRevisions.collectAsStateWithLifecycle()
    val revision = revisions[server.id] ?: 0L
    var logText by remember(server.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(server.id, showLog, revision) {
        if (showLog && server.isStdio) {
            logText = withContext(Dispatchers.IO) { McpStdioProcessPool.readLog(server.id) }
        }
    }
    val summary = when (status) {
        McpConnectionStatus.Idle -> stringResource(
            if (server.isStdio) R.string.maple_mcp_status_idle_stdio_summary else R.string.maple_mcp_status_idle_summary,
        )
        McpConnectionStatus.Connecting -> stringResource(
            if (server.isStdio) R.string.maple_mcp_status_connecting_stdio_summary else R.string.maple_mcp_status_connecting_summary,
        )
        is McpConnectionStatus.Retrying -> status.reason
        is McpConnectionStatus.Connected -> status.toolCount?.let {
            stringResource(R.string.maple_mcp_status_connected_tools, it)
        } ?: stringResource(R.string.maple_mcp_status_connected_summary)
        is McpConnectionStatus.Stopped -> stringResource(
            if (status.idle) R.string.maple_mcp_status_stopped_idle_summary else R.string.maple_mcp_status_stopped_summary,
        )
        is McpConnectionStatus.Failed -> status.reason
    }
    val stderrTail = (status as? McpConnectionStatus.Failed)?.stderrTail.orEmpty()
    BasicComponent(
        title = stringResource(R.string.maple_mcp_connection),
        summary = summary,
        endActions = { StatusText(text = status.label(), tone = status.tone) },
        bottomAction = {
            Column(modifier = Modifier.fillMaxWidth()) {
                MapleExpand(visible = stderrTail.isNotEmpty()) {
                    Text(
                        text = stderrTail.joinToString("\n"),
                        style = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace),
                        color = MiuixTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MapleDimens.IconEndPadding),
                    )
                }
                MapleExpand(visible = actionError != null) {
                    Text(
                        text = actionError.orEmpty(),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.error,
                        modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
                    )
                }
                if (server.isStdio) {
                    Row(
                        modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
                        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MapleInlineButton(
                            text = stringResource(R.string.maple_mcp_restart),
                            primary = true,
                            enabled = !working,
                            onClick = {
                                working = true
                                actionError = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { McpStdioProcessPool.restart(server) }
                                    }
                                    working = false
                                    result.onSuccess {
                                        haptics.confirm()
                                        onRestarted()
                                    }.onFailure { failure ->
                                        haptics.reject()
                                        actionError = failure.message
                                    }
                                }
                            },
                        )
                        if (status is McpConnectionStatus.Connected || status == McpConnectionStatus.Connecting) {
                            MapleInlineButton(
                                text = stringResource(R.string.action_stop),
                                enabled = !working,
                                onClick = {
                                    scope.launch { withContext(Dispatchers.IO) { McpStdioProcessPool.stop(server.id) } }
                                },
                            )
                        }
                        MapleInlineButton(
                            text = stringResource(R.string.maple_action_view_log),
                            onClick = { showLog = !showLog },
                        )
                    }
                    MapleExpand(visible = showLog) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = MapleDimens.IconEndPadding),
                            verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
                        ) {
                            val text = logText
                            SelectionContainer {
                                Text(
                                    text = when {
                                        text == null -> stringResource(R.string.maple_state_loading)
                                        text.isBlank() -> stringResource(R.string.maple_mcp_log_empty)
                                        else -> text.lines().takeLast(LOG_VISIBLE_LINES).joinToString("\n")
                                    },
                                    style = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace),
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                                MapleInlineButton(
                                    text = stringResource(R.string.maple_action_copy),
                                    enabled = !text.isNullOrBlank(),
                                    onClick = {
                                        val content = text.orEmpty()
                                        scope.launch {
                                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(server.name, content)))
                                            haptics.confirm()
                                        }
                                    },
                                )
                                MapleInlineButton(
                                    text = stringResource(R.string.maple_mcp_log_clear),
                                    enabled = !text.isNullOrBlank(),
                                    onClick = {
                                        scope.launch { withContext(Dispatchers.IO) { McpStdioProcessPool.clearLog(server.id) } }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

private const val LOG_VISIBLE_LINES = 400
