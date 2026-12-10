package io.github.mangi.eta.agent.model

import android.content.Context
import android.os.Build
import io.github.mangi.eta.agent.approval.ApprovalSettingsStore
import io.github.mangi.eta.core.MapleBrand
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 每次运行开头告诉模型“现在是什么情况”：在哪个应用、哪台设备上，今天是哪天，用户用什么语言，
 * 当前的访问权限，以及文件该怎么引用才能被用户点开。
 *
 * 系统提示是请求缓存前缀的开头，这里只放一次会话内基本不变的事实：日期精确到天，
 * 精确时间仍由 get_current_context 提供；访问权限只有用户切换时才变化。
 */
internal object AgentSituationPrompt {
    data class Facts(
        val appVersion: String,
        val device: String,
        val androidRelease: String,
        val sdkInt: Int,
        val now: ZonedDateTime,
        val locale: Locale,
        val fullAccess: Boolean,
    )

    fun capture(context: Context, now: ZonedDateTime = ZonedDateTime.now()): Facts {
        val appContext = context.applicationContext
        @Suppress("DEPRECATION")
        val version = runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }.getOrNull().orEmpty()
        val locale = appContext.resources.configuration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val device = when {
            model.isEmpty() -> manufacturer
            manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
        return Facts(
            appVersion = version,
            device = device.ifBlank { "Android" },
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            now = now,
            locale = locale,
            fullAccess = ApprovalSettingsStore.current(appContext).fullAccess,
        )
    }

    fun build(facts: Facts, fileTools: Boolean, roleplay: Boolean): String = buildString {
        appendLine("# 当前情况")
        append("你在 ${MapleBrand.APP_NAME} 中工作。${MapleBrand.APP_NAME} 是运行在用户 Android 设备上的本地应用：")
        appendLine("对话由用户选择的模型服务处理，工具在这台设备上真实执行，结果直接作用于设备上的文件、应用和数据。")
        append("- 设备：").append(facts.device)
        if (facts.androidRelease.isNotBlank()) append("，Android ").append(facts.androidRelease)
        append("（API ").append(facts.sdkInt).append("）")
        if (facts.appVersion.isNotBlank()) append("；${MapleBrand.APP_NAME} ").append(facts.appVersion)
        appendLine("。")
        val date = facts.now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd EEEE", Locale.SIMPLIFIED_CHINESE))
        val offset = facts.now.offset.id.let { if (it == "Z") "+00:00" else it }
        appendLine(
            "- 现实日期：$date，时区 ${facts.now.zone.id}（UTC$offset）。这是本次对话开始时的日期；需要精确到时分或计算相对时间时调用 get_current_context。",
        )
        if (!roleplay) {
            val language = facts.locale.getDisplayName(Locale.SIMPLIFIED_CHINESE).ifBlank { facts.locale.toLanguageTag() }
            appendLine(
                "- 用户界面语言：$language（${facts.locale.toLanguageTag()}）。用户没有指定时用这个语言回答；用户改用其他语言提问时跟随用户。",
            )
        }
        appendLine(
            if (facts.fullAccess) {
                "- 访问权限：完全访问。文件修改、终端命令、MCP 工具与手机操作调用后直接执行，不再逐项请求用户确认；" +
                    "当前仍保留的保护项与应用规则由 Runtime 处理，以工具返回的执行或交还结果为准。"
            } else {
                "- 访问权限：默认。文件修改、终端命令、MCP 工具与手机操作由 Runtime 按当前确认设置和本轮已有同意，" +
                    "决定直接执行、显示确认或交还用户；已确认的步骤直接继续，不额外请求相同授权。"
            },
        )
        appendLine("- 工具返回用户拒绝或取消时，不换一种方式重放同一操作；说明具体结果，其余已明确部分继续推进。")
        if (fileTools) {
            appendLine()
            appendLine("## 文件")
            appendLine(
                "- 用户消息开头的“# Files mentioned by the user:”列出用户在输入框引用的文件或文件夹，每项是“## 名称: 绝对路径”，" +
                    "路径都在 Android 宿主上。需要内容时用 environment=android 的文件工具直接读取，不要让用户再粘贴；文件夹先 list_directory。",
            )
            appendLine(
                "- 回答里提到具体文件时写成可点开的 Markdown 链接：Android 路径写 [名称](file:///绝对路径)，Linux 环境内的路径写 [名称](linux:///绝对路径)，" +
                    "路径里的空格写成 %20。只给路径时用行内代码包住完整的绝对路径，同样可以点开。不要只写相对路径或省略目录。",
            )
            appendLine(
                "- 本轮用 write_file / edit_file 写入或修改的文件会自动汇总在你的回答下方，并附带打开入口；结尾不必逐个罗列，挑关键文件说明改了什么。",
            )
        }
    }.trimEnd()
}
