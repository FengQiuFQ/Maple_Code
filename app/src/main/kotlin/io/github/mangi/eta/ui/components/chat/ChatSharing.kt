package io.github.mangi.eta.ui.components.chat

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.data.share.ConversationShareCodec
import io.github.mangi.eta.data.share.MapleAppResult
import io.github.mangi.eta.data.share.MapleShareExpiry
import io.github.mangi.eta.data.share.MapleShareLinkClient
import io.github.mangi.eta.data.share.ShareFileExporter
import io.github.mangi.eta.data.share.SharedChatDocument
import io.github.mangi.eta.data.share.SharedChatMessage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 消息多选：只有用户消息与助手回答可以被选中分享。 */
@Stable
internal class ChatSelectionState {
    var active by mutableStateOf(false)
        private set
    var selectedIds by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 当前可见的消息，按时间顺序；由聊天主体在每次组合时更新。 */
    internal var orderedMessages: List<AgentChatMessageUi> = emptyList()

    /** 进入多选并预选一轮：从回答进入时连同它前面的那条提问一起选中。 */
    fun startWith(messageId: String) {
        val index = orderedMessages.indexOfFirst { it.id == messageId }
        val ids = linkedSetOf(messageId)
        if (index >= 0 && orderedMessages[index] is AgentMessageUi) {
            orderedMessages.subList(0, index).lastOrNull { it is UserMessageUi }?.let { ids += it.id }
        }
        selectedIds = ids
        active = true
    }

    fun toggle(messageId: String) {
        selectedIds = if (messageId in selectedIds) selectedIds - messageId else selectedIds + messageId
    }

    fun selectAll() {
        selectedIds = orderedMessages.filter(::isShareableMessage).mapTo(linkedSetOf()) { it.id }
    }

    fun exit() {
        active = false
    }

    fun selectedMessages(): List<AgentChatMessageUi> =
        orderedMessages.filter { it.id in selectedIds && isShareableMessage(it) }

    fun shareableCount(): Int = orderedMessages.count(::isShareableMessage)
}

internal val LocalChatSelection = compositionLocalOf<ChatSelectionState?> { null }

internal fun isShareableMessage(message: AgentChatMessageUi): Boolean = when (message) {
    is UserMessageUi -> message.content.isNotBlank()
    is AgentMessageUi -> message.content.isNotBlank() && !message.isStreaming
    else -> false
}

/** 分享用的正文：用户消息去掉文件引用与应用附件块，只保留用户写下的请求。 */
internal fun AgentChatMessageUi.toSharedMessage(): SharedChatMessage? = when (this) {
    is UserMessageUi -> SharedChatMessage(
        role = SharedChatMessage.ROLE_USER,
        content = AppContextPromptCodec.parse(AgentFileReferencePromptCodec.parse(content).request).request.trim(),
        createdAt = sentAtMillis.coerceAtLeast(0L) / 1_000,
    )
    is AgentMessageUi -> SharedChatMessage(role = SharedChatMessage.ROLE_ASSISTANT, content = content.trim())
    else -> null
}?.takeIf { it.content.isNotBlank() }

internal fun sharedDocumentFor(messages: List<AgentChatMessageUi>, now: Long = System.currentTimeMillis()): SharedChatDocument {
    val shared = messages.mapNotNull { it.toSharedMessage() }
    val title = shared.firstOrNull { it.role == SharedChatMessage.ROLE_USER }?.content
        ?.lineSequence()?.firstOrNull()?.trim()?.take(40).orEmpty()
    return SharedChatDocument(title = title, exportedAt = now / 1000, messages = shared)
}

/** 多选时在消息前显示勾选框，整行点击切换选中。结构不随多选切换，消息自身的展开状态保持不变。 */
@Composable
internal fun ChatSelectableRow(
    message: AgentChatMessageUi,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val selection = LocalChatSelection.current
    val selectable = selection != null && selection.active && isShareableMessage(message)
    val haptics = rememberMapleHaptics()
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AnimatedVisibility(
            visible = selectable,
            enter = expandHorizontally(MapleMotion.spatial()) + fadeIn(MapleMotion.fast()),
            exit = shrinkHorizontally(MapleMotion.spatial()) + fadeOut(MapleMotion.exit()),
        ) {
            Checkbox(
                state = ToggleableState(selection?.selectedIds?.contains(message.id) == true),
                onClick = { selection?.toggle(message.id) },
                modifier = Modifier.padding(start = MapleDimens.PageHorizontal),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            content()
            if (selectable) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            haptics.tick()
                            selection?.toggle(message.id)
                        },
                )
            }
        }
    }
}

