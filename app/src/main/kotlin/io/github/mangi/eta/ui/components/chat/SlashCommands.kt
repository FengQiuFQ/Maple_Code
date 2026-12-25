package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import io.github.mangi.eta.ui.model.AgentToolsUiState
import io.github.mangi.eta.ui.components.plugin.PluginTarget

internal class SlashHost(
    val tools: AgentToolsUiState,
    val drawerOpen: Boolean,
    val imageModel: Boolean,
    val changingModel: Boolean,
    val branching: Boolean,
    val requestModel: MutableState<Boolean>,
    val newConversation: () -> Unit,
    val branch: (String, String) -> Unit,
    val openVirtualDisplaySettings: (() -> Unit)? = null,
)

internal val LocalSlashHost = compositionLocalOf<SlashHost?> { null }

internal enum class SlashSection(val prefix: String) {
    Skill("skill:"), Mcp("mcp:"), Tool("tool:"), Reference("ref:"), Quick("quick:"),
}

/** 仅匹配光标所在的完整词。路径、网址、划选和移到词中间的光标都不接管。 */
internal data class SlashToken(val start: Int, val end: Int, val section: SlashSection?, val query: String) {
    companion object {
        fun at(text: CharSequence, selection: TextRange): SlashToken? {
            val end = selection.end
            if (!selection.collapsed || end !in 1..text.length ||
                end < text.length && !text[end].isWhitespace()
            ) return null
            var start = end - 1
            while (start >= 0 && end - start <= 256) {
                val ch = text[start]
                if (ch == '/') {
                    if (start > 0 && !text[start - 1].isWhitespace()) return null
                    val word = text.subSequence(start + 1, end).toString()
                    val section = SlashSection.entries.firstOrNull { word.startsWith(it.prefix, ignoreCase = true) }
                    val query = word.drop(section?.prefix?.length ?: 0)
                    if (':' in query) return null
                    return SlashToken(start, end, section, query)
                }
                if (!ch.isLetterOrDigit() && ch !in "_-:") return null
                start--
            }
            return null
        }
    }
}

/** 退出动画、异步索引和连续点击都可能带回上一帧的选项；只替换仍在光标处的原词。 */
internal fun TextFieldState.replaceSlash(token: SlashToken, value: String, finishWord: Boolean = false): Boolean {
    if (SlashToken.at(text, selection) != token) return false
    edit {
        val space = if (finishWord && (token.end == length || !charAt(token.end).isWhitespace())) " " else ""
        replace(token.start, token.end, value + space)
        selection = TextRange(token.start + value.length + space.length)
    }
    return true
}

internal sealed interface SlashAction {
    sealed interface Command : SlashAction
    enum class Chat : Command {
        Compact, Phone, Model, Reasoning, Goal, Access, Status, New, Branch, Stop, CopyId,
    }
    enum class Attach : Command { Photo, File, Folder, Path, App }
    data class Plugin(val target: PluginTarget) : Command
    data class Browse(val section: SlashSection) : SlashAction
    data class Insert(val text: String, val word: Boolean = true) : SlashAction
    data class Reference(val id: String) : SlashAction
    data object Retry : SlashAction
}

internal data class SlashItem(
    val key: String,
    val title: String,
    val icon: ImageVector,
    val action: SlashAction,
    val detail: String = "/$key",
    val keywords: String = "",
    val section: SlashSection? = null,
    val enabled: Boolean = true,
)

internal fun matchSlashItems(items: List<SlashItem>, token: SlashToken): List<SlashItem> {
    val query = token.query
    val scoped = if (token.section == null) items else items.filter { it.section == token.section }
    if (query.isEmpty()) return scoped
    // 稳定排序：完整命令 / ID、名称前缀优先，剩下再匹配别名、分组和摘要。
    val matches = Array(3) { mutableListOf<SlashItem>() }
    for (item in scoped) {
        val id = item.key.substringAfter(':')
        val rank = when {
            id.equals(query, true) || item.title.equals(query, true) -> 0
            id.startsWith(query, true) || item.title.startsWith(query, true) -> 1
            item.title.contains(query, true) || id.contains(query, true) ||
                item.keywords.contains(query, true) || item.detail.contains(query, true) -> 2
            else -> continue
        }
        matches[rank].add(item)
    }
    return matches.flatMap { it }
}
