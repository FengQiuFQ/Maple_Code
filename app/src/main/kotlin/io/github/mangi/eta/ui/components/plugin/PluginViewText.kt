package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Assignment
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeviceHub
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MilitaryTech
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Poll
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCode
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Subject
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.ToggleOn
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Web
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleTone
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun pluginViewTone(value: String): MapleTone = when (value) {
    "good", "success", "positive", "green" -> MapleTone.Positive
    "warn", "warning", "caution", "orange", "amber" -> MapleTone.Warning
    "bad", "danger", "error", "negative", "red", "pink" -> MapleTone.Danger
    "info", "note" -> MapleTone.Info
    "accent", "app", "blue", "indigo", "violet", "teal" -> MapleTone.Accent
    else -> MapleTone.Neutral
}

@Composable
internal fun PluginViewText(node: JSONObject, context: PluginRenderContext, modifier: Modifier = Modifier) {
    val version = LocalPluginViewVersion.current
    val style = if (version == 2) node.optJSONObject("style") else null
    val colors = MiuixTheme.colorScheme
    val tone = context.text(node.opt("tone"))
    val callout = node.optString("type") == "callout"
    val accent = pluginViewColor(tone.ifBlank { "info" })
    val actualBackground = if (callout) pluginViewTint(accent) else
        LocalPluginViewBackground.current.let { if (it == Color.Unspecified) colors.surface else it }
    val requestedForeground = when {
        !style?.optString("color").isNullOrBlank() -> pluginViewColor(style.optString("color"))
        callout -> colors.onSurface
        tone.isNotBlank() -> pluginViewColor(tone)
        else -> colors.onSurface
    }
    val foreground = pluginViewReadableColor(requestedForeground, actualBackground)
    val mono = style?.optString("size") == "mono"
    val semanticStyle = when (style?.optString("size")) {
        "display" -> MiuixTheme.textStyles.title1
        "title" -> MiuixTheme.textStyles.title2
        "subtitle" -> MiuixTheme.textStyles.subtitle
        "caption" -> MiuixTheme.textStyles.footnote1
        "mono" -> MiuixTheme.textStyles.body2
        else -> if (callout) MiuixTheme.textStyles.body2 else MiuixTheme.textStyles.body1
    }
    val textStyle = semanticStyle.copy(
        fontWeight = pluginViewWeight(style?.optString("weight")),
        fontStyle = if (style?.optBoolean("italic") == true) FontStyle.Italic else FontStyle.Normal,
        fontFamily = if (mono) FontFamily.Monospace else null,
        textDecoration = TextDecoration.combine(listOfNotNull(
            TextDecoration.Underline.takeIf { style?.optBoolean("underline") == true },
            TextDecoration.LineThrough.takeIf { style?.optBoolean("strike") == true },
        )),
    )
    val spans = if (version == 2) pluginViewArray(node.opt("spans")) else null
    val styledSpans = mutableListOf<Pair<String, SpanStyle>>()
    for (i in 0 until minOf(spans?.length() ?: 0, 32)) {
        val span = spans?.optJSONObject(i) ?: continue
        val text = span.opt("text") as? String ?: continue
        val background = if (span.has("background")) pluginViewTint(pluginViewColor(span.optString("background"))) else actualBackground
        styledSpans += text to SpanStyle(
            color = pluginViewReadableColor(if (span.has("color")) pluginViewColor(span.optString("color")) else foreground, background),
            fontWeight = pluginViewWeight(span.optString("weight", style?.optString("weight").orEmpty())),
            fontFamily = if (span.optBoolean("mono")) FontFamily.Monospace else textStyle.fontFamily,
            background = if (span.has("background")) background else Color.Unspecified,
        )
    }
    val formatted = if (styledSpans.isNotEmpty()) {
        buildAnnotatedString {
            styledSpans.forEach { (text, spanStyle) -> withStyle(spanStyle) { append(text) } }
        }
    } else pluginViewRestrictedText(context.text(node.opt("text"), "—").take(2_000), colors.surfaceContainerHigh)
    val lineLimit = style?.optInt("maxLines", Int.MAX_VALUE)?.takeIf { it in 1..20 }
    val content: @Composable (Modifier) -> Unit = { textModifier ->
        Text(
            text = formatted,
            modifier = textModifier,
            color = foreground,
            style = textStyle,
            maxLines = lineLimit ?: Int.MAX_VALUE,
            textAlign = when (style?.optString("align")) { "center" -> TextAlign.Center; "end" -> TextAlign.End; else -> TextAlign.Start },
            overflow = if (lineLimit == null) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
    }
    if (callout) {
        val icon = when (pluginViewTone(tone)) {
            MapleTone.Positive -> "success"
            MapleTone.Danger -> "error"
            MapleTone.Warning -> "warning"
            else -> "info"
        }
        Row(
            modifier.squircleSurface(color = actualBackground, cornerRadius = MapleDimens.GroupSpacing)
                .padding(MapleDimens.GroupSpacing),
            horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        ) {
            Icon(pluginViewIcon(icon), null, Modifier.size(MapleDimens.ButtonIconSize),
                tint = pluginViewReadableColor(accent, actualBackground))
            content(Modifier.weight(1f))
        }
    } else content(modifier)
}

private fun pluginViewWeight(value: String?): FontWeight = when (value) {
    "medium" -> FontWeight.Medium
    "semibold" -> FontWeight.SemiBold
    "bold" -> FontWeight.Bold
    else -> FontWeight.Normal
}

/** A text-only dialect: strong/code spans and link labels, without URL annotations or HTML. */
internal fun pluginViewRestrictedText(source: String, codeBackground: Color = Color.Unspecified): AnnotatedString {
    val text = Regex("!?\\[([^]\\n]*)]\\([^\\n)]*\\)").replace(source) { it.groupValues[1] }
    return buildAnnotatedString {
        var at = 0
        while (at < text.length) {
            val marker = when { text.startsWith("**", at) -> "**"; text[at] == '`' -> "`"; else -> null }
            val end = marker?.let { text.indexOf(it, at + it.length) } ?: -1
            if (marker != null && end > at + marker.length) {
                withStyle(if (marker == "**") SpanStyle(fontWeight = FontWeight.Bold) else
                    SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                    append(text.substring(at + marker.length, end))
                }
                at = end + marker.length
            } else append(text[at++])
        }
    }
}

/** Views keep a stable fallback; compact native surfaces may use the plugin's own mark instead. */
internal fun pluginViewIcon(name: String): ImageVector = pluginNativeIcon(name) ?: Icons.Rounded.Extension

internal fun pluginNativeIcon(name: String?): ImageVector? = when (name) {
    "coin", "money", "wallet" -> Icons.Rounded.AccountBalanceWallet
    "add", "plus" -> Icons.Rounded.Add
    "invite" -> Icons.Rounded.PersonAdd
    "remove" -> Icons.Rounded.Remove
    "clear", "cancel", "close" -> Icons.Rounded.Cancel
    "delete", "trash" -> Icons.Rounded.DeleteOutline
    "edit", "pen" -> Icons.Rounded.Edit
    "write", "note" -> Icons.Rounded.EditNote
    "save" -> Icons.Rounded.Save
    "storage" -> Icons.Rounded.Storage
    "copy" -> Icons.Rounded.ContentCopy
    "quote" -> Icons.Rounded.FormatQuote
    "paste" -> Icons.Rounded.ContentPaste
    "select-text" -> Icons.Rounded.TextFields
    "share" -> Icons.Rounded.Share
    "fork" -> Icons.Rounded.CallSplit
    "refresh", "regenerate", "retry" -> Icons.Rounded.Refresh
    "repeat" -> Icons.Rounded.Repeat
    "replay" -> Icons.Rounded.Replay
    "undo" -> Icons.AutoMirrored.Rounded.Undo
    "qr" -> Icons.Rounded.QrCode
    "check", "done" -> Icons.Rounded.Check
    "success" -> Icons.Rounded.CheckCircle
    "unchecked" -> Icons.Rounded.CheckBoxOutlineBlank
    "pending", "unselected" -> Icons.Rounded.RadioButtonUnchecked
    "running", "bolt" -> Icons.Rounded.Bolt
    "error" -> Icons.Rounded.ErrorOutline
    "bug" -> Icons.Rounded.BugReport
    "warning" -> Icons.Rounded.WarningAmber
    "flag", "goal" -> Icons.Rounded.Flag
    "info" -> Icons.Rounded.Info
    "question" -> Icons.AutoMirrored.Rounded.HelpOutline
    "tip", "lightbulb" -> Icons.Rounded.Lightbulb
    "expand" -> Icons.Rounded.ExpandMore
    "collapse" -> Icons.Rounded.ExpandLess
    "next" -> Icons.Rounded.ChevronRight
    "previous" -> Icons.Rounded.ChevronLeft
    "back", "reply" -> Icons.AutoMirrored.Rounded.ArrowBack
    "forward", "send" -> Icons.AutoMirrored.Rounded.ArrowForward
    "external", "open" -> Icons.AutoMirrored.Rounded.OpenInNew
    "download", "downloads" -> Icons.Rounded.Download
    "upload", "attach" -> Icons.Rounded.Upload
    "image", "generate-image" -> Icons.Rounded.Image
    "gallery" -> Icons.Rounded.PhotoLibrary
    "camera" -> Icons.Rounded.CameraAlt
    "video", "generate-video" -> Icons.Rounded.Movie
    "video-file" -> Icons.Rounded.VideoFile
    "play-video" -> Icons.Rounded.PlayCircleOutline
    "audio" -> Icons.Rounded.MusicNote
    "music" -> Icons.Rounded.AudioFile
    "speaker", "read" -> Icons.Rounded.RecordVoiceOver
    "mic", "voice" -> Icons.Rounded.Mic
    "play" -> Icons.Rounded.PlayArrow
    "pause" -> Icons.Rounded.Pause
    "stop" -> Icons.Rounded.Stop
    "clock", "time" -> Icons.Rounded.Schedule
    "alarm", "automation" -> Icons.Rounded.Alarm
    "timezone" -> Icons.Rounded.Public
    "history" -> Icons.Rounded.History
    "schedule" -> Icons.Rounded.Event
    "reminder" -> Icons.Rounded.NotificationsActive
    "calendar" -> Icons.Rounded.CalendarToday
    "today" -> Icons.Rounded.Today
    "chart" -> Icons.AutoMirrored.Rounded.ShowChart
    "trajectory" -> Icons.Rounded.Route
    "workflow", "agent" -> Icons.Rounded.AccountTree
    "table" -> Icons.Rounded.TableChart
    "grid", "overview", "panel" -> Icons.Rounded.Dashboard
    "list", "todo" -> Icons.Rounded.Checklist
    "plan" -> Icons.Rounded.Map
    "job" -> Icons.Rounded.Assignment
    "code" -> Icons.Rounded.Code
    "diff" -> Icons.Rounded.Difference
    "terminal", "command" -> Icons.Rounded.Terminal
    "folder", "folder-open", "workspace", "files" -> Icons.Rounded.Folder
    "file", "document" -> Icons.AutoMirrored.Rounded.InsertDriveFile
    "pdf" -> Icons.Rounded.PictureAsPdf
    "zip" -> Icons.Rounded.FolderZip
    "slides" -> Icons.Rounded.Slideshow
    "article" -> Icons.AutoMirrored.Rounded.Article
    "text" -> Icons.Rounded.Subject
    "summary" -> Icons.Rounded.Summarize
    "book", "skill" -> Icons.AutoMirrored.Rounded.MenuBook
    "school" -> Icons.Rounded.School
    "bookmark" -> Icons.Rounded.Bookmark
    "pin" -> Icons.Rounded.PushPin
    "tag" -> Icons.AutoMirrored.Rounded.Label
    "inbox" -> Icons.Rounded.Inbox
    "toggle" -> Icons.Rounded.ToggleOn
    "archive" -> Icons.Rounded.Archive
    "star", "favorite" -> Icons.Rounded.StarOutline
    "badge" -> Icons.Rounded.MilitaryTech
    "heart" -> Icons.Rounded.FavoriteBorder
    "reaction", "pet" -> Icons.Rounded.SentimentSatisfiedAlt
    "sparkle", "featured" -> Icons.Rounded.AutoAwesome
    "robot", "bot" -> Icons.Rounded.SmartToy
    "model" -> Icons.Rounded.Memory
    "palette", "theme", "color" -> Icons.Rounded.Palette
    "text-size" -> Icons.Rounded.FormatSize
    "search", "web-search" -> Icons.Rounded.Search
    "globe", "web", "travel" -> Icons.Rounded.Language
    "browser" -> Icons.Rounded.Web
    "link" -> Icons.Rounded.Link
    "translate" -> Icons.Rounded.Translate
    "cloud" -> Icons.Rounded.Cloud
    "home" -> Icons.Rounded.Home
    "user" -> Icons.Rounded.PersonOutline
    "account" -> Icons.Rounded.AccountCircle
    "team", "community", "qq" -> Icons.Rounded.Groups
    "mail" -> Icons.Rounded.MailOutline
    "chat", "feedback" -> Icons.Rounded.ChatBubbleOutline
    "chats", "group", "forum" -> Icons.Rounded.Forum
    "mention" -> Icons.Rounded.AlternateEmail
    "poll" -> Icons.Rounded.Poll
    "wechat" -> Icons.Rounded.ChatBubble
    "telegram" -> Icons.AutoMirrored.Rounded.Send
    "discord" -> Icons.Rounded.HeadsetMic
    "bell", "notification" -> Icons.Rounded.NotificationsNone
    "announcement" -> Icons.Rounded.Campaign
    "lock", "security" -> Icons.Rounded.Lock
    "settings" -> Icons.Rounded.Tune
    "tool", "wrench" -> Icons.Rounded.Build
    "menu" -> Icons.Rounded.Menu
    "sidebar" -> Icons.AutoMirrored.Rounded.ViewSidebar
    "diagram" -> Icons.Rounded.DeviceHub
    "phone" -> Icons.Rounded.Smartphone
    "computer" -> Icons.Rounded.Laptop
    "server" -> Icons.Rounded.Devices
    "power" -> Icons.Rounded.PowerSettingsNew
    "restart" -> Icons.Rounded.RestartAlt
    "plugin", "puzzle" -> Icons.Rounded.Extension
    "more" -> Icons.Rounded.MoreHoriz
    else -> null
}
