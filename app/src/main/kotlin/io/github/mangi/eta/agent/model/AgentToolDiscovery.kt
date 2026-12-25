package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.catalog.AgentConversationToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentFileToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.mcp.ReaMcpCatalog
import io.github.mangi.eta.agent.scheduler.ScheduledTaskToolCatalog
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** 仅改变模型侧目录投影；发现和调用都复用本轮已过滤的目录，不另建权限或执行器。 */
internal class AgentToolDiscovery(
    tools: JSONArray,
    history: List<AgentModelClient.ConversationMessage> = emptyList(),
    task: String = "",
    private val directTools: Set<String> = coreNames,
    private val guidance: (Set<String>) -> String = { "" },
) {
    private data class Entry(val name: String, val definition: JSONObject) {
        val function: JSONObject = definition.getJSONObject("function")
        val category by lazy(LazyThreadSafetyMode.NONE) { categoryOf(name) }
        val normalizedName: String = name.lowercase(Locale.ROOT)
        val nameWords by lazy(LazyThreadSafetyMode.NONE) { words(normalizedName).toSet() }
        val searchText by lazy(LazyThreadSafetyMode.NONE) {
            "$name $category ${function.optString("description")}".lowercase(Locale.ROOT)
        }
        val searchWords by lazy(LazyThreadSafetyMode.NONE) { words(searchText).toSet() }
    }

    private val previouslyUsed = history.takeLast(12).flatMap { message ->
        val calls = runCatching { JSONArray(message.toolCallsJson) }.getOrNull() ?: return@flatMap emptyList()
        (0 until calls.length()).mapNotNull { index ->
            val function = calls.optJSONObject(index)?.optJSONObject("function") ?: return@mapNotNull null
            val name = function.optString("name")
            if (name == INVOKE) runCatching {
                JSONObject(function.optString("arguments")).optString("name")
            }.getOrNull() else name
        }
    }.filter { it !in directTools }.takeLast(8).toSet()
    // 明确点名的工具直接带原 schema；仅影响声明，不根据关键词执行或限制其他工具。
    private val requestedNames = if (task.isBlank() || tools.length() == 0) emptySet() else {
        val names = (0 until tools.length()).mapNotNullTo(hashSetOf()) { index ->
            tools.optJSONObject(index)?.optJSONObject("function")?.optString("name")
        }
        val explicit = if ("[tool:" in task) toolMarker.findAll(task).map { it.groupValues[1] } else emptySequence()
        (explicit + toolIdentifier.findAll(task.take(16_384)).map { it.value })
            .filter { it in names && it !in directTools }.distinct().take(8).toSet()
    }
    private val directNames = directTools + previouslyUsed + requestedNames
    private var source: JSONArray? = null
    private var entries = linkedMapOf<String, Entry>()
    private var visible = JSONArray()
    private var hasDeferredTools = false
    private var executableNames = emptySet<String>()

    init { update(tools) }

    fun update(tools: JSONArray): JSONArray {
        if (tools === source) return visible
        source = tools
        entries = linkedMapOf<String, Entry>().also { indexed ->
            for (index in 0 until tools.length()) {
                val definition = tools.optJSONObject(index) ?: continue
                val name = definition.optJSONObject("function")?.optString("name").orEmpty()
                if (name.isNotBlank() && name != SEARCH && name != INVOKE) indexed[name] = Entry(name, definition)
            }
        }
        hasDeferredTools = entries.keys.any { it !in directNames }
        executableNames = entries.keys + if (hasDeferredTools) setOf(SEARCH, INVOKE) else emptySet()
        visible = JSONArray().also { projected ->
            entries.values.filter { it.name in directNames }
                .forEach { projected.put(it.definition) }
            if (hasDeferredTools) {
                projected.put(searchSchema)
                projected.put(invokeSchema)
            }
        }
        return visible
    }

    fun executionNames(): Set<String> = executableNames

    /** 模型响应与签名块保持原字节；只在执行边界解开调用，轨迹与确认框仍显示真实工具。 */
    fun resolve(call: AgentModelClient.ToolCall): AgentModelClient.ToolCall {
        if (call.name != INVOKE) return call
        val args = JSONObject(call.argumentsJson)
        val name = args.optString("name")
        require(name in entries) { "Tool is not available in this run: $name" }
        val input = requireNotNull(args.optJSONObject("arguments")) { "arguments must be a JSON object" }
        return call.copy(name = name, argumentsJson = input.toString())
    }

    fun search(argumentsJson: String, available: (String) -> Boolean = { true }): AgentModelClient.ToolResult {
        val args = JSONObject(argumentsJson)
        val query = args.optString("query").trim().lowercase(Locale.ROOT)
        require(query.length <= 512) { "query must be at most 512 characters" }
        val category = args.optString("category").trim()
        require(category.isEmpty() || category in categoryNames) { "Unknown tool category: $category" }
        val requested = args.optJSONArray("names")?.let { names ->
            require(names.length() in 1..24) { "names must contain 1..24 tool names" }
            (0 until names.length()).map { names.getString(it) }.toSet()
        }
        val limit = args.optInt("limit", requested?.size ?: 6)
        val offset = args.optInt("offset", 0)
        require(limit in 1..24 && offset >= 0) { "limit must be 1..24 and offset nonnegative" }
        val allTerms = words(query)
        val terms = allTerms.filterNot { it in stopWords }.ifEmpty { allTerms }
        val eligible = entries.filterKeys(available)
        val matches = eligible.values.mapNotNull { entry ->
            if (requested != null && entry.name !in requested || category.isNotEmpty() && entry.category != category) return@mapNotNull null
            val score = terms.sumOf { term -> when {
                term in entry.nameWords -> 8
                term in entry.searchWords -> 3
                term.any { it.code > 127 } && term in entry.searchText -> 3
                term in categoryKeywords.getValue(entry.category) -> 1
                else -> 0
            } }
            if (terms.isNotEmpty() && score == 0) null else entry to score
        }.sortedWith(compareByDescending<Pair<Entry, Int>> { it.first.normalizedName == query }
            .thenByDescending { it.second }.thenBy { it.first.name }).map { it.first }
        val results = JSONArray()
        val selected = linkedSetOf<String>()
        var chars = 0
        for (entry in matches.drop(offset).take(limit)) {
            val item = JSONObject().put("name", entry.name).put("category", entry.category)
                .put("description", entry.function.optString("description"))
                .put("parameters", entry.function.getJSONObject("parameters"))
                .put("direct", entry.name in directNames)
            val size = item.toString().length
            // 单个 schema 保持完整；只在条目边界分页，绝不截断参数定义。
            if (results.length() > 0 && chars + size > 32_768) break
            results.put(item)
            selected += entry.name
            chars += size
        }
        val next = offset + results.length()
        val result = JSONObject().put("ok", true).put("total", matches.size).put("tools", results)
            .put("has_more", next < matches.size)
            .put("categories", JSONObject(eligible.values.groupingBy { it.category }.eachCount()))
        if (next < matches.size) result.put("next_offset", next)
        requested?.minus(eligible.keys)?.takeIf { it.isNotEmpty() }?.let {
            result.put("unavailable_names", JSONArray(it.toList()))
        }
        guidance(selected).takeIf(String::isNotBlank)?.let { result.put("usage_guidance", it) }
        return AgentModelClient.ToolResult(result.toString())
    }

    companion object {
        const val SEARCH = "tool_search"
        const val INVOKE = "tool_invoke"
        private val wordPattern = Regex("[\\p{L}\\p{N}]+")
        private val toolIdentifier = Regex("[a-zA-Z0-9_-]+")
        val toolMarker = Regex("""(?<!\S)\[tool:([\p{L}\p{N}_-]+)]""")
        private val stopWords = setOf("a", "an", "the", "to", "of", "for", "on", "off", "please", "turn", "use", "find")
        private fun words(text: String): List<String> = wordPattern.findAll(text).map { it.value }.toList()
        val coreNames = setOf(
            "get_current_context", "search_apps", "launch_app", "open_uri", "observe_screen",
            "tap", "tap_element", "scroll", "type_text", "phone_plan", "press_key", "release_gui", "present_to_user",
            "read_file", "write_file", "edit_file", "list_directory", "glob_files", "grep_files", "read_image",
            "terminal", "terminal_job", "web_search", "fetch_url", "browser_use",
            "skills_list", "skills_read", "skills_read_resource", "memory_get", "memory_write", "character_memory_get", "character_memory_write",
            "subagent", "update_plan", "get_goal", "create_goal", "update_goal", "generate_image",
            "ask_user", "show_widget",
            "set_alarm", "set_timer", "media_control", AgentConversationToolCatalog.READ_HISTORY,
            ScheduledTaskToolCatalog.TOOL_MANAGE, ScheduledTaskToolCatalog.TOOL_REPORT, ScheduledTaskToolCatalog.TOOL_UPDATE_MEMO,
            ReaMcpCatalog.SEARCH, ReaMcpCatalog.CALL,
        )
        private val categoryKeywords = linkedMapOf(
            "phone" to "手机 屏幕 操控 点击 输入 文字 剪贴板 无障碍 touch screen gui text clipboard",
            "files" to "文件 目录 读写 搜索 图片 file directory image",
            "terminal" to "终端 命令 进程 开发 编译 linux shell process build",
            "web" to "网页 浏览器 搜索 下载 web browser search fetch",
            "skills" to "技能 skills skill 安装",
            "memory" to "记忆 回忆 memory",
            "tasks" to "任务 目标 计划 定时 日程 提醒 goal plan schedule reminder",
            "agents" to "协作 子代理 并行 agent subagent",
            "personal" to "个人 日历 通知 联系人 便签 短信 calendar notification contacts notes sms",
            "device" to "设备 状态 设置 音量 网络 电池 手电筒 device settings volume network flashlight",
            "mcp" to "mcp 外部 插件 分析 扩展 external plugin analysis",
            "other" to "其他 工具 扩展 other tool",
        )
        private val categoryNames = categoryKeywords.keys

        private fun categoryOf(name: String): String = when {
            name == "runtime_inspect" -> "phone"
            name.startsWith("mcp_") || name.startsWith("rea_") || name.startsWith("plugin_") -> "mcp"
            name.startsWith("skills_") -> "skills"
            name.startsWith("memory_") || name.startsWith("character_memory_") || name == AgentConversationToolCatalog.READ_HISTORY -> "memory"
            name.startsWith("subagent") -> "agents"
            name in setOf("update_plan", "create_goal", "get_goal", "update_goal") || name.startsWith("scheduled_task") -> "tasks"
            name in AgentFileToolCatalog.names || name == "read_image" || name == "generate_image" -> "files"
            name.startsWith("terminal") || name == "android_shell" || name.startsWith("linux_") -> "terminal"
            name in setOf("web_search", "fetch_url", "browser_use") -> "web"
            name in setOf("get_current_context", "search_apps", "launch_app", "open_uri", "observe_screen", "release_gui", "present_to_user",
                "tap", "tap_element", "tap_area", "long_press", "long_press_element", "swipe", "scroll", "scroll_element", "type_text",
                "input_text", "replace_text", "clear_text", "paste_text", "set_clipboard", "get_clipboard", "press_key", "wait", "wait_for_text", "wait_for_package", "open_system_panel") -> "phone"
            listOf("calendar", "notification", "contact", "note", "sms", "bill", "personal", "system_memories").any { it in name } -> "personal"
            name.startsWith("search_") || name.startsWith("get_") || name.startsWith("set_") || name in setOf("device_status", "network_info", "inspect_app", "media_control", "top_memory_apps", "top_storage_apps") -> "device"
            else -> "other"
        }

        private val searchSchema by lazy {
            AgentToolSchema.function(SEARCH,
                "Find available tools by exact names, category, or keywords. Returns original parameter schemas and task-specific guidance. " +
                    "Categories: ${categoryNames.joinToString()}. Use one search for related tools; paginate with next_offset. " +
                    "For tools not declared as direct functions, use tool_invoke with the returned name and arguments.",
                JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("query", JSONObject().put("type", "string").put("maxLength", 512))
                    .put("names", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("minItems", 1).put("maxItems", 24))
                    .put("category", JSONObject().put("type", "string").put("enum", JSONArray(categoryNames.toList())))
                    .put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 24))
                    .put("offset", JSONObject().put("type", "integer").put("minimum", 0))))
        }
        private val invokeSchema by lazy {
            AgentToolSchema.function(INVOKE,
                "Call an available tool using its exact name and original arguments object from tool_search or prior calls. " +
                    "Direct functions can be called normally. This uses the same permissions, execution, cancellation and results; do not call tool_invoke recursively.",
                JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("name", JSONObject().put("type", "string").put("minLength", 1))
                    .put("arguments", JSONObject().put("type", "object")))
                    .put("required", JSONArray().put("name").put("arguments")))
        }
    }
}
