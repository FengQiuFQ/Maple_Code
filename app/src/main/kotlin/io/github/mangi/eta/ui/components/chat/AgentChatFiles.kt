package io.github.mangi.eta.ui.components.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.format.AgentFileReference
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import io.github.mangi.eta.agent.terminal.files.BlockedPaths
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.data.share.ShareFileExporter
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.ChatVideoPreviewRequests
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.plugin.PluginFileActions
import io.github.mangi.eta.ui.navigation.AppRoute
import java.io.File
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 打开对话里出现的文件。Linux 环境内的文件交给应用内的文件检查器；Android 路径复制到
 * FileProvider 已暴露的缓存目录后交给系统里能打开该类型的应用，原文件不被改动。
 */
internal object ChatFileOpener {
    private val requests = MutableSharedFlow<AppRoute>(extraBufferCapacity = 4)
    private val linkRequests = MutableSharedFlow<AgentFileReference>(extraBufferCapacity = 4)

    /** 应用根部收集后跳转页面。 */
    val routeRequests: SharedFlow<AppRoute> = requests.asSharedFlow()

    /** 回答正文里点按的文件链接；应用根部收集后打开，失败时提示原因。 */
    val fileLinkRequests: SharedFlow<AgentFileReference> = linkRequests.asSharedFlow()

    /** Markdown 文件链接的点按入口；链接无法解析时不做任何事。 */
    fun requestOpenLink(url: String) {
        parseLink(url)?.let(linkRequests::tryEmit)
    }

