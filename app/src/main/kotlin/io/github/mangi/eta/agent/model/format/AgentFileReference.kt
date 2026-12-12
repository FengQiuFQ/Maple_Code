package io.github.mangi.eta.agent.model.format

import org.json.JSONObject

/**
 * 一次文件写入在消息流里的记录：所在环境（android / linux）、工具解析后的绝对路径与动作。
 * 由 Runtime 在工具结束时从工具结果里读出，经 ToolFinished.command 传到界面并随会话保存；
 * 界面据此在工具行与每轮结束的文件汇总里给出“打开”入口。
 */
internal data class AgentFileReference(
    val environment: String,
    val action: String,
    val path: String,
) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/').ifBlank { path }

    val isLinux: Boolean get() = environment == ENVIRONMENT_LINUX

    fun encode(): String = "$PREFIX$environment:$action:$path"

    companion object {
        const val PREFIX = "maple-file:"
        const val ENVIRONMENT_ANDROID = "android"
        const val ENVIRONMENT_LINUX = "linux"
        const val ACTION_WRITE = "write"
        const val ACTION_EDIT = "edit"

        /** 回答正文里的文件链接，只用于打开，不出现在文件汇总里。 */
        const val ACTION_REFERENCE = "reference"

        /** 会写文件的工具；只有它们成功后才生成记录。 */
        val WRITING_TOOLS: Set<String> = setOf("write_file", "edit_file")

        /** 只读第一行；写文件工具的记录在下一行附带改动摘要，见 [AgentFileChange]。 */
        fun decode(raw: String?): AgentFileReference? {
            val value = raw?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.substringBefore('\n')
                ?: return null
            val parts = value.split(':', limit = 3)
            if (parts.size != 3) return null
            val (environment, action, path) = parts
            if (environment != ENVIRONMENT_ANDROID && environment != ENVIRONMENT_LINUX) return null
            if (!path.startsWith("/")) return null
            return AgentFileReference(environment, action, path)
        }

        /** 从写文件工具的结果 JSON 读出记录；失败的调用、非写文件工具或缺少路径时返回 null。 */
        fun fromToolResult(toolName: String, content: String): AgentFileReference? {
            if (toolName !in WRITING_TOOLS) return null
            val json = runCatching { JSONObject(content) }.getOrNull() ?: return null
            if (!json.optBoolean("ok", false)) return null
            val path = json.optString("path").trim().takeIf { it.startsWith("/") } ?: return null
            val environment = json.optString("environment").trim()
                .takeIf { it == ENVIRONMENT_LINUX } ?: ENVIRONMENT_ANDROID
            val action = if (toolName == "edit_file") ACTION_EDIT else ACTION_WRITE
            return AgentFileReference(environment, action, path)
        }
    }
}