/** 多选时替换输入栏：已选数量、全选、取消、分享。 */
@Composable
internal fun ChatSelectionBar(
    selection: ChatSelectionState,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val count = selection.selectedIds.size
    Card(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = MapleDimens.PageHorizontal, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapleInlineButton(text = stringResource(R.string.data_action_cancel), onClick = selection::exit)
            Text(
                text = stringResource(R.string.data_share_selected_count, count),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.weight(1f),
            )
            MapleInlineButton(
                text = stringResource(R.string.data_share_select_all),
                onClick = selection::selectAll,
                enabled = count < selection.shareableCount(),
            )
            MapleInlineButton(
                text = stringResource(R.string.data_share_action),
                onClick = onShare,
                enabled = count > 0,
                primary = true,
            )
        }
    }
}

private const val MAX_IMAGE_HEIGHT_PX = 20_000

private sealed interface ShareTaskState {
    data object Idle : ShareTaskState
    data class Working(val option: String) : ShareTaskState
    data class Done(val message: String, val tone: MapleTone) : ShareTaskState
}

/** 分享面板：长图、Markdown、纯文本、会话文件、网页链接。所有结果都来自真实的写文件、截图或服务端返回。 */
@Composable
internal fun ChatShareSheet(
    show: Boolean,
    messages: List<AgentChatMessageUi>,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val layer = rememberGraphicsLayer()
    var state by remember { mutableStateOf<ShareTaskState>(ShareTaskState.Idle) }
    var expiryIndex by remember { mutableStateOf(1) }
    var linkUrl by remember { mutableStateOf<String?>(null) }
    val labels = ConversationShareCodec.Labels(
        user = stringResource(R.string.data_share_role_user),
        assistant = stringResource(R.string.maple_brand_app_name),
    )
    val chooserTitle = stringResource(R.string.data_share_action)
    // 导出的长图要有实底：主题壁纸模式下背景色是透明的，这里恢复为不透明。
    val background = MiuixTheme.colorScheme.background.copy(alpha = 1f)
    val busy = state is ShareTaskState.Working
    val stamp = remember(show) { SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) }

    fun finish(message: String, tone: MapleTone) {
        if (tone == MapleTone.Danger) haptics.reject() else haptics.confirm()
        state = ShareTaskState.Done(message, tone)
    }

    fun runShare(option: String, block: suspend () -> Pair<String, MapleTone>?) {
        if (busy) return
        haptics.click()
        scope.launch {
            state = ShareTaskState.Working(option)
            try {
                val result = block()
                state = ShareTaskState.Idle
                if (result != null) finish(result.first, result.second)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                finish(
                    resources.getString(R.string.data_share_failed, throwable.message ?: throwable.javaClass.simpleName),
                    MapleTone.Danger,
                )
            }
        }
    }

    val document = remember(messages) { sharedDocumentFor(messages) }
    val baseName = ShareFileExporter.sanitize("MapleCode-${document.title.ifBlank { "chat" }}-$stamp")

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(R.string.data_share_sheet_title, document.messages.size),
        onDismissRequest = { if (!busy) onDismiss() },
        onDismissFinished = {
            state = ShareTaskState.Idle
            linkUrl = null
            onDismissFinished()
        },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = innerPadding.calculateTopPadding(), bottom = 16.dp),
        ) {
            // 预览即长图的绘制源：消息按当前主题渲染，截图记录整段内容而不只是可见部分。
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal, vertical = 8.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawWithContent {
                                layer.record { this@drawWithContent.drawContent() }
                                drawLayer(layer)
                            }
                            .background(background)
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CompositionLocalProvider(LocalInlineWidgetsLive provides false) {
                            messages.forEach { message ->
                                ChatMessageItem(
                                    message = message,
                                    onSuggestionClick = {},
                                    onRunTraceClick = {},
                                    onOpenBrowser = {},
                                    showBrowserShortcut = false,
                                    showCopyAction = false,
                                    showMessageActions = false,
                                    messageActionsEnabled = false,
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.data_share_image_footer),
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            MapleCrossfade(state = state, modifier = Modifier.fillMaxWidth()) { shown ->
                when (shown) {
                    is ShareTaskState.Working -> Text(
                        text = stringResource(R.string.data_share_preparing),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal * 2, vertical = 6.dp),
                    )
                    is ShareTaskState.Done -> Text(
                        text = shown.message,
                        style = MiuixTheme.textStyles.footnote1,
                        color = shown.tone.color(),
                        modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal * 2, vertical = 6.dp),
                    )
                    ShareTaskState.Idle -> Box(Modifier.fillMaxWidth())
                }
            }

            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = MapleDimens.PageHorizontal, vertical = 8.dp)) {
                ShareOptionRow(
                    icon = Icons.Rounded.Image,
                    title = stringResource(R.string.data_share_image),
                    summary = stringResource(R.string.data_share_image_summary),
                    enabled = !busy && document.messages.isNotEmpty(),
                ) {
                    runShare("image") {
                        val height = layer.size.height
                        if (height <= 0) error(resources.getString(R.string.data_share_image_not_ready))
                        if (height > MAX_IMAGE_HEIGHT_PX) {
                            return@runShare resources.getString(R.string.data_share_image_too_long, height, MAX_IMAGE_HEIGHT_PX) to MapleTone.Danger
                        }
                        val bitmap = layer.toImageBitmap().asAndroidBitmap()
                        val file = withContext(Dispatchers.IO) {
                            val bytes = ByteArrayOutputStream().use { out ->
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                                out.toByteArray()
                            }
                            ShareFileExporter.writeFile(context, "$baseName.png", bytes)
                        }
                        ShareFileExporter.shareFile(context, file, "image/png", chooserTitle)
                        null
                    }
                }
                ShareOptionRow(
                    icon = Icons.Rounded.Description,
                    title = stringResource(R.string.data_share_markdown),
                    summary = stringResource(R.string.data_share_markdown_summary),
                    enabled = !busy && document.messages.isNotEmpty(),
                ) {
                    runShare("markdown") {
                        val text = ConversationShareCodec.toMarkdown(document, labels)
                        val file = withContext(Dispatchers.IO) {
                            ShareFileExporter.writeFile(context, "$baseName.md", text.toByteArray(Charsets.UTF_8))
                        }
                        ShareFileExporter.shareFile(context, file, "text/markdown", chooserTitle)
                        null
                    }
                }
                ShareOptionRow(
                    icon = Icons.AutoMirrored.Rounded.Notes,
                    title = stringResource(R.string.data_share_text),
                    summary = stringResource(R.string.data_share_text_summary),
                    enabled = !busy && document.messages.isNotEmpty(),
                ) {
                    runShare("text") {
                        ShareFileExporter.shareText(
                            context,
                            ConversationShareCodec.toPlainText(document, labels),
                            document.title,
                            chooserTitle,
                        )
                        null
                    }
                }
                ShareOptionRow(
                    icon = Icons.Rounded.UploadFile,
                    title = stringResource(R.string.data_share_file),
                    summary = stringResource(R.string.data_share_file_summary),
                    enabled = !busy && document.messages.isNotEmpty(),
                ) {
                    runShare("file") {
                        val text = ConversationShareCodec.encode(document)
                        val file = withContext(Dispatchers.IO) {
                            ShareFileExporter.writeFile(
                                context,
                                "$baseName.${ConversationShareCodec.FILE_EXTENSION}",
                                text.toByteArray(Charsets.UTF_8),
                            )
                        }
                        ShareFileExporter.shareFile(context, file, ConversationShareCodec.MIME_TYPE, chooserTitle)
                        null
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = MapleDimens.PageHorizontal, vertical = 8.dp)) {
                val expiryLabels = listOf(
                    stringResource(R.string.data_share_expiry_day),
                    stringResource(R.string.data_share_expiry_week),
                    stringResource(R.string.data_share_expiry_month),
                    stringResource(R.string.data_share_expiry_never),
                )
                SteppedSliderPreference(
                    title = stringResource(R.string.data_share_link_expiry),
                    labels = expiryLabels,
                    selectedIndex = expiryIndex,
                    onSelectedIndexChange = { expiryIndex = it },
                    enabled = !busy,
                )
                ShareOptionRow(
                    icon = Icons.Rounded.Link,
                    title = stringResource(R.string.data_share_link),
                    summary = stringResource(R.string.data_share_link_summary),
                    enabled = !busy && document.messages.isNotEmpty(),
                ) {
                    runShare("link") {
                        val expiry = MapleShareExpiry.entries[expiryIndex.coerceIn(0, MapleShareExpiry.entries.lastIndex)]
                        when (val result = MapleShareLinkClient.publish(document, expiry)) {
                            is MapleAppResult.Success -> {
                                linkUrl = result.value.url
                                @Suppress("DEPRECATION")
                                clipboard.setText(AnnotatedString(result.value.url))
                                resources.getString(R.string.data_share_link_done, result.value.url) to MapleTone.Positive
                            }
                            MapleAppResult.SignedOut ->
                                resources.getString(R.string.data_share_link_signed_out) to MapleTone.Warning
                            is MapleAppResult.Unavailable ->
                                (result.reason ?: resources.getString(R.string.data_share_link_unavailable)) to MapleTone.Warning
                            is MapleAppResult.Failure ->
                                resources.getString(R.string.data_share_failed, result.message) to MapleTone.Danger
                        }
                    }
                }
                MapleExpand(visible = linkUrl != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        MapleInlineButton(
                            text = stringResource(R.string.data_share_action),
                            onClick = { linkUrl?.let { ShareFileExporter.shareText(context, it, document.title, chooserTitle) } },
                            primary = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    summary: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = title,
        summary = summary,
        enabled = enabled,
        startAction = { SettingsIcon(icon = icon, enabled = enabled) },
        onClick = onClick,
    )
}