    /** `file:///路径` → Android 路径；`linux:///路径` → Linux 环境内的路径；支持百分号编码。 */
    fun parseLink(url: String): AgentFileReference? {
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase()
        val environment = when (scheme) {
            "file" -> AgentFileReference.ENVIRONMENT_ANDROID
            "linux" -> AgentFileReference.ENVIRONMENT_LINUX
            else -> return null
        }
        val rest = trimmed.substringAfter(':').substringBefore('#').substringBefore('?')
        val raw = if (rest.startsWith("//")) rest.removePrefix("//") else rest
        val path = runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name()) }
            .getOrDefault(raw)
        if (!path.startsWith("/") || path.length < 2) return null
        return AgentFileReference(environment, AgentFileReference.ACTION_REFERENCE, path)
    }

    /** 打开文件；成功返回 null，失败返回可直接显示的原因。 */
    suspend fun open(context: Context, file: AgentFileReference): String? {
        if (file.isLinux) {
            val (distribution, rootfs, ready) = withContext(Dispatchers.IO) {
                val selected = LinuxEnvironmentSettingsRepository.current(context)
                val path = LinuxEnvironmentPaths.rootfsDir(context, selected).absolutePath
                Triple(selected, path, LinuxEnvironmentPaths.rootfsReady(path))
            }
            if (!ready) {
                return context.getString(R.string.linux_files_not_installed)
            }
            if (LinuxEnvironmentPaths.backendOf(rootfs) == LinuxExecutionBackend.PROOT) {
                requests.emit(AppRoute.LinuxFiles(distribution = distribution.wireName, openPath = file.path))
                return null
            }
            // chroot 没有应用内文件检查器：共享存储在两边是同一路径，按 Android 文件打开；其他位置只能在终端里查看。
            val sharedPath = file.path.takeIf { path -> SHARED_STORAGE_PREFIXES.any { path.startsWith(it) } }
                ?: return context.getString(R.string.maple_chat_files_linux_only, file.path)
            return open(context, file.copy(environment = AgentFileReference.ENVIRONMENT_ANDROID, path = sharedPath))
        }
        val staged = withContext(Dispatchers.IO) { runCatching { stage(context, File(file.path)) } }
            .getOrElse { failure -> return reasonFor(context, failure, file) }
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", staged)
            val mimeType = mimeTypeOf(staged.name)
            if (mimeType.startsWith("video/") && ChatVideoPreviewRequests.openStaged(context, uri, file.name)) return null
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mimeType)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(
                Intent.createChooser(view, context.getString(R.string.maple_chat_files_open_with))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            null
        } catch (_: ActivityNotFoundException) {
            context.getString(R.string.maple_chat_files_no_app)
        } catch (failure: IllegalArgumentException) {
            context.getString(R.string.maple_chat_files_failed, failure.message ?: failure.javaClass.simpleName)
        }
    }

    private fun stage(context: Context, source: File): File {
        if (!source.exists()) throw NoSuchFileException(source.path)
        if (!source.isFile) throw IllegalStateException(NOT_FILE)
        // 对话里的链接可能来自网页等外部内容：应用自身的数据目录（工作区除外）和用户设定的禁止访问路径都不打开。
        val canonical = source.canonicalFile
        val dataDir = File(context.applicationInfo.dataDir).canonicalFile
        val workspace = TerminalPrivateStorage.workspace(context.filesDir).canonicalFile
        if (canonical.startsWith(dataDir) && !canonical.startsWith(workspace)) throw IllegalStateException(PROTECTED)
        if (BlockedPaths.policy().match(canonical.path) != null) throw IllegalStateException(PROTECTED)
        if (!source.canRead()) throw SecurityException(source.path)
        if (source.length() > MAX_OPEN_BYTES) throw IllegalStateException(TOO_LARGE)
        val root = File(context.cacheDir, STAGING_DIR)
        // 只清理一小时前的副本：刚交出去的文件可能仍在被其他应用读取。
        val expiry = System.currentTimeMillis() - STAGING_TTL_MS
        root.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.deleteRecursively() }
        val dir = File(root, System.currentTimeMillis().toString())
        check(dir.isDirectory || dir.mkdirs()) { dir.absolutePath }
        val target = File(dir, ShareFileExporter.sanitize(source.name))
        source.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
        return target
    }

    private fun reasonFor(context: Context, failure: Throwable, file: AgentFileReference): String = when {
        failure is NoSuchFileException -> context.getString(R.string.maple_chat_files_missing, file.path)
        failure is SecurityException -> context.getString(R.string.maple_chat_files_denied)
        failure.message == NOT_FILE -> context.getString(R.string.maple_chat_files_not_file)
        failure.message == PROTECTED -> context.getString(R.string.maple_chat_files_protected)
        failure.message == TOO_LARGE -> context.getString(R.string.maple_chat_files_too_large)
        else -> context.getString(R.string.maple_chat_files_failed, failure.message ?: failure.javaClass.simpleName)
    }

    private fun mimeTypeOf(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension.isEmpty()) return "text/plain"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: if (extension in TEXT_EXTENSIONS) "text/plain" else "*/*"
    }

    private const val STAGING_DIR = "shared_images/maple_open"
    private val SHARED_STORAGE_PREFIXES = listOf("/storage/emulated/0/", "/sdcard/")
    private const val STAGING_TTL_MS = 60 * 60 * 1000L
    private const val MAX_OPEN_BYTES = 64L * 1024 * 1024
    private const val NOT_FILE = "CHAT_FILE_NOT_FILE"
    private const val PROTECTED = "CHAT_FILE_PROTECTED"
    private const val TOO_LARGE = "CHAT_FILE_TOO_LARGE"
    private val TEXT_EXTENSIONS = setOf(
        "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "h", "cpp", "hpp", "cc", "rs", "go", "rb",
        "php", "swift", "sh", "bash", "zsh", "ps1", "bat", "toml", "yaml", "yml", "ini", "cfg", "conf", "gradle",
        "properties", "md", "markdown", "log", "csv", "tsv", "sql", "lua", "dart", "vue", "svelte", "env",
    )
}

/**
 * 每轮结束后挂在最终回答下方：本轮写入或修改的文件，逐个可打开。
 * 不超过 [MaxListedFiles] 个时直接列出；更多时默认折叠成标题行，点按展开或收起。
 */
@Composable
internal fun AgentTurnFilesCard(
    files: List<AgentFileReference>,
    modifier: Modifier = Modifier,
    artifactOwnerId: String = "",
) {
    val collapsible = files.size > MaxListedFiles
    var expanded by rememberSaveable(files.firstOrNull()?.path) { mutableStateOf(false) }
    val haptics = rememberMapleHaptics()
    val onExpandItem = LocalOnChatItemExpand.current
    val title = pluralStringResource(R.plurals.maple_chat_files_title, files.size, files.size)
    val titleStyle = MiuixTheme.textStyles.footnote1
    val titleColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Card(
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(vertical = 4.dp),
    ) {
        if (!collapsible) {
            Text(
                text = title,
                style = titleStyle,
                fontWeight = FontWeight.Medium,
                color = titleColor,
                modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding, vertical = 6.dp),
            )
            files.forEach { file ->
                AgentFileOpenRow(
                    file = file,
                    messageId = artifactOwnerId,
                    artifactId = if (artifactOwnerId.isBlank()) "" else "$artifactOwnerId:${file.path}",
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptics.click()
                        if (!expanded) onExpandItem()
                        expanded = !expanded
                    }
                    .padding(horizontal = MapleDimens.CardContentPadding, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = titleStyle,
                    fontWeight = FontWeight.Medium,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ExpandChevron(
                    expanded = expanded,
                    contentDescription = if (expanded) {
                        stringResource(R.string.maple_chat_files_collapse)
                    } else {
                        stringResource(R.string.maple_chat_files_show_all, files.size)
                    },
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            MapleExpand(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    files.forEach { file ->
                        AgentFileOpenRow(
                            file = file,
                            messageId = artifactOwnerId,
                            artifactId = if (artifactOwnerId.isBlank()) "" else "$artifactOwnerId:${file.path}",
                        )
                    }
                }
            }
        }
    }
}

/** 一个文件：名称、所在位置与动作；点按打开，打不开时在行下给出原因。 */
@Composable
internal fun AgentFileOpenRow(
    file: AgentFileReference,
    modifier: Modifier = Modifier,
    artifactId: String = "",
    messageId: String = "",
    diffPreview: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var opening by remember(file) { mutableStateOf(false) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    val location = stringResource(
        if (file.isLinux) R.string.maple_chat_files_location_linux else R.string.maple_chat_files_location_android,
        file.path,
    )
    val action = stringResource(
        if (file.action == AgentFileReference.ACTION_EDIT) R.string.maple_chat_files_edited else R.string.maple_chat_files_written,
    )
    Column(modifier = modifier.fillMaxWidth()) {
        BasicComponent(
            title = file.name,
            summary = "$action · $location",
            startAction = {
                SettingsIcon(
                    icon = if (file.action == AgentFileReference.ACTION_EDIT) Icons.Rounded.EditNote else Icons.Rounded.Description,
                )
            },
            endActions = {
                MapleCrossfade(state = opening) { busy ->
                    if (busy) {
                        InfiniteProgressIndicator(
                            color = MiuixTheme.colorScheme.primary,
                            size = 18.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = stringResource(R.string.maple_chat_files_open, file.name),
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            insideMargin = PaddingValues(horizontal = MapleDimens.CardContentPadding, vertical = 10.dp),
            enabled = !opening,
            onClick = {
                haptics.click()
                opening = true
                error = null
                scope.launch {
                    val failure = ChatFileOpener.open(context, file)
                    opening = false
                    if (failure != null) {
                        haptics.reject()
                        error = failure
                    }
                }
            },
        )
        // 打不开时原因留在这一行下面（自带展开/收起过渡）。
        MapleInlineError(message = error)
        PluginFileActions(
            path = file.path,
            artifactId = artifactId,
            messageId = messageId,
            diffPreview = diffPreview,
        )
    }
}

private const val MaxListedFiles = 3
